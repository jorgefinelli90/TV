import app.tvcanales.HomeRow;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pruebas de la fila "Favoritos" del inicio de Android TV (qué canales van y qué se cambia). */
public class HomeRowTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static HomeRow.Item it(String key, String title) {
        return new HomeRow.Item(key, title, "https://logo/" + title + ".png");
    }

    static String keys(List<HomeRow.Item> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            b.append(i == 0 ? "" : ",").append(l.get(i).key);
        }
        return b.toString();
    }

    public static void main(String[] args) {
        Map<String, HomeRow.Item> found = new HashMap<String, HomeRow.Item>();
        found.put("telefe|ar", it("telefe|ar", "Telefe"));
        found.put("tn|ar", it("tn|ar", "TN"));
        found.put("espn|ar", it("espn|ar", "ESPN Premium"));

        List<HomeRow.Item> w = HomeRow.wanted(Arrays.asList("tn|ar", "telefe|ar", "espn|ar"), found, null);
        check(keys(w).equals("tn|ar,telefe|ar,espn|ar"), "en el orden de los favoritos: " + keys(w));

        List<HomeRow.Item> cache = new ArrayList<HomeRow.Item>();
        cache.add(it("luzu|ar", "Luzu TV"));
        w = HomeRow.wanted(Arrays.asList("luzu|ar", "tn|ar", "nada|ar"), found, cache);
        check(keys(w).equals("luzu|ar,tn|ar"),
                "un favorito que todavía no cargó sale de lo guardado; uno que no está en ningún lado no va: " + keys(w));
        w = HomeRow.wanted(Arrays.asList("tn|ar", "tn|ar", "", "telefe|ar"), found, null);
        check(keys(w).equals("tn|ar,telefe|ar"), "sin repetidos ni vacíos");

        List<String> many = new ArrayList<String>();
        Map<String, HomeRow.Item> lots = new HashMap<String, HomeRow.Item>();
        for (int i = 0; i < 30; i++) {
            many.add("c" + i);
            lots.put("c" + i, it("c" + i, "Canal " + i));
        }
        check(HomeRow.wanted(many, lots, null).size() == HomeRow.MAX, "como mucho " + HomeRow.MAX + " canales");

        // qué se cambia en la fila que ya está
        Map<String, Long> existing = new HashMap<String, Long>();
        existing.put("telefe|ar", 11L);
        existing.put("viejo|ar", 12L);
        existing.put("otro|ar", 7L);
        List<HomeRow.Item> want = HomeRow.wanted(Arrays.asList("tn|ar", "telefe|ar"), found, null);
        HomeRow.Plan p = HomeRow.plan(want, existing);
        check(p.put.size() == 2 && p.put.get(0).id == -1 && p.put.get(0).item.key.equals("tn|ar"), "TN es nuevo: se agrega");
        check(p.put.get(1).id == 11L, "Telefe ya estaba: se actualiza el mismo");
        check(p.put.get(0).weight > p.put.get(1).weight, "el primer favorito pesa más (va a la izquierda)");
        check(p.remove.equals(Arrays.asList(7L, 12L)), "los que ya no son favoritos se borran: " + p.remove);
        HomeRow.Plan empty = HomeRow.plan(new ArrayList<HomeRow.Item>(), existing);
        check(empty.put.isEmpty() && empty.remove.size() == 3, "sin favoritos: la fila queda vacía");

        // no tocar la fila si no cambió nada
        List<HomeRow.Item> a = HomeRow.wanted(Arrays.asList("tn|ar", "telefe|ar"), found, null);
        List<HomeRow.Item> b = HomeRow.wanted(Arrays.asList("tn|ar", "telefe|ar"), found, null);
        check(HomeRow.same(a, b), "igual: no se toca");
        check(!HomeRow.same(a, HomeRow.wanted(Arrays.asList("telefe|ar", "tn|ar"), found, null)), "otro orden: se actualiza");
        check(!HomeRow.same(a, null), "nunca se mandó: se manda");

        // guardar y leer
        List<HomeRow.Item> raro = new ArrayList<HomeRow.Item>();
        raro.add(new HomeRow.Item("a|ar", "Canal\tcon tab", ""));
        raro.add(it("tn|ar", "TN"));
        List<HomeRow.Item> back = HomeRow.decode(HomeRow.encode(raro));
        check(back.size() == 2 && back.get(0).title.equals("Canal con tab") && back.get(1).logo.equals("https://logo/TN.png"),
                "guardar y leer da lo mismo (sin tabulaciones en el nombre)");
        check(HomeRow.decode(null).isEmpty() && HomeRow.decode("basura").isEmpty(), "datos rotos: fila vacía");

        check(HomeRow.poster(it("tn|ar", "TN"), "icon").equals("https://logo/TN.png"), "con logo: el logo");
        check(HomeRow.poster(new HomeRow.Item("x", "X", ""), "icon").equals("icon"), "sin logo: el ícono de la app");
        check(HomeRow.poster(new HomeRow.Item("x", "X", "file:///sdcard/x.png"), "icon").equals("icon"),
                "un logo que no es web: el ícono de la app");

        if (fails > 0) {
            System.out.println(fails + " FALLAS");
            System.exit(1);
        }
        System.out.println("TODO OK (fila de inicio)");
    }
}
