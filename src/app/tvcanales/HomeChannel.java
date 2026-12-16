package app.tvcanales;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * La fila "Favoritos" en el inicio de Android TV (Android 8 o más nuevo, solo en teles).
 *
 * Usa el proveedor de canales de la tele (TvProvider) con el permiso WRITE_EPG_DATA: la app solo escribe su propio
 * canal y sus programas; no ve ni toca los de otras apps. Todo corre en segundo plano.
 * También es el receptor de INITIALIZE_PROGRAMS: el sistema lo manda al instalar la app para que arme su fila.
 */
public class HomeChannel extends BroadcastReceiver {
    private static final String TAG = "TvCanales";
    private static final Uri CHANNELS = Uri.parse("content://android.media.tv/channel");
    private static final Uri PROGRAMS = Uri.parse("content://android.media.tv/preview_program");
    private static final String PREF_ID = "homeRowId";
    private static final String PREF_ITEMS = "homeRowItems";
    /** PreviewPrograms.TYPE_CHANNEL y ASPECT_RATIO_16_9 (las constantes son de Android 8, acá van a mano). */
    private static final int TYPE_CHANNEL = 6;
    private static final int ASPECT_16_9 = 0;

    private static final Object LOCK = new Object();
    private static List<HomeRow.Item> pending;
    private static boolean running;

    /** true en una tele con Android 8 o más nuevo (en el celular no hay fila de inicio). */
    public static boolean supported(Context ctx) {
        return Build.VERSION.SDK_INT >= 26 && ctx.getPackageManager().hasSystemFeature("android.software.leanback");
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("tvcanales", Context.MODE_PRIVATE);
    }

    /** Lo que quedó en la fila la última vez (para los favoritos que todavía no cargaron). */
    public static List<HomeRow.Item> cached(Context ctx) {
        return HomeRow.decode(prefs(ctx).getString(PREF_ITEMS, ""));
    }

    /** Deja la fila como [items], en segundo plano. Si llegan varios pedidos seguidos, vale el último. */
    public static void post(Context ctx, List<HomeRow.Item> items) {
        if (!supported(ctx)) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            pending = items;
            if (running) {
                return;
            }
            running = true;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    List<HomeRow.Item> next;
                    synchronized (LOCK) {
                        next = pending;
                        pending = null;
                        if (next == null) {
                            running = false;
                            return;
                        }
                    }
                    sync(app, next);
                }
            }
        }, "fila-inicio");
        t.setDaemon(true);
        t.start();
    }

    /** El sistema avisa que la app se instaló: arma la fila con lo guardado. */
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || !"android.media.tv.action.INITIALIZE_PROGRAMS".equals(intent.getAction())) {
            return;
        }
        post(ctx, cached(ctx));
    }

    private static void sync(Context ctx, List<HomeRow.Item> items) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            long channel = channelId(ctx, cr);
            if (channel < 0) {
                return;
            }
            Map<String, Long> existing = new HashMap<String, Long>();
            Cursor c = cr.query(PROGRAMS, new String[] {"_id", "channel_id", "internal_provider_id"}, null, null, null);
            if (c != null) {
                try {
                    while (c.moveToNext()) {
                        if (c.getLong(1) == channel) {
                            existing.put(c.isNull(2) ? "" : c.getString(2), c.getLong(0));
                        }
                    }
                } finally {
                    c.close();
                }
            }
            HomeRow.Plan plan = HomeRow.plan(items, existing);
            for (int i = 0; i < plan.remove.size(); i++) {
                cr.delete(ContentUris.withAppendedId(PROGRAMS, plan.remove.get(i)), null, null);
            }
            String icon = "android.resource://" + ctx.getPackageName() + "/drawable/icon";
            for (int i = 0; i < plan.put.size(); i++) {
                HomeRow.Put p = plan.put.get(i);
                ContentValues v = new ContentValues();
                v.put("channel_id", channel);
                v.put("type", TYPE_CHANNEL);
                v.put("title", p.item.title);
                v.put("poster_art_uri", HomeRow.poster(p.item, icon));
                v.put("poster_art_aspect_ratio", ASPECT_16_9);
                v.put("intent_uri", openUri(ctx, p.item.key));
                v.put("internal_provider_id", p.item.key);
                v.put("live", 1);
                v.put("weight", p.weight);
                if (p.id < 0) {
                    cr.insert(PROGRAMS, v);
                } else {
                    cr.update(ContentUris.withAppendedId(PROGRAMS, p.id), v, null, null);
                }
            }
            prefs(ctx).edit().putString(PREF_ITEMS, HomeRow.encode(items)).apply();
        } catch (Throwable e) {
            // sin proveedor de canales (algunas teles) o sin permiso: la app sigue igual, solo no hay fila
            Log.w(TAG, "fila de inicio: " + e);
        }
    }

    /** El id del canal "Favoritos" de la app; si no está (primera vez, o se borró), lo crea. */
    private static long channelId(Context ctx, ContentResolver cr) throws Exception {
        long id = prefs(ctx).getLong(PREF_ID, -1);
        if (id >= 0) {
            Cursor c = cr.query(ContentUris.withAppendedId(CHANNELS, id), new String[] {"_id"}, null, null, null);
            boolean ok = false;
            if (c != null) {
                try {
                    ok = c.moveToFirst();
                } finally {
                    c.close();
                }
            }
            if (ok) {
                return id;
            }
        }
        ContentValues v = new ContentValues();
        v.put("type", "TYPE_PREVIEW");
        v.put("display_name", "Favoritos");
        v.put("description", "Tus canales favoritos de TV Canales");
        v.put("internal_provider_id", "favoritos");
        Intent open = ctx.getPackageManager().getLeanbackLaunchIntentForPackage(ctx.getPackageName());
        if (open != null) {
            v.put("app_link_intent_uri", open.toUri(Intent.URI_INTENT_SCHEME));
        }
        Uri u = cr.insert(CHANNELS, v);
        if (u == null) {
            return -1;
        }
        id = ContentUris.parseId(u);
        prefs(ctx).edit().putLong(PREF_ID, id).apply();
        writeLogo(ctx, cr, id);
        try {
            // el primer canal de la app se puede mostrar sin preguntar (Android 8: TvContract.requestChannelBrowsable)
            Class.forName("android.media.tv.TvContract").getMethod("requestChannelBrowsable", Context.class, long.class)
                    .invoke(null, ctx, id);
        } catch (Throwable e) {
            Log.w(TAG, "fila de inicio: no se pudo mostrar: " + e);
        }
        return id;
    }

    private static void writeLogo(Context ctx, ContentResolver cr, long id) {
        try {
            Bitmap b = BitmapFactory.decodeResource(ctx.getResources(),
                    ctx.getResources().getIdentifier("icon", "drawable", ctx.getPackageName()));
            if (b == null) {
                return;
            }
            OutputStream out = cr.openOutputStream(Uri.parse(CHANNELS + "/" + id + "/logo"));
            if (out != null) {
                try {
                    b.compress(Bitmap.CompressFormat.PNG, 100, out);
                } finally {
                    out.close();
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "fila de inicio: logo: " + e);
        }
    }

    /** Lo que abre tocar un canal de la fila: la app directo en ese canal (igual que un aviso). */
    private static String openUri(Context ctx, String key) {
        Intent i = new Intent(ReminderReceiver.ACTION_OPEN);
        i.setClassName(ctx.getPackageName(), MainActivity.class.getName());
        i.putExtra(ReminderReceiver.EXTRA_KEY, key);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return i.toUri(Intent.URI_INTENT_SCHEME);
    }
}
