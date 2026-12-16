import app.tvcanales.Preload;

/** Pruebas de cuándo se precarga el canal siguiente y cuál. */
public class PreloadTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    public static void main(String[] args) {
        check(Preload.DEFAULT_ON, "viene prendida de fábrica");
        check(Preload.allowed(true, false, false, false, true, true, 10), "con Wi-Fi, video andando y varios canales: precarga");
        check(!Preload.allowed(false, false, false, false, true, true, 10), "apagada en Ajustes: no precarga");
        check(!Preload.allowed(true, true, false, false, true, true, 10), "con datos móviles: no precarga");
        check(!Preload.allowed(true, false, true, false, true, true, 10), "transmitiendo a la TV: no precarga");
        check(!Preload.allowed(true, false, false, true, true, true, 10), "en ventana flotante: no precarga");
        check(!Preload.allowed(true, false, false, false, false, true, 10), "app en segundo plano: no precarga");
        check(!Preload.allowed(true, false, false, false, true, false, 10), "sin video todavía: no precarga");
        check(!Preload.allowed(true, false, false, false, true, true, 1), "un solo canal: no hay a cuál pasar");

        check(Preload.idleLabel(false, true).equals("apagada en Ajustes"), "diagnóstico: el interruptor pesa más que los datos móviles");
        check(Preload.idleLabel(true, true).equals("apagada (datos móviles)"), "diagnóstico: datos móviles");
        check(Preload.idleLabel(true, false).equals("ninguna"), "diagnóstico: prendida y sin nada preparado");

        check(Preload.target(3, 1, 10) == 4, "siguiente hacia adelante");
        check(Preload.target(3, -1, 10) == 2, "siguiente hacia atrás");
        check(Preload.target(9, 1, 10) == 0, "del último vuelve al primero");
        check(Preload.target(0, -1, 10) == 9, "del primero hacia atrás va al último");
        check(Preload.target(0, 1, 0) == -1, "sin canales: ninguno");

        System.out.println(fails == 0 ? "TODO OK (precarga)" : fails + " FALLAS (precarga)");
        if (fails > 0) {
            System.exit(1);
        }
    }
}
