import app.tvcanales.Timeshift;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pruebas de pausar y volver atrás en vivo: lectura de listas, la lista con retraso y el grabador contra un vivo falso. */
public class TimeshiftTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static Timeshift.Segment seg(long seq, double dur, double start, boolean disc, String key, int map) throws Exception {
        Constructor<Timeshift.Segment> k = Timeshift.Segment.class.getDeclaredConstructor(long.class, double.class,
                double.class, File.class, long.class, boolean.class, String.class, int.class, String.class);
        k.setAccessible(true);
        return k.newInstance(seq, dur, start, new File("/tmp/x"), 100L, disc, key, map, ".ts");
    }

    static List<Timeshift.Segment> line(int n, long firstSeq, double dur) throws Exception {
        List<Timeshift.Segment> l = new ArrayList<Timeshift.Segment>();
        for (int i = 0; i < n; i++) {
            l.add(seg(firstSeq + i, dur, i * dur, false, null, -1));
        }
        return l;
    }

    static int count(String text, String what) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(what, i)) >= 0) {
            n++;
            i += what.length();
        }
        return n;
    }

    // ------------------------------------------------------------------ vivo falso

    static long t0;
    static final double SEG = 1.0; // segmentos de 1 segundo para que la prueba sea rápida

    static byte[] segBytes(long seq) {
        byte[] b = new byte[1880];
        for (int i = 0; i < b.length; i += 188) {
            b[i] = 0x47;
            b[i + 1] = (byte) seq;
        }
        return b;
    }

    static void reply(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        OutputStream o = ex.getResponseBody();
        o.write(body);
        o.close();
    }

    public static void main(String[] args) throws Exception {
        // --- listas maestras
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=900000,BANDWIDTH=1000000,RESOLUTION=640x360\nlow/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=3000000\nhttps://cdn.x/mid.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=6000000\nhi.m3u8?t=1\n";
        List<Timeshift.Variant> vs = Timeshift.parseMaster(master, "https://a.b/live/master.m3u8");
        check(vs.size() == 3 && vs.get(0).bandwidth == 1000000, "lee las calidades (no confunde AVERAGE-BANDWIDTH)");
        check(vs.get(0).url.equals("https://a.b/live/low/index.m3u8") && vs.get(2).url.equals("https://a.b/live/hi.m3u8?t=1"),
                "direcciones relativas resueltas");
        check(Timeshift.pick(vs, 4000000).bandwidth == 3000000, "elige la más alta que no pase del tope");
        check(Timeshift.pick(vs, 500000).bandwidth == 1000000, "si todas pasan, la más baja");
        check(Timeshift.isMaster(master) && !Timeshift.isMaster("#EXTM3U\n#EXTINF:6,\na.ts"), "distingue maestra de medios");
        check(Timeshift.separateAudio("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"aud.m3u8\"")
                && !Timeshift.separateAudio("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"es\""), "audio aparte");

        // --- listas de medios
        String media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:100\n#EXTINF:6.006,\nseg100.ts\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x1\n#EXTINF:5.5,titulo\nseg101.ts?x=1\n"
                + "#EXT-X-DISCONTINUITY\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:6,\n/abs/seg102.ts\n";
        Timeshift.Media m = Timeshift.parseMedia(media, "https://c.d/hls/index.m3u8");
        check(m.entries.size() == 3 && m.entries.get(0).seq == 100 && m.entries.get(2).seq == 102, "secuencias");
        check(Math.abs(m.entries.get(1).duration - 5.5) < 1e-9 && m.targetDuration == 6, "duraciones");
        check(m.entries.get(1).keyLine.contains("URI=\"https://c.d/hls/key.bin\"") && m.entries.get(0).keyLine == null,
                "clave con dirección absoluta");
        check(m.entries.get(2).discontinuity && m.entries.get(2).keyLine == null && m.entries.get(2).url.equals("https://c.d/abs/seg102.ts"),
                "corte y fin del cifrado");
        check(!m.unsupported && !m.endList, "lista común: se puede grabar");
        check(Timeshift.parseMedia("#EXTM3U\n#EXT-X-BYTERANGE:100@0\n#EXTINF:6,\na.ts", "https://x/").unsupported,
                "segmentos por partes: no se graba");
        check(Timeshift.parseMedia("#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"k\"\n#EXTINF:6,\na.ts", "https://x/").unsupported,
                "cifrado SAMPLE-AES: no se graba");
        check(Timeshift.parseMedia("#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST", "https://x/").endList, "ve el final (no es vivo)");
        Timeshift.Media fm = Timeshift.parseMedia("#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:2,\nc1.m4s", "https://x/a/i.m3u8");
        check("https://x/a/init.mp4".equals(fm.entries.get(0).mapUrl), "segmento de inicio (fMP4)");

        // --- lista con retraso
        List<Timeshift.Segment> l = line(20, 500, 6);
        String p0 = Timeshift.delayedPlaylist(l, 505, 0, 8, "");
        check(p0.contains("#EXT-X-MEDIA-SEQUENCE:505") && count(p0, "#EXTINF") == 3 && p0.contains("s507.ts")
                && !p0.contains("s508.ts"), "arranca con 3 segmentos desde el elegido");
        check(!p0.contains("#EXT-X-ENDLIST"), "se presenta como vivo (sin final)");
        String p1 = Timeshift.delayedPlaylist(l, 505, 12.5, 8, "");
        check(p1.contains("s509.ts") && !p1.contains("s510.ts"), "suma uno por cada segmento que pasa");
        String p2 = Timeshift.delayedPlaylist(l, 505, 600, 8, "");
        check(count(p2, "#EXTINF") == 8 && p2.contains("s519.ts") && p2.contains("#EXT-X-MEDIA-SEQUENCE:512"),
                "nunca más de 8 a la vez y no pasa de lo grabado");
        String p3 = Timeshift.delayedPlaylist(l, 1, 0, 8, "");
        check(p3.contains("#EXT-X-MEDIA-SEQUENCE:500"), "lo pedido ya se borró: arranca en lo más viejo");
        List<Timeshift.Segment> d = line(6, 10, 4);
        d.set(3, seg(13, 4, 12, true, "#EXT-X-KEY:METHOD=AES-128,URI=\"https://k\"", 0));
        String p4 = Timeshift.delayedPlaylist(d, 10, 100, 8, "/t/");
        check(p4.contains("#EXT-X-DISCONTINUITY\n#EXT-X-MAP:URI=\"/t/map0.mp4\"\n#EXT-X-KEY:METHOD=AES-128"),
                "corte, inicio y clave donde corresponde");
        check(p4.contains("#EXT-X-KEY:METHOD=NONE"), "vuelve a sin cifrar cuando corresponde");
        check(p4.contains("#EXT-X-VERSION:6"), "versión 6 si hay segmento de inicio");
        check(p4.contains("/t/s10.ts"), "con el prefijo");
        String p5 = Timeshift.delayedPlaylist(d, 10, 100, 2, "");
        check(p5.contains("#EXT-X-DISCONTINUITY-SEQUENCE:1"), "cuenta los cortes que ya salieron de la ventana");

        check(Timeshift.segmentAt(l, 31).seq == 505 && Timeshift.segmentAt(l, -5).seq == 500
                && Timeshift.segmentAt(l, 9999).seq == 519, "segmento de un segundo dado");
        check(Timeshift.formatDelay(65).equals("−1:05") && Timeshift.formatDelay(750.4).equals("−12:30"), "formato del retraso");

        // --- grabador contra un vivo falso
        t0 = System.currentTimeMillis();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String[] lastUa = {""};
        server.createContext("/live/", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String path = ex.getRequestURI().getPath();
                lastUa[0] = String.valueOf(ex.getRequestHeaders().getFirst("User-Agent"));
                if (path.endsWith("master.m3u8")) {
                    reply(ex, 200, "application/vnd.apple.mpegurl", ("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow.m3u8\n"
                            + "#EXT-X-STREAM-INF:BANDWIDTH=2000000\nmid.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=9000000\nhi.m3u8\n")
                            .getBytes("UTF-8"));
                    return;
                }
                if (path.endsWith("mid.m3u8")) {
                    long now = (long) ((System.currentTimeMillis() - t0) / (SEG * 1000)) + 50;
                    StringBuilder b = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:")
                            .append(now - 9).append('\n');
                    for (long s = now - 9; s <= now; s++) {
                        b.append("#EXTINF:1.0,\nseg").append(s).append(".ts\n");
                    }
                    reply(ex, 200, "application/vnd.apple.mpegurl", b.toString().getBytes("UTF-8"));
                    return;
                }
                if (path.contains("/seg")) {
                    long s = Long.parseLong(path.substring(path.lastIndexOf("seg") + 3, path.length() - 3));
                    reply(ex, 200, "video/mp2t", segBytes(s));
                    return;
                }
                reply(ex, 404, "text/plain", new byte[0]);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        File dir = new File(System.getProperty("java.io.tmpdir"), "timeshift-test-" + System.nanoTime());
        Map<String, String> h = new HashMap<String, String>();
        h.put("User-Agent", "PruebaTV/1");
        Timeshift ts = new Timeshift(dir, h, 50L * 1024 * 1024, 4000000);
        ts.start(base + "/live/master.m3u8");
        long until = System.currentTimeMillis() + 10000;
        while (!ts.ready() && System.currentTimeMillis() < until) {
            Thread.sleep(100);
        }
        check(ts.ready(), "graba (" + ts.error() + ")");
        until = System.currentTimeMillis() + 5000;
        while (ts.segments().size() < 6 && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        check(lastUa[0].equals("PruebaTV/1"), "con las cabeceras del canal");
        List<Timeshift.Segment> got = ts.segments();
        check(got.size() >= 6 && got.size() <= 8, "de entrada baja los últimos 6 segmentos, no toda la lista: " + got.size());
        Thread.sleep(2600);
        List<Timeshift.Segment> later = ts.segments();
        check(later.size() > got.size(), "sigue bajando los nuevos: " + got.size() + " → " + later.size());
        boolean consecutive = true;
        for (int i = 1; i < later.size(); i++) {
            consecutive &= later.get(i).seq == later.get(i - 1).seq + 1 && !later.get(i).discontinuity;
            consecutive &= Math.abs(later.get(i).start - later.get(i - 1).end()) < 1e-9;
        }
        check(consecutive, "sin huecos ni repetidos, y con su tiempo");
        check(Math.abs(ts.edge() - ts.oldest() - ts.seconds()) < 1e-9 && ts.seconds() >= later.size() - 0.01, "cuenta los segundos");

        String url = ts.playFrom(ts.oldest());
        check(url != null && url.startsWith("http://127.0.0.1:"), "sirve la lista con retraso en el propio equipo: " + url);
        String pl = new String(fetch(url, null), "UTF-8");
        check(pl.contains("#EXT-X-MEDIA-SEQUENCE:" + later.get(0).seq) && count(pl, "#EXTINF") == 3,
                "la lista arranca donde se pidió");
        String first = null;
        for (String ln : pl.split("\n")) {
            if (ln.startsWith("s")) {
                first = ln;
                break;
            }
        }
        String segUrl = url.substring(0, url.lastIndexOf('/') + 1) + first;
        byte[] body = fetch(segUrl, null);
        check(java.util.Arrays.equals(body, segBytes(later.get(0).seq)), "el segmento servido es el grabado");
        byte[] part = fetch(segUrl, "bytes=188-375");
        check(part.length == 188 && part[0] == 0x47, "acepta pedidos por partes (Range)");
        check(status(url.substring(0, url.indexOf('/', 8)) + "/otro/p1.m3u8") == 404, "sin la clave de la sesión: nada");
        check(status(url.substring(0, url.lastIndexOf('/') + 1) + "s99999.ts") == 404, "segmento que no existe: 404");

        ts.stop();
        File[] left = dir.listFiles();
        check(left == null || left.length == 0, "al parar borra todo");
        check(ts.segments().isEmpty() && !ts.isRunning(), "y queda vacío");

        // un vivo que no es vivo (tiene final): no se graba
        server.createContext("/vod/", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                reply(ex, 200, "application/vnd.apple.mpegurl",
                        "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\nseg1.ts\n#EXT-X-ENDLIST\n".getBytes("UTF-8"));
            }
        });
        Timeshift vod = new Timeshift(dir, null, 1024 * 1024, 4000000);
        vod.start(base + "/vod/index.m3u8");
        until = System.currentTimeMillis() + 5000;
        while (vod.error() == null && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        check("no es un vivo".equals(vod.error()) && !vod.ready(), "un video común (con final) no se graba");
        vod.stop();

        // tope de espacio: se borra lo más viejo
        Timeshift small = new Timeshift(dir, null, 1880L * 5, 4000000);
        small.start(base + "/live/mid.m3u8");
        Thread.sleep(3500);
        List<Timeshift.Segment> s2 = small.segments();
        check(s2.size() <= 5 && s2.size() >= 3, "respeta el tope de espacio: " + s2.size());
        small.stop();
        server.stop(0);
        dir.delete();

        if (fails > 0) {
            System.out.println(fails + " FALLAS (volver atrás)");
            System.exit(1);
        }
        System.out.println("TODO OK (volver atrás)");
        System.exit(0);
    }

    static byte[] fetch(String url, String range) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (range != null) {
            c.setRequestProperty("Range", range);
        }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        c.disconnect();
        return out.toByteArray();
    }

    static int status(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        int code = c.getResponseCode();
        c.disconnect();
        return code;
    }
}
