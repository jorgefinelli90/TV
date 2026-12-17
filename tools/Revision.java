import app.tvcanales.ChannelOrder;
import app.tvcanales.M3u;
import app.tvcanales.Nightly;
import app.tvcanales.RemoteHealth;
import app.tvcanales.Sources;
import app.tvcanales.StreamProbe;
import app.tvcanales.Streaming;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * La revisión nocturna (la corre .github/workflows/revision-nocturna.yml). Arma la misma lista de canales que la app
 * (lista principal + todas las fuentes), prueba cada señal con el mismo chequeo que usa la app (StreamProbe) y escribe
 * health.json y canales.m3u en la carpeta de salida.
 *
 * Uso: java -cp out Revision carpeta-de-salida [health.json-anterior]
 */
public class Revision {
    static final String PLAYLIST_URL = "https://iptv-org.github.io/iptv/languages/spa.m3u";
    static final int THREADS = 32;
    static final int BUDGET_MS = 10000;

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "salida");
        out.mkdirs();
        String prevJson = null;
        if (args.length > 1 && new File(args[1]).isFile()) {
            prevJson = new String(Files.readAllBytes(new File(args[1]).toPath()), "UTF-8");
        }
        long t0 = System.currentTimeMillis();

        // 1) la misma lista que arma la app
        List<M3u.Channel> base = ChannelOrder.arrange(M3u.parse(get(System.getProperty("playlist", PLAYLIST_URL)))).channels;
        System.out.println("Lista principal: " + base.size());
        List<List<M3u.Channel>> extras = new ArrayList<List<M3u.Channel>>();
        for (Sources.Source s : Sources.ALL) {
            try {
                List<M3u.Channel> l = Sources.parse(s, get(s.url));
                extras.add(l);
                System.out.println(s.label + " (" + s.id + "): " + l.size());
            } catch (Exception e) {
                System.out.println(s.label + " (" + s.id + "): no se pudo bajar (" + e + ")");
            }
        }
        List<M3u.Channel> all = Streaming.withStreaming(Streaming.withLiveNews(Sources.unify(Sources.merge(base, extras))));
        System.out.println("Canales unificados: " + all.size());

        // 2) cada señal una vez (sin las páginas en vivo de YouTube, Twitch y Kick)
        final Map<String, Map<String, String>> urls = new LinkedHashMap<String, Map<String, String>>();
        for (M3u.Channel c : all) {
            List<M3u.Channel> vs = new ArrayList<M3u.Channel>();
            vs.add(c);
            vs.addAll(c.alts);
            for (M3u.Channel v : vs) {
                if (!Streaming.isLivePage(v.url) && !urls.containsKey(v.url)) {
                    urls.put(v.url, v.headers);
                }
            }
        }
        int limit = Integer.getInteger("limit", 0); // para probar el programa con pocas señales
        if (limit > 0 && urls.size() > limit) {
            List<String> keep = new ArrayList<String>(urls.keySet()).subList(0, limit);
            urls.keySet().retainAll(new java.util.HashSet<String>(keep));
        }
        System.out.println("Señales a probar: " + urls.size());

        final StreamProbe probe = new StreamProbe(new File(out, ".probe.tmp"), "stagefright/1.2 (Linux;Android 12)", BUDGET_MS);
        final Map<String, String> kinds = Collections.synchronizedMap(new HashMap<String, String>());
        final Map<String, String> kindByUrl = Collections.synchronizedMap(new HashMap<String, String>());
        final Map<String, Integer> reasons = Collections.synchronizedMap(new HashMap<String, Integer>());
        final AtomicInteger done = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        for (final Map.Entry<String, Map<String, String>> e : urls.entrySet()) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    StreamProbe.Result r;
                    try {
                        r = probe.probeNow(e.getKey(), e.getValue());
                    } catch (RuntimeException ex) {
                        r = null;
                    }
                    boolean alive = r != null && r.alive;
                    String reason = r == null ? "error interno" : r.reason;
                    String k = Nightly.kind(alive, reason);
                    kinds.put(RemoteHealth.key(e.getKey()), k);
                    kindByUrl.put(e.getKey(), k);
                    if (!alive) {
                        synchronized (reasons) {
                            Integer n = reasons.get(reason);
                            reasons.put(reason, n == null ? 1 : n + 1);
                        }
                    }
                    int n = done.incrementAndGet();
                    if (n % 500 == 0) {
                        System.out.println("  " + n + " de " + urls.size());
                    }
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(3, TimeUnit.HOURS);

        // 3) estado de cada señal, con las noches seguidas que lleva desaparecida
        Map<String, Integer> streak = Nightly.streaks(Nightly.parseStreaks(prevJson), kinds);
        Map<String, String> status = new HashMap<String, String>();
        int ok = 0;
        int dead = 0;
        int unstable = 0;
        for (Map.Entry<String, String> e : kinds.entrySet()) {
            Integer s = streak.get(e.getKey());
            String st = Nightly.status(e.getValue(), s == null ? 0 : s);
            status.put(e.getKey(), st);
            if (st.equals("OK")) {
                ok++;
            } else if (st.equals("DEAD")) {
                dead++;
            } else {
                unstable++;
            }
        }
        Map<String, String> statusByUrl = new HashMap<String, String>();
        for (Map.Entry<String, String> e : kindByUrl.entrySet()) {
            statusByUrl.put(e.getKey(), status.get(RemoteHealth.key(e.getKey())));
        }
        long checked = System.currentTimeMillis();
        write(new File(out, "health.json"), Nightly.toJson(checked, status, streak, ok, dead, unstable));
        SimpleDateFormat f = new SimpleDateFormat("d/M/yyyy HH:mm", new Locale("es", "AR"));
        f.setTimeZone(TimeZone.getTimeZone("America/Argentina/Buenos_Aires"));
        String when = f.format(new Date(checked));
        write(new File(out, "canales.m3u"), Nightly.toM3u(all, statusByUrl, when));

        StringBuilder md = new StringBuilder();
        md.append("# Revisión nocturna de TV Canales\n\n");
        md.append("Revisión del ").append(when).append(" (hora argentina), en ")
                .append((checked - t0) / 60000).append(" minutos.\n\n");
        md.append("- Canales: ").append(all.size()).append("\n- Señales probadas: ").append(urls.size()).append('\n');
        md.append("- Andan: ").append(ok).append("\n- Caídas (desaparecidas ").append(Nightly.NIGHTS)
                .append(" noches seguidas, la app las oculta): ").append(dead).append('\n');
        md.append("- Inestables o bloqueadas desde afuera de la Argentina (la app no las oculta): ").append(unstable)
                .append("\n\n");
        md.append("Lista para cualquier reproductor IPTV (por ejemplo, en un iPhone): ").append(Nightly.M3U_URL).append("\n\n");
        md.append("## Motivos de las fallas\n\n");
        List<Map.Entry<String, Integer>> rs = new ArrayList<Map.Entry<String, Integer>>(reasons.entrySet());
        Collections.sort(rs, new java.util.Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        for (Map.Entry<String, Integer> e : rs) {
            md.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        }
        write(new File(out, "README.md"), md.toString());
        new File(out, ".probe.tmp").delete();
        System.out.println(md);
        System.exit(0);
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "TVCanales-revision/1");
        try {
            if (c.getResponseCode() != 200) {
                throw new Exception("HTTP " + c.getResponseCode());
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) >= 0) {
                o.write(buf, 0, n);
            }
            return o.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    static void write(File f, String text) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(text.getBytes("UTF-8"));
        } finally {
            o.close();
        }
    }
}
