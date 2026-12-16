package app.tvcanales;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Canales de streaming argentinos (Luzu, Olga, Vorterix…). No vienen en ninguna lista M3U: transmiten por YouTube y
 * algunos también por Twitch, con un video nuevo cada día. Por eso cada canal se guarda como la página "en vivo" del canal
 * (youtube.com/@canal/live, twitch.tv/canal), que siempre apunta a la transmisión de hoy, y StreamProbe la convierte en
 * una lista HLS común en el momento de reproducir.
 *
 * Sin dependencias de Android, para probarlo en la JVM.
 */
public final class Streaming {

    /** Lista de origen ("source") de estos canales: así se los reconoce en las pestañas. */
    public static final String SOURCE = "Streaming";
    public static final String CATEGORY = "Streaming";

    /**
     * Los canales, de más a menos visto en vivo. Orden:
     * 1. Data Trip Streaming, noviembre de 2026 (espectadores simultáneos promedio en los vivos de YouTube, publicado por
     *    TotalMedios el 4/12/2026): Luzu TV 87.201, Bondi Live 26.396, Olga 23.649, La Casa (4.° de streaming, sin cifra),
     *    AZZ 16.283 (deportes), Urbana Play 13.223 (radios), Vorterix 8.712.
     * 2. Sin cifra de vivo publicada, por vistas en YouTube de noviembre de 2026 (YouTube Rating): Gelatina 26,7 M,
     *    Blender 23,0 M, Neura 2,6 M.
     * Columnas: nombre, usuario de YouTube (sin @), usuario de Twitch y canal de Kick (vacíos si no transmite ahí).
     * Twitch solo para los que hoy transmiten ahí (Olga y Vorterix: activos en diciembre de 2026 según Streams Charts).
     * Luzu dejó Twitch en octubre de 2025 y transmite en Kick (kick.com/luzutv). Para sumar otro canal que se mude a
     * Kick alcanza con escribir su canal en la cuarta columna.
     */
    static final String[][] CHANNELS = {
        {"Luzu TV", "luzutv", "", "luzutv"},
        {"Bondi Live", "Bondi_liveok", "", ""},
        {"Olga", "olgaenvivo_", "olgaenvivo", ""},
        {"La Casa Streaming", "somoslacasa", "", ""},
        {"AZZ", "somosazz", "", ""},
        {"Urbana Play", "UrbanaPlayFM", "", ""},
        {"Vorterix", "VorterixOficial", "vorterixok", ""},
        {"Gelatina", "SomosGelatina", "", ""},
        {"Blender", "estoesblender", "", ""},
        {"Neura", "NeuraMedia", "", ""},
    };

    // Direcciones de los servicios (se pueden cambiar en las pruebas para usar un servidor simulado).
    static String twitchGql = "https://gql.twitch.tv/gql";
    static String twitchUsher = "https://usher.ttvnw.net/api/channel/hls/";
    /** Datos públicos de un canal de Kick (los mismos que lee su página): /api/v2/channels/{canal}. */
    static String kickApi = "https://kick.com/api/v2/channels/";
    /** En las pruebas: un host simulado que se trata como si fuera youtube.com. */
    static String testYoutubeHost = null;

    /** Client-ID público del reproductor web de Twitch (el mismo que usan streamlink y otros reproductores). */
    static final String TWITCH_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko";
    /** Navegador de escritorio (Twitch). */
    static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Safari/537.36";
    /**
     * Safari de Mac para la página de YouTube: a Safari, YouTube le manda la lista HLS del vivo dentro de la página. A
     * Chrome ya casi nunca (le da otro formato que este reproductor no entiende), y por eso fallaban casi todos.
     */
    static final String SAFARI_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.3 Safari/605.1.15";
    /** Para pedirle a YouTube los datos del video en vivo como lo hacen sus apps (respaldo si la página no trae la lista). */
    static String youtubeApi = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";

