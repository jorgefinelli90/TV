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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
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
        sourcesTest();
        variantsTest();
        realPluto();
        realArgentina();
        newsTest();
        upcomingTest();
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

    static void sourcesTest() {
        System.out.println("--- guías que se bajan ---");
        Set<String> ids = new HashSet<String>();
        int iptv = -1;
        int share = -1;
        boolean https = true;
        for (int i = 0; i < Epg.SOURCES.length; i++) {
            String[] s = Epg.SOURCES[i];
            ids.add(s[0]);
            https &= s[2].startsWith("https://");
            if (s[0].equals("ar_iptv")) {
                iptv = i;
            }
            if (s[0].equals("ar")) {
                share = i;
            }
        }
        check(ids.size() == Epg.SOURCES.length, "ids distintos (cada guía en su archivo)");
        check(https, "todas por https");
        check(iptv >= 0 && Epg.SOURCES[iptv][2].contains("epg-argentina"), "está la guía argentina con ids de iptv-org");
        check(share >= 0 && Epg.SOURCES[share][2].contains("epgshare01"), "epgshare01 sigue (mismo id: no se vuelve a bajar de cero)");
        check(iptv < share, "la guía con ids de iptv-org se lee antes que epgshare01 (la primera gana)");
        check(Epg.SOURCES[0][0].equals("pluto"), "Pluto sigue primera");
    }

    static String prog(String ch, String start, String stop, String title) {
        return "<programme start=\"" + start + " +0000\" stop=\"" + stop + " +0000\" channel=\"" + ch + "\"><title>"
                + title + "</title></programme>\n";
    }

    static int sameStart(List<Epg.Prog> l) {
        int d = 0;
        for (int i = 1; l != null && i < l.size(); i++) {
            if (l.get(i).start == l.get(i - 1).start) {
                d++;
            }
        }
        return d;
    }

    /** Guías con los ids de iptv-org: varias variantes del mismo canal (@SD, @HD, @South…). */
    static void variantsTest() throws Exception {
        System.out.println("--- variantes del mismo canal (ids de iptv-org) ---");
        String a = "20261215120000";
        String b = "20261215130000";
        String c = "20261215140000";
        StringBuilder x = new StringBuilder("<tv>\n");
        String[] dis = {"DisneyChannelLatinAmerica.ar@Panregional", "DisneyChannelLatinAmerica.ar@PanregionalHD",
            "DisneyChannelLatinAmerica.ar@South"};
        for (String d : dis) {
            x.append("<channel id=\"").append(d).append("\"><display-name>Disney Channel Latin America</display-name></channel>\n");
        }
        x.append("<channel id=\"ElTrece.ar@HD\"><display-name>El Trece HD</display-name></channel>\n");
        x.append("<channel id=\"ElTrece.ar@SD\"><display-name>El Trece (1080p)</display-name></channel>\n");
        x.append("<channel id=\"tn-123\"><display-name>TN</display-name></channel>\n");
        x.append("<channel id=\"TN.ar@SD\"><display-name>TN (1080p)</display-name></channel>\n");
        x.append("<channel id=\"TelevisionPublica.ar@SD\"><display-name>Television Publica (1080p)</display-name></channel>\n");
        x.append("<channel id=\"Telefe.ar@SD\"><display-name>Telefe (1080p)</display-name></channel>\n");
        x.append("<channel id=\"TelefeBuenosAires.ar@SD\"><display-name>Telefe Buenos Aires (1080p)</display-name></channel>\n");
        for (String d : dis) {
            x.append(prog(d, a, b, "Phineas y Ferb")).append(prog(d, b, c, "Bluey"));
        }
        // primero aparece la variante que no es la de la lista, después la exacta
        x.append(prog("ElTrece.ar@HD", a, b, "De otra variante"));
        x.append(prog("ElTrece.ar@SD", a, b, "Puro show")).append(prog("ElTrece.ar@SD", b, c, "Telenoche"));
        // primero el mismo canal por nombre, después por id
        x.append(prog("tn-123", a, b, "Por nombre"));
        x.append(prog("TN.ar@SD", a, b, "TN central"));
        x.append(prog("TelevisionPublica.ar@SD", a, b, "Visión 7"));
        x.append(prog("Telefe.ar@SD", a, b, "Telefe noticias"));
        x.append(prog("TelefeBuenosAires.ar@SD", a, b, "Telefe noticias BA"));
        x.append("</tv>\n");

        List<M3u.Channel> chans = new ArrayList<M3u.Channel>();
        M3u.Channel disPan = ch("Disney Channel Latin America (1080p)", "DisneyChannelLatinAmerica.ar@Panregional", "");
        M3u.Channel disSouth = ch("Disney Channel Latin America South", "DisneyChannelLatinAmerica.ar@South", "");
        M3u.Channel trece = ch("El Trece (1080p)", "ElTrece.ar@SD", "");
        M3u.Channel tn = ch("TN (1080p)", "TN.ar@SD", "");
        M3u.Channel publica = ch("TV Publica (1080p)", "", ""); // así viene en la lista de iptv-org: sin id ni país
        M3u.Channel fueguina = ch("TV Publica Fueguina (1080p)", "TVPublicaFueguina.ar@SD", "");
        M3u.Channel telefe = ch("Telefe (720p)", "Telefe.ar@SD", "");
        M3u.Channel telefeBa = ch("Telefe Buenos Aires (1080p)", "TelefeBuenosAires.ar@SD", "");
        Collections.addAll(chans, disPan, disSouth, trece, tn, publica, fueguina, telefe, telefeBa);
        Map<String, List<Epg.Prog>> g = parse(x.toString(), chans, true);

        List<Epg.Prog> dp = g.get(Sources.keyOf(disPan));
        check(dp != null && dp.size() == 2 && sameStart(dp) == 0,
                "Disney: el mismo programa en 3 variantes no se repite (" + (dp == null ? 0 : dp.size()) + " programas)");
        List<Epg.Prog> ds = g.get(Sources.keyOf(disSouth));
        check(ds != null && ds.size() == 2, "Disney South toma su propia variante");
        List<Epg.Prog> tr = g.get(Sources.keyOf(trece));
        check(tr != null && tr.size() == 2 && tr.get(0).title.equals("Puro show"),
                "El Trece: gana la variante exacta (@SD) aunque aparezca después");
        List<Epg.Prog> t = g.get(Sources.keyOf(tn));
        check(t != null && t.size() == 1 && t.get(0).title.equals("TN central"), "TN: el id gana al nombre");
        List<Epg.Prog> tp = g.get(Sources.keyOf(publica));
        check(tp != null && tp.size() == 1, "\"Televisión Pública\" de la guía = \"TV Publica\" de la lista (sin id ni país)");
        check(!g.containsKey(Sources.keyOf(fueguina)), "TV Pública Fueguina no se lleva la guía de la TV Pública");
        List<Epg.Prog> tf = g.get(Sources.keyOf(telefe));
        List<Epg.Prog> tb = g.get(Sources.keyOf(telefeBa));
        check(tf != null && tf.size() == 1 && tf.get(0).title.equals("Telefe noticias")
                && tb != null && tb.size() == 1 && tb.get(0).title.equals("Telefe noticias BA"),
                "Telefe y Telefe Buenos Aires, cada uno con la suya");
        check(Epg.looseName("Televisión Pública Argentina").equals(Epg.looseName("TV Publica (1080p)")),
                "Televisión = TV en los nombres");
    }

    /** "Ahora" para las pruebas con datos reales: la mitad de lo que trae la guía, así andan con un archivo de otro día. */
    static long middleOf(Map<String, List<Epg.Prog>> all) {
        List<Long> starts = new ArrayList<Long>();
        for (List<Epg.Prog> ps : all.values()) {
            for (Epg.Prog p : ps) {
                starts.add(p.start);
            }
        }
        Collections.sort(starts);
        return starts.isEmpty() ? System.currentTimeMillis() : starts.get(starts.size() / 2);
    }

    /** Con datos reales: REAL_AR=ar.m3u de iptv-org y REAL_AREPG=una guía argentina (de cualquiera de las fuentes). */
    static void realArgentina() throws Exception {
        String epg = System.getProperty("real.arepg");
        String ar = System.getProperty("real.ar");
        if (epg == null || ar == null || !new File(epg).exists() || !new File(ar).exists()) {
            System.out.println("(sin guía argentina real: se saltea)");
            return;
        }
        System.out.println("--- guía argentina real ---");
        Sources.Source src = null;
        for (Sources.Source s : Sources.ALL) {
            if (s.id.equals("iptvorg_ar")) {
                src = s;
            }
        }
        List<M3u.Channel> l = Sources.unify(Sources.parse(src,
                new String(Files.readAllBytes(new File(ar).toPath()), StandardCharsets.UTF_8)));
        Epg.Wanted w = Epg.wanted(l);
        long now = middleOf(Epg.parse(Epg.open(new FileInputStream(epg)), w, 0, Long.MAX_VALUE, null));
        long t0 = System.currentTimeMillis();
        Map<String, List<Epg.Prog>> g = Epg.parse(Epg.open(new FileInputStream(epg)), w, now - 4 * 3600000L,
                now + 30 * 3600000L, null);
        long ms = System.currentTimeMillis() - t0;
        int withNow = 0;
        int dups = 0;
        for (M3u.Channel c : l) {
            if (Epg.nowNext(g.get(Sources.keyOf(c)), now)[0] != null) {
                withNow++;
            }
            dups += sameStart(g.get(Sources.keyOf(c)));
        }
        System.out.println("   " + l.size() + " canales argentinos en la lista, " + g.size() + " con guía, " + withNow
                + " con 'ahora'; leída en " + ms + " ms");
        String[] main = {"Telefe", "El Trece", "TN", "America TV", "TV Publica", "A24", "Canal 26", "El Nueve", "C5N", "LN+",
            "Cronica TV", "NET TV", "Encuentro", "DeporTV", "TyC Sports", "Pakapaka"};
        StringBuilder yes = new StringBuilder();
        StringBuilder no = new StringBuilder();
        StringBuilder absent = new StringBuilder();
        for (String n : main) {
            String k = Epg.looseName(n);
            M3u.Channel found = null;
            for (M3u.Channel c : l) {
                if (Epg.looseName(c.name).equals(k)) {
                    found = c;
                    break;
                }
            }
            StringBuilder to = found == null ? absent
                    : Epg.nowNext(g.get(Sources.keyOf(found)), now)[0] != null ? yes : no;
            to.append(to.length() > 0 ? ", " : "").append(n);
        }
        System.out.println("   con 'ahora': " + yes);
        System.out.println("   sin guía:    " + no);
        System.out.println("   no están en la lista: " + absent);
        check(dups == 0, "ningún programa repetido (" + dups + ")");
        check(ms < 20000, "se lee en menos de 20 s");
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
        long now = middleOf(Epg.parse(Epg.open(new FileInputStream(epg)), Epg.wanted(p), 0, Long.MAX_VALUE, null));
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
        check(Tabs.NAMES[Tabs.NEWS].equals("Noticias") && Tabs.ORDER[3] == Tabs.NEWS, "Noticias es la 4ª pestaña");
        check(Tabs.NAMES[Tabs.FOOTBALL].equals("Fútbol") && Tabs.ORDER[2] == Tabs.FOOTBALL, "Fútbol es la 3ª pestaña");
        check(Tabs.ORDER[0] == Tabs.FAVORITES && Tabs.ORDER[1] == Tabs.ARGENTINA, "Favoritos es la 1ª pestaña y Argentina la 2ª");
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

    /** Lo que muestra la hoja de programación: lo de ahora y lo que sigue, sin lo que terminó, hasta un máximo. */
    static void upcomingTest() {
        long h = 3600000L;
        List<Epg.Prog> l = new java.util.ArrayList<Epg.Prog>();
        for (int i = 0; i < 15; i++) {
            l.add(new Epg.Prog(NOON + (i - 3) * h, NOON + (i - 2) * h, "P" + i, ""));
        }
        List<Epg.Prog> u = Epg.upcoming(l, NOON + h / 2, 10);
        check(u.size() == 10, "próximos: corta en el máximo (" + u.size() + ")");
        check(u.get(0).title.equals("P3"), "próximos: empieza por lo que está en el aire (" + u.get(0).title + ")");
        check(u.get(1).title.equals("P4"), "próximos: después sigue en orden");
        List<Epg.Prog> edge = Epg.upcoming(l, NOON + h, 10);
        check(edge.get(0).title.equals("P4"), "próximos: lo que termina justo ahora ya no aparece");
        check(Epg.upcoming(l, NOON + 20 * h, 10).isEmpty(), "próximos: si ya terminó todo, nada");
        check(Epg.upcoming(null, NOON, 10).isEmpty(), "próximos: canal sin guía, lista vacía (no null)");
    }
}
