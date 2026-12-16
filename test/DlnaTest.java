import app.tvcanales.CastClient;
import app.tvcanales.CastController;
import app.tvcanales.DlnaClient;
import app.tvcanales.SsdpDiscovery;
import app.tvcanales.StreamProxy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Pruebas de la parte DLNA: búsqueda SSDP, órdenes a la TV, y el flujo MPEG-TS continuo. Todo con equipos falsos. */
public class DlnaTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    // ------------------------------------------------------------------ TV falsa

    static final class FakeTv {
        final HttpServer http;
        final int port;
        final List<String> actions = new CopyOnWriteArrayList<String>();
        final List<String> bodies = new CopyOnWriteArrayList<String>();
        volatile String state = "NO_MEDIA_PRESENT";
        volatile int volume = 30;
        volatile int rejectSets = 0;          // cuántos SetAVTransportURI rechazar
        volatile boolean stateUnsupported = false;
        volatile boolean autoPlay = true;      // Play => PLAYING
        final AtomicInteger sets = new AtomicInteger();

        FakeTv() throws IOException {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            port = http.getAddress().getPort();
            http.createContext("/desc.xml", new HttpHandler() {
                @Override
                public void handle(HttpExchange x) throws IOException {
                    String d = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                            + "<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>"
                            + "<friendlyName>[TV] Samsung de prueba</friendlyName><serviceList>"
                            + "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>"
                            + "<controlURL>/av/ctl</controlURL></service>"
                            + "<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>"
                            + "<controlURL>/rc/ctl</controlURL></service>"
                            + "</serviceList></device></root>";
                    send(x, 200, d);
                }
            });
            http.createContext("/av/ctl", new HttpHandler() {
                @Override
                public void handle(HttpExchange x) throws IOException {
                    av(x);
                }
            });
            http.createContext("/rc/ctl", new HttpHandler() {
                @Override
                public void handle(HttpExchange x) throws IOException {
                    rc(x);
                }
            });
            http.start();
        }

        String descUrl() {
            return "http://127.0.0.1:" + port + "/desc.xml";
        }

        String avUrl() {
            return "http://127.0.0.1:" + port + "/av/ctl";
        }

        String rcUrl() {
            return "http://127.0.0.1:" + port + "/rc/ctl";
        }

        static String body(HttpExchange x) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            InputStream in = x.getRequestBody();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                b.write(buf, 0, n);
            }
            return b.toString("UTF-8");
        }

        static void send(HttpExchange x, int code, String text) throws IOException {
            byte[] d = text.getBytes("UTF-8");
            x.getResponseHeaders().add("Content-Type", "text/xml; charset=\"utf-8\"");
            x.sendResponseHeaders(code, d.length);
            OutputStream o = x.getResponseBody();
            o.write(d);
            o.close();
        }

        static String fault(int code) {
            return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><s:Fault>"
                    + "<detail><UPnPError><errorCode>" + code + "</errorCode></UPnPError></detail></s:Fault></s:Body></s:Envelope>";
        }

        static String ok(String action, String inner) {
            return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><u:" + action + "Response>"
                    + inner + "</u:" + action + "Response></s:Body></s:Envelope>";
        }

        void av(HttpExchange x) throws IOException {
            String act = x.getRequestHeaders().getFirst("SOAPACTION");
            String action = act.substring(act.indexOf('#') + 1).replace("\"", "");
            String body = body(x);
            actions.add(action);
            bodies.add(body);
            if (action.equals("GetTransportInfo")) {
                if (stateUnsupported) {
                    send(x, 500, fault(401));
                    return;
                }
                send(x, 200, ok(action, "<CurrentTransportState>" + state + "</CurrentTransportState>"
                        + "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"));
            } else if (action.equals("SetAVTransportURI")) {
                sets.incrementAndGet();
                if (rejectSets > 0) {
                    rejectSets--;
                    send(x, 500, fault(716));
                    return;
                }
                state = "STOPPED";
                send(x, 200, ok(action, ""));
            } else if (action.equals("Play")) {
                if (autoPlay) {
                    state = "PLAYING";
                }
                send(x, 200, ok(action, ""));
            } else if (action.equals("Stop")) {
                state = "STOPPED";
                send(x, 200, ok(action, ""));
            } else {
                send(x, 500, fault(401));
            }
        }

        void rc(HttpExchange x) throws IOException {
            String act = x.getRequestHeaders().getFirst("SOAPACTION");
            String action = act.substring(act.indexOf('#') + 1).replace("\"", "");
            String body = body(x);
            actions.add("rc:" + action);
            bodies.add(body);
            if (action.equals("GetVolume")) {
                send(x, 200, ok(action, "<CurrentVolume>" + volume + "</CurrentVolume>"));
            } else if (action.equals("SetVolume")) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<DesiredVolume>(\\d+)</DesiredVolume>").matcher(body);
                if (m.find()) {
                    volume = Integer.parseInt(m.group(1));
                }
                send(x, 200, ok(action, ""));
            } else {
                send(x, 500, fault(401));
            }
        }

        void stop() {
            http.stop(0);
        }

        String lastSetBody() {
            for (int i = bodies.size() - 1; i >= 0; i--) {
                if (actions.get(i).equals("SetAVTransportURI")) {
                    return bodies.get(i);
                }
            }
            return "";
        }
    }

    // ------------------------------------------------------------------ eventos

    static final class Events implements CastClient.Listener {
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch playing = new CountDownLatch(1);
        final CountDownLatch failed = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final AtomicInteger failCount = new AtomicInteger();
        final AtomicInteger closeCount = new AtomicInteger();
        volatile String failWhy = "";
        volatile String closeWhy = "";

        public void onReady() {
            ready.countDown();
        }

        public void onMedia(String state, String idle) {
            if ("PLAYING".equals(state)) {
                playing.countDown();
            }
        }

        public void onLoadFailed(String why) {
            failWhy = why;
            failCount.incrementAndGet();
            failed.countDown();
        }

        public void onVolume(float level, boolean muted) {
        }

        public void onClosed(String reason) {
            closeWhy = reason;
            closeCount.incrementAndGet();
            closed.countDown();
        }
    }

    static boolean wait(CountDownLatch l, long ms) {
        try {
            return l.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            return false;
        }
    }

    static boolean until(java.util.concurrent.Callable<Boolean> c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (c.call()) {
                return true;
            }
            Thread.sleep(50);
        }
        return c.call();
    }

    // ------------------------------------------------------------------ servidor de "canal" falso

    static final class FakeChannel {
        final HttpServer http;
        final int port;
        final AtomicInteger mediaFetches = new AtomicInteger();

        FakeChannel() throws IOException {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            port = http.getAddress().getPort();
            http.createContext("/master.m3u8", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    send(x, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=500000\nlo.m3u8\n"
                            + "#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080\nhi.m3u8\n", "application/vnd.apple.mpegurl");
                }
            });
            http.createContext("/hi.m3u8", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    int f = mediaFetches.incrementAndGet();
                    int first = 10 + Math.max(0, f - 1);
                    StringBuilder sb = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:" + first + "\n");
                    for (int i = 0; i < 4; i++) {
                        sb.append("#EXTINF:3.0,\nseg").append(first + i).append(".ts\n");
                    }
                    send(x, sb.toString(), "application/vnd.apple.mpegurl");
                }
            });
            http.createContext("/lo.m3u8", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    send(x, "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:3.0,\nLOW0.ts\n", "application/vnd.apple.mpegurl");
                }
            });
            http.createContext("/enc.m3u8", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    send(x, "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:3.0,\ns1.ts\n", "application/vnd.apple.mpegurl");
                }
            });
            http.createContext("/fmp4.m3u8", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    send(x, "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:3.0,\ns1.m4s\n", "application/vnd.apple.mpegurl");
                }
            });
            http.createContext("/direct.ts", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    send(x, "DIRECTTS", "video/mp2t");
                }
            });
            http.createContext("/", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    String p = x.getRequestURI().getPath();
                    if (p.matches("/seg\\d+\\.ts")) {
                        send(x, "<" + p.substring(1, p.length() - 3) + ">", "video/mp2t");
                    } else {
                        send(x, "nada", "text/plain");
                    }
                }
            });
            http.start();
        }

        static void send(HttpExchange x, String text, String type) throws IOException {
            byte[] d = text.getBytes("UTF-8");
            x.getResponseHeaders().add("Content-Type", type);
            x.sendResponseHeaders(200, d.length);
            OutputStream o = x.getResponseBody();
            o.write(d);
            o.close();
        }

        String url(String path) {
            return "http://127.0.0.1:" + port + path;
        }

        void stop() {
            http.stop(0);
        }
    }

    static String get(String url, int maxMs, String until, int[] status, String[] type) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setReadTimeout(maxMs);
        int code = c.getResponseCode();
        if (status != null) {
            status[0] = code;
        }
        if (type != null) {
            type[0] = c.getContentType();
        }
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        long end = System.currentTimeMillis() + maxMs;
        byte[] b = new byte[4096];
        try {
            while (System.currentTimeMillis() < end) {
                int n = in.read(b);
                if (n < 0) {
                    break;
                }
                sb.append(new String(b, 0, n, "UTF-8"));
                if (until != null && sb.indexOf(until) >= 0) {
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        c.disconnect();
        return sb.toString();
    }

    // ------------------------------------------------------------------ pruebas

    public static void main(String[] args) throws Exception {
        ssdpTest();
        clientTest();
        clientFaultsTest();
        liveTsTest();
        controllerTest();
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void ssdpTest() throws Exception {
        System.out.println("--- búsqueda de TVs (SSDP) ---");
        final FakeTv tv = new FakeTv();
        final DatagramSocket responder = new DatagramSocket(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        final AtomicInteger searches = new AtomicInteger();
        Thread t = new Thread(new Runnable() {
            public void run() {
                byte[] buf = new byte[2048];
                try {
                    while (true) {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        responder.receive(p);
                        String q = new String(p.getData(), 0, p.getLength(), "UTF-8");
                        if (q.startsWith("M-SEARCH") && q.contains("ssdp:discover")) {
                            searches.incrementAndGet();
                            String r = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: " + tv.descUrl()
                                    + "\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n";
                            byte[] d = r.getBytes("UTF-8");
                            responder.send(new DatagramPacket(d, d.length, p.getSocketAddress()));
                        }
                    }
                } catch (IOException e) {
                    // cerrado
                }
            }
        });
        t.setDaemon(true);
        t.start();

        final CopyOnWriteArrayList<SsdpDiscovery.Found> found = new CopyOnWriteArrayList<SsdpDiscovery.Found>();
        SsdpDiscovery d = new SsdpDiscovery(new SsdpDiscovery.Listener() {
            public void onFound(SsdpDiscovery.Found f) {
                found.add(f);
            }
        }, "127.0.0.1", responder.getLocalPort(), null);
        d.start();
        check(until(new java.util.concurrent.Callable<Boolean>() {
            public Boolean call() {
                return !found.isEmpty();
            }
        }, 5000), "encuentra la TV falsa");
        Thread.sleep(300);
        check(found.size() == 1, "un solo aviso aunque conteste por dos búsquedas (" + found.size() + ")");
        if (!found.isEmpty()) {
            SsdpDiscovery.Found f = found.get(0);
            check(f.name.equals("[TV] Samsung de prueba"), "nombre: " + f.name);
            check(f.host.equals("127.0.0.1"), "host");
            check(f.avUrl.equals(tv.avUrl()), "AVTransport: " + f.avUrl);
            check(f.rcUrl != null && f.rcUrl.equals(tv.rcUrl()), "RenderingControl: " + f.rcUrl);
            check(f.avType.endsWith("AVTransport:1"), "tipo de servicio");
        }
        check(searches.get() >= 2, "manda M-SEARCH (" + searches.get() + ")");
        d.stop();
        responder.close();
        tv.stop();

        // una respuesta con un LOCATION de otra máquina se ignora
        final DatagramSocket evil = new DatagramSocket(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        Thread t2 = new Thread(new Runnable() {
            public void run() {
                byte[] buf = new byte[2048];
                try {
                    while (true) {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        evil.receive(p);
                        String r = "HTTP/1.1 200 OK\r\nLOCATION: http://10.9.9.9:80/x.xml\r\n\r\n";
                        byte[] dd = r.getBytes("UTF-8");
                        evil.send(new DatagramPacket(dd, dd.length, p.getSocketAddress()));
                    }
                } catch (IOException e) {
                }
            }
        });
        t2.setDaemon(true);
        t2.start();
        final AtomicInteger bad = new AtomicInteger();
        SsdpDiscovery d2 = new SsdpDiscovery(new SsdpDiscovery.Listener() {
            public void onFound(SsdpDiscovery.Found f) {
                bad.incrementAndGet();
            }
        }, "127.0.0.1", evil.getLocalPort(), null);
        d2.start();
        Thread.sleep(1500);
        check(bad.get() == 0, "ignora un LOCATION que apunta a otra máquina");
        d2.stop();
        evil.close();
    }

    static void clientTest() throws Exception {
        System.out.println("--- cliente DLNA contra una TV falsa ---");
        FakeTv tv = new FakeTv();
        Events ev = new Events();
        DlnaClient c = new DlnaClient(tv.avUrl(), "urn:schemas-upnp-org:service:AVTransport:1", tv.rcUrl(),
                "urn:schemas-upnp-org:service:RenderingControl:1", ev);
        c.start();
        check(wait(ev.ready, 4000), "onReady");
        check("127.0.0.1".equals(c.localAddress()), "dirección propia: " + c.localAddress());
        final DlnaClient cc = c;
        check(until(new java.util.concurrent.Callable<Boolean>() {
            public Boolean call() {
                return Math.abs(cc.volume() - 0.30f) < 0.001f;
            }
        }, 3000), "lee el volumen de la TV (30%): " + c.volume());

        c.load("http://192.168.0.5:5000/t/abc/live.ts?u=http%3A%2F%2Fx%2Fa.m3u8&b=1", "video/mpeg", "Canal ñandú & <Co>");
        check(wait(ev.playing, 5000), "onMedia PLAYING cuando la TV dice PLAYING");
        int iStop = tv.actions.indexOf("Stop");
        int iSet = tv.actions.indexOf("SetAVTransportURI");
        int iPlay = tv.actions.indexOf("Play");
        check(iStop >= 0 && iStop < iSet && iSet < iPlay, "orden: Stop, SetAVTransportURI, Play " + tv.actions);
        String set = tv.lastSetBody();
        check(set.contains("<CurrentURI>http://192.168.0.5:5000/t/abc/live.ts?u=http%3A%2F%2Fx%2Fa.m3u8&amp;b=1</CurrentURI>"),
                "la dirección va escapada en XML: " + set);
        check(set.contains("&lt;dc:title&gt;Canal ñandú &amp;amp; &amp;lt;Co&amp;gt;&lt;/dc:title&gt;"), "título escapado dos veces (DIDL dentro de SOAP)");
        check(set.contains("protocolInfo=&quot;http-get:*:video/mpeg:*&quot;"), "protocolInfo con el tipo de contenido");
        check(set.contains("xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\""), "usa el tipo de servicio de la TV");

        c.setVolume(0.55f);
        final FakeTv ftv = tv;
        check(until(new java.util.concurrent.Callable<Boolean>() {
            public Boolean call() {
                return ftv.volume == 55;
            }
        }, 3000), "SetVolume llega a la TV: " + tv.volume);

        tv.state = "STOPPED"; // la TV deja de reproducir sola
        check(wait(ev.failed, 5000), "avisa cuando la TV deja de reproducir");
        check(ev.failWhy.contains("dejó de reproducir"), "motivo: " + ev.failWhy);

        c.stop();
        check(until(new java.util.concurrent.Callable<Boolean>() {
            public Boolean call() {
                return ftv.actions.lastIndexOf("Stop") > ftv.actions.indexOf("Play");
            }
        }, 3000), "stop() manda Stop a la TV");
        Thread.sleep(300);
        check(ev.closeCount.get() == 0, "stop() no avisa onClosed (lo pidió quien llama)");
        tv.stop();

        // sin conexión
        Events ev2 = new Events();
        DlnaClient dead = new DlnaClient("http://127.0.0.1:9/av", null, null, null, ev2);
        dead.start();
        check(wait(ev2.closed, 6000) && ev2.closeWhy.contains("No se pudo conectar"), "TV inalcanzable => onClosed: " + ev2.closeWhy);
        check(!wait(ev2.ready, 100), "y no avisa onReady");
    }

    static void clientFaultsTest() throws Exception {
        System.out.println("--- errores de la TV ---");
        FakeTv tv = new FakeTv();
        tv.rejectSets = 5;
        Events ev = new Events();
        DlnaClient c = new DlnaClient(tv.avUrl(), null, null, null, ev);
        c.start();
        check(wait(ev.ready, 4000), "conectado");
        c.load("http://x/y", "video/mpeg", "t");
        check(wait(ev.failed, 5000) && ev.failWhy.contains("716"), "la TV rechaza el canal => onLoadFailed con el código: " + ev.failWhy);
        check(tv.sets.get() == 2, "reintenta SetAVTransportURI una vez (" + tv.sets.get() + ")");
        check(c.volume() < 0f, "sin RenderingControl el volumen es desconocido");
        c.shutdown();
        tv.stop();

        // una TV que no sabe informar su estado: se da por hecho que reproduce
        FakeTv tv2 = new FakeTv();
        Events ev2 = new Events();
        DlnaClient c2 = new DlnaClient(tv2.avUrl(), null, null, null, ev2);
        c2.start();
        check(wait(ev2.ready, 4000), "conectado (TV sin estado)");
        tv2.stateUnsupported = true;
        c2.load("http://x/y", "video/mpeg", "t");
        check(wait(ev2.playing, 6000), "si GetTransportInfo da error se asume PLAYING");
        c2.shutdown();
        tv2.stop();

        // cambiar de canal muy rápido: el que quedó viejo se saltea
        FakeTv tv3 = new FakeTv();
        Events ev3 = new Events();
        DlnaClient c3 = new DlnaClient(tv3.avUrl(), null, null, null, ev3);
        c3.start();
        check(wait(ev3.ready, 4000), "conectado (cambios rápidos)");
        for (int i = 0; i < 5; i++) {
            c3.load("http://x/ch" + i, "video/mpeg", "c" + i);
        }
        Thread.sleep(1500);
        String last = tv3.lastSetBody();
        check(last.contains("http://x/ch4"), "queda el último canal pedido");
        check(tv3.sets.get() <= 5, "no se amontonan órdenes de más (" + tv3.sets.get() + ")");
        c3.shutdown();
        tv3.stop();
    }

    static void liveTsTest() throws Exception {
        System.out.println("--- flujo MPEG-TS continuo ---");
        FakeChannel ch = new FakeChannel();
        StreamProxy proxy = new StreamProxy();
        proxy.start();

        String ts = proxy.publishTs(ch.url("/master.m3u8"), null, "127.0.0.1");
        check(ts.contains("/t/") && ts.contains("/live.ts?u="), "publishTs: " + ts);
        int[] st = new int[1];
        String[] ty = new String[1];
        String body = get(ts, 9000, "<seg15>", st, ty);
        check(st[0] == 200, "200");
        check(ty[0] != null && ty[0].startsWith("video/mpeg"), "Content-Type video/mpeg: " + ty[0]);
        check(body.contains("<seg11><seg12><seg13>"), "arranca con los 3 últimos segmentos del vivo: " + body);
        check(!body.contains("<seg10>"), "no manda el más viejo");
        check(!body.contains("LOW0"), "elige la variante de mayor calidad");
        int a = body.indexOf("<seg13>");
        int b = body.indexOf("<seg14>");
        int c = body.indexOf("<seg15>");
        check(a >= 0 && b > a && c > b, "va pegando los segmentos nuevos en orden: " + body);

        HttpURLConnection h = (HttpURLConnection) new URL(ts).openConnection();
        h.setRequestMethod("HEAD");
        check(h.getResponseCode() == 200 && h.getContentType().startsWith("video/mpeg"), "HEAD responde sin abrir el canal");
        h.disconnect();

        int[] st2 = new int[1];
        get(proxy.publishTs(ch.url("/enc.m3u8"), null, "127.0.0.1"), 4000, null, st2, null);
        check(st2[0] == 502, "canal cifrado => 502 (para que se use HLS): " + st2[0]);
        get(proxy.publishTs(ch.url("/fmp4.m3u8"), null, "127.0.0.1"), 4000, null, st2, null);
        check(st2[0] == 502, "fMP4 => 502: " + st2[0]);
        String direct = get(proxy.publishTs(ch.url("/direct.ts"), null, "127.0.0.1"), 4000, null, st2, null);
        check(st2[0] == 200 && direct.equals("DIRECTTS"), "si el canal ya es TS se reenvía tal cual: " + direct);

        String hls = proxy.publishHls(ch.url("/master.m3u8"), null, "127.0.0.1");
        check(hls.contains("/stream.m3u8?u="), "publishHls termina en .m3u8: " + hls);
        String m = get(hls, 4000, null, st2, ty);
        check(st2[0] == 200 && m.contains("/p/") && m.contains("hi.m3u8"), "la lista HLS sale reescrita: " + m);
        check(ty[0].contains("mpegurl"), "tipo mpegurl");
        get("http://127.0.0.1:" + proxy.port() + "/t/mal/live.ts?u=" + ch.url("/direct.ts"), 2000, null, st2, null);
        check(st2[0] == 404, "token incorrecto => 404");
        proxy.stop();
        ch.stop();
    }

    static void controllerTest() throws Exception {
        System.out.println("--- controlador con TV DLNA ---");
        FakeChannel ch = new FakeChannel();
        FakeTv tv = new FakeTv();
        final Events ev = new Events();
        CastController cc = CastController.shared();
        cc.setListener(new CastController.Listener() {
            public void onReady(String n) {
                ev.onReady();
            }

            public void onPlaying() {
                ev.onMedia("PLAYING", null);
            }

            public void onLoadFailed(String why) {
                ev.onLoadFailed(why);
            }

            public void onVolume(float l) {
            }

            public void onClosed(String r) {
                ev.onClosed(r);
            }
        });
        cc.connectDlna("TV de prueba", tv.avUrl(), null, tv.rcUrl(), null);
        check(wait(ev.ready, 5000), "conecta con la TV");
        check(cc.isReady(), "isReady");
        check(cc.play(ch.url("/master.m3u8"), null, "Canal 1"), "play");
        check(wait(ev.playing, 6000), "la TV reproduce");
        String set = tv.lastSetBody();
        check(set.contains("/live.ts?u="), "primero se le manda el flujo continuo: " + set.substring(0, Math.min(200, set.length())));
        check(set.contains("video/mpeg"), "con tipo video/mpeg");
        float v = cc.changeVolume(0.10f);
        check(Math.abs(v - 0.40f) < 0.001f, "volumen +10% => 40%: " + v);
        cc.stop();
        Thread.sleep(300);

        // la TV no acepta el flujo continuo: se prueba con HLS una vez
        FakeTv tv2 = new FakeTv();
        tv2.rejectSets = 2; // 1ª orden (+ su reintento interno) rechazada
        final Events ev2 = new Events();
        cc.setListener(new CastController.Listener() {
            public void onReady(String n) {
                ev2.onReady();
            }

            public void onPlaying() {
                ev2.onMedia("PLAYING", null);
            }

            public void onLoadFailed(String why) {
                ev2.onLoadFailed(why);
            }

            public void onVolume(float l) {
            }

            public void onClosed(String r) {
                ev2.onClosed(r);
            }
        });
        cc.connectDlna("TV exigente", tv2.avUrl(), null, null, null);
        check(wait(ev2.ready, 5000), "conecta (TV exigente)");
        cc.play(ch.url("/master.m3u8"), null, "Canal 1");
        check(wait(ev2.playing, 8000), "tras el rechazo prueba el otro formato y anda");
        check(tv2.lastSetBody().contains("stream.m3u8"), "el segundo intento fue HLS (.m3u8)");
        check(ev2.failCount.get() == 0, "no se le avisó a la pantalla del primer fallo");
        check(!cc.dlnaUsesTs(), "queda recordado el formato que funcionó");
        cc.stop();
        Thread.sleep(300);

        // rechaza todo: ahí sí se avisa, una sola vez
        FakeTv tv3 = new FakeTv();
        tv3.rejectSets = 100;
        final Events ev3 = new Events();
        cc.setListener(new CastController.Listener() {
            public void onReady(String n) {
                ev3.onReady();
            }

            public void onPlaying() {
            }

            public void onLoadFailed(String why) {
                ev3.onLoadFailed(why);
            }

            public void onVolume(float l) {
            }

            public void onClosed(String r) {
                ev3.onClosed(r);
            }
        });
        cc.connectDlna("TV imposible", tv3.avUrl(), null, null, null);
        check(wait(ev3.ready, 5000), "conecta (TV imposible)");
        cc.play(ch.url("/master.m3u8"), null, "Canal 1");
        check(wait(ev3.failed, 10000), "si falla con los dos formatos, avisa");
        Thread.sleep(500);
        check(ev3.failCount.get() == 1, "avisa una sola vez (" + ev3.failCount.get() + ")");
        cc.stop();
        tv.stop();
        tv2.stop();
        tv3.stop();
        ch.stop();
    }
}
