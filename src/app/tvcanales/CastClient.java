package app.tvcanales;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Cliente mínimo del protocolo Cast (CASTV2) para mandar video a un Chromecast, sin el SDK de Google.
 *
 * Qué hace: conecta por TLS al puerto 8009, abre el "Default Media Receiver" del Chromecast y le manda
 * LOAD con la dirección del video. Mantiene el latido (PING/PONG) y avisa los cambios de estado.
 *
 * El certificado del Chromecast es propio (autofirmado), por eso no se valida: es un equipo de la red local.
 * Todos los callbacks llegan en hilos propios, no en el hilo principal.
 */
public final class CastClient implements CastTarget {

    public interface Listener {
        /** La app receptora está abierta y conectada: ya se puede cargar video. */
        void onReady();

        /** Estado del reproductor del Chromecast: PLAYING, BUFFERING, PAUSED o IDLE. */
        void onMedia(String state, String idleReason);

        /** El Chromecast no pudo cargar o reproducir lo último que se le mandó. */
        void onLoadFailed(String why);

        void onVolume(float level, boolean muted);

        /** Se cortó la conexión (una sola vez). */
        void onClosed(String reason);
    }

    public static final String APP_ID = "CC1AD845"; // Default Media Receiver
    public static final String NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    public static final String NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    public static final String NS_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    public static final String NS_MEDIA = "urn:x-cast:com.google.cast.media";
    static final String SENDER = "sender-0";
    static final String RECEIVER = "receiver-0";

    static final int CONNECT_TIMEOUT_MS = 6000;
    static final int READY_TIMEOUT_MS = 15000;
    static final int PING_EVERY_MS = 5000;
    static final int SILENCE_LIMIT_MS = 20000;
    static final int MAX_FRAME = 1 << 20;

    private final String host;
    private final int port;
    private final Listener listener;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object sendLock = new Object();
    private final Object stateLock = new Object();

    private ScheduledExecutorService timers;
    private SSLSocket socket;
    private DataOutputStream out;
    private volatile String localAddress;
    private volatile boolean ready;
    private volatile long lastRx;
    private volatile float volume = -1f;
    private String transportId;
    private String sessionId;
    private int requestId = 1;

    // lo último que se pidió cargar mientras la app receptora todavía abría
    private String pendingUrl;
    private String pendingType;
    private String pendingTitle;

