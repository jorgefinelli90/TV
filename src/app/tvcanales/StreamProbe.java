package app.tvcanales;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UnsupportedEncodingException;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verifica si un canal realmente está transmitiendo ANTES de intentar reproducirlo, y recuerda el resultado.
 *
 * Para un stream HLS (.m3u8) hace, como mucho, 3 o 4 pedidos HTTP chicos:
 *   1. baja el manifest (siguiendo redirecciones, incluso http -> https);
 *   2. si es un master, elige una calidad liviana (hasta ~2,5 Mbps) y baja su lista de segmentos;
 *   3. baja los primeros 2 KB de uno de los últimos segmentos (el borde "en vivo").
 * Si algo de eso falla (404, página HTML, sin segmentos, DRM, timeout...) el canal se marca como caído.
 *
 * No depende de Android, así que se prueba en la JVM con un servidor simulado.
 */
public final class StreamProbe {

    public static final int UNKNOWN = 0;
    public static final int ALIVE = 1;
    public static final int DEAD = 2;

    public static final class Result {
        public final boolean alive;
        /** URL que conviene darle al reproductor (la variante elegida o la URL final tras redirecciones). */
        public final String playUrl;
        public final String reason;

        Result(boolean alive, String playUrl, String reason) {
            this.alive = alive;
            this.playUrl = playUrl;
            this.reason = reason;
        }
    }

    public interface Callback {
        void done(Result result);
    }

    // ------------------------------------------------------------------ ajustes

    static final int CONNECT_MS = 3000;
    static final int READ_MS = 4000;
    static final int MAX_REDIRECTS = 5;
    static final int SNIFF_BYTES = 2048;
    static final int MAX_PLAYLIST_BYTES = 512 * 1024;
    /** Calidad máxima que se elige de un master: alcanza para un celular y arranca mucho más rápido. */
    static final long MAX_VARIANT_BANDWIDTH = 2500000L;
    /** Con tantos fallos de red seguidos (sin ninguna respuesta HTTP) se asume que no hay internet. */
    static final int OFFLINE_THRESHOLD = 5;

    static final long ALIVE_TTL = 20L * 60 * 1000;
    static final long DEAD_TTL = 6L * 3600 * 1000;
    static final long SOFT_DEAD_TTL = 30L * 60 * 1000;
    /** Si el chequeo HTTP dio bien pero el reproductor no pudo: puede ser el equipo y no el canal, se reintenta pronto. */
    static final long PLAYER_DEAD_TTL = 30L * 60 * 1000;
    static final long OFFLINE_TTL = 20L * 1000;
    /** Canal de streaming que no está en vivo: puede arrancar en cualquier momento, así que se vuelve a mirar pronto. */
    static final long LIVE_PAGE_DEAD_TTL = 10L * 60 * 1000;

    // ------------------------------------------------------------------ estado

    private static final class Entry {
        final boolean alive;
        final String playUrl;
        final long expires;

        Entry(boolean alive, String playUrl, long expires) {
            this.alive = alive;
            this.playUrl = playUrl;
            this.expires = expires;
        }
    }

    private static final class Fetched {
        final int code;
        final String finalUrl;
        final byte[] data;

        Fetched(int code, String finalUrl, byte[] data) {
            this.code = code;
            this.finalUrl = finalUrl;
            this.data = data;
        }

        String text() {
            try {
                return new String(data, "UTF-8");
            } catch (UnsupportedEncodingException e) {
                return "";
            }
        }
    }

    private static final class Ctx {
        boolean gotResponse;
        boolean softFail;
    }

    private static final class Variant {
        long bandwidth;
        boolean video;
        String uri;
    }

    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<String, Entry>();
    private final HashMap<String, List<Callback>> waiters = new HashMap<String, List<Callback>>();
    private final AtomicInteger consecutiveNetFails = new AtomicInteger();
    private final AtomicInteger sinceSave = new AtomicInteger();
    private final ExecutorService urgentPool;
    private final ExecutorService prefetchPool;
    private final ExecutorService scanPool;
    private final File file;
    private final String userAgent;
    private final int budgetMs;

    public StreamProbe(File persistFile, String userAgent, int budgetMs) {
        this.file = persistFile;
        this.userAgent = userAgent;
        this.budgetMs = budgetMs;
        this.urgentPool = Executors.newFixedThreadPool(3, daemonFactory("probe-urgent"));
        this.prefetchPool = Executors.newFixedThreadPool(3, daemonFactory("probe-prefetch"));
        this.scanPool = Executors.newFixedThreadPool(2, daemonFactory("probe-scan"));
        load();
    }

