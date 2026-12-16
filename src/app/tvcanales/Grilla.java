package app.tvcanales;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * La grilla argentina, armada como la de una compañía de cable: primero los tres canales de arranque
 * (El Trece, ESPN Premium, Telefe Buenos Aires) y después una sección por categoría, con los canales
 * más vistos primero. Lo argentino que no entra en la grilla (canales del interior, radios, religiosos,
 * versiones repetidas) va a la pestaña "Interior y más". Sin dependencias de Android.
 *
 * De dónde sale cada orden (ver también el README):
 * - Aire: rating SMAD (Kantar IBOPE) del 20 al 26 de abril de 2026; Net TV y Bravo, del 15 al 21 de diciembre de 2025.
 * - Noticias y el resto con medición: rating de TV paga de IBOPE, noviembre de 2026 (lunes a domingo, 7 a 24 h).
 * - Plim Plim: primero en YouTube Rating de Argentina (marzo de 2026).
 * - Lo que no tiene medición pública va después de lo medido, con criterio propio.
 */
public final class Grilla {

    /** Un canal de la grilla: claves en orden de preferencia (la primera que aparezca en la lista gana). */
    static final class Entry {
        final String[] keys;

        Entry(String... keys) {
            this.keys = keys;
        }
    }

    /** Una sección de la grilla (Aire, Noticias…), con sus canales del más visto al menos visto. */
    public static final class Section {
        public final String name;
        final Entry[] entries;

        Section(String name, Entry... entries) {
            this.name = name;
            this.entries = entries;
        }
    }

    /*
     * Claves:
     *   "Telefe.ar"             tvg-id sin la variante: vale cualquier "@SD", "@HD"…
     *   "Space.ar@Panregional"  tvg-id con la variante exacta
     *   "telefe"                nombre (sin tildes, mayúsculas ni calidad), solo canales argentinos o sin país
     */

    /** El orden de inicio: no se cambia. */
    static final String[] START_SECTIONS = {"Aire", "Deportes", "Aire"};
    static final Section START = new Section("Inicio",
            new Entry("ElTrece.ar", "el trece", "eltrece"),
            new Entry("ESPNPremium.ar", "espn premium", "espn premium argentina"),
            new Entry("TelefeBuenosAires.ar", "telefe buenos aires", "telefe ba"));

