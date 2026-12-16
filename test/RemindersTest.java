import app.tvcanales.Reminders;
import app.tvcanales.Reminders.Reminder;

import java.util.ArrayList;
import java.util.List;

/** Pruebas de "Avisame cuando empiece": guardar, sumar/sacar, qué avisar y cuándo despertar. */
public class RemindersTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static final long MIN = 60 * 1000L;
    // 16/12/2026 21:00 hora argentina
    static final long T = 1797465600000L;

    static Reminder r(String key, String title, long start) {
        return new Reminder(key, key.split("\\|")[0], title, start, start + 60 * MIN);
    }

    public static void main(String[] args) {
        List<Reminder> l = new ArrayList<Reminder>();
        check(Reminders.decode(null).isEmpty() && Reminders.decode("").isEmpty(), "sin nada guardado: lista vacía");
        check(Reminders.nextAlarm(l, T) == -1, "sin avisos no hay alarma");

        l = Reminders.add(l, r("el trece|ar", "Telenoche", T + 120 * MIN));
        l = Reminders.add(l, r("tn|ar", "TN Central", T + 30 * MIN));
        check(l.size() == 2 && l.get(0).title.equals("TN Central"), "quedan ordenados por hora de inicio");
        l = Reminders.add(l, r("tn|ar", "TN Central", T + 30 * MIN));
        check(l.size() == 2, "marcar dos veces el mismo programa no lo duplica");
        check(Reminders.isSet(l, "tn|ar", T + 30 * MIN), "isSet encuentra el marcado");
        check(!Reminders.isSet(l, "tn|ar", T + 90 * MIN), "otro horario del mismo canal no está marcado");
        check(!Reminders.isSet(l, "a24|ar", T + 30 * MIN), "otro canal a la misma hora no está marcado");

        // guardar y leer
        Reminder raro = new Reminder("c5n|ar", "C5N", "Título\tcon\ttabs\ny enter", T + 45 * MIN, T + 50 * MIN);
        List<Reminder> conRaro = Reminders.add(l, raro);
        List<Reminder> back = Reminders.decode(Reminders.encode(conRaro));
        check(back.size() == 3, "encode/decode conserva los 3 avisos");
        check(back.get(1).key.equals("c5n|ar") && back.get(1).channel.equals("C5N")
                && back.get(1).start == T + 45 * MIN && back.get(1).stop == T + 50 * MIN, "encode/decode conserva los datos");
        check(back.get(1).title.equals("Título con tabs y enter"), "tabs y enters del título no rompen el archivo");
        check(Reminders.decode("basura\nx\ty\tz\tw\tv\n\t\t\t\t\n"
                + (T + MIN) + "\t" + (T + 2 * MIN) + "\ttn|ar\tTN\tOk\n").size() == 1, "las líneas rotas se ignoran");

        // sacar
        List<Reminder> sin = Reminders.remove(conRaro, "c5n|ar", T + 45 * MIN);
        check(sin.size() == 2 && !Reminders.isSet(sin, "c5n|ar", T + 45 * MIN), "remove saca solo ese aviso");
        check(Reminders.remove(sin, "nada|ar", T).size() == 2, "remove de uno que no está no cambia nada");

        // alarma y qué avisar
        check(Reminders.nextAlarm(l, T) == T + 30 * MIN - Reminders.EARLY_MS, "la alarma va 1 minuto antes del primero");
        check(Reminders.due(l, T).isEmpty(), "a las 21:00 todavía no hay que avisar nada");
        check(Reminders.due(l, T + 29 * MIN).size() == 1, "un minuto antes ya se avisa (la alarma no es exacta)");
        check(Reminders.due(l, T + 35 * MIN).size() == 1, "si la alarma llegó 5 minutos tarde, igual se avisa");
        check(Reminders.due(l, T + 30 * MIN + Reminders.LATE_OK_MS + MIN).isEmpty(),
                "si llegó muy tarde ya no se avisa");
        List<Reminder> left = Reminders.pending(l, T + 30 * MIN);
        check(left.size() == 1 && left.get(0).title.equals("Telenoche"), "después de avisar queda solo el siguiente");
        check(Reminders.nextAlarm(left, T + 30 * MIN) == T + 120 * MIN - Reminders.EARLY_MS,
                "y la próxima alarma es la de ese");
        check(Reminders.pending(l, T + 500 * MIN).isEmpty(), "los vencidos se descartan");

        Reminder corto = new Reminder("a|ar", "A", "Corto", T, T + 5 * MIN);
        check(Reminders.due(java.util.Collections.singletonList(corto), T + 6 * MIN).isEmpty(),
                "un programa que ya terminó no se avisa");

        // tope
        List<Reminder> muchos = new ArrayList<Reminder>();
        for (int i = Reminders.MAX + 5; i > 0; i--) {
            muchos = Reminders.add(muchos, r("c" + i + "|ar", "P" + i, T + i * MIN));
        }
        check(muchos.size() == Reminders.MAX, "como mucho " + Reminders.MAX + " avisos");
        check(muchos.get(0).title.equals("P1") && muchos.get(muchos.size() - 1).title.equals("P" + Reminders.MAX),
                "se quedan los más próximos");

        // notificación
        Reminder tn = r("tn|ar", "TN Central", T + 30 * MIN);
        check(Reminders.notificationId(tn) == Reminders.notificationId(r("tn|ar", "Otro título", T + 30 * MIN)),
                "el mismo programa usa siempre el mismo número de notificación");
        check(Reminders.notificationId(tn) != Reminders.notificationId(r("tn|ar", "TN Central", T + 90 * MIN)),
                "otro horario, otra notificación");
        check(Reminders.text(tn, T + 29 * MIN).equals("Empieza ahora en tn. Tocá para verlo."), "texto: empieza ahora");
        check(Reminders.text(tn, T + 40 * MIN).equals("Empezó hace 10 min en tn. Tocá para verlo."),
                "texto: si llegó tarde dice hace cuánto empezó");

        System.out.println(fails == 0 ? "TODO OK (avisos)" : fails + " FALLAS (avisos)");
        if (fails > 0) {
            System.exit(1);
        }
    }
}