    public CastClient(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    // ------------------------------------------------------------------ API

    /** Conecta en segundo plano. El resultado llega por Listener (onReady u onClosed). */
    public void start() {
        timers = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "cast-timers");
                t.setDaemon(true);
                return t;
            }
        });
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                runConnection();
            }
        }, "cast-reader");
        t.setDaemon(true);
        t.start();
    }

    public boolean isReady() {
        return ready && !closed.get();
    }

    /** Dirección propia que usa para hablar con el Chromecast (es la que él puede alcanzar). */
    public String localAddress() {
        return localAddress;
    }

    public float volume() {
        return volume;
    }

    /** Carga un video en vivo. Si la app receptora todavía abre, queda pendiente y se manda al estar lista. */
    public void load(String url, String contentType, String title) {
        synchronized (stateLock) {
            if (!ready) {
                pendingUrl = url;
                pendingType = contentType;
                pendingTitle = title;
                return;
            }
        }
        sendLoad(url, contentType, title);
    }

    public void setVolume(float level) {
        float v = Math.max(0f, Math.min(1f, level));
        volume = v;
        send(NS_RECEIVER, RECEIVER, "{\"type\":\"SET_VOLUME\",\"requestId\":" + nextId()
                + ",\"volume\":{\"level\":" + v + "}}");
    }

    /** Cierra la app receptora del Chromecast y la conexión. No avisa por onClosed (lo pidió quien llama). */
    public void stop() {
        String sid;
        synchronized (stateLock) {
            sid = sessionId;
        }
        if (isReady() && sid != null) {
            send(NS_RECEIVER, RECEIVER, "{\"type\":\"STOP\",\"requestId\":" + nextId()
                    + ",\"sessionId\":" + MiniJson.quote(sid) + "}");
        }
        shutdown();
    }

    /** Corta la conexión sin avisar a nadie. */
    public void shutdown() {
        closed.set(true);
        closeQuietly();
    }

    // ------------------------------------------------------------------ conexión

    private void runConnection() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[] {new TrustAll()}, null);
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket();
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            s.setSoTimeout(SILENCE_LIMIT_MS + 5000);
            s.setTcpNoDelay(true);
            s.startHandshake();
            socket = s;
            out = new DataOutputStream(s.getOutputStream());
            localAddress = s.getLocalAddress().getHostAddress();
        } catch (Exception e) {
            fail("No se pudo conectar con el Chromecast (" + host + ")");
            return;
        }
        if (closed.get()) {
            closeQuietly();
            return;
        }
        lastRx = System.currentTimeMillis();

        timers.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                send(NS_HEARTBEAT, RECEIVER, "{\"type\":\"PING\"}");
                if (System.currentTimeMillis() - lastRx > SILENCE_LIMIT_MS) {
                    fail("Se perdió la conexión con el Chromecast");
                }
            }
        }, PING_EVERY_MS, PING_EVERY_MS, TimeUnit.MILLISECONDS);
        timers.schedule(new Runnable() {
            @Override
            public void run() {
                if (!ready) {
                    fail("El Chromecast no respondió");
                }
            }
        }, READY_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        send(NS_CONNECTION, RECEIVER, "{\"type\":\"CONNECT\"}");
        send(NS_RECEIVER, RECEIVER, "{\"type\":\"LAUNCH\",\"appId\":\"" + APP_ID + "\",\"requestId\":" + nextId() + "}");

        try {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            while (!closed.get()) {
                int len = in.readInt();
                if (len <= 0 || len > MAX_FRAME) {
                    throw new IOException("mensaje inválido");
                }
                byte[] buf = new byte[len];
                in.readFully(buf);
                lastRx = System.currentTimeMillis();
                Msg m = decode(buf);
                if (m != null) {
                    handle(m);
                }
            }
        } catch (Exception e) {
            fail("Se cortó la conexión con el Chromecast");
        }
    }

    private void handle(Msg m) {
        Map<String, Object> j = MiniJson.asMap(MiniJson.parse(m.payload));
        if (j == null) {
            return;
        }
        String type = MiniJson.str(j.get("type"));
        if (type == null) {
            return;
        }
        if (NS_HEARTBEAT.equals(m.ns)) {
            if ("PING".equals(type)) {
                send(NS_HEARTBEAT, m.source, "{\"type\":\"PONG\"}");
            }
        } else if (NS_CONNECTION.equals(m.ns)) {
            if ("CLOSE".equals(type)) {
                String tid;
                synchronized (stateLock) {
                    tid = transportId;
                }
                fail(tid != null && tid.equals(m.source)
                        ? "La transmisión se cerró en el Chromecast" : "El Chromecast cerró la conexión");
            }
        } else if (NS_RECEIVER.equals(m.ns)) {
            handleReceiver(type, j);
        } else if (NS_MEDIA.equals(m.ns)) {
            handleMedia(type, j);
        }
    }

    private void handleReceiver(String type, Map<String, Object> j) {
        if ("LAUNCH_ERROR".equals(type) || "INVALID_REQUEST".equals(type)) {
            fail("El Chromecast no pudo abrir el reproductor");
            return;
        }
        if (!"RECEIVER_STATUS".equals(type)) {
            return;
        }
        Map<String, Object> status = MiniJson.asMap(j.get("status"));
        if (status == null) {
            return;
        }
        Map<String, Object> vol = MiniJson.asMap(status.get("volume"));
        if (vol != null && vol.get("level") instanceof Double) {
            volume = ((Double) vol.get("level")).floatValue();
            listener.onVolume(volume, Boolean.TRUE.equals(vol.get("muted")));
        }
        List<Object> apps = MiniJson.asList(status.get("applications"));
        String tid = null;
        String sid = null;
        if (apps != null) {
            for (int i = 0; i < apps.size(); i++) {
                Map<String, Object> a = MiniJson.asMap(apps.get(i));
                if (a != null && APP_ID.equals(MiniJson.str(a.get("appId")))) {
                    tid = MiniJson.str(a.get("transportId"));
                    sid = MiniJson.str(a.get("sessionId"));
                }
            }
        }
        boolean becameReady = false;
        String url = null;
        String ctype = null;
        String title = null;
        synchronized (stateLock) {
            if (!ready) {
                if (tid != null && sid != null) {
                    transportId = tid;
                    sessionId = sid;
                    ready = true;
                    becameReady = true;
                    url = pendingUrl;
                    ctype = pendingType;
                    title = pendingTitle;
                    pendingUrl = null;
                }
            } else if (!sameSession(sid)) {
                // otro equipo abrió otra app en el Chromecast: ya no es nuestro
                tid = null;
            }
        }
        if (becameReady) {
            send(NS_CONNECTION, tid, "{\"type\":\"CONNECT\"}");
            listener.onReady();
            if (url != null) {
                sendLoad(url, ctype, title);
            }
        } else if (ready && tid == null) {
            fail("Otro dispositivo tomó el Chromecast");
        }
    }

    private boolean sameSession(String sid) {
        return sid != null && sid.equals(sessionId);
    }

    private void handleMedia(String type, Map<String, Object> j) {
        if ("MEDIA_STATUS".equals(type)) {
            List<Object> list = MiniJson.asList(j.get("status"));
            if (list == null || list.isEmpty()) {
                return;
            }
            Map<String, Object> st = MiniJson.asMap(list.get(0));
            if (st == null) {
                return;
            }
            String state = MiniJson.str(st.get("playerState"));
            String idle = MiniJson.str(st.get("idleReason"));
            if (state == null) {
                return;
            }
            if ("IDLE".equals(state) && "ERROR".equals(idle)) {
                listener.onLoadFailed("ERROR");
            } else {
                listener.onMedia(state, idle);
            }
        } else if ("LOAD_FAILED".equals(type)
                || "INVALID_REQUEST".equals(type) || "INVALID_PLAYER_STATE".equals(type)) {
            // (LOAD_CANCELLED no cuenta: pasa cuando se cambia de canal antes de que cargue el anterior)
            listener.onLoadFailed(type);
        }
    }

    // ------------------------------------------------------------------ envío

    private void sendLoad(String url, String contentType, String title) {
        String sid;
        String tid;
        synchronized (stateLock) {
            sid = sessionId;
            tid = transportId;
        }
        String payload = "{\"type\":\"LOAD\",\"requestId\":" + nextId()
                + ",\"sessionId\":" + MiniJson.quote(sid)
                + ",\"autoplay\":true,\"currentTime\":0"
                + ",\"media\":{\"contentId\":" + MiniJson.quote(url)
                + ",\"contentType\":" + MiniJson.quote(contentType)
                + ",\"streamType\":\"LIVE\""
                + ",\"metadata\":{\"metadataType\":0,\"title\":" + MiniJson.quote(title == null ? "" : title) + "}}}";
        send(NS_MEDIA, tid, payload);
    }

    private synchronized int nextId() {
        return ++requestId;
    }

    private void send(String ns, String dest, String payload) {
        byte[] data = encode(SENDER, dest, ns, payload);
        try {
            synchronized (sendLock) {
                if (out == null || closed.get()) {
                    return;
                }
                out.writeInt(data.length);
                out.write(data);
                out.flush();
            }
        } catch (IOException e) {
            fail("Se cortó la conexión con el Chromecast");
        }
    }

    private void fail(String reason) {
        if (closed.getAndSet(true)) {
            return;
        }
        closeQuietly();
        listener.onClosed(reason);
    }

    private void closeQuietly() {
        if (timers != null) {
            timers.shutdownNow();
        }
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }

    private static final class TrustAll implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    // ------------------------------------------------------------------ mensajes (protobuf CastMessage)

    public static final class Msg {
        public String source;
        public String dest;
        public String ns;
        public String payload;
    }

    /**
     * CastMessage: 1 protocol_version (varint, 0) · 2 source_id · 3 destination_id · 4 namespace
     * · 5 payload_type (varint, 0 = texto) · 6 payload_utf8.
     */
    public static byte[] encode(String source, String dest, String ns, String payload) {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(0x08);
            b.write(0x00);
            putString(b, 0x12, source);
            putString(b, 0x1a, dest);
            putString(b, 0x22, ns);
            b.write(0x28);
            b.write(0x00);
            putString(b, 0x32, payload);
            return b.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void putString(ByteArrayOutputStream b, int tag, String v) throws IOException {
        byte[] raw = v.getBytes("UTF-8");
        b.write(tag);
        putVarint(b, raw.length);
        b.write(raw);
    }

    private static void putVarint(ByteArrayOutputStream b, long v) {
        while (v >= 0x80) {
            b.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        b.write((int) v);
    }

    public static Msg decode(byte[] d) {
        Msg m = new Msg();
        int[] pos = {0};
        try {
            while (pos[0] < d.length) {
                long tag = getVarint(d, pos);
                int field = (int) (tag >>> 3);
                int wire = (int) (tag & 7);
                if (wire == 0) {
                    getVarint(d, pos);
                } else if (wire == 2) {
                    int len = (int) getVarint(d, pos);
                    if (len < 0 || pos[0] + len > d.length) {
                        return null;
                    }
                    String s = field == 7 ? null : new String(d, pos[0], len, "UTF-8");
                    pos[0] += len;
                    if (field == 2) {
                        m.source = s;
                    } else if (field == 3) {
                        m.dest = s;
                    } else if (field == 4) {
                        m.ns = s;
                    } else if (field == 6) {
                        m.payload = s;
                    }
                } else if (wire == 1) {
                    pos[0] += 8;
                } else if (wire == 5) {
                    pos[0] += 4;
                } else {
                    return null;
                }
            }
        } catch (Exception e) {
            return null;
        }
        return m.ns != null && m.payload != null ? m : null;
    }

    private static long getVarint(byte[] d, int[] pos) {
        long v = 0;
        int shift = 0;
        while (true) {
            int b = d[pos[0]++] & 0xFF;
            v |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return v;
            }
            shift += 7;
            if (shift > 63) {
                throw new IllegalStateException("varint");
            }
        }
    }
}
