package app.tvcanales;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Exportar e importar favoritos y ajustes, para pasarlos del celular a la TV (o al revés). El código es texto
 * ("TVCANALES1:" + base64 de una lista comprimida), así sobrevive a WhatsApp, mails y notas. Lógica pura (sin
 * Android): solo se exportan e importan las claves conocidas, nunca otra cosa de las preferencias.
 */
public final class Backup {
    public static final String PREFIX = "TVCANALES1:";
    /** Interruptores que se pasan (además de las fuentes de canales "src_…"). */
    static final String[] FLAGS = {"hideDead", "resumeLast", "autoPip", Preload.PREF};
    private static final Pattern SRC = Pattern.compile("src_[a-z0-9_]{1,30}");
    private static final int MAX_KEYS = 500;
    private static final int MAX_TEXT = 64 * 1024;
    public static final int MAX_RECENTS = 40;

    private Backup() {
    }

    public static final class Data {
        public final List<String> favs = new ArrayList<String>();
        public final List<String> recent = new ArrayList<String>();
        public String tabOrder;
        public int tab = -1;
        public final Map<String, Boolean> flags = new LinkedHashMap<String, Boolean>();

        public boolean isEmpty() {
            return favs.isEmpty() && recent.isEmpty() && tabOrder == null && tab < 0 && flags.isEmpty();
        }
    }

    static boolean flagKey(String k) {
        if (k == null) {
            return false;
        }
        for (String f : FLAGS) {
            if (f.equals(k)) {
                return true;
            }
        }
        return SRC.matcher(k).matches();
    }

    static boolean goodKey(String k) {
        return k != null && k.length() > 0 && k.length() <= 200 && k.indexOf('\n') < 0 && k.indexOf('\t') < 0;
    }

    private static void addKeys(List<String> out, String raw) {
        if (raw == null) {
            return;
        }
        LinkedHashSet<String> seen = new LinkedHashSet<String>(out);
        for (String k : raw.split("\n")) {
            if (goodKey(k) && seen.size() < MAX_KEYS && seen.add(k)) {
                out.add(k);
            }
        }
    }

