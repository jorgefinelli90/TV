package app.tvcanales;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * "Avisame cuando empiece": los programas marcados desde la Programación. Lógica pura (sin Android) para poder
 * probarla en la JVM: guardar y leer la lista, sumar/sacar, cuáles ya hay que avisar y cuándo es el próximo aviso.
 */
public final class Reminders {
    /** Como mucho estos avisos guardados (los más próximos). */
    public static final int MAX = 30;
    /** Se avisa hasta este tiempo antes del comienzo (la alarma no es exacta, así no llega tarde). */
    public static final long EARLY_MS = 60 * 1000L;
    /** Si el aviso llega con el programa ya empezado hace más de esto, igual se avisa ("empezó hace un rato")… */
    public static final long LATE_OK_MS = 15 * 60 * 1000L;

    private Reminders() {
    }

    public static final class Reminder {
        public final String key;   // Sources.keyOf del canal
        public final String channel;
        public final String title;
        public final long start;
        public final long stop;

        public Reminder(String key, String channel, String title, long start, long stop) {
            this.key = key == null ? "" : key;
            this.channel = channel == null ? "" : channel;
            this.title = title == null ? "" : title;
            this.start = start;
            this.stop = stop;
        }

        public boolean same(String k, long s) {
            return key.equals(k) && start == s;
        }
    }

    private static final Comparator<Reminder> BY_START = new Comparator<Reminder>() {
        @Override
        public int compare(Reminder a, Reminder b) {
            return a.start < b.start ? -1 : a.start > b.start ? 1 : a.key.compareTo(b.key);
        }
    };

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Una línea por aviso: inicio, fin, clave, canal y título separados por tabulaciones. */
    public static String encode(List<Reminder> l) {
        StringBuilder b = new StringBuilder();
        for (Reminder r : l) {
            b.append(r.start).append('\t').append(r.stop).append('\t').append(clean(r.key)).append('\t')
                    .append(clean(r.channel)).append('\t').append(clean(r.title)).append('\n');
        }
        return b.toString();
    }

    /** Lo inverso de encode; las líneas rotas se ignoran. */
    public static List<Reminder> decode(String s) {
        List<Reminder> l = new ArrayList<Reminder>();
        if (s == null) {
            return l;
        }
        for (String line : s.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 5 || f[2].isEmpty()) {
                continue;
            }
            try {
                long start = Long.parseLong(f[0]);
                long stop = Long.parseLong(f[1]);
                l.add(new Reminder(f[2], f[3], f[4], start, stop));
            } catch (NumberFormatException e) {
                // línea rota
            }
        }
        Collections.sort(l, BY_START);
        return l;
    }

    public static boolean isSet(List<Reminder> l, String key, long start) {
        for (Reminder r : l) {
            if (r.same(key, start)) {
                return true;
            }
        }
        return false;
    }

    /** Suma el aviso (si ya estaba, no lo repite) y deja la lista ordenada, con los MAX más próximos. */
    public static List<Reminder> add(List<Reminder> l, Reminder n) {
        List<Reminder> out = new ArrayList<Reminder>();
        for (Reminder r : l) {
            if (!r.same(n.key, n.start)) {
                out.add(r);
            }
        }
        out.add(n);
        Collections.sort(out, BY_START);
        while (out.size() > MAX) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    public static List<Reminder> remove(List<Reminder> l, String key, long start) {
        List<Reminder> out = new ArrayList<Reminder>();
        for (Reminder r : l) {
            if (!r.same(key, start)) {
                out.add(r);
            }
        }
        return out;
    }

    /** Los que hay que avisar ya: empiezan dentro de EARLY_MS (o empezaron hace poco). */
    public static List<Reminder> due(List<Reminder> l, long now) {
        List<Reminder> out = new ArrayList<Reminder>();
        for (Reminder r : l) {
            if (r.start - EARLY_MS <= now && !stale(r, now)) {
                out.add(r);
            }
        }
        return out;
    }

    /** Ya no tiene sentido avisar: terminó, o empezó hace demasiado. */
    static boolean stale(Reminder r, long now) {
        return now >= r.stop || now > r.start + LATE_OK_MS;
    }

    /** Lo que queda después de avisar: saca los que se avisan ahora y los vencidos. */
    public static List<Reminder> pending(List<Reminder> l, long now) {
        List<Reminder> out = new ArrayList<Reminder>();
        for (Reminder r : l) {
            if (r.start - EARLY_MS > now) {
                out.add(r);
            }
        }
        return out;
    }

    /** Cuándo despertar para el próximo aviso, o -1 si no hay ninguno. */
    public static long nextAlarm(List<Reminder> l, long now) {
        long best = -1;
        for (Reminder r : l) {
            if (r.start - EARLY_MS > now && (best < 0 || r.start - EARLY_MS < best)) {
                best = r.start - EARLY_MS;
            }
        }
        return best;
    }

    /** Número de notificación estable para un aviso (el mismo programa no se duplica). */
    public static int notificationId(Reminder r) {
        return 0x5000 + ((r.key + "@" + r.start).hashCode() & 0xfff);
    }

    /** El texto de la notificación, debajo del título del programa. */
    public static String text(Reminder r, long now) {
        if (now > r.start + 2 * 60 * 1000L) {
            long min = (now - r.start) / 60000;
            return "Empezó hace " + min + " min en " + r.channel + ". Tocá para verlo.";
        }
        return "Empieza ahora en " + r.channel + ". Tocá para verlo.";
    }
}
