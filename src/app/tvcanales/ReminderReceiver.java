package app.tvcanales;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.List;

/**
 * Despierta a la hora de un programa marcado con "Avisame cuando empiece", muestra la notificación (tocarla abre ese
 * canal) y deja programada la alarma del siguiente. Sin permisos nuevos: alarma no exacta con una ventana de 2 minutos.
 */
public class ReminderReceiver extends BroadcastReceiver {
    static final String PREF = "reminders";
    static final String CHANNEL_ID = "avisos";
    public static final String ACTION_OPEN = "app.tvcanales.OPEN_CHANNEL";
    public static final String EXTRA_KEY = "channel_key";
    private static final long WINDOW_MS = 2 * 60 * 1000L;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        SharedPreferences prefs = prefs(ctx);
        long now = System.currentTimeMillis();
        List<Reminders.Reminder> all = Reminders.decode(prefs.getString(PREF, ""));
        for (Reminders.Reminder r : Reminders.due(all, now)) {
            try {
                notify(ctx, r, now);
            } catch (Exception e) {
                // sin notificación no hay mucho más que hacer
            }
        }
        prefs.edit().putString(PREF, Reminders.encode(Reminders.pending(all, now))).apply();
        schedule(ctx, Reminders.pending(all, now));
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("tvcanales", Context.MODE_PRIVATE);
    }

    /** Programa (o cancela, si no queda ninguno) la alarma del próximo aviso. */
    static void schedule(Context ctx, List<Reminders.Reminder> l) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        Intent i = new Intent(ctx, ReminderReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = Reminders.nextAlarm(l, System.currentTimeMillis());
        try {
            if (at < 0) {
                am.cancel(pi);
            } else {
                am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi);
            }
        } catch (Exception e) {
            // algunos equipos limitan las alarmas; el aviso se pierde pero la app sigue
        }
    }

    /** Lee lo guardado, saca lo vencido y vuelve a programar (al abrir la app: las alarmas no sobreviven al reinicio). */
    static void reschedule(Context ctx) {
        SharedPreferences prefs = prefs(ctx);
        long now = System.currentTimeMillis();
        List<Reminders.Reminder> all = Reminders.decode(prefs.getString(PREF, ""));
        List<Reminders.Reminder> due = Reminders.due(all, now);
        if (!due.isEmpty()) { // se apagó el equipo justo antes: se avisa ahora
            for (Reminders.Reminder r : due) {
                try {
                    notify(ctx, r, now);
                } catch (Exception e) {
                    // nada
                }
            }
        }
        List<Reminders.Reminder> left = Reminders.pending(all, now);
        if (left.size() != all.size()) {
            prefs.edit().putString(PREF, Reminders.encode(left)).apply();
        }
        schedule(ctx, left);
    }

    private static void notify(Context ctx, Reminders.Reminder r, long now) throws Exception {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Notification.Builder b = new Notification.Builder(ctx);
        if (Build.VERSION.SDK_INT >= 26) {
            Class<?> chClass = Class.forName("android.app.NotificationChannel");
            Object ch = chClass.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "Avisos de programas", 4); // IMPORTANCE_HIGH: que aparezca arriba
            NotificationManager.class.getMethod("createNotificationChannel", chClass).invoke(nm, ch);
            Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL_ID);
        }
        int id = Reminders.notificationId(r);
        Intent open = new Intent(ctx, MainActivity.class).setAction(ACTION_OPEN).putExtra(EXTRA_KEY, r.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setContentTitle(r.title)
                .setContentText(Reminders.text(r, now))
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_SOUND)
                .setWhen(r.start)
                .setContentIntent(pi);
        nm.notify(id, b.build());
    }
}
