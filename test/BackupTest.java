import app.tvcanales.Backup;
import app.tvcanales.ImportServer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pruebas de exportar e importar favoritos y ajustes, y de la página para recibirlos desde el celular. */
public class BackupTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static Map<String, Object> phonePrefs() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("favs", "el trece|ar\ntn|ar\nespn premium|ar");
        p.put("recent", "tn|ar\nc5n|ar");
        p.put("tabOrder", "3,0,7,6,9,1,2,4,5,8");
        p.put("tab", 3);
        p.put("hideDead", Boolean.FALSE);
        p.put("resumeLast", Boolean.TRUE);
        p.put("preload", Boolean.FALSE);
        p.put("src_freetv", Boolean.FALSE);
        p.put("src_pluto_ar", Boolean.TRUE);
        // lo que NO se tiene que exportar
        p.put("castIp", "192.168.0.50");
        p.put("askedNotif", Boolean.TRUE);
        p.put("upd_checked", 123L);
        p.put("reminders", "algo");
        p.put("src_../../x", Boolean.TRUE);
        return p;
    }

    public static void main(String[] args) throws Exception {
        Backup.Data d = Backup.fromPrefs(phonePrefs());
        check(d.favs.size() == 3 && d.favs.get(0).equals("el trece|ar"), "exporta los favoritos en su orden");
        check(d.recent.size() == 2, "exporta los recientes");
        check("3,0,7,6,9,1,2,4,5,8".equals(d.tabOrder) && d.tab == 3, "exporta orden y pestaña elegida");
        check(d.flags.size() == 5 && !d.flags.containsKey("askedNotif") && !d.flags.containsKey("src_../../x"),
                "exporta solo los interruptores conocidos");

        String code = Backup.encode(d);
        check(code.startsWith(Backup.PREFIX), "el código empieza con TVCANALES1:");
        check(!code.contains("192.168") && !code.contains("castIp"), "no lleva la IP del Chromecast ni otras cosas");
        System.out.println("       (largo del código: " + code.length() + " letras)");

        Backup.Data back = Backup.decode("Mis favoritos de TV Canales (3 favoritos).\n\n" + code + "\n¡Saludos!");
        check(back != null && back.favs.equals(d.favs) && back.recent.equals(d.recent), "se lee con texto alrededor");
        check(back != null && back.tab == 3 && "3,0,7,6,9,1,2,4,5,8".equals(back.tabOrder) && back.flags.equals(d.flags),
                "vuelven orden, pestaña y ajustes");
        // WhatsApp o un mail pueden cortarlo en renglones
        StringBuilder cut = new StringBuilder(Backup.PREFIX);
        String b64 = code.substring(Backup.PREFIX.length());
        for (int i = 0; i < b64.length(); i += 20) {
            cut.append(b64, i, Math.min(b64.length(), i + 20)).append("\n ");
        }
        Backup.Data cutBack = Backup.decode(cut.toString());
        check(cutBack != null && cutBack.favs.equals(d.favs), "se lee aunque venga cortado en renglones");

        check(Backup.decode(null) == null && Backup.decode("hola") == null, "sin código: null");
        check(Backup.decode(Backup.PREFIX + "esto no es base64 válido!!!") == null, "código roto: null");
        check(Backup.decode(Backup.PREFIX + code.substring(Backup.PREFIX.length(), 30)) == null, "código cortado: null");

        // un código armado a mano con claves que no van: se ignoran
        Backup.Data evil = new Backup.Data();
        evil.flags.put("hideDead", true);
        String evilCode = Backup.encode(evil).replace(Backup.PREFIX, "");
        check(Backup.decode(Backup.PREFIX + evilCode).flags.size() == 1, "un código con un solo ajuste se lee");
        Map<String, Object> raro = new LinkedHashMap<String, Object>();
        raro.put("tab", 99);
        raro.put("favs", "ok|ar\nmal\tcon tab\n");
        Backup.Data r = Backup.fromPrefs(raro);
        check(r.tab == -1 && r.favs.size() == 1, "pestaña inexistente y claves con tab se descartan");

        // importar en una TV que ya tenía cosas
        Map<String, Object> tvPrefs = new LinkedHashMap<String, Object>();
        tvPrefs.put("favs", "telefe|ar\ntn|ar");
        tvPrefs.put("recent", "telefe|ar");
        tvPrefs.put("hideDead", Boolean.TRUE);
        tvPrefs.put("autoPip", Boolean.TRUE);
        Backup.Data m = Backup.merge(back, Backup.fromPrefs(tvPrefs));
        check(m.favs.size() == 4 && m.favs.get(0).equals("el trece|ar") && m.favs.get(3).equals("telefe|ar"),
                "favoritos: primero los del celular y después los de la TV, sin repetir");
        check(m.recent.size() == 3 && m.recent.get(2).equals("telefe|ar"), "recientes sumados");
        check(Boolean.FALSE.equals(m.flags.get("hideDead")) && Boolean.TRUE.equals(m.flags.get("autoPip")),
                "los ajustes que llegan reemplazan; los que no llegan quedan");
        Backup.Data big = new Backup.Data();
        for (int i = 0; i < 60; i++) {
            big.recent.add("c" + i + "|ar");
        }
        check(Backup.merge(big, new Backup.Data()).recent.size() == Backup.MAX_RECENTS, "recientes: como mucho 40");
        check(Backup.summary(back).equals("3 favoritos, 2 recientes y 7 ajustes"), "resumen: " + Backup.summary(back));
        Backup.Data one = new Backup.Data();
        one.favs.add("x|ar");
        check(Backup.summary(one).equals("1 favorito"), "resumen en singular");
        check(Backup.joinKeys(m.favs).split("\n").length == 4, "se guardan una clave por renglón");

        // la página para recibir desde el celular
        final List<String> got = new ArrayList<String>();
        ImportServer srv = new ImportServer(new ImportServer.Listener() {
            @Override
            public boolean onCode(String text) {
                if (Backup.decode(text) == null) {
                    return false;
                }
                got.add(text);
                return true;
            }
        });
        int port = srv.start();
        check(port >= ImportServer.FIRST_PORT, "abre un puerto desde el 8765");
        String page = http(port, "GET / HTTP/1.1\r\nHost: tv\r\n\r\n");
        check(page.startsWith("HTTP/1.1 200") && page.contains("<textarea name=code"), "GET / muestra el formulario");
        String msg = "Mis favoritos (3).\n\n" + code;
        String form = "code=" + URLEncoder.encode(msg, "UTF-8");
        String ok = http(port, "POST / HTTP/1.1\r\nHost: tv\r\nContent-Type: application/x-www-form-urlencoded\r\n"
                + "Content-Length: " + form.getBytes("UTF-8").length + "\r\n\r\n" + form);
        check(ok.startsWith("HTTP/1.1 200") && ok.contains("confirmá en la TV"), "POST con código válido: listo");
        check(got.size() == 1 && Backup.decode(got.get(0)).favs.equals(d.favs), "la TV recibe el código entero");
        String bad = "code=hola";
        String no = http(port, "POST / HTTP/1.1\r\nHost: tv\r\nContent-Length: " + bad.length() + "\r\n\r\n" + bad);
        check(no.startsWith("HTTP/1.1 400") && no.contains("no tiene un código") && got.size() == 1,
                "POST sin código: avisa y no importa nada");
        String huge = http(port, "POST / HTTP/1.1\r\nHost: tv\r\nContent-Length: 999999\r\n\r\n");
        check(huge.startsWith("HTTP/1.1 413"), "un texto enorme se rechaza");
        check(http(port, "GET /otra HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 404"), "otras direcciones: 404");
        srv.stop();
        boolean closed;
        try {
            new Socket("127.0.0.1", port).close();
            closed = false;
        } catch (Exception e) {
            closed = true;
        }
        check(closed, "al cerrar la hoja deja de atender");
        String ip = ImportServer.localIp();
        System.out.println("       (IP local de esta máquina: " + ip + ")");

        System.out.println(fails == 0 ? "TODO OK (exportar e importar)" : fails + " FALLAS (exportar e importar)");
        if (fails > 0) {
            System.exit(1);
        }
    }

    static String http(int port, String req) throws Exception {
        Socket s = new Socket("127.0.0.1", port);
        s.setSoTimeout(5000);
        OutputStream o = s.getOutputStream();
        o.write(req.getBytes("UTF-8"));
        o.flush();
        InputStream in = s.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
            }
        } catch (Exception e) {
            // corte
        }
        s.close();
        return new String(b.toByteArray(), "UTF-8");
    }
}
