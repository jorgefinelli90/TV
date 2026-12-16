package app.tvcanales;

/** Cuándo se precarga el canal siguiente (lógica pura, sin Android, para poder probarla). */
public final class Preload {

    /** La preferencia del interruptor de Ajustes. Prendida si nunca se tocó. */
    public static final String PREF = "preload";
    public static final boolean DEFAULT_ON = true;

    private Preload() {
    }

    /**
     * true si se puede preparar el canal siguiente: el usuario no la apagó, no hay datos móviles, no se está
     * transmitiendo a la TV, no está en ventana flotante, la pantalla está activa con video y hay más de un canal.
     */
    public static boolean allowed(boolean enabled, boolean metered, boolean casting, boolean inPip, boolean resumed,
            boolean rendered, int channels) {
        return enabled && !metered && !casting && !inPip && resumed && rendered && channels >= 2;
    }

    /** Qué dice el diagnóstico cuando no hay nada precargado. Apagada por el usuario pesa más que los datos móviles. */
    public static String idleLabel(boolean enabled, boolean metered) {
        if (!enabled) {
            return "apagada en Ajustes";
        }
        return metered ? "apagada (datos móviles)" : "ninguna";
    }

    /** El canal al que probablemente se pase: el de al lado en la dirección en que se viene cambiando, dando la vuelta. */
    public static int target(int current, int direction, int count) {
        if (count <= 0) {
            return -1;
        }
        return (((current + direction) % count) + count) % count;
    }
}
