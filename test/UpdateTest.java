import app.tvcanales.Update;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Pruebas de la actualización desde GitHub: leer version.json, cuándo avisar y qué APK se acepta. */
public class UpdateTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    public static void main(String[] args) throws Exception {
        Update.Info i = Update.parse("{\"versionCode\": 17, \"versionName\": \"2.6\", \"novedades\": \"Se actualiza sola\"}");
        check(i != null && i.code == 17 && i.name.equals("2.6") && i.notes.equals("Se actualiza sola"), "lee número, nombre y novedades");
        Update.Info l = Update.parse("{\"versionCode\":18,\"versionName\":\" 2.7 \",\"novedades\":[\"Uno\",\" \",\"Dos\"]}");
        check(l != null && l.name.equals("2.7") && l.notes.equals("• Uno\n• Dos"), "novedades en lista: una por renglón, sin vacías");
        Update.Info sin = Update.parse("{\"versionCode\":18,\"versionName\":\"2.7\"}");
        check(sin != null && sin.notes.equals(""), "sin novedades también vale");
        check(Update.parse("{\"versionName\":\"2.7\"}") == null, "sin versionCode: no vale");
        check(Update.parse("{\"versionCode\":\"18\",\"versionName\":\"2.7\"}") == null, "versionCode como texto: no vale");
        check(Update.parse("{\"versionCode\":17.5,\"versionName\":\"2.7\"}") == null, "versionCode con decimales: no vale");
        check(Update.parse("{\"versionCode\":0,\"versionName\":\"2.7\"}") == null, "versionCode 0: no vale");
        check(Update.parse("{\"versionCode\":18,\"versionName\":\"\"}") == null, "sin nombre: no vale");
        check(Update.parse("<html>404</html>") == null, "una página de error no es una versión");
        // commit exacto: sin copias viejas de GitHub
        String sha = "c889eab8edfd7f42ded05e5ca4d274be325e81d5";
        check(Update.parseSha(sha + "\n").equals(sha), "lee el identificador del último commit");
        check(Update.parseSha("C889EAB8EDFD7F42DED05E5CA4D274BE325E81D5").equals(sha), "en mayúsculas también");
        check(Update.parseSha("{\"message\":\"API rate limit exceeded\"}") == null, "un error de GitHub no es un commit");
        check(Update.parseSha("") == null && Update.parseSha(null) == null, "vacío => null");
        check(Update.jsonUrl(sha).equals("https://raw.githubusercontent.com/jorgefinelli90/TV/" + sha + "/apk/version.json"),
                "version.json del commit exacto");
        check(Update.jsonUrl(null).equals(Update.JSON_URL), "sin commit: el version.json de la rama, como antes");
        Update.Info pinned = Update.parse("{\"versionCode\":21,\"versionName\":\"3.0\"}", sha);
        check(pinned.apkUrl().equals("https://raw.githubusercontent.com/jorgefinelli90/TV/" + sha + "/apk/tvcanales.apk"),
                "el APK sale del mismo commit que el aviso");
        check(Update.parse("{\"versionCode\":21,\"versionName\":\"3.0\"}", "basura").apkUrl().equals(Update.APK_URL),
                "commit inválido: el APK de la rama");
        check(Update.parse("{\"versionCode\":21,\"versionName\":\"3.0\"}").sha == null, "sin commit => sha null");
        check(Update.parse(null) == null, "sin respuesta: null");

        check(Update.isNewer(i, 16), "17 es más nueva que la 16 instalada");
        check(!Update.isNewer(i, 17), "la misma versión no es nueva");
        check(!Update.isNewer(i, 18), "una más vieja no es nueva");
        check(!Update.isNewer(null, 1), "sin datos no hay nada nuevo");

        check(Update.shouldAnnounce(i, 16, 0), "avisa la primera vez");
        check(!Update.shouldAnnounce(i, 16, 17), "de la misma versión avisa una sola vez");
        check(Update.shouldAnnounce(l, 16, 17), "sale otra versión: vuelve a avisar");
        check(!Update.shouldAnnounce(i, 17, 0), "si ya está instalada no avisa");

        long h = 3600000L;
        check(Update.due(100 * h, 0), "nunca se fijó: se fija");
        check(!Update.due(100 * h, 95 * h), "hace 5 horas: todavía no");
        check(Update.due(100 * h, 88 * h), "hace 12 horas: se fija de nuevo");
        check(Update.due(100 * h, 120 * h), "si el reloj se fue para atrás, se fija");

        check(Update.apkMatches("app.tvcanales", 17, i), "el APK es esta app y la versión anunciada");
        check(!Update.apkMatches("app.tvcanales", 16, i), "otra versión: no se instala");
        check(!Update.apkMatches("com.otra.app", 17, i), "otra app: no se instala");
        check(!Update.apkMatches(null, 17, i), "APK que no se pudo leer: no se instala");

        check(Update.JSON_URL.startsWith("https://") && Update.APK_URL.startsWith("https://"), "todo por https");
        check(Update.JSON_URL.endsWith("/apk/version.json") && Update.APK_URL.endsWith("/apk/tvcanales.apk"), "lee la carpeta apk/ del repo");

        String repo = System.getProperty("repo.dir", ".");
        String json = new String(Files.readAllBytes(Paths.get(repo, "apk", "version.json")), StandardCharsets.UTF_8);
        check(Update.parse(json) != null, "apk/version.json del repo se puede leer");
        String man = new String(Files.readAllBytes(Paths.get(repo, "AndroidManifest.xml")), StandardCharsets.UTF_8);
        int code = Integer.parseInt(man.replaceAll("(?s).*android:versionCode=\"(\\d+)\".*", "$1"));
        check(Update.parse(json).code <= code, "version.json no anuncia una versión más nueva que el código (" + Update.parse(json).code
                + " ≤ " + code + ")");

        System.out.println(fails == 0 ? "TODO OK (actualización)" : fails + " FALLAS (actualización)");
        if (fails > 0) {
            System.exit(1);
        }
    }
}
