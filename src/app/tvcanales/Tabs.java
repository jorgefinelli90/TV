package app.tvcanales;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Las pestañas de la guía: qué canales entran en cada una. Sin dependencias de Android. */
public final class Tabs {

    public static final int ARGENTINA = 0;
    public static final int DOCS = 1;
    public static final int MOVIES = 2;
    public static final int FAVORITES = 3;
    public static final int RECENT = 4;
    public static final int ALL = 5;
    public static final int NEWS = 6;
    public static final int FOOTBALL = 7;
    /** Lo argentino que no entra en la grilla: canales del interior, radios, religiosos, versiones repetidas. */
    public static final int INTERIOR = 8;
    /** Canales de streaming argentinos (Luzu, Olga, Vorterix…): ver Streaming. */
    public static final int STREAMING = 9;
    /** Nombre de cada pestaña, por su número (el número es lo que se guarda: no cambiarlo). */
    public static final String[] NAMES = {"Argentina", "Documentales", "Películas", "Favoritos", "Recientes", "Todo", "Noticias",
        "Fútbol", "Interior y más", "Streaming"};
    /** Ícono de cada pestaña, por su número. */
    public static final String[] ICONS = {"🇦🇷", "🌍", "🎬", "⭐", "🕘", "📺", "📰", "⚽", "🧭", "🎙️"};
    /**
     * Orden en que se muestran: Streaming después de Fútbol y Noticias (así esas no se mueven de lugar) y
     * "Interior y más" al final, para que no moleste.
     */
    public static final int[] ORDER = {FAVORITES, ARGENTINA, FOOTBALL, NEWS, STREAMING, DOCS, MOVIES, RECENT, ALL, INTERIOR};

    /**
     * El orden de pestañas que eligió el usuario ("3,0,7,…"). Se ignora lo que no sirve (números raros o repetidos) y las
     * pestañas que falten (por ejemplo, una nueva de una versión posterior) se agregan al final en su orden de siempre.
     */
    public static int[] parseOrder(String saved) {
        boolean[] seen = new boolean[NAMES.length];
        int[] out = new int[NAMES.length];
        int n = 0;
        if (saved != null) {
            for (String part : saved.split(",")) {
                try {
                    int t = Integer.parseInt(part.trim());
                    if (t >= 0 && t < NAMES.length && !seen[t]) {
                        seen[t] = true;
                        out[n++] = t;
                    }
                } catch (NumberFormatException ignored) {
                    // se saltea
                }
            }
        }
        for (int i = 0; i < ORDER.length; i++) {
            if (!seen[ORDER[i]]) {
                seen[ORDER[i]] = true;
                out[n++] = ORDER[i];
            }
        }
        return out;
    }

