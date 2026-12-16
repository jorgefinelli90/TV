import app.tvcanales.Tabs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Pruebas de acomodar las pestañas y los favoritos (mantener apretado y arrastrar). */
public class OrderTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static String s(int[] o) {
        return Tabs.orderToString(o);
    }

    public static void main(String[] args) {
        String def = Tabs.orderToString(Tabs.ORDER);
        check(s(Tabs.parseOrder(null)).equals(def), "sin nada guardado: el orden de siempre");
        check(s(Tabs.parseOrder("")).equals(def), "vacío: el de siempre");
        int[] o = Tabs.parseOrder("9,3,0,7,6,1,2,4,5,8");
        check(s(o).equals("9,3,0,7,6,1,2,4,5,8"), "respeta el orden guardado");
        check(s(Tabs.parseOrder("9,3,x,3,99,-1,0")).startsWith("9,3,0,"), "ignora números raros y repetidos");
        int[] partial = Tabs.parseOrder("9,0");
        check(partial.length == Tabs.NAMES.length && s(partial).equals("9,0,3,7,6,1,2,4,5,8"),
                "las que faltan (una pestaña nueva) van al final en su orden de siempre: " + s(partial));
        check(s(Tabs.parseOrder(Tabs.orderToString(o))).equals(s(o)), "guardar y leer da lo mismo");

        int[] base = {0, 1, 2, 3, 4};
        check(s(Tabs.move(base, 0, 3)).equals("1,2,3,0,4"), "llevar la primera al cuarto lugar");
        check(s(Tabs.move(base, 4, 1)).equals("0,4,1,2,3"), "llevar la última al segundo lugar");
        check(s(Tabs.move(base, 2, 2)).equals("0,1,2,3,4"), "mismo lugar: igual");
        check(s(Tabs.move(base, 9, 1)).equals("0,1,2,3,4"), "fuera de rango: igual");
        check(s(base).equals("0,1,2,3,4"), "no toca el original");

        List<String> favs = new ArrayList<String>(Arrays.asList("a", "b", "c", "d"));
        check(Tabs.moveKey(favs, "a", "c").equals(Arrays.asList("b", "c", "a", "d")), "favorito arrastrado hacia adelante");
        check(Tabs.moveKey(favs, "d", "b").equals(Arrays.asList("a", "d", "b", "c")), "favorito arrastrado hacia atrás");
        check(Tabs.moveKey(favs, "a", "zz") == favs, "destino que no está: no cambia");
        check(Tabs.moveKey(favs, "b", "b") == favs, "sobre sí mismo: no cambia");
        check(favs.equals(Arrays.asList("a", "b", "c", "d")), "no toca la lista original");

        if (fails > 0) {
            System.out.println(fails + " FALLAS (orden)");
            System.exit(1);
        }
        System.out.println("TODO OK (orden)");
    }
}
