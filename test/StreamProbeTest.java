import app.tvcanales.StreamProbe;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Pruebas del verificador de canales contra un servidor HTTP simulado (HLS sano, roto, con DRM, lento...). */
public class StreamProbeTest {
    static int fails = 0;
    static HttpServer server;
    static String base;
    static final ConcurrentHashMap<String, AtomicInteger> hits = new ConcurrentHashMap<String, AtomicInteger>();

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static int hitsOf(String path) {
        AtomicInteger n = hits.get(path);
        return n == null ? 0 : n.get();
    }

    // ------------------------------------------------------------------ servidor simulado

    static void reply(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            OutputStream os = ex.getResponseBody();
            try {
                os.write(body);
            } catch (IOException ignored) {
                // el cliente corta apenas tiene los primeros KB
            } finally {
                try {
                    os.close();
                } catch (IOException ignored) {
                }
            }
        }
        ex.close();
    }

    static void text(String path, final int code, final String type, final String body) {
        route(path, new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                reply(ex, code, type, body.getBytes("UTF-8"));
            }
        });
    }

    static void route(final String path, final HttpHandler h) {
        server.createContext(path, new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                AtomicInteger n = hits.get(path);
                if (n == null) {
                    hits.putIfAbsent(path, new AtomicInteger());
                    n = hits.get(path);
                }
                n.incrementAndGet();
                h.handle(ex);
            }
        });
    }

    static byte[] tsBytes(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i += 188) {
            b[i] = 0x47;
        }
        return b;
    }

    static void segment(String path) {
        route(path, new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                reply(ex, 200, "video/MP2T", tsBytes(6000));
            }
        });
    }

    static final String MEDIA = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:100\n"
            + "#EXTINF:6.0,\nseg1.ts\n#EXTINF:6.0,\nseg2.ts\n#EXTINF:6.0,\nseg3.ts\n";

    static void setupServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(24));
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        // Canal sano con varias calidades
        text("/ok/master.m3u8", 200, "application/vnd.apple.mpegurl",
                "#EXTM3U\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS=\"avc1.4d401e,mp4a.40.2\"\nv800/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=2000000,AVERAGE-BANDWIDTH=1800000,RESOLUTION=1280x720\nv2000/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nv5000/index.m3u8\n");
        for (String v : new String[] {"v800", "v2000", "v5000"}) {
            text("/ok/" + v + "/index.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
            for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
                segment("/ok/" + v + "/" + s);
            }
        }

        // Solo calidades altas: se elige la más liviana
        text("/high/master.m3u8", 200, "application/vnd.apple.mpegurl",
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080\nh6/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720\nh3/index.m3u8\n");
        for (String v : new String[] {"h6", "h3"}) {
            text("/high/" + v + "/index.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
            for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
                segment("/high/" + v + "/" + s);
            }
        }

        // Variante solo-audio que NO debe elegirse si hay video
        text("/mixed/master.m3u8", 200, "application/vnd.apple.mpegurl",
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=64000,CODECS=\"mp4a.40.2\"\naudio/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480,CODECS=\"avc1.4d401f,mp4a.40.2\"\nvideo/index.m3u8\n");
        for (String v : new String[] {"audio", "video"}) {
            text("/mixed/" + v + "/index.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
            for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
                segment("/mixed/" + v + "/" + s);
            }
        }

        // Audio en una lista aparte: hay que reproducir el master completo
        text("/sep/master.m3u8", 200, "application/vnd.apple.mpegurl",
                "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"es\",URI=\"aud/index.m3u8\"\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=640x360,AUDIO=\"a\"\nvid/index.m3u8\n");
        text("/sep/vid/index.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
        for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
            segment("/sep/vid/" + s);
        }

        // Lista de medios directa
        text("/media/live.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
        for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
            segment("/media/" + s);
        }

        // Rotos
        text("/html/live.m3u8", 200, "text/html", "<html><body>Contenido bloqueado en su pais, " + pad(200) + "</body></html>");
        text("/drm/live.m3u8", 200, "application/vnd.apple.mpegurl",
                "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://key\"\n#EXTINF:6.0,\ns1.ts\n#EXTINF:6.0,\ns2.ts\n");
        text("/deadseg/live.m3u8", 200, "application/vnd.apple.mpegurl", MEDIA);
        text("/deadseg/seg1.ts", 404, "text/plain", "no");
        text("/deadseg/seg2.ts", 404, "text/plain", "no");
        text("/deadseg/seg3.ts", 404, "text/plain", "no");
        text("/empty/live.m3u8", 200, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-TARGETDURATION:6\n");
        text("/dash/manifest.mpd", 200, "application/dash+xml", "<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\">" + pad(200) + "</MPD>");
        text("/htmlseg/live.m3u8", 200, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXTINF:6.0,\nseg1.ts\n#EXTINF:6.0,\nseg2.ts\n");
        text("/htmlseg/seg1.ts", 200, "text/html", "<html>" + pad(300) + "</html>");
        text("/htmlseg/seg2.ts", 200, "text/html", "<html>" + pad(300) + "</html>");

        // Redirecciones
        route("/redir", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                ex.getResponseHeaders().add("Location", "/redir-b");
                reply(ex, 302, "text/plain", new byte[0]);
            }
        });
        route("/redir-b", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                ex.getResponseHeaders().add("Location", base + "/ok/master.m3u8");
                reply(ex, 301, "text/plain", new byte[0]);
            }
        });

        // Directo (MPEG-TS sin lista)
        route("/raw/live.ts", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                reply(ex, 200, "video/MP2T", tsBytes(20000));
            }
        });

        // Pide Referer
        route("/needref/index.m3u8", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String ref = ex.getRequestHeaders().getFirst("Referer");
                if ("https://canal.example/".equals(ref)) {
                    reply(ex, 200, "application/vnd.apple.mpegurl", MEDIA.getBytes("UTF-8"));
                } else {
                    reply(ex, 403, "text/plain", "prohibido".getBytes("UTF-8"));
                }
            }
        });
        for (String s : new String[] {"seg1.ts", "seg2.ts", "seg3.ts"}) {
            segment("/needref/" + s);
        }

        // Servidor que no contesta
        route("/slow/live.m3u8", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                try {
                    Thread.sleep(6000);
                } catch (InterruptedException ignored) {
                }
                reply(ex, 200, "application/vnd.apple.mpegurl", MEDIA.getBytes("UTF-8"));
            }
        });

        server.start();
    }

    static String pad(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append("x");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ pruebas

    public static void main(String[] args) throws Exception {
        setupServer();
        try {
            StreamProbe p = new StreamProbe(null, "test-agent", 8000);

            System.out.println("--- canales sanos ---");
            StreamProbe.Result r = p.probeNow(base + "/ok/master.m3u8", null);
            check(r.alive, "master sano => vivo (" + r.reason + ")");
            check(r.playUrl.endsWith("/ok/v2000/index.m3u8"), "elige la calidad de 2 Mbps y no la de 5 Mbps: " + r.playUrl);
            check(hitsOf("/ok/v5000/index.m3u8") == 0 && hitsOf("/ok/v800/index.m3u8") == 0, "no baja las otras calidades");
            check(hitsOf("/ok/v2000/seg2.ts") == 1, "baja el anteúltimo segmento");

            r = p.probeNow(base + "/high/master.m3u8", null);
            check(r.alive && r.playUrl.endsWith("/high/h3/index.m3u8"), "si todas son pesadas, elige la más liviana: " + r.playUrl);

            r = p.probeNow(base + "/mixed/master.m3u8", null);
            check(r.alive && r.playUrl.endsWith("/mixed/video/index.m3u8"), "ignora la variante solo-audio: " + r.playUrl);

            r = p.probeNow(base + "/sep/master.m3u8", null);
            check(r.alive && r.playUrl.equals(base + "/sep/master.m3u8"), "audio separado => reproduce el master completo: " + r.playUrl);

            r = p.probeNow(base + "/media/live.m3u8", null);
            check(r.alive && r.playUrl.equals(base + "/media/live.m3u8"), "lista de medios directa => vivo");

            r = p.probeNow(base + "/raw/live.ts", null);
            check(r.alive, "MPEG-TS directo => vivo (" + r.reason + ")");

            r = p.probeNow(base + "/redir", null);
            check(r.alive && r.playUrl.startsWith(base + "/ok/"), "sigue 2 redirecciones y resuelve relativos: " + r.playUrl);

            System.out.println("--- canales caídos ---");
            r = p.probeNow(base + "/no-existe/live.m3u8", null);
            check(!r.alive && r.reason.equals("HTTP 404"), "404 => caído: " + r.reason);

            r = p.probeNow(base + "/html/live.m3u8", null);
            check(!r.alive, "página HTML en vez de lista => caído: " + r.reason);

            r = p.probeNow(base + "/drm/live.m3u8", null);
            check(!r.alive && r.reason.contains("DRM"), "DRM => caído: " + r.reason);

            r = p.probeNow(base + "/deadseg/live.m3u8", null);
            check(!r.alive && r.reason.contains("404"), "lista ok pero segmentos 404 => caído: " + r.reason);

            r = p.probeNow(base + "/htmlseg/live.m3u8", null);
            check(!r.alive, "segmento que es HTML => caído: " + r.reason);

            r = p.probeNow(base + "/empty/live.m3u8", null);
            check(!r.alive && r.reason.contains("segmentos"), "lista sin segmentos => caído: " + r.reason);

            r = p.probeNow(base + "/dash/manifest.mpd", null);
            check(!r.alive && r.reason.contains("DASH"), "DASH => caído: " + r.reason);

            System.out.println("--- cabeceras ---");
            r = p.probeNow(base + "/needref/index.m3u8", null);
            check(!r.alive && r.reason.equals("HTTP 403"), "sin Referer => 403 => caído");
            Map<String, String> h = new HashMap<String, String>();
            h.put("Referer", "https://canal.example/");
            r = p.probeNow(base + "/needref/index.m3u8", h);
            check(r.alive, "con el Referer del canal => vivo (" + r.reason + ")");

            System.out.println("--- tiempo límite ---");
            StreamProbe quick = new StreamProbe(null, "test-agent", 1500);
            long t0 = System.currentTimeMillis();
            r = quick.probeNow(base + "/slow/live.m3u8", null);
            long took = System.currentTimeMillis() - t0;
            check(!r.alive && took < 4000, "servidor que no contesta => caído en " + took + " ms (límite 1500)");

            System.out.println("--- memoria, vencimientos y callbacks ---");
            StreamProbe m = new StreamProbe(null, "test-agent", 8000);
            check(m.state(base + "/ok/master.m3u8") == StreamProbe.UNKNOWN, "antes de verificar: desconocido");
            m.probeNow(base + "/ok/master.m3u8", null);
            m.probeNow(base + "/no-existe/live.m3u8", null);
            check(m.state(base + "/ok/master.m3u8") == StreamProbe.ALIVE, "vivo recordado");
            check(m.state(base + "/no-existe/live.m3u8") == StreamProbe.DEAD, "caído recordado");
            check(m.remainingMs(base + "/no-existe/live.m3u8") > 5L * 3600 * 1000, "caído por HTTP se recuerda horas");
            check(m.remainingMs(base + "/ok/master.m3u8") <= 20L * 60 * 1000, "vivo se recuerda como mucho 20 min");
            check(m.playUrl(base + "/ok/master.m3u8").endsWith("/ok/v2000/index.m3u8"), "recuerda la URL resuelta");
            m.markDead(base + "/ok/master.m3u8");
            check(m.state(base + "/ok/master.m3u8") == StreamProbe.DEAD, "markDead (falla del reproductor)");
            m.markAlive(base + "/ok/master.m3u8", base + "/ok/v2000/index.m3u8");
            check(m.state(base + "/ok/master.m3u8") == StreamProbe.ALIVE, "markAlive");
            m.markDead(base + "/ok/master.m3u8");
            check(m.remainingMs(base + "/ok/master.m3u8") <= 30L * 60 * 1000, "falla del reproductor => se recuerda como mucho 30 min");
            m.forget(base + "/ok/master.m3u8");
            check(m.state(base + "/ok/master.m3u8") == StreamProbe.UNKNOWN, "forget => vuelve a desconocido (se prueba de nuevo)");

            // scan(): barrido de fondo, en su propia cola
            m.scan(base + "/raw/live.ts", null);
            long until = System.currentTimeMillis() + 10000;
            while (m.state(base + "/raw/live.ts") == StreamProbe.UNKNOWN && System.currentTimeMillis() < until) {
                Thread.sleep(50);
            }
            check(m.state(base + "/raw/live.ts") == StreamProbe.ALIVE, "scan() termina verificando el canal en segundo plano");

            // check(): sin conocer => asíncrono; ya conocido => inmediato
            final CountDownLatch latch = new CountDownLatch(2);
            final AtomicInteger aliveCount = new AtomicInteger();
            StreamProbe.Callback cb = new StreamProbe.Callback() {
                @Override
                public void done(StreamProbe.Result res) {
                    if (res.alive) {
                        aliveCount.incrementAndGet();
                    }
                    latch.countDown();
                }
            };
            String u = base + "/media/live.m3u8";
            m.check(u, null, true, cb);
            m.check(u, null, true, cb);
            check(latch.await(10, TimeUnit.SECONDS) && aliveCount.get() == 2, "dos pedidos del mismo canal => los dos reciben respuesta");
            final boolean[] immediate = new boolean[1];
            m.check(u, null, true, new StreamProbe.Callback() {
                @Override
                public void done(StreamProbe.Result res) {
                    immediate[0] = res.alive;
                }
            });
            check(immediate[0], "canal ya verificado => responde en el mismo instante");

            // adelanto (cola aparte) también funciona
            final CountDownLatch l2 = new CountDownLatch(1);
            m.check(base + "/raw/live.ts", null, false, new StreamProbe.Callback() {
                @Override
                public void done(StreamProbe.Result res) {
                    l2.countDown();
                }
            });
            check(l2.await(10, TimeUnit.SECONDS), "verificación de adelanto (cola de fondo)");

            System.out.println("--- persistencia ---");
            File f = File.createTempFile("health", ".txt");
            f.deleteOnExit();
            StreamProbe w = new StreamProbe(f, "test-agent", 8000);
            w.probeNow(base + "/ok/master.m3u8", null);
            w.probeNow(base + "/no-existe/live.m3u8", null);
            w.save();
            StreamProbe again = new StreamProbe(f, "test-agent", 8000);
            check(again.state(base + "/ok/master.m3u8") == StreamProbe.ALIVE, "después de reiniciar: vivo");
            check(again.state(base + "/no-existe/live.m3u8") == StreamProbe.DEAD, "después de reiniciar: caído");
            check(again.state(base + "/otro") == StreamProbe.UNKNOWN, "después de reiniciar: lo demás desconocido");

            System.out.println("--- sin internet: no marcar todo como caído por horas ---");
            ServerSocket tmp = new ServerSocket(0);
            int deadPort = tmp.getLocalPort();
            tmp.close();
            StreamProbe off = new StreamProbe(null, "test-agent", 3000);
            for (int i = 1; i <= 4; i++) {
                off.probeNow("http://127.0.0.1:" + deadPort + "/c" + i + ".m3u8", null);
            }
            check(!off.looksOffline(), "con 4 fallos de red todavía no se asume 'sin internet'");
            check(off.remainingMs("http://127.0.0.1:" + deadPort + "/c1.m3u8") > 20L * 60 * 1000
                    && off.remainingMs("http://127.0.0.1:" + deadPort + "/c1.m3u8") <= 30L * 60 * 1000,
                    "fallo de red aislado => se recuerda 30 min, no 6 horas");
            off.probeNow("http://127.0.0.1:" + deadPort + "/c5.m3u8", null);
            check(off.looksOffline(), "5 fallos de red seguidos => parece que no hay internet");
            check(off.remainingMs("http://127.0.0.1:" + deadPort + "/c5.m3u8") <= 20000, "en ese caso se recuerda solo 20 s");
            off.probeNow(base + "/ok/master.m3u8", null);
            check(!off.looksOffline(), "al volver a responder un servidor, deja de parecer 'sin internet'");
        } finally {
            server.stop(0);
        }
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }
}
