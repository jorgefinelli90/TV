package app.tvcanales;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Pausar y volver atrás en vivo. Sin Android adentro: se prueba en la JVM.
 *
 * <p>Mientras se mira un canal HLS, un grabador baja los segmentos del vivo (los mismos pedacitos de pocos segundos que
 * baja el reproductor) a una carpeta de la app y guarda hasta 30 minutos. Para mirar "atrás", un servidor chiquito en el
 * propio equipo (127.0.0.1, nadie de afuera lo ve) le arma al reproductor una lista "en vivo con retraso": empieza en el
 * segmento elegido y va sumando uno por cada segmento que pasa, como si fuera el vivo de hace un rato. Así el reproductor
 * de Android lo trata igual que cualquier canal en vivo (lo que ya sabe hacer bien), sin depender de que sepa adelantar o
 * atrasar dentro de un vivo, cosa que muchos equipos no hacen.
 *
 * <p>Al volver al vivo se deja de usar el servidor y se mira la señal original de nuevo. Al cambiar de canal se borra todo.
 */
public final class Timeshift {

    // ------------------------------------------------------------------ lectura de listas HLS (sin red)

    /** Una calidad de una lista maestra. */
    public static final class Variant {
        public final long bandwidth;
        public final String url;

        Variant(long bandwidth, String url) {
            this.bandwidth = bandwidth;
            this.url = url;
        }
    }

    /** Un segmento de una lista de medios, con su número de secuencia. */
    public static final class Entry {
        public final long seq;
        public final double duration;
        public final String url;
        public final boolean discontinuity;
        /** La línea #EXT-X-KEY vigente (con la dirección absoluta), o null si no hay cifrado. */
        public final String keyLine;
        /** La dirección del segmento de inicio (#EXT-X-MAP) vigente, o null. */
        public final String mapUrl;

        Entry(long seq, double duration, String url, boolean discontinuity, String keyLine, String mapUrl) {
            this.seq = seq;
            this.duration = duration;
            this.url = url;
            this.discontinuity = discontinuity;
            this.keyLine = keyLine;
            this.mapUrl = mapUrl;
        }
    }

    /** Lo que se leyó de una lista de medios. */
    public static final class Media {
        public double targetDuration = 6;
        public boolean endList;
        /** true si usa algo que el grabador no sabe guardar (por ejemplo, pedazos de un mismo archivo). */
        public boolean unsupported;
        public String unsupportedWhy;
        public final List<Entry> entries = new ArrayList<Entry>();
    }

    public static boolean isMaster(String text) {
        return text != null && text.contains("#EXT-X-STREAM-INF");
    }

