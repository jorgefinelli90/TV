import app.tvcanales.Documentales;
import app.tvcanales.M3u;
import app.tvcanales.Sources;
import app.tvcanales.Tabs;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Pruebas de los 22 canales de Documentales: qué marca es cada uno, cuáles se destacan y en qué orden. */
public class DocumentalesTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String url, String country, String cats) {
        return new M3u.Channel(name, url, "", null, cats, country, "", "", null);
    }

    static Sources.Source src(String id) {
        for (Sources.Source s : Sources.ALL) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        throw new IllegalStateException(id);
    }

    static String names(List<M3u.Channel> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            b.append(i == 0 ? "" : ", ").append(l.get(i).name);
        }
        return b.toString();
    }

    static final String FOOD = "https://streaming.aurora.enhanced.live/live/mpc/abc=/out/v1/IT_SIMULCAST/FOODNETWORK/CMAF/index.m3u8";
    static final String HGTV = "https://streaming.aurora.enhanced.live/live/mpc/abc=/out/v1/IT_SIMULCAST/HGTV/CMAF/index.m3u8";
    static final String DISC_IT = "https://streaming.aurora.enhanced.live/live/mpc/abc=/out/v1/IT_SIMULCAST/DISCOVERYCHANNEL/CMAF/index.m3u8";
    static final String NATGEO_AD = "https://admdn2.cdn.mangomolo.com/nagtv/smil:nagtv.stream.smil/playlist.m3u8";

    public static void main(String[] args) throws Exception {
        check(Documentales.BRANDS.length == 22, "son 22 marcas");
        check(Documentales.BRANDS[0].equals("Discovery Channel") && Documentales.BRANDS[21].equals("Liv"),
                "en el orden de Shorsh: arranca en Discovery Channel y termina en Liv");

        // reconocer la marca por el nombre
        check(Documentales.brandOf("Discovery Channel HD") == 0, "Discovery Channel HD es Discovery Channel");
        check(Documentales.brandOf("NatGeo Wild") == 16, "NatGeo Wild no se confunde con National Geographic");
        check(Documentales.brandOf("Nat Geo Kids") == 17, "Nat Geo Kids");
        check(Documentales.brandOf("National Geographic Abu Dhabi") == 15, "National Geographic Abu Dhabi es NatGeo");
        check(Documentales.brandOf("Discovery Kids") == 12, "Discovery Kids no es Discovery Channel");
        check(Documentales.brandOf("Discovery Home & Health") == 6, "Discovery Home & Health");
        check(Documentales.brandOf("Investigation Discovery") == 4, "Investigation Discovery");
        check(Documentales.brandOf("History 2") == 14 && Documentales.brandOf("H2") == 14, "History 2 y H2");
        check(Documentales.brandOf("History Channel") == 13, "History Channel");
        check(Documentales.brandOf("HGTV – Home & Garden Tv") == 7, "HGTV de Italia es HGTV");
        check(Documentales.brandOf("Food Network") == 8, "Food Network");
        check(Documentales.brandOf("People+Arts") == 20, "People+Arts");
        check(Documentales.brandOf("Liv") == 21 && Documentales.brandOf("Live TV") == -1, "Liv sí, Live TV no");
        check(Documentales.brandOf("Pluto TV Historia") == -1, "Pluto TV Historia no es History Channel");
        check(Documentales.brandOf("Telefe") == -1 && Documentales.brandOf("") == -1, "otros canales: ninguna marca");

        // solo se destacan las señales oficiales y gratis
        check(Documentales.rank(ch("Food Network", FOOD, "it", "")) == 8, "Food Network de Warner en Italia: se destaca");
        check(Documentales.rank(ch("HGTV – Home & Garden Tv", HGTV, "it", "")) == 7, "HGTV de Warner en Italia: se destaca");
        check(Documentales.rank(ch("National Geographic Abu Dhabi", NATGEO_AD, "ae", "")) == 15,
                "NatGeo de Abu Dhabi Media: se destaca");
        check(Documentales.rank(ch("Discovery Channel", DISC_IT, "it", "")) == -1,
                "Discovery Channel de Italia es de pago: no se destaca");
        check(Documentales.rank(ch("Discovery Channel", "http://45.184.109.10:8000/play/a01/index.m3u8", "ar", "")) == -1,
                "copia con IP suelta: no se destaca");
        check(Documentales.rank(ch("Food Network", "http://cable.example/food.m3u8", "mx", "")) == -1,
                "Food Network de otro lado: no se destaca");
        check(Documentales.rank(ch("Food Network", HGTV, "it", "")) == -1, "la dirección tiene que ser de la misma marca");
        List<M3u.Channel> alts = new ArrayList<M3u.Channel>();
        alts.add(ch("HGTV", HGTV, "it", ""));
        M3u.Channel withAlt = new M3u.Channel("HGTV", "http://otro/hgtv.m3u8", "", null, "", "it", "", "", alts);
        check(Documentales.rank(withAlt) == 7, "si la oficial está de repuesto, también cuenta");

        // la pestaña: argentinos primero, después las marcas en el orden de Shorsh, después el resto
        List<M3u.Channel> all = new ArrayList<M3u.Channel>();
        all.add(ch("Pluto TV Naturaleza", "http://pluto/nat", "ar", "Nature"));
        all.add(ch("National Geographic Abu Dhabi", NATGEO_AD, "ae", ""));
        all.add(ch("Encuentro", "http://encuentro", "ar", "Documentary"));
        all.add(ch("Food Network", FOOD, "it", ""));
        all.add(ch("Discovery Channel", DISC_IT, "it", ""));
        all.add(ch("HGTV – Home & Garden Tv", HGTV, "it", ""));
        all.add(ch("Telefe", "http://telefe", "ar", "General"));
        List<M3u.Channel> docs = Tabs.build(Tabs.DOCS, all, new ArrayList<String>(), new ArrayList<String>());
        String got = names(docs);
        check(got.startsWith("Pluto TV Naturaleza, Encuentro") || got.startsWith("Encuentro, Pluto TV Naturaleza"),
                "los argentinos siguen primero: " + got);
        check(got.contains("HGTV – Home & Garden Tv, Food Network, National Geographic Abu Dhabi, Discovery Channel"),
                "después HGTV, Food Network y NatGeo (orden de Shorsh); el Discovery de pago queda con el resto: " + got);
        check(!got.contains("Telefe"), "Telefe no es documental");
        check(docs.size() == 6, "nada repetido: " + docs.size());

        List<String> miss = Documentales.missing(all);
        check(miss.size() == 19 && !miss.contains("HGTV") && !miss.contains("Food Network")
                && !miss.contains("National Geographic (NatGeo)") && miss.contains("Discovery Channel"),
                "faltan 19 de las 22: " + miss);

        // con las listas de verdad (si se pasan)
        String ftv = System.getProperty("real.freetv");
        if (ftv != null && ftv.length() > 0 && new File(ftv).exists()) {
            List<M3u.Channel> f = Sources.parse(src("freetv"),
                    new String(Files.readAllBytes(new File(ftv).toPath()), StandardCharsets.UTF_8));
            List<M3u.Channel> top = Documentales.featured(f);
            System.out.println("       destacados en Free-TV: " + names(top));
            System.out.println("       sin señal oficial y gratis: " + Documentales.missing(f));
            check(top.size() >= 1, "Free-TV de verdad: al menos un destacado");
            for (int i = 0; i < top.size(); i++) {
                check(Documentales.rank(top.get(i)) >= 0, "destacado oficial: " + top.get(i).name + " " + top.get(i).url);
            }
        }
        String pl = System.getProperty("real.pluto");
        if (pl != null && pl.length() > 0 && new File(pl).exists()) {
            List<M3u.Channel> p = Sources.parse(src("pluto_ar"),
                    new String(Files.readAllBytes(new File(pl).toPath()), StandardCharsets.UTF_8));
            check(Documentales.featured(p).isEmpty(), "Pluto TV Argentina no tiene ninguna de las 22");
        }

        if (fails > 0) {
            System.out.println(fails + " FALLAS");
            System.exit(1);
        }
        System.out.println("TODO OK (documentales)");
    }
}
