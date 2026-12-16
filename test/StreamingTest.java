import app.tvcanales.M3u;
import app.tvcanales.Sources;
import app.tvcanales.StreamProbe;
import app.tvcanales.Streaming;
import app.tvcanales.Tabs;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/** Pruebas de la pestaña Streaming: la lista de canales, las pestañas y cómo se llega al vivo de YouTube y Twitch. */
public class StreamingTest {
    static int fails = 0;
    static HttpServer server;
    static String base;
    static volatile String lastGqlBody = "";
    static volatile String lastKickUa = "";
    static volatile String lastGqlClientId = "";
    static volatile String lastPageUa = "";
    static volatile String lastApiBody = "";
    static volatile String lastApiUa = "";
    static volatile String lastApiVisitor = "";
    static final List<String> apiClients = Collections.synchronizedList(new ArrayList<String>());

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    // ------------------------------------------------------------------ servidor simulado (YouTube, Twitch, HLS)

    static void reply(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            OutputStream os = ex.getResponseBody();
            try {
                os.write(body);
            } catch (IOException ignored) {
                // el cliente corta apenas encuentra lo que busca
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
        server.createContext(path, new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                reply(ex, code, type, body.getBytes("UTF-8"));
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

    static void hls(String dir) {
        text(dir + "/master.m3u8", 200, "application/vnd.apple.mpegurl", "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720,CODECS=\"avc1.4d401f,mp4a.40.2\"\nv720/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,CODECS=\"avc1.640028,mp4a.40.2\"\nv1080/index.m3u8\n");
        for (String v : new String[] {"v720", "v1080"}) {
            text(dir + "/" + v + "/index.m3u8", 200, "application/vnd.apple.mpegurl",
                    "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2.0,\ns1.ts\n#EXTINF:2.0,\ns2.ts\n#EXTINF:2.0,\ns3.ts\n");
            for (String s : new String[] {"s1.ts", "s2.ts", "s3.ts"}) {
                server.createContext(dir + "/" + v + "/" + s, new HttpHandler() {
                    @Override
                    public void handle(HttpExchange ex) throws IOException {
                        reply(ex, 200, "video/MP2T", tsBytes(4000));
                    }
                });
            }
        }
    }

    static String padding(int n) {
        StringBuilder b = new StringBuilder(n + 32);
        while (b.length() < n) {
            b.append("<div class=\"x\">relleno de la página para que el dato quede lejos</div>\n");
        }
        return b.toString();
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), "UTF-8");
    }

    static void setupServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(16));
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        hls("/yt");
        hls("/hls/olgaenvivo");