    /** Las calidades de una lista maestra (direcciones ya absolutas). */
    public static List<Variant> parseMaster(String text, String base) {
        List<Variant> out = new ArrayList<Variant>();
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (!l.startsWith("#EXT-X-STREAM-INF")) {
                continue;
            }
            long bw = attrLong(l, "BANDWIDTH");
            for (int j = i + 1; j < lines.length; j++) {
                String u = lines[j].trim();
                if (u.length() == 0 || u.startsWith("#")) {
                    continue;
                }
                out.add(new Variant(bw, resolve(base, u)));
                break;
            }
        }
        return out;
    }

    /** true si la lista maestra trae el audio aparte (el grabador guardaría solo la imagen). */
    public static boolean separateAudio(String master) {
        for (String l : master.split("\r?\n")) {
            String t = l.trim();
            if (t.startsWith("#EXT-X-MEDIA:") && t.contains("TYPE=AUDIO") && t.contains("URI=")) {
                return true;
            }
        }
        return false;
    }

    /** La calidad más alta que no pase de [maxBandwidth]; si todas pasan, la más baja. */
    public static Variant pick(List<Variant> vs, long maxBandwidth) {
        Variant best = null;
        Variant lowest = null;
        for (Variant v : vs) {
            if (lowest == null || v.bandwidth < lowest.bandwidth) {
                lowest = v;
            }
            if (v.bandwidth <= maxBandwidth && (best == null || v.bandwidth > best.bandwidth)) {
                best = v;
            }
        }
        return best != null ? best : lowest;
    }

    /** Lee una lista de medios (direcciones ya absolutas). */
    public static Media parseMedia(String text, String base) {
        Media m = new Media();
        long seq = 0;
        double dur = -1;
        boolean disc = false;
        String key = null;
        String map = null;
        for (String raw : text.split("\r?\n")) {
            String l = raw.trim();
            if (l.length() == 0) {
                continue;
            }
            if (l.startsWith("#EXT-X-TARGETDURATION:")) {
                m.targetDuration = parseDouble(l.substring(22), 6);
            } else if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                seq = (long) parseDouble(l.substring(22), 0);
            } else if (l.startsWith("#EXTINF:")) {
                String v = l.substring(8);
                int comma = v.indexOf(',');
                dur = parseDouble(comma >= 0 ? v.substring(0, comma) : v, 0);
            } else if (l.startsWith("#EXT-X-DISCONTINUITY") && !l.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE")) {
                disc = true;
            } else if (l.startsWith("#EXT-X-KEY:")) {
                key = l.contains("METHOD=NONE") ? null : absolutizeUri(l, base);
                if (key != null && !l.contains("METHOD=AES-128")) {
                    m.unsupported = true; // SAMPLE-AES y demás: el reproductor no lo sabe abrir desde acá
                    m.unsupportedWhy = "cifrado";
                }
            } else if (l.startsWith("#EXT-X-MAP:")) {
                String u = attr(l, "URI");
                map = u == null ? null : resolve(base, u);
                if (l.contains("BYTERANGE")) {
                    m.unsupported = true;
                    m.unsupportedWhy = "segmentos por partes";
                }
            } else if (l.startsWith("#EXT-X-BYTERANGE")) {
                m.unsupported = true;
                m.unsupportedWhy = "segmentos por partes";
            } else if (l.startsWith("#EXT-X-ENDLIST")) {
                m.endList = true;
            } else if (!l.startsWith("#")) {
                m.entries.add(new Entry(seq, dur > 0 ? dur : m.targetDuration, resolve(base, l), disc, key, map));
                seq++;
                dur = -1;
                disc = false;
            }
        }
        return m;
    }

    static String resolve(String base, String u) {
        try {
            return new URL(new URL(base), u).toString();
        } catch (Exception e) {
            return u;
        }
    }

    private static String absolutizeUri(String line, String base) {
        String u = attr(line, "URI");
        if (u == null) {
            return line;
        }
        return line.replace("URI=\"" + u + "\"", "URI=\"" + resolve(base, u) + "\"");
    }

    static String attr(String line, String name) {
        int i = line.indexOf(name + "=\"");
        if (i < 0) {
            return null;
        }
        int start = i + name.length() + 2;
        int end = line.indexOf('"', start);
        return end < 0 ? null : line.substring(start, end);
    }

    private static long attrLong(String line, String name) {
        int i = line.indexOf(name + "=");
        while (i > 0 && line.charAt(i - 1) != ':' && line.charAt(i - 1) != ',') { // AVERAGE-BANDWIDTH no es BANDWIDTH
            i = line.indexOf(name + "=", i + 1);
        }
        if (i < 0) {
            return 0;
        }
        int start = i + name.length() + 1;
        int end = start;
        while (end < line.length() && Character.isDigit(line.charAt(end))) {
            end++;
        }
        try {
            return Long.parseLong(line.substring(start, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double parseDouble(String s, double def) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ lo grabado

    /** Un segmento ya guardado en el equipo. [start] es su comienzo en segundos desde que empezó la grabación. */
    public static final class Segment {
        public final long seq;
        public final double duration;
        public final double start;
        public final File file;
        public final long bytes;
        public final boolean discontinuity;
        public final String keyLine;
        /** Número del segmento de inicio guardado (-1 si no hay). */
        public final int mapId;
        final String ext;

        Segment(long seq, double duration, double start, File file, long bytes, boolean discontinuity, String keyLine,
                int mapId, String ext) {
            this.seq = seq;
            this.duration = duration;
            this.start = start;
            this.file = file;
            this.bytes = bytes;
            this.discontinuity = discontinuity;
            this.keyLine = keyLine;
            this.mapId = mapId;
            this.ext = ext;
        }

        public double end() {
            return start + duration;
        }
    }

    /**
     * La lista "en vivo con retraso" que se le da al reproductor: arranca en el segmento [fromSeq], los tres primeros
     * se muestran de entrada y después se suma uno por cada segmento que pasa ([elapsed] segundos desde que se armó).
     * Se muestran como mucho [window] a la vez, como un vivo cualquiera. [prefix] va delante de cada archivo.
     */
    public static String delayedPlaylist(List<Segment> segs, long fromSeq, double elapsed, int window, String prefix) {
        int from = -1;
        for (int i = 0; i < segs.size(); i++) {
            if (segs.get(i).seq >= fromSeq) {
                from = i;
                break;
            }
        }
        if (from < 0) {
            from = Math.max(0, segs.size() - 3);
        }
        int last = from;
        if (!segs.isEmpty()) {
            double lead = 0;
            int head = Math.min(segs.size(), from + 3);
            for (int i = from; i < head; i++) {
                lead += segs.get(i).duration;
            }
            double limit = segs.get(from).start + lead + Math.max(0, elapsed);
            last = head - 1;
            // cada segmento aparece cuando ya pasó lo que dura (como en un vivo de verdad)
            while (last + 1 < segs.size() && segs.get(last + 1).end() <= limit + 1e-6) {
                last++;
            }
        }
        int first = Math.max(from, last - window + 1);
        double target = 1;
        boolean anyMap = false;
        for (int i = first; i <= last && i < segs.size(); i++) {
            target = Math.max(target, Math.ceil(segs.get(i).duration));
            anyMap |= segs.get(i).mapId >= 0;
        }
        int discSeq = 0;
        for (int i = from; i < first; i++) {
            if (segs.get(i).discontinuity && i > from) {
                discSeq++;
            }
        }
        StringBuilder b = new StringBuilder(1024);
        b.append("#EXTM3U\n#EXT-X-VERSION:").append(anyMap ? 6 : 3).append('\n');
        b.append("#EXT-X-TARGETDURATION:").append((long) target).append('\n');
        b.append("#EXT-X-MEDIA-SEQUENCE:").append(segs.isEmpty() ? 0 : segs.get(first).seq).append('\n');
        b.append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(discSeq).append('\n');
        String key = null;
        int map = -1;
        for (int i = first; i <= last && i < segs.size(); i++) {
            Segment s = segs.get(i);
            if (i > first && s.discontinuity) {
                b.append("#EXT-X-DISCONTINUITY\n");
            }
            if (s.mapId >= 0 && s.mapId != map) {
                b.append("#EXT-X-MAP:URI=\"").append(prefix).append("map").append(s.mapId).append(".mp4\"\n");
                map = s.mapId;
            }
            String k = s.keyLine;
            if (k == null ? key != null : !k.equals(key)) {
                b.append(k == null ? "#EXT-X-KEY:METHOD=NONE" : k).append('\n');
                key = k;
            }
            b.append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.duration));
            b.append(prefix).append('s').append(s.seq).append(s.ext).append('\n');
        }
        return b.toString();
    }

    /** El segmento que contiene el segundo [t] de la grabación (el primero o el último si queda afuera); null si no hay. */
    public static Segment segmentAt(List<Segment> segs, double t) {
        if (segs.isEmpty()) {
            return null;
        }
        if (t <= segs.get(0).start) {
            return segs.get(0);
        }
        for (Segment s : segs) {
            if (t < s.end()) {
                return s;
            }
        }
        return segs.get(segs.size() - 1);
    }

    /** "−1:05", "−12:30": cuánto atrás del vivo se está mirando. */
    public static String formatDelay(double seconds) {
        long s = Math.max(0, Math.round(seconds));
        return String.format(Locale.US, "−%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ el grabador

    /** Hasta cuánto se guarda. */
    public static final double MAX_SECONDS = 30 * 60;
    /** Segmentos que se bajan de entrada (lo que el reproductor ya está mostrando o está por mostrar). */
    static final int INITIAL_SEGMENTS = 6;
    /** Segmentos visibles a la vez en la lista con retraso. */
    public static final int WINDOW = 8;

    private final File dir;
    private final Map<String, String> headers;
    private final long maxBytes;
    private final long maxBandwidth;
    private final List<Segment> segs = new ArrayList<Segment>();
    private final Map<String, Integer> maps = new HashMap<String, Integer>();
    private final List<File> mapFiles = new ArrayList<File>();
    private volatile boolean running;
    private volatile String error;
    private volatile String sourceUrl;
    private long totalBytes;
    private double nextStart;
    private long lastSeq = Long.MIN_VALUE;
    private volatile double targetDuration = 6;
    private Thread thread;

    private ServerSocket server;
    private final String token;
    private volatile long sessionSeq = -1;
    private volatile long sessionStartedAt;

    /**
     * [dir]: carpeta propia (se vacía); [headers]: las cabeceras del canal (Referer, User-Agent); [maxBytes]: tope de
     * espacio; [maxBandwidth]: calidad máxima a guardar (bits por segundo).
     */
    public Timeshift(File dir, Map<String, String> headers, long maxBytes, long maxBandwidth) {
        this.dir = dir;
        this.headers = headers == null ? new HashMap<String, String>() : new HashMap<String, String>(headers);
        this.maxBytes = maxBytes;
        this.maxBandwidth = maxBandwidth;
        this.token = Long.toHexString(new Random().nextLong() & 0xffffffffffffL);
    }

    /** Empieza a grabar el vivo de [url] (lista maestra o de medios) en segundo plano. */
    public synchronized void start(final String url) {
        if (running) {
            return;
        }
        running = true;
        sourceUrl = url;
        wipe(dir);
        dir.mkdirs();
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                record(url);
            }
        }, "grabador");
        thread.setDaemon(true);
        thread.start();
    }

    public boolean isRunning() {
        return running;
    }

    /** null si anda bien; si no, por qué no se puede volver atrás en este canal. */
    public String error() {
        return error;
    }

    public String sourceUrl() {
        return sourceUrl;
    }

    /** Para todo y borra lo grabado. */
    public void stop() {
        running = false;
        Thread t = thread;
        if (t != null) {
            t.interrupt();
        }
        ServerSocket s;
        synchronized (this) {
            s = server;
            server = null;
        }
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // ya estaba cerrado
            }
        }
        synchronized (this) {
            segs.clear();
            totalBytes = 0;
        }
        wipe(dir);
    }

    /** Copia de lo grabado hasta ahora. */
    public synchronized List<Segment> segments() {
        return new ArrayList<Segment>(segs);
    }

    /** Segundos grabados disponibles. */
    public synchronized double seconds() {
        return segs.isEmpty() ? 0 : segs.get(segs.size() - 1).end() - segs.get(0).start;
    }

    /** Dónde termina lo grabado (el vivo), en segundos de la grabación. */
    public synchronized double edge() {
        return segs.isEmpty() ? 0 : segs.get(segs.size() - 1).end();
    }

    /** Dónde empieza lo grabado. */
    public synchronized double oldest() {
        return segs.isEmpty() ? 0 : segs.get(0).start;
    }

    /** Duración típica de un segmento. */
    public synchronized double segmentDuration() {
        return targetDuration;
    }

    /** true si ya se puede mirar hacia atrás (hay al menos un poco grabado y nada falló). */
    public synchronized boolean ready() {
        return error == null && segs.size() >= 2;
    }

    private void record(String url) {
        int failures = 0;
        try {
            String mediaUrl = url;
            String text = new String(get(url, 2 * 1024 * 1024), "UTF-8");
            if (isMaster(text)) {
                if (separateAudio(text)) {
                    error = "este canal trae el audio aparte";
                    running = false;
                    return;
                }
                Variant v = pick(parseMaster(text, url), maxBandwidth);
                if (v == null) {
                    error = "lista sin calidades";
                    running = false;
                    return;
                }
                mediaUrl = v.url;
                text = null;
            }
            boolean first = true;
            while (running) {
                try {
                    if (text == null) {
                        text = new String(get(mediaUrl, 2 * 1024 * 1024), "UTF-8");
                    }
                    Media m = parseMedia(text, mediaUrl);
                    text = null;
                    if (m.unsupported) {
                        error = "este canal usa " + m.unsupportedWhy;
                        running = false;
                        return;
                    }
                    if (m.endList) {
                        error = "no es un vivo";
                        running = false;
                        return;
                    }
                    if (!m.entries.isEmpty()) {
                        targetDuration = m.targetDuration;
                    }
                    List<Entry> todo = new ArrayList<Entry>();
                    for (Entry e : m.entries) {
                        if (e.seq > lastSeq) {
                            todo.add(e);
                        }
                    }
                    if (first && todo.size() > INITIAL_SEGMENTS) {
                        todo = todo.subList(todo.size() - INITIAL_SEGMENTS, todo.size());
                    }
                    first = false;
                    for (Entry e : todo) {
                        if (!running) {
                            return;
                        }
                        save(e);
                    }
                    failures = 0;
                } catch (IOException e) {
                    if (++failures >= 8) {
                        error = "se cortó la grabación";
                        running = false;
                        return;
                    }
                }
                Thread.sleep((long) Math.max(1000, Math.min(6000, targetDuration * 500)));
            }
        } catch (InterruptedException e) {
            // se paró
        } catch (Exception e) {
            error = "no se pudo grabar (" + e.getClass().getSimpleName() + ")";
            running = false;
        }
    }

    private void save(Entry e) throws IOException {
        int mapId = -1;
        if (e.mapUrl != null) {
            Integer known = maps.get(e.mapUrl);
            if (known == null) {
                byte[] init = get(e.mapUrl, 8 * 1024 * 1024);
                known = maps.size();
                File mf = new File(dir, "map" + known + ".mp4");
                write(mf, init);
                maps.put(e.mapUrl, known);
                mapFiles.add(mf);
            }
            mapId = known;
        }
        byte[] data = get(e.url, 40 * 1024 * 1024);
        String ext = extOf(e.url);
        File f = new File(dir, "s" + e.seq + ext);
        write(f, data);
        boolean disc = e.discontinuity || lastSeq != Long.MIN_VALUE && e.seq != lastSeq + 1;
        synchronized (this) {
            if (!running) {
                f.delete();
                return;
            }
            segs.add(new Segment(e.seq, e.duration, nextStart, f, data.length, disc && !segs.isEmpty(), e.keyLine, mapId,
                    ext));
            nextStart += e.duration;
            totalBytes += data.length;
            lastSeq = e.seq;
            while (segs.size() > 3 && (seconds() > MAX_SECONDS || totalBytes > maxBytes)) {
                Segment old = segs.remove(0);
                totalBytes -= old.bytes;
                old.file.delete();
            }
        }
    }

    static String extOf(String url) {
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        if (dot > slash && path.length() - dot <= 5) {
            String e = path.substring(dot).toLowerCase(Locale.ROOT);
            if (e.equals(".ts") || e.equals(".aac") || e.equals(".m4s") || e.equals(".mp4") || e.equals(".m4a")
                    || e.equals(".m4v") || e.equals(".mp3")) {
                return e;
            }
        }
        return ".ts";
    }

    private byte[] get(String url, int max) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(true);
            for (Map.Entry<String, String> h : headers.entrySet()) {
                c.setRequestProperty(h.getKey(), h.getValue());
            }
            int code = c.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                if (out.size() > max) {
                    throw new IOException("demasiado grande");
                }
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
        } finally {
            out.close();
        }
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("no se pudo guardar");
        }
    }

    static void wipe(File d) {
        File[] fs = d.listFiles();
        if (fs != null) {
            for (File f : fs) {
                f.delete();
            }
        }
    }

    // ------------------------------------------------------------------ el servidor para el reproductor

    /**
     * Dirección de una lista "en vivo con retraso" que arranca en el segmento que contiene el segundo [t] de la
     * grabación. Cada llamada empieza una sesión nueva (la anterior deja de crecer). null si no se puede.
     */
    public String playFrom(double t) {
        Segment s;
        synchronized (this) {
            s = segmentAt(segs, t);
        }
        if (s == null || !ensureServer()) {
            return null;
        }
        sessionSeq = s.seq;
        sessionStartedAt = System.currentTimeMillis();
        int port;
        synchronized (this) {
            if (server == null) {
                return null;
            }
            port = server.getLocalPort();
        }
        return "http://127.0.0.1:" + port + "/" + token + "/p" + s.seq + "-" + sessionStartedAt + ".m3u8";
    }

    /** Segundo de la grabación donde arrancó la sesión actual. */
    public synchronized double sessionStart() {
        for (Segment s : segs) {
            if (s.seq == sessionSeq) {
                return s.start;
            }
        }
        return segs.isEmpty() ? 0 : segs.get(0).start;
    }

    private boolean ensureServer() {
        synchronized (this) {
            if (server != null) {
                return true;
            }
            try {
                server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            } catch (IOException e) {
                return false;
            }
        }
        final ServerSocket s = server;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!s.isClosed()) {
                    try {
                        final Socket c = s.accept();
                        Thread w = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    c.setSoTimeout(15000);
                                    serve(c);
                                } catch (Exception ignored) {
                                    // pedido cortado
                                } finally {
                                    try {
                                        c.close();
                                    } catch (IOException ignored) {
                                        // nada
                                    }
                                }
                            }
                        }, "atras-pedido");
                        w.setDaemon(true);
                        w.start();
                    } catch (IOException e) {
                        // se cerró
                    }
                }
            }
        }, "atras-servidor");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private void serve(Socket c) throws IOException {
        InputStream in = c.getInputStream();
        StringBuilder head = new StringBuilder();
        int b;
        while ((b = in.read()) >= 0) {
            head.append((char) b);
            if (head.length() > 8192) {
                return;
            }
            int n = head.length();
            if (n >= 4 && head.charAt(n - 1) == '\n' && head.charAt(n - 2) == '\r' && head.charAt(n - 3) == '\n') {
                break;
            }
        }
        String[] lines = head.toString().split("\r\n");
        String[] req = lines[0].split(" ");
        OutputStream out = c.getOutputStream();
        if (req.length < 2 || !(req[0].equals("GET") || req[0].equals("HEAD"))) {
            status(out, 405, "text/plain", 0, null);
            return;
        }
        boolean headOnly = req[0].equals("HEAD");
        String path = req[1];
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        String prefix = "/" + token + "/";
        if (!path.startsWith(prefix)) {
            status(out, 404, "text/plain", 0, null);
            return;
        }
        String name = path.substring(prefix.length());
        if (name.startsWith("p") && name.endsWith(".m3u8")) {
            String body;
            synchronized (this) {
                double elapsed = (System.currentTimeMillis() - sessionStartedAt) / 1000.0;
                body = delayedPlaylist(segs, sessionSeq, elapsed, WINDOW, "");
            }
            byte[] bytes = body.getBytes("UTF-8");
            status(out, 200, "application/vnd.apple.mpegurl", bytes.length, null);
            if (!headOnly) {
                out.write(bytes);
            }
            return;
        }
        File f = null;
        String type = "video/mp2t";
        if (name.startsWith("map") && name.endsWith(".mp4")) {
            File cand = new File(dir, name);
            if (mapFiles.contains(cand)) {
                f = cand;
                type = "video/mp4";
            }
        } else if (name.startsWith("s")) {
            synchronized (this) {
                for (Segment s : segs) {
                    if (name.equals("s" + s.seq + s.ext)) {
                        f = s.file;
                        type = s.ext.equals(".ts") ? "video/mp2t" : s.ext.equals(".aac") ? "audio/aac" : "video/mp4";
                        break;
                    }
                }
            }
        }
        if (f == null || !f.isFile()) {
            status(out, 404, "text/plain", 0, null);
            return;
        }
        long len = f.length();
        long from = 0;
        long to = len - 1;
        String range = null;
        for (String l : lines) {
            if (l.toLowerCase(Locale.ROOT).startsWith("range: bytes=")) {
                range = l.substring(13).trim();
            }
        }
        boolean partial = false;
        if (range != null) {
            int dash = range.indexOf('-');
            try {
                if (dash > 0) {
                    from = Long.parseLong(range.substring(0, dash));
                    if (dash < range.length() - 1) {
                        to = Math.min(to, Long.parseLong(range.substring(dash + 1)));
                    }
                    partial = from <= to && from < len;
                }
            } catch (NumberFormatException ignored) {
                from = 0;
            }
            if (!partial) {
                from = 0;
                to = len - 1;
            }
        }
        status(out, partial ? 206 : 200, type, to - from + 1,
                partial ? "Content-Range: bytes " + from + "-" + to + "/" + len + "\r\n" : null);
        if (headOnly) {
            return;
        }
        FileInputStream fin = new FileInputStream(f);
        try {
            long skipped = 0;
            while (skipped < from) {
                long s = fin.skip(from - skipped);
                if (s <= 0) {
                    break;
                }
                skipped += s;
            }
            byte[] buf = new byte[32 * 1024];
            long left = to - from + 1;
            int n;
            while (left > 0 && (n = fin.read(buf, 0, (int) Math.min(buf.length, left))) >= 0) {
                out.write(buf, 0, n);
                left -= n;
            }
        } finally {
            fin.close();
        }
    }

    private static void status(OutputStream out, int code, String type, long len, String extra) throws IOException {
        String text = code == 200 ? "OK" : code == 206 ? "Partial Content" : code == 404 ? "Not Found" : "Error";
        String h = "HTTP/1.1 " + code + " " + text + "\r\nContent-Type: " + type + "\r\nContent-Length: " + len
                + "\r\nAccept-Ranges: bytes\r\nCache-Control: no-cache\r\nConnection: close\r\n"
                + (extra != null ? extra : "") + "\r\n";
        out.write(h.getBytes("UTF-8"));
    }
}
