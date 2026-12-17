package app.tvcanales;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Revisión nocturna de canales: todas las noches un proceso de GitHub (.github/workflows/revision-nocturna.yml, que corre
 * tools/Revision.java) prueba cada señal y publica en la rama "health" del repositorio:
 *
 * <ul>
 *   <li>health.json: el estado de cada señal, con el mismo formato que el chequeo de IPTV4FREE (RemoteHealth), así la app
 *       lo lee con el mismo código;</li>
 *   <li>canales.m3u: los canales que andan, para abrir en cualquier reproductor IPTV (por ejemplo en un iPhone).</li>
 * </ul>
 *
 * <p>Cuidado con lo que se oculta: GitHub prueba desde Estados Unidos y muchas señales argentinas solo se ven desde la
 * Argentina (contestan 403). Por eso solo se marca como caída ("DEAD") una señal que <b>desapareció</b> (no existe, no
 * hay servidor, no es video) <b>dos noches seguidas</b>. Lo que está bloqueado, tarda o falla una sola noche queda como
 * "UNSTABLE", que para la app cuenta como que anda. Sin Android adentro: se prueba en la JVM.
 */
public final class Nightly {

    public static final String HEALTH_URL = "https://raw.githubusercontent.com/jorgefinelli90/TV/health/health.json";
    public static final String M3U_URL = "https://raw.githubusercontent.com/jorgefinelli90/TV/health/canales.m3u";

    /** Noches seguidas "desaparecida" para darla por caída. */
    public static final int NIGHTS = 2;

    public static final String OK = "OK";
    public static final String GONE = "GONE";
    public static final String SHAKY = "SHAKY";

    private Nightly() {
    }

    /**
     * Qué le pasó a una señal según el motivo del chequeo: OK (anda), GONE (desapareció: no existe, no hay servidor, no
     * es video, o es un formato que la app no puede abrir) o SHAKY (bloqueada, lenta o con un error del servidor, que
     * puede ser de una noche o por estar fuera de la Argentina).
     */
    public static String kind(boolean alive, String reason) {
        if (alive) {
            return OK;
        }
        String r = reason == null ? "" : reason;
        if (r.equals("HTTP 404") || r.equals("HTTP 410") || r.equals("segmento HTTP 404") || r.equals("segmento HTTP 410")
                || r.equals("red: UnknownHostException") || r.equals("red: ConnectException")
                || r.equals("red: NoRouteToHostException") || r.equals("red: MalformedURLException")
                || r.startsWith("no es video") || r.equals("master sin variantes") || r.equals("sin segmentos")
                || r.equals("respuesta vacía") || r.equals("segmento vacío") || r.equals("segmento es una página HTML")
                || r.equals("DASH no soportado") || r.equals("DRM no soportado")) {
            return GONE;
        }
        return SHAKY;
    }

    /** Noches seguidas desaparecida, sumando la de hoy a las anteriores ([prev] puede venir vacío). */
    public static Map<String, Integer> streaks(Map<String, Integer> prev, Map<String, String> kinds) {
        Map<String, Integer> out = new TreeMap<String, Integer>();
        for (Map.Entry<String, String> e : kinds.entrySet()) {
            if (GONE.equals(e.getValue())) {
                Integer before = prev.get(e.getKey());
                out.put(e.getKey(), (before == null ? 0 : before) + 1);
            }
        }
        return out;
    }

    /** El estado que se publica (el que entiende RemoteHealth): OK, DEAD o UNSTABLE. */
    public static String status(String kind, int streak) {
        if (OK.equals(kind)) {
            return "OK";
        }
        return GONE.equals(kind) && streak >= NIGHTS ? "DEAD" : "UNSTABLE";
    }

    /** health.json: {"v":1,"checked":…,"s":{clave:estado},"streak":{clave:noches},"summary":{…}}. */
    public static String toJson(long checked, Map<String, String> status, Map<String, Integer> streak, int ok, int dead,
                                int unstable) {
        StringBuilder b = new StringBuilder(status.size() * 24 + 256);
        b.append("{\"v\":1,\"checked\":").append(checked);
        b.append(",\"summary\":{\"ok\":").append(ok).append(",\"dead\":").append(dead).append(",\"unstable\":")
                .append(unstable).append('}');
        b.append(",\"s\":{");
        boolean first = true;
        for (Map.Entry<String, String> e : new TreeMap<String, String>(status).entrySet()) {
            if (!first) {
                b.append(',');
            }
            first = false;
            b.append(MiniJson.quote(e.getKey())).append(':').append(MiniJson.quote(e.getValue()));
        }
        b.append("},\"streak\":{");
        first = true;
        for (Map.Entry<String, Integer> e : streak.entrySet()) {
            if (!first) {
                b.append(',');
            }
            first = false;
            b.append(MiniJson.quote(e.getKey())).append(':').append(e.getValue());
        }
        b.append("}}\n");
        return b.toString();
    }