    public static String orderToString(int[] order) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < order.length; i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append(order[i]);
        }
        return b.toString();
    }

    /** El orden con la pestaña del lugar [from] llevada al lugar [to] (las del medio se corren uno). */
    public static int[] move(int[] order, int from, int to) {
        int[] out = order.clone();
        if (from < 0 || from >= out.length || to < 0 || to >= out.length || from == to) {
            return out;
        }
        int t = out[from];
        if (from < to) {
            System.arraycopy(out, from + 1, out, from, to - from);
        } else {
            System.arraycopy(out, to, out, to + 1, from - to);
        }
        out[to] = t;
        return out;
    }

    /**
     * Favoritos: [moving] pasa a ocupar el lugar de [target] (queda después si venía de antes, y antes si venía de
     * después: lo mismo que arrastrarlo encima). Devuelve una lista nueva; si falta alguno, la misma.
     */
    public static List<String> moveKey(List<String> keys, String moving, String target) {
        int from = keys.indexOf(moving);
        int to = keys.indexOf(target);
        if (from < 0 || to < 0 || from == to) {
            return keys;
        }
        List<String> out = new ArrayList<String>(keys);
        out.remove(from);
        out.add(to, moving);
        return out;
    }

    private static final String[] DOC_CATS = {"documentary", "science", "history", "nature", "travel", "animals"};
    private static final String[] DOC_WORDS = {"document", "docu", "histor", "natur", "discovery", "animal",
        "smithsonian", "ciencia", "science", "wild", "planet", "curios", "investiga", "geographic", "natgeo"};
    private static final String[] MOVIE_WORDS = {"cine", "movie", "pelicul", "film", "cinema", "peli"};
    private static final String[] NEWS_WORDS = {"noticia", "news", "noticiero", "informativ"};
    /** Canales de noticias que se reconocen por el nombre aunque la lista no diga la categoría. */
    private static final java.util.Set<String> NEWS_NAMES = new java.util.HashSet<String>(java.util.Arrays.asList(
            "tn", "c5n", "a24", "ln+", "cronica", "cnn", "telesur", "euronews", "canal 26", "dw", "france 24",
            "france24", "bbc news", "ntn24", "cronica hd", "ip noticias", "rt"));

    private Tabs() {
    }

    static boolean hasCat(String cats, String[] wanted) {
        for (int i = 0; i < wanted.length; i++) {
            if (Labels.hasCategory(cats, wanted[i])) {
                return true;
            }
        }
        return false;
    }

    /** true si alguna palabra del nombre empieza con alguno de los prefijos. */
    static boolean nameStarts(String name, String[] prefixes) {
        String n = ChannelOrder.norm(name);
        if (n.length() == 0) {
            return false;
        }
        for (String w : n.split(" ")) {
            for (int i = 0; i < prefixes.length; i++) {
                if (w.startsWith(prefixes[i])) {
                    return true;
                }
            }
        }
        return n.contains("nat geo");
    }

    public static boolean isDoc(M3u.Channel c) {
        return hasCat(c.categories, DOC_CATS) || nameStarts(c.name, DOC_WORDS);
    }

    public static boolean isMovie(M3u.Channel c) {
        return Labels.hasCategory(c.categories, "movies") || nameStarts(c.name, MOVIE_WORDS);
    }

    private static final java.util.Set<String> FOOT_TOKENS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "tyc", "espn", "deportv", "dsports", "tudn", "dazn", "afa", "bein", "beinsports", "copa", "liga", "gol", "goltv",
            "golperu", "conmebol", "libertadores", "laliga", "bundesliga", "premier", "calcio", "futsal", "fifa"));
    private static final String[] FOOT_PREFIX = {"futbol", "football", "soccer"};
    private static final String[] FOOT_PHRASES = {"tnt sports", "fox sports", "directv sports", "win sports", "claro sports",
        "sky sports", "tigo sports", "espn premium", "tv publica deportes", "star+ sports"};
    private static final String[] NOT_FOOT = {"nba", "nfl", "ufc", "wwe", "golf", "tenis", "tennis", "f1", "formula", "nascar",
        "boxeo", "boxing", "mlb", "nhl", "poker", "pesca", "fishing", "cricket", "rugby", "moto", "racing", "hipic", "turf",
        "basquet", "basket", "volley", "voley", "esports", "gaming", "billar", "darts", "combat", "fight", "lucha", "mma"};

    /** Canales de fútbol (o de deportes que pasan fútbol: ESPN, TyC, TNT Sports, DeporTV…), no los de otros deportes. */
    public static boolean isFootball(M3u.Channel c) {
        String n = ChannelOrder.norm(c.name);
        if (n.length() == 0) {
            return false;
        }
        String[] words = n.split(" ");
        boolean explicit = false;
        for (String w : words) {
            for (String p : FOOT_PREFIX) {
                if (w.startsWith(p)) {
                    explicit = true;
                }
            }
        }
        if (explicit) {
            return true;
        }
        for (String w : words) {
            for (String p : NOT_FOOT) {
                if (w.startsWith(p)) {
                    return false;
                }
            }
        }
        for (String w : words) {
            if (FOOT_TOKENS.contains(w)) {
                return true;
            }
        }
        String spaced = " " + n + " ";
        for (String ph : FOOT_PHRASES) {
            if (spaced.contains(" " + ph + " ")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isNews(M3u.Channel c) {
        if (Labels.hasCategory(c.categories, "news") || nameStarts(c.name, NEWS_WORDS)) {
            return true;
        }
        String k = Sources.nameKey(c.name);
        if (NEWS_NAMES.contains(k)) {
            return true;
        }
        String first = k.indexOf(' ') > 0 ? k.substring(0, k.indexOf(' ')) : k;
        return first.equals("cnn") || first.equals("c5n") || first.equals("a24") || first.equals("tn") && k.length() <= 3;
    }

    /**
     * Los canales de la pestaña [tab], en el orden de la lista ([favorites] y [recent]: en su propio orden).
     * [favorites] y [recent] son claves de Sources.keyOf.
     */
    public static List<M3u.Channel> build(int tab, List<M3u.Channel> all, List<String> favorites, List<String> recent) {
        List<M3u.Channel> out = new ArrayList<M3u.Channel>();
        if (tab == FAVORITES || tab == RECENT) {
            Map<String, M3u.Channel> byKey = new HashMap<String, M3u.Channel>(all.size() * 2);
            for (int i = 0; i < all.size(); i++) {
                String k = Sources.keyOf(all.get(i));
                if (!byKey.containsKey(k)) {
                    byKey.put(k, all.get(i));
                }
            }
            List<String> keys = tab == FAVORITES ? favorites : recent;
            for (int i = 0; i < keys.size(); i++) {
                M3u.Channel c = byKey.get(keys.get(i));
                if (c != null) {
                    out.add(c);
                }
            }
            return out;
        }
        if (tab == ALL) {
            return new ArrayList<M3u.Channel>(all);
        }
        if (tab == ARGENTINA) {
            return Grilla.argentina(all); // grilla de cable: arranque y después por categoría, los más vistos primero
        }
        if (tab == INTERIOR) {
            return Grilla.interior(all);
        }
        if (tab == STREAMING) {
            for (int i = 0; i < all.size(); i++) {
                if (Streaming.isStreaming(all.get(i))) {
                    out.add(all.get(i)); // en el orden de Streaming.CHANNELS: los más vistos primero
                }
            }
            return out;
        }
        // Fútbol, Noticias, Documentales y Películas: primero los argentinos (en el orden de la grilla), después el resto
        List<M3u.Channel> rest = new ArrayList<M3u.Channel>();
        for (int i = 0; i < all.size(); i++) {
            M3u.Channel c = all.get(i);
            if (Streaming.isStreaming(c)) {
                continue; // tienen su propia pestaña
            }
            boolean in = tab == DOCS ? isDoc(c) || Documentales.rank(c) >= 0 : tab == MOVIES ? isMovie(c) : tab == NEWS ? isNews(c)
                    : tab == FOOTBALL && isFootball(c);
            if (in) {
                (c.country.equals("ar") ? out : rest).add(c);
            }
        }
        out = Grilla.sortArgentines(out, all);
        if (tab == DOCS) {
            // después de los argentinos, los 22 que pidió Shorsh (solo señales oficiales y gratis), en su orden
            List<M3u.Channel> top = Documentales.featured(rest);
            out.addAll(top);
            rest.removeAll(top);
        }
        out.addAll(rest);
        return out;
    }

    /** Agrega [key] al principio de [list] (sin repetir), con un máximo de [max]. */
    public static List<String> pushFront(List<String> list, String key, int max) {
        List<String> out = new ArrayList<String>(list.size() + 1);
        out.add(key);
        for (int i = 0; i < list.size() && out.size() < max; i++) {
            if (!list.get(i).equals(key)) {
                out.add(list.get(i));
            }
        }
        return out;
    }
}
