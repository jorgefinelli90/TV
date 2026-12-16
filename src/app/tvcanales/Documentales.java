package app.tvcanales;

import java.util.ArrayList;
import java.util.List;

/**
 * Los 22 canales que Shorsh quiere en Documentales, en su orden.
 *
 * Solo se destacan cuando la señal la publica gratis el propio dueño (OFFICIAL). Las copias de estas señales pagas
 * que aparecen en algunas listas con IPs sueltas o CDN de cableoperadores no se destacan: no son legales.
 * Cuando aparezca una señal oficial y gratis nueva de alguna de estas marcas, se suma a OFFICIAL.
 */
public final class Documentales {

    /** Los 22, en el orden que pidió Shorsh. */
    public static final String[] BRANDS = {
        "Discovery Channel", "Animal Planet", "Discovery Science", "Discovery Turbo", "Investigation Discovery (ID)",
        "TLC", "Discovery Home & Health", "HGTV", "Food Network", "Discovery Theater", "Discovery World",
        "Golf Channel", "Discovery Kids", "History Channel", "History 2 (H2)", "National Geographic (NatGeo)",
        "NatGeo Wild", "NatGeo Kids", "Discovery Civilization", "Discovery Travel & Living", "People+Arts", "Liv"};

    /**
     * Nombres (ya normalizados) que reconocen a cada marca. Se prueban de lo más específico a lo más general, así
     * "NatGeo Wild" no cae en "National Geographic" ni "Discovery Kids" en "Discovery Channel".
     */
    private static final Object[][] MATCH = {
        {16, new String[] {"natgeo wild", "nat geo wild", "national geographic wild"}},
        {17, new String[] {"natgeo kids", "nat geo kids", "national geographic kids"}},
        {15, new String[] {"natgeo", "nat geo", "national geographic"}},
        {14, new String[] {"history 2", "h2"}},
        {13, new String[] {"history channel", "history"}},
        {2, new String[] {"discovery science"}},
        {3, new String[] {"discovery turbo"}},
        {6, new String[] {"discovery home health", "discovery home and health", "home health"}},
        {9, new String[] {"discovery theater"}},
        {10, new String[] {"discovery world"}},
        {12, new String[] {"discovery kids"}},
        {18, new String[] {"discovery civilization"}},
        {19, new String[] {"discovery travel living", "discovery travel and living", "travel living"}},
        {4, new String[] {"investigation discovery", "id investigation discovery"}},
        {0, new String[] {"discovery channel", "discovery"}},
        {1, new String[] {"animal planet"}},
        {5, new String[] {"tlc"}},
        {7, new String[] {"hgtv"}},
        {8, new String[] {"food network"}},
        {11, new String[] {"golf channel"}},
        {20, new String[] {"people+arts", "people arts", "people + arts"}},
        {21, new String[] {"liv"}},
    };

    /**
     * Señales que publica gratis el propio dueño: {marca, pedazo de la dirección}.
     * - Food Network y HGTV de Italia: Warner Bros. Discovery las transmite abiertas (TV de aire en Italia), en italiano.
     * - National Geographic Abu Dhabi: la publica abierta Abu Dhabi Media, en árabe.
     */
    private static final Object[][] OFFICIAL = {
        {8, "streaming.aurora.enhanced.live/live/", "/IT_SIMULCAST/FOODNETWORK/"},
        {7, "streaming.aurora.enhanced.live/live/", "/IT_SIMULCAST/HGTV/"},
        {15, "cdn.mangomolo.com/nagtv/", ""},
    };

    private Documentales() {
    }

    /** Qué marca de las 22 es por el nombre (-1 si ninguna). */
    public static int brandOf(String name) {
        String n = " " + ChannelOrder.norm(name) + " ";
        if (n.trim().length() == 0) {
            return -1;
        }
        for (int i = 0; i < MATCH.length; i++) {
            String[] words = (String[]) MATCH[i][1];
            for (int j = 0; j < words.length; j++) {
                if (n.contains(" " + words[j] + " ")) {
                    return (Integer) MATCH[i][0];
                }
            }
        }
        return -1;
    }

    /** true si la dirección es una señal oficial y gratis de la marca [brand]. */
    static boolean isOfficial(int brand, String url) {
        if (url == null) {
            return false;
        }
        for (int i = 0; i < OFFICIAL.length; i++) {
            if ((Integer) OFFICIAL[i][0] == brand && url.contains((String) OFFICIAL[i][1])
                    && url.contains((String) OFFICIAL[i][2])) {
                return true;
            }
        }
        return false;
    }

    /**
     * El lugar del canal entre los 22 (0 = Discovery Channel) si es una de esas marcas y viene de una señal oficial y
     * gratis (la principal o alguna de repuesto); -1 si no.
     */
    public static int rank(M3u.Channel c) {
        int b = brandOf(c.name);
        if (b < 0) {
            return -1;
        }
        if (isOfficial(b, c.url)) {
            return b;
        }
        if (c.alts != null) {
            for (int i = 0; i < c.alts.size(); i++) {
                if (isOfficial(b, c.alts.get(i).url)) {
                    return b;
                }
            }
        }
        return -1;
    }

    /** Los destacados de [list], en el orden de Shorsh (estable entre canales de la misma marca). */
    public static List<M3u.Channel> featured(List<M3u.Channel> list) {
        List<M3u.Channel> out = new ArrayList<M3u.Channel>();
        for (int b = 0; b < BRANDS.length; b++) {
            for (int i = 0; i < list.size(); i++) {
                if (rank(list.get(i)) == b) {
                    out.add(list.get(i));
                }
            }
        }
        return out;
    }

    /** Las marcas de las 22 que hoy no tienen ninguna señal oficial y gratis en la lista. */
    public static List<String> missing(List<M3u.Channel> list) {
        boolean[] have = new boolean[BRANDS.length];
        for (int i = 0; i < list.size(); i++) {
            int r = rank(list.get(i));
            if (r >= 0) {
                have[r] = true;
            }
        }
        List<String> out = new ArrayList<String>();
        for (int b = 0; b < BRANDS.length; b++) {
            if (!have[b]) {
                out.add(BRANDS[b]);
            }
        }
        return out;
    }
}
