package app.tvcanales;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ordena la lista: primero Telefe Buenos Aires, después los canales elegidos (en ese orden)
 * y al final todo el resto de la lista original, sin repetir ninguno.
 *
 * Como los nombres reales de la lista pueden variar un poco ("América TV (1080p)", "LN+", etc.),
 * cada canal elegido tiene varios nombres posibles y se compara sin mayúsculas, tildes ni
 * etiquetas entre paréntesis o corchetes.
 */
public final class ChannelOrder {

    private static final class Entry {
        final boolean argentinaOnly;
        final boolean allowPrefix;
        final String[] aliases;
        /** true: junta los canales de TODOS los nombres (no solo del primero que aparezca). */
        final boolean merge;
        /** true: de todas las versiones encontradas se queda solo con la de mayor resolución (la 1080p, etc.). */
        final boolean best;

        Entry(boolean argentinaOnly, boolean allowPrefix, String... aliases) {
            this(argentinaOnly, allowPrefix, false, false, aliases);
        }

        Entry(boolean argentinaOnly, boolean allowPrefix, boolean merge, String[] aliases) {
            this(argentinaOnly, allowPrefix, merge, false, aliases);
        }

        Entry(boolean argentinaOnly, boolean allowPrefix, boolean merge, boolean best, String[] aliases) {
            this.argentinaOnly = argentinaOnly;
            this.allowPrefix = allowPrefix;
            this.merge = merge;
            this.best = best;
            this.aliases = aliases;
        }
    }

    /*
     * Entry(soloArgentina, aceptarNombresQueEmpiezanAsí, nombres posibles...)
     * soloArgentina: si la lista identifica el país de cada canal, se descartan los homónimos de otros países
     *                (por ejemplo "América TV" de Perú o "Canal 26" de otro país).
     * Se prueban los nombres en orden y gana el primero que encuentre algo.
     */
    private static final Entry[] ENTRIES = new Entry[] {
        // 1) Arranque: El Trece (solo la versión de mayor resolución; las otras quedan en su lugar de siempre)
        new Entry(true, false, false, true, new String[] {"el trece", "eltrece"}),

        // 2) ESPN Premium (la lista trae varias versiones: se juntan todas)
        new Entry(true, false, true, new String[] {"espn premium", "espn premium hd", "espn premium argentina"}),

        // 3) Telefe Buenos Aires
        new Entry(true, true, "telefe buenos aires", "telefe ba"),

        // 4) Lista adjunta, en su orden
        new Entry(true, false, "america tv", "america tv argentina", "america"),
        new Entry(true, false, "telefe"),
        new Entry(true, true, "tv publica", "television publica", "tv publica argentina"),
        new Entry(true, false, "el nueve", "elnueve", "canal 9"),
        new Entry(true, false, "tn", "todo noticias", "tn todo noticias"),
        new Entry(true, false, "a24"),
        new Entry(true, false, "c5n"),
        new Entry(true, false, "cronica tv", "cronica hd", "cronica"),
        new Entry(true, false, "canal 26", "canal26"),
        new Entry(true, false, "ln+", "la nacion +", "la nacion plus", "ln plus", "lanacion+"),
        new Entry(true, false, "net tv", "nettv"),
        new Entry(true, true, "ciudad magazine"),
        new Entry(true, false, "encuentro", "canal encuentro"),
        new Entry(true, false, "ip", "ip noticias"),
        new Entry(true, false, "kzo"),
        new Entry(true, false, "diputados tv", "diputados", "hcdn tv"),
        new Entry(true, false, "deportv", "depor tv"),
        new Entry(true, false, "tyc sports", "tyc"),
        new Entry(false, false, "espn"),
        new Entry(false, false, "espn 2", "espn2"),
        new Entry(false, false, "espn 3", "espn3"),
        new Entry(false, false, "espn 4", "espn4"),
        new Entry(false, false, "fox sports"),
        new Entry(false, false, "fox sports 2", "fox sports2"),
        new Entry(false, false, "fox sports 3", "fox sports3"),
        new Entry(true, false, "el garage tv", "el garage"),
        new Entry(true, false, "america sports"),
        new Entry(true, true, "argentinisima satelital", "argentinisima"),

        // 5) Internacionales en español
        new Entry(false, true, "cnn en espanol", "cnn espanol"),
        new Entry(false, true, "dw espanol", "dw en espanol", "dw"),
        new Entry(false, true, "euronews espanol", "euronews spanish", "euronews"),
        new Entry(false, true, "france 24 en espanol", "france 24 espanol", "france 24"),
        new Entry(false, true, "telesur"),
        new Entry(false, true, "tve internacional", "tve int"),
        new Entry(false, true, "antena 3 internacional", "antena 3 int"),
        new Entry(false, true, "tv chile"),
        new Entry(false, true, "las estrellas"),
    };

