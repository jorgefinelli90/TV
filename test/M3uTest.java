import app.tvcanales.ChannelOrder;
import app.tvcanales.Labels;
import app.tvcanales.M3u;

import java.util.ArrayList;
import java.util.List;

/** Pruebas del parser y del orden de canales, con muestras que imitan el formato de iptv-org. */
public class M3uTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static String ch(String id, String name, String url) {
        return "#EXTINF:-1 tvg-id=\"" + id + "\" tvg-logo=\"https://x/l.png\" group-title=\"General\"," + name + "\n"
                + url + "\n";
    }

    static List<String> names(List<M3u.Channel> l) {
        List<String> r = new ArrayList<String>();
        for (M3u.Channel c : l) {
            r.add(c.name);
        }
        return r;
    }

    static int pos(List<M3u.Channel> l, String name) {
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).name.equals(name)) {
                return i;
            }
        }
        return -1;
    }

    public static void main(String[] args) {
        parserTests();
        categoryTests();
        elTreceTests();
        orderTests();
        orderWithoutCountryIds();
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void parserTests() {
        System.out.println("--- parser ---");
        String sample = "#EXTM3U\r\n"
                + "#EXTINF:-1 tvg-id=\"TN.ar@SD\" tvg-logo=\"https://x/y.png\" group-title=\"News\",TN (1080p)\r\n"
                + "https://example.com/tn/index.m3u8\r\n"
                + "#EXTINF:-1 tvg-id=\"Canal26.ar\" group-title=\"News\",Canal 26 (720p) [Not 24/7]\n"
                + "#EXTVLCOPT:http-referrer=https://canal26.example/\n"
                + "#EXTVLCOPT:http-user-agent=Mozilla/5.0 Test\n"
                + "http://example.com/c26/live.m3u8\n"
                + "\n"
                + "#EXTINF:-1 group-title=\"X\",Sin URL valida\n"
                + "rtmp://example.com/no-soportado\n"
                + "#EXTINF:-1,Nombre, con coma\n"
                + "https://example.com/coma.m3u8\n"
                + "https://example.com/huerfana.m3u8\n";

        List<M3u.Channel> l = M3u.parse(sample);
        check(l.size() == 3, "cantidad de canales = 3 (dio " + l.size() + ")");
        check(l.get(0).name.equals("TN (1080p)"), "nombre 1: " + l.get(0).name);
        check(l.get(0).id.equals("TN.ar@SD"), "tvg-id 1: " + l.get(0).id);
        check(l.get(0).url.equals("https://example.com/tn/index.m3u8"), "url 1");
        check(l.get(0).headers.isEmpty(), "canal 1 sin cabeceras");
        check(l.get(1).name.equals("Canal 26 (720p) [Not 24/7]"), "nombre 2: " + l.get(1).name);
        check(l.get(1).id.equals("Canal26.ar"), "tvg-id 2");
        check("https://canal26.example/".equals(l.get(1).headers.get("Referer")), "Referer canal 2");
        check("Mozilla/5.0 Test".equals(l.get(1).headers.get("User-Agent")), "User-Agent canal 2");
        check(l.get(2).name.equals("Nombre, con coma"), "nombre con coma: " + l.get(2).name);
        check(l.get(2).id.equals(""), "sin tvg-id => vacío");
        check(l.get(2).headers.isEmpty(), "las cabeceras no se arrastran al canal siguiente");
        check(M3u.parse("").isEmpty(), "texto vacío");
        check(M3u.parse(null).isEmpty(), "null");
        check(M3u.parse("<html>error</html>").isEmpty(), "basura sin canales");
    }

    static String bigPlaylist() {
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        // Orden alfabético como en las listas reales (el resto debe conservarlo)
        sb.append(ch("A24.ar@SD", "A24 (720p)", "https://s/a24"));
        sb.append(ch("AmericaTV.pe@SD", "América TV (1080p)", "https://s/america-pe"));
        sb.append(ch("AmericaTV.ar@SD", "América TV (720p)", "https://s/america-ar"));
        sb.append(ch("AntenaUno.es", "Antena 1", "https://s/antena1"));
        sb.append(ch("Antena3Internacional.es", "Antena 3 Internacional", "https://s/a3int"));
        sb.append(ch("C5N.ar@SD", "C5N (1080p)", "https://s/c5n"));
        sb.append(ch("Canal26.ar@SD", "Canal 26 (720p)", "https://s/c26"));
        sb.append(ch("Canal26.py", "Canal 26", "https://s/c26-py"));
        sb.append(ch("CNNenEspanol.us@SD", "CNN en Español", "https://s/cnn"));
        sb.append(ch("CronicaTV.ar", "Crónica TV (576p)", "https://s/cronica"));
        sb.append(ch("DeporTV.ar", "DeporTV", "https://s/deportv"));
        sb.append(ch("DWEspanol.de", "DW Español (720p)", "https://s/dw"));
        sb.append(ch("ElNueve.ar", "El Nueve", "https://s/nueve"));
        sb.append(ch("Canal9.cr", "Canal 9", "https://s/canal9-cr"));
        sb.append(ch("ElTrece.ar@SD", "El Trece (1080p)", "https://s/trece"));
        sb.append(ch("ESPN.ar", "ESPN", "https://s/espn"));
        sb.append(ch("ESPN2.ar", "ESPN 2", "https://s/espn2"));
        // Como en la lista real: primero una pista de solo audio (mono.m3u8), después las versiones HD
        sb.append(ch("ESPNPremium.ar@SD", "ESPN Premium", "http://s/ARG/ESPN_Premium_Argentina_HD/tracks-v1a1/mono.m3u8"));
        sb.append(ch("ESPNPremium.ar@HD", "ESPN Premium HD (1080p)", "http://s/espnprem-hd1080"));
        sb.append(ch("ESPNPremium.ar@HD", "ESPN Premium HD", "http://s/espnprem-hd"));
        sb.append(ch("EuronewsSpanish.fr", "Euronews Español", "https://s/euronews"));
        sb.append(ch("FoxSports.ar", "Fox Sports", "https://s/fox"));
        sb.append(ch("France24Spanish.fr", "France 24 Español (720p)", "https://s/f24"));
        sb.append(ch("LaNacionMas.ar@SD", "LN+ (1080p)", "https://s/ln"));
        sb.append(ch("LasEstrellas.mx", "Las Estrellas", "https://s/estrellas"));
        sb.append(ch("TeleSUR.ve@SD", "teleSUR (480p)", "https://s/telesur"));
        sb.append(ch("TelefeBuenosAires.ar@SD", "Telefe Buenos Aires (1080p)", "https://s/telefe-ba-hd"));
        sb.append(ch("TelefeBuenosAires.ar@SD", "Telefe Buenos Aires (720p)", "https://s/telefe-ba-sd"));
        sb.append(ch("Telefe.ar@Rosario", "Telefe Rosario", "https://s/telefe-ros"));
        sb.append(ch("Telefe.ar", "Telefe", "https://s/telefe"));
        sb.append(ch("TN.ar@SD", "TN (1080p)", "https://s/tn"));
        sb.append(ch("TVChile.cl", "TV Chile", "https://s/tvchile"));
        sb.append(ch("TVEInternacional.es", "TVE Internacional (720p)", "https://s/tve"));
        sb.append(ch("TVE24h.es", "TVE 24 Horas", "https://s/tve24"));
        sb.append(ch("TVPublica.ar@SD", "TV Pública (1080p)", "https://s/tvp"));
        sb.append(ch("TyCSports.ar", "TyC Sports", "https://s/tyc"));
        sb.append(ch("", "Zeta sin id", "https://s/zeta"));
        return sb.toString();
    }

    static void orderTests() {
        System.out.println("--- orden (lista con países en tvg-id) ---");
        List<M3u.Channel> in = M3u.parse(bigPlaylist());
        ChannelOrder.Result res = ChannelOrder.arrange(in);
        List<M3u.Channel> out = res.channels;
        check(res.priorityCount == pos(out, "Las Estrellas") + 1, "priorityCount = hasta Las Estrellas (" + res.priorityCount + ")");

        check(out.size() == in.size(), "no se pierde ni se repite ningún canal (" + out.size() + "/" + in.size() + ")");
        check(out.get(0).url.equals("https://s/trece"), "1º = El Trece (1080p): " + out.get(0).name);
        check(out.get(1).url.equals("http://s/espnprem-hd1080"), "2º = ESPN Premium HD (1080p), la versión con imagen: " + out.get(1).name);
        check(out.get(2).url.equals("http://s/espnprem-hd"), "ESPN Premium HD de respaldo: " + out.get(2).name);
        check(out.get(3).url.equals("https://s/telefe-ba-hd"), "3º = Telefe Buenos Aires: " + out.get(3).name);
        check(out.get(4).url.equals("https://s/telefe-ba-sd"), "variante 720p de Telefe BA (respaldo): " + out.get(4).name);
        check(out.get(5).url.equals("https://s/america-ar"), "América TV argentino antes que el de Perú: " + out.get(5).name);
        check(out.get(6).url.equals("https://s/telefe"), "Telefe (genérico) después de América TV: " + out.get(6).name);
        int mono = pos(out, "ESPN Premium");
        check(mono > pos(out, "Las Estrellas"), "ESPN Premium de solo audio (mono.m3u8) se va al resto, no entre los elegidos");
        check(pos(out, "América TV (1080p)") > pos(out, "Las Estrellas"),
                "América TV de Perú queda en el resto, después de todos los elegidos");

        int tvp = pos(out, "TV Pública (1080p)");
        int trece = pos(out, "El Trece (1080p)");
        int nueve = pos(out, "El Nueve");
        int tn = pos(out, "TN (1080p)");
        int a24 = pos(out, "A24 (720p)");
        int c5n = pos(out, "C5N (1080p)");
        int cron = pos(out, "Crónica TV (576p)");
        int c26 = pos(out, "Canal 26 (720p)");
        int ln = pos(out, "LN+ (1080p)");
        check(trece == 0 && tvp < nueve && nueve < tn && tn < a24 && a24 < c5n && c5n < cron && cron < c26 && c26 < ln,
                "El Trece 1º y después: TV Pública, Nueve, TN, A24, C5N, Crónica, Canal 26, LN+");
        check(pos(out, "Canal 9") > ln, "'Canal 9' de Costa Rica NO se confunde con El Nueve");
        check(pos(out, "Canal 26") > ln, "'Canal 26' de Paraguay NO se confunde con el argentino");

        int deportv = pos(out, "DeporTV");
        int tyc = pos(out, "TyC Sports");
        int espn = pos(out, "ESPN");
        int espn2 = pos(out, "ESPN 2");
        int fox = pos(out, "Fox Sports");
        check(ln < deportv && deportv < tyc && tyc < espn && espn < espn2 && espn2 < fox,
                "LN+, DeporTV, TyC Sports, ESPN, ESPN 2, Fox Sports en orden");
        check(pos(out, "ESPN Premium HD (1080p)") == 1 && espn > tvp, "ESPN Premium va 2º y el ESPN común sigue en su lugar");
        check(ChannelOrder.isAudioOnlyUrl("http://x/ARG/ESPN_Premium_Argentina_HD/tracks-v1a1/mono.m3u8")
                && !ChannelOrder.isAudioOnlyUrl("http://x/play/a0ao/index.m3u8"), "detecta URL de solo audio");

        int cnn = pos(out, "CNN en Español");
        int dw = pos(out, "DW Español (720p)");
        int eur = pos(out, "Euronews Español");
        int f24 = pos(out, "France 24 Español (720p)");
        int tele = pos(out, "teleSUR (480p)");
        int tve = pos(out, "TVE Internacional (720p)");
        int a3 = pos(out, "Antena 3 Internacional");
        int chile = pos(out, "TV Chile");
        int est = pos(out, "Las Estrellas");
        check(fox < cnn && cnn < dw && dw < eur && eur < f24 && f24 < tele && tele < tve && tve < a3 && a3 < chile && chile < est,
                "internacionales en orden: CNN, DW, Euronews, France 24, teleSUR, TVE, Antena 3, TV Chile, Las Estrellas");
        check(pos(out, "TVE 24 Horas") > est, "'TVE 24 Horas' no se cuela como 'TVE Internacional'");
        check(pos(out, "Telefe Rosario") > est, "'Telefe Rosario' queda en el resto");

        // El resto conserva el orden original
        List<String> rest = new ArrayList<String>();
        for (int i = est + 1; i < out.size(); i++) {
            rest.add(out.get(i).name);
        }
        List<String> expectedRest = new ArrayList<String>();
        for (M3u.Channel c : in) {
            if (rest.contains(c.name)) {
                expectedRest.add(c.name);
            }
        }
        check(rest.equals(expectedRest), "el resto mantiene el orden original: " + rest);
    }

    static void categoryTests() {
        System.out.println("--- categorías y país ---");
        String txt = "#EXTM3U\n"
                + "#EXTINF:-1 tvg-id=\"TN.ar@SD\" group-title=\"News;General\",TN (1080p)\nhttps://s/tn\n"
                + "#EXTINF:-1 tvg-id=\"Canal26.py\" group-title=\"\",Canal 26\nhttps://s/c26\n"
                + "#EXTINF:-1 tvg-id=\"\",Sin datos\nhttps://s/x\n";
        List<M3u.Channel> l = M3u.parse(txt);
        check(l.size() == 3, "3 canales");
        check(l.get(0).categories.equals("News;General"), "group-title: " + l.get(0).categories);
        check(l.get(0).country.equals("ar"), "país AR por el sufijo del tvg-id: " + l.get(0).country);
        check(l.get(1).country.equals("py") && l.get(1).categories.equals(""), "país PY, sin categoría");
        check(l.get(2).country.equals("") && l.get(2).categories.equals(""), "sin tvg-id => sin país ni categoría");
        check(M3u.countryOf("TeleSUR.ve@SD").equals("ve"), "countryOf con @");
        check(M3u.countryOf("Algo").equals(""), "countryOf sin país");
        check(Labels.country("ar").equals("Argentina"), "Labels.country ar: " + Labels.country("ar"));
        check(Labels.country("").equals("Sin país"), "Labels.country vacío");
        check(Labels.country("zz").equals("ZZ"), "país desconocido => código en mayúsculas");
        check(Labels.category("News").equals("Noticias"), "Labels.category News: " + Labels.category("News"));
        check(Labels.category("").equals("Sin categoría"), "Labels.category vacío");
        check(Labels.hasCategory("News;General", "news"), "hasCategory ignora mayúsculas");
        check(Labels.hasCategory("News;General", "General"), "hasCategory en la 2ª categoría");
        check(!Labels.hasCategory("News;General", "Sports"), "hasCategory negativo");
        check(Labels.hasCategory("", ""), "'' coincide con sin categoría");
        check(Labels.hasCategory("undefined", ""), "'undefined' cuenta como sin categoría");
        check(!Labels.hasCategory("News", ""), "con categoría no es 'sin categoría'");
    }

    static void elTreceTests() {
        System.out.println("--- El Trece: solo la mejor resolución, primero ---");
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        sb.append(ch("A24.ar", "A24 (720p)", "https://s/a24"));
        sb.append(ch("ElTrece.ar@SD", "El Trece (480p)", "https://s/t480"));
        sb.append(ch("ElTrece.ar@HD", "El Trece (1080p)", "https://s/t1080"));
        sb.append(ch("ElTrece.ar@HD", "El Trece (720p)", "https://s/t720"));
        sb.append(ch("ElTrece.cl", "El Trece Chile (1080p)", "https://s/t-cl"));
        List<M3u.Channel> in = M3u.parse(sb.toString());
        List<M3u.Channel> out = ChannelOrder.arrange(in).channels;
        check(out.get(0).url.equals("https://s/t1080"), "1º = El Trece (1080p): " + out.get(0).name);
        check(out.size() == in.size(), "no se pierde ninguno");
        check(pos(out, "El Trece (480p)") > 0 && pos(out, "El Trece (720p)") > 0, "las otras resoluciones quedan en el resto");
        check(ChannelOrder.resolutionOf("El Trece (1080p)") == 1080, "resolutionOf 1080");
        check(ChannelOrder.resolutionOf("Canal (720p) [576p]") == 720, "resolutionOf toma la mayor");
        check(ChannelOrder.resolutionOf("Sin resolución") == 0, "resolutionOf sin dato");
    }

    static void orderWithoutCountryIds() {
        System.out.println("--- orden (lista SIN países en tvg-id: se usa solo el nombre) ---");
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        sb.append(ch("x1", "A24", "https://s/a24"));
        sb.append(ch("x2", "América TV", "https://s/america"));
        sb.append(ch("x3", "Telefe Buenos Aires", "https://s/telefeba"));
        sb.append(ch("x4", "TN", "https://s/tn"));
        List<M3u.Channel> out = ChannelOrder.arrange(M3u.parse(sb.toString())).channels;
        check(names(out).toString().equals("[Telefe Buenos Aires, América TV, TN, A24]"),
                "sin países igual ordena por nombre: " + names(out));

        check(ChannelOrder.arrange(new ArrayList<M3u.Channel>()).channels.isEmpty(), "lista vacía");
        check(ChannelOrder.norm("  La Nación +  (HD) [Geo-blocked] ").equals("la nacion +"), "norm: tildes, + y etiquetas");
        check(ChannelOrder.norm("Argentinísima Satelital").equals("argentinisima satelital"), "norm: tilde de Argentinísima");
    }
}