    /** Lo que se exporta, sacado de todas las preferencias (SharedPreferences.getAll()). */
    public static Data fromPrefs(Map<String, ?> all) {
        Data d = new Data();
        Object favs = all.get("favs");
        if (favs instanceof String) {
            addKeys(d.favs, (String) favs);
        }
        Object rec = all.get("recent");
        if (rec instanceof String) {
            addKeys(d.recent, (String) rec);
        }
        Object order = all.get("tabOrder");
        if (order instanceof String && ((String) order).length() <= 200) {
            d.tabOrder = (String) order;
        }
        Object tab = all.get("tab");
        if (tab instanceof Integer && validTab((Integer) tab)) {
            d.tab = (Integer) tab;
        }
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (e.getValue() instanceof Boolean && flagKey(e.getKey())) {
                d.flags.put(e.getKey(), (Boolean) e.getValue());
            }
        }
        return d;
    }

    static boolean validTab(int t) {
        return t >= 0 && t < Tabs.NAMES.length;
    }

    /** El código para compartir. */
    public static String encode(Data d) {
        StringBuilder b = new StringBuilder();
        for (String k : d.favs) {
            b.append("f\t").append(k).append('\n');
        }
        for (String k : d.recent) {
            b.append("r\t").append(k).append('\n');
        }
        if (d.tabOrder != null) {
            b.append("o\t").append(d.tabOrder).append('\n');
        }
        if (d.tab >= 0) {
            b.append("t\t").append(d.tab).append('\n');
        }
        for (Map.Entry<String, Boolean> e : d.flags.entrySet()) {
            b.append("b\t").append(e.getKey()).append('\t').append(e.getValue() ? '1' : '0').append('\n');
        }
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            GZIPOutputStream gz = new GZIPOutputStream(bo);
            gz.write(b.toString().getBytes("UTF-8"));
            gz.close();
            return PREFIX + base64(bo.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Lee un código pegado (puede venir con otro texto alrededor, cortado en renglones o con espacios). Devuelve null
     * si no hay un código de TV Canales o está roto; nunca toma claves que no sean las de la lista.
     */
    public static Data decode(String text) {
        if (text == null) {
            return null;
        }
        int at = text.indexOf(PREFIX);
        if (at < 0) {
            return null;
        }
        StringBuilder b64 = new StringBuilder();
        for (int i = at + PREFIX.length(); i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '/' || c == '=') {
                b64.append(c);
            } else if (c == '-' || c == '_') { // por si algo lo pasó a base64 "url"
                b64.append(c == '-' ? '+' : '/');
            } else if (!Character.isWhitespace(c)) {
                break;
            }
        }
        String plain;
        try {
            byte[] gz = unbase64(b64.toString());
            if (gz == null) {
                return null;
            }
            InputStream in = new GZIPInputStream(new ByteArrayInputStream(gz));
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > MAX_TEXT) { // no se infla sin límite
                    return null;
                }
            }
            plain = new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
        Data d = new Data();
        StringBuilder favs = new StringBuilder();
        StringBuilder rec = new StringBuilder();
        for (String line : plain.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length == 2 && f[0].equals("f")) {
                favs.append(f[1]).append('\n');
            } else if (f.length == 2 && f[0].equals("r")) {
                rec.append(f[1]).append('\n');
            } else if (f.length == 2 && f[0].equals("o") && f[1].length() <= 200) {
                d.tabOrder = f[1];
            } else if (f.length == 2 && f[0].equals("t")) {
                try {
                    int t = Integer.parseInt(f[1]);
                    if (validTab(t)) {
                        d.tab = t;
                    }
                } catch (NumberFormatException e) {
                    // se ignora
                }
            } else if (f.length == 3 && f[0].equals("b") && flagKey(f[1]) && (f[2].equals("1") || f[2].equals("0"))) {
                d.flags.put(f[1], f[2].equals("1"));
            }
        }
        addKeys(d.favs, favs.toString());
        addKeys(d.recent, rec.toString());
        return d.isEmpty() ? null : d;
    }

    /**
     * Lo que queda al importar en un equipo que ya tenía lo suyo: los favoritos y recientes que llegan van primero y
     * se suman los que ya había (sin repetir); orden de pestañas y ajustes se reemplazan por los que llegan.
     */
    public static Data merge(Data in, Data here) {
        Data out = new Data();
        LinkedHashSet<String> f = new LinkedHashSet<String>(in.favs);
        f.addAll(here.favs);
        for (String k : f) {
            if (out.favs.size() < MAX_KEYS) {
                out.favs.add(k);
            }
        }
        LinkedHashSet<String> r = new LinkedHashSet<String>(in.recent);
        r.addAll(here.recent);
        for (String k : r) {
            if (out.recent.size() < MAX_RECENTS) {
                out.recent.add(k);
            }
        }
        out.tabOrder = in.tabOrder != null ? in.tabOrder : here.tabOrder;
        out.tab = in.tab >= 0 ? in.tab : here.tab;
        out.flags.putAll(here.flags);
        out.flags.putAll(in.flags);
        return out;
    }

    /** Para preguntar antes de importar: "12 favoritos, 30 recientes y 6 ajustes". */
    public static String summary(Data d) {
        List<String> parts = new ArrayList<String>();
        if (!d.favs.isEmpty()) {
            parts.add(d.favs.size() + (d.favs.size() == 1 ? " favorito" : " favoritos"));
        }
        if (!d.recent.isEmpty()) {
            parts.add(d.recent.size() + (d.recent.size() == 1 ? " reciente" : " recientes"));
        }
        int settings = d.flags.size() + (d.tabOrder != null ? 1 : 0) + (d.tab >= 0 ? 1 : 0);
        if (settings > 0) {
            parts.add(settings + (settings == 1 ? " ajuste" : " ajustes"));
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                b.append(i == parts.size() - 1 ? " y " : ", ");
            }
            b.append(parts.get(i));
        }
        return b.toString();
    }

    /** Para guardar listas en preferencias como las guarda la app: una clave por renglón. */
    public static String joinKeys(List<String> keys) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                b.append('\n');
            }
            b.append(keys.get(i));
        }
        return b.toString();
    }

    // -------------------------------------------------------------- base64 propio (android.util.Base64 no está en la JVM)

    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    static String base64(byte[] in) {
        StringBuilder b = new StringBuilder((in.length + 2) / 3 * 4);
        for (int i = 0; i < in.length; i += 3) {
            int n = (in[i] & 0xff) << 16;
            if (i + 1 < in.length) {
                n |= (in[i + 1] & 0xff) << 8;
            }
            if (i + 2 < in.length) {
                n |= in[i + 2] & 0xff;
            }
            b.append(ALPHABET[(n >> 18) & 63]).append(ALPHABET[(n >> 12) & 63]);
            b.append(i + 1 < in.length ? ALPHABET[(n >> 6) & 63] : '=');
            b.append(i + 2 < in.length ? ALPHABET[n & 63] : '=');
        }
        return b.toString();
    }

    static byte[] unbase64(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '=') {
            end--;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buf = 0;
        int bits = 0;
        for (int i = 0; i < end; i++) {
            char c = s.charAt(i);
            int v;
            if (c >= 'A' && c <= 'Z') {
                v = c - 'A';
            } else if (c >= 'a' && c <= 'z') {
                v = c - 'a' + 26;
            } else if (c >= '0' && c <= '9') {
                v = c - '0' + 52;
            } else if (c == '+') {
                v = 62;
            } else if (c == '/') {
                v = 63;
            } else {
                return null;
            }
            buf = (buf << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buf >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }
}
