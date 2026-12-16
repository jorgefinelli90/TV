package app.tvcanales;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Nombres en español para los países y categorías de la lista (en iptv-org vienen en código / en inglés). */
public final class Labels {

    private static final java.util.Set<String> ISO = new java.util.HashSet<String>(java.util.Arrays.asList(Locale.getISOCountries()));
    private static final Map<String, String> COUNTRIES = new HashMap<String, String>();
    private static final Map<String, String> CATEGORIES = new HashMap<String, String>();

    static {
        String[] c = {
            "ar", "Argentina", "bo", "Bolivia", "br", "Brasil", "cl", "Chile", "co", "Colombia",
            "cr", "Costa Rica", "cu", "Cuba", "do", "República Dominicana", "ec", "Ecuador", "es", "España",
            "gt", "Guatemala", "hn", "Honduras", "mx", "México", "ni", "Nicaragua", "pa", "Panamá",
            "pe", "Perú", "pr", "Puerto Rico", "py", "Paraguay", "sv", "El Salvador", "uy", "Uruguay",
            "ve", "Venezuela", "us", "Estados Unidos", "gq", "Guinea Ecuatorial", "ad", "Andorra",
            "de", "Alemania", "fr", "Francia", "it", "Italia", "gb", "Reino Unido", "pt", "Portugal",
            "ca", "Canadá", "nl", "Países Bajos", "ru", "Rusia", "cn", "China", "jp", "Japón",
            "ae", "Emiratos Árabes", "qa", "Catar", "il", "Israel", "ma", "Marruecos", "ph", "Filipinas",
            "be", "Bélgica", "ch", "Suiza", "at", "Austria", "se", "Suecia", "pl", "Polonia", "tr", "Turquía",
            "uk", "Reino Unido", "int", "Internacional"
        };
        for (int i = 0; i < c.length; i += 2) {
            COUNTRIES.put(c[i], c[i + 1]);
        }
        String[] k = {
            "animation", "Animación", "auto", "Autos", "business", "Negocios", "classic", "Clásicos",
            "comedy", "Comedia", "cooking", "Cocina", "culture", "Cultura", "documentary", "Documentales",
            "education", "Educación", "entertainment", "Entretenimiento", "family", "Familia", "general", "General",
            "interactive", "Interactivo", "kids", "Infantil", "legislative", "Legislativo", "lifestyle", "Estilo de vida",
            "movies", "Películas", "music", "Música", "news", "Noticias", "outdoor", "Aire libre", "public", "Público",
            "relax", "Relax", "religious", "Religión", "science", "Ciencia", "series", "Series", "shop", "Compras",
            "sports", "Deportes", "travel", "Viajes", "weather", "Clima", "undefined", "Sin categoría"
        };
        for (int i = 0; i < k.length; i += 2) {
            CATEGORIES.put(k[i], k[i + 1]);
        }
    }

    private Labels() {
    }

    /** "ar" => "Argentina"; "" => "Sin país"; desconocido => "XX". */
    public static String country(String code) {
        if (code == null || code.length() == 0) {
            return "Sin país";
        }
        String n = COUNTRIES.get(code.toLowerCase(Locale.ROOT));
        if (n != null) {
            return n;
        }
        String up = code.toUpperCase(Locale.ROOT);
        try { // el sistema sabe el nombre en español de casi todos los países
            if (!ISO.contains(up)) {
                return up; // un código inventado ("ZZ") no es un país
            }
            String d = new Locale("", up).getDisplayCountry(new Locale("es"));
            if (d != null && d.length() > 0 && !d.equalsIgnoreCase(up)) {
                return d;
            }
        } catch (RuntimeException ignored) {
        }
        return up;
    }

    /** "News" => "Noticias"; "" => "Sin categoría"; desconocida => tal cual. */
    public static String category(String raw) {
        if (raw == null || raw.trim().length() == 0) {
            return "Sin categoría";
        }
        String n = CATEGORIES.get(raw.trim().toLowerCase(Locale.ROOT));
        return n != null ? n : raw.trim();
    }

    /** true si el canal tiene esa categoría ("" = sin categoría). [categories] viene como "News;Sports". */
    public static boolean hasCategory(String categories, String wanted) {
        String all = categories == null ? "" : categories.trim();
        if (all.length() == 0 || all.equalsIgnoreCase("undefined")) {
            return wanted.length() == 0;
        }
        for (String part : all.split(";")) {
            if (part.trim().equalsIgnoreCase(wanted)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Tamaño y antigüedad de una copia guardada, para el diagnóstico: "3.2 MB, de hace 45 min".
     * [ageMs] es cuánto pasó desde que se guardó (si es negativo, por un reloj atrasado, cuenta como 0).
     */
    public static String fileAge(boolean exists, long bytes, long ageMs) {
        if (!exists) {
            return "sin copia";
        }
        long min = Math.max(0, ageMs / 60000);
        String a = min < 60 ? min + " min" : min / 60 + " h";
        return String.format(Locale.ROOT, "%.1f MB, de hace %s", bytes / 1048576.0, a);
    }
}
