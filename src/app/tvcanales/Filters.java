package app.tvcanales;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Las opciones de los filtros de la guía (país y categoría), con cuántos canales tiene cada una. */
public final class Filters {

    private Filters() {
    }

    /** Una opción del filtro: el código ("ar", "News"; "" = sin país o sin categoría) y cuántos canales tiene. */
    public static final class Option {
        public final String code;
        public final int count;

        Option(String code, int count) {
            this.code = code;
            this.count = count;
        }
    }

    /** Países de la lista: Argentina primero, después por nombre y "sin país" al final. */
    public static List<Option> countries(List<M3u.Channel> list) {
        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (int i = 0; i < list.size(); i++) {
            add(counts, list.get(i).country);
        }
        List<Option> r = options(counts);
        Collections.sort(r, new Comparator<Option>() {
            @Override
            public int compare(Option x, Option y) {
                String a = x.code;
                String b = y.code;
                if (a.equals(b)) {
                    return 0;
                }
                if (a.equals("ar")) {
                    return -1; // Argentina primero
                }
                if (b.equals("ar")) {
                    return 1;
                }
                if (a.length() == 0) {
                    return 1; // "sin país" al final
                }
                if (b.length() == 0) {
                    return -1;
                }
                return Labels.country(a).compareToIgnoreCase(Labels.country(b));
            }
        });
        return r;
    }

    /** Categorías de la lista (un canal puede tener varias: "News;Sports"), por nombre y "sin categoría" al final. */
    public static List<Option> categories(List<M3u.Channel> list) {
        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (int i = 0; i < list.size(); i++) {
            String all = list.get(i).categories.trim();
            if (all.length() == 0 || all.equalsIgnoreCase("undefined")) {
                add(counts, "");
                continue;
            }
            for (String part : all.split(";")) {
                String k = part.trim();
                if (k.length() > 0) {
                    add(counts, k);
                }
            }
        }
        List<Option> r = options(counts);
        Collections.sort(r, new Comparator<Option>() {
            @Override
            public int compare(Option x, Option y) {
                String a = x.code;
                String b = y.code;
                if (a.length() == 0) {
                    return b.length() == 0 ? 0 : 1; // "sin categoría" al final
                }
                if (b.length() == 0) {
                    return -1;
                }
                return Labels.category(a).compareToIgnoreCase(Labels.category(b));
            }
        });
        return r;
    }

    private static void add(Map<String, Integer> counts, String k) {
        Integer n = counts.get(k);
        counts.put(k, n == null ? 1 : n + 1);
    }

    private static List<Option> options(Map<String, Integer> counts) {
        List<Option> r = new ArrayList<Option>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            r.add(new Option(e.getKey(), e.getValue()));
        }
        return r;
    }
}