    private ChannelOrder() {
    }

    /** Minúsculas, sin tildes, sin lo que esté entre () o [], solo letras, números y "+". */
    public static String norm(String s) {
        if (s == null) {
            return "";
        }
        // patrones ya compilados: String.replaceAll compila el patrón en cada llamada y esto corre por cada canal
        String t = MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("");
        t = t.toLowerCase(Locale.ROOT);
        t = BRACKETS.matcher(PARENS.matcher(t).replaceAll(" ")).replaceAll(" ");
        t = NON_WORD.matcher(t).replaceAll(" ").trim();
        return t;
    }

    static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}+");
    static final java.util.regex.Pattern PARENS = java.util.regex.Pattern.compile("\\([^)]*\\)");
    static final java.util.regex.Pattern BRACKETS = java.util.regex.Pattern.compile("\\[[^\\]]*\\]");
    static final java.util.regex.Pattern NON_WORD = java.util.regex.Pattern.compile("[^a-z0-9+]+");

    /** {@link #norm} del nombre del canal, calculado una sola vez por canal (la guía lo pide para todos al abrirse). */
    public static String normOf(M3u.Channel c) {
        String n = c.normCache;
        if (n == null) {
            n = norm(c.name);
            c.normCache = n;
        }
        return n;
    }

    /** true si el tvg-id termina en el código de país "ar" (ej. "Telefe.ar" o "Telefe.ar@SD"). */
    static boolean isArgentineId(String id) {
        if (id == null) {
            return false;
        }
        int at = id.indexOf('@');
        String head = at >= 0 ? id.substring(0, at) : id;
        int dot = head.lastIndexOf('.');
        return dot >= 0 && head.substring(dot + 1).equalsIgnoreCase("ar");
    }

    /** Lista ordenada + cuántos canales del principio son los "elegidos" (el resto va después). */
    public static final class Result {
        public final List<M3u.Channel> channels;
        public final int priorityCount;

        Result(List<M3u.Channel> channels, int priorityCount) {
            this.channels = channels;
            this.priorityCount = priorityCount;
        }
    }

    public static Result arrange(List<M3u.Channel> in) {
        int n = in.size();
        String[] names = new String[n];
        boolean[] argentine = new boolean[n];
        boolean listKnowsCountries = false;
        for (int i = 0; i < n; i++) {
            M3u.Channel c = in.get(i);
            names[i] = norm(c.name);
            argentine[i] = isArgentineId(c.id);
            if (argentine[i]) {
                listKnowsCountries = true;
            }
        }

        boolean[] used = new boolean[n];
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(n);

        for (int e = 0; e < ENTRIES.length; e++) {
            List<Integer> hits = find(ENTRIES[e], in, names, argentine, listKnowsCountries, used, false);
            if (hits.isEmpty() && ENTRIES[e].allowPrefix) {
                hits = find(ENTRIES[e], in, names, argentine, listKnowsCountries, used, true);
            }
            hits = withoutAudioOnly(hits, in);
            if (ENTRIES[e].best) {
                hits = bestOnly(hits, in);
            }
            for (int k = 0; k < hits.size(); k++) {
                int idx = hits.get(k);
                used[idx] = true;
                out.add(in.get(idx));
            }
        }

        int priorityCount = out.size();
        for (int i = 0; i < n; i++) {
            if (!used[i]) {
                out.add(in.get(i));
            }
        }
        return new Result(out, priorityCount);
    }

    /**
     * true si la URL es una pista de solo audio (ej. ".../tracks-v1a1/mono.m3u8"): suena pero no hay imagen.
     */
    public static boolean isAudioOnlyUrl(String url) {
        if (url == null) {
            return false;
        }
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) {
            u = u.substring(0, q);
        }
        return u.endsWith("/mono.m3u8") || u.contains("audio_only") || u.contains("audio-only")
                || u.contains("audioonly");
    }

    /** Resolución escrita en el nombre, por ejemplo "El Trece (1080p)" => 1080. 0 si no dice. */
    public static int resolutionOf(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,4})p").matcher(name == null ? "" : name);
        int best = 0;
        while (m.find()) {
            best = Math.max(best, Integer.parseInt(m.group(1)));
        }
        return best;
    }

    /** De varias versiones del mismo canal deja una: la de mayor resolución (si empatan, la primera de la lista). */
    private static List<Integer> bestOnly(List<Integer> hits, List<M3u.Channel> in) {
        if (hits.size() <= 1) {
            return hits;
        }
        int bestIdx = hits.get(0);
        int bestRes = resolutionOf(in.get(bestIdx).name);
        for (int k = 1; k < hits.size(); k++) {
            int r = resolutionOf(in.get(hits.get(k)).name);
            if (r > bestRes) {
                bestRes = r;
                bestIdx = hits.get(k);
            }
        }
        List<Integer> one = new ArrayList<Integer>(1);
        one.add(bestIdx);
        return one;
    }

    /**
     * Si un canal tiene varias versiones y alguna es de solo audio, esa se saca de la lista de elegidos
     * (queda al final, en "el resto"). Si todas son de solo audio, se dejan: es lo único que hay.
     */
    private static List<Integer> withoutAudioOnly(List<Integer> hits, List<M3u.Channel> in) {
        List<Integer> good = new ArrayList<Integer>(hits.size());
        for (int k = 0; k < hits.size(); k++) {
            if (!isAudioOnlyUrl(in.get(hits.get(k)).url)) {
                good.add(hits.get(k));
            }
        }
        return good.isEmpty() ? hits : good;
    }

    private static List<Integer> find(Entry entry, List<M3u.Channel> in, String[] names,
                                      boolean[] argentine, boolean listKnowsCountries,
                                      boolean[] used, boolean prefix) {
        boolean[] taken = new boolean[names.length];
        List<Integer> merged = new ArrayList<Integer>();
        for (int a = 0; a < entry.aliases.length; a++) {
            String alias = entry.aliases[a];
            List<Integer> hits = new ArrayList<Integer>();
            for (int i = 0; i < names.length; i++) {
                if (used[i]) {
                    continue;
                }
                boolean nameOk = prefix ? names[i].startsWith(alias + " ") : names[i].equals(alias);
                if (!nameOk) {
                    continue;
                }
                if (entry.argentinaOnly && listKnowsCountries
                        && !argentine[i] && in.get(i).id.length() > 0) {
                    continue;
                }
                hits.add(i);
            }
            if (!hits.isEmpty()) {
                if (!entry.merge) {
                    return hits;
                }
                for (int k = 0; k < hits.size(); k++) {
                    if (!taken[hits.get(k)]) {
                        taken[hits.get(k)] = true;
                        merged.add(hits.get(k));
                    }
                }
            }
        }
        if (entry.merge) {
            java.util.Collections.sort(merged);
        }
        return merged;
    }
}
