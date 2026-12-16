package app.tvcanales;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Busca Chromecasts en la red (mDNS, servicio "_googlecast._tcp").
 * Los avisos llegan en el hilo principal. Los equipos de solo audio (parlantes) se descartan.
 */
public final class CastDiscovery {

    public static final class Device {
        public final String name;
        public final String host;
        public final int port;
        /** true = TV / reproductor DLNA (UPnP); false = Chromecast. */
        public final boolean dlna;
        public final String avUrl;
        public final String avType;
        public final String rcUrl;
        public final String rcType;

        Device(String name, String host, int port) {
            this(name, host, port, false, null, null, null, null);
        }

        Device(String name, String host, int port, boolean dlna, String avUrl, String avType, String rcUrl, String rcType) {
            this.name = name;
            this.host = host;
            this.port = port;
            this.dlna = dlna;
            this.avUrl = avUrl;
            this.avType = avType;
            this.rcUrl = rcUrl;
            this.rcType = rcType;
        }

        /** Texto para la lista: nombre, tipo y dirección. */
        public String label() {
            return name + "   · " + (dlna ? "TV (DLNA)" : "Chromecast") + " · " + host;
        }
    }

    public interface Listener {
        void onDevices(List<Device> devices);
    }

    private static final String SERVICE_TYPE = "_googlecast._tcp";

    private final NsdManager nsd;
    private final Context appContext;
    private WifiManager.MulticastLock multicastLock;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Device> devices = new ArrayList<Device>();
    private final LinkedList<NsdServiceInfo> queue = new LinkedList<NsdServiceInfo>();
    private NsdManager.DiscoveryListener discovery;
    private SsdpDiscovery ssdp;
    private boolean resolving;
    private boolean active;

    public CastDiscovery(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.nsd = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
        this.listener = listener;
    }

    public void start() {
        if (active) {
            return;
        }
        active = true;
        startSsdp();
        if (nsd == null) {
            return;
        }
        try { // algunos celulares (Samsung, por ejemplo) descartan los paquetes mDNS sin este permiso
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            multicastLock = wm.createMulticastLock("tvcanales:nsd");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
        } catch (Exception ignored) {
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                // el Chromecast no se va a encontrar por mDNS; la búsqueda de TVs sigue
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onServiceFound(final NsdServiceInfo info) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (active) {
                            queue.add(info);
                            resolveNext();
                        }
                    }
                });
            }

            @Override
            public void onServiceLost(final NsdServiceInfo info) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        String lost = info.getServiceName();
                        for (int i = devices.size() - 1; i >= 0; i--) {
                            if (!devices.get(i).dlna && (devices.get(i).name.equals(lost) || lost == null)) {
                                devices.remove(i);
                            }
                        }
                        notifyDevices();
                    }
                });
            }
        };
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (Exception e) {
            discovery = null;
        }
    }

    private void startSsdp() {
        InetAddress wifi = null;
        try { // sale por la interfaz Wi-Fi aunque haya datos móviles prendidos
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip != 0) {
                wifi = InetAddress.getByAddress(new byte[] {
                    (byte) (ip & 0xff), (byte) ((ip >> 8) & 0xff), (byte) ((ip >> 16) & 0xff), (byte) ((ip >> 24) & 0xff)});
            }
        } catch (Exception ignored) {
        }
        ssdp = new SsdpDiscovery(new SsdpDiscovery.Listener() {
            @Override
            public void onFound(final SsdpDiscovery.Found f) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (active) {
                            addDlna(f);
                        }
                    }
                });
            }
        }, wifi);
        ssdp.start();
    }

    private void addDlna(SsdpDiscovery.Found f) {
        for (int i = 0; i < devices.size(); i++) {
            Device d = devices.get(i);
            if (d.dlna && d.host.equals(f.host)) {
                return;
            }
        }
        devices.add(new Device(f.name, f.host, 0, true, f.avUrl, f.avType, f.rcUrl, f.rcType));
        notifyDevices();
    }

    public void stop() {
        active = false;
        queue.clear();
        if (ssdp != null) {
            ssdp.stop();
            ssdp = null;
        }
        if (nsd != null && discovery != null) {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (Exception ignored) {
            }
        }
        discovery = null;
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {
        }
        multicastLock = null;
    }

    private void resolveNext() {
        if (resolving || queue.isEmpty() || !active) {
            return;
        }
        resolving = true;
        NsdServiceInfo next = queue.removeFirst();
        try {
            nsd.resolveService(next, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    done();
                }

                @Override
                public void onServiceResolved(final NsdServiceInfo info) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            add(info);
                            done();
                        }
                    });
                }
            });
        } catch (Exception e) {
            resolving = false;
        }
    }

    private void done() {
        main.post(new Runnable() {
            @Override
            public void run() {
                resolving = false;
                resolveNext();
            }
        });
    }

    private void add(NsdServiceInfo info) {
        InetAddress addr = info.getHost();
        if (addr == null) {
            return;
        }
        String name = attr(info, "fn");
        if (name == null || name.length() == 0) {
            name = info.getServiceName();
        }
        String caps = attr(info, "ca");
        if (caps != null) {
            try {
                if ((Integer.parseInt(caps.trim()) & 1) == 0) {
                    return; // sin salida de video (parlante): no sirve para ver TV
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String host = addr.getHostAddress();
        if (host == null) {
            return;
        }
        int pct = host.indexOf('%');
        if (pct > 0) {
            host = host.substring(0, pct);
        }
        for (int i = 0; i < devices.size(); i++) {
            Device d = devices.get(i);
            if (!d.dlna && (d.host.equals(host) || d.name.equals(name))) {
                if (!(addr instanceof Inet4Address)) {
                    return; // ya lo tengo; el IPv4 es más simple de usar
                }
                devices.remove(i);
                break;
            }
        }
        devices.add(new Device(name, host, info.getPort() > 0 ? info.getPort() : 8009));
        notifyDevices();
    }

    private static String attr(NsdServiceInfo info, String key) {
        try {
            Map<String, byte[]> a = info.getAttributes();
            byte[] v = a == null ? null : a.get(key);
            return v == null ? null : new String(v, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private void notifyDevices() {
        listener.onDevices(new ArrayList<Device>(devices));
    }
}
