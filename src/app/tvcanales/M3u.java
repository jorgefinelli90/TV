package app.tvcanales;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Parser mínimo de listas M3U / M3U8 (sin dependencias de Android, para poder probarlo en la JVM). */
public final class M3u {

    public static final class Channel {
        public final String name;
        public final String url;
        /** Valor de tvg-id (en iptv-org termina con el país, por ejemplo "Telefe.ar@SD"). Puede estar vacío. */
        public final String id;
        /** Cabeceras HTTP opcionales (Referer / User-Agent) tomadas de las líneas #EXTVLCOPT. */
        public final Map<String, String> headers;
        /** group-title de la lista: en iptv-org son las categorías separadas por ";" (ej. "News;Sports"). Puede estar vacío. */
        public final String categories;
        /** País en minúsculas, sacado del tvg-id ("Telefe.ar@SD" => "ar"). Vacío si no se sabe. */
        public final String country;
        /** Dirección del logo (tvg-logo). Puede estar vacía. */
        public final String logo;
        /** De qué lista vino ("iptv-org", "Pluto TV"…). Puede estar vacío. */
        public final String source;
        /** Otras direcciones del mismo canal (de otras listas o calidades), para probar si esta falla. */
        public final List<Channel> alts;
        /** Sources.keyOf y ChannelOrder.normOf ya calculados (nombre, dirección y país no cambian nunca). */
        volatile String keyCache;
        volatile String normCache;

        public Channel(String name, String url, String id, Map<String, String> headers) {
            this(name, url, id, headers, "");
        }

        public Channel(String name, String url, String id, Map<String, String> headers, String categories) {
            this(name, url, id, headers, categories, "");
        }

        /** [country] explícito (2 letras); si viene vacío se saca del tvg-id. */
        public Channel(String name, String url, String id, Map<String, String> headers, String categories, String country) {
            this(name, url, id, headers, categories, country, "", "", null);
        }

        public Channel(String name, String url, String id, Map<String, String> headers, String categories, String country,
                String logo, String source, List<Channel> alts) {
            this.name = name;
            this.url = url;
            this.id = id == null ? "" : id;
            this.headers = headers == null ? new HashMap<String, String>() : headers;
            this.categories = categories == null ? "" : categories;
            String c = country == null ? "" : country.trim().toLowerCase();
            this.country = c.length() == 2 ? c : countryOf(id);
            this.logo = logo == null ? "" : logo;
            this.source = source == null ? "" : source;
            this.alts = alts == null ? java.util.Collections.<Channel>emptyList() : java.util.Collections.unmodifiableList(alts);
        }

        public Channel withName(String n) {
            return new Channel(n, url, id, headers, categories, country, logo, source, alts);
        }

        public Channel withCategories(String cats) {
            return new Channel(name, url, id, headers, cats, country, logo, source, alts);
        }

        public Channel withSource(String src) {
            return new Channel(name, url, id, headers, categories, country, logo, src, alts);
        }

        /** Copia con otras direcciones alternativas y, si a este le faltan, logo / categoría / país de ellas. */
        public Channel withAlts(List<Channel> others) {
            String lg = logo;
            String cats = categories;
            String cc = country;
            for (int i = 0; i < others.size(); i++) {
                Channel o = others.get(i);
                if (lg.length() == 0) {
                    lg = o.logo;
                }
                if (cats.length() == 0 || cats.equalsIgnoreCase("undefined")) {
                    cats = o.categories;
                }
                if (cc.length() == 0) {
                    cc = o.country;
                }
            }
            return new Channel(name, url, id, headers, cats, cc, lg, source, new ArrayList<Channel>(others));
        }
    }

    /** País (código de 2 letras, en minúsculas) de un tvg-id como "Telefe.ar@SD" o "Telefe.ar". "" si no hay. */
    public static String countryOf(String id) {
        if (id == null) {
            return "";
        }
        int at = id.indexOf('@');
        String head = at >= 0 ? id.substring(0, at) : id;
        int dot = head.lastIndexOf('.');
        if (dot < 0) {
            return "";
        }
        String c = head.substring(dot + 1).toLowerCase();
        return c.length() == 2 && Character.isLetter(c.charAt(0)) && Character.isLetter(c.charAt(1)) ? c : "";
    }

    private M3u() {
    }

    /** Posición de la primera coma que no está entre comillas (separa los atributos del título). */
    private static int titleComma(String line) {
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (ch == ',' && !inQuotes) {
                return i;
            }
        }
        return -1;
    }

    /** Valor de un atributo tipo clave="valor" dentro de una línea #EXTINF, o "" si no está. */
    private static String attr(String line, String key) {
        String needle = " " + key + "=\"";
        int i = line.indexOf(needle);
        if (i < 0) {
            return "";
        }
        int start = i + needle.length();
        int end = line.indexOf('"', start);
        return end < 0 ? "" : line.substring(start, end);
    }

    public static List<Channel> parse(String text) {
        List<Channel> out = new ArrayList<Channel>();
        if (text == null) {
            return out;
        }
        String name = null;
        String id = "";
        String categories = "";
        String countryAttr = "";
        String logo = "";
        Map<String, String> headers = new HashMap<String, String>();

        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) {
                continue;
            }
            if (line.startsWith("#EXTINF")) {
                int comma = titleComma(line);
                String n = comma >= 0 ? line.substring(comma + 1).trim() : "";
                name = n.length() > 0 ? n : "Canal";
                id = attr(line, "tvg-id");
                categories = attr(line, "group-title");
                countryAttr = attr(line, "tvg-country");
                logo = attr(line, "tvg-logo");
                headers = new HashMap<String, String>();
            } else if (line.startsWith("#EXTVLCOPT:")) {
                String opt = line.substring("#EXTVLCOPT:".length());
                int eq = opt.indexOf('=');
                if (eq > 0) {
                    String key = opt.substring(0, eq).trim().toLowerCase();
                    String val = opt.substring(eq + 1).trim();
                    if (key.equals("http-referrer") || key.equals("http-referer")) {
                        headers.put("Referer", val);
                    } else if (key.equals("http-user-agent")) {
                        headers.put("User-Agent", val);
                    }
                }
            } else if (line.startsWith("#")) {
                // otros comentarios / directivas: se ignoran
            } else {
                if (name != null && (line.startsWith("http://") || line.startsWith("https://"))) {
                    out.add(new Channel(name, line, id, headers, categories, countryAttr, logo, "", null));
                }
                name = null;
                id = "";
                categories = "";
                countryAttr = "";
                logo = "";
                headers = new HashMap<String, String>();
            }
        }
        return out;
    }
}
