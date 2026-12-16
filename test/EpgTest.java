import app.tvcanales.Epg;
import app.tvcanales.M3u;
import app.tvcanales.Sources;
import app.tvcanales.Tabs;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Pruebas de la guía de programación y de la pestaña Noticias. */
public class EpgTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String id, String country) {
        return new M3u.Channel(name, "http://x/" + name.replace(' ', '_'), id, null, "", country, "", "", null);
    }

    // 15/12/2026 12:00 UTC
    static final long NOON = 1797336000000L;

    public static void main(String[] args) throws Exception {
        timeTest();
        parseTest();
        realPluto();
        newsTest();
        System.out.println(fails == 0 ? "TODO OK" : fails + " fallas");
        System.exit(fails == 0 ? 0 : 1);
    }

    static long t(String s) throws Exception {
        java.lang.reflect.Method m = Epg.class.getDeclaredMethod("parseTime", String.class);
        m.setAccessible(true);
        return (Long) m.invoke(null, s);
    }

    static void timeTest() throws Exception {
        System.out.println("--- horarios ---");
        check(t("20261215120000 +0000") == NOON, "UTC");
        check(t("20261215090000 -0300") == NOON, "hora argentina (-0300)");
        check(t("20261215130000 +0100") == NOON, "+0100");
        check(t("20261215120000") == NOON, "sin zona = UTC");
        check(t("202612151200") == NOON, "sin segundos");
        check(t("basura") == 0 && t(null) == 0, "inválido => 0");
        check(t("20240229235959 +0000") == 1709251199000L, "año bisiesto");
    }

    static Map<String, List<Epg.Prog>> parse(String xml, List<M3u.Channel> chans, boolean gz) throws Exception {
        byte[] data = xml.getBytes(StandardCharsets.UTF_8);
        if (gz) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            GZIPOutputStream g = new GZIPOutputStream(bo);
            g.write(data);
            g.close();
            data = bo.toByteArray();
        }
        return Epg.parse(Epg.open(new ByteArrayInputStream(data)), Epg.wanted(chans), NOON - 4 * 3600000L,
                NOON + 30 * 3600000L, null);
    }

    static void parseTest() throws Exception {
        System.out.println("--- lectura de la guía ---");
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE tv SYSTEM \"xmltv.dtd\">\n"
                + "<tv generator-info-name=\"prueba\">\n"
                + "<!-- un comentario con <etiquetas> adentro -->\n"
                + "<channel id=\"Telefe.ar\"><display-name lang=\"es\">Telefe</display-name></channel>\n"
                + "<channel id=\"canal-trece-123\"><display-name>El Trece HD</display-name><icon src=\"x.png\"/></channel>\n"
                + "<channel id=\"tn.ar\"><display-name>TN Argentina</display-name></channel>\n"
                + "<channel id=\"C13.cl\"><display-name>Canal 13</display-name></channel>\n"
                + "<channel id=\"otro\"><display-name>Nadie</display-name></channel>\n"
                + "<programme start=\"20261215110000 +0000\" stop=\"20261215120000 +0000\" channel=\"Telefe.ar\"><title>Viejo</title></programme>\n"
                + "<programme start=\"20261215120000 +0000\" stop=\"20261215133000 +0000\" channel=\"Telefe.ar\">"
                + "<title lang=\"es\">Noticiero &amp; más</title><sub-title>Edición del mediodía</sub-title>"
                + "<desc>Las noticias &quot;de hoy&quot; &#233;</desc><category>News</category></programme>\n"
                + "<programme start=\"20261215073000 -0300\" stop=\"20261215083000 -0300\" channel=\"Telefe.ar\"><title>Duplicado mal ordenado</title></programme>\n"
                + "<programme start=\"20261215133000 +0000\" stop=\"20261215150000 +0000\" channel=\"Telefe.ar\"><title><![CDATA[Película <especial>]]></title></programme>\n"
                + "<programme start=\"20261215120000 +0000\" stop=\"20261215140000 +0000\" channel=\"canal-trece-123\"><title>Telenoche</title></programme>\n"
                + "<programme start=\"20261215120000 +0000\" stop=\"20261215140000 +0000\" channel=\"tn.ar\"><title>TN Central</title></programme>\n"
                + "<programme start=\"20261215120000 +0000\" stop=\"20261215140000 +0000\" channel=\"C13.cl\"><title>Teletrece</title></programme>\n"
                + "<programme start=\"20261215120000 +0000\" stop=\"20261215140000 +0000\" channel=\"otro\"><title>No va</title></programme>\n"
                + "<programme start=\"20261220120000 +0000\" stop=\"20261220140000 +0000\" channel=\"Telefe.ar\"><title>Muy lejos</title></programme>\n"
                + "</tv>\n";
        List<M3u.Channel> chans = new ArrayList<M3u.Channel>();
        chans.add(ch("Telefe (1080p)", "Telefe.ar@SD", "ar"));
        chans.add(ch("El Trece (1080p)", "ElTrece.ar@HD", "ar"));
        chans.add(ch("TN", "TodoNoticias.ar", "ar"));
        chans.add(ch("Canal 13", "Canal13.ar", "ar"));
        for (int round = 0; round < 2; round++) {
            boolean gz = round == 1;
            Map<String, List<Epg.Prog>> g = parse(xml, chans, gz);
            String tag = gz ? " (comprimida)" : "";
            List<Epg.Prog> tf = g.get(Sources.keyOf(chans.get(0)));
            check(tf != null && tf.size() == 4, "Telefe por tvg-id (sin @SD): 4 programas en la ventana" + tag);
            if (tf != null && tf.size() == 4) {
                check(tf.get(0).title.equals("Duplicado mal ordenado") && tf.get(1).title.equals("Viejo"),
                        "ordenados por hora" + tag);
                check(tf.get(2).title.equals("Noticiero & más: Edición del mediodía"), "título + subtítulo + entidades: " + tf.get(2).title);
                check(tf.get(2).desc.equals("Las noticias \"de hoy\" é"), "descripción: " + tf.get(2).desc);
                check(tf.get(3).title.equals("Película <especial>"), "CDATA: " + tf.get(3).title);
                Epg.Prog[] nn = Epg.nowNext(tf, NOON + 60000);
                check(nn[0] == tf.get(2) && nn[1] == tf.get(3), "ahora y después");
            }
            check(g.containsKey(Sources.keyOf(chans.get(1))), "El Trece por nombre ('El Trece HD' sin HD)" + tag);
            check(g.containsKey(Sources.keyOf(chans.get(2))), "TN por nombre ('TN Argentina' sin 'Argentina')" + tag);
            check(!g.containsKey(Sources.keyOf(chans.get(3))), "Canal 13 de Chile no se asigna al Canal 13 argentino" + tag);
            check(g.size() == 3, "solo los canales de la lista" + tag);
        }
        Epg.Prog[] none = Epg.nowNext(null, NOON);
        check(none[0] == null && none[1] == null, "sin guía => nada");
        List<Epg.Prog> later = new ArrayList<Epg.Prog>();
        later.add(new Epg.Prog(NOON + 3600000L, NOON + 7200000L, "Más tarde", ""));
        Epg.Prog[] nn = Epg.nowNext(later, NOON);
        check(nn[0] == null && nn[1] != null, "si no hay nada ahora, igual muestra lo que sigue");
        Map<String, List<Epg.Prog>> into = new HashMap<String, List<Epg.Prog>>();
        List<Epg.Prog> mine = new ArrayList<Epg.Prog>();
        mine.add(new Epg.Prog(NOON, NOON + 1000, "De la primera guía", ""));
        into.put(Sources.keyOf(chans.get(0)), mine);
        Epg.parse(Epg.open(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))), Epg.wanted(chans),
                NOON - 4 * 3600000L, NOON + 30 * 3600000L, into);
        check(into.get(Sources.keyOf(chans.get(0))).size() == 1, "la primera guía que trae un canal gana");
        check(into.size() == 3, "las otras guías completan los canales que faltan");
    }

    static void realPluto() throws Exception {
        String epg = System.getProperty("real.plutoepg");
        String pl = System.getProperty("real.pluto");
        if (epg == null || pl == null || !new File(epg).exists() || !new File(pl).exists()) {
            System.out.println("(sin guía real de Pluto: se saltea)");
            return;
        }
        System.out.println("--- guía real de Pluto TV ---");
        Sources.Source src = null;
        for (Sources.Source s : Sources.ALL) {
            if (s.pluto) {
                src = s;
            }
        }
        List<M3u.Channel> p = Sources.unify(Sources.parse(src,
                new String(Files.readAllBytes(new File(pl).toPath()), StandardCharsets.UTF_8)));
        long now = 1797350000000L; // dentro de las fechas de la guía bajada
        long t0 = System.currentTimeMillis();
        Map<String, List<Epg.Prog>> g = Epg.parse(Epg.open(new FileInputStream(epg)), Epg.wanted(p),
                now - 4 * 3600000L, now + 30 * 3600000L, null);
        long ms = System.currentTimeMillis() - t0;
        int withNow = 0;
        for (M3u.Channel c : p) {
            if (Epg.nowNext(g.get(Sources.keyOf(c)), now)[0] != null) {
                withNow++;
            }
        }
        System.out.println("   " + g.size() + " canales con guía, " + withNow + " con 'ahora', leída en " + ms + " ms");
        check(withNow >= p.size() * 9 / 10, "casi todos los canales de Pluto AR tienen 'ahora' (" + withNow + "/" + p.size() + ")");
        check(ms < 20000, "se lee en menos de 20 s");
    }

    static void newsTest() {
        System.out.println("--- pestaña Noticias y argentinos primero ---");
        List<M3u.Channel> all = new ArrayList<M3u.Channel>();
        all.add(new M3u.Channel("CNN en Español", "http://cnn", "", null, "News", "us", "", "", null));
        all.add(new M3u.Channel("TN", "http://tn", "", null, "", "ar", "", "", null));
        all.add(new M3u.Channel("Euronews", "http://eu", "", null, "", "fr", "", "", null));
        all.add(new M3u.Channel("C5N (1080p)", "http://c5n", "", null, "", "ar", "", "", null));
        all.add(new M3u.Channel("Telefe", "http://telefe", "", null, "General", "ar", "", "", null));
        all.add(new M3u.Channel("Canal 26", "http://c26", "", null, "", "ar", "", "", null));
        all.add(new M3u.Channel("Tntsports", "http://tnts", "", null, "Sports", "ar", "", "", null));
        all.add(new M3u.Channel("History Channel", "http://hist", "", null, "", "us", "", "", null));
        all.add(new M3u.Channel("Encuentro", "http://enc", "", null, "Documentary", "ar", "", "", null));
        all.add(new M3u.Channel("Pluto TV Cine Acción", "http://pcine", "", null, "Movies", "", "", "", null));
        all.add(new M3u.Channel("Cine.ar", "http://cinear", "", null, "", "ar", "", "", null));
        List<String> none = new ArrayList<String>();
        List<M3u.Channel> news = Tabs.build(Tabs.NEWS, all, none, none);
        StringBuilder b = new StringBuilder();
        for (M3u.Channel c : news) {
            b.append(c.name).append(',');
        }
        check(b.toString().equals("TN,C5N (1080p),Canal 26,CNN en Español,Euronews,"),
                "Noticias: argentinos primero (en su orden) y después el resto: " + b);
        List<M3u.Channel> docs = Tabs.build(Tabs.DOCS, all, none, none);
        check(docs.size() == 2 && docs.get(0).name.equals("Encuentro"), "Documentales: Encuentro (AR) antes que History");
        List<M3u.Channel> mv = Tabs.build(Tabs.MOVIES, all, none, none);
        check(mv.size() == 2 && mv.get(0).name.equals("Cine.ar"), "Películas: Cine.ar (AR) antes que Pluto");
        check(Tabs.NAMES[Tabs.NEWS].equals("Noticias") && Tabs.ORDER[2] == Tabs.NEWS, "Noticias es la 3ª pestaña");
        check(Tabs.NAMES[Tabs.FOOTBALL].equals("Fútbol") && Tabs.ORDER[1] == Tabs.FOOTBALL, "Fútbol es la 2ª pestaña");
        check(Tabs.ICONS.length == Tabs.NAMES.length && Tabs.ORDER.length == Tabs.NAMES.length, "cada pestaña con ícono y lugar");
        List<M3u.Channel> sp = new ArrayList<M3u.Channel>();
        String[] yes = {"TyC Sports", "ESPN 2", "TNT Sports (1080p)", "DeporTV", "Fox Sports 3", "Gol TV", "Fútbol Total",
            "beIN Sports", "Liga Profesional", "ESPN Premium HD", "Real Madrid TV Football"};
        String[] no = {"NBA TV", "Golf Channel", "UFC Fight Pass", "Fox Sports Racing", "Telefe", "Liga Nacional de Básquet",
            "WWE Network", "Red Bull TV", "Gol de Oro Golf"};
        for (String y : yes) {
            check(Tabs.isFootball(new M3u.Channel(y, "http://y", "", null, "Sports", "", "", "", null)), "fútbol: " + y);
        }
        for (String x : no) {
            check(!Tabs.isFootball(new M3u.Channel(x, "http://n", "", null, "Sports", "", "", "", null)), "no es fútbol: " + x);
        }
        sp.add(new M3u.Channel("ESPN 2", "http://e2", "", null, "Sports", "us", "", "", null));
        sp.add(new M3u.Channel("TyC Sports", "http://tyc", "", null, "Sports", "ar", "", "", null));
        List<M3u.Channel> ft = Tabs.build(Tabs.FOOTBALL, sp, none, none);
        check(ft.size() == 2 && ft.get(0).name.equals("TyC Sports"), "Fútbol: argentinos primero");
        check(Tabs.NAMES[Tabs.ALL].equals("Todo") && Tabs.ARGENTINA == 0, "los números de las pestañas guardadas no cambiaron");
    }
}
