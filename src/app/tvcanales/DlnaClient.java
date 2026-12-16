package app.tvcanales;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manda video a una TV (o cualquier reproductor) por DLNA / UPnP: servicio AVTransport
 * (SetAVTransportURI + Play + Stop + GetTransportInfo) y RenderingControl para el volumen.
 * Los pedidos van de a uno por un hilo propio, así nunca se bloquea la pantalla.
 */
public final class DlnaClient implements CastTarget {

    /** La TV contestó con un error UPnP (HTTP 500 con un código). */
    static final class Fault extends IOException {
        final int code;

        Fault(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    static final int POLL_MS = 2000;
    static final int CONNECT_MS = 4000;
    static final int READ_MS = 8000;
    private static final int MAX_POLL_FAILS = 4;

    private final String avUrl;
    private final String avType;
    private final String rcUrl;
    private final String rcType;
    private final CastClient.Listener listener;
    private final String host;
    private final int port;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile boolean ready;
    private volatile String localAddress;
    private volatile float volume = -1f;

    private ExecutorService io;
    private ScheduledExecutorService poller;
    private int loadSerial;

    // estado de lo último que se mandó (lo usa el sondeo de estado)
    private volatile boolean loading;
    private volatile boolean sawPlaying;
    private volatile boolean reportedPlaying;
    private volatile boolean reportedFail;
    private volatile boolean hasLoaded;
    private volatile boolean pollUnsupported;
    private int pollFails;

    public DlnaClient(String avUrl, String avType, String rcUrl, String rcType, CastClient.Listener listener) {
        this.avUrl = avUrl;
        this.avType = avType == null ? "urn:schemas-upnp-org:service:AVTransport:1" : avType;
        this.rcUrl = rcUrl;
        this.rcType = rcType == null ? "urn:schemas-upnp-org:service:RenderingControl:1" : rcType;
        this.listener = listener;
        String h = "";
        int p = 80;
        try {
            URL u = new URL(avUrl);
            h = u.getHost();
            p = u.getPort() > 0 ? u.getPort() : 80;
        } catch (IOException ignored) {
        }
        host = h;
        port = p;
    }

    private static ExecutorService single(final String name) {
        return Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                return t;
            }
        });
    }

    // ------------------------------------------------------------------ CastTarget

    @Override
    public void start() {
        io = single("dlna-io");
        poller = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dlna-poll");
                t.setDaemon(true);
                return t;
            }
        });
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    localAddress = localFor(host, port);
                    try {
                        transportState(); // solo para comprobar que contesta
                    } catch (Fault ignored) {
                        // contestó con un error: igual está vivo
                    }
                } catch (IOException e) {
                    fail("No se pudo conectar con la TV (" + host + ")");
                    return;
                }
                if (closed.get()) {
                    return;
                }
                ready = true;
                listener.onReady();
                readVolume();
                poller.scheduleWithFixedDelay(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            poll();
                        } catch (RuntimeException ignored) {
                        }
                    }
                }, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS);
            }
        });
    }

    @Override
    public boolean isReady() {
        return ready && !closed.get();
    }

    @Override
    public String localAddress() {
        return localAddress;
    }

    @Override
    public float volume() {
        return volume;
    }

    @Override
    public void load(final String url, final String contentType, final String title) {
        final int serial;
        synchronized (this) {
            serial = ++loadSerial;
        }
        ExecutorService ex = io;
        if (ex == null || closed.get()) {
            return;
        }
        try {
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    doLoad(serial, url, contentType, title);
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private void doLoad(int serial, String url, String contentType, String title) {
        synchronized (this) {
            if (serial != loadSerial || closed.get()) {
                return; // el usuario ya pasó a otro canal o se cortó
            }
        }
        loading = true;
        sawPlaying = false;
        reportedPlaying = false;
        reportedFail = false;
        pollUnsupported = false;
        try {
            try {
                av("Stop", "<InstanceID>0</InstanceID>");
            } catch (Fault ignored) {
                // sin nada reproduciéndose da error: no importa
            }
            String meta = didl(url, contentType, title);
            String args = "<InstanceID>0</InstanceID><CurrentURI>" + xml(url) + "</CurrentURI>"
                    + "<CurrentURIMetaData>" + xml(meta) + "</CurrentURIMetaData>";
            try {
                av("SetAVTransportURI", args);
            } catch (Fault first) { // algunas TVs todavía están cerrando lo anterior: un reintento
                sleep(600);
                av("SetAVTransportURI", args);
            }
            av("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>");
            hasLoaded = true;
        } catch (Fault f) {
            loading = false;
            if (!closed.get()) {
                listener.onLoadFailed("la TV rechazó el canal (error " + f.code + ")");
            }
            return;
        } catch (IOException e) {
            loading = false;
            fail("Se perdió la conexión con la TV");
            return;
        }
        loading = false;
    }

    @Override
    public void setVolume(final float level) {
        final float v = Math.max(0f, Math.min(1f, level));
        volume = v;
        if (rcUrl == null) {
            return;
        }
        ExecutorService ex = io;
        if (ex == null || closed.get()) {
            return;
        }
        try {
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        soap(rcUrl, rcType, "SetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>"
                                + "<DesiredVolume>" + Math.round(v * 100) + "</DesiredVolume>");
                    } catch (IOException ignored) {
                    }
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void stop() {
        ExecutorService ex = io;
        boolean was = closed.getAndSet(true);
        if (ex != null && !was && ready) {
            try {
                ex.execute(new Runnable() { // la orden de parar sale igual aunque ya esté marcado como cerrado
                    @Override
                    public void run() {
                        try {
                            av("Stop", "<InstanceID>0</InstanceID>");
                        } catch (IOException ignored) {
                        }
                    }
                });
            } catch (RuntimeException ignored) {
            }
        }
        release();
    }

    @Override
    public void shutdown() {
        closed.set(true);
        ExecutorService ex = io;
        if (ex != null) {
            ex.shutdownNow();
        }
        release();
    }

    private void release() {
        ExecutorService ex = io;
        if (ex != null) {
            ex.shutdown(); // deja terminar lo que ya estaba en cola (el Stop)
        }
        ScheduledExecutorService p = poller;
        if (p != null) {
            p.shutdownNow();
        }
    }

    private void fail(String why) {
        if (closed.compareAndSet(false, true)) {
            release();
            listener.onClosed(why);
        }
    }

    // ------------------------------------------------------------------ estado de la reproducción

    private void poll() {
        if (closed.get() || loading || !hasLoaded) {
            return;
        }
        String st;
        try {
            st = transportState();
            pollFails = 0;
        } catch (Fault f) {
            if (!pollUnsupported && !reportedPlaying) { // la TV no sabe informar el estado: se da por hecho que anda
                pollUnsupported = true;
                reportedPlaying = true;
                listener.onMedia("PLAYING", null);
            }
            return;
        } catch (IOException e) {
            if (++pollFails >= MAX_POLL_FAILS) {
                fail("Se perdió la conexión con la TV");
            }
            return;
        }
        if (loading || closed.get()) {
            return;
        }
        if ("PLAYING".equals(st)) {
            sawPlaying = true;
            if (!reportedPlaying) {
                reportedPlaying = true;
                listener.onMedia("PLAYING", null);
            }
        } else if ("ERROR_OCCURRED".equals(st)) {
            reportFail("la TV no pudo reproducir este canal");
        } else if (("STOPPED".equals(st) || "NO_MEDIA_PRESENT".equals(st)) && sawPlaying) {
            reportFail("la TV dejó de reproducir");
        }
    }

    private void reportFail(String why) {
        if (!reportedFail) {
            reportedFail = true;
            listener.onLoadFailed(why);
        }
    }

    private void readVolume() {
        if (rcUrl == null) {
            return;
        }
        try {
            String r = soap(rcUrl, rcType, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>");
            String v = tag(r, "CurrentVolume");
            if (v != null) {
                volume = Math.max(0f, Math.min(1f, Integer.parseInt(v.trim()) / 100f));
                listener.onVolume(volume, false);
            }
        } catch (IOException ignored) {
        } catch (NumberFormatException ignored) {
        }
    }

    private String transportState() throws IOException {
        String r = av("GetTransportInfo", "<InstanceID>0</InstanceID>");
        String s = tag(r, "CurrentTransportState");
        return s == null ? "" : s.trim().toUpperCase(java.util.Locale.ROOT);
    }

    // ------------------------------------------------------------------ SOAP

    private String av(String action, String args) throws IOException {
        return soap(avUrl, avType, action, args);
    }

    static String soap(String url, String serviceType, String action, String args) throws IOException {
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + serviceType + "\">" + args + "</u:" + action + ">"
                + "</s:Body></s:Envelope>";
        byte[] data = body.getBytes("UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            c.setRequestProperty("SOAPACTION", "\"" + serviceType + "#" + action + "\"");
            c.setRequestProperty("User-Agent", "Android/1.0 UPnP/1.1 TVCanales/1.6");
            c.setFixedLengthStreamingMode(data.length);
            OutputStream o = c.getOutputStream();
            o.write(data);
            o.flush();
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String resp = in == null ? "" : readAll(in);
            if (code < 200 || code >= 300) {
                int err = -1;
                String e = tag(resp, "errorCode");
                if (e != null) {
                    try {
                        err = Integer.parseInt(e.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                throw new Fault(err >= 0 ? err : code, "HTTP " + code + " " + action);
            }
            return resp;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            b.write(buf, 0, n);
            if (b.size() > 256 * 1024) {
                break;
            }
        }
        return b.toString("UTF-8");
    }

    static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<(?:[A-Za-z0-9_]+:)?" + name + "(?:\\s[^>]*)?>([^<]*)</").matcher(xml == null ? "" : xml);
        return m.find() ? unxml(m.group(1)) : null;
    }

    static String didl(String url, String contentType, String title) {
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + xml(title == null ? "TV" : title) + "</dc:title>"
                + "<upnp:class>object.item.videoItem</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + xml(contentType) + ":*\">" + xml(url) + "</res>"
                + "</item></DIDL-Lite>";
    }

    static String xml(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    b.append("&amp;");
                    break;
                case '<':
                    b.append("&lt;");
                    break;
                case '>':
                    b.append("&gt;");
                    break;
                case '"':
                    b.append("&quot;");
                    break;
                case '\'':
                    b.append("&apos;");
                    break;
                default:
                    b.append(c);
            }
        }
        return b.toString();
    }

    static String unxml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    private static String localFor(String host, int port) throws IOException {
        DatagramSocket ds = new DatagramSocket();
        try {
            ds.connect(new InetSocketAddress(host, port)); // no manda nada: solo elige la interfaz de salida
            String a = ds.getLocalAddress().getHostAddress();
            if (a == null || a.startsWith("0.")) {
                throw new IOException("sin ruta");
            }
            return a;
        } finally {
            ds.close();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
