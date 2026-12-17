package app.tvcanales;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Las cuatro teclas de colores del control remoto (las tienen los controles Philips y casi todos los de Android TV):
 * qué hace cada una, y la lista de canales ocultos que maneja la roja. Sin nada de Android, para probarlo en la JVM.
 */
public final class TvKeys {

    // KeyEvent.KEYCODE_PROG_RED, _GREEN, _YELLOW y _BLUE (existen desde Android 3.0), copiados acá para las pruebas
    public static final int KEY_RED = 183;
    public static final int KEY_GREEN = 184;
    public static final int KEY_YELLOW = 185;
    public static final int KEY_BLUE = 186;

    public static final int NONE = 0;
    /** 🔴 Ocultar el canal (el que se mira o, en la guía, el marcado). Otra vez enseguida: deshacer. */
    public static final int HIDE = 1;
    /** 🟢 Agregar o quitar de favoritos. */
    public static final int FAVORITE = 2;
    /** 🟡 Volver al canal anterior. */
    public static final int PREVIOUS = 3;
    /** 🔵 Abrir la guía (y cerrarla si ya está abierta). */
    public static final int GUIDE = 4;

    /** Ayuda que se ve abajo de la guía en la tele. */
    public static final String LEGEND_GUIDE = "🔴 Ocultar     🟢 Favorito     🟡 Canal anterior     🔵 Cerrar la guía";

    /** El punto de color de cada acción, para mostrarlo al lado de la opción del menú. */
    public static String dot(int action) {
        switch (action) {
            case HIDE:
                return "🔴";
            case FAVORITE:
                return "🟢";
            case PREVIOUS:
                return "🟡";
            case GUIDE:
                return "🔵";
            default:
                return "";
        }
    }

    /** Cuánto dura la chance de deshacer con otro toque de la roja. */
    public static final long UNDO_MS = 6000;

    private TvKeys() {
    }

    /** Qué hace la tecla [keyCode], o NONE si no es de colores. */
    public static int action(int keyCode) {
        switch (keyCode) {
            case KEY_RED:
                return HIDE;
            case KEY_GREEN:
                return FAVORITE;
            case KEY_YELLOW:
                return PREVIOUS;
            case KEY_BLUE:
                return GUIDE;
            default:
                return NONE;
        }
    }

    /** true si la roja vuelve a apretarse a tiempo para deshacer lo último que se ocultó. */
    public static boolean isUndo(String lastHiddenKey, long hiddenAt, long now) {
        return lastHiddenKey != null && now >= hiddenAt && now - hiddenAt < UNDO_MS;
    }

    /** La lista de ocultos con [key] agregado al final (si no estaba). Siempre una lista nueva. */
    public static List<String> hide(List<String> hidden, String key) {
        List<String> out = new ArrayList<String>(hidden);
        if (key != null && key.length() > 0 && !out.contains(key)) {
            out.add(key);
        }
        return out;
    }

    /** La lista de ocultos sin [key]. Siempre una lista nueva. */
    public static List<String> unhide(List<String> hidden, String key) {
        List<String> out = new ArrayList<String>(hidden);
        out.remove(key);
        return out;
    }

    /** Los canales de [all] menos los ocultos. Si no hay ocultos devuelve la misma lista (sin copiarla). */
    public static List<M3u.Channel> withoutKeys(List<M3u.Channel> all, Collection<String> hidden) {
        if (hidden == null || hidden.isEmpty()) {
            return all;
        }
        Set<String> set = new HashSet<String>(hidden);
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(all.size());
        for (int i = 0; i < all.size(); i++) {
            M3u.Channel c = all.get(i);
            if (!set.contains(Sources.keyOf(c))) {
                out.add(c);
            }
        }
        return out;
    }

    /** Nombre para mostrar de un canal oculto que ya no está en ninguna lista: la clave sin el país ("telefe|ar" -> "telefe"). */
    public static String nameFromKey(String key) {
        int bar = key.lastIndexOf('|');
        String n = bar >= 0 ? key.substring(0, bar) : key;
        return n.length() == 0 ? key : Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }
}
