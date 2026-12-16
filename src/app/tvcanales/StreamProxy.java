package app.tvcanales;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Servidor HTTP mínimo que corre en el celular y le sirve el video al Chromecast.
 *
 * Por qué hace falta: el Chromecast baja el video él mismo, pero (1) exige que el servidor mande cabeceras
 * CORS, que casi ninguna lista de IPTV manda, y (2) muchos canales piden Referer / User-Agent especiales.
 * Acá se baja el video con esas cabeceras y se lo reenvía con CORS. Las listas .m3u8 se reescriben para que
 * todas sus direcciones (variantes, segmentos, claves) vuelvan a pasar por acá.
 *
 * Seguridad: solo atiende pedidos con el token secreto de esta sesión (se genera al arrancar).
 */
public final class StreamProxy {

    static final int CONNECT_MS = 6000;
    static final int READ_MS = 12000;
    static final int MAX_REDIRECTS = 5;
    static final int MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
    static final String DEFAULT_UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/120.0 Safari/537.36";

    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]*)\"");

    private final String token;
    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;
    private volatile Map<String, String> headers = new HashMap<String, String>();

    public StreamProxy() {
        byte[] r = new byte[12];
        new SecureRandom().nextBytes(r);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.length; i++) {
            b.append(String.format("%02x", r[i] & 0xFF));
        }
        token = b.toString();
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        server = new ServerSocket(0, 50, null); // todas las interfaces, puerto libre cualquiera
        running = true;
        pool = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "cast-proxy");
                t.setDaemon(true);
                return t;
            }
        });
        final ServerSocket ss = server;
        final ExecutorService ex = pool;
        Thread acceptor = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        final Socket s = ss.accept();
                        ex.execute(new Runnable() {
                            @Override
                            public void run() {
                                serve(s);
                            }
                        });
                    } catch (Exception e) {
                        if (!running) {
                            return;
                        }
                    }
                }
            }
        }, "cast-proxy-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public synchronized void stop() {
        running = false;
        try {
            if (server != null) {
                server.close();
            }
        } catch (IOException ignored) {
        }
        if (pool != null) {
            pool.shutdownNow();
        }
        server = null;
        pool = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int port() {
        ServerSocket s = server;
        return s == null ? -1 : s.getLocalPort();
    }

    /**
     * Dirección que se le da al Chromecast para ver [upstream]. [host] es la IP del celular en la red local.
     * Las cabeceras son las del canal (Referer, User-Agent) y valen para todo lo que se pida desde ahora.
     */
    public String publish(String upstream, Map<String, String> channelHeaders, String host) {
        headers = channelHeaders == null ? new HashMap<String, String>() : new HashMap<String, String>(channelHeaders);
        return "http://" + hostForUrl(host) + ":" + port() + proxied(upstream);
    }

    /** Igual que publish, pero la dirección termina en .m3u8 (varias TVs eligen el decodificador por la extensión). */
    public String publishHls(String upstream, Map<String, String> channelHeaders, String host) {
        headers = channelHeaders == null ? new HashMap<String, String>() : new HashMap<String, String>(channelHeaders);
        try {
            return "http://" + hostForUrl(host) + ":" + port() + "/p/" + token + "/stream.m3u8?u="
                    + URLEncoder.encode(upstream, "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Para TVs con DLNA: el canal sale como UN solo flujo MPEG-TS continuo (se van pegando los segmentos del HLS
     * a medida que aparecen). Casi todas las TVs entienden eso aunque no entiendan HLS.
     */
    public String publishTs(String upstream, Map<String, String> channelHeaders, String host) {
        headers = channelHeaders == null ? new HashMap<String, String>() : new HashMap<String, String>(channelHeaders);
        try {
            return "http://" + hostForUrl(host) + ":" + port() + "/t/" + token + "/live.ts?u="
                    + URLEncoder.encode(upstream, "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hostForUrl(String host) {
        return host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    private String proxied(String absoluteUrl) {
        try {
            return "/p/" + token + "?u=" + URLEncoder.encode(absoluteUrl, "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ atención de pedidos

    private void serve(Socket s) {
        try {
            s.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null) {
                return;
            }
            while (true) { // cabeceras: no interesan
                String h = readLine(in);
                if (h == null || h.length() == 0) {
                    break;
                }
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                reply(out, 400, "Bad Request", "text/plain", "bad request".getBytes("UTF-8"), false);
                return;
            }
            String method = parts[0].toUpperCase(Locale.ROOT);
            if (method.equals("OPTIONS")) {
                reply(out, 204, "No Content", "text/plain", new byte[0], false);
                return;
            }
            boolean head = method.equals("HEAD");
            if (!head && !method.equals("GET")) {
                reply(out, 405, "Method Not Allowed", "text/plain", new byte[0], false);
                return;
            }

            String target = parts[1];
            int q = target.indexOf("?u=");
            String path = q < 0 ? target : target.substring(0, q);
            boolean plain = path.equals("/p/" + token) || path.equals("/p/" + token + "/stream.m3u8");
            boolean live = path.equals("/t/" + token + "/live.ts");
            if (q < 0 || !(plain || live)) {
                reply(out, 404, "Not Found", "text/plain", "not found".getBytes("UTF-8"), head);
                return;
            }
            String upstream = URLDecoder.decode(target.substring(q + 3), "UTF-8");
            if (!upstream.startsWith("http://") && !upstream.startsWith("https://")) {
                reply(out, 400, "Bad Request", "text/plain", "bad url".getBytes("UTF-8"), head);
                return;
            }
            if (live) {
                relayLiveTs(upstream, out, head);
            } else {
                relay(upstream, out, head);
            }
        } catch (Exception ignored) {
            // el Chromecast cerró la conexión o el canal se cortó
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void relay(String upstream, OutputStream out, boolean head) throws IOException {
        HttpURLConnection c = null;
        boolean sent = false;
        try {
            String current = upstream;
            Map<String, String> h = headers;
            for (int hop = 0; ; hop++) {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(CONNECT_MS);
                c.setReadTimeout(READ_MS);
                boolean hasUa = false;
                for (Map.Entry<String, String> e : h.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                    if (e.getKey().equalsIgnoreCase("User-Agent")) {
                        hasUa = true;
                    }
                }
                if (!hasUa) {
                    c.setRequestProperty("User-Agent", DEFAULT_UA);
                }
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && code != 304 && hop < MAX_REDIRECTS) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) {
                        reply(out, 502, "Bad Gateway", "text/plain", "redirect".getBytes("UTF-8"), head);
                        return;
                    }
                    current = new URL(new URL(current), loc.replace(" ", "%20")).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    reply(out, 502, "Bad Gateway", "text/plain", ("upstream " + code).getBytes("UTF-8"), head);
                    return;
                }
                break;
            }

            String ctype = c.getContentType();
            InputStream raw = new BufferedInputStream(c.getInputStream(), 16384);
            raw.mark(16);
            byte[] sig = new byte[7];
            int got = 0;
            while (got < sig.length) {
                int n = raw.read(sig, got, sig.length - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
            raw.reset();
            boolean manifest = got == 7 && new String(sig, "ISO-8859-1").equals("#EXTM3U");

            if (manifest) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = raw.read(b)) != -1) {
                    buf.write(b, 0, n);
                    if (buf.size() > MAX_MANIFEST_BYTES) {
                        throw new IOException("lista demasiado grande");
                    }
                }
                String text = buf.toString("UTF-8");
                byte[] body = rewriteManifest(text, c.getURL().toString()).getBytes("UTF-8");
                reply(out, 200, "OK", "application/vnd.apple.mpegurl", body, head);
                return;
            }

            String type = typeFor(c.getURL().getPath(), ctype);
            int length = c.getContentLength();
            StringBuilder hd = new StringBuilder("HTTP/1.1 200 OK\r\n");
            hd.append("Content-Type: ").append(type).append("\r\n");
            if (length >= 0) {
                hd.append("Content-Length: ").append(length).append("\r\n");
            }
            appendCommon(hd);
            hd.append("\r\n");
            out.write(hd.toString().getBytes("ISO-8859-1"));
            sent = true;
            if (!head) {
                byte[] b = new byte[16384];
                int n;
                while ((n = raw.read(b)) != -1) {
                    out.write(b, 0, n);
                }
            }
            out.flush();
        } catch (IOException e) {
            if (!sent) {
                try {
                    reply(out, 502, "Bad Gateway", "text/plain", "upstream error".getBytes("UTF-8"), head);
                } catch (IOException ignored) {
                }
            }
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ flujo MPEG-TS continuo (para TVs con DLNA)

    static final String TS_TYPE = "video/mpeg";

    private HttpURLConnection openFollow(String url) throws IOException {
        Map<String, String> h = headers;
        String current = url;
        for (int hop = 0; ; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            boolean hasUa = false;
            for (Map.Entry<String, String> e : h.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
                if (e.getKey().equalsIgnoreCase("User-Agent")) {
                    hasUa = true;
                }
            }
            if (!hasUa) {
                c.setRequestProperty("User-Agent", DEFAULT_UA);
            }
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && code != 304 && hop < MAX_REDIRECTS) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) {
                    throw new IOException("redirect");
                }
                current = new URL(new URL(current), loc.replace(" ", "%20")).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                c.disconnect();
                throw new IOException("upstream " + code);
            }
            return c;
        }
    }

    private static String readText(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) != -1) {
            buf.write(b, 0, n);
            if (buf.size() > MAX_MANIFEST_BYTES) {
                throw new IOException("lista demasiado grande");
            }
        }
        return buf.toString("UTF-8");
    }

    private void writeTsHeaders(OutputStream out) throws IOException {
        StringBuilder hd = new StringBuilder("HTTP/1.1 200 OK\r\n");
        hd.append("Content-Type: ").append(TS_TYPE).append("\r\n");
        hd.append("transferMode.dlna.org: Streaming\r\n");
        hd.append("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n");
        appendCommon(hd);
        hd.append("\r\n");
        out.write(hd.toString().getBytes("ISO-8859-1"));
        out.flush();
    }

    /** Lista HLS ya leída: lo mínimo para pegar segmentos. */
    static final class Live {
        long firstSeq;
        long target = 6;
        boolean end;
        boolean unsupported;
        String why = "";
        final java.util.List<String> segs = new java.util.ArrayList<String>();
    }

    static Live parseLive(String text, String baseUrl) throws IOException {
        URL base = new URL(baseUrl);
        Live l = new Live();
        for (String raw : text.split("\r?\n")) {
            String t = raw.trim();
            if (t.length() == 0) {
                continue;
            }
            if (t.charAt(0) == '#') {
                if (t.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    try {
                        l.firstSeq = Long.parseLong(t.substring(22).trim());
                    } catch (NumberFormatException ignored) {
                    }
                } else if (t.startsWith("#EXT-X-TARGETDURATION:")) {
                    try {
                        l.target = Math.max(1, Long.parseLong(t.substring(22).trim()));
                    } catch (NumberFormatException ignored) {
                    }
                } else if (t.startsWith("#EXT-X-ENDLIST")) {
                    l.end = true;
                } else if (t.startsWith("#EXT-X-MAP")) {
                    l.unsupported = true;
                    l.why = "fmp4";
                } else if (t.startsWith("#EXT-X-KEY") && !t.contains("METHOD=NONE")) {
                    l.unsupported = true;
                    l.why = "cifrado";
                }
            } else {
                String seg = resolve(base, t);
                String lower = seg.toLowerCase(Locale.ROOT);
                int qi = lower.indexOf('?');
                String pth = qi < 0 ? lower : lower.substring(0, qi);
                if (pth.endsWith(".m4s") || pth.endsWith(".mp4") || pth.endsWith(".cmfv")) {
                    l.unsupported = true;
                    l.why = "fmp4";
                }
                l.segs.add(seg);
            }
        }
        return l;
    }

    /** De una lista maestra elige la variante de mayor calidad. */
    static String pickVariant(String text, String baseUrl) throws IOException {
        URL base = new URL(baseUrl);
        String[] lines = text.split("\r?\n");
        long best = -1;
        String bestUrl = null;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("#EXT-X-STREAM-INF:")) {
                long bw = 0;
                Matcher m = Pattern.compile("BANDWIDTH=(\\d+)").matcher(t);
                if (m.find()) {
                    bw = Long.parseLong(m.group(1));
                }
                for (int j = i + 1; j < lines.length; j++) {
                    String u = lines[j].trim();
                    if (u.length() > 0 && u.charAt(0) != '#') {
                        if (bw > best) {
                            best = bw;
                            bestUrl = resolve(base, u);
                        }
                        break;
                    }
                }
            }
        }
        return bestUrl;
    }

    private void relayLiveTs(String upstream, OutputStream out, boolean head) throws IOException {
        if (head) {
            StringBuilder hd = new StringBuilder("HTTP/1.1 200 OK\r\n");
            hd.append("Content-Type: ").append(TS_TYPE).append("\r\n");
            hd.append("transferMode.dlna.org: Streaming\r\n");
            appendCommon(hd);
            hd.append("\r\n");
            out.write(hd.toString().getBytes("ISO-8859-1"));
            out.flush();
            return;
        }
        HttpURLConnection c = null;
        try {
            c = openFollow(upstream);
            InputStream raw = new BufferedInputStream(c.getInputStream(), 16384);
            raw.mark(16);
            byte[] sig = new byte[7];
            int got = 0;
            while (got < sig.length) {
                int n = raw.read(sig, got, sig.length - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
            raw.reset();
            boolean manifest = got == 7 && new String(sig, "ISO-8859-1").equals("#EXTM3U");
            if (!manifest) { // ya es un flujo directo (MPEG-TS): se reenvía tal cual
                writeTsHeaders(out);
                byte[] b = new byte[16384];
                int n;
                while ((n = raw.read(b)) != -1) {
                    out.write(b, 0, n);
                }
                return;
            }
            String playlistUrl = c.getURL().toString();
            String text = readText(raw);
            c.disconnect();
            c = null;
            if (text.contains("#EXT-X-STREAM-INF")) {
                String variant = pickVariant(text, playlistUrl);
                if (variant == null) {
                    throw new IOException("lista maestra sin variantes");
                }
                playlistUrl = variant;
                text = fetchText(playlistUrl);
            }
            liveLoop(playlistUrl, text, out);
        } catch (IOException e) {
            if (e instanceof LiveFailure) {
                throw e;
            }
            try {
                reply(out, 502, "Bad Gateway", "text/plain", "upstream error".getBytes("UTF-8"), false);
            } catch (IOException ignored) {
            }
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /** Se cortó el envío (la TV cerró o el canal se terminó) cuando ya se había empezado a mandar video. */
    static final class LiveFailure extends IOException {
        LiveFailure(String m) {
            super(m);
        }
    }

    private String fetchText(String url) throws IOException {
        HttpURLConnection c = openFollow(url);
        try {
            return readText(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private void liveLoop(String playlistUrl, String firstText, OutputStream out) throws IOException {
        String text = firstText;
        long next = -1;
        boolean started = false;
        int listFails = 0;
        long lastNew = System.currentTimeMillis();
        while (running) {
            Live pl = parseLive(text, playlistUrl);
            if (pl.unsupported && !started) {
                reply(out, 502, "Bad Gateway", "text/plain", ("no soportado: " + pl.why).getBytes("UTF-8"), false);
                return;
            }
            if (next < 0) {
                next = pl.firstSeq + Math.max(0, pl.segs.size() - 3); // arranca cerca del vivo, con un poco de colchón
            }
            if (next < pl.firstSeq) {
                next = pl.firstSeq;
            }
            long last = pl.firstSeq + pl.segs.size();
            for (long sq = next; sq < last && running; sq++) {
                if (!started) {
                    writeTsHeaders(out);
                    started = true;
                }
                copySegment(pl.segs.get((int) (sq - pl.firstSeq)), out);
                next = sq + 1;
                lastNew = System.currentTimeMillis();
            }
            if (pl.end) {
                break;
            }
            if (System.currentTimeMillis() - lastNew > 60000) {
                break; // hace un minuto que no aparece nada nuevo
            }
            try {
                Thread.sleep(Math.max(300, Math.min(1000, pl.target * 1000 / 3)));
            } catch (InterruptedException e) {
                return;
            }
            try {
                text = fetchText(playlistUrl);
                listFails = 0;
            } catch (IOException e) {
                if (++listFails >= 6) {
                    break;
                }
            }
        }
        if (!started) {
            reply(out, 502, "Bad Gateway", "text/plain", "sin segmentos".getBytes("UTF-8"), false);
        }
    }

    /** Pega un segmento en la salida. Si el canal falla se saltea; si falla la TV, se corta todo. */
    private void copySegment(String seg, OutputStream out) throws IOException {
        HttpURLConnection c;
        InputStream in;
        try {
            c = openFollow(seg);
            in = c.getInputStream();
        } catch (IOException e) {
            return; // segmento caído: se pasa al siguiente
        }
        try {
            byte[] b = new byte[16384];
            while (true) {
                int n;
                try {
                    n = in.read(b);
                } catch (IOException e) {
                    return;
                }
                if (n < 0) {
                    return;
                }
                try {
                    out.write(b, 0, n);
                } catch (IOException e) {
                    throw new LiveFailure("la TV cerró la conexión");
                }
            }
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ listas .m3u8

    /** Reescribe todas las direcciones de una lista HLS para que vuelvan a pasar por este servidor. */
    String rewriteManifest(String text, String baseUrl) throws IOException {
        URL base = new URL(baseUrl);
        String[] lines = text.split("\r?\n", -1);
        StringBuilder out = new StringBuilder(text.length() + 256);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String t = line.trim();
            if (t.length() == 0) {
                out.append(line);
            } else if (t.charAt(0) == '#') {
                Matcher m = URI_ATTR.matcher(line);
                StringBuffer sb = new StringBuffer();
                while (m.find()) {
                    String ref = m.group(1);
                    String repl = ref.startsWith("data:") || ref.length() == 0
                            ? ref : proxied(resolve(base, ref));
                    m.appendReplacement(sb, Matcher.quoteReplacement("URI=\"" + repl + "\""));
                }
                m.appendTail(sb);
                out.append(sb);
            } else {
                out.append(proxied(resolve(base, t)));
            }
            if (i < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static String resolve(URL base, String ref) throws IOException {
        return new URL(base, ref.replace(" ", "%20")).toString();
    }

    static String typeFor(String path, String upstreamType) {
        String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".ts")) {
            return "video/mp2t";
        }
        if (p.endsWith(".m4s") || p.endsWith(".mp4") || p.endsWith(".cmfv")) {
            return "video/mp4";
        }
        if (p.endsWith(".aac")) {
            return "audio/aac";
        }
        if (p.endsWith(".m4a") || p.endsWith(".cmfa")) {
            return "audio/mp4";
        }
        if (p.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (p.endsWith(".vtt") || p.endsWith(".webvtt")) {
            return "text/vtt";
        }
        String last = p.substring(p.lastIndexOf('/') + 1);
        boolean noExtension = last.indexOf('.') < 0;
        String ut = upstreamType == null ? "" : upstreamType.toLowerCase(Locale.ROOT);
        boolean generic = ut.length() == 0 || ut.startsWith("text/html") || ut.contains("octet-stream");
        if (!generic) {
            return upstreamType;
        }
        if (generic && !noExtension && ut.contains("octet-stream")) {
            return upstreamType; // claves (.key, .bin) y otros archivos con extensión: se dejan como vienen
        }
        return "video/mp2t"; // sin extensión y sin tipo claro: en IPTV casi siempre es MPEG-TS
    }

    // ------------------------------------------------------------------ respuestas

    private void reply(OutputStream out, int code, String text, String type, byte[] body, boolean head) throws IOException {
        StringBuilder hd = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(text).append("\r\n");
        hd.append("Content-Type: ").append(type).append("\r\n");
        hd.append("Content-Length: ").append(body.length).append("\r\n");
        appendCommon(hd);
        hd.append("\r\n");
        out.write(hd.toString().getBytes("ISO-8859-1"));
        if (!head && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    private static void appendCommon(StringBuilder hd) {
        hd.append("Access-Control-Allow-Origin: *\r\n");
        hd.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n");
        hd.append("Access-Control-Allow-Headers: *\r\n");
        hd.append("Access-Control-Expose-Headers: *\r\n");
        hd.append("Cache-Control: no-cache\r\n");
        hd.append("Connection: close\r\n");
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                b.append((char) c);
            }
            if (b.length() > 16384) {
                throw new IOException("línea demasiado larga");
            }
        }
        if (c == -1 && b.length() == 0) {
            return null;
        }
        return b.toString();
    }

    /** Solo para las pruebas. */
    String token() {
        return token;
    }
}
