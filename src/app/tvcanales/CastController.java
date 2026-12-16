package app.tvcanales;

import java.io.IOException;
import java.net.URL;
import java.util.Locale;
import java.util.Map;

/**
 * Une el cliente de Chromecast con el servidor de video. Hay una sola transmisión a la vez y vive en el
 * proceso (no en la pantalla), así sigue andando aunque la app pase a segundo plano.
 * Los avisos llegan en hilos propios: quien escucha tiene que pasarlos al hilo principal.
 */
public final class CastController {

    public interface Listener {
        void onReady(String deviceName);

        void onPlaying();

        void onLoadFailed(String why);

        void onVolume(float level);

        void onClosed(String reason);
    }

    private static final CastController SHARED = new CastController();

    public static CastController shared() {
        return SHARED;
    }

    private CastTarget client;
    private StreamProxy proxy;
    private String deviceName = "";
    private boolean ready;
    private String lastUrl;
    private volatile Listener listener;
    private volatile Runnable closeHook;

    // TVs con DLNA: se prueba primero el flujo MPEG-TS continuo y, si la TV no lo acepta, el HLS (o al revés)
    private boolean dlnaTs = true;
    private boolean dlnaSwitched;
    private boolean everPlayed;
    private Map<String, String> lastHeaders;
    private String lastTitle;

    /** Quién recibe los avisos (la pantalla). null = nadie. */
    public void setListener(Listener l) {
        listener = l;
    }

    /** Se ejecuta cuando la transmisión termina por cualquier motivo (lo usa el servicio para apagarse). */
    public void setCloseHook(Runnable r) {
        closeHook = r;
    }

    public synchronized boolean isConnected() {
        return client != null;
    }

    public synchronized boolean isReady() {
        return client != null && ready && client.isReady();
    }

    /** Último canal enviado (para retomarlo si se vuelve a abrir la app). */
    public synchronized String lastUrl() {
        return lastUrl;
    }

    public synchronized String deviceName() {
        return deviceName;
    }

    /** Se conecta al Chromecast. El resultado llega por onReady / onClosed. */
    public synchronized void connect(String host, int port, String name) {
        begin(host, name, new CastClient(host, port, newListener()));
    }

    /** Se conecta a una TV por DLNA / UPnP. El resultado llega por onReady / onClosed. */
    public synchronized void connectDlna(String name, String avUrl, String avType, String rcUrl, String rcType) {
        String host = avUrl;
        try {
            host = new URL(avUrl).getHost();
        } catch (IOException ignored) {
        }
        dlnaTs = true;
        dlnaSwitched = false;
        everPlayed = false;
        begin(host, name, new DlnaClient(avUrl, avType, rcUrl, rcType, newListener()));
    }

    private synchronized void begin(String host, String name, CastTarget target) {
        teardown(false);
        deviceName = name == null || name.length() == 0 ? host : name;
        proxy = new StreamProxy();
        try {
            proxy.start();
        } catch (IOException e) {
            proxy = null;
            Listener l = listener;
            if (l != null) {
                l.onClosed("No se pudo iniciar el servidor de video del celular");
            }
            return;
        }
        client = target;
        ready = false;
        lastUrl = null;
        target.start();
    }

    private CastClient.Listener newListener() {
        return new CastClient.Listener() {
            @Override
            public void onReady() {
                markReady();
                Listener l = listener;
                if (l != null) {
                    l.onReady(deviceName());
                }
            }

            @Override
            public void onMedia(String state, String idleReason) {
                Listener l = listener;
                if ("PLAYING".equals(state)) {
                    synchronized (CastController.this) {
                        everPlayed = true;
                    }
                    if (l != null) {
                        l.onPlaying();
                    }
                }
            }

            @Override
            public void onLoadFailed(String why) {
                if (retryOtherDlnaMode()) {
                    return;
                }
                Listener l = listener;
                if (l != null) {
                    l.onLoadFailed(why);
                }
            }

            @Override
            public void onVolume(float level, boolean muted) {
                Listener l = listener;
                if (l != null) {
                    l.onVolume(muted ? 0f : level);
                }
            }

            @Override
            public void onClosed(String reason) {
                closedByPeer(reason);
            }
        };
    }

