package app.tvcanales;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Enumeration;
import java.util.Locale;

/**
 * "Recibir desde el celular": mientras está abierta esa hoja, la TV atiende una página chiquita en la red de la casa
 * (http://ip-de-la-tv:puerto). En el celular se abre en el navegador, se pega el código exportado y se manda. La TV
 * pregunta antes de importar nada. Se cierra al cerrar la hoja. Sin Android adentro: se prueba en la JVM.
 */
public final class ImportServer {
    public interface Listener {
        /** Llegó un texto. Devuelve true si es un código válido (y la TV ya está preguntando). */
        boolean onCode(String text);
    }

    public static final int FIRST_PORT = 8765;
    private static final int MAX_BODY = 64 * 1024;
    private static final int TIMEOUT_MS = 10000;

    private final Listener listener;
    private volatile ServerSocket server;

    public ImportServer(Listener listener) {
        this.listener = listener;
    }

    /** Abre el puerto (el primero libre desde 8765) y atiende en segundo plano. Devuelve el puerto o -1. */
    public int start() {
        for (int p = FIRST_PORT; p < FIRST_PORT + 10; p++) {
            try {
                server = new ServerSocket(p);
                break;
            } catch (Exception e) {
                server = null;
            }
        }
        final ServerSocket s = server;
        if (s == null) {
            return -1;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!s.isClosed()) {
                    try {
                        Socket c = s.accept();
                        try {
                            c.setSoTimeout(TIMEOUT_MS);
                            handle(c);
                        } finally {
                            c.close();
                        }
                    } catch (Exception e) {
                        // se cerró, o un pedido roto: se sigue con el próximo
                    }
                }
            }
        }, "importar");
        t.setDaemon(true);
        t.start();
        return s.getLocalPort();
    }

    public void stop() {
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception e) {
                // nada
            }
        }
    }

    private void handle(Socket c) throws Exception {
        InputStream in = c.getInputStream();
        String head = readHead(in);
        if (head == null) {
            return;
        }
        String first = head.split("\r\n", 2)[0];
        String lower = head.toLowerCase(Locale.ROOT);
        int len = 0;
        int cl = lower.indexOf("\r\ncontent-length:");
        if (cl >= 0) {
            int e = lower.indexOf("\r\n", cl + 2);
            try {
                len = Integer.parseInt(lower.substring(cl + 17, e < 0 ? lower.length() : e).trim());
            } catch (NumberFormatException ex) {
                len = -1;
            }
        }
        OutputStream out = c.getOutputStream();
        if (first.startsWith("POST ")) {
            if (len < 0 || len > MAX_BODY) {
                reply(out, 413, page("El texto es demasiado largo."));
                return;
            }
            byte[] body = new byte[len];
            int got = 0;
            while (got < len) {
                int n = in.read(body, got, len - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
            String text = formValue(new String(body, 0, got, "UTF-8"), "code");
            boolean ok = text != null && listener.onCode(text);
            reply(out, ok ? 200 : 400, ok ? page("✅ Listo. Ahora confirmá en la TV.")
                    : page("❌ Ese texto no tiene un código de TV Canales. En el celular: Ajustes → Exportar, y pegá todo el mensaje.")
                            + FORM);
        } else if (first.startsWith("GET / ") || first.startsWith("GET /?")) {
            reply(out, 200, page("Pegá acá el código que exportaste en TV Canales (Ajustes → Exportar favoritos y ajustes).") + FORM);
        } else {
            reply(out, 404, page("No está."));
        }
    }

    private static String readHead(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (b.size() < 8192) {
            int c = in.read();
            if (c < 0) {
                return null;
            }
            b.write(c);
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
            if (state == 4) {
                return new String(b.toByteArray(), "ISO-8859-1");
            }
        }
        return null;
    }

    /** El valor de un campo de un formulario (application/x-www-form-urlencoded). */
    static String formValue(String body, String name) {
        for (String part : body.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).equals(name)) {
                try {
                    return URLDecoder.decode(part.substring(eq + 1), "UTF-8");
                } catch (Exception e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static final String FORM = "<form method=post><textarea name=code rows=8 autofocus></textarea>"
            + "<button>Mandar a la TV</button></form>";

    static String page(String msg) {
        return "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width'>"
                + "<title>TV Canales</title><style>body{font-family:sans-serif;background:#111;color:#eee;padding:16px}"
                + "textarea{width:100%;font-size:14px}button{margin-top:12px;padding:12px 20px;font-size:17px}</style></head>"
                + "<body><h2>📺 TV Canales</h2><p>" + msg + "</p>";
    }

    private static void reply(OutputStream out, int code, String html) throws Exception {
        byte[] b = html.getBytes("UTF-8");
        String status = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 404 ? "Not Found" : "Payload Too Large";
        out.write(("HTTP/1.1 " + code + " " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "
                + b.length + "\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n").getBytes("ISO-8859-1"));
        out.write(b);
        out.flush();
    }

    /** La IP de este equipo en la red de la casa (Wi-Fi o cable), o null. */
    public static String localIp() {
        String best = null;
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String n = ni.getName();
                        if (best == null || n.startsWith("wlan") || n.startsWith("eth")) {
                            best = a.getHostAddress();
                        }
                    }
                }
            }
        } catch (Exception e) {
            // sin red
        }
        return best;
    }
}
