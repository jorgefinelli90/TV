package app.tvcanales;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Las listas de canales que se suman a la de siempre (español de iptv-org): las mismas que usa el repo
 * IPTV4FREE (su catálogo verificado, M3UPT, Free-TV e iptv-org completo). Sin dependencias de Android.
 *
 * Todo se baja desde internet en el celular; nada de estas listas viene dentro de la app.
 * Se descartan las cosas que el reproductor del celular (MediaPlayer) no puede abrir: YouTube, DASH (.mpd) y
 * las listas de películas a pedido (VOD).
 */
public final class Sources {

    public static final class Source {
        public final String id;
        public final String name;
        public final String url;
        /** true = el catálogo JSON de IPTV4FREE (no es una lista M3U). */
        public final boolean catalog;
        /** true = en esta lista el group-title es el país (Free-TV), no una categoría. */
        public final boolean groupIsCountry;
        /** Nombre corto para la ficha del canal. */
        public final String label;
        /** true = Pluto TV: categorías en castellano que se pasan a las de iptv-org. */
        public final boolean pluto;

        Source(String id, String name, String url, boolean catalog, boolean groupIsCountry, String label, boolean pluto) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.catalog = catalog;
            this.groupIsCountry = groupIsCountry;
            this.label = label;
            this.pluto = pluto;
        }
    }

    /** Fuente de la lista principal (la de siempre). */
    public static final String BASE_LABEL = "iptv-org";

    /** En este orden se suman al final de la lista principal. */
    public static final Source[] ALL = {
        new Source("iptvorg_ar", "iptv-org: todas las señales de Argentina",
                "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/ar.m3u", false, false, "iptv-org", false),
        new Source("pluto_ar", "Pluto TV Argentina (películas, documentales, series)",
                "https://raw.githubusercontent.com/BuddyChewChew/pluto/main/pluto_ar.m3u", false, false, "Pluto TV", true),
        new Source("i4f", "Catálogo IPTV4FREE (canales verificados)",
                "https://raw.githubusercontent.com/searadacunha/IPTV4FREE/main/hub/src/main/assets/catalog.json", true, false,
                "IPTV4FREE", false),
        new Source("m3upt", "M3UPT (Portugal y más)", "https://m3upt.com/iptv", false, false, "M3UPT", false),
        new Source("freetv", "Free-TV (canales abiertos del mundo)",
                "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8", false, true, "Free-TV", false),
        new Source("iptvorg", "iptv-org (todos los idiomas)", "https://iptv-org.github.io/iptv/index.m3u", false, false,
                "iptv-org", false),
    };

    /** Categorías de Pluto TV (en castellano) => las de iptv-org, para que entren en las pestañas y filtros. */
    static String plutoCategory(String g) {
        String k = ChannelOrder.norm(g);
        if (k.startsWith("pelicul") || k.startsWith("cine")) {
            return "Movies";
        }
        if (k.startsWith("curiosidad") || k.startsWith("investigacion") || k.startsWith("documental")
                || k.startsWith("historia") || k.startsWith("naturaleza") || k.startsWith("ciencia")) {
            return "Documentary";
        }
        if (k.startsWith("series") || k.startsWith("novelas")) {
            return "Series";
        }
        if (k.startsWith("kids") || k.startsWith("infantil") || k.startsWith("ninos")) {
            return "Kids";
        }
        if (k.startsWith("deportes")) {
            return "Sports";
        }
        if (k.startsWith("noticias")) {
            return "News";
        }
        if (k.startsWith("musica")) {
            return "Music";
        }
        if (k.startsWith("comedia")) {
            return "Comedy";
        }
        if (k.startsWith("retro")) {
            return "Classic";
        }
        if (k.startsWith("estilo de vida") || k.startsWith("cocina")) {
            return "Lifestyle";
        }
        if (k.startsWith("anime")) {
            return "Animation";
        }
        if (k.startsWith("reality") || k.startsWith("competencia")) {
            return "Entertainment";
        }
        return g == null ? "" : g.trim();
    }

    private Sources() {
    }

    // ------------------------------------------------------------------ lectura

    /** Lee el texto bajado de [s] y devuelve solo los canales que el celular puede reproducir. */
    public static List<M3u.Channel> parse(Source s, String text) {
        List<M3u.Channel> raw = s.catalog ? parseCatalog(text) : M3u.parse(text);
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            M3u.Channel c = raw.get(i);
            if (s.groupIsCountry) {
                if (c.categories.toUpperCase(Locale.ROOT).startsWith("VOD")) {
                    continue; // películas a pedido, no son canales en vivo
                }
                c = new M3u.Channel(c.name, c.url, c.id, c.headers, "", c.country);
            }
            if (s.pluto) {
                c = c.withCategories(plutoCategory(c.categories));
            }
            if (!playable(c.url)) {
                continue;
            }
            String clean = cleanName(c.name);
            if (!clean.equals(c.name)) {
                c = new M3u.Channel(clean, c.url, c.id, c.headers, c.categories, c.country);
            }
            out.add(c.withSource(s.label));
        }
        return out;
    }

    /** http(s), y no YouTube ni DASH (el reproductor del celular no los abre). */
    static boolean playable(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return false;
        }
        String host;
        String path;
        try {
            URI u = new URI(url.replace(" ", "%20"));
            host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            path = u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return false;
        }
        if (host.endsWith("youtube.com") || host.endsWith("youtu.be")) {
            return false;
        }
        return !path.endsWith(".mpd");
    }

    /** Saca los símbolos ⓐ-ⓩ / Ⓐ-Ⓩ que Free-TV agrega al nombre (YouTube, geo-bloqueo, etc.). */
    static String cleanName(String name) {
        StringBuilder b = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch >= 'Ⓐ' && ch <= 'ⓩ') {
                continue;
            }
            b.append(ch);
        }
        String t = b.toString().replaceAll("\\s{2,}", " ").trim();
        return t.length() == 0 ? name : t;
    }

    // ------------------------------------------------------------------ catálogo IPTV4FREE

    /**
     * {"checked":"…","rows":[{"cat":"live","row":"pt","items":[{"n":nombre,"u":url,"id":tvg-id,"c":país,…}]}]}
     * La categoría sale de "cat" y "row" (kids, music, news, sport, docs, movies, series).
     */
    static List<M3u.Channel> parseCatalog(String json) {
        List<M3u.Channel> out = new ArrayList<M3u.Channel>();
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        List<Object> rows = root == null ? null : MiniJson.asList(root.get("rows"));
        if (rows == null) {
            return out;
        }
        for (int r = 0; r < rows.size(); r++) {
            Map<String, Object> row = MiniJson.asMap(rows.get(r));
            if (row == null) {
                continue;
            }
            String category = categoryOf(MiniJson.str(row.get("cat")), MiniJson.str(row.get("row")));
            List<Object> items = MiniJson.asList(row.get("items"));
            if (items == null) {
                continue;
            }
            for (int i = 0; i < items.size(); i++) {
                Map<String, Object> it = MiniJson.asMap(items.get(i));
                if (it == null) {
                    continue;
                }
                String name = MiniJson.str(it.get("n"));
                String url = MiniJson.str(it.get("u"));
                if (name == null || url == null) {
                    continue;
                }
                String id = MiniJson.str(it.get("id"));
                String country = MiniJson.str(it.get("c"));
                String logo = MiniJson.str(it.get("l"));
                out.add(new M3u.Channel(name, url, id == null ? "" : id, new HashMap<String, String>(), category,
                        country == null ? "" : country, logo, "", null));
            }
        }
        return out;
    }

    static String categoryOf(String cat, String row) {
        if (cat == null) {
            return "";
        }
        if (cat.equals("sport")) {
            return "Sports";
        }
        if (cat.equals("docs")) {
            return "Documentary";
        }
        if (cat.equals("movies")) {
            return "Movies";
        }
        if (cat.equals("series")) {
            return "Series";
        }
        if (row != null && (row.equals("kids"))) {
            return "Kids";
        }
        if (row != null && row.equals("music")) {
            return "Music";
        }
        if (row != null && row.equals("news")) {
            return "News";
        }
        return "General";
    }

    // ------------------------------------------------------------------ mismo canal en varias listas

    private static final java.util.regex.Pattern QUALITY_PAREN =
            java.util.regex.Pattern.compile("\\((?:\\s*\\d{3,4}[pi]\\s*|\\s*(?:hd|fhd|uhd|sd|4k|hq)\\s*)\\)", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final Set<String> QUALITY_WORDS = new HashSet<String>(java.util.Arrays.asList(
            "hd", "fhd", "uhd", "sd", "4k", "hq", "720p", "1080p", "480p", "360p", "576p", "540p", "2160p"));

    /** Nombre para reconocer el mismo canal: sin tildes, sin calidad ("(1080p)", "HD") ni notas entre corchetes. */
    public static String nameKey(String name) {
        if (name == null) {
            return "";
        }
        String t = QUALITY_PAREN.matcher(name).replaceAll(" ").replaceAll("\\[[^\\]]*\\]", " ");
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        t = t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9+]+", " ").trim();
        StringBuilder b = new StringBuilder(t.length());
        for (String w : t.split(" ")) {
            if (w.length() == 0 || QUALITY_WORDS.contains(w)) {
                continue;
            }
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(w);
        }
        return b.toString();
    }

    /** Clave estable del canal (no cambia aunque cambie la dirección): sirve para favoritos y recientes. */
    public static String keyOf(M3u.Channel c) {
        String k = nameKey(c.name);
        return (k.length() == 0 ? c.url : k) + "|" + c.country;
    }

    /** Posición del canal con esa clave (ver {@link #keyOf}) en la lista, o {@code fallback} si no está. */
    public static int indexOfKey(java.util.List<M3u.Channel> l, String key, int fallback) {
        for (int i = 0; i < l.size(); i++) {
            if (keyOf(l.get(i)).equals(key)) {
                return i;
            }
        }
        return fallback;
    }

    /** Máximo de direcciones alternativas que se guardan por canal. */
    static final int MAX_ALTS = 8;

    /**
     * Junta los canales repetidos (mismo nombre y país, aunque vengan de listas distintas o en otra calidad):
     * queda el primero que aparece, en su lugar, y los otros pasan a ser sus direcciones alternativas.
     * Un canal sin país se junta con el primero del mismo nombre.
     */
    public static List<M3u.Channel> unify(List<M3u.Channel> in) {
        Map<String, List<M3u.Channel>> groups = new java.util.LinkedHashMap<String, List<M3u.Channel>>();
        Map<String, String> firstByName = new HashMap<String, String>();
        for (int i = 0; i < in.size(); i++) {
            M3u.Channel c = in.get(i);
            String nk = nameKey(c.name);
            String key;
            if (nk.length() == 0) {
                key = "\u0000" + c.url;
            } else {
                key = nk + "|" + c.country;
                if (!groups.containsKey(key)) {
                    if (c.country.length() == 0 && firstByName.containsKey(nk)) {
                        key = firstByName.get(nk);
                    } else if (c.country.length() > 0 && groups.containsKey(nk + "|")) {
                        key = nk + "|";
                    }
                }
                if (!firstByName.containsKey(nk)) {
                    firstByName.put(nk, key);
                }
            }
            List<M3u.Channel> g = groups.get(key);
            if (g == null) {
                g = new ArrayList<M3u.Channel>(2);
                groups.put(key, g);
            }
            g.add(c);
        }
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(groups.size());
        for (List<M3u.Channel> g : groups.values()) {
            M3u.Channel first = g.get(0);
            if (g.size() == 1 && first.alts.isEmpty()) {
                out.add(first);
                continue;
            }
            List<M3u.Channel> others = new ArrayList<M3u.Channel>();
            Set<String> urls = new HashSet<String>();
            urls.add(first.url);
            for (int k = 0; k < g.size(); k++) {
                M3u.Channel c = g.get(k);
                List<M3u.Channel> cand = new ArrayList<M3u.Channel>();
                if (k > 0) {
                    cand.add(c);
                }
                cand.addAll(c.alts);
                for (int j = 0; j < cand.size() && others.size() < MAX_ALTS; j++) {
                    M3u.Channel a = cand.get(j);
                    if (urls.add(a.url)) {
                        others.add(a.alts.isEmpty() ? a : new M3u.Channel(a.name, a.url, a.id, a.headers, a.categories,
                                a.country, a.logo, a.source, null));
                    }
                }
            }
            out.add(first.withAlts(others));
        }
        return out;
    }

    // ------------------------------------------------------------------ unión

    /**
     * Lista principal + las listas extra, sin repetir direcciones. Lo de [base] queda tal cual y primero
     * (así el canal que se está mirando conserva su posición); lo nuevo se agrega al final, en el orden dado.
     */
    public static List<M3u.Channel> merge(List<M3u.Channel> base, List<List<M3u.Channel>> extras) {
        Set<String> seen = new HashSet<String>(Math.max(16, base.size() * 2));
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(base.size());
        for (int i = 0; i < base.size(); i++) {
            seen.add(base.get(i).url);
            out.add(base.get(i));
        }
        for (int e = 0; e < extras.size(); e++) {
            List<M3u.Channel> list = extras.get(e);
            if (list == null) {
                continue;
            }
            for (int i = 0; i < list.size(); i++) {
                M3u.Channel c = list.get(i);
                if (seen.add(c.url)) {
                    out.add(c);
                }
            }
        }
        return out;
    }
}
