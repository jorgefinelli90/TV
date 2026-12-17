import app.tvcanales.ChannelOrder;
import app.tvcanales.M3u;
import app.tvcanales.Sources;
import app.tvcanales.StreamProbe;
import app.tvcanales.TvKeys;

import java.io.File;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Pruebas del menú de la tele: teclas de colores, canales ocultos y lo que se hizo más rápido (mismo resultado que antes). */
public class TvMenuTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String country) {
        return new M3u.Channel(name, "http://x/" + name.replace(' ', '_') + ".m3u8", "", null, "", country);
    }

    /** ChannelOrder.norm como era antes (con String.replaceAll), para comparar. */
    static String oldNorm(String s) {
        if (s == null) {
            return "";
        }
        String t = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        t = t.toLowerCase(Locale.ROOT);
        t = t.replaceAll("\\([^)]*\\)", " ").replaceAll("\\[[^\\]]*\\]", " ");
        t = t.replaceAll("[^a-z0-9+]+", " ").trim();
        return t;
    }

    public static void main(String[] args) throws Exception {
        // ---- teclas de colores
        check(TvKeys.action(183) == TvKeys.HIDE, "roja: ocultar");
        check(TvKeys.action(184) == TvKeys.FAVORITE, "verde: favorito");
        check(TvKeys.action(185) == TvKeys.PREVIOUS, "amarilla: canal anterior");
        check(TvKeys.action(186) == TvKeys.GUIDE, "azul: guía");
        check(TvKeys.action(23) == TvKeys.NONE && TvKeys.action(82) == TvKeys.NONE, "OK y MENÚ no son de colores");
        check(TvKeys.dot(TvKeys.HIDE).equals("🔴") && TvKeys.dot(TvKeys.GUIDE).equals("🔵") && TvKeys.dot(99).isEmpty(),
                "cada acción tiene su punto de color");
        check(TvKeys.LEGEND_GUIDE.contains("🔴") && TvKeys.LEGEND_GUIDE.contains("🟢")
                && TvKeys.LEGEND_GUIDE.contains("🟡") && TvKeys.LEGEND_GUIDE.contains("🔵"), "la ayuda de la guía nombra las 4");

        // ---- deshacer con otra roja
        check(TvKeys.isUndo("tn|ar", 1000, 1000 + TvKeys.UNDO_MS - 1), "roja otra vez a tiempo: deshace");
        check(!TvKeys.isUndo("tn|ar", 1000, 1000 + TvKeys.UNDO_MS), "pasado el tiempo: oculta el siguiente");
        check(!TvKeys.isUndo(null, 1000, 1001), "sin nada oculto recién: no deshace");
        check(!TvKeys.isUndo("tn|ar", 5000, 4000), "reloj para atrás: no deshace");

        // ---- lista de ocultos
        List<String> none = new ArrayList<String>();
        List<String> h = TvKeys.hide(none, "tn|ar");
        check(none.isEmpty() && h.equals(Arrays.asList("tn|ar")), "ocultar agrega sin tocar la lista vieja");
        check(TvKeys.hide(h, "tn|ar").equals(h), "ocultar dos veces no lo repite");
        check(TvKeys.hide(h, "").equals(h) && TvKeys.hide(h, null).equals(h), "clave vacía: no cambia nada");
        List<String> h2 = TvKeys.hide(h, "c5n|ar");
        check(TvKeys.unhide(h2, "tn|ar").equals(Arrays.asList("c5n|ar")) && h2.size() == 2, "mostrar de nuevo saca solo ese");

        M3u.Channel tn = ch("TN", "ar");
        M3u.Channel c5n = ch("C5N", "ar");
        M3u.Channel telefe = ch("Telefe", "ar");
        List<M3u.Channel> all = Arrays.asList(tn, c5n, telefe);
        check(TvKeys.withoutKeys(all, none) == all, "sin ocultos: la misma lista, sin copiar");
        List<M3u.Channel> vis = TvKeys.withoutKeys(all, Arrays.asList(Sources.keyOf(c5n)));
        check(vis.size() == 2 && vis.get(0) == tn && vis.get(1) == telefe, "el oculto sale y el resto queda en su orden");
        check(TvKeys.withoutKeys(Arrays.asList(ch("TN HD", "ar")), Arrays.asList(Sources.keyOf(tn))).isEmpty(),
                "ocultar TN oculta también 'TN HD' (mismo canal)");
        check(TvKeys.withoutKeys(Arrays.asList(ch("TN", "uy")), Arrays.asList(Sources.keyOf(tn))).size() == 1,
                "otro país con el mismo nombre no se oculta");
        check(TvKeys.nameFromKey("telefe|ar").equals("Telefe") && TvKeys.nameFromKey("|ar").equals("|ar"),
                "nombre de un oculto que ya no está en la lista");

        // ---- lo que se hizo más rápido da lo mismo que antes
        String[] names = {"Telefe Buenos Aires (1080p)", "El Trece HD", "TV Pública [Not 24/7]", "Canal 9 (Río Negro)",
            "ESPN Premium", "Crónica TV", "  Ñuñoa  Ëxtrá  ", "A+E", "LN+ (720p) [Geo-blocked]", "Señal Ñ", "", "12345",
            "Ámérica TV", "Disney Junior (Latinoamérica)", "C5N"};
        boolean sameNorm = true;
        for (String n : names) {
            if (!ChannelOrder.norm(n).equals(oldNorm(n))) {
                sameNorm = false;
                System.out.println("  distinto: [" + n + "] " + ChannelOrder.norm(n) + " vs " + oldNorm(n));
            }
        }
        check(sameNorm, "norm con patrones compilados da lo mismo que antes");
        check(ChannelOrder.norm(null).isEmpty(), "norm(null) sigue dando vacío");

        M3u.Channel t1 = ch("Telefe Buenos Aires (1080p)", "ar");
        String k1 = Sources.keyOf(t1);
        check(k1.equals(Sources.nameKey(t1.name) + "|ar"), "keyOf igual que antes");
        check(Sources.keyOf(t1) == k1, "keyOf se calcula una vez por canal");
        check(ChannelOrder.normOf(t1).equals(ChannelOrder.norm(t1.name)) && ChannelOrder.normOf(t1) == ChannelOrder.normOf(t1),
                "normOf: mismo texto, calculado una vez");
        check(Sources.keyOf(ch("(HD)", "ar")).startsWith("http://"), "sin nombre útil la clave sigue siendo la dirección");

        // velocidad: 3000 canales, la guía pide norm de todos al abrirse
        List<M3u.Channel> many = new ArrayList<M3u.Channel>();
        for (int i = 0; i < 3000; i++) {
            many.add(ch("Canal Número " + i + " (720p) [Geo-blocked]", i % 2 == 0 ? "ar" : "mx"));
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < many.size(); i++) {
            oldNorm(many.get(i).name);
        }
        long oldNs = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int i = 0; i < many.size(); i++) {
            ChannelOrder.normOf(many.get(i));
        }
        long firstNs = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int i = 0; i < many.size(); i++) {
            ChannelOrder.normOf(many.get(i));
        }
        long againNs = System.nanoTime() - t0;
        System.out.println("  norm de 3000 canales: antes " + oldNs / 1000000 + " ms, ahora " + firstNs / 1000000
                + " ms la primera vez y " + againNs / 1000 + " µs las siguientes");
        check(againNs < oldNs, "abrir la guía otra vez ya no vuelve a normalizar los nombres");

        // ---- la guía se redibuja solo cuando cambia el estado de algún canal
        File tmp = File.createTempFile("probe", ".txt");
        tmp.deleteOnExit();
        StreamProbe p = new StreamProbe(tmp, "test", 1000);
        int c0 = p.changes();
        p.markAlive("http://a", "http://a");
        int c1 = p.changes();
        check(c1 > c0, "un canal que anda cuenta como cambio");
        p.markDead("http://b");
        int c2 = p.changes();
        check(c2 > c1, "un canal caído cuenta como cambio");
        p.forget("http://nunca-visto");
        check(p.changes() == c2, "olvidar algo que no se sabía no cuenta");
        p.forget("http://a");
        check(p.changes() > c2, "olvidar un canal sabido cuenta");
        int c3 = p.changes();
        p.state("http://b");
        check(p.changes() == c3, "solo mirar el estado no cuenta");

        if (fails > 0) {
            System.out.println(fails + " FALLAS");
            System.exit(1);
        }
        System.out.println("TODO OK (menú de la tele)");
    }
}
