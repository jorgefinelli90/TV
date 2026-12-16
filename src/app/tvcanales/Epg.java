package app.tvcanales;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Guía de programación (formato XMLTV). Lector propio y liviano: recorre el archivo una sola vez, sin cargarlo entero,
 * y se queda solo con los programas de los canales de la lista y de las horas que importan.
 * Sin dependencias de Android (se prueba en la JVM).
 */
public final class Epg {

    /**
     * Guías que se bajan: id, nombre, dirección. Pluto solo si esa fuente está activada.
     * Se leen en este orden y la primera que trae un canal gana: por eso la guía argentina con los mismos
     * identificadores que iptv-org va antes que epgshare01 (que queda de respaldo para lo que falte).
     * El id es el nombre del archivo guardado (epg_[id].xml.gz): no cambiarlo.
     */
    public static final String[][] SOURCES = {
        {"pluto", "Pluto TV", "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/all.xml.gz"},
        {"ar_iptv", "Argentina (epg-argentina)",
            "https://raw.githubusercontent.com/norbeex34/epg-argentina/main/epg/guia.xml.gz"},
        {"ar", "Argentina (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_AR1.xml.gz"},
    };

    public static final class Prog {
        public final long start;
        public final long stop;
        public final String title;
        public final String desc;

        public Prog(long start, long stop, String title, String desc) {
            this.start = start;
            this.stop = stop;
            this.title = title;
            this.desc = desc;
        }
    }

    /** Qué canales de la lista se buscan en la guía: por tvg-id y, si no, por nombre. */
    public static final class Wanted {
        /** tvg-id completo ("telefe.ar@sd"), para distinguir variantes del mismo canal (@SD, @South, @HD…). */
        final Map<String, String> byExact = new HashMap<String, String>();
        /** tvg-id sin la variante ("telefe.ar"). */
        final Map<String, String> byId = new HashMap<String, String>();
        final Map<String, String> byName = new HashMap<String, String>();
        final Set<String> ambiguous = new HashSet<String>();

        public int size() {
            return byId.size() + byName.size();
        }
    }

    private static final int MAX_DESC = 400;

    private Epg() {
    }

    // ------------------------------------------------------------------ emparejar canales

