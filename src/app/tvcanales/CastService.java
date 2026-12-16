package app.tvcanales;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Mantiene viva la transmisión al Chromecast cuando la app pasa a segundo plano o se apaga la pantalla
 * (el video del Chromecast pasa por el celular, así que el celular no puede "dormirse").
 * Muestra una notificación con el botón "Dejar de transmitir".
 */
public class CastService extends Service {

    static final String ACTION_STOP = "app.tvcanales.CAST_STOP";
    private static final String EXTRA_NAME = "name";
    private static final String CHANNEL_ID = "cast";
    private static final int NOTIFICATION_ID = 7;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    /** Se llama desde la pantalla, con la app a la vista. */
    public static void start(Context context, String deviceName) {
        try {
            Intent i = new Intent(context, CastService.class);
            i.putExtra(EXTRA_NAME, deviceName);
            context.startService(i);
        } catch (Exception ignored) {
            // si el sistema no deja, la transmisión sigue mientras la app esté abierta
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, CastService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvcanales:cast");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "tvcanales:cast");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        } catch (Exception ignored) {
        }
        final Handler main = new Handler(Looper.getMainLooper());
        CastController.shared().setCloseHook(new Runnable() {
            @Override
            public void run() {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        stopSelf();
                    }
                });
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            CastController.shared().stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        String name = intent == null ? null : intent.getStringExtra(EXTRA_NAME);
        try {
            startForeground(NOTIFICATION_ID, buildNotification(name == null ? "la TV" : name));
        } catch (Exception e) {
            // sin notificación igual se intenta seguir
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification(String name) throws Exception {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b = new Notification.Builder(this);
        if (Build.VERSION.SDK_INT >= 26) {
            Class<?> chClass = Class.forName("android.app.NotificationChannel");
            Object ch = chClass.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "Transmisión a TV / Chromecast", 2); // IMPORTANCE_LOW
            NotificationManager.class.getMethod("createNotificationChannel", chClass).invoke(nm, ch);
            Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL_ID);
        }
        int icon = getResources().getIdentifier("ic_stat_cast", "drawable", getPackageName());
        if (icon == 0) {
            icon = android.R.drawable.ic_media_play;
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), flags);
        Intent stopIntent = new Intent(this, CastService.class).setAction(ACTION_STOP);
        PendingIntent stop = PendingIntent.getService(this, 1, stopIntent, flags);
        b.setContentTitle("Transmitiendo a " + name)
                .setContentText("Tocá para abrir TV Canales")
                .setSmallIcon(icon)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(icon, "Dejar de transmitir", stop);
        return b.build();
    }

    @Override
    public void onDestroy() {
        CastController.shared().setCloseHook(null);
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
