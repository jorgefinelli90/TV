import app.tvcanales.CastClient;
import app.tvcanales.CastController;
import app.tvcanales.MiniJson;
import app.tvcanales.StreamProxy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.net.URLDecoder;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** Pruebas de MiniJson, del protocolo Cast (con un Chromecast falso por TLS) y del servidor de video. */
public class CastTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    // ================================================================== Chromecast falso

    static final class Seen {
        final String ns, dest, payload;

        Seen(String ns, String dest, String payload) {
            this.ns = ns;
            this.dest = dest;
            this.payload = payload;
        }

        String type() {
            Map<String, Object> j = MiniJson.asMap(MiniJson.parse(payload));
            return j == null ? null : MiniJson.str(j.get("type"));
        }
    }

    static final class FakeReceiver {
        final SSLServerSocket server;
        final List<Seen> seen = new CopyOnWriteArrayList<Seen>();
        volatile SSLSocket client;
        volatile DataOutputStream out;
        volatile double volume = 1.0;
        volatile long launchDelayMs = 0;
        volatile boolean launchError = false;
        volatile String failLoadsContaining = null;
        final CountDownLatch connected = new CountDownLatch(1);

        FakeReceiver(String keystore) throws Exception {
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            FileInputStream in = new FileInputStream(keystore);
            ks.load(in, "changeit".toCharArray());
            in.close();
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, "changeit".toCharArray());
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), null, null);
            server = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
            Thread t = new Thread(new Runnable() {
                public void run() {
                    serve();
                }
            });
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return server.getLocalPort();
        }

        void serve() {
            try {
                SSLSocket s = (SSLSocket) server.accept();
                client = s;
                out = new DataOutputStream(s.getOutputStream());
                connected.countDown();
                DataInputStream in = new DataInputStream(s.getInputStream());
                while (true) {
                    int len = in.readInt();
                    byte[] b = new byte[len];
                    in.readFully(b);
                    CastClient.Msg m = CastClient.decode(b);
                    Seen sn = new Seen(m.ns, m.dest, m.payload);
                    seen.add(sn);
                    react(m, sn);
                }
            } catch (Exception e) {
                // cerrado
            }
        }

        void react(final CastClient.Msg m, Seen sn) throws Exception {
            String t = sn.type();
            if (t == null) {
                return;
            }
            if (m.ns.equals(CastClient.NS_HEARTBEAT) && t.equals("PING")) {
                send(CastClient.NS_HEARTBEAT, "receiver-0", "{\"type\":\"PONG\"}");
            } else if (m.ns.equals(CastClient.NS_RECEIVER) && t.equals("LAUNCH")) {
                final Map<String, Object> j = MiniJson.asMap(MiniJson.parse(m.payload));
                Thread th = new Thread(new Runnable() {
                    public void run() {
                        try {
                            Thread.sleep(launchDelayMs);
                            if (launchError) {
                                send(CastClient.NS_RECEIVER, "receiver-0", "{\"type\":\"LAUNCH_ERROR\",\"reason\":\"NOT_FOUND\"}");
                            } else {
                                sendStatus("web-5", "sess-1");
                            }
                        } catch (Exception ignored) {
                        }
                    }
                });
                th.start();
            } else if (m.ns.equals(CastClient.NS_MEDIA) && t.equals("LOAD")) {
                Map<String, Object> j = MiniJson.asMap(MiniJson.parse(m.payload));
                String id = MiniJson.str(MiniJson.asMap(j.get("media")).get("contentId"));
                if (failLoadsContaining != null && id.contains(failLoadsContaining)) {
                    send(CastClient.NS_MEDIA, "web-5", "{\"type\":\"LOAD_FAILED\",\"requestId\":1}");
                } else {
                    send(CastClient.NS_MEDIA, "web-5",
                            "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"playerState\":\"BUFFERING\"}]}");
                    send(CastClient.NS_MEDIA, "web-5",
                            "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"playerState\":\"PLAYING\"}]}");
                }
            } else if (m.ns.equals(CastClient.NS_RECEIVER) && t.equals("SET_VOLUME")) {
                Map<String, Object> j = MiniJson.asMap(MiniJson.parse(m.payload));
                volume = (Double) MiniJson.asMap(j.get("volume")).get("level");
                sendStatus("web-5", "sess-1");
            }
        }

        void sendStatus(String transport, String session) throws IOException {
            String apps = transport == null ? "[]"
                    : "[{\"appId\":\"" + CastClient.APP_ID + "\",\"transportId\":\"" + transport + "\",\"sessionId\":\""
                    + session + "\",\"displayName\":\"Default Media Receiver\"}]";
            send(CastClient.NS_RECEIVER, "receiver-0", "{\"type\":\"RECEIVER_STATUS\",\"requestId\":1,\"status\":{\"applications\":"
                    + apps + ",\"volume\":{\"level\":" + volume + ",\"muted\":false}}}");
        }

        synchronized void send(String ns, String source, String payload) throws IOException {
            byte[] d = CastClient.encode(source, "sender-0", ns, payload);
            out.writeInt(d.length);
            out.write(d);
            out.flush();
        }

        List<Seen> of(String type) {
            List<Seen> r = new ArrayList<Seen>();
            for (Seen s : seen) {
                if (type.equals(s.type())) {
                    r.add(s);
                }
            }
            return r;
        }

        void close() {
            try {
                server.close();
                if (client != null) {
                    client.close();
                }
            } catch (IOException ignored) {
            }
        }
    }

    static boolean waitUntil(java.util.concurrent.Callable<Boolean> c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (c.call()) {
                return true;
            }
            Thread.sleep(20);
        }
        return c.call();
    }

    static final class Events implements CastController.Listener, CastClient.Listener {
        final List<String> log = new CopyOnWriteArrayList<String>();
        final AtomicInteger closed = new AtomicInteger();
        volatile String closeReason;

        public void onReady(String deviceName) {
            log.add("ready:" + deviceName);
        }

        public void onReady() {
            log.add("ready");
        }

        public void onPlaying() {
            log.add("playing");
        }

        public void onLoadFailed(String why) {
            log.add("failed:" + why);
        }

        public void onMedia(String state, String idleReason) {
            log.add("media:" + state);
        }

        public void onVolume(float level) {
            log.add("vol:" + level);
        }

        public void onVolume(float level, boolean muted) {
            log.add("vol:" + level);
        }

        public void onClosed(String reason) {
            closeReason = reason;
            closed.incrementAndGet();
            log.add("closed");
        }

        boolean has(String s) {
            return log.contains(s);
        }
    }

    // ================================================================== servidor de origen falso

    static HttpServer upstream;
    static final List<String> upstreamRequests = new CopyOnWriteArrayList<String>();
    static final Map<String, String> lastHeaders = Collections.synchronizedMap(new HashMap<String, String>());
    static byte[] segment;

    static String base() {
        return "http://127.0.0.1:" + upstream.getAddress().getPort();
    }

    static void startUpstream() throws IOException {
        segment = new byte[188 * 300];
        Arrays.fill(segment, (byte) 0x47);
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        upstream.createContext("/", new com.sun.net.httpserver.HttpHandler() {
            public void handle(HttpExchange ex) throws IOException {
                String path = ex.getRequestURI().toString();
                upstreamRequests.add(path);
                lastHeaders.put("Referer", String.valueOf(ex.getRequestHeaders().getFirst("Referer")));
                lastHeaders.put("User-Agent", String.valueOf(ex.getRequestHeaders().getFirst("User-Agent")));
                if (path.equals("/live/master.m3u8")) {
                    text(ex, 200, "application/vnd.apple.mpegurl",
                            "#EXTM3U\n#EXT-X-VERSION:3\n"
                                    + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"es\",URI=\"audio/a.m3u8\"\n"
                                    + "#EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO=\"a\"\nlow/index.m3u8\n"
                                    + "#EXT-X-STREAM-INF:BANDWIDTH=2400000,AUDIO=\"a\"\nhigh/index.m3u8?token=abc&x=1\n");
                } else if (path.equals("/live/low/index.m3u8")) {
                    text(ex, 200, "text/plain", // a propósito con tipo mal puesto: se detecta por el contenido
                            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"
                                    + "#EXTINF:4.0,\nseg 1.ts\n#EXTINF:4.0,\n/abs/seg2.ts\n"
                                    + "#EXTINF:4.0,\n" + base() + "/other/seg3.ts?a=1&b=2\n#EXTINF:4.0,\n//127.0.0.1:"
                                    + upstream.getAddress().getPort() + "/net/seg4\n");
                } else if (path.equals("/old")) {
                    ex.getResponseHeaders().add("Location", "/live/master.m3u8");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                } else if (path.equals("/stream.m3u8")) { // lista sin extensión en los segmentos y con \r\n
                    text(ex, 200, "application/x-mpegURL", "#EXTM3U\r\n#EXTINF:5,\r\nchunk-001\r\n#EXT-X-ENDLIST\r\n");
                } else if (path.equals("/nolen.ts")) { // sin Content-Length (chunked)
                    ex.getResponseHeaders().add("Content-Type", "application/octet-stream");
                    ex.sendResponseHeaders(200, 0);
                    OutputStream o = ex.getResponseBody();
                    o.write(segment);
                    o.close();
                } else if (path.equals("/missing.ts")) {
                    text(ex, 404, "text/plain", "no");
                } else if (path.endsWith(".ts") || path.startsWith("/net/") || path.startsWith("/abs/")
                        || path.startsWith("/other/") || path.startsWith("/live/seg")) {
                    ex.getResponseHeaders().add("Content-Type", "application/octet-stream");
                    ex.sendResponseHeaders(200, segment.length);
                    OutputStream o = ex.getResponseBody();
                    o.write(segment);
                    o.close();
                } else {
                    text(ex, 404, "text/plain", "no");
                }
            }
        });
        upstream.start();
    }

    static void text(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes("UTF-8");
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, b.length);
        OutputStream o = ex.getResponseBody();
        o.write(b);
        o.close();
    }

    static final class Http {
        int code;
        String type;
        String acao;
        int length = -1;
        byte[] body;
    }

    static Http get(String url, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(3000);
        c.setReadTimeout(8000);
        Http h = new Http();
        h.code = c.getResponseCode();
        h.type = c.getContentType();
        h.acao = c.getHeaderField("Access-Control-Allow-Origin");
        h.length = c.getContentLength();
        InputStream in = h.code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                o.write(buf, 0, n);
            }
            in.close();
        }
        h.body = o.toByteArray();
        return h;
    }

    // ================================================================== pruebas

    public static void main(String[] args) throws Exception {
        String ks = System.getProperty("test.keystore");
        jsonTests();
        protocolTests();
        startUpstream();
        proxyTests();
        clientTests(ks);
        controllerTests(ks);
        upstream.stop(0);
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void jsonTests() {
        System.out.println("--- MiniJson ---");
        Map<String, Object> j = MiniJson.asMap(MiniJson.parse(
                "{\"type\":\"RECEIVER_STATUS\",\"status\":{\"applications\":[{\"appId\":\"CC1AD845\",\"n\":[1,2.5,true,null]}],"
                        + "\"volume\":{\"level\":0.25,\"muted\":false}},\"s\":\"a\\\"b\\\\c\\n\\u00e9\"}"));
        check(j != null && "RECEIVER_STATUS".equals(j.get("type")), "parsea objetos anidados");
        check("a\"b\\c\né".equals(j.get("s")), "escapes de texto");
        Map<String, Object> st = MiniJson.asMap(j.get("status"));
        check(Double.valueOf(0.25).equals(MiniJson.asMap(st.get("volume")).get("level")), "números");
        check(MiniJson.asList(st.get("applications")).size() == 1, "listas");
        check(MiniJson.parse("{\"a\":") == null && MiniJson.parse("nope") == null && MiniJson.parse("{} x") == null,
                "JSON inválido da null");
        String q = MiniJson.quote("hola \"x\"\n\\ \u0001 ñ");
        check("hola \"x\"\n\\ \u0001 ñ".equals(MiniJson.parse(q)), "quote() y parse() son inversos");
    }

    static void protocolTests() {
        System.out.println("--- mensajes Cast (protobuf) ---");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            big.append("ñ{\"x\":").append(i).append("}");
        }
        byte[] d = CastClient.encode("sender-0", "receiver-0", CastClient.NS_RECEIVER, big.toString());
        CastClient.Msg m = CastClient.decode(d);
        check(m != null && "sender-0".equals(m.source) && "receiver-0".equals(m.dest)
                && CastClient.NS_RECEIVER.equals(m.ns) && big.toString().equals(m.payload),
                "encode/decode ida y vuelta (payload largo, con acentos)");
        // bytes exactos de un mensaje chico, tal como los arma el protocolo
        byte[] e = CastClient.encode("a", "b", "c", "{}");
        byte[] expect = {0x08, 0x00, 0x12, 1, 'a', 0x1a, 1, 'b', 0x22, 1, 'c', 0x28, 0x00, 0x32, 2, '{', '}'};
        check(Arrays.equals(e, expect), "bytes exactos: version=0, ids, namespace, tipo=texto, payload");
        check(CastClient.decode(new byte[] {0x12, 50, 1}) == null, "mensaje truncado => null, sin explotar");
    }

    static String relativeOf(String body, int lineStartsWith) {
        return null;
    }

    static void proxyTests() throws Exception {
        System.out.println("--- servidor de video (puente para el Chromecast) ---");
        StreamProxy proxy = new StreamProxy();
        proxy.start();
        Map<String, String> h = new HashMap<String, String>();
        h.put("Referer", "https://canal.example/");
        h.put("User-Agent", "VLC/3.0");
        String master = proxy.publish(base() + "/live/master.m3u8", h, "127.0.0.1");
        check(master.startsWith("http://127.0.0.1:" + proxy.port() + "/p/"), "publish() da una dirección del celular: " + master.substring(0, 40) + "…");

        Http r = get(master, "GET");
        String text = new String(r.body, "UTF-8");
        check(r.code == 200 && r.type != null && r.type.contains("mpegurl"), "lista maestra: 200 y tipo HLS (" + r.type + ")");
        check("*".equals(r.acao), "lista maestra con CORS (Access-Control-Allow-Origin: *)");
        check(!text.contains(base()) && !text.contains("low/index.m3u8\n"), "ninguna dirección original queda sin reescribir");
        check("https://canal.example/".equals(lastHeaders.get("Referer")) && "VLC/3.0".equals(lastHeaders.get("User-Agent")),
                "se mandó el Referer y el User-Agent del canal al origen");

        List<String> proxied = new ArrayList<String>();
        for (String line : text.split("\n")) {
            int i = line.indexOf("/p/");
            if (i >= 0) {
                String t = line.substring(i);
                int q = t.indexOf('"');
                proxied.add(q >= 0 ? t.substring(0, q) : t);
            }
        }
        check(proxied.size() == 3, "3 direcciones reescritas en la lista maestra (audio + 2 variantes): " + proxied.size());
        check(text.contains("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"es\",URI=\"/p/"), "el URI=\"…\" de EXT-X-MEDIA también pasa por el puente");
        String decodedHigh = URLDecoder.decode(proxied.get(2).substring(proxied.get(2).indexOf("?u=") + 3), "UTF-8");
        check(decodedHigh.equals(base() + "/live/high/index.m3u8?token=abc&x=1"), "variante con ?token=…&x=1 se resuelve bien: " + decodedHigh);

        // la variante "low" (con tipo text/plain) se reconoce por el contenido y se reescribe
        String lowUrl = "http://127.0.0.1:" + proxy.port() + proxied.get(1);
        Http low = get(lowUrl, "GET");
        String lowText = new String(low.body, "UTF-8");
        check(low.code == 200 && lowText.startsWith("#EXTM3U"), "la lista de medios se descarga por el puente");
        check(lowText.contains("URI=\"/p/"), "la clave AES (URI de EXT-X-KEY) pasa por el puente");
        List<String> segs = new ArrayList<String>();
        for (String line : lowText.split("\n")) {
            if (line.startsWith("/p/")) {
                segs.add(line);
            }
        }
        check(segs.size() == 4, "4 segmentos reescritos (relativo con espacio, absoluto de ruta, completo, sin protocolo): " + segs.size());
        String d1 = URLDecoder.decode(segs.get(0).substring(segs.get(0).indexOf("?u=") + 3), "UTF-8");
        String d2 = URLDecoder.decode(segs.get(1).substring(segs.get(1).indexOf("?u=") + 3), "UTF-8");
        String d3 = URLDecoder.decode(segs.get(2).substring(segs.get(2).indexOf("?u=") + 3), "UTF-8");
        check(d1.equals(base() + "/live/low/seg%201.ts"), "relativo con espacio => " + d1);
        check(d2.equals(base() + "/abs/seg2.ts"), "ruta absoluta => " + d2);
        check(d3.equals(base() + "/other/seg3.ts?a=1&b=2"), "dirección completa con parámetros => " + d3);

        Http seg = get("http://127.0.0.1:" + proxy.port() + segs.get(1), "GET");
        check(seg.code == 200 && Arrays.equals(seg.body, segment), "un segmento llega completo y sin cambios (" + seg.body.length + " bytes)");
        check("video/mp2t".equals(seg.type) && seg.length == segment.length && "*".equals(seg.acao),
                "segmento: tipo video/mp2t aunque el origen diga octet-stream, Content-Length y CORS");

        Http seg4 = get("http://127.0.0.1:" + proxy.port() + segs.get(3), "GET");
        check(seg4.code == 200 && seg4.body.length == segment.length && "video/mp2t".equals(seg4.type),
                "segmento sin extensión => se asume MPEG-TS");

        Http nolen = get(proxy.publish(base() + "/nolen.ts", null, "127.0.0.1"), "GET");
        check(nolen.code == 200 && Arrays.equals(nolen.body, segment), "origen sin Content-Length (chunked): llega entero");

        Http redirected = get(proxy.publish(base() + "/old", null, "127.0.0.1"), "GET");
        check(redirected.code == 200 && new String(redirected.body, "UTF-8").startsWith("#EXTM3U"), "sigue redirecciones del origen");

        Http crlf = get(proxy.publish(base() + "/stream.m3u8", null, "127.0.0.1"), "GET");
        String crlfText = new String(crlf.body, "UTF-8");
        check(crlfText.contains("/p/") && crlfText.contains("#EXT-X-ENDLIST"), "lista con saltos de línea \\r\\n y segmentos sin extensión");

        Http head = get(master, "HEAD");
        check(head.code == 200 && head.body.length == 0 && "*".equals(head.acao), "HEAD: solo cabeceras");
        Http opt = get(master, "OPTIONS");
        check(opt.code == 204 && "*".equals(opt.acao), "OPTIONS (preflight de CORS): 204 con permisos");
        Http gone = get(proxy.publish(base() + "/missing.ts", null, "127.0.0.1"), "GET");
        check(gone.code == 502 && "*".equals(gone.acao), "origen caído (404) => 502 con CORS (para que el error se vea)");
        Http noToken = get("http://127.0.0.1:" + proxy.port() + "/p/otro?u=" + java.net.URLEncoder.encode(base() + "/live/master.m3u8", "UTF-8"), "GET");
        check(noToken.code == 404, "sin el token secreto => 404 (no es un proxy abierto)");
        Http noScheme = get("http://127.0.0.1:" + proxy.port() + master.substring(master.indexOf("/p/"), master.indexOf("?u=")) + "?u=file%3A%2F%2F%2Fetc%2Fpasswd", "GET");
        check(noScheme.code == 400, "solo http/https (file:// rechazado)");
        proxy.stop();
        boolean refused;
        try {
            get(master, "GET");
            refused = false;
        } catch (IOException e) {
            refused = true;
        }
        check(refused, "al parar, el puerto se cierra");
    }

    static void clientTests(String ks) throws Exception {
        System.out.println("--- cliente Cast contra un Chromecast falso (TLS) ---");
        FakeReceiver fake = new FakeReceiver(ks);
        Events ev = new Events();
        CastClient c = new CastClient("127.0.0.1", fake.port(), ev);
        fake.launchDelayMs = 400;
        c.start();
        c.load("http://x/video.m3u8", "application/x-mpegURL", "Pendiente"); // antes de que esté lista la app
        check(waitUntil(() -> ev.has("ready"), 5000), "conecta por TLS (certificado autofirmado), abre la app y avisa onReady");
        check(fake.of("CONNECT").size() == 2, "mandó CONNECT al receptor y CONNECT a la app (web-5)");
        check(fake.seen.get(0).ns.equals(CastClient.NS_CONNECTION) && "receiver-0".equals(fake.seen.get(0).dest), "primer mensaje: CONNECT a receiver-0");
        List<Seen> launch = fake.of("LAUNCH");
        check(launch.size() == 1 && launch.get(0).payload.contains("\"appId\":\"CC1AD845\""), "LAUNCH del Default Media Receiver (CC1AD845)");
        check(fake.seen.get(fake.seen.size() > 2 ? 2 : 0) != null && fake.of("CONNECT").get(1).dest.equals("web-5"), "el segundo CONNECT va al transportId de la app");
        check(waitUntil(() -> fake.of("LOAD").size() == 1, 3000), "la carga pedida antes de estar lista se manda al estar lista");
        Seen load = fake.of("LOAD").get(0);
        Map<String, Object> lj = MiniJson.asMap(MiniJson.parse(load.payload));
        Map<String, Object> media = MiniJson.asMap(lj.get("media"));
        check("web-5".equals(load.dest) && CastClient.NS_MEDIA.equals(load.ns), "LOAD va al namespace de media y al transportId");
        check("sess-1".equals(lj.get("sessionId")) && Boolean.TRUE.equals(lj.get("autoplay")), "LOAD con sessionId y autoplay");
        check("http://x/video.m3u8".equals(media.get("contentId")) && "application/x-mpegURL".equals(media.get("contentType"))
                && "LIVE".equals(media.get("streamType")), "media: contentId, contentType HLS y streamType LIVE");
        check("Pendiente".equals(MiniJson.asMap(media.get("metadata")).get("title")), "título del canal en metadata");
        check(waitUntil(() -> ev.has("media:PLAYING"), 2000), "recibe el estado PLAYING");
        check(c.localAddress() != null && c.localAddress().equals("127.0.0.1"), "conoce su propia dirección frente al Chromecast: " + c.localAddress());

        c.setVolume(0.4f);
        check(waitUntil(() -> Math.abs(fake.volume - 0.4) < 0.001, 2000), "SET_VOLUME llega con el nivel (0.4)");
        check(waitUntil(() -> Math.abs(c.volume() - 0.4f) < 0.001f, 2000), "el nivel se actualiza con el estado del receptor");

        fake.send(CastClient.NS_HEARTBEAT, "receiver-0", "{\"type\":\"PING\"}");
        check(waitUntil(() -> fake.of("PONG").size() == 1, 2000), "responde PONG cuando el Chromecast manda PING");

        fake.failLoadsContaining = "falla";
        c.load("http://x/falla.m3u8", "application/x-mpegURL", "Mal");
        check(waitUntil(() -> ev.has("failed:LOAD_FAILED"), 2000), "LOAD_FAILED llega como onLoadFailed");
        fake.send(CastClient.NS_MEDIA, "web-5", "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"playerState\":\"IDLE\",\"idleReason\":\"ERROR\"}]}");
        check(waitUntil(() -> ev.has("failed:ERROR"), 2000), "IDLE con idleReason ERROR también es fallo");
        int before = ev.log.size();
        fake.send(CastClient.NS_MEDIA, "web-5", "{\"type\":\"LOAD_CANCELLED\"}");
        Thread.sleep(200);
        check(!ev.log.subList(before, ev.log.size()).contains("failed:LOAD_CANCELLED"), "LOAD_CANCELLED (cambio rápido de canal) no es un fallo");

        c.stop();
        check(waitUntil(() -> fake.of("STOP").size() == 1, 2000)
                && fake.of("STOP").get(0).payload.contains("\"sessionId\":\"sess-1\""), "stop() manda STOP con el sessionId");
        Thread.sleep(150);
        check(ev.closed.get() == 0, "cerrar a propósito no dispara onClosed");
        fake.close();

        // la app del Chromecast se cierra desde el televisor
        FakeReceiver f2 = new FakeReceiver(ks);
        Events e2 = new Events();
        CastClient c2 = new CastClient("127.0.0.1", f2.port(), e2);
        c2.start();
        check(waitUntil(() -> e2.has("ready"), 4000), "segunda conexión lista");
        f2.send(CastClient.NS_CONNECTION, "web-5", "{\"type\":\"CLOSE\"}");
        check(waitUntil(() -> e2.closed.get() == 1, 2000) && e2.closeReason.contains("cerró"), "CLOSE de la app => onClosed una vez: " + e2.closeReason);
        f2.close();

        // otro equipo abre otra app en el Chromecast
        FakeReceiver f3 = new FakeReceiver(ks);
        Events e3 = new Events();
        CastClient c3 = new CastClient("127.0.0.1", f3.port(), e3);
        c3.start();
        check(waitUntil(() -> e3.has("ready"), 4000), "tercera conexión lista");
        f3.sendStatus(null, null);
        check(waitUntil(() -> e3.closed.get() == 1, 2000) && e3.closeReason.contains("Otro"), "app reemplazada por otro equipo => onClosed: " + e3.closeReason);
        f3.close();

        // el Chromecast rechaza abrir la app
        FakeReceiver f4 = new FakeReceiver(ks);
        f4.launchError = true;
        Events e4 = new Events();
        new CastClient("127.0.0.1", f4.port(), e4).start();
        check(waitUntil(() -> e4.closed.get() == 1, 3000) && !e4.has("ready"), "LAUNCH_ERROR => onClosed, sin onReady");
        f4.close();

        // nadie escucha en esa dirección
        ServerSocket tmp = new ServerSocket(0);
        int dead = tmp.getLocalPort();
        tmp.close();
        Events e5 = new Events();
        new CastClient("127.0.0.1", dead, e5).start();
        check(waitUntil(() -> e5.closed.get() == 1, 4000) && e5.closeReason.contains("No se pudo conectar"), "puerto cerrado => onClosed con mensaje claro: " + e5.closeReason);
    }

    static void controllerTests(String ks) throws Exception {
        System.out.println("--- controlador (Chromecast + puente de video) ---");
        FakeReceiver fake = new FakeReceiver(ks);
        Events ev = new Events();
        CastController cc = CastController.shared();
        cc.setListener(ev);
        final AtomicInteger hook = new AtomicInteger();
        cc.setCloseHook(new Runnable() {
            public void run() {
                hook.incrementAndGet();
            }
        });
        check(!cc.isReady() && !cc.play("http://x/a.m3u8", null, "x"), "sin conexión, play() devuelve false");
        cc.connect("127.0.0.1", fake.port(), "Sala");
        check(waitUntil(() -> cc.isReady(), 5000) && ev.has("ready:Sala"), "connect() => listo, con el nombre del equipo");
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Referer", "https://tele.example/");
        check(cc.play(base() + "/live/master.m3u8", headers, "Telefe"), "play() acepta el canal");
        check(waitUntil(() -> fake.of("LOAD").size() == 1, 3000), "el Chromecast recibe LOAD");
        Map<String, Object> lj = MiniJson.asMap(MiniJson.parse(fake.of("LOAD").get(0).payload));
        String contentId = MiniJson.str(MiniJson.asMap(lj.get("media")).get("contentId"));
        check(contentId.startsWith("http://127.0.0.1:") && contentId.contains("/p/") && !contentId.contains("live%2Fmaster") == false,
                "contentId apunta al puente del celular, no al origen: " + contentId.substring(0, 50) + "…");
        check("application/x-mpegURL".equals(MiniJson.str(MiniJson.asMap(lj.get("media")).get("contentType"))), "tipo HLS para .m3u8");
        Http viaProxy = get(contentId, "GET");
        check(viaProxy.code == 200 && "*".equals(viaProxy.acao) && new String(viaProxy.body, "UTF-8").contains("/p/"),
                "pidiendo ese contentId (como lo haría el Chromecast) sale la lista reescrita y con CORS");
        check("https://tele.example/".equals(lastHeaders.get("Referer")), "y el origen recibe el Referer del canal");
        check(waitUntil(() -> ev.has("playing"), 2000), "onPlaying cuando el Chromecast empieza a reproducir");
        check(cc.lastUrl().equals(base() + "/live/master.m3u8"), "recuerda el último canal enviado");

        check(cc.play("http://srv/live/abc.ts", null, "TS") && waitUntil(() -> fake.of("LOAD").size() == 2, 2000)
                && "video/mp2t".equals(MiniJson.str(MiniJson.asMap(MiniJson.asMap(MiniJson.parse(fake.of("LOAD").get(1).payload)).get("media")).get("contentType"))),
                "un .ts directo se manda como video/mp2t");

        float v = cc.changeVolume(-0.05f);
        check(Math.abs(v - 0.95f) < 0.001 && waitUntil(() -> Math.abs(fake.volume - 0.95) < 0.001, 2000), "volumen: 100% - 5% = 95% en el Chromecast");

        fake.failLoadsContaining = "rechazado";
        cc.play("http://srv/rechazado.m3u8", null, "Malo");
        check(waitUntil(() -> ev.has("failed:LOAD_FAILED"), 2000), "el rechazo del Chromecast llega a la pantalla");

        fake.send(CastClient.NS_CONNECTION, "web-5", "{\"type\":\"CLOSE\"}");
        check(waitUntil(() -> ev.closed.get() == 1 && !cc.isConnected(), 2000) && hook.get() == 1,
                "si el Chromecast cierra: onClosed, queda desconectado y corre el hook del servicio");
        fake.close();

        // stop() a propósito
        FakeReceiver f2 = new FakeReceiver(ks);
        Events e2 = new Events();
        cc.setListener(e2);
        cc.connect("127.0.0.1", f2.port(), "Cuarto");
        check(waitUntil(() -> cc.isReady(), 5000), "segunda transmisión lista");
        cc.play(base() + "/live/master.m3u8", null, "Otro");
        check(waitUntil(() -> f2.of("LOAD").size() == 1, 2000), "LOAD enviado");
        String served = MiniJson.str(MiniJson.asMap(MiniJson.asMap(MiniJson.parse(f2.of("LOAD").get(0).payload)).get("media")).get("contentId"));
        cc.stop();
        check(waitUntil(() -> f2.of("STOP").size() == 1, 2000) && !cc.isConnected() && hook.get() == 2, "stop(): STOP al Chromecast, desconecta y corre el hook");
        check(e2.closed.get() == 1 && "Transmisión detenida".equals(e2.closeReason), "stop() avisa a la pantalla una sola vez (ej. al cortar desde la notificación)");
        boolean refused;
        try {
            get(served, "GET");
            refused = false;
        } catch (IOException e) {
            refused = true;
        }
        check(refused, "stop() también apaga el servidor de video del celular");
        f2.close();
        cc.setListener(null);
        cc.setCloseHook(null);
    }
}
