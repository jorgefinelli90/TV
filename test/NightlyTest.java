import app.tvcanales.M3u;
import app.tvcanales.MiniJson;
import app.tvcanales.Nightly;
import app.tvcanales.RemoteHealth;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pruebas de la revisión nocturna: qué se da por caído, noches seguidas, health.json y canales.m3u. */
public class NightlyTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    public static void main(String[] args) {
        check(Nightly.kind(true, "lo que sea").equals(Nightly.OK), "anda");
        check(Nightly.kind(false, "HTTP 404").equals(Nightly.GONE), "404: desapareció");
        check(Nightly.kind(false, "red: UnknownHostException").equals(Nightly.GONE), "sin servidor: desapareció");
        check(Nightly.kind(false, "no es video (HTML/JSON)").equals(Nightly.GONE), "no es video: desapareció");
        check(Nightly.kind(false, "HTTP 403").equals(Nightly.SHAKY), "403 (puede ser bloqueo por país): no se da por caído");
        check(Nightly.kind(false, "segmento HTTP 403").equals(Nightly.SHAKY), "segmento 403: tampoco");
        check(Nightly.kind(false, "red: SocketTimeoutException").equals(Nightly.SHAKY), "lento: tampoco");
        check(Nightly.kind(false, "HTTP 503").equals(Nightly.SHAKY), "error del servidor: tampoco");

        Map<String, String> kinds = new HashMap<String, String>();
        kinds.put("a", Nightly.GONE);
        kinds.put("b", Nightly.GONE);
        kinds.put("c", Nightly.SHAKY);
        kinds.put("d", Nightly.OK);
        Map<String, Integer> prev = new HashMap<String, Integer>();
        prev.put("a", 1);
        prev.put("c", 3);
        prev.put("d", 2);
        Map<String, Integer> st = Nightly.streaks(prev, kinds);
        check(st.get("a") == 2 && st.get("b") == 1 && !st.containsKey("c") && !st.containsKey("d"),
                "noches seguidas: suma si sigue desaparecida y se corta si no: " + st);
        check(Nightly.status(Nightly.GONE, 2).equals("DEAD") && Nightly.status(Nightly.GONE, 1).equals("UNSTABLE"),
                "caída recién a la segunda noche");
        check(Nightly.status(Nightly.SHAKY, 9).equals("UNSTABLE") && Nightly.status(Nightly.OK, 0).equals("OK"), "estados");

        String url1 = "https://x/1.m3u8";
        String url2 = "https://x/2.m3u8";
        String url3 = "https://x/3.m3u8";
        Map<String, String> status = new HashMap<String, String>();
        status.put(RemoteHealth.key(url1), "OK");
        status.put(RemoteHealth.key(url2), "DEAD");
        status.put(RemoteHealth.key(url3), "UNSTABLE");
        Map<String, Integer> streak = new HashMap<String, Integer>();
        streak.put(RemoteHealth.key(url2), 2);
        long now = System.currentTimeMillis();
        String json = Nightly.toJson(now, status, new java.util.TreeMap<String, Integer>(streak), 1, 1, 1);
        check(MiniJson.parse(json) != null, "health.json es JSON válido");
        RemoteHealth rh = RemoteHealth.parse(json);
        check(rh != null && rh.size() == 3, "la app lo lee con el mismo lector que el de IPTV4FREE");
        check(Boolean.TRUE.equals(rh.works(url1, now)) && Boolean.FALSE.equals(rh.works(url2, now))
                && Boolean.TRUE.equals(rh.works(url3, now)), "solo la caída cuenta como que no anda");
        check(rh.works("https://x/otra.m3u8", now) == null, "lo que no se revisó: no se sabe");
        check(Nightly.parseStreaks(json).get(RemoteHealth.key(url2)) == 2, "la próxima noche lee las noches seguidas");
        check(Nightly.parseStreaks("basura{").isEmpty() && Nightly.parseStreaks(null).isEmpty(), "revisión anterior rota: de cero");

        Map<String, String> h = new HashMap<String, String>();
        h.put("Referer", "https://sitio.com/");
        M3u.Channel a = new M3u.Channel("Canal \"A\"", url1, "CanalA.ar", h, "News", "ar");
        M3u.Channel b = new M3u.Channel("Canal B", url2, "", new HashMap<String, String>(), "", "");
        M3u.Channel cYt = new M3u.Channel("C5N", "https://www.youtube.com/c/c5n/live", "C5N.ar",
                new HashMap<String, String>(), "News", "ar");
        List<M3u.Channel> chans = new ArrayList<M3u.Channel>();
        chans.add(a);
        chans.add(b);
        chans.add(cYt);
        Map<String, String> byUrl = new HashMap<String, String>();
        byUrl.put(url1, "OK");
        byUrl.put(url2, "DEAD");
        byUrl.put("https://www.youtube.com/c/c5n/live", "OK");
        String m3u = Nightly.toM3u(chans, byUrl, "18/12/2026 05:41");
        check(m3u.startsWith("#EXTM3U x-tvg-url=\"https://"), "con la guía de programación");
        check(m3u.contains("tvg-id=\"CanalA.ar\"") && m3u.contains("group-title=\"Argentina · Noticias\",Canal 'A'\n"),
                "canal con id, grupo en castellano y nombre sin comillas rotas");
        check(m3u.contains("#EXTVLCOPT:http-referrer=https://sitio.com/\n" + url1 + "\n"), "con sus cabeceras");
        check(!m3u.contains(url2), "sin los caídos");
        check(!m3u.contains("youtube.com"), "sin las páginas en vivo (necesitan la app)");

        if (fails > 0) {
            System.out.println(fails + " FALLAS (revisión nocturna)");
            System.exit(1);
        }
        System.out.println("TODO OK (revisión nocturna)");
    }
}