    public static final Section[] SECTIONS = {
        // Rating SMAD, 20 al 26 de abril de 2026: Telefe 8,22 · El Trece 4,41 · América 2,73 · El Nueve 1,36 ·
        // TV Pública 0,16. Net TV 0,16 y Bravo 0,06 (15 al 21 de diciembre de 2025).
        new Section("Aire",
            new Entry("Telefe.ar", "telefe"),
            new Entry("ElTrece.ar", "el trece"),
            new Entry("AmericaTV.ar", "america tv", "america tv argentina", "america"),
            new Entry("ElNueve.ar", "el nueve", "elnueve", "canal 9"),
            new Entry("TVPublica.ar", "tv publica", "television publica", "tv publica argentina"),
            new Entry("NETTV.ar", "net tv", "nettv"),
            new Entry("BravoTV.ar", "bravo tv")),
        // IBOPE TV paga, noviembre de 2026: TN 2,14 · C5N 1,83 · A24 1,36 · Crónica 0,90 · Canal 26 0,63 · LN+ 0,63.
        // Sin medición publicada: IP y +Perfil.
        new Section("Noticias",
            new Entry("TN.ar", "tn", "todo noticias", "tn todo noticias"),
            new Entry("C5N.ar", "c5n"),
            new Entry("A24.ar", "a24"),
            new Entry("CronicaTV.ar", "cronica tv", "cronica hd", "cronica"),
            new Entry("Canal26.ar", "canal 26", "canal26"),
            new Entry("LNPlus.ar", "ln+", "la nacion +", "la nacion plus", "ln plus", "lanacion+"),
            new Entry("IPNoticias.ar", "ip noticias", "ip"),
            new Entry("MasPerfil.ar", "+perfil", "perfil")),
        // IBOPE TV paga, noviembre de 2026: ESPN 0,79 · TyC Sports 0,69 · ESPN Premium 0,26 (arranque) · ESPN 2 0,16.
        // Sin medición publicada: el resto.
        new Section("Deportes",
            new Entry("ESPN.ar", "espn"),
            new Entry("TyCSports.ar", "tyc sports", "tyc"),
            new Entry("ESPN2.ar", "espn 2", "espn2"),
            new Entry("TNTSports.ar", "tnt sports"),
            new Entry("FoxSports.ar", "fox sports"),
            new Entry("DeporTV.ar", "deportv", "depor tv"),
            new Entry("ESPN3.ar", "espn 3", "espn3"),
            new Entry("ESPN4.ar", "espn 4", "espn4"),
            new Entry("FoxSports2.ar", "fox sports 2"),
            new Entry("FoxSports3.ar", "fox sports 3"),
            new Entry("AmericaSports.ar", "america sports")),
        // IBOPE TV paga, noviembre de 2026: Space 0,34. Sin medición publicada: el resto.
        new Section("Películas y series",
            new Entry("Space.ar@Panregional", "space"),
            new Entry("CineAr.ar", "cine ar", "cinear"),
            new Entry("Volver.ar", "volver"),
            new Entry("SonyChannel.ar", "sony channel"),
            new Entry("EuropaEuropa.ar", "europa europa"),
            new Entry("FilmArts.ar@Panregional", "film arts"),
            new Entry("XtremaAccion.ar", "xtrema accion"),
            new Entry("XtremaCineClasico.ar", "xtrema cine clasico"),
            new Entry("XtremaTerror.ar", "xtrema terror")),
        // IBOPE TV paga, noviembre de 2026: Ciudad Magazine 0,23. Sin medición publicada: el resto.
        new Section("Interés general",
            new Entry("CiudadMagazine.ar", "ciudad magazine"),
            new Entry("ElGourmet.ar@Panregional", "ElGourmet.ar@South", "el gourmet"),
            new Entry("CarasTV.ar", "caras tv"),
            new Entry("ArgentinisimaSatelital.ar", "argentinisima satelital", "argentinisima"),
            new Entry("GarageTVLatinAmerica.ar", "el garage tv", "el garage", "garage tv"),
            new Entry("ChacraTV.ar", "chacra tv")),
        // Señales públicas nacionales de cultura y ciencia (sin medición publicada).
        new Section("Cultura",
            new Entry("Encuentro.ar", "encuentro", "canal encuentro"),
            new Entry("TECTV.ar", "tec tv")),
        // Plim Plim: primero en YouTube Rating de Argentina (marzo de 2026). Sin medición publicada: el resto.
        new Section("Infantiles",
            new Entry("PlimPlim.ar", "plim plim"),
            new Entry("Pakapaka.ar", "pakapaka", "paka paka"),
            new Entry("DisneyJrLatinAmerica.ar@South", "DisneyJrLatinAmerica.ar@SouthHD",
                    "DisneyJrLatinAmerica.ar@Panregional", "disney junior", "disney jr"),
            new Entry("DisneyChannelLatinAmerica.ar@South", "DisneyChannelLatinAmerica.ar@Panregional",
                    "DisneyChannelLatinAmerica.ar@PanregionalHD", "disney channel"),
            new Entry("XtremaCartoons.ar", "xtrema cartoons")),
        // Sin medición publicada: canales de música de alcance nacional.
        new Section("Música",
            new Entry("QuieroMusicaenmiIdioma.ar", "quiero musica en mi idioma", "quiero"),
            new Entry("La100.ar", "la 100"),
            new Entry("CumbiaMix.ar", "cumbia mix"),
            new Entry("UrbanMix.ar", "urban mix"),
            new Entry("Retroclub.ar", "retroclub"),
            new Entry("MusicTop.ar", "musictop", "music top"),
            new Entry("AllegroHD.ar", "allegro", "allegro hd"),
            new Entry("KpopMix.ar", "kpop mix")),
    };

    /** Todas las entradas en orden (arranque + secciones) y la sección de cada una. */
    private static final Entry[] ENTRIES;
    private static final Section[] SECTION_OF;
    private static final Map<String, int[]> BY_FULL_ID = new HashMap<String, int[]>();
    private static final Map<String, int[]> BY_ID = new HashMap<String, int[]>();
    private static final Map<String, int[]> BY_NAME = new HashMap<String, int[]>();

    static {
        List<Entry> e = new ArrayList<Entry>();
        List<Section> s = new ArrayList<Section>();
        for (Entry x : START.entries) {
            e.add(x);
            s.add(START);
        }
        for (Section sec : SECTIONS) {
            for (Entry x : sec.entries) {
                e.add(x);
                s.add(sec);
            }
        }
        ENTRIES = e.toArray(new Entry[0]);
        SECTION_OF = s.toArray(new Section[0]);
        for (int i = 0; i < ENTRIES.length; i++) {
            String[] keys = ENTRIES[i].keys;
            for (int k = 0; k < keys.length; k++) {
                String key = keys[k];
                Map<String, int[]> m = key.indexOf('@') >= 0 ? BY_FULL_ID : key.indexOf('.') >= 0 ? BY_ID : BY_NAME;
                String norm = m == BY_NAME ? key : key.toLowerCase(Locale.ROOT);
                if (!m.containsKey(norm)) { // si un canal aparece dos veces (El Trece), gana el primer lugar
                    m.put(norm, new int[] {i, k});
                }
            }
        }
    }

    private Grilla() {
    }