    /** Las noches seguidas de la revisión anterior (vacío si no hay o está rota). */
    public static Map<String, Integer> parseStreaks(String json) {
        Map<String, Integer> out = new HashMap<String, Integer>();
        if (json == null) {
            return out;
        }
        try {
            Map<String, Object> o = MiniJson.asMap(MiniJson.parse(json));
            Map<String, Object> s = o == null ? null : MiniJson.asMap(o.get("streak"));
            if (s != null) {
                for (Map.Entry<String, Object> e : s.entrySet()) {
                    if (e.getValue() instanceof Double) {
                        out.put(e.getKey(), ((Double) e.getValue()).intValue());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // revisión anterior rota: se empieza de cero
        }
        return out;
    }

    /**
     * canales.m3u para cualquier reproductor IPTV: los canales en el orden de la app, cada uno con la primera señal que
     * anduvo anoche (las páginas en vivo de YouTube, Twitch y Kick no van: necesitan la app). Con la guía de programación.
     */
    public static String toM3u(List<M3u.Channel> channels, Map<String, String> statusByUrl, String checkedText) {
        StringBuilder b = new StringBuilder(channels.size() * 160);
        StringBuilder epg = new StringBuilder();
        for (String[] src : Epg.SOURCES) {
            if (epg.length() > 0) {
                epg.append(',');
            }
            epg.append(src[2]);
        }
        b.append("#EXTM3U x-tvg-url=\"").append(epg).append("\"\n");
        b.append("# TV Canales: canales que anduvieron en la revisión del ").append(checkedText)
                .append(". Se actualiza todas las noches.\n");
        for (M3u.Channel c : channels) {
            M3u.Channel pick = null;
            List<M3u.Channel> vs = new ArrayList<M3u.Channel>();
            vs.add(c);
            vs.addAll(c.alts);
            for (M3u.Channel v : vs) {
                if (!Streaming.isLivePage(v.url) && "OK".equals(statusByUrl.get(v.url))) {
                    pick = v;
                    break;
                }
            }
            if (pick == null) {
                continue;
            }
            String group = c.country.equals("ar") ? "Argentina · " + Labels.category(firstCategory(c.categories))
                    : Labels.category(firstCategory(c.categories));
            b.append("#EXTINF:-1");
            if (c.id.length() > 0) {
                b.append(" tvg-id=\"").append(clean(c.id)).append('"');
            }
            if (c.logo.length() > 0) {
                b.append(" tvg-logo=\"").append(clean(c.logo)).append('"');
            }
            if (c.country.length() > 0) {
                b.append(" tvg-country=\"").append(clean(c.country.toUpperCase(Locale.ROOT))).append('"');
            }
            b.append(" group-title=\"").append(clean(group)).append("\",").append(clean(c.name)).append('\n');
            for (Map.Entry<String, String> h : pick.headers.entrySet()) {
                String k = h.getKey().toLowerCase(Locale.ROOT);
                if (k.equals("referer")) {
                    b.append("#EXTVLCOPT:http-referrer=").append(clean(h.getValue())).append('\n');
                } else if (k.equals("user-agent")) {
                    b.append("#EXTVLCOPT:http-user-agent=").append(clean(h.getValue())).append('\n');
                } else if (k.equals("origin")) {
                    b.append("#EXTVLCOPT:http-origin=").append(clean(h.getValue())).append('\n');
                }
            }
            b.append(pick.url).append('\n');
        }
        return b.toString();
    }

    private static String firstCategory(String cats) {
        if (cats == null) {
            return "";
        }
        int i = cats.indexOf(';');
        return i < 0 ? cats : cats.substring(0, i);
    }

    private static String clean(String s) {
        return s.replace("\"", "'").replace('\n', ' ').replace('\r', ' ');
    }
}