        // YouTube en vivo: la lista aparece a los 300 KB, escapada como en el JSON de la página
        final String escaped = (base + "/yt/master.m3u8?expire=1&sig=abc").replace("/", "\\/").replace("&", "\\u0026");
        final String live = "<html><head><title>Luzu TV - YouTube</title></head><body>" + padding(300 * 1024)
                + "<script>var ytInitialPlayerResponse = {\"playabilityStatus\":{\"status\":\"OK\"},\"streamingData\":"
                + "{\"expiresInSeconds\":\"21540\",\"hlsManifestUrl\":\"" + escaped + "\"},\"videoDetails\":"
                + "{\"isLive\":true}};</script>" + padding(700 * 1024) + "</body></html>";
        server.createContext("/@luzutv/live", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                lastPageUa = ex.getRequestHeaders().getFirst("User-Agent");
                reply(ex, 200, "text/html; charset=utf-8", live.getBytes("UTF-8"));
            }
        });
        // /live que redirige al video del día
        server.createContext("/@redirige/live", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                ex.getResponseHeaders().add("Location", "/@luzutv/live");
                ex.sendResponseHeaders(302, -1);
                ex.close();
            }
        });
        // Programado para más tarde: el video principal dice LIVE_STREAM_OFFLINE
        text("/@programado/live", 200, "text/html", "<html><script>var ytInitialPlayerResponse = {\"playabilityStatus\":"
                + "{\"status\":\"LIVE_STREAM_OFFLINE\",\"reason\":\"Programado\"}};</script>" + padding(200 * 1024) + "</html>");
        // Sin vivo: YouTube muestra la página del canal (sin reproductor)
        text("/@apagado/live", 200, "text/html", "<html><script>var ytInitialData = {\"contents\":{}};</script>"
                + padding(100 * 1024) + "</html>");

        // Twitch: permiso de reproducción y lista
        server.createContext("/gql", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                lastGqlClientId = String.valueOf(ex.getRequestHeaders().getFirst("Client-ID"));
                String body = readAll(ex.getRequestBody());
                lastGqlBody = body;
                if (!"POST".equals(ex.getRequestMethod())) {
                    reply(ex, 405, "text/plain", new byte[0]);
                    return;
                }
                String resp = body.contains("\"noexiste\"")
                        ? "{\"data\":{\"streamPlaybackAccessToken\":null}}"
                        : "{\"data\":{\"streamPlaybackAccessToken\":{\"value\":\"{\\\"channel\\\":\\\"x\\\",\\\"expires\\\":1}\","
                        + "\"signature\":\"f00d\",\"__typename\":\"PlaybackAccessToken\"}},\"extensions\":{}}";
                reply(ex, 200, "application/json", resp.getBytes("UTF-8"));
            }
        });
        server.createContext("/hls/olgaenvivo.m3u8", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String q = ex.getRequestURI().getRawQuery();
                if (q == null || !q.contains("sig=f00d") || !q.contains("token=")) {
                    reply(ex, 403, "text/plain", new byte[0]);
                    return;
                }
                String m = "#EXTM3U\n#EXT-X-TWITCH-INFO:NODE=\"x\"\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=2200000,RESOLUTION=1280x720,CODECS=\"avc1.4D401F,mp4a.40.2\"\n"
                        + base + "/hls/olgaenvivo/v720/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=160000,CODECS=\"mp4a.40.2\"\n" + base + "/hls/olgaenvivo/audio.m3u8\n";
                reply(ex, 200, "application/vnd.apple.mpegurl", m.getBytes("UTF-8"));
            }
        });
        text("/hls/vorterixok.m3u8", 404, "application/json", "[{\"error\":\"Can not find channel\"}]");

        // Kick: datos del canal (con "livestream" cuando está en vivo) y su lista
        hls("/kickhls");
        server.createContext("/kick/luzutv", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                lastKickUa = String.valueOf(ex.getRequestHeaders().getFirst("User-Agent"));
                String resp = "{\"id\":1,\"user_id\":2,\"slug\":\"luzutv\",\"is_banned\":false,\"playback_url\":\""
                        + base + "/kickhls/master.m3u8\",\"followers_count\":27300,\"livestream\":{\"id\":9,"
                        + "\"is_live\":true,\"session_title\":\"Antes que nadie\"},\"user\":{\"username\":\"LuzuTV\"}"
                        + ",\"chatroom\":{\"id\":3},\"banner_image\":\"" + new String(new char[8000]).replace('\0', 'x')
                        + "\"}"; // más de 2 KB: los datos se leen enteros
                reply(ex, 200, "application/json", resp.getBytes("UTF-8"));
            }
        });
        text("/kick/apagado", 200, "application/json", "{\"id\":5,\"slug\":\"apagado\",\"playback_url\":\"" + base
                + "/kickhls/master.m3u8\",\"livestream\":null}");
        text("/kick/bloqueado", 403, "text/html", "<html>Just a moment...</html>");
        text("/kick/noexiste", 404, "application/json", "{\"message\":\"Not found\"}");

        // En vivo, pero la página (como la ve Chrome) no trae la lista: hay que pedírsela a YouTube como sus apps
        hls("/api");
        text("/@sinlista/live", 200, "text/html", "<html><head><link rel=\"canonical\" "
                + "href=\"https://www.youtube.com/watch?v=AbCdEfGh_-1\"></head><body>" + padding(150 * 1024)
                + "<script>ytcfg.set({\"VISITOR_DATA\":\"Cgt4eHh4eHh4eA%3D%3D\",\"INNERTUBE_CLIENT_VERSION\":\"2.20261201.01.00\"});"
                + "var ytInitialPlayerResponse = {\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":"
                + "{\"videoId\":\"AbCdEfGh_-1\",\"isLive\":true}};</script></body></html>");
        // La página trae una lista, pero vencida (403): también se pasa al respaldo
        final String rota = (base + "/vencida/master.m3u8").replace("/", "\\/");
        text("/@listarota/live", 200, "text/html", "<html><head><link rel=\"canonical\" "
                + "href=\"https://www.youtube.com/watch?v=AbCdEfGh_-1\"></head><script>var ytInitialPlayerResponse = "
                + "{\"streamingData\":{\"hlsManifestUrl\":\"" + rota + "\"}};</script></html>");
        text("/vencida/master.m3u8", 403, "text/plain", "");
        // En vivo, pero ninguna app da la lista
        text("/@nadie/live", 200, "text/html", "<html><head><link rel=\"canonical\" "
                + "href=\"https://www.youtube.com/watch?v=ZZZZZZZZZZZ\"></head></html>");
        text("/@noexiste/live", 404, "text/html", "<html>404</html>");
        server.createContext("/youtubei/v1/player", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String body = readAll(ex.getRequestBody());
                lastApiBody = body;
                lastApiUa = String.valueOf(ex.getRequestHeaders().getFirst("User-Agent"));
                lastApiVisitor = String.valueOf(ex.getRequestHeaders().getFirst("X-Goog-Visitor-Id"));
                String name = String.valueOf(ex.getRequestHeaders().getFirst("X-YouTube-Client-Name"));
                apiClients.add(name);
                // Solo la segunda app (web móvil) da la lista, y solo para el video en vivo
                String resp = body.contains("\"AbCdEfGh_-1\"") && name.equals("2")
                        ? "{\"playabilityStatus\":{\"status\":\"OK\"},\"streamingData\":{\"hlsManifestUrl\":\""
                        + base + "/api/master.m3u8\"}}"
                        : "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Confirmá que no sos un bot\"}}";
                reply(ex, 200, "application/json", resp.getBytes("UTF-8"));
            }
        });
        server.start();
    }

    static void setStatic(String name, Object value) throws Exception {
        Field f = Streaming.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    // ------------------------------------------------------------------ pruebas

    public static void main(String[] args) throws Exception {
        listTests();
        liveNewsTests();
        tabTests();
        urlTests();
        parseTests();
        setupServer();
        try {
            probeTests();
        } finally {
            server.stop(0);
        }
        if (fails > 0) {
            System.out.println(fails + " FALLAS (streaming)");
            System.exit(1);
        }
        System.out.println("TODO OK (streaming)");
        System.exit(0); // los hilos de StreamProbe no son de fondo: sin esto la prueba no termina nunca
    }

    static void listTests() {
        List<M3u.Channel> l = Streaming.channels();
        check(l.size() == 10, "10 canales de streaming: " + l.size());
        String[] want = {"Luzu TV", "Bondi Live", "Olga", "La Casa Streaming", "AZZ", "Urbana Play", "Vorterix", "Gelatina",
            "Blender", "Neura"};
        boolean same = l.size() == want.length;
        for (int i = 0; same && i < want.length; i++) {
            same = l.get(i).name.equals(want[i]);
        }
        check(same, "los más vistos en vivo primero (Data Trip nov. 2026) y después por vistas (YouTube Rating)");
        Set<String> keys = new HashSet<String>();
        boolean allYt = true;
        boolean allAr = true;
        for (M3u.Channel c : l) {
            keys.add(Sources.keyOf(c));
            allYt &= c.url.startsWith("https://www.youtube.com/@") && c.url.endsWith("/live")
                    && Streaming.kindOf(c.url) == Streaming.YOUTUBE;
            allAr &= c.country.equals("ar") && Streaming.isStreaming(c) && c.categories.equals("Streaming");
        }
        check(keys.size() == l.size(), "cada canal con su propia clave (favoritos y recientes no se pisan)");
        check(allYt, "todos van a la página /live de YouTube, que siempre apunta al vivo del día (sin id de video)");
        check(allAr, "todos argentinos, de la lista Streaming");
        check(l.get(2).alts.size() == 1 && l.get(2).alts.get(0).url.equals("https://www.twitch.tv/olgaenvivo")
                && Streaming.isStreaming(l.get(2).alts.get(0)), "Olga tiene Twitch de respaldo");
        check(l.get(6).alts.size() == 1 && l.get(6).alts.get(0).url.equals("https://www.twitch.tv/vorterixok"),
                "Vorterix tiene Twitch de respaldo");
        check(l.get(0).alts.size() == 1 && l.get(0).alts.get(0).url.equals("https://kick.com/luzutv")
                && Streaming.isStreaming(l.get(0).alts.get(0)), "Luzu tiene Kick de respaldo (y no Twitch: lo dejó en 2025)");
        boolean kickOnlyLuzu = true;
        for (int i = 1; i < l.size(); i++) {
            for (M3u.Channel a : l.get(i).alts) {
                kickOnlyLuzu &= Streaming.kindOf(a.url) != Streaming.KICK;
            }
        }
        check(kickOnlyLuzu, "por ahora solo Luzu tiene Kick");

        List<M3u.Channel> base = new ArrayList<M3u.Channel>();
        base.add(new M3u.Channel("El Trece", "http://x/13.m3u8", "ElTrece.ar@SD", null));
        base.add(new M3u.Channel("ESPN Premium", "http://x/espn.m3u8", "ESPNPremium.ar", null));
        List<M3u.Channel> all = Streaming.withStreaming(base);
        check(all.size() == 12 && all.get(0) == base.get(0) && all.get(1) == base.get(1),
                "se suman al final: el orden de inicio no cambia");
        check(Streaming.withStreaming(all) == all, "si ya están, no se repiten");
        check(Streaming.withStreaming(Collections.<M3u.Channel>emptyList()).size() == 10, "lista vacía => solo streaming");
    }

    static M3u.Channel find(List<M3u.Channel> l, String name) {
        for (M3u.Channel c : l) {
            if (c.name.equals(name)) {
                return c;
            }
        }
        return null;
    }

    static void liveNewsTests() {
        List<M3u.Channel> news = Streaming.liveNews();
        check(news.size() == 5, "5 señales de noticias por YouTube: " + news.size());
        boolean ok = true;
        for (M3u.Channel c : news) {
            ok &= Streaming.kindOf(c.url) == Streaming.YOUTUBE && c.url.startsWith("https://www.youtube.com/c/")
                    && c.country.equals("ar") && c.categories.equals("News") && !Streaming.isStreaming(c)
                    && Streaming.NEWS_SOURCE.equals(c.source) && Streaming.liveOnly(c) && Tabs.isNews(c);
        }
        check(ok, "todas van al vivo de YouTube del canal, argentinas, de noticias y fuera de la pestaña Streaming");

        // Lista como la real: TN y A24 con señal propia, C5N / LN+ / Crónica sin ninguna
        List<M3u.Channel> base = new ArrayList<M3u.Channel>();
        base.add(new M3u.Channel("El Trece", "http://x/13.m3u8", "ElTrece.ar@SD", null, "General", "ar"));
        base.add(new M3u.Channel("TN", "http://x/tn.m3u8", "TN.ar@SD", null, "News", "ar"));
        List<M3u.Channel> tnAlts = new ArrayList<M3u.Channel>();
        for (int i = 0; i < 8; i++) {
            tnAlts.add(new M3u.Channel("A24", "http://x/a24-" + i + ".m3u8", "A24.ar@SD", null, "News", "ar"));
        }
        base.add(new M3u.Channel("A24 (1080p)", "http://x/a24.m3u8", "A24.ar@SD", null, "News", "ar", "", "iptv-org", tnAlts));
        base.add(new M3u.Channel("TN", "http://y/tn-uy.m3u8", "TN.uy", null, "News", "uy")); // otro país: no se toca
        List<M3u.Channel> all = Streaming.withLiveNews(base);
        check(all.size() == 7, "se agregan C5N, Crónica y LN+ (no estaban): " + all.size());
        check(all.get(0) == base.get(0), "el orden de inicio no se toca");
        M3u.Channel tn = all.get(1);
        check(tn.url.equals("http://x/tn.m3u8") && tn.alts.size() == 1
                && tn.alts.get(0).url.equals("https://www.youtube.com/c/todonoticias/live"),
                "TN: primero su señal de siempre y YouTube de respaldo");
        check(!Streaming.liveOnly(tn) && Streaming.hasLiveNews(tn), "TN no es solo YouTube (si se cae se pasa al siguiente)");
        M3u.Channel a24 = all.get(2);
        check(a24.alts.size() == 8 && a24.alts.get(7).url.endsWith("/A24com/live"),
                "A24 con 8 respaldos: YouTube reemplaza al último (no pasa del máximo)");
        check(all.get(3).country.equals("uy") && all.get(3).alts.isEmpty(), "el TN de Uruguay no recibe el YouTube argentino");
        M3u.Channel c5n = find(all, "C5N");
        check(c5n != null && Streaming.liveOnly(c5n) && c5n.id.equals("C5N.ar"), "C5N entra, solo por YouTube, con su tvg-id");
        check(find(all, "Crónica TV") != null && find(all, "LN+") != null, "Crónica y LN+ entran");
        check(Streaming.withLiveNews(all) == all, "si ya están, no se repiten (misma lista)");
        check(Streaming.withLiveNews(Sources.unify(all)).size() == all.size(), "después de unificar tampoco se repiten");

        // Pestañas: Noticias con los argentinos en el orden de la grilla, Argentina con su sección
        List<M3u.Channel> full = Streaming.withStreaming(all);
        List<M3u.Channel> noticias = Tabs.build(Tabs.NEWS, full, Collections.<String>emptyList(),
                Collections.<String>emptyList());
        StringBuilder order = new StringBuilder();
        for (M3u.Channel c : noticias) {
            order.append(Sources.nameKey(c.name)).append(',');
        }
        check(order.toString().startsWith("tn,c5n,a24,cronica tv,ln+,"),
                "Noticias: TN, C5N, A24, Crónica, LN+ como la grilla: " + order);
        List<M3u.Channel> ar = Tabs.build(Tabs.ARGENTINA, full, Collections.<String>emptyList(),
                Collections.<String>emptyList());
        check(ar.contains(c5n) && app.tvcanales.Grilla.sectionOf(c5n).equals("Noticias"), "C5N en Argentina, sección Noticias");
        boolean inStreaming = false;
        for (M3u.Channel c : Tabs.build(Tabs.STREAMING, full, Collections.<String>emptyList(),
                Collections.<String>emptyList())) {
            inStreaming |= !Streaming.isStreaming(c);
        }
        check(!inStreaming, "la pestaña Streaming sigue solo con los de streaming");
        check(!Streaming.liveOnly(new M3u.Channel("X", "http://x/x.m3u8", "", null)), "un canal común no es solo YouTube");
    }

    static void tabTests() {
        List<M3u.Channel> base = new ArrayList<M3u.Channel>();
        base.add(new M3u.Channel("El Trece", "http://x/13.m3u8", "ElTrece.ar@SD", null, "General", "ar"));
        base.add(new M3u.Channel("Canal 10 Córdoba", "http://x/c10.m3u8", "Canal10.ar@SD", null, "General", "ar"));
        base.add(new M3u.Channel("TN", "http://x/tn.m3u8", "TN.ar@SD", null, "News", "ar"));
        List<M3u.Channel> all = Streaming.withStreaming(base);
        List<String> none = Collections.emptyList();

        List<M3u.Channel> st = Tabs.build(Tabs.STREAMING, all, none, none);
        check(st.size() == 10 && st.get(0).name.equals("Luzu TV") && st.get(9).name.equals("Neura"),
                "pestaña Streaming: los 10, en orden");
        check(Tabs.NAMES[Tabs.STREAMING].equals("Streaming") && Tabs.STREAMING == 9, "número nuevo (9): los guardados no cambian");
        int pos = -1;
        int count = 0;
        for (int i = 0; i < Tabs.ORDER.length; i++) {
            if (Tabs.ORDER[i] == Tabs.STREAMING) {
                pos = i;
                count++;
            }
        }
        check(count == 1 && pos == 4, "Streaming se ve una vez, después de Noticias (5.ª)");
        check(Tabs.ORDER[2] == Tabs.FOOTBALL && Tabs.ORDER[3] == Tabs.NEWS && Tabs.ORDER[0] == Tabs.FAVORITES,
                "Favoritos, Argentina, Fútbol y Noticias no se mueven");
        for (int t : new int[] {Tabs.ARGENTINA, Tabs.INTERIOR, Tabs.NEWS, Tabs.FOOTBALL, Tabs.DOCS, Tabs.MOVIES}) {
            boolean clean = true;
            for (M3u.Channel c : Tabs.build(t, all, none, none)) {
                clean &= !Streaming.isStreaming(c);
            }
            check(clean, "los de streaming no se cuelan en " + Tabs.NAMES[t]);
        }
        check(Tabs.build(Tabs.ALL, all, none, none).size() == 13, "en Todo sí están (al final)");
        List<String> favs = new ArrayList<String>();
        favs.add(Sources.keyOf(st.get(2)));
        List<M3u.Channel> f = Tabs.build(Tabs.FAVORITES, all, favs, none);
        check(f.size() == 1 && f.get(0).name.equals("Olga"), "un canal de streaming se puede guardar en Favoritos");
    }

    static void urlTests() {
        check(Streaming.kindOf("https://www.youtube.com/@luzutv/live") == Streaming.YOUTUBE, "youtube.com/@canal/live");
        check(Streaming.kindOf("https://www.youtube.com/c/c5n/live") == Streaming.YOUTUBE, "youtube.com/c/canal/live (Free-TV)");
        check(Streaming.kindOf("https://youtube.com/channel/UC123/live") == Streaming.YOUTUBE, "youtube.com/channel/id/live");
        check(Streaming.kindOf("https://m.youtube.com/watch?v=abc") == Streaming.YOUTUBE, "watch?v= también");
        check(Streaming.kindOf("https://www.twitch.tv/olgaenvivo") == Streaming.TWITCH, "twitch.tv/canal");
        check(Streaming.twitchLogin("https://www.twitch.tv/OlgaEnVivo/") .equals("olgaenvivo"), "usuario de Twitch en minúsculas");
        check(Streaming.kindOf("https://www.twitch.tv/videos/123") == Streaming.NONE, "un video viejo de Twitch no");
        check(Streaming.kindOf("https://www.youtube.com/@luzutv") == Streaming.NONE, "la página del canal sin /live no");
        check(Streaming.kindOf("https://youtube.com.ejemplo.net/x/live") == Streaming.NONE, "un host que imita a YouTube no");
        check(Streaming.kindOf("https://ejemplo.net/youtube.com/live") == Streaming.NONE, "youtube.com en la ruta no cuenta");
        check(Streaming.kindOf("http://x/13.m3u8") == Streaming.NONE && !Streaming.isLivePage("http://x/13.m3u8"),
                "un canal común no es página en vivo");
        check(Streaming.kindOf("https://kick.com/luzutv") == Streaming.KICK, "kick.com/canal");
        check(Streaming.kindOf("https://www.kick.com/LuzuTV/") == Streaming.KICK
                && Streaming.kickSlug("https://www.kick.com/LuzuTV/").equals("luzutv"), "canal de Kick en minúsculas");
        check(Streaming.kindOf("https://kick.com/luzutv/videos/abc") == Streaming.NONE, "un video viejo de Kick no");
        check(Streaming.kindOf("https://kick.com.ejemplo.net/luzutv") == Streaming.NONE, "un host que imita a Kick no");
        check(Streaming.kickChannelApi("luzutv").endsWith("/luzutv"), "los datos del canal de Kick");
        check(Streaming.kickHls("{\"slug\":\"x\",\"playback_url\":\"https://a.live-video.net/x.m3u8?token=1\","
                + "\"livestream\":{\"id\":1}}").equals("https://a.live-video.net/x.m3u8?token=1"), "Kick en vivo => playback_url");
        check(Streaming.kickHls("{\"playback_url\":\"https://a/x.m3u8\",\"livestream\":null}") == null,
                "Kick sin vivo => null aunque tenga playback_url");
        check(Streaming.kickHls("{\"playback_url\":\"https://a/x.m3u8\",\"livestream\":{},\"is_banned\":true}") == null,
                "canal suspendido => null");
        check(Streaming.kickHls("<html>Just a moment...</html>") == null, "página de control => null");
    }

    static void parseTests() {
        String page = "...\"streamingData\":{\"hlsManifestUrl\":\"https:\\/\\/manifest.googlevideo.com\\/api\\/manifest"
                + "\\/hls_variant\\/expire\\/1\\/file\\/index.m3u8?a=1\\u0026b=2\"}...";
        check("https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1/file/index.m3u8?a=1&b=2"
                .equals(Streaming.youtubeHls(page)), "saca la lista HLS de la página y la desescapa");
        check(Streaming.youtubeHls("\"hlsManifestUrl\":\"https://manifest.googlevideo.com/api/cortad") == null,
                "si la dirección quedó cortada, todavía no hay respuesta");
        check(Streaming.youtubeHls("<html>sin vivo</html>") == null, "sin lista => null");
        check(Streaming.youtubeHls("\"hlsManifestUrl\":\"javascript:alert(1)\"") == null, "solo direcciones http(s)");
        check(Streaming.youtubeOffline("{\"playabilityStatus\":{\"status\":\"LIVE_STREAM_OFFLINE\"}}"), "programado => apagado");
        check("dQw4w9WgXcQ".equals(Streaming.youtubeVideoId("<link rel=\"canonical\" href=\"https://www.youtube.com/watch?v=dQw4w9WgXcQ\">")),
                "saca el video en vivo del enlace canónico");
        check("dQw4w9WgXc_".equals(Streaming.youtubeVideoId("{\"videoDetails\":{\"videoId\":\"dQw4w9WgXc_\",\"title\":\"x\"}")),
                "o de los datos del video");
        check(Streaming.youtubeVideoId("<link rel=\"canonical\" href=\"https://www.youtube.com/@luzutv\">") == null,
                "la página del canal (sin vivo) no tiene video");
        check(Streaming.youtubeVideoId("{\"videoDetails\":{\"videoId\":\"<script>x\"}") == null, "id raro => null");
        check("Cgt4eA%3D%3D".equals(Streaming.youtubeVisitorData("ytcfg.set({\"VISITOR_DATA\":\"Cgt4eA%3D%3D\"})")),
                "saca la sesión de visitante");
        check(Streaming.youtubeVisitorData("<html></html>") == null, "sin sesión => null");
        check("2.20261201.01.00".equals(Streaming.youtubeClientVersion("\"INNERTUBE_CLIENT_VERSION\":\"2.20261201.01.00\"")),
                "saca la versión de la app web");
        check(Streaming.playabilitySummary("{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in\"}}")
                .equals("LOGIN_REQUIRED: Sign in"), "resume lo que contestó YouTube");
        check(Streaming.mobilePage("https://www.youtube.com/@luzutv/live").equals("https://m.youtube.com/@luzutv/live"),
                "página móvil");
        for (int i = 0; i < 4; i++) {
            Map<String, Object> req = app.tvcanales.MiniJson.asMap(app.tvcanales.MiniJson.parse(
                    Streaming.youtubePlayerRequest(i, "dQw4w9WgXcQ")));
            check(req != null && "dQw4w9WgXcQ".equals(req.get("videoId")), "pedido a YouTube como app " + i + " es JSON válido");
        }
        check(!Streaming.youtubeOffline("{\"isUpcoming\":true}"), "un sugerido programado no corta la búsqueda");

        String req = Streaming.twitchTokenRequest("olgaenvivo");
        Object parsed = app.tvcanales.MiniJson.parse(req);
        Map<String, Object> m = app.tvcanales.MiniJson.asMap(parsed);
        Map<String, Object> vars = m == null ? null : app.tvcanales.MiniJson.asMap(m.get("variables"));
        check(vars != null && "olgaenvivo".equals(vars.get("login")) && Boolean.TRUE.equals(vars.get("isLive")),
                "el pedido a Twitch es JSON válido con el canal");
        String[] tok = Streaming.twitchToken("{\"data\":{\"streamPlaybackAccessToken\":{\"value\":\"{\\\"a\\\":1}\","
                + "\"signature\":\"abc\"}}}");
        check(tok != null && tok[0].equals("{\"a\":1}") && tok[1].equals("abc"), "lee el permiso de Twitch");
        check(Streaming.twitchToken("{\"data\":{\"streamPlaybackAccessToken\":null}}") == null, "canal inexistente => null");
        check(Streaming.twitchToken("<html>error</html>") == null, "respuesta rara => null");
        String u = Streaming.twitchHls("olgaenvivo", "{\"a\":1}", "abc");
        check(u.startsWith("https://usher.ttvnw.net/api/channel/hls/olgaenvivo.m3u8?") && u.contains("sig=abc")
                && u.contains("token=%7B%22a%22%3A1%7D") && u.contains("supported_codecs=avc1"),
                "arma la lista de Twitch con el permiso codificado y solo H.264");
    }

    static void probeTests() throws Exception {
        setStatic("testYoutubeHost", "127.0.0.1:" + server.getAddress().getPort());
        setStatic("twitchGql", base + "/gql");
        setStatic("twitchUsher", base + "/hls/");
        setStatic("kickApi", base + "/kick/");
        setStatic("youtubeApi", base + "/youtubei/v1/player?prettyPrint=false");
        File f = File.createTempFile("streaming", ".txt");
        f.delete();
        StreamProbe p = new StreamProbe(f, "stagefright/1.2 (Linux;Android 9)", 8000);

        String yt = base + "/@luzutv/live";
        check(Streaming.kindOf(yt) == Streaming.YOUTUBE, "el servidor simulado cuenta como YouTube");
        StreamProbe.Result r = p.probeNow(yt, new HashMap<String, String>());
        check(r.alive && r.playUrl != null && r.playUrl.startsWith(base + "/yt/v720/"),
                "YouTube en vivo => reproduce su lista HLS, calidad liviana (" + r.reason + "): " + r.playUrl);
        check(lastPageUa != null && lastPageUa.contains("iPhone") && !lastPageUa.contains("Chrome"),
                "pide la página móvil como iPhone (al iPhone YouTube le da la lista HLS)");
        check(p.state(yt) == StreamProbe.ALIVE && p.playUrl(yt).equals(r.playUrl), "recuerda la lista resuelta");

        r = p.probeNow(base + "/@redirige/live", new HashMap<String, String>());
        check(r.alive && r.playUrl.startsWith(base + "/yt/"), "sigue la redirección de /live al video del día");

        String prog = base + "/@programado/live";
        r = p.probeNow(prog, new HashMap<String, String>());
        check(!r.alive && r.reason.equals("no está en vivo"), "programado => no está en vivo: " + r.reason);
        check(p.remainingMs(prog) <= 10L * 60 * 1000, "no en vivo se recuerda como mucho 10 min (puede arrancar)");
        r = p.probeNow(base + "/@apagado/live", new HashMap<String, String>());
        check(!r.alive && r.reason.equals("no está en vivo"), "sin vivo (página del canal) => no está en vivo");
        p.markDead(yt);
        check(p.remainingMs(yt) <= 10L * 60 * 1000, "si falla el reproductor, se vuelve a probar en 10 min como mucho");
        p.forget(yt);

        apiClients.clear();
        r = p.probeNow(base + "/@sinlista/live", new HashMap<String, String>());
        check(r.alive && r.playUrl != null && r.playUrl.startsWith(base + "/api/"),
                "la página no trae la lista: se la pide a YouTube como sus apps y anda (" + r.reason + ")");
        check(apiClients.size() == 2 && apiClients.get(0).equals("7") && apiClients.get(1).equals("2"),
                "prueba las apps en orden (tele, web móvil…) y para apenas una anda: " + apiClients);
        check(lastApiBody.contains("\"videoId\":\"AbCdEfGh_-1\"") && lastApiBody.contains("\"clientName\":\"MWEB\""),
                "pide el video en vivo de la página");
        check(lastApiBody.contains("\"clientVersion\":\"2.20261201.01.00\""), "web móvil con la versión que dice la página");
        check(lastApiUa.contains("iPhone"), "con el User-Agent de esa app");
        check(lastApiBody.contains("\"visitorData\":\"Cgt4eHh4eHh4eA%3D%3D\"") && lastApiVisitor.equals("Cgt4eHh4eHh4eA%3D%3D"),
                "con la sesión de visitante de la página");
        r = p.probeNow(base + "/@listarota/live", new HashMap<String, String>());
        check(r.alive && r.playUrl.startsWith(base + "/api/"), "lista de la página vencida (403) => respaldo: " + r.reason);
        r = p.probeNow(base + "/@nadie/live", new HashMap<String, String>());
        check(!r.alive && !r.reason.equals(StreamProbe.NOT_LIVE) && r.reason.startsWith("YouTube:"),
                "en vivo pero sin lista: no se confunde con \"no está en vivo\" (" + r.reason + ")");
        check(r.reason.contains("video ZZZZZZZZZZZ") && r.reason.contains("tv LOGIN_REQUIRED: Confirmá que no sos un bot"),
                "y en Diagnóstico queda qué contestó cada paso");
        r = p.probeNow(base + "/@noexiste/live", new HashMap<String, String>());
        check(!r.alive && r.reason.contains("404"), "usuario de YouTube equivocado => lo dice: " + r.reason);

        String tw = "https://www.twitch.tv/olgaenvivo";
        r = p.probeNow(tw, new HashMap<String, String>());
        check(r.alive && r.playUrl.equals(base + "/hls/olgaenvivo/v720/index.m3u8"),
                "Twitch en vivo => su lista HLS, sin la de solo audio (" + r.reason + "): " + r.playUrl);
        check(lastGqlClientId.equals("kimne78kx3ncx6brgo4mv6wki5h1ko") && lastGqlBody.contains("\"olgaenvivo\""),
                "pide el permiso a Twitch con el Client-ID público del reproductor web");
        r = p.probeNow("https://www.twitch.tv/vorterixok", new HashMap<String, String>());
        check(!r.alive, "Twitch sin vivo (404) => caído");
        check(p.remainingMs("https://www.twitch.tv/vorterixok") <= 10L * 60 * 1000, "y se vuelve a mirar en 10 min");
        r = p.probeNow("https://www.twitch.tv/noexiste", new HashMap<String, String>());
        check(!r.alive && r.reason.equals("no está en vivo"), "canal de Twitch inexistente => no está en vivo");

        r = p.probeNow("https://kick.com/luzutv", new HashMap<String, String>());
        check(r.alive && r.playUrl != null && r.playUrl.startsWith(base + "/kickhls/"),
                "Kick en vivo => la lista HLS de sus datos (" + r.reason + "): " + r.playUrl);
        check(lastKickUa.contains("Chrome/"), "le pide los datos a Kick como un navegador");
        r = p.probeNow("https://kick.com/apagado", new HashMap<String, String>());
        check(!r.alive && r.reason.equals("no está en vivo"), "Kick sin vivo (livestream null) => no está en vivo");
        check(p.remainingMs("https://kick.com/apagado") <= 10L * 60 * 1000, "y se vuelve a mirar en 10 min");
        r = p.probeNow("https://kick.com/bloqueado", new HashMap<String, String>());
        check(!r.alive && r.reason.contains("403") && !r.reason.equals("no está en vivo"),
                "Kick frena el pedido (403) => lo dice, no lo confunde con \"no está en vivo\": " + r.reason);
        r = p.probeNow("https://kick.com/noexiste", new HashMap<String, String>());
        check(!r.alive && r.reason.contains("no existe"), "canal de Kick inexistente => lo dice: " + r.reason);

        // Al reiniciar la app se recuerda que andaba, pero sin la lista: hay que averiguarla de nuevo
        p.probeNow(yt, new HashMap<String, String>());
        p.save();
        StreamProbe again = new StreamProbe(f, "x", 8000);
        check(again.state(yt) == StreamProbe.UNKNOWN && again.playUrl(yt) == null,
                "después de reiniciar, el canal de streaming se vuelve a resolver (no se reproduce la página)");
        f.delete();
    }
}
