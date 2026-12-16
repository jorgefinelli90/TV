package app.tvcanales;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Busca en la red televisores y otros reproductores que acepten video por DLNA / UPnP ("MediaRenderer").
 * Es lo que usan las TVs Samsung, LG, Philips, Sony, etc. que no son Chromecast.
 * Manda un M-SEARCH por multicast, lee el descriptor XML de cada respuesta y se queda con los que tienen
 * servicio AVTransport. Los avisos llegan en hilos propios.
 */
public final class SsdpDiscovery {

    public static final class Found {
        public final String name;
        public final String host;
        public final String avUrl;
        public final String avType;
        public final String rcUrl; // volumen (puede ser null)
        public final String rcType;

        Found(String name, String host, String avUrl, String avType, String rcUrl, String rcType) {
            this.name = name;
            this.host = host;
            this.avUrl = avUrl;
            this.avType = avType;
            this.rcUrl = rcUrl;
            this.rcType = rcType;
        }
    }

    public interface Listener {
        void onFound(Found f);
    }

    static final String GROUP = "239.255.255.250";
    static final int PORT = 1900;
    private static final String[] TARGETS = {
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:schemas-upnp-org:service:AVTransport:1",
    };

    private final Listener listener;
    private final String group;
    private final int port;
    private final InetAddress iface;
    private final Set<String> seen = new HashSet<String>();
    private volatile boolean active;
    private MulticastSocket socket;
    private ExecutorService fetcher;

    public SsdpDiscovery(Listener listener, InetAddress iface) {
        this(listener, GROUP, PORT, iface);
    }

    /** group/port se pueden cambiar para las pruebas. iface = interfaz Wi-Fi (o null para la de siempre). */
    public SsdpDiscovery(Listener listener, String group, int port, InetAddress iface) {
        this.listener = listener;
        this.group = group;
        this.port = port;
        this.iface = iface;
    }