    /** iPhone con Safari: la versión móvil de YouTube (m.youtube.com), que al iPhone le da el vivo en HLS. */
    static final String IPHONE_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_3_2 like Mac OS X) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.3.1 Mobile/15E148 Safari/604.1";

    public static final int YT_TV = 0;
    public static final int YT_MWEB = 1;
    public static final int YT_WEB = 2;
    public static final int YT_ANDROID = 3;

    /**
     * Apps de YouTube que se prueban, en orden, si la página no trajo la lista HLS: nombre, versión, número de cliente,
     * User-Agent y datos extra del equipo. Versiones de julio de 2026 (las de yt-dlp). Sin iOS (desde 2026 su vivo se corta
     * a los 30 segundos sin un permiso especial) ni Android VR (YouTube lo bloqueó en agosto de 2026).
     */
    static final String[][] YT_CLIENTS = {
        {"TVHTML5", "7.20260707.07.00", "7", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version", ""},
        {"MWEB", "2.20260708.05.00", "2", IPHONE_UA, ""},
        {"WEB", "2.20260708.00.00", "1", SAFARI_UA, ""},
        {"ANDROID", "21.26.364", "3", "com.google.android.youtube/21.26.364 (Linux; U; Android 14) gzip",
            "\"androidSdkVersion\":34,\"osName\":\"Android\",\"osVersion\":\"14\","},
    };
    static final String[] YT_CLIENT_LABELS = {"tv", "mweb", "web", "android"};
    /** Hasta dónde se lee la página de YouTube buscando el video (suele estar en los primeros cientos de KB). */
    static final int MAX_PAGE_BYTES = 3 * 1024 * 1024;

    public static final int NONE = 0;
    public static final int YOUTUBE = 1;
    public static final int TWITCH = 2;
    public static final int KICK = 3;

    private static final String HLS_KEY = "\"hlsManifestUrl\":\"";
    private static final Random RANDOM = new Random();

    private Streaming() {
    }

    // ------------------------------------------------------------------ canales

    public static String youtubeLive(String handle) {
        return "https://www.youtube.com/@" + handle + "/live";
    }

    public static String twitchPage(String login) {
        return "https://www.twitch.tv/" + login;
    }

    public static String kickPage(String slug) {
        return "https://kick.com/" + slug;
    }

    /** Los canales de streaming, en orden: YouTube como señal principal y Kick y Twitch (si hay) de respaldo. */
    public static List<M3u.Channel> channels() {
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(CHANNELS.length);
        for (int i = 0; i < CHANNELS.length; i++) {
            String[] row = CHANNELS[i];
            List<M3u.Channel> alts = new ArrayList<M3u.Channel>(2);
            if (row[3].length() > 0) {
                alts.add(channel(row[0], kickPage(row[3]), row[1], null));
            }
            if (row[2].length() > 0) {
                alts.add(channel(row[0], twitchPage(row[2]), row[1], null));
            }
            out.add(channel(row[0], youtubeLive(row[1]), row[1], alts));
        }
        return out;
    }

    private static M3u.Channel channel(String name, String url, String handle, List<M3u.Channel> alts) {
        // tvg-id propio (no choca con ninguno de iptv-org): sirve para favoritos y recientes
        return new M3u.Channel(name, url, "Streaming." + handle.toLowerCase() + ".ar", null, CATEGORY, "ar", "", SOURCE,
                alts);
    }

    /** true si es uno de los canales de streaming (o una de sus señales). */
    public static boolean isStreaming(M3u.Channel c) {
        return SOURCE.equals(c.source);
    }

    /** La lista completa con los canales de streaming al final (si ya estaban, la misma lista). */
    public static List<M3u.Channel> withStreaming(List<M3u.Channel> all) {
        for (int i = all.size() - 1; i >= 0; i--) {
            if (isStreaming(all.get(i))) {
                return all;
            }
        }
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(all.size() + CHANNELS.length);
        out.addAll(all);
        out.addAll(channels());
        return Collections.unmodifiableList(out);
    }

    // ------------------------------------------------------------------ noticias argentinas por YouTube

    /** Lista de origen de las señales de noticias que se ven por el vivo de YouTube del propio canal. */
    public static final String NEWS_SOURCE = "YouTube en vivo";

    /**
     * Canales de noticias argentinos que transmiten las 24 horas, gratis, en el vivo de su propio canal de YouTube. Las
     * listas M3U los traen solo así (o no los traen), y por eso no aparecían: C5N, LN+ y Crónica no tienen otra señal
     * pública. Columnas: nombre, tvg-id (el de la grilla, así quedan en su lugar en Argentina y Noticias y les llega la
     * guía), página del vivo (la de Free-TV, que las mantiene al día) y nombres con que las listas traen el mismo canal.
     * Orden: el de la grilla (rating de TV paga de IBOPE, noviembre de 2026).
     */
    static final String[][] LIVE_NEWS = {
        {"TN", "TN.ar", "https://www.youtube.com/c/todonoticias/live", "tn|todo noticias|tn todo noticias"},
        {"C5N", "C5N.ar", "https://www.youtube.com/c/c5n/live", "c5n"},
        {"A24", "A24.ar", "https://www.youtube.com/c/A24com/live", "a24"},
        {"Crónica TV", "CronicaTV.ar", "https://www.youtube.com/c/cronicatv/live", "cronica tv|cronica hd|cronica"},
        {"LN+", "LNPlus.ar", "https://www.youtube.com/c/LaNacionMas/live", "ln+|la nacion +|la nacion plus|ln plus"},
    };

    /** Las señales de noticias por YouTube, como canales sueltos (cada una sin respaldo). */
    public static List<M3u.Channel> liveNews() {
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(LIVE_NEWS.length);
        for (int i = 0; i < LIVE_NEWS.length; i++) {
            out.add(newsChannel(LIVE_NEWS[i]));
        }
        return out;
    }

    private static M3u.Channel newsChannel(String[] row) {
        return new M3u.Channel(row[0], row[2], row[1], null, "News", "ar", "", NEWS_SOURCE, null);
    }

    /** true si [c] es la señal de YouTube de un canal de noticias (o la tiene como respaldo). */
    public static boolean hasLiveNews(M3u.Channel c) {
        if (NEWS_SOURCE.equals(c.source)) {
            return true;
        }
        for (int i = 0; i < c.alts.size(); i++) {
            if (NEWS_SOURCE.equals(c.alts.get(i).source)) {
                return true;
            }
        }
        return false;
    }

    /**
     * true si [c] se ve solo por páginas "en vivo" (YouTube, Twitch): los de streaming y los de noticias que no tienen otra
     * señal (C5N, LN+, Crónica). A esos no se los oculta como caídos ni se salta al siguiente si fallan: se avisa por qué.
     */
    public static boolean liveOnly(M3u.Channel c) {
        if (isStreaming(c)) {
            return true;
        }
        if (!isLivePage(c.url)) {
            return false;
        }
        for (int i = 0; i < c.alts.size(); i++) {
            if (!isLivePage(c.alts.get(i).url)) {
                return false;
            }
        }
        return true;
    }

    /** true si [c] es el mismo canal que la fila [row] de LIVE_NEWS (por tvg-id, o por nombre si es argentino). */
    static boolean sameNews(M3u.Channel c, String[] row) {
        if (c.id.length() > 0) {
            String id = c.id.toLowerCase(java.util.Locale.ROOT);
            int at = id.indexOf('@');
            if ((at >= 0 ? id.substring(0, at) : id).equals(row[1].toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        if (c.country.length() > 0 && !c.country.equals("ar")) {
            return false;
        }
        String k = Sources.nameKey(c.name);
        String[] names = row[3].split("\\|");
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(k)) {
                return true;
            }
        }
        return false;
    }

    /**
     * La lista con las señales de noticias por YouTube: si el canal ya está (con otra señal), YouTube se le suma como
     * última señal de respaldo, así primero se prueba la que ya andaba; si no está, se agrega al final y la grilla lo pone
     * en su lugar. Si ya estaban, devuelve la misma lista.
     */
    public static List<M3u.Channel> withLiveNews(List<M3u.Channel> all) {
        List<M3u.Channel> out = null;
        for (int r = 0; r < LIVE_NEWS.length; r++) {
            String[] row = LIVE_NEWS[r];
            List<M3u.Channel> cur = out != null ? out : all;
            int found = -1;
            boolean has = false;
            for (int i = 0; i < cur.size() && !has; i++) {
                M3u.Channel c = cur.get(i);
                if (isStreaming(c)) {
                    continue;
                }
                if (c.url.equals(row[2])) {
                    has = true;
                }
                for (int j = 0; j < c.alts.size() && !has; j++) {
                    has = c.alts.get(j).url.equals(row[2]);
                }
                if (!has && found < 0 && sameNews(c, row)) {
                    found = i;
                }
            }
            if (has) {
                continue;
            }
            if (out == null) {
                out = new ArrayList<M3u.Channel>(all);
            }
            if (found >= 0) {
                M3u.Channel c = out.get(found);
                List<M3u.Channel> alts = new ArrayList<M3u.Channel>(c.alts);
                if (alts.size() >= Sources.MAX_ALTS) {
                    alts.remove(alts.size() - 1); // la de YouTube anda siempre: vale más que la última de la lista
                }
                alts.add(newsChannel(row));
                out.set(found, c.withAlts(alts));
            } else {
                out.add(newsChannel(row));
            }
        }
        return out == null ? all : Collections.unmodifiableList(out);
    }

    // ------------------------------------------------------------------ páginas "en vivo"

    /** YOUTUBE, TWITCH, KICK o NONE según la dirección: una página que hay que convertir antes de reproducir. */
    public static int kindOf(String url) {
        String host = host(url);
        if (host == null) {
            return NONE;
        }
        String path = path(url);
        boolean yt = host.equals("youtube.com") || host.endsWith(".youtube.com")
                || testYoutubeHost != null && host.equals(testYoutubeHost);
        if (yt && (path.endsWith("/live") || path.startsWith("/watch"))) {
            return YOUTUBE;
        }
        if ((host.equals("twitch.tv") || host.endsWith(".twitch.tv")) && twitchLogin(url) != null) {
            return TWITCH;
        }
        if ((host.equals("kick.com") || host.equals("www.kick.com")) && kickSlug(url) != null) {
            return KICK;
        }
        return NONE;
    }

    public static boolean isLivePage(String url) {
        return kindOf(url) != NONE;
    }

    /** "https://www.twitch.tv/olgaenvivo" => "olgaenvivo"; null si no es la página de un canal. */
    public static String twitchLogin(String url) {
        String p = path(url);
        if (p == null || p.length() < 2) {
            return null;
        }
        String login = p.substring(1);
        if (login.endsWith("/")) {
            login = login.substring(0, login.length() - 1);
        }
        if (login.length() == 0 || login.length() > 25) {
            return null;
        }
        for (int i = 0; i < login.length(); i++) {
            char ch = login.charAt(i);
            if (!(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9' || ch == '_')) {
                return null;
            }
        }
        return login.toLowerCase();
    }

    /** "https://kick.com/luzutv" => "luzutv"; null si no es la página de un canal. */
    public static String kickSlug(String url) {
        String p = path(url);
        if (p == null || p.length() < 2) {
            return null;
        }
        String slug = p.substring(1);
        if (slug.endsWith("/")) {
            slug = slug.substring(0, slug.length() - 1);
        }
        if (slug.length() == 0 || slug.length() > 30) {
            return null;
        }
        for (int i = 0; i < slug.length(); i++) {
            char ch = slug.charAt(i);
            if (!(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9' || ch == '_' || ch == '-')) {
                return null;
            }
        }
        return slug.toLowerCase();
    }

    private static String host(String url) {
        int s = url.indexOf("://");
        if (s < 0) {
            return null;
        }
        int e = s + 3;
        while (e < url.length() && "/?#".indexOf(url.charAt(e)) < 0) {
            e++;
        }
        String h = url.substring(s + 3, e).toLowerCase();
        int at = h.lastIndexOf('@');
        if (at >= 0) {
            h = h.substring(at + 1);
        }
        int colon = h.indexOf(':');
        if (colon >= 0 && (testYoutubeHost == null || !h.equals(testYoutubeHost))) {
            h = h.substring(0, colon);
        }
        return h;
    }

    private static String path(String url) {
        int s = url.indexOf("://");
        if (s < 0) {
            return null;
        }
        int e = s + 3;
        while (e < url.length() && "/?#".indexOf(url.charAt(e)) < 0) {
            e++;
        }
        int q = e;
        while (q < url.length() && "?#".indexOf(url.charAt(q)) < 0) {
            q++;
        }
        return url.substring(e, q);
    }

    // ------------------------------------------------------------------ YouTube

    /** Cabeceras para pedir la página de YouTube. */
    public static void youtubeHeaders(Map<String, String> h) {
        h.put("User-Agent", SAFARI_UA);
        h.put("Accept", "text/html,application/xhtml+xml");
        h.put("Accept-Language", "es-AR,es;q=0.9");
        // Sin el aviso de cookies (en Argentina no aparece, pero en algunas redes sí)
        h.put("Cookie", "SOCS=CAI; CONSENT=YES+");
    }

    /**
     * Busca en un pedazo de la página de YouTube la lista HLS de la transmisión en vivo. Devuelve null si todavía no
     * apareció (o si el canal no está en vivo: un video común o uno programado no la tienen).
     */
    public static String youtubeHls(CharSequence page) {
        String s = page.toString();
        int i = s.indexOf(HLS_KEY);
        if (i < 0) {
            return null;
        }
        int start = i + HLS_KEY.length();
        int end = s.indexOf('"', start);
        if (end < 0) {
            return null; // cortado: hay que leer un poco más
        }
        String u = unescapeJson(s.substring(start, end));
        return u.startsWith("https://") || u.startsWith("http://") ? u : null;
    }

    private static final String CANONICAL_KEY = "<link rel=\"canonical\" href=\"https://www.youtube.com/watch?v=";
    private static final String DETAILS_KEY = "\"videoDetails\":{\"videoId\":\"";

    /** El video que muestra la página /live (el vivo de hoy, o uno programado); null si es la página del canal. */
    public static String youtubeVideoId(CharSequence page) {
        String s = page.toString();
        String id = idAfter(s, CANONICAL_KEY);
        return id != null ? id : idAfter(s, DETAILS_KEY);
    }

    private static String idAfter(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0 || i + key.length() + 11 > s.length()) {
            return null;
        }
        String id = s.substring(i + key.length(), i + key.length() + 11);
        return isVideoId(id) ? id : null;
    }

    static boolean isVideoId(String id) {
        if (id == null || id.length() != 11) {
            return false;
        }
        for (int i = 0; i < 11; i++) {
            char ch = id.charAt(i);
            if (!(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9' || ch == '-' || ch == '_')) {
                return false;
            }
        }
        return true;
    }

    public static String youtubePlayerRequest(int client, String videoId) {
        return youtubePlayerRequest(client, videoId, null, null);
    }

    /**
     * Cuerpo del pedido de datos del video como la app [client] de YT_CLIENTS. [visitorData] es la "sesión" de visitante
     * que dio la página (sin ella YouTube desconfía más); [version], la versión que dice la página (si es de esa app).
     */
    public static String youtubePlayerRequest(int client, String videoId, String visitorData, String version) {
        String[] c = YT_CLIENTS[client];
        String v = version != null ? version : c[1];
        return "{\"context\":{\"client\":{\"clientName\":\"" + c[0] + "\",\"clientVersion\":" + MiniJson.quote(v) + ","
                + c[4] + (visitorData != null ? "\"visitorData\":" + MiniJson.quote(visitorData) + "," : "")
                + "\"hl\":\"es-419\",\"gl\":\"AR\",\"utcOffsetMinutes\":-180}},\"videoId\":"
                + MiniJson.quote(videoId) + ",\"contentCheckOk\":true,\"racyCheckOk\":true}";
    }

    public static void youtubeClientHeaders(int client, Map<String, String> h) {
        youtubeClientHeaders(client, h, null, null);
    }

    /** Cabeceras del pedido de datos como la app [client]. */
    public static void youtubeClientHeaders(int client, Map<String, String> h, String visitorData, String version) {
        String[] c = YT_CLIENTS[client];
        h.put("User-Agent", c[3]);
        h.put("Content-Type", "application/json");
        h.put("X-YouTube-Client-Name", c[2]);
        h.put("X-YouTube-Client-Version", version != null ? version : c[1]);
        h.put("Origin", client == YT_MWEB ? "https://m.youtube.com" : "https://www.youtube.com");
        if (visitorData != null) {
            h.put("X-Goog-Visitor-Id", visitorData);
        }
    }

    /** La página móvil de YouTube (m.youtube.com) del mismo canal; en las pruebas, la misma dirección. */
    public static String mobilePage(String url) {
        return url.replace("://www.youtube.com/", "://m.youtube.com/").replace("://youtube.com/", "://m.youtube.com/");
    }

    /** Cabeceras para pedir la página móvil como un iPhone. */
    public static void mobileHeaders(Map<String, String> h) {
        h.put("User-Agent", IPHONE_UA);
        h.put("Accept", "text/html,application/xhtml+xml");
        h.put("Accept-Language", "es-AR,es;q=0.9");
        h.put("Cookie", "SOCS=CAI; CONSENT=YES+");
    }

    /** La "sesión" de visitante que YouTube pone en la página (VISITOR_DATA); null si no está. */
    public static String youtubeVisitorData(CharSequence page) {
        String s = page.toString();
        String v = stringAfter(s, "\"VISITOR_DATA\":\"");
        return v != null ? v : stringAfter(s, "\"visitorData\":\"");
    }

    /** La versión de la app web que dice la página (INNERTUBE_CLIENT_VERSION); null si no está. */
    public static String youtubeClientVersion(CharSequence page) {
        String v = stringAfter(page.toString(), "\"INNERTUBE_CLIENT_VERSION\":\"");
        return v != null && v.matches("[0-9.]{3,30}") ? v : null;
    }

    private static String stringAfter(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) {
            return null;
        }
        int start = i + key.length();
        int end = s.indexOf('"', start);
        if (end < 0 || end - start > 200 || end == start) {
            return null;
        }
        String v = unescapeJson(s.substring(start, end));
        for (int k = 0; k < v.length(); k++) {
            char ch = v.charAt(k);
            if (ch < 33 || ch > 126) {
                return null;
            }
        }
        return v;
    }

    /** Resumen corto de lo que contestó YouTube (para Diagnóstico): "OK", "LOGIN_REQUIRED: ...", etc. */
    public static String playabilitySummary(String json) {
        String st = stringAfter(json, "\"playabilityStatus\":{\"status\":\"");
        if (st == null) {
            return "sin datos";
        }
        int i = json.indexOf("\"playabilityStatus\"");
        String reason = i < 0 ? null : stringAfterLoose(json.substring(i, Math.min(json.length(), i + 600)), "\"reason\":\"");
        return reason != null ? st + ": " + reason : st;
    }

    private static String stringAfterLoose(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) {
            return null;
        }
        int end = s.indexOf('"', i + key.length());
        if (end < 0) {
            return null;
        }
        String r = unescapeJson(s.substring(i + key.length(), end));
        return r.length() > 80 ? r.substring(0, 80) + "…" : r;
    }

    /** true si en la página ya se ve que no hay nada en vivo (así no se sigue leyendo de más). */
    public static boolean youtubeOffline(CharSequence page) {
        // Solo el estado del video principal: otras marcas (como "isUpcoming") pueden ser de videos sugeridos
        return page.toString().indexOf("\"status\":\"LIVE_STREAM_OFFLINE\"") >= 0;
    }

    static String unescapeJson(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'u' && i + 5 < s.length()) {
                    try {
                        b.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                        i += 5;
                        continue;
                    } catch (NumberFormatException ignored) {
                        // se deja tal cual
                    }
                } else if (n == '/' || n == '\\' || n == '"') {
                    b.append(n);
                    i++;
                    continue;
                }
            }
            b.append(c);
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ Kick

    /** Dirección de los datos del canal de Kick. */
    public static String kickChannelApi(String slug) {
        return kickApi + slug;
    }

    /** Cabeceras para pedirle a Kick los datos del canal (como su página en un navegador). */
    public static void kickHeaders(Map<String, String> h) {
        h.put("User-Agent", BROWSER_UA);
        h.put("Accept", "application/json");
        h.put("Accept-Language", "es-AR,es;q=0.9");
    }

    /**
     * La lista HLS del vivo de Kick, sacada de los datos del canal: "playback_url" mientras "livestream" no sea null.
     * null si no está en vivo, si el canal no existe o si la respuesta no sirve (por ejemplo, una página de control).
     */
    public static String kickHls(String json) {
        try {
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
            if (root == null || root.get("livestream") == null || MiniJson.asMap(root.get("livestream")) == null) {
                return null;
            }
            if (Boolean.TRUE.equals(root.get("is_banned"))) {
                return null;
            }
            String u = MiniJson.str(root.get("playback_url"));
            return u != null && (u.startsWith("https://") || u.startsWith("http://")) ? u : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Twitch

    /** Cuerpo del pedido del permiso de reproducción (el mismo que hace el reproductor web de Twitch). */
    public static String twitchTokenRequest(String login) {
        String query = "query PlaybackAccessToken_Template($login: String!, $isLive: Boolean!, $vodID: ID!, "
                + "$isVod: Boolean!, $playerType: String!) { streamPlaybackAccessToken(channelName: $login, params: "
                + "{platform: \"web\", playerBackend: \"mediaplayer\", playerType: $playerType}) @include(if: $isLive) "
                + "{ value signature __typename } videoPlaybackAccessToken(id: $vodID, params: {platform: \"web\", "
                + "playerBackend: \"mediaplayer\", playerType: $playerType}) @include(if: $isVod) "
                + "{ value signature __typename }}";
        return "{\"operationName\":\"PlaybackAccessToken_Template\",\"query\":" + MiniJson.quote(query)
                + ",\"variables\":{\"isLive\":true,\"login\":" + MiniJson.quote(login)
                + ",\"isVod\":false,\"vodID\":\"\",\"playerType\":\"site\"}}";
    }

    /** Cabeceras del pedido a Twitch. */
    public static void twitchHeaders(Map<String, String> h) {
        h.put("Client-ID", TWITCH_CLIENT_ID);
        h.put("Content-Type", "text/plain;charset=UTF-8");
        h.put("User-Agent", BROWSER_UA);
    }

    /** {value, signature} de la respuesta de Twitch; null si el canal no existe o la respuesta no sirve. */
    public static String[] twitchToken(String json) {
        try {
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
            Map<String, Object> data = root == null ? null : MiniJson.asMap(root.get("data"));
            Map<String, Object> tok = data == null ? null : MiniJson.asMap(data.get("streamPlaybackAccessToken"));
            if (tok == null) {
                return null;
            }
            String value = MiniJson.str(tok.get("value"));
            String sig = MiniJson.str(tok.get("signature"));
            if (value == null || sig == null || value.length() == 0 || sig.length() == 0) {
                return null;
            }
            return new String[] {value, sig};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** La lista HLS del canal de Twitch (si no está en vivo, Twitch contesta 404). */
    public static String twitchHls(String login, String value, String sig) {
        return twitchUsher + login + ".m3u8?allow_source=true&allow_audio_only=false&fast_bread=true"
                + "&player_backend=mediaplayer&playlist_include_framerate=true&supported_codecs=avc1"
                + "&p=" + RANDOM.nextInt(9000000) + "&sig=" + enc(sig) + "&token=" + enc(value);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}
