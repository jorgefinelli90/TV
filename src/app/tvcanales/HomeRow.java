package app.tvcanales;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * La fila "Favoritos" en el inicio de Android TV (lógica pura, sin Android): qué canales van, en qué orden, y qué hay
 * que agregar, cambiar o borrar en la fila que ya está. Lo que habla con el sistema está en HomeChannel.
 */
public final class HomeRow {

    /** Como mucho, esta cantidad de canales en la fila (el inicio de la tele muestra pocos igual). */
    public static final int MAX = 20;

    public static final class Item {
        public final String key;
        public final String title;
        public final String logo;

        public Item(String key, String title, String logo) {
            this.key = key == null ? "" : key;
            this.title = title == null ? "" : title;
            this.logo = logo == null ? "" : logo;
        }

        boolean same(Item o) {
            return key.equals(o.key) && title.equals(o.title) && logo.equals(o.logo);
        }
    }

    /** Un cambio en la fila: [id] del programa que ya está (-1 = nuevo) y el peso (más alto = más a la izquierda). */
    public static final class Put {
        public final long id;
        public final Item item;
        public final int weight;

        Put(long id, Item item, int weight) {
            this.id = id;
            this.item = item;
            this.weight = weight;
        }
    }

    public static final class Plan {
        public final List<Put> put = new ArrayList<Put>();
        public final List<Long> remove = new ArrayList<Long>();
    }

    private HomeRow() {
    }

    /**
     * Los canales de la fila, en el orden de los favoritos. [found] son los favoritos que están en la lista cargada;
     * si alguno todavía no cargó (viene de una fuente que tarda), se usa lo que se guardó la vez anterior ([cached]),
     * así la fila no lo borra y lo vuelve a poner a cada rato.
     */
    public static List<Item> wanted(List<String> favKeys, Map<String, Item> found, List<Item> cached) {
        Map<String, Item> old = new HashMap<String, Item>();
        if (cached != null) {
            for (int i = 0; i < cached.size(); i++) {
                old.put(cached.get(i).key, cached.get(i));
            }
        }
        List<Item> out = new ArrayList<Item>();
        List<String> seen = new ArrayList<String>();
        for (int i = 0; i < favKeys.size() && out.size() < MAX; i++) {
            String k = favKeys.get(i);
            if (k == null || k.length() == 0 || seen.contains(k)) {
                continue;
            }
            seen.add(k);
            Item it = found == null ? null : found.get(k);
            if (it == null) {
                it = old.get(k);
            }
            if (it != null && it.title.length() > 0) {
                out.add(it);
            }
        }
        return out;
    }

    /** Qué hacer para que la fila que ya está ([existing]: clave → id del programa) quede como [wanted]. */
    public static Plan plan(List<Item> wanted, Map<String, Long> existing) {
        Plan p = new Plan();
        Map<String, Long> left = new HashMap<String, Long>(existing);
        int n = wanted.size();
        for (int i = 0; i < n; i++) {
            Item it = wanted.get(i);
            Long id = left.remove(it.key);
            p.put.add(new Put(id == null ? -1 : id, it, n - i));
        }
        for (Long id : left.values()) {
            p.remove.add(id);
        }
        java.util.Collections.sort(p.remove);
        return p;
    }

    /** true si las dos listas son iguales (para no tocar la fila si nada cambió). */
    public static boolean same(List<Item> a, List<Item> b) {
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).same(b.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** Una línea por canal: clave, nombre y logo separados por tabulación (se guarda en preferencias). */
    public static String encode(List<Item> items) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            b.append(clean(it.key)).append('\t').append(clean(it.title)).append('\t').append(clean(it.logo)).append('\n');
        }
        return b.toString();
    }

    public static List<Item> decode(String s) {
        List<Item> out = new ArrayList<Item>();
        if (s == null) {
            return out;
        }
        String[] lines = s.split("\n");
        for (int i = 0; i < lines.length && out.size() < MAX; i++) {
            String[] f = lines[i].split("\t", -1);
            if (f.length >= 2 && f[0].length() > 0 && f[1].length() > 0) {
                out.add(new Item(f[0], f[1], f.length > 2 ? f[2] : ""));
            }
        }
        return out;
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** El logo sirve de imagen solo si es una dirección web; si no, va el ícono de la app. */
    public static String poster(Item it, String fallback) {
        String l = it.logo.trim();
        return l.startsWith("https://") || l.startsWith("http://") ? l : fallback;
    }
}
