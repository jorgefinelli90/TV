import app.tvcanales.ChannelOrder;
import app.tvcanales.Labels;
import app.tvcanales.M3u;
import app.tvcanales.Sources;
import app.tvcanales.Tabs;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pruebas de las fuentes extra (catálogo IPTV4FREE, M3UPT, Free-TV, iptv-org completo). */
public class SourcesTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static Sources.Source src(String id) {
        for (Sources.Source s : Sources.ALL) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        throw new IllegalStateException(id);
    }

    public static void main(String[] args) throws Exception {
        catalogTest();
        freeTvTest();
        iptvOrgTest();
        mergeTest();
        labelsTest();
        logoTest();
        plutoTest();
        unifyTest();
        tabsTest();
        healthTest();
        realData();
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void catalogTest() {
        System.out.println("--- catálogo IPTV4FREE ---");
        String json = "{\"checked\":\"2026-12-13\",\"rows\":["
                + "{\"cat\":\"live\",\"row\":\"pt\",\"items\":[{\"n\":\"TVI\",\"u\":\"https://x/tvi.m3u8\",\"id\":\"TVI.pt\",\"c\":\"pt\",\"l\":\"https://x/l.png\",\"s\":\"M3UPT\",\"q\":\"720p\"}]},"
                + "{\"cat\":\"live\",\"row\":\"kids\",\"items\":[{\"n\":\"Pluto Kids\",\"u\":\"https://jmp2.uk/plu-1.m3u8\",\"id\":\"PlutoKids.us@SD\",\"c\":\"us\"}]},"
                + "{\"cat\":\"live\",\"row\":\"news\",\"items\":[{\"n\":\"Africanews\",\"u\":\"https://x/a.mpd\",\"id\":\"Africanews.cg\",\"c\":\"cg\"},"
                + "{\"n\":\"Euronews\",\"u\":\"https://x/eu.m3u8\",\"id\":\"\",\"c\":\"fr\",\"a\":[\"https://x/eu2.m3u8\"]}]},"
                + "{\"cat\":\"sport\",\"row\":\"int\",\"items\":[{\"n\":\"Red Bull TV\",\"u\":\"https://x/rb.m3u8\",\"id\":\"RedBull.at\",\"c\":\"at\"}]},"
                + "{\"cat\":\"docs\",\"row\":\"por\",\"items\":[{\"n\":\"Doc\",\"u\":\"https://x/d.m3u8\",\"c\":\"br\"}]},"
                + "{\"cat\":\"movies\",\"row\":\"int\",\"items\":[{\"n\":\"Cine\",\"u\":\"https://x/c.m3u8\"}]},"
                + "{\"cat\":\"series\",\"row\":\"fra\",\"items\":[{\"n\":\"Serie\",\"u\":\"https://x/s.m3u8\",\"c\":\"fr\"}]}]}";
        List<M3u.Channel> l = Sources.parse(src("i4f"), json);
        check(l.size() == 7, "7 canales (el .mpd se descarta): " + l.size());
        check(l.get(0).name.equals("TVI") && l.get(0).country.equals("pt") && l.get(0).categories.equals("General"), "TVI: país pt, categoría General");
        check(l.get(1).categories.equals("Kids") && l.get(1).country.equals("us"), "Kids => categoría Kids");
        check(l.get(2).name.equals("Euronews") && l.get(2).categories.equals("News") && l.get(2).country.equals("fr"),
                "País desde 'c' aunque no haya tvg-id: " + l.get(2).country);
        check(l.get(3).categories.equals("Sports"), "sport => Sports");
        check(l.get(4).categories.equals("Documentary") && l.get(4).country.equals("br"), "docs => Documentary");
        check(l.get(5).categories.equals("Movies") && l.get(5).country.equals(""), "movies => Movies, sin país");
        check(l.get(6).categories.equals("Series"), "series => Series");
        check(Sources.parse(src("i4f"), "no es json").isEmpty(), "basura => lista vacía");
        check(Sources.parse(src("i4f"), "{\"rows\":5}").isEmpty(), "formato raro => lista vacía");
    }

    static void freeTvTest() {
        System.out.println("--- Free-TV ---");
        String m3u = "#EXTM3U x-tvg-url=\"https://x/epg.xml.gz\"\n"
                + "#EXTINF:-1 tvg-name=\"Kanali 7\" tvg-id=\"Kanali7.al\" tvg-country=\"AL\" group-title=\"Albania\",Kanali 7 \u24C8\nhttps://x/k7.m3u8\n"
                + "#EXTINF:-1 tvg-name=\"TN\" tvg-id=\"TodoNoticias.ar\" tvg-country=\"AR\" group-title=\"Argentina\",TN Todo Noticias \u24CE\nhttps://www.youtube.com/c/todonoticias/live\n"
                + "#EXTINF:-1 tvg-name=\"Peli\" tvg-id=\"Peli.it\" group-title=\"VOD Italy\",Peli\nhttps://x/peli.mp4\n"
                + "#EXTINF:-1 tvg-name=\"Dash\" tvg-id=\"Dash.es\" group-title=\"Spain\",Dash\nhttps://x/manifest.mpd?x=1\n"
                + "#EXTINF:-1 tvg-name=\"La 1\" tvg-id=\"La1.es\" tvg-country=\"ES\" group-title=\"Spain\",La 1 \u24BC\u24C8\nhttps://x/la1.m3u8\n"
                + "#EXTINF:-1 group-title=\"Spain\",Sin id\nhttp://x/sinid.m3u8\n";
        List<M3u.Channel> l = Sources.parse(src("freetv"), m3u);
        check(l.size() == 3, "quedan 3 (sin YouTube, VOD ni DASH): " + l.size());
        check(l.get(0).name.equals("Kanali 7"), "nombre sin el símbolo: '" + l.get(0).name + "'");
        check(l.get(0).country.equals("al") && l.get(0).categories.equals(""), "group-title es el país, no categoría");
        check(l.get(1).name.equals("La 1") && l.get(1).country.equals("es"), "dos símbolos fuera: '" + l.get(1).name + "'");
        check(l.get(2).country.equals(""), "sin id ni país => sin país");
        check(Sources.parse(src("iptvorg"), "#EXTM3U\n#EXTINF:-1 group-title=\"VOD X\",A\nhttps://x/a.m3u8\n").size() == 1,
                "el filtro VOD es solo de Free-TV");
    }

    static void iptvOrgTest() {
        System.out.println("--- iptv-org e M3UPT ---");
        String m3u = "#EXTM3U\n"
                + "#EXTINF:-1 tvg-id=\"TVI.pt@SD\" tvg-logo=\"https://x/l.png\" group-title=\"General;News\",TVI (720p)\nhttps://x/tvi.m3u8\n"
                + "#EXTINF:-1 tvg-id=\"Otro.br\" group-title=\"Undefined\",Otro (1080p) [Not 24/7]\n"
                + "#EXTVLCOPT:http-referrer=https://ref.example/\nhttps://x/otro.m3u8\n"
                + "#EXTINF:-1 tvg-id=\"Yt.us\",Yt\nhttps://youtu.be/abc\n"
                + "#EXTINF:-1 tvg-id=\"Ftp.us\",Ftp\nrtmp://x/live\n";
        List<M3u.Channel> l = Sources.parse(src("iptvorg"), m3u);
        check(l.size() == 2, "http(s) sí; YouTube y rtmp no: " + l.size());
        check(l.get(0).categories.equals("General;News") && l.get(0).country.equals("pt"), "categorías y país de iptv-org");
        check("https://ref.example/".equals(l.get(1).headers.get("Referer")), "conserva el Referer");
        check(Sources.parse(src("m3upt"), m3u).size() == 2, "M3UPT usa el mismo lector");
    }

    static M3u.Channel ch(String name, String url) {
        return new M3u.Channel(name, url, "", new java.util.HashMap<String, String>());
    }

    static void mergeTest() {
        System.out.println("--- unión de listas ---");
        List<M3u.Channel> base = new ArrayList<M3u.Channel>();
        base.add(ch("A", "http://a"));
        base.add(ch("B", "http://b"));
        List<M3u.Channel> e1 = new ArrayList<M3u.Channel>();
        e1.add(ch("B otra vez", "http://b"));
        e1.add(ch("C", "http://c"));
        List<M3u.Channel> e2 = new ArrayList<M3u.Channel>();
        e2.add(ch("C repetido", "http://c"));
        e2.add(ch("D", "http://d"));
        List<List<M3u.Channel>> ex = new ArrayList<List<M3u.Channel>>();
        ex.add(e1);
        ex.add(null);
        ex.add(e2);
        List<M3u.Channel> m = Sources.merge(base, ex);
        StringBuilder sb = new StringBuilder();
        for (M3u.Channel c : m) {
            sb.append(c.name).append(',');
        }
        check(sb.toString().equals("A,B,C,D,"), "sin repetidos y en orden: " + sb);
        check(m.get(1) == base.get(1), "lo de la lista principal queda igual");
        check(Sources.merge(base, new ArrayList<List<M3u.Channel>>()).size() == 2, "sin extras => igual a la principal");
    }

    static void labelsTest() {
        System.out.println("--- nombres de países ---");
        check(Labels.country("ar").equals("Argentina"), "ar => Argentina");
        check(!Labels.country("al").equals("AL"), "al => nombre en español: " + Labels.country("al"));
        check(!Labels.country("hu").equals("HU"), "hu => nombre en español: " + Labels.country("hu"));
        check(Labels.country("zz").equals("ZZ"), "código inventado => en mayúsculas");
        check(Labels.country("").equals("Sin país"), "vacío => Sin país");
    }

    static void logoTest() {
        System.out.println("--- logos ---");
        List<M3u.Channel> l = M3u.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"A.ar\" tvg-logo=\"https://x/a.png\",A\nhttps://x/a.m3u8\n"
                + "#EXTINF:-1 tvg-id=\"B.ar\",B\nhttps://x/b.m3u8\n");
        check(l.get(0).logo.equals("https://x/a.png"), "tvg-logo");
        check(l.get(1).logo.equals(""), "sin logo => vacío (no se arrastra el anterior)");
        List<M3u.Channel> c = Sources.parse(src("i4f"), "{\"rows\":[{\"cat\":\"live\",\"row\":\"pt\",\"items\":"
                + "[{\"n\":\"X\",\"u\":\"https://x/x.m3u8\",\"l\":\"https://x/x.png\",\"c\":\"pt\"}]}]}");
        check(c.get(0).logo.equals("https://x/x.png") && c.get(0).source.equals("IPTV4FREE"), "logo y fuente del catálogo");
    }

    static void plutoTest() {
        System.out.println("--- Pluto TV ---");
        String m3u = "#EXTM3U\n"
                + "#EXTINF:-1 tvg-id=\"5dcb62e6\" tvg-logo=\"https://images.pluto.tv/a.png\" group-title=\"Películas\",Pluto TV Cine Acción\nhttps://ipv4.pluto.tv/a/master.m3u8?x=1\n"
                + "#EXTINF:-1 tvg-id=\"5dcb62e7\" group-title=\"Curiosidad\",Pluto TV Historia\nhttps://ipv4.pluto.tv/b/master.m3u8\n"
                + "#EXTINF:-1 tvg-id=\"5dcb62e8\" group-title=\"Novelas\",Novelas\nhttps://ipv4.pluto.tv/c/master.m3u8\n"
                + "#EXTINF:-1 tvg-id=\"5dcb62e9\" group-title=\"Otra Cosa\",Raro\nhttps://ipv4.pluto.tv/d/master.m3u8\n";
        List<M3u.Channel> l = Sources.parse(src("pluto_ar"), m3u);
        check(l.size() == 4, "4 canales");
        check(l.get(0).categories.equals("Movies") && l.get(0).source.equals("Pluto TV"), "Películas => Movies, fuente Pluto TV");
        check(l.get(1).categories.equals("Documentary"), "Curiosidad => Documentary");
        check(l.get(2).categories.equals("Series"), "Novelas => Series");
        check(l.get(3).categories.equals("Otra Cosa"), "categoría desconocida queda igual");
        check(l.get(0).country.equals(""), "Pluto no es un canal argentino: sin país");
        check(Tabs.isMovie(l.get(0)) && Tabs.isDoc(l.get(1)), "entran en Películas y Documentales");
    }

    static M3u.Channel chc(String name, String url, String country, String logo, String source) {
        return new M3u.Channel(name, url, "", null, "", country, logo, source, null);
    }

    static void unifyTest() {
        System.out.println("--- canales repetidos ---");
        check(Sources.nameKey("Telefe (1080p) [Geo-blocked]").equals("telefe"), "sin calidad ni corchetes");
        check(Sources.nameKey("TELEFE HD").equals("telefe"), "sin HD");
        check(Sources.nameKey("Canal 9 (Litoral)").equals("canal 9 litoral"), "los paréntesis que no son calidad quedan");
        check(Sources.nameKey("Más Chic (720p)").equals("mas chic"), "sin tildes");
        List<M3u.Channel> in = new ArrayList<M3u.Channel>();
        in.add(chc("Telefe (1080p)", "http://t1", "ar", "", "iptv-org"));
        in.add(chc("Canal 13", "http://c13ar", "ar", "", "iptv-org"));
        in.add(chc("TELEFE HD", "http://t2", "ar", "https://logo/telefe.png", "Free-TV"));
        in.add(chc("Canal 13", "http://c13cl", "cl", "", "Free-TV"));
        in.add(chc("Telefe", "http://t3", "", "", "IPTV4FREE"));
        in.add(chc("Telefe (720p)", "http://t1", "ar", "", "repetida"));
        List<M3u.Channel> u = Sources.unify(in);
        check(u.size() == 3, "quedan 3: Telefe, Canal 13 AR, Canal 13 CL (" + u.size() + ")");
        M3u.Channel t = u.get(0);
        check(t.url.equals("http://t1") && t.name.equals("Telefe (1080p)"), "queda el primero, en su lugar");
        check(t.alts.size() == 2 && t.alts.get(0).url.equals("http://t2") && t.alts.get(1).url.equals("http://t3"),
                "las otras señales como alternativas, sin repetir direcciones: " + t.alts.size());
        check(t.logo.equals("https://logo/telefe.png"), "toma el logo de una alternativa");
        check(u.get(1).url.equals("http://c13ar") && u.get(2).url.equals("http://c13cl"), "mismo nombre en otro país: no se juntan");
        check(Sources.keyOf(t).equals("telefe|ar"), "clave estable: " + Sources.keyOf(t));
        List<M3u.Channel> again = Sources.unify(u);
        check(again.size() == 3 && again.get(0).alts.size() == 2, "unificar dos veces no cambia nada");
        List<M3u.Channel> many = new ArrayList<M3u.Channel>();
        for (int i = 0; i < 20; i++) {
            many.add(chc("Disney", "http://d" + i, "ar", "", "x"));
        }
        check(Sources.unify(many).get(0).alts.size() == 8, "máximo 8 alternativas");
    }

    static void tabsTest() {
        System.out.println("--- pestañas ---");
        List<M3u.Channel> all = new ArrayList<M3u.Channel>();
        all.add(new M3u.Channel("El Trece (1080p)", "http://trece", "ElTrece.ar", null, "General", "ar", "", "", null));
        all.add(new M3u.Channel("Discovery Turbo", "http://disc", "", null, "", "us", "", "", null));
        all.add(new M3u.Channel("Cinecanal", "http://cine", "", null, "", "mx", "", "", null));
        all.add(new M3u.Channel("Encuentro", "http://enc", "", null, "Documentary;Education", "ar", "", "", null));
        all.add(new M3u.Channel("Medicine Today", "http://med", "", null, "", "us", "", "", null));
        all.add(new M3u.Channel("Dora, La Exploradora", "http://dora", "", null, "Kids", "", "", "", null));
        List<String> none = new ArrayList<String>();
        check(Tabs.build(Tabs.ARGENTINA, all, none, none).size() == 2, "Argentina: El Trece y Encuentro");
        List<M3u.Channel> docs = Tabs.build(Tabs.DOCS, all, none, none);
        check(docs.size() == 2 && docs.get(0).name.equals("Encuentro") && docs.get(1).name.equals("Discovery Turbo"),
                "Documentales: por nombre y por categoría (no Dora), argentinos primero");
        List<M3u.Channel> mv = Tabs.build(Tabs.MOVIES, all, none, none);
        check(mv.size() == 1 && mv.get(0).name.equals("Cinecanal"), "Películas: Cinecanal (no 'Medicine')");
        List<String> favs = new ArrayList<String>();
        favs.add(Sources.keyOf(all.get(3)));
        favs.add("no existe|ar");
        favs.add(Sources.keyOf(all.get(0)));
        List<M3u.Channel> f = Tabs.build(Tabs.FAVORITES, all, favs, none);
        check(f.size() == 2 && f.get(0).name.equals("Encuentro") && f.get(1).name.startsWith("El Trece"),
                "Favoritos en el orden en que se agregaron");
        List<String> rec = Tabs.pushFront(new ArrayList<String>(), "a", 3);
        rec = Tabs.pushFront(rec, "b", 3);
        rec = Tabs.pushFront(rec, "a", 3);
        rec = Tabs.pushFront(rec, "c", 3);
        rec = Tabs.pushFront(rec, "d", 3);
        check(rec.toString().equals("[d, c, a]"), "recientes: último primero, sin repetir, con máximo: " + rec);
        check(Tabs.build(Tabs.ALL, all, none, none).size() == all.size(), "Todo: todos");
    }

    static String sha12(String url) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(url.getBytes("UTF-8"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            b.append(String.format("%02x", d[i] & 0xff));
        }
        return b.toString();
    }

    static void healthTest() throws Exception {
        System.out.println("--- chequeo de IPTV4FREE ---");
        long checked = 1797244030000L;
        String json = "{\"v\":1,\"vantage\":\"github-actions\",\"checked\":" + checked + ",\"s\":{\""
                + sha12("https://a/ok.m3u8") + "\":\"OK\",\"" + sha12("https://a/bad.m3u8") + "\":\"HTTP404\",\""
                + sha12("https://a/plays.m3u8") + "\":\"PLAYS\"}}";
        app.tvcanales.RemoteHealth h = app.tvcanales.RemoteHealth.parse(json);
        check(h != null && h.size() == 3, "se lee");
        long now = checked + 3600000L;
        check(Boolean.TRUE.equals(h.works("https://a/ok.m3u8", now)), "OK => anda");
        check(Boolean.TRUE.equals(h.works("https://a/plays.m3u8", now)), "PLAYS => anda");
        check(Boolean.FALSE.equals(h.works("https://a/bad.m3u8", now)), "HTTP404 => falla");
        check(h.works("https://a/otra.m3u8", now) == null, "no chequeada => no se sabe");
        check(h.works("https://a/bad.m3u8", checked + 8L * 24 * 3600000L) == null, "chequeo de más de 7 días => no se usa");
        check(app.tvcanales.RemoteHealth.parse("{\"v\":2,\"checked\":1,\"s\":{\"a\":\"OK\"}}") == null, "otra versión => no se usa");
        check(app.tvcanales.RemoteHealth.parse("basura") == null, "basura => null");
        String real = System.getProperty("real.health");
        String cat = System.getProperty("real.catalog");
        if (real != null && cat != null && new File(real).exists() && new File(cat).exists()) {
            app.tvcanales.RemoteHealth rh = app.tvcanales.RemoteHealth.parse(
                    new String(Files.readAllBytes(new File(real).toPath()), StandardCharsets.UTF_8));
            List<M3u.Channel> c = Sources.parse(src("i4f"), new String(Files.readAllBytes(new File(cat).toPath()), StandardCharsets.UTF_8));
            List<String> urls = new ArrayList<String>();
            for (M3u.Channel x : c) {
                urls.add(x.url);
            }
            int known = rh.known(urls);
            System.out.println("   chequeo real: reconoce " + known + " de " + urls.size() + " direcciones del catálogo");
            check(known > urls.size() * 8 / 10, "la clave coincide con la de IPTV4FREE");
        }
    }

    static void realData() throws Exception {
        String cat = System.getProperty("real.catalog");
        String ftv = System.getProperty("real.freetv");
        if (cat == null || ftv == null || !new File(cat).exists() || !new File(ftv).exists()) {
            System.out.println("(sin datos reales: se saltea)");
            return;
        }
        System.out.println("--- datos reales ---");
        List<M3u.Channel> c = Sources.parse(src("i4f"), new String(Files.readAllBytes(new File(cat).toPath()), StandardCharsets.UTF_8));
        System.out.println("   catálogo: " + c.size() + " canales");
        check(c.size() >= 880 && c.size() <= 907, "catálogo: casi todos los 907 (sin los DASH/YouTube): " + c.size());
        int noCountry = 0;
        Set<String> urls = new HashSet<String>();
        for (M3u.Channel x : c) {
            if (x.country.length() == 0) {
                noCountry++;
            }
            urls.add(x.url);
            if (x.url.toLowerCase().endsWith(".mpd") || x.url.contains("youtube.com")) {
                check(false, "reproducible: " + x.name);
            }
        }
        check(urls.size() == c.size(), "sin direcciones repetidas dentro del catálogo");
        check(noCountry < c.size() / 10, "casi todos con país (" + noCountry + " sin país)");

        long t0 = System.currentTimeMillis();
        List<M3u.Channel> f = Sources.parse(src("freetv"), new String(Files.readAllBytes(new File(ftv).toPath()), StandardCharsets.UTF_8));
        long t1 = System.currentTimeMillis();
        System.out.println("   Free-TV: " + f.size() + " canales leídos en " + (t1 - t0) + " ms");
        check(f.size() > 1000, "Free-TV: más de mil canales en vivo: " + f.size());
        boolean ar = false;
        for (M3u.Channel x : f) {
            if (x.country.equals("ar")) {
                ar = true;
            }
            if (x.categories.length() != 0 || x.url.contains("youtube")) {
                check(false, "Free-TV sin categoría ni YouTube: " + x.name);
                break;
            }
        }
        check(ar, "Free-TV trae canales de Argentina");

        // todo junto, con el tamaño que tendría iptv-org completo
        List<M3u.Channel> big = new ArrayList<M3u.Channel>();
        for (int i = 0; i < 12000; i++) {
            big.add(new M3u.Channel("Canal número " + i + " (720p)", "https://s/" + i, "C" + i + ".us@SD",
                    new java.util.HashMap<String, String>(), "News;General"));
        }
        List<List<M3u.Channel>> ex = new ArrayList<List<M3u.Channel>>();
        ex.add(c);
        ex.add(f);
        ex.add(big);
        long t2 = System.currentTimeMillis();
        List<M3u.Channel> all = Sources.merge(new ArrayList<M3u.Channel>(), ex);
        String[] norm = new String[all.size()];
        for (int i = 0; i < norm.length; i++) {
            norm[i] = ChannelOrder.norm(all.get(i).name);
        }
        long t3 = System.currentTimeMillis();
        System.out.println("   unión de " + all.size() + " canales + nombres normalizados: " + (t3 - t2) + " ms");
        List<M3u.Channel> uni = Sources.unify(all);
        long t4 = System.currentTimeMillis();
        System.out.println("   unificados: " + uni.size() + " canales en " + (t4 - t3) + " ms");
        check(uni.size() <= all.size() && uni.size() > all.size() / 2, "la unificación no pierde canales distintos");
        check(t4 - t3 < 5000, "unificar ~15 mil canales tarda menos de 5 s (" + (t4 - t3) + " ms)");
        String pl = System.getProperty("real.pluto");
        if (pl != null && new File(pl).exists()) {
            List<M3u.Channel> p = Sources.parse(src("pluto_ar"), new String(Files.readAllBytes(new File(pl).toPath()), StandardCharsets.UTF_8));
            int movies = Tabs.build(Tabs.MOVIES, p, new ArrayList<String>(), new ArrayList<String>()).size();
            int docs = Tabs.build(Tabs.DOCS, p, new ArrayList<String>(), new ArrayList<String>()).size();
            System.out.println("   Pluto AR: " + p.size() + " canales, " + movies + " de películas, " + docs + " de documentales");
            check(p.size() > 150 && movies >= 15 && docs >= 20, "Pluto AR trae películas y documentales");
        }
        check(t3 - t2 < 5000, "la unión de ~15 mil canales tarda menos de 5 s (" + (t3 - t2) + " ms)");
    }
}