    /** {entrada, clave} con que la grilla reconoce a [c], o null si no está en la grilla. */
    static int[] match(M3u.Channel c) {
        String id = c.id.toLowerCase(Locale.ROOT);
        if (id.length() > 0) {
            int[] hit = BY_FULL_ID.get(id);
            if (hit != null) {
                return hit;
            }
            int at = id.indexOf('@');
            hit = BY_ID.get(at >= 0 ? id.substring(0, at) : id);
            if (hit != null) {
                return hit;
            }
        }
        if (!c.country.equals("ar") && c.country.length() > 0) {
            return null;
        }
        return BY_NAME.get(Sources.nameKey(c.name));
    }

    /** Lo que se calcula sobre la lista completa (se guarda para no repetirlo en cada pestaña). */
    static final class Index {
        final List<M3u.Channel> argentina;
        final List<M3u.Channel> interior;
        /** Lugar en la grilla de cada canal que está en ella. */
        final Map<M3u.Channel, Integer> rank;

        Index(List<M3u.Channel> argentina, List<M3u.Channel> interior, Map<M3u.Channel, Integer> rank) {
            this.argentina = argentina;
            this.interior = interior;
            this.rank = rank;
        }
    }

    private static List<M3u.Channel> lastAll;
    private static Index lastIndex;

    static synchronized Index index(List<M3u.Channel> all) {
        if (all == lastAll && lastIndex != null) {
            return lastIndex;
        }
        int n = all.size();
        int[][] hits = new int[n][];
        int[] bestKey = new int[ENTRIES.length];
        java.util.Arrays.fill(bestKey, Integer.MAX_VALUE);
        for (int i = 0; i < n; i++) {
            M3u.Channel c = all.get(i);
            if (!c.country.equals("ar") && c.country.length() > 0 || Streaming.isStreaming(c)) {
                continue;
            }
            int[] h = match(c);
            hits[i] = h;
            if (h != null && h[1] < bestKey[h[0]]) {
                bestKey[h[0]] = h[1];
            }
        }
        // Cada entrada se queda con los canales de su clave preferida (por ejemplo, Disney "South" y no "Mexico")
        List<List<M3u.Channel>> byEntry = new ArrayList<List<M3u.Channel>>(ENTRIES.length);
        for (int e = 0; e < ENTRIES.length; e++) {
            byEntry.add(new ArrayList<M3u.Channel>(1));
        }
        List<M3u.Channel> interior = new ArrayList<M3u.Channel>();
        for (int i = 0; i < n; i++) {
            M3u.Channel c = all.get(i);
            int[] h = hits[i];
            if (h != null && h[1] == bestKey[h[0]]) {
                byEntry.get(h[0]).add(c);
            } else if (c.country.equals("ar") && !Streaming.isStreaming(c)) { // streaming: tiene su propia pestaña
                interior.add(c);
            }
        }
        List<M3u.Channel> argentina = new ArrayList<M3u.Channel>();
        Map<M3u.Channel, Integer> rank = new IdentityHashMap<M3u.Channel, Integer>();
        for (int e = 0; e < ENTRIES.length; e++) {
            for (M3u.Channel c : byEntry.get(e)) {
                rank.put(c, argentina.size());
                argentina.add(c);
            }
        }
        lastAll = all;
        lastIndex = new Index(argentina, interior, rank);
        return lastIndex;
    }

    /** La pestaña Argentina: arranque y después la grilla, sección por sección. */
    public static List<M3u.Channel> argentina(List<M3u.Channel> all) {
        return new ArrayList<M3u.Channel>(index(all).argentina);
    }

    /** La pestaña "Interior y más": lo argentino que no está en la grilla, en el orden de la lista. */
    public static List<M3u.Channel> interior(List<M3u.Channel> all) {
        return new ArrayList<M3u.Channel>(index(all).interior);
    }

    /**
     * Ordena los argentinos de [ar] como la grilla: primero los que están en ella (en su lugar) y después los demás,
     * en el orden en que vinieron.
     */
    public static List<M3u.Channel> sortArgentines(List<M3u.Channel> ar, List<M3u.Channel> all) {
        final Map<M3u.Channel, Integer> rank = index(all).rank;
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(ar);
        java.util.Collections.sort(out, new java.util.Comparator<M3u.Channel>() {
            @Override
            public int compare(M3u.Channel a, M3u.Channel b) {
                Integer ra = rank.get(a);
                Integer rb = rank.get(b);
                int x = ra == null ? Integer.MAX_VALUE : ra;
                int y = rb == null ? Integer.MAX_VALUE : rb;
                return x < y ? -1 : x > y ? 1 : 0; // estable: los de afuera quedan en su orden
            }
        });
        return out;
    }

    /** Sección de la grilla de [c] ("Aire", "Noticias"…; los de arranque, la suya); null si no está en ella. */
    public static String sectionOf(M3u.Channel c) {
        int[] h = match(c);
        if (h == null) {
            return null;
        }
        Section s = SECTION_OF[h[0]];
        return s == START ? START_SECTIONS[h[0]] : s.name;
    }
}