    public synchronized void start() {
        if (active) {
            return;
        }
        try {
            socket = new MulticastSocket();
            if (iface != null) {
                try {
                    socket.setInterface(iface);
                } catch (Exception ignored) {
                }
            }
            socket.setTimeToLive(4);
            socket.setSoTimeout(500);
        } catch (IOException e) {
            socket = null;
            return;
        }
        active = true;
        fetcher = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "ssdp-fetch");
                t.setDaemon(true);
                return t;
            }
        });
        final MulticastSocket s = socket;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                loop(s);
            }
        }, "ssdp");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        active = false;
        if (socket != null) {
            socket.close();
            socket = null;
        }
        if (fetcher != null) {
            fetcher.shutdownNow();
            fetcher = null;
        }
    }

    private void loop(MulticastSocket s) {
        byte[] buf = new byte[4096];
        long nextSearch = 0;
        int round = 0;
        while (active) {
            long now = System.currentTimeMillis();
            if (now >= nextSearch) {
                search(s);
                round++;
                nextSearch = now + (round < 4 ? 2500 : 6000); // al principio más seguido
            }
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                String text = new String(p.getData(), 0, p.getLength(), "UTF-8");
                handle(text, p.getAddress());
            } catch (SocketTimeoutException e) {
                // sigue
            } catch (IOException e) {
                if (!active) {
                    return;
                }
            }
        }
    }

    private void search(MulticastSocket s) {
        for (int i = 0; i < TARGETS.length; i++) {
            String msg = "M-SEARCH * HTTP/1.1\r\n"
                    + "HOST: " + GROUP + ":" + PORT + "\r\n"
                    + "MAN: \"ssdp:discover\"\r\n"
                    + "MX: 2\r\n"
                    + "ST: " + TARGETS[i] + "\r\n"
                    + "USER-AGENT: Android/1.0 UPnP/1.1 TVCanales/1.6\r\n\r\n";
            try {
                byte[] b = msg.getBytes("UTF-8");
                s.send(new DatagramPacket(b, b.length, new InetSocketAddress(group, port)));
            } catch (IOException ignored) {
            }
        }
    }

    private void handle(String text, InetAddress from) {
        String location = null;
        String[] lines = text.split("\r?\n");
        if (lines.length == 0 || !(lines[0].startsWith("HTTP/1.1 200") || lines[0].startsWith("NOTIFY"))) {
            return;
        }
        for (int i = 1; i < lines.length; i++) {
            int c = lines[i].indexOf(':');
            if (c > 0 && lines[i].substring(0, c).trim().equalsIgnoreCase("LOCATION")) {
                location = lines[i].substring(c + 1).trim();
            }
        }
        if (location == null || !location.startsWith("http://")) {
            return;
        }
        String host;
        try {
            host = new URL(location).getHost();
        } catch (IOException e) {
            return;
        }
        // solo se acepta el descriptor si está en la misma máquina que contestó (evita que otro equipo nos mande a cualquier lado)
        if (from == null || !host.equals(from.getHostAddress())) {
            return;
        }
        synchronized (seen) {
            if (!seen.add(location)) {
                return;
            }
        }
        final String loc = location;
        ExecutorService f = fetcher;
        if (f == null) {
            return;
        }
        try {
            f.execute(new Runnable() {
                @Override
                public void run() {
                    Found d = describe(loc);
                    if (d == null) {
                        synchronized (seen) {
                            seen.remove(loc); // que se vuelva a intentar en la próxima ronda
                        }
                    } else if (active) {
                        listener.onFound(d);
                    }
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    /** Baja y lee el descriptor de un equipo. Devuelve null si no sirve (no tiene AVTransport o no se pudo leer). */
    static Found describe(String location) {
        try {
            URL loc = new URL(location);
            HttpURLConnection c = (HttpURLConnection) loc.openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(4000);
            c.setRequestProperty("User-Agent", "Android/1.0 UPnP/1.1 TVCanales/1.6");
            if (c.getResponseCode() != 200) {
                return null;
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) != -1) {
                buf.write(b, 0, n);
                if (buf.size() > 512 * 1024) {
                    return null;
                }
            }
            c.disconnect();
            return parse(buf.toByteArray(), loc);
        } catch (Exception e) {
            return null;
        }
    }

    static Found parse(byte[] xml, URL loc) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        try {
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) { // Android no lo conoce
        }
        DocumentBuilder db = f.newDocumentBuilder();
        Document doc = db.parse(new ByteArrayInputStream(xml));
        String base = text(doc.getDocumentElement(), "URLBase");
        URL baseUrl = base == null || base.length() == 0 ? loc : new URL(base);
        String name = text(doc.getDocumentElement(), "friendlyName");
        String avUrl = null;
        String avType = null;
        String rcUrl = null;
        String rcType = null;
        NodeList services = doc.getElementsByTagName("service");
        for (int i = 0; i < services.getLength(); i++) {
            Node n = services.item(i);
            if (!(n instanceof Element)) {
                continue;
            }
            Element s = (Element) n;
            String type = text(s, "serviceType");
            String ctl = text(s, "controlURL");
            if (type == null || ctl == null) {
                continue;
            }
            String abs = new URL(baseUrl, ctl).toString();
            if (!sameHost(abs, loc)) {
                continue;
            }
            String lower = type.toLowerCase(Locale.ROOT);
            if (lower.contains(":avtransport:") && avUrl == null) {
                avUrl = abs;
                avType = type;
            } else if (lower.contains(":renderingcontrol:") && rcUrl == null) {
                rcUrl = abs;
                rcType = type;
            }
        }
        if (avUrl == null) {
            return null;
        }
        if (name == null || name.trim().length() == 0) {
            name = loc.getHost();
        }
        return new Found(name.trim(), loc.getHost(), avUrl, avType, rcUrl, rcType);
    }

    private static boolean sameHost(String url, URL loc) {
        try {
            URL u = new URL(url);
            return u.getProtocol().equals("http") && u.getHost().equals(loc.getHost());
        } catch (IOException e) {
            return false;
        }
    }

    private static String text(Element root, String tag) {
        NodeList l = root.getElementsByTagName(tag);
        if (l.getLength() == 0) {
            return null;
        }
        String t = l.item(0).getTextContent();
        return t == null ? null : t.trim();
    }
}