    private static ThreadFactory daemonFactory(final String name) {
        return new ThreadFactory() {
            private final AtomicInteger n = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name + "-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
    }

    // ------------------------------------------------------------------ API pública

    /** Estado recordado de un canal (respetando el vencimiento). */
    public int state(String url) {
        Entry e = fresh(url);
        if (e == null) {
            return UNKNOWN;
        }
        return e.alive ? ALIVE : DEAD;
    }

    /** URL ya resuelta para reproducir, si este canal se verificó en esta sesión; si no, null. */
    public String playUrl(String url) {
        Entry e = fresh(url);
        return (e != null && e.alive) ? e.playUrl : null;
    }

    public long remainingMs(String url) {
        Entry e = cache.get(url);
        return e == null ? 0 : Math.max(0, e.expires - System.currentTimeMillis());
    }

    public boolean looksOffline() {
        return consecutiveNetFails.get() >= OFFLINE_THRESHOLD;
    }

    public void markAlive(String url, String playUrl) {
        cache.put(url, new Entry(true, playUrl, System.currentTimeMillis() + ALIVE_TTL));
        changes.incrementAndGet();
    }

    /** El reproductor no pudo con este canal aunque el chequeo HTTP dio bien (códec, DRM, bloqueo...). */
    public void markDead(String url) {
        long ttl = Streaming.isLivePage(url) ? Math.min(PLAYER_DEAD_TTL, LIVE_PAGE_DEAD_TTL) : PLAYER_DEAD_TTL;
        cache.put(url, new Entry(false, null, System.currentTimeMillis() + ttl));
        changes.incrementAndGet();
        maybeSave();
    }

    /** Olvida lo que se sabía de un canal (por ejemplo cuando el usuario lo elige a mano: que se pruebe de nuevo). */
    public void forget(String url) {
        if (cache.remove(url) != null) {
            changes.incrementAndGet();
        }
    }

    private final java.util.concurrent.atomic.AtomicInteger changes = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Sube cada vez que cambia lo que se sabe de algún canal. La guía lo compara para redibujarse solo si hace falta
     * (antes se redibujaba entera cada 3 segundos, y en la tele eso se notaba al moverse con el control).
     */
    public int changes() {
        return changes.get();
    }

    /** Verificación de baja prioridad (barrido inicial): usa su propia cola y no demora a los canales vecinos. */
    public void scan(final String url, final Map<String, String> headers) {
        if (fresh(url) != null) {
            return;
        }
        scanPool.execute(new Runnable() {
            @Override
            public void run() {
                if (fresh(url) == null) {
                    probeNow(url, headers);
                }
            }
        });
    }

    /**
     * Verifica un canal en segundo plano. Si ya se sabe, responde enseguida (en el mismo hilo).
     * urgent = true: es el canal que el usuario quiere ver ahora (cola propia, no espera a los de adelanto).
     * El callback se ejecuta en un hilo del pool: si toca la UI hay que pasarlo al hilo principal.
     */
    public void check(final String url, final Map<String, String> headers, boolean urgent, Callback cb) {
        Entry e = fresh(url);
        if (e != null) {
            if (cb != null) {
                cb.done(toResult(e));
            }
            return;
        }
        if (cb != null) {
            synchronized (waiters) {
                List<Callback> list = waiters.get(url);
                if (list == null) {
                    list = new ArrayList<Callback>();
                    waiters.put(url, list);
                }
                list.add(cb);
            }
        }
        (urgent ? urgentPool : prefetchPool).execute(new Runnable() {
            @Override
            public void run() {
                Entry known = fresh(url);
                Result r = known != null ? toResult(known) : probeNow(url, headers);
                List<Callback> list;
                synchronized (waiters) {
                    list = waiters.remove(url);
                }
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        try {
                            list.get(i).done(r);
                        } catch (RuntimeException ignored) {
                            // un callback con problemas no debe matar el hilo
                        }
                    }
                }
            }
        });
    }

    /** Verificación bloqueante (también guarda el resultado en la memoria). */
    public Result probeNow(String url, Map<String, String> headers) {
        // un canal de streaming puede necesitar la página y después un pedido de respaldo: le toca el doble de tiempo
        long deadline = System.currentTimeMillis() + (Streaming.kindOf(url) == Streaming.YOUTUBE ? 3L * budgetMs
                : Streaming.isLivePage(url) ? 2L * budgetMs : budgetMs);
        Ctx ctx = new Ctx();
        Result r;
        try {
            r = doProbe(url, headers == null ? new HashMap<String, String>() : headers, deadline, ctx);
        } catch (IOException ex) {
            // Si nunca hubo una respuesta HTTP, no se sabe si el canal está caído o no hay internet.
            r = new Result(false, null, "red: " + ex.getClass().getSimpleName());
            ctx.softFail = true;
        } catch (RuntimeException ex) {
            r = new Result(false, null, "error: " + ex);
            ctx.softFail = true;
        }

        long ttl;
        if (r.alive) {
            consecutiveNetFails.set(0);
            ttl = ALIVE_TTL;
        } else {
            if (ctx.gotResponse) {
                consecutiveNetFails.set(0);
            } else {
                consecutiveNetFails.incrementAndGet();
            }
            if (consecutiveNetFails.get() >= OFFLINE_THRESHOLD) {
                ttl = OFFLINE_TTL; // probablemente sin internet: que se reintente pronto
            } else {
                ttl = ctx.softFail ? SOFT_DEAD_TTL : DEAD_TTL;
            }
            if (Streaming.isLivePage(url)) {
                ttl = Math.min(ttl, LIVE_PAGE_DEAD_TTL);
            }
        }
        cache.put(url, new Entry(r.alive, r.playUrl, System.currentTimeMillis() + ttl));
        changes.incrementAndGet();
        maybeSave();
        return r;
    }

    // ------------------------------------------------------------------ lógica del chequeo

    private Result doProbe(String url, Map<String, String> headers, long deadline, Ctx ctx) throws IOException {
        if (Streaming.kindOf(url) == Streaming.YOUTUBE) {
            return probeYoutube(url, deadline, ctx);
        }
        if (Streaming.kindOf(url) == Streaming.KICK) {
            return probeKick(url, deadline, ctx);
        }
        if (Streaming.isLivePage(url)) {
            // Página "en vivo" de Twitch: primero se averigua la lista HLS de la transmisión de hoy
            String hls = resolveLive(url, deadline, ctx);
            if (hls == null) {
                return dead(NOT_LIVE);
            }
            return checkStream(hls, new HashMap<String, String>(), deadline, ctx);
        }
        return checkStream(url, headers, deadline, ctx);
    }

    /** Motivo cuando el canal de streaming no está transmitiendo ahora (la app lo muestra distinto que una falla). */
    public static final String NOT_LIVE = "no está en vivo";

    /**
     * YouTube, de lo más liviano y probable a lo menos:
     * 1) la página móvil /live como iPhone (al iPhone YouTube le da el vivo en HLS, y es más chica);
     * 2) si no dijo qué video está en vivo, la página de escritorio como Safari;
     * 3) con el video y la "sesión" de visitante de la página, se le piden los datos del vivo como sus apps (TV, web móvil,
     *    web, Android), una por una.
     * Cada lista que aparece se verifica de verdad (lista + segmento) antes de darla por buena. Lo que contestó cada paso
     * queda en el motivo, para Diagnóstico.
     */
    private Result probeYoutube(String url, long deadline, Ctx ctx) throws IOException {
        StringBuilder notes = new StringBuilder();
        Map<String, String> h = new HashMap<String, String>();
        Streaming.mobileHeaders(h);
        PageScan page = youtubePage(Streaming.mobilePage(url), h, deadline, ctx);
        notes.append("móvil ").append(page.describe());
        if (page.httpCode == 404) {
            return dead("YouTube: el canal no existe (404)");
        }
        if (page.offline) {
            return dead(NOT_LIVE);
        }
        Result last = null;
        if (page.hls != null) {
            last = checkStreamSafe(page.hls, deadline, ctx);
            if (last.alive) {
                return last;
            }
            notes.append(" → ").append(last.reason);
        }
        if (page.videoId == null) {
            Map<String, String> hd = new HashMap<String, String>();
            Streaming.youtubeHeaders(hd);
            PageScan desk = youtubePage(url, hd, deadline, ctx);
            notes.append("; escritorio ").append(desk.describe());
            if (desk.httpCode == 404) {
                return dead("YouTube: el canal no existe (404)");
            }
            if (desk.offline || desk.videoId == null && desk.hls == null) {
                return dead(NOT_LIVE);
            }
            if (desk.hls != null) {
                last = checkStreamSafe(desk.hls, deadline, ctx);
                if (last.alive) {
                    return last;
                }
                notes.append(" → ").append(last.reason);
            }
            page.videoId = desk.videoId;
            if (page.visitorData == null) {
                page.visitorData = desk.visitorData;
            }
        }
        if (page.videoId != null) {
            for (int i = 0; i < Streaming.YT_CLIENTS.length; i++) {
                if (deadline - System.currentTimeMillis() < 1500) {
                    notes.append("; sin tiempo");
                    break;
                }
                String version = i == Streaming.YT_MWEB ? page.clientVersion : null;
                String[] got;
                try {
                    got = youtubeApiHls(i, page.videoId, page.visitorData, version, deadline, ctx);
                } catch (IOException e) {
                    notes.append("; ").append(Streaming.YT_CLIENT_LABELS[i]).append(" red");
                    continue;
                }
                notes.append("; ").append(Streaming.YT_CLIENT_LABELS[i]).append(' ').append(got[1]);
                if (got[0] == null) {
                    continue;
                }
                Result r = checkStreamSafe(got[0], deadline, ctx);
                if (r.alive) {
                    return r;
                }
                notes.append(" → ").append(r.reason);
                last = r;
            }
        }
        return dead("YouTube: en vivo, pero no dio la lista HLS [" + notes + "]");
    }

    private Result checkStreamSafe(String hls, long deadline, Ctx ctx) {
        try {
            return checkStream(hls, new HashMap<String, String>(), deadline, ctx);
        } catch (IOException e) {
            return dead("red: " + e.getClass().getSimpleName());
        }
    }

    /** {lista HLS del vivo o null, resumen de lo que contestó} según la app [client] de YouTube. */
    private String[] youtubeApiHls(int client, String videoId, String visitorData, String version, long deadline,
                                   Ctx ctx) throws IOException {
        Map<String, String> h = new HashMap<String, String>();
        Streaming.youtubeClientHeaders(client, h, visitorData, version);
        Fetched f = post(Streaming.youtubeApi, h, Streaming.youtubePlayerRequest(client, videoId, visitorData, version),
                deadline, ctx, 1024 * 1024);
        if (f.code != 200) {
            return new String[] {null, "HTTP " + f.code};
        }
        String text = f.text();
        String hls = Streaming.youtubeHls(text);
        return new String[] {hls, hls != null ? "con HLS" : Streaming.playabilitySummary(text) + " sin HLS"};
    }

    /** Verifica un stream común (HLS o directo). */
    private Result checkStream(String url, Map<String, String> headers, long deadline, Ctx ctx) throws IOException {
        Fetched f = fetch(url, headers, false, deadline, ctx);
        if (f.code != 200) {
            return dead("HTTP " + f.code);
        }
        if (!looksLikeM3u(f.data)) {
            return checkRaw(f);
        }

        String text = f.text();
        if (text.indexOf("#EXT-X-STREAM-INF") < 0) {
            Result r = checkMedia(text, f.finalUrl, headers, deadline, ctx);
            return r.alive ? new Result(true, f.finalUrl, "ok") : r;
        }

        // Master playlist: elegir una calidad liviana
        boolean[] separateAudio = new boolean[1];
        List<Variant> variants = parseMaster(text, separateAudio);
        if (variants.isEmpty()) {
            return dead("master sin variantes");
        }
        List<Variant> order = chooseOrder(variants);

        IOException lastError = null;
        String lastReason = "sin variantes";
        for (int i = 0; i < order.size(); i++) {
            String variantUrl = resolve(f.finalUrl, order.get(i).uri);
            Fetched vf;
            try {
                vf = fetch(variantUrl, headers, false, deadline, ctx);
            } catch (IOException e) {
                lastError = e;
                continue;
            }
            if (vf.code != 200 || !looksLikeM3u(vf.data)) {
                lastReason = "variante HTTP " + vf.code;
                continue;
            }
            Result r = checkMedia(vf.text(), vf.finalUrl, headers, deadline, ctx);
            if (r.alive) {
                // Si el audio viene en una lista aparte, reproducir la variante sola dejaría el video mudo.
                return new Result(true, separateAudio[0] ? f.finalUrl : vf.finalUrl, "ok");
            }
            lastReason = r.reason;
        }
        if (lastError != null && lastReason.equals("sin variantes")) {
            throw lastError;
        }
        return dead(lastReason);
    }

    /** Stream que no es una lista M3U8 (por ejemplo MPEG-TS directo): alcanza con que mande datos. */
    private Result checkRaw(Fetched f) {
        String lowerUrl = f.finalUrl.toLowerCase();
        int q = lowerUrl.indexOf('?');
        String path = q >= 0 ? lowerUrl.substring(0, q) : lowerUrl;
        if (path.endsWith(".mpd")) {
            return dead("DASH no soportado");
        }
        if (f.data.length < 100) {
            return dead("respuesta vacía");
        }
        int first = firstNonSpace(f.data);
        if (first == '<' || first == '{') {
            return dead("no es video (HTML/JSON)");
        }
        return new Result(true, f.finalUrl, "ok (directo)");
    }

    private Result checkMedia(String text, String baseUrl, Map<String, String> headers,
                              long deadline, Ctx ctx) throws IOException {
        if (text.indexOf("METHOD=SAMPLE-AES") >= 0 || text.toLowerCase().indexOf("widevine") >= 0
                || text.indexOf("skd://") >= 0) {
            return dead("DRM no soportado");
        }
        List<String> segments = new ArrayList<String>();
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() > 0 && !line.startsWith("#")) {
                segments.add(line);
            }
        }
        if (segments.isEmpty()) {
            return dead("sin segmentos");
        }
        // Anteúltimo segmento: ya está publicado completo y es del borde en vivo (los viejos suelen dar 404).
        String segUrl = resolve(baseUrl, segments.get(Math.max(0, segments.size() - 2)));
        Fetched sf = fetch(segUrl, headers, true, deadline, ctx);
        if (sf.code == 200 || sf.code == 206) {
            if (sf.data.length < 100) {
                return dead("segmento vacío");
            }
            if (firstNonSpace(sf.data) == '<') {
                return dead("segmento es una página HTML");
            }
            return new Result(true, baseUrl, "ok");
        }
        if (sf.code == 400 || sf.code == 405 || sf.code == 416 || sf.code == 501) {
            return new Result(true, baseUrl, "ok (el servidor no acepta Range)");
        }
        return dead("segmento HTTP " + sf.code);
    }

    private static Result dead(String reason) {
        return new Result(false, null, reason);
    }

    // ------------------------------------------------------------------ master / variantes

    private static List<Variant> parseMaster(String text, boolean[] separateAudio) {
        List<Variant> out = new ArrayList<Variant>();
        String[] lines = text.split("\r?\n");
        String pending = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) {
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA:")) {
                if (line.indexOf("TYPE=AUDIO") >= 0 && line.indexOf("URI=") >= 0) {
                    separateAudio[0] = true;
                }
            } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pending = line;
            } else if (!line.startsWith("#") && pending != null) {
                Variant v = new Variant();
                v.uri = line;
                long bw = intAttr(pending, "BANDWIDTH");
                v.bandwidth = bw > 0 ? bw : intAttr(pending, "AVERAGE-BANDWIDTH");
                String up = pending.toUpperCase();
                v.video = up.indexOf("RESOLUTION=") >= 0 || up.indexOf("AVC1") >= 0 || up.indexOf("HVC1") >= 0
                        || up.indexOf("HEV1") >= 0 || up.indexOf("VP09") >= 0 || up.indexOf("AV01") >= 0
                        || up.indexOf("MP4V") >= 0;
                out.add(v);
                pending = null;
            }
        }
        return out;
    }

    /** Primero la mejor calidad que no pase de MAX_VARIANT_BANDWIDTH, y de respaldo la más liviana. */
    private static List<Variant> chooseOrder(List<Variant> all) {
        List<Variant> pool = new ArrayList<Variant>();
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).video) {
                pool.add(all.get(i));
            }
        }
        if (pool.isEmpty()) {
            pool = all;
        }
        Variant best = null;
        Variant lowest = null;
        for (int i = 0; i < pool.size(); i++) {
            Variant v = pool.get(i);
            if (lowest == null || v.bandwidth < lowest.bandwidth) {
                lowest = v;
            }
            if (v.bandwidth <= MAX_VARIANT_BANDWIDTH && (best == null || v.bandwidth > best.bandwidth)) {
                best = v;
            }
        }
        if (best == null) {
            best = lowest;
        }
        List<Variant> order = new ArrayList<Variant>();
        order.add(best);
        if (lowest != best) {
            order.add(lowest);
        }
        return order;
    }

    /** Número de un atributo tipo CLAVE=123 (sin confundir BANDWIDTH con AVERAGE-BANDWIDTH). */
    private static long intAttr(String line, String key) {
        int from = 0;
        while (true) {
            int i = line.indexOf(key + "=", from);
            if (i < 0) {
                return 0;
            }
            char before = i == 0 ? ':' : line.charAt(i - 1);
            if (before == ':' || before == ',') {
                int p = i + key.length() + 1;
                long n = 0;
                boolean any = false;
                while (p < line.length() && Character.isDigit(line.charAt(p))) {
                    n = n * 10 + (line.charAt(p) - '0');
                    p++;
                    any = true;
                }
                return any ? n : 0;
            }
            from = i + 1;
        }
    }

    // ------------------------------------------------------------------ canales de streaming

    /** Lista HLS de la transmisión en vivo de una página de Twitch; null si no está en vivo. */
    private String resolveLive(String url, long deadline, Ctx ctx) throws IOException {
        int kind = Streaming.kindOf(url);
        if (kind == Streaming.TWITCH) {
            String login = Streaming.twitchLogin(url);
            Map<String, String> h = new HashMap<String, String>();
            Streaming.twitchHeaders(h);
            Fetched f = post(Streaming.twitchGql, h, Streaming.twitchTokenRequest(login), deadline, ctx);
            if (f.code != 200) {
                return null;
            }
            String[] tok = Streaming.twitchToken(f.text());
            return tok == null ? null : Streaming.twitchHls(login, tok[0], tok[1]);
        }
        return null;
    }

    /**
     * Kick: los datos públicos del canal dicen si está en vivo y cuál es su lista HLS. Si Kick no contesta bien (por
     * ejemplo, su protección contra robots devuelve 403), queda el motivo en Diagnóstico en vez de "no está en vivo".
     */
    private Result probeKick(String url, long deadline, Ctx ctx) throws IOException {
        Map<String, String> h = new HashMap<String, String>();
        Streaming.kickHeaders(h);
        Fetched f = getSmall(Streaming.kickChannelApi(Streaming.kickSlug(url)), h, deadline, ctx, 256 * 1024);
        if (f.code == 404) {
            return dead("Kick: el canal no existe (404)");
        }
        if (f.code != 200) {
            return dead("Kick: HTTP " + f.code + (f.code == 403 || f.code == 429 ? " (Kick frenó el pedido)" : ""));
        }
        String hls = Streaming.kickHls(f.text());
        if (hls == null) {
            String t = f.text().trim();
            return dead(t.startsWith("{") ? NOT_LIVE : "Kick: respuesta inesperada");
        }
        return checkStream(hls, new HashMap<String, String>(), deadline, ctx);
    }

    /** Lo que se sacó de la página /live de YouTube. */
    static final class PageScan {
        int httpCode;
        String hls;
        String videoId;
        String visitorData;
        String clientVersion;
        boolean offline;
        int bytes;

        String describe() {
            if (httpCode != 200) {
                return "HTTP " + httpCode;
            }
            return (bytes / 1024) + " KB" + (hls != null ? ", con HLS" : ", sin HLS") + (videoId != null ? ", video " + videoId : ", sin video")
                    + (visitorData != null ? "" : ", sin sesión");
        }
    }

    /**
     * Lee la página de YouTube de a poco y corta apenas aparece la lista HLS (o apenas se ve que no hay vivo), para no
     * bajar el megabyte entero.
     */
    private PageScan youtubePage(String url, Map<String, String> headers, long deadline, Ctx ctx) throws IOException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 250) {
                throw new SocketTimeoutException("se acabó el tiempo del chequeo");
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout((int) Math.min(CONNECT_MS, remaining));
                c.setReadTimeout((int) Math.min(READ_MS, remaining));
                c.setRequestProperty("Accept-Encoding", "identity");
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                int code = c.getResponseCode();
                ctx.gotResponse = true;
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.length() == 0) {
                        PageScan none = new PageScan();
                        none.httpCode = code;
                        return none;
                    }
                    current = resolve(current, loc);
                    continue;
                }
                if (code != 200) {
                    PageScan none = new PageScan();
                    none.httpCode = code;
                    return none;
                }
                PageScan ps = scanPage(new InputStreamReader(c.getInputStream(), "UTF-8"), deadline);
                ps.httpCode = code;
                return ps;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("demasiadas redirecciones");
    }

    /**
     * Busca en el texto que va llegando la lista HLS y el video en vivo; corta apenas aparece la lista o apenas se ve que
     * no hay vivo.
     */
    static PageScan scanPage(java.io.Reader in, long deadline) throws IOException {
        PageScan ps = new PageScan();
        StringBuilder page = new StringBuilder(64 * 1024);
        char[] buf = new char[8192];
        int from = 0;
        while (page.length() < Streaming.MAX_PAGE_BYTES) {
            if (System.currentTimeMillis() > deadline) {
                throw new SocketTimeoutException("se acabó el tiempo del chequeo");
            }
            int n = in.read(buf);
            if (n < 0) {
                break;
            }
            page.append(buf, 0, n);
            ps.bytes = page.length();
            // solo se revisa lo nuevo (con un margen por si la clave quedó cortada entre dos pedazos)
            CharSequence tail = page.subSequence(Math.max(0, from - 8192), page.length());
            if (ps.videoId == null) {
                ps.videoId = Streaming.youtubeVideoId(tail);
            }
            if (ps.visitorData == null) {
                ps.visitorData = Streaming.youtubeVisitorData(tail);
            }
            if (ps.clientVersion == null) {
                ps.clientVersion = Streaming.youtubeClientVersion(tail);
            }
            String hls = Streaming.youtubeHls(tail);
            if (hls != null) {
                ps.hls = hls;
                return ps;
            }
            if (Streaming.youtubeOffline(tail)) {
                ps.offline = true;
                return ps;
            }
            from = page.length();
        }
        return ps;
    }

    private Fetched post(String url, Map<String, String> headers, String body, long deadline, Ctx ctx)
            throws IOException {
        return post(url, headers, body, deadline, ctx, 64 * 1024);
    }

    private Fetched post(String url, Map<String, String> headers, String body, long deadline, Ctx ctx, int maxBytes)
            throws IOException {
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 250) {
            throw new SocketTimeoutException("se acabó el tiempo del chequeo");
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout((int) Math.min(CONNECT_MS, remaining));
            c.setReadTimeout((int) Math.min(READ_MS, remaining));
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Accept-Encoding", "identity");
            for (Map.Entry<String, String> e : headers.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
            byte[] data = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(data.length);
            java.io.OutputStream os = c.getOutputStream();
            try {
                os.write(data);
            } finally {
                os.close();
            }
            int code = c.getResponseCode();
            ctx.gotResponse = true;
            if (code >= 400) {
                return new Fetched(code, url, new byte[0]);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0 && out.size() < maxBytes) {
                out.write(buf, 0, n);
            }
            return new Fetched(code, url, out.toByteArray());
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ HTTP

    /** GET de una respuesta chica (JSON de una API) leída completa, hasta [maxBytes]. Sigue redirecciones. */
    private Fetched getSmall(String url, Map<String, String> headers, long deadline, Ctx ctx, int maxBytes)
            throws IOException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 250) {
                throw new SocketTimeoutException("se acabó el tiempo del chequeo");
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout((int) Math.min(CONNECT_MS, remaining));
                c.setReadTimeout((int) Math.min(READ_MS, remaining));
                c.setRequestProperty("Accept-Encoding", "identity");
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                int code = c.getResponseCode();
                ctx.gotResponse = true;
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.length() == 0) {
                        return new Fetched(code, current, new byte[0]);
                    }
                    current = resolve(current, loc);
                    continue;
                }
                if (code >= 400) {
                    return new Fetched(code, current, new byte[0]);
                }
                InputStream in = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while (out.size() < maxBytes && (n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                return new Fetched(code, current, out.toByteArray());
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("demasiadas redirecciones");
    }

    private Fetched fetch(String url, Map<String, String> headers, boolean rangeOnly,
                          long deadline, Ctx ctx) throws IOException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 250) {
                throw new SocketTimeoutException("se acabó el tiempo del chequeo");
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout((int) Math.min(CONNECT_MS, remaining));
                c.setReadTimeout((int) Math.min(READ_MS, remaining));
                c.setRequestProperty("User-Agent", userAgent);
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Encoding", "identity");
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    c.setRequestProperty(h.getKey(), h.getValue());
                }
                if (rangeOnly) {
                    c.setRequestProperty("Range", "bytes=0-" + (SNIFF_BYTES - 1));
                }
                int code = c.getResponseCode();
                ctx.gotResponse = true;

                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.length() == 0) {
                        return new Fetched(code, current, new byte[0]);
                    }
                    current = resolve(current, loc);
                    continue;
                }
                if (code >= 400) {
                    return new Fetched(code, current, new byte[0]);
                }
                return new Fetched(code, current, readBody(c.getInputStream(), rangeOnly));
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("demasiadas redirecciones");
    }

    private static byte[] readBody(InputStream in, boolean rangeOnly) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        // Fase 1: unos bytes para saber qué es
        while (total < SNIFF_BYTES) {
            int n = in.read(buf, 0, Math.min(buf.length, SNIFF_BYTES - total));
            if (n < 0) {
                return out.toByteArray();
            }
            out.write(buf, 0, n);
            total += n;
        }
        if (rangeOnly || !looksLikeM3u(out.toByteArray())) {
            return out.toByteArray(); // segmento o stream directo: no hace falta bajar más
        }
        // Fase 2: es una lista M3U8, se lee completa (con tope)
        while (total < MAX_PLAYLIST_BYTES) {
            int n = in.read(buf, 0, Math.min(buf.length, MAX_PLAYLIST_BYTES - total));
            if (n < 0) {
                break;
            }
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private static int firstNonSpace(byte[] data) {
        int i = 0;
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < data.length && (data[i] == ' ' || data[i] == '\t' || data[i] == '\r' || data[i] == '\n')) {
            i++;
        }
        return i < data.length ? (data[i] & 0xFF) : -1;
    }

    static boolean looksLikeM3u(byte[] data) {
        int i = 0;
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < data.length && (data[i] == ' ' || data[i] == '\t' || data[i] == '\r' || data[i] == '\n')) {
            i++;
        }
        byte[] tag = new byte[] {'#', 'E', 'X', 'T', 'M', '3', 'U'};
        if (data.length - i < tag.length) {
            return false;
        }
        for (int k = 0; k < tag.length; k++) {
            if (data[i + k] != tag[k]) {
                return false;
            }
        }
        return true;
    }

    static String resolve(String base, String ref) {
        try {
            return new URL(new URL(base), ref).toString();
        } catch (MalformedURLException e) {
            return ref;
        }
    }

    // ------------------------------------------------------------------ memoria / disco

    private Entry fresh(String url) {
        Entry e = cache.get(url);
        if (e == null) {
            return null;
        }
        if (e.expires <= System.currentTimeMillis()) {
            if (cache.remove(url) != null) {
                changes.incrementAndGet(); // venció: pasa a "sin probar", la guía tiene que dejar de mostrarlo caído
            }
            return null;
        }
        if (e.alive && e.playUrl == null && Streaming.isLivePage(url)) {
            return null; // sin la lista HLS resuelta no hay qué reproducir: hay que volver a averiguarla
        }
        return e;
    }

    private static Result toResult(Entry e) {
        return new Result(e.alive, e.playUrl, e.alive ? "ok (recordado)" : "caído (recordado)");
    }

    private void maybeSave() {
        if (sinceSave.incrementAndGet() >= 25) {
            sinceSave.set(0);
            save();
        }
    }

    /** Guarda en disco lo que se sabe (solo estado y vencimiento, no las URLs resueltas). */
    public synchronized void save() {
        if (file == null) {
            return;
        }
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
            try {
                long now = System.currentTimeMillis();
                for (Map.Entry<String, Entry> e : cache.entrySet()) {
                    Entry v = e.getValue();
                    if (v.expires > now) {
                        w.write((v.alive ? "A" : "D") + "\t" + v.expires + "\t" + e.getKey() + "\n");
                    }
                }
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
            // no es grave: se vuelve a verificar
        }
    }

    private void load() {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            try {
                long now = System.currentTimeMillis();
                String line;
                while ((line = r.readLine()) != null) {
                    String[] p = line.split("\t", 3);
                    if (p.length == 3) {
                        long exp = Long.parseLong(p[1]);
                        if (exp > now) {
                            cache.put(p[2], new Entry(p[0].equals("A"), null, exp));
                        }
                    }
                }
            } finally {
                r.close();
            }
        } catch (IOException ignored) {
        } catch (NumberFormatException ignored) {
        }
    }
}
