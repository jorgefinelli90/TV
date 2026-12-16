package app.tvcanales;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Logos de los canales: se bajan de a tres por vez, se achican y quedan guardados en memoria y en el disco
 * (carpeta de caché, que Android puede vaciar). Si un logo no baja, no se vuelve a intentar en esta sesión.
 */
public final class LogoLoader {

    private static final int MAX_BYTES = 1024 * 1024;
    private final File dir;
    private final int px;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory;
    private final Set<String> failed = new HashSet<String>();
    private final ExecutorService pool = Executors.newFixedThreadPool(3, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "logos");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        }
    });

    /** [px] = tamaño máximo del lado más largo. */
    public LogoLoader(File cacheDir, int px) {
        this.dir = new File(cacheDir, "logos");
        this.dir.mkdirs();
        this.px = px;
        int kb = (int) Math.min(Runtime.getRuntime().maxMemory() / 1024 / 16, 24 * 1024);
        memory = new LruCache<String, Bitmap>(kb) {
            @Override
            protected int sizeOf(String key, Bitmap b) {
                return Math.max(1, b.getByteCount() / 1024);
            }
        };
    }

    /** Pone el logo [url] en [view] (o lo deja vacío). Seguro para vistas recicladas de una lista. */
    public void load(final String url, final ImageView view) {
        load(url, view, null);
    }

    /**
     * Igual, pero [fallback] (por ejemplo, las iniciales del canal) se ve solo mientras no hay logo:
     * cuando el logo aparece, se oculta, para que no quede un texto asomando detrás de la imagen.
     */
    public void load(final String url, final ImageView view, final android.view.View fallback) {
        if (fallback != null) {
            fallback.setVisibility(android.view.View.VISIBLE);
        }
        view.setTag(url);
        if (url == null || url.length() == 0 || !(url.startsWith("http://") || url.startsWith("https://"))
                || url.toLowerCase().contains(".svg")) {
            view.setImageDrawable(null);
            return;
        }
        Bitmap b = memory.get(url);
        if (b != null) {
            view.setImageBitmap(b);
            if (fallback != null) {
                fallback.setVisibility(android.view.View.INVISIBLE);
            }
            return;
        }
        view.setImageDrawable(null);
        synchronized (failed) {
            if (failed.contains(url)) {
                return;
            }
        }
        try {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    final Bitmap got = fetch(url);
                    if (got == null) {
                        synchronized (failed) {
                            failed.add(url);
                        }
                        return;
                    }
                    memory.put(url, got);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (url.equals(view.getTag())) {
                                view.setImageBitmap(got);
                                if (fallback != null) {
                                    fallback.setVisibility(android.view.View.INVISIBLE);
                                }
                            }
                        }
                    });
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    private File fileFor(String url) {
        return new File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length());
    }

    private Bitmap fetch(String url) {
        File f = fileFor(url);
        byte[] data = null;
        if (f.isFile()) {
            data = readFile(f);
        }
        if (data == null) {
            data = download(url);
            if (data == null) {
                return null;
            }
            try {
                FileOutputStream o = new FileOutputStream(f);
                o.write(data);
                o.close();
            } catch (IOException ignored) {
            }
        }
        return decode(data);
    }

    private Bitmap decode(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= px) {
            sample *= 2;
        }
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        try {
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, d);
            if (b == null) {
                return null;
            }
            int big = Math.max(b.getWidth(), b.getHeight());
            if (big > px) {
                float k = px / (float) big;
                Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)),
                        Math.max(1, Math.round(b.getHeight() * k)), true);
                if (s != b) {
                    b.recycle();
                }
                b = s;
            }
            return b;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    private static byte[] download(String address) {
        HttpURLConnection c = null;
        try {
            String current = address;
            for (int hop = 0; hop < 4; hop++) {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(6000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) TVCanales/2.0");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    c = null;
                    if (loc == null) {
                        return null;
                    }
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200) {
                    return null;
                }
                InputStream in = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) {
                        return null;
                    }
                }
                return out.toByteArray();
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private static byte[] readFile(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }
}
