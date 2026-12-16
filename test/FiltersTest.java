import app.tvcanales.Filters;
import app.tvcanales.M3u;

import java.util.ArrayList;
import java.util.List;

/** Pruebas de las opciones de los filtros de la guía (país y categoría). */
public class FiltersTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String country, String cats) {
        return new M3u.Channel(name, "http://x/" + name, "", null, cats, country);
    }

    static String codes(List<Filters.Option> l) {
        StringBuilder b = new StringBuilder();
        for (Filters.Option o : l) {
            b.append(b.length() == 0 ? "" : ",").append(o.code).append('=').append(o.count);
        }
        return b.toString();
    }

    public static void main(String[] args) {
        List<M3u.Channel> l = new ArrayList<M3u.Channel>();
        l.add(ch("A", "es", "News"));
        l.add(ch("B", "ar", "News;Sports"));
        l.add(ch("C", "", ""));
        l.add(ch("D", "uy", "undefined"));
        l.add(ch("E", "ar", "Movies"));
        l.add(ch("F", "br", " Sports ; ;News"));

        List<Filters.Option> cs = Filters.countries(l);
        check(cs.size() == 5, "países: uno por código, incluido el vacío (" + codes(cs) + ")");
        check(cs.get(0).code.equals("ar") && cs.get(0).count == 2, "países: Argentina primero, con 2 canales");
        check(cs.get(cs.size() - 1).code.equals(""), "países: \"sin país\" al final");
        check(codes(cs).equals("ar=2,br=1,es=1,uy=1,=1"), "países: el resto por nombre en español (" + codes(cs) + ")");

        List<Filters.Option> cats = Filters.categories(l);
        check(cats.get(cats.size() - 1).code.equals("") && cats.get(cats.size() - 1).count == 2,
                "categorías: vacía y \"undefined\" cuentan como \"sin categoría\", al final");
        int news = -1;
        int sports = -1;
        for (Filters.Option o : cats) {
            if (o.code.equals("News")) {
                news = o.count;
            }
            if (o.code.equals("Sports")) {
                sports = o.count;
            }
        }
        check(news == 3, "categorías: un canal con varias suma en cada una (News=" + news + ")");
        check(sports == 2, "categorías: se recortan los espacios y se saltean las vacías (Sports=" + sports + ")");
        check(cats.size() == 4, "categorías: News, Sports, Movies y sin categoría (" + codes(cats) + ")");

        check(Filters.countries(new ArrayList<M3u.Channel>()).isEmpty(), "lista vacía: sin opciones de país");
        check(Filters.categories(new ArrayList<M3u.Channel>()).isEmpty(), "lista vacía: sin opciones de categoría");

        System.out.println(fails == 0 ? "TODO OK (filtros)" : fails + " FALLAS (filtros)");
        if (fails > 0) {
            System.exit(1);
        }
    }
}
