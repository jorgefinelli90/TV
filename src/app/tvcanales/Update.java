package app.tvcanales;

import java.util.List;
import java.util.Map;

/**
 * Actualización desde GitHub (lógica pura, sin Android, para poder probarla). La app lee apk/version.json del repo y,
 * si hay una versión más nueva que la instalada, ofrece bajar apk/tvcanales.apk e instalarlo.
 */
public final class Update {

    public static final String PACKAGE = "app.tvcanales";
    public static final String JSON_URL = "https://raw.githubusercontent.com/jorgefinelli90/TV/main/apk/version.json";
    public static final String APK_URL = "https://github.com/jorgefinelli90/TV/raw/main/apk/tvcanales.apk";

    /**
     * Último commit de main. GitHub guarda copias de los archivos por rama hasta 5 minutos (y no hace caso a
     * agregados como "?t=…"), así que justo después de publicar se podía leer el version.json viejo. Pidiendo los
     * archivos de un commit exacto no hay copia vieja posible, y el aviso y el APK salen siempre del mismo commit.
     * Si esta consulta falla (sin internet, límite de pedidos de GitHub), se usa la rama como antes.
     */
    public static final String LATEST_COMMIT_URL = "https://api.github.com/repos/jorgefinelli90/TV/commits/main";
    /** Pedido a LATEST_COMMIT_URL: con esto GitHub contesta solo el identificador (40 letras), no todo el commit. */
    public static final String ACCEPT_SHA = "application/vnd.github.sha";
    static final String RAW = "https://raw.githubusercontent.com/jorgefinelli90/TV/";

    /** true si [s] es un identificador de commit (40 letras hexadecimales). */
    public static boolean isSha(String s) {
        return s != null && s.matches("[0-9a-f]{40}");
    }

    /** Respuesta de LATEST_COMMIT_URL => identificador, o null si no es uno. */
    public static String parseSha(String body) {
        String t = body == null ? "" : body.trim().toLowerCase(java.util.Locale.ROOT);
        return isSha(t) ? t : null;
    }

    /** version.json del commit [sha] (o de la rama main si no hay sha). */
    public static String jsonUrl(String sha) {
        return isSha(sha) ? RAW + sha + "/apk/version.json" : JSON_URL;
    }

    /** El APK del commit [sha] (o de la rama main si no hay sha). */
    public static String apkUrl(String sha) {
        return isSha(sha) ? RAW + sha + "/apk/tvcanales.apk" : APK_URL;
    }
    /** Cada cuánto se fija sola (al abrir la app). Desde Ajustes se puede buscar cuando se quiera. */
    public static final long CHECK_EVERY_MS = 12L * 3600 * 1000;

    private Update() {
    }

    /** Lo que dice version.json. */
    public static final class Info {
        public final int code;
        public final String name;
        public final String notes;
        /** Commit del que salió este version.json (el APK se baja del mismo), o null si se leyó de la rama. */
        public final String sha;

        Info(int code, String name, String notes, String sha) {
            this.code = code;
            this.name = name;
            this.notes = notes;
            this.sha = isSha(sha) ? sha : null;
        }

        /** Dirección del APK que corresponde a este aviso. */
        public String apkUrl() {
            return Update.apkUrl(sha);
        }
    }

    /**
     * {"versionCode": 17, "versionName": "2.6", "novedades": "…"}. "novedades" puede ser un texto o una lista de
     * textos (cada uno queda como "• …" en su renglón). null si falta el número o el nombre, o si no es JSON.
     */
    public static Info parse(String json) {
        return parse(json, null);
    }

    /** Igual, recordando de qué commit salió (para bajar el APK del mismo). */
    public static Info parse(String json, String sha) {
        Map<String, Object> m = MiniJson.asMap(MiniJson.parse(json));
        if (m == null) {
            return null;
        }
        Object c = m.get("versionCode");
        if (!(c instanceof Double)) {
            return null;
        }
        double d = (Double) c;
        if (d < 1 || d > Integer.MAX_VALUE || d != Math.floor(d)) {
            return null;
        }
        String name = MiniJson.str(m.get("versionName"));
        if (name == null || name.trim().length() == 0) {
            return null;
        }
        StringBuilder notes = new StringBuilder();
        Object n = m.get("novedades");
        List<Object> list = MiniJson.asList(n);
        if (list != null) {
            for (Object o : list) {
                String s = MiniJson.str(o);
                if (s != null && s.trim().length() > 0) {
                    notes.append(notes.length() == 0 ? "" : "\n").append("• ").append(s.trim());
                }
            }
        } else if (MiniJson.str(n) != null) {
            notes.append(MiniJson.str(n).trim());
        }
        return new Info((int) d, name.trim(), notes.toString(), sha);
    }

    /** true si la versión de GitHub es más nueva que la instalada. */
    public static boolean isNewer(Info i, int installedCode) {
        return i != null && i.code > installedCode;
    }

    /** Aviso solo: una vez por versión (si ya avisó de la 17, no vuelve a avisar hasta que salga la 18). */
    public static boolean shouldAnnounce(Info i, int installedCode, int lastAnnounced) {
        return isNewer(i, installedCode) && i.code > lastAnnounced;
    }

    /** true si ya pasó el tiempo para fijarse de nuevo (o si el reloj del equipo se fue para atrás). */
    public static boolean due(long now, long lastCheck) {
        return lastCheck <= 0 || now < lastCheck || now - lastCheck >= CHECK_EVERY_MS;
    }

    /** El APK bajado es esta app y la versión que se anunció (si no, no se instala). */
    public static boolean apkMatches(String packageName, int versionCode, Info i) {
        return i != null && PACKAGE.equals(packageName) && versionCode == i.code;
    }
}