    /** Si una TV no pudo con el primer canal que se le mandó, se prueba una vez con el otro formato. */
    private synchronized boolean retryOtherDlnaMode() {
        if (!(client instanceof DlnaClient) || dlnaSwitched || everPlayed || lastUrl == null) {
            return false;
        }
        dlnaSwitched = true;
        dlnaTs = !dlnaTs;
        return play(lastUrl, lastHeaders, lastTitle);
    }

    /** Solo para saber qué formato se está usando con una TV (pruebas / información). */
    public synchronized boolean dlnaUsesTs() {
        return dlnaTs;
    }

    private synchronized void markReady() {
        ready = true;
    }

    private void closedByPeer(String reason) {
        synchronized (this) {
            teardown(false);
        }
        Listener l = listener;
        if (l != null) {
            l.onClosed(reason);
        }
        Runnable hook = closeHook;
        if (hook != null) {
            hook.run();
        }
    }

    /**
     * Manda un canal al Chromecast. Devuelve false si todavía no hay conexión lista.
     * Se le pasa la dirección original: el servidor del celular se encarga del resto.
     */
    public synchronized boolean play(String url, Map<String, String> headers, String title) {
        if (client == null || proxy == null) {
            return false;
        }
        String me = client.localAddress();
        if (me == null) {
            return false;
        }
        lastUrl = url;
        lastHeaders = headers;
        lastTitle = title;
        if (client instanceof DlnaClient) {
            String type = contentTypeFor(url);
            boolean hls = type.equals("application/x-mpegURL");
            if (dlnaTs || !hls) { // flujo continuo (o el canal ya es TS / MP4 directo)
                if (hls) {
                    client.load(proxy.publishTs(url, headers, me), StreamProxy.TS_TYPE, title);
                } else {
                    client.load(proxy.publish(url, headers, me), type, title);
                }
            } else {
                client.load(proxy.publishHls(url, headers, me), "application/vnd.apple.mpegurl", title);
            }
            return true;
        }
        String served = proxy.publish(url, headers, me);
        client.load(served, contentTypeFor(url), title);
        return true;
    }

    static String contentTypeFor(String url) {
        String path;
        try {
            path = new URL(url).getPath().toLowerCase(Locale.ROOT);
        } catch (IOException e) {
            path = url.toLowerCase(Locale.ROOT);
        }
        if (path.endsWith(".ts")) {
            return "video/mp2t";
        }
        if (path.endsWith(".mp4")) {
            return "video/mp4";
        }
        return "application/x-mpegURL";
    }

    /** Sube o baja el volumen del Chromecast (delta en pasos de 0 a 1). Devuelve el nuevo nivel o -1. */
    public synchronized float changeVolume(float delta) {
        if (client == null || !client.isReady()) {
            return -1f;
        }
        float cur = client.volume();
        if (cur < 0f) {
            if (client instanceof DlnaClient) {
                return -1f; // esta TV no dice su volumen: no se toca a ciegas
            }
            cur = 0.5f;
        }
        float next = Math.max(0f, Math.min(1f, cur + delta));
        client.setVolume(next);
        return next;
    }

    /** Termina la transmisión: cierra la app del Chromecast y apaga el servidor. */
    public void stop() {
        synchronized (this) {
            if (client == null) {
                return;
            }
            teardown(true);
        }
        Listener l = listener; // también cuando se corta desde la notificación: que la pantalla se entere
        if (l != null) {
            l.onClosed("Transmisión detenida");
        }
        Runnable hook = closeHook;
        if (hook != null) {
            hook.run();
        }
    }

    private void teardown(boolean politely) {
        CastTarget c = client;
        client = null;
        ready = false;
        if (c != null) {
            if (politely) {
                c.stop();
            } else {
                c.shutdown();
            }
        }
        if (proxy != null) {
            proxy.stop();
            proxy = null;
        }
    }
}