    /** "Telefe.ar@SD" => "telefe.ar". */
    static String normId(String id) {
        if (id == null) {
            return "";
        }
        int at = id.indexOf('@');
        return (at >= 0 ? id.substring(0, at) : id).trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** "Telefe.ar@SD" => "telefe.ar@sd" (completo, para emparejar la variante exacta). */
    static String exactId(String id) {
        return id == null ? "" : id.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Nombre comparable: sin calidad ni tildes, sin "Argentina" / "Latam" al final o al principio, y con
     * "Televisión" como "TV" ("Televisión Pública" = "TV Pública").
     */
    public static String looseName(String name) {
        String k = Sources.nameKey(name);
        StringBuilder b = new StringBuilder(k.length());
        for (String w : k.split(" ")) {
            if (w.length() == 0 || w.equals("argentina") || w.equals("arg") || w.equals("latam")) {
                continue;
            }
            if (w.equals("television")) {
                w = "tv";
            }
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(w);
        }
        return b.toString();
    }

    private static void putName(Wanted w, String nameKey, String key) {
        if (nameKey.length() == 0 || w.ambiguous.contains(nameKey)) {
            return;
        }
        String old = w.byName.get(nameKey);
        if (old == null) {
            w.byName.put(nameKey, key);
        } else if (!old.equals(key)) {
            w.byName.remove(nameKey);
            w.ambiguous.add(nameKey);
        }
    }

    /** Arma la búsqueda a partir de los canales (incluidas sus señales alternativas). La clave es Sources.keyOf. */
    public static Wanted wanted(List<M3u.Channel> all) {
        Wanted w = new Wanted();
        for (int i = 0; i < all.size(); i++) {
            M3u.Channel c = all.get(i);
            String key = Sources.keyOf(c);
            List<M3u.Channel> vs = new ArrayList<M3u.Channel>(1 + c.alts.size());
            vs.add(c);
            vs.addAll(c.alts);
            for (int j = 0; j < vs.size(); j++) {
                String ex = exactId(vs.get(j).id);
                if (ex.length() > 0 && !w.byExact.containsKey(ex)) {
                    w.byExact.put(ex, key);
                }
                String id = normId(vs.get(j).id);
                if (id.length() > 0 && !w.byId.containsKey(id)) {
                    w.byId.put(id, key);
                }
            }
            String ln = looseName(c.name);
            putName(w, ln + "|" + c.country, key);
            putName(w, ln + "|*", key);
        }
        return w;
    }

    /** Qué tan seguro es un emparejamiento: menor es mejor. */
    static final int BY_EXACT_ID = 0;
    static final int BY_ID = 1;
    static final int BY_NAME = 2;

    /** Clave de canal de la lista para un canal de la guía, o null. */
    static String match(Wanted w, String epgId, List<String> names) {
        Object[] r = matchRank(w, epgId, names);
        return r == null ? null : (String) r[0];
    }

    /** {clave, rango (Integer)} o null. */
    static Object[] matchRank(Wanted w, String epgId, List<String> names) {
        String k = w.byExact.get(exactId(epgId));
        if (k != null) {
            return new Object[] {k, BY_EXACT_ID};
        }
        k = w.byId.get(normId(epgId));
        if (k != null) {
            return new Object[] {k, BY_ID};
        }
        String country = M3u.countryOf(epgId);
        for (int i = 0; i < names.size(); i++) {
            String ln = looseName(names.get(i));
            if (ln.length() == 0) {
                continue;
            }
            if (country.length() > 0) { // la guía dice el país: solo un canal de ese país, o uno sin país conocido
                k = w.byName.get(ln + "|" + country);
                if (k == null) {
                    k = w.byName.get(ln + "|");
                }
                if (k != null) {
                    return new Object[] {k, BY_NAME};
                }
                continue;
            }
            k = w.byName.get(ln + "|*");
            if (k != null) {
                return new Object[] {k, BY_NAME};
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ lectura

    /** Abre un archivo de guía, comprimido (.gz) o no: se reconoce solo. */
    public static Reader open(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 65536);
        in.mark(2);
        int b1 = in.read();
        int b2 = in.read();
        in.reset();
        InputStream s = b1 == 0x1f && b2 == 0x8b ? new GZIPInputStream(in, 65536) : in;
        return new InputStreamReader(s, "UTF-8");
    }

    /**
     * Lee una guía y devuelve, por clave de canal, sus programas entre [from] y [to] (ordenados).
     * Lo que ya esté en [into] no se pisa (la primera guía que trae un canal gana).
     */
    public static Map<String, List<Prog>> parse(Reader r, Wanted w, long from, long to, Map<String, List<Prog>> into)
            throws IOException {
        Map<String, List<Prog>> fresh = new HashMap<String, List<Prog>>();
        Scanner sc = new Scanner(r);
        Map<String, List<String>> names = new HashMap<String, List<String>>();
        Map<String, String> resolved = new HashMap<String, String>();
        // Varios canales de la guía pueden caer en el mismo canal de la lista (Telefe@SD y Telefe@HD, o el mismo
        // canal por id y por nombre): cada canal de la lista toma los programas de uno solo, el más seguro.
        Map<String, String> owner = new HashMap<String, String>();
        Map<String, Integer> ownerRank = new HashMap<String, Integer>();
        Set<String> skipKeys = into == null ? new HashSet<String>() : new HashSet<String>(into.keySet());

        String chanId = null;
        boolean inProg = false;
        String progKey = null;
        long pStart = 0;
        long pStop = 0;
        String title = null;
        String sub = null;
        String desc = null;
        String capture = null; // elemento cuyo texto se está juntando

        while (sc.next()) {
            if (sc.kind == Scanner.TEXT) {
                if (capture != null) {
                    sc.appendText();
                }
                continue;
            }
            String name = sc.name;
            if (sc.kind == Scanner.START) {
                if (name.equals("channel")) {
                    chanId = sc.attr("id");
                } else if (name.equals("display-name") && chanId != null && !inProg) {
                    capture = "display-name";
                    sc.startText();
                } else if (name.equals("programme")) {
                    inProg = true;
                    title = null;
                    sub = null;
                    desc = null;
                    progKey = null;
                    String ch = sc.attr("channel");
                    if (ch != null) {
                        if (resolved.containsKey(ch)) {
                            progKey = resolved.get(ch);
                        } else {
                            List<String> ns = names.get(ch);
                            Object[] m = matchRank(w, ch, ns == null ? Collections.<String>emptyList() : ns);
                            progKey = m == null ? null : (String) m[0];
                            if (progKey != null) {
                                int rank = (Integer) m[1];
                                String prev = owner.get(progKey);
                                if (prev == null) {
                                    owner.put(progKey, ch);
                                    ownerRank.put(progKey, rank);
                                } else if (rank < ownerRank.get(progKey)) {
                                    // este es más seguro: reemplaza lo que había traído el otro
                                    resolved.put(prev, null);
                                    fresh.remove(progKey);
                                    owner.put(progKey, ch);
                                    ownerRank.put(progKey, rank);
                                } else {
                                    progKey = null;
                                }
                            }
                            resolved.put(ch, progKey);
                        }
                    }
                    if (progKey != null && skipKeys.contains(progKey)) {
                        progKey = null;
                    }
                    if (progKey != null) {
                        pStart = parseTime(sc.attr("start"));
                        pStop = parseTime(sc.attr("stop"));
                        if (pStart <= 0 || pStop <= pStart || pStop <= from || pStart >= to) {
                            progKey = null;
                        }
                    }
                    if (sc.selfClosing) {
                        inProg = false;
                    }
                } else if (inProg && progKey != null && sc.selfClosing == false) {
                    if (name.equals("title") && title == null) {
                        capture = "title";
                        sc.startText();
                    } else if (name.equals("sub-title") && sub == null) {
                        capture = "sub-title";
                        sc.startText();
                    } else if (name.equals("desc") && desc == null) {
                        capture = "desc";
                        sc.startText();
                    }
                }
            } else if (sc.kind == Scanner.END) {
                if (capture != null && name.equals(capture)) {
                    String t = sc.text().trim();
                    if (capture.equals("display-name")) {
                        if (chanId != null && t.length() > 0) {
                            List<String> ns = names.get(chanId);
                            if (ns == null) {
                                ns = new ArrayList<String>(2);
                                names.put(chanId, ns);
                            }
                            ns.add(t);
                        }
                    } else if (capture.equals("title")) {
                        title = t;
                    } else if (capture.equals("sub-title")) {
                        sub = t;
                    } else {
                        desc = t.length() > MAX_DESC ? t.substring(0, MAX_DESC - 1) + "…" : t;
                    }
                    capture = null;
                } else if (name.equals("channel")) {
                    chanId = null;
                } else if (name.equals("programme")) {
                    if (inProg && progKey != null && title != null && title.length() > 0) {
                        String full = sub == null || sub.length() == 0 || sub.equals(title) ? title
                                : sub.startsWith(title) ? sub : title + ": " + sub;
                        List<Prog> l = fresh.get(progKey);
                        if (l == null) {
                            l = new ArrayList<Prog>();
                            fresh.put(progKey, l);
                        }
                        l.add(new Prog(pStart, pStop, full, desc == null ? "" : desc));
                    }
                    inProg = false;
                    progKey = null;
                    capture = null;
                }
            }
        }
        Map<String, List<Prog>> out = into == null ? new HashMap<String, List<Prog>>() : into;
        Comparator<Prog> byStart = new Comparator<Prog>() {
            @Override
            public int compare(Prog a, Prog b) {
                return a.start < b.start ? -1 : a.start > b.start ? 1 : 0;
            }
        };
        for (Map.Entry<String, List<Prog>> e : fresh.entrySet()) {
            Collections.sort(e.getValue(), byStart);
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** El programa de ahora (índice 0, o null) y el siguiente (índice 1, o null). */
    public static Prog[] nowNext(List<Prog> l, long now) {
        Prog[] r = new Prog[2];
        if (l == null) {
            return r;
        }
        for (int i = 0; i < l.size(); i++) {
            Prog p = l.get(i);
            if (p.stop <= now) {
                continue;
            }
            if (p.start <= now) {
                r[0] = p;
                if (i + 1 < l.size()) {
                    r[1] = l.get(i + 1);
                }
            } else {
                r[1] = p;
            }
            break;
        }
        return r;
    }

    /** Lo que está en el aire y lo que sigue (hasta [max] programas), sin lo que ya terminó. Nunca null. */
    public static List<Prog> upcoming(List<Prog> l, long now, int max) {
        List<Prog> r = new ArrayList<Prog>();
        if (l == null) {
            return r;
        }
        for (int i = 0; i < l.size() && r.size() < max; i++) {
            Prog p = l.get(i);
            if (p.stop > now) {
                r.add(p);
            }
        }
        return r;
    }

    /** "20261215135700 +0000" (o "-0300", o sin zona = UTC) => milisegundos. 0 si no se entiende. */
    static long parseTime(String s) {
        if (s == null || s.length() < 12) {
            return 0;
        }
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int mo = Integer.parseInt(s.substring(4, 6));
            int d = Integer.parseInt(s.substring(6, 8));
            int h = Integer.parseInt(s.substring(8, 10));
            int mi = Integer.parseInt(s.substring(10, 12));
            int se = s.length() >= 14 && Character.isDigit(s.charAt(12)) ? Integer.parseInt(s.substring(12, 14)) : 0;
            long days = daysFromCivil(y, mo, d);
            long t = ((days * 24 + h) * 60 + mi) * 60 + se;
            String rest = s.length() > 14 ? s.substring(14).trim() : "";
            if (rest.length() >= 5 && (rest.charAt(0) == '+' || rest.charAt(0) == '-')) {
                int oh = Integer.parseInt(rest.substring(1, 3));
                int om = Integer.parseInt(rest.substring(3, 5));
                int off = (oh * 60 + om) * 60;
                t -= rest.charAt(0) == '+' ? off : -off;
            }
            return t * 1000L;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Días desde 1970-01-01 (algoritmo de H. Hinnant). */
    static long daysFromCivil(int y, int m, int d) {
        y -= m <= 2 ? 1 : 0;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    // ------------------------------------------------------------------ lector de etiquetas

    /** Recorre etiquetas y texto de un XML sencillo (sin validar). */
    static final class Scanner {
        static final int START = 1;
        static final int END = 2;
        static final int TEXT = 3;

        private final Reader in;
        private final char[] buf = new char[65536];
        private int pos;
        private int len;
        private final StringBuilder tag = new StringBuilder(256);
        private final StringBuilder text = new StringBuilder(256);
        private boolean collecting;
        private int pending = -1;

        int kind;
        String name;
        boolean selfClosing;

        Scanner(Reader in) {
            this.in = in;
        }

        private int read() throws IOException {
            if (pending >= 0) {
                int c = pending;
                pending = -1;
                return c;
            }
            if (pos >= len) {
                len = in.read(buf, 0, buf.length);
                pos = 0;
                if (len <= 0) {
                    return -1;
                }
            }
            return buf[pos++];
        }

        void startText() {
            text.setLength(0);
            collecting = true;
        }

        void appendText() {
            // el texto ya se fue juntando mientras se leía
        }

        String text() {
            collecting = false;
            return unescape(text.toString());
        }

        /** Avanza a la próxima etiqueta (o trozo de texto). false al final del archivo. */
        boolean next() throws IOException {
            int c = read();
            if (c < 0) {
                return false;
            }
            if (c != '<') {
                // texto hasta la próxima etiqueta
                while (c >= 0 && c != '<') {
                    if (collecting) {
                        text.append((char) c);
                    }
                    c = read();
                }
                if (c == '<') {
                    pending = '<';
                }
                kind = TEXT;
                return true;
            }
            tag.setLength(0);
            c = read();
            if (c == '!') { // comentario, CDATA o DOCTYPE
                StringBuilder head = new StringBuilder();
                for (int i = 0; i < 7 && (c = read()) >= 0; i++) {
                    head.append((char) c);
                    if (head.toString().startsWith("--") || head.toString().equals("[CDATA[")) {
                        break;
                    }
                    if (c == '>') {
                        break;
                    }
                }
                String h = head.toString();
                if (h.startsWith("--")) {
                    skipUntil("-->");
                } else if (h.equals("[CDATA[")) {
                    StringBuilder cd = new StringBuilder();
                    readUntil("]]>", cd);
                    if (collecting) {
                        text.append(cd.toString().replace("&", "&amp;").replace("<", "&lt;"));
                    }
                } else if (!h.endsWith(">")) {
                    skipUntil(">");
                }
                kind = TEXT;
                return true;
            }
            if (c == '?') {
                skipUntil("?>");
                kind = TEXT;
                return true;
            }
            char quote = 0;
            while (c >= 0) {
                if (quote != 0) {
                    if (c == quote) {
                        quote = 0;
                    }
                } else if (c == '"' || c == '\'') {
                    quote = (char) c;
                } else if (c == '>') {
                    break;
                }
                tag.append((char) c);
                c = read();
            }
            int n = tag.length();
            boolean closing = n > 0 && tag.charAt(0) == '/';
            selfClosing = n > 0 && tag.charAt(n - 1) == '/';
            int s = closing ? 1 : 0;
            int e = s;
            while (e < n && !Character.isWhitespace(tag.charAt(e)) && tag.charAt(e) != '/') {
                e++;
            }
            name = tag.substring(s, e);
            kind = closing ? END : START;
            return true;
        }

        private void skipUntil(String end) throws IOException {
            readUntil(end, null);
        }

        private void readUntil(String end, StringBuilder into) throws IOException {
            int matched = 0;
            int c;
            while ((c = read()) >= 0) {
                if (c == end.charAt(matched)) {
                    matched++;
                    if (matched == end.length()) {
                        return;
                    }
                } else {
                    if (into != null && matched > 0) {
                        into.append(end, 0, matched);
                    }
                    matched = c == end.charAt(0) ? 1 : 0;
                    if (into != null && matched == 0) {
                        into.append((char) c);
                    }
                }
            }
        }

        /** Valor de un atributo de la última etiqueta de apertura, o null. */
        String attr(String key) {
            int n = tag.length();
            int i = 0;
            while (i < n) {
                int k = tag.indexOf(key, i);
                if (k < 0) {
                    return null;
                }
                int after = k + key.length();
                boolean startOk = k > 0 && Character.isWhitespace(tag.charAt(k - 1));
                int j = after;
                while (j < n && Character.isWhitespace(tag.charAt(j))) {
                    j++;
                }
                if (startOk && j < n && tag.charAt(j) == '=') {
                    j++;
                    while (j < n && Character.isWhitespace(tag.charAt(j))) {
                        j++;
                    }
                    if (j < n && (tag.charAt(j) == '"' || tag.charAt(j) == '\'')) {
                        char q = tag.charAt(j);
                        int end = tag.indexOf(String.valueOf(q), j + 1);
                        if (end > j) {
                            return unescape(tag.substring(j + 1, end));
                        }
                    }
                    return null;
                }
                i = after;
            }
            return null;
        }
    }

    static String unescape(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '&') {
                b.append(c);
                continue;
            }
            int semi = s.indexOf(';', i);
            if (semi < 0 || semi - i > 10) {
                b.append(c);
                continue;
            }
            String ent = s.substring(i + 1, semi);
            String rep = null;
            if (ent.equals("amp")) {
                rep = "&";
            } else if (ent.equals("lt")) {
                rep = "<";
            } else if (ent.equals("gt")) {
                rep = ">";
            } else if (ent.equals("quot")) {
                rep = "\"";
            } else if (ent.equals("apos")) {
                rep = "'";
            } else if (ent.startsWith("#")) {
                try {
                    int cp = ent.startsWith("#x") || ent.startsWith("#X") ? Integer.parseInt(ent.substring(2), 16)
                            : Integer.parseInt(ent.substring(1));
                    rep = new String(Character.toChars(cp));
                } catch (RuntimeException ignored) {
                    rep = null;
                }
            }
            if (rep == null) {
                b.append(c);
            } else {
                b.append(rep);
                i = semi;
            }
        }
        return b.toString();
    }
}
