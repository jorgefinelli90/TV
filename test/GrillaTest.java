import app.tvcanales.ChannelOrder;
import app.tvcanales.Grilla;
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

/** Pruebas de la grilla argentina (estilo cable) y de la pestaña "Interior y más". */
public class GrillaTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String id) {
        return new M3u.Channel(name, "http://x/" + name + "/" + id, id, null, "", "", "", "", null);
    }

    static M3u.Channel ch(String name, String id, String country) {
        return new M3u.Channel(name, "http://x/" + name + "/" + id, id, null, "", country, "", "", null);
    }

    static String names(List<M3u.Channel> l) {
        StringBuilder b = new StringBuilder();
        for (M3u.Channel c : l) {
            b.append(b.length() == 0 ? "" : ",").append(c.name);
        }
        return b.toString();
    }

    static List<M3u.Channel> tab(int t, List<M3u.Channel> all) {
        return Tabs.build(t, all, new ArrayList<String>(), new ArrayList<String>());
    }

    public static void main(String[] args) throws Exception {
        basics();
        realList();
        System.out.println(fails == 0 ? "TODO OK (grilla)" : fails + " FALLAS (grilla)");
        if (fails > 0) {
            System.exit(1);
        }
    }

    static void basics() {
        System.out.println("--- grilla argentina ---");
        // Desordenada a propósito, con canales del interior y uno de otro país
        List<M3u.Channel> in = new ArrayList<M3u.Channel>();
        in.add(ch("Canal 10 Cordoba", "Canal10Cordoba.ar@SD"));
        in.add(ch("Pakapaka (1080p)", "Pakapaka.ar@SD"));
        in.add(ch("TyC Sports (1080p)", "TyCSports.ar@SD"));
        in.add(ch("A24 (1080p)", "A24.ar@SD"));
        in.add(ch("TN (1080p)", "TN.ar@SD"));
        in.add(ch("America TV (720p)", "AmericaTV.ar@SD"));
        in.add(ch("Telefe (720p)", "Telefe.ar@SD"));
        in.add(ch("Telefe Buenos Aires (1080p)", "TelefeBuenosAires.ar@SD"));
        in.add(ch("ESPN Premium HD", "ESPNPremium.ar@HD"));
        in.add(ch("El Trece (1080p)", "ElTrece.ar@SD"));
        in.add(ch("El Trece (480p)", "ElTrece.ar@SD"));
        in.add(ch("TV Publica (1080p)", "")); // sin tvg-id ni país: se reconoce por el nombre
        in.add(ch("Canal 7 Salta (1080p)", "Canal7Salta.ar@SD"));
        in.add(ch("Radio Maria TV (1080p)", "RadioMariaTV.ar@SD"));
        in.add(ch("America TV (480p)", "AmericaTV.pe@SD")); // el América de Perú
        in.add(ch("El Nueve (1080p)", "ElNueve.ar@SD"));
        in.add(ch("Canal 26 (1080p)", "Canal26.ar@SD"));
        in.add(ch("Disney Channel Latin America Mexico (720p)", "DisneyChannelLatinAmerica.ar@Mexico"));
        in.add(ch("Disney Channel Latin America South", "DisneyChannelLatinAmerica.ar@South"));
        in.add(ch("Disney Channel Latin America (1080p)", "DisneyChannelLatinAmerica.ar@Panregional"));
        in.add(ch("Space Brazil (720p)", "Space.ar@Brazil"));
        in.add(ch("Space (1080p)", "Space.ar@Panregional"));
        in.add(ch("Encuentro (720p)", "Encuentro.ar@SD"));
        in.add(ch("Quiero Musica en mi Idioma (1080p)", "QuieroMusicaenmiIdioma.ar@SD"));
        in.add(ch("Ciudad Magazine", "", "ar"));
        in.add(ch("Telefe Internacional (1080p)", "TelefeInternacional.ar@SD"));

        // Como en la app: primero el orden de siempre, después se juntan los repetidos
        List<M3u.Channel> all = Sources.unify(ChannelOrder.arrange(in).channels);
        List<M3u.Channel> ar = tab(Tabs.ARGENTINA, all);
        check(names(ar).startsWith("El Trece (1080p),ESPN Premium HD,Telefe Buenos Aires (1080p),"),
                "arranque sin cambios: El Trece 1080p, ESPN Premium y Telefe Buenos Aires (" + names(ar) + ")");
        check(names(ar).equals("El Trece (1080p),ESPN Premium HD,Telefe Buenos Aires (1080p),"
                + "Telefe (720p),America TV (720p),El Nueve (1080p),TV Publica (1080p),"
                + "TN (1080p),A24 (1080p),Canal 26 (1080p),"
                + "TyC Sports (1080p),"
                + "Space (1080p),"
                + "Ciudad Magazine,"
                + "Encuentro (720p),"
                + "Pakapaka (1080p),Disney Channel Latin America South,"
                + "Quiero Musica en mi Idioma (1080p)"),
                "Argentina: aire, noticias, deportes, películas, interés general, cultura, infantiles y música, "
                        + "los más vistos primero (" + names(ar) + ")");
        check(ar.get(0).alts.size() == 1, "El Trece de 480p queda como señal de respaldo del de 1080p");

        List<M3u.Channel> inte = tab(Tabs.INTERIOR, all);
        check(names(inte).equals("Canal 10 Cordoba,Canal 7 Salta (1080p),Radio Maria TV (1080p),"
                        + "Disney Channel Latin America Mexico (720p),Disney Channel Latin America (1080p),"
                        + "Space Brazil (720p),Telefe Internacional (1080p)"),
                "Interior y más: el interior, radios, religiosos y las otras versiones, en el orden de la lista ("
                        + names(inte) + ")");
        Set<M3u.Channel> both = new HashSet<M3u.Channel>(ar);
        both.retainAll(inte);
        check(both.isEmpty(), "ningún canal está en las dos pestañas");
        int arCount = 0;
        for (M3u.Channel c : all) {
            if (c.country.equals("ar")) {
                arCount++;
            }
        }
        check(ar.size() + inte.size() == arCount + 1, "todos los argentinos están en una de las dos (más TV Pública sin país)");
        boolean peru = false;
        for (M3u.Channel c : ar) {
            peru |= c.id.endsWith(".pe@SD");
        }
        check(!peru, "el América de Perú no entra en la grilla argentina");

        // Secciones para la ficha
        check("Aire".equals(Grilla.sectionOf(ch("Telefe (720p)", "Telefe.ar@SD"))), "Telefe: Aire");
        check("Aire".equals(Grilla.sectionOf(ch("El Trece (1080p)", "ElTrece.ar@SD"))), "El Trece (arranque): Aire");
        check("Deportes".equals(Grilla.sectionOf(ch("ESPN Premium", "ESPNPremium.ar@SD"))), "ESPN Premium (arranque): Deportes");
        check("Noticias".equals(Grilla.sectionOf(ch("C5N", "", "ar"))), "C5N por el nombre: Noticias");
        check(Grilla.sectionOf(ch("Canal 10 Cordoba", "Canal10Cordoba.ar@SD")) == null, "Canal 10 Córdoba: fuera de la grilla");
        check(Grilla.sectionOf(ch("C5N", "", "uy")) == null, "un C5N de otro país no es el de la grilla");

        // Noticias y Fútbol siguen con los argentinos primero, ahora en el orden de la grilla
        List<M3u.Channel> news = new ArrayList<M3u.Channel>();
        news.add(new M3u.Channel("CNN en Español", "http://cnn", "", null, "News", "us", "", "", null));
        news.add(new M3u.Channel("Canal TDC", "http://tdc", "CanalTDC.ar@SD", null, "News", "ar", "", "", null));
        news.add(new M3u.Channel("Canal 26", "http://c26", "Canal26.ar@SD", null, "News", "ar", "", "", null));
        news.add(new M3u.Channel("A24", "http://a24", "A24.ar@SD", null, "News", "ar", "", "", null));
        news.add(new M3u.Channel("TN", "http://tn", "TN.ar@SD", null, "News", "ar", "", "", null));
        check(names(tab(Tabs.NEWS, news)).equals("TN,A24,Canal 26,Canal TDC,CNN en Español"),
                "Noticias: argentinos primero por rating, después los del interior y al final el resto ("
                        + names(tab(Tabs.NEWS, news)) + ")");
        List<M3u.Channel> sp = new ArrayList<M3u.Channel>();
        sp.add(new M3u.Channel("ESPN 2", "http://e2", "", null, "Sports", "us", "", "", null));
        sp.add(new M3u.Channel("DeporTV", "http://dtv", "DeporTV.ar@SD", null, "Sports", "ar", "", "", null));
        sp.add(new M3u.Channel("TyC Sports", "http://tyc", "TyCSports.ar@SD", null, "Sports", "ar", "", "", null));
        check(names(tab(Tabs.FOOTBALL, sp)).equals("TyC Sports,DeporTV,ESPN 2"),
                "Fútbol: TyC antes que DeporTV y los de afuera al final (" + names(tab(Tabs.FOOTBALL, sp)) + ")");

        // Pestañas
        check(Tabs.INTERIOR == 8 && Tabs.NAMES[Tabs.INTERIOR].equals("Interior y más"), "pestaña nueva con número nuevo (8)");
        check(Tabs.ORDER[Tabs.ORDER.length - 1] == Tabs.INTERIOR, "Interior y más va al final de las pestañas");
        check(Tabs.ARGENTINA == 0 && Tabs.ALL == 5 && Tabs.FOOTBALL == 7, "los números de las pestañas guardadas no cambiaron");
        check(tab(Tabs.ARGENTINA, new ArrayList<M3u.Channel>()).isEmpty()
                && tab(Tabs.INTERIOR, new ArrayList<M3u.Channel>()).isEmpty(), "lista vacía: pestañas vacías");

        // "Todo" no cambia: sigue el orden de siempre
        List<M3u.Channel> todo = tab(Tabs.ALL, all);
        check(todo.size() == all.size() && todo.get(0).name.equals("El Trece (1080p)")
                && todo.get(1).name.equals("ESPN Premium HD") && todo.get(2).name.equals("Telefe Buenos Aires (1080p)"),
                "Todo: mismo orden de inicio y los mismos canales");
    }

    /** Con la lista real de iptv-org (REAL_AR=ar.m3u): cuánto queda en la grilla y cuánto va al interior. */
    static void realList() throws Exception {
        String ar = System.getProperty("real.ar");
        if (ar == null || !new File(ar).exists()) {
            System.out.println("(sin lista argentina real: se saltea)");
            return;
        }
        System.out.println("--- grilla con la lista real ---");
        Sources.Source src = null;
        for (Sources.Source s : Sources.ALL) {
            if (s.id.equals("iptvorg_ar")) {
                src = s;
            }
        }
        List<M3u.Channel> l = Sources.parse(src, new String(Files.readAllBytes(new File(ar).toPath()), StandardCharsets.UTF_8));
        List<M3u.Channel> all = Sources.unify(ChannelOrder.arrange(l).channels);
        List<M3u.Channel> grid = tab(Tabs.ARGENTINA, all);
        List<M3u.Channel> inte = tab(Tabs.INTERIOR, all);
        System.out.println("   grilla: " + grid.size() + " canales · interior y más: " + inte.size());
        String last = null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < grid.size(); i++) {
            String s = Grilla.sectionOf(grid.get(i));
            if (i >= 3 && s != null && !s.equals(last)) {
                b.append("\n   [").append(s).append("] ");
                last = s;
            } else if (i == 0) {
                b.append("   [Arranque] ");
            }
            b.append(i + 1).append(' ').append(grid.get(i).name).append(" · ");
        }
        System.out.println(b);
        String[] must = {"El Trece", "ESPN Premium", "Telefe Buenos Aires", "Telefe", "America TV", "El Nueve", "TV Publica",
            "TN", "A24", "Canal 26", "TyC Sports", "DeporTV", "Encuentro", "Pakapaka"};
        Set<String> keys = new HashSet<String>();
        for (M3u.Channel c : grid) {
            keys.add(Sources.nameKey(c.name));
        }
        for (String m : must) {
            check(keys.contains(Sources.nameKey(m)), "real: " + m + " está en la grilla");
        }
        check(grid.get(0).name.startsWith("El Trece") && grid.get(1).name.startsWith("ESPN Premium")
                && grid.get(2).name.startsWith("Telefe Buenos Aires"), "real: arranque sin cambios");
        check(grid.size() < 80 && inte.size() > grid.size(), "real: la grilla es corta y el interior queda aparte");
    }
}
