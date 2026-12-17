package app.tvcanales;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * El chequeo diario que publica el repo IPTV4FREE (rama "health"): qué direcciones de su catálogo andan.
 * {"v":1,"vantage":"github-actions","checked":ms,"s":{"<sha1 de la dirección, 12 letras>":"OK"|"HTTP404"|...}}
 * Sin dependencias de Android.
 */
public final class RemoteHealth {

    public static final String URL = "https://raw.githubusercontent.com/searadacunha/IPTV4FREE/health/health.json";
    /** Un chequeo más viejo que esto no se tiene en cuenta. */
    static final long MAX_AGE = 7L * 24 * 3600 * 1000;
    private static final Set<String> WORKING = new HashSet<String>(Arrays.asList("OK", "PLAYS", "UNSTABLE"));

    public final long checked;
    private final Map<String, String> status;

    private RemoteHealth(long checked, Map<String, String> status) {
        this.checked = checked;
        this.status = status;
    }

    /** null si el texto no es un chequeo válido. */
    public static RemoteHealth parse(String json) {
        Map<String, Object> o = MiniJson.asMap(MiniJson.parse(json));
        if (o == null || !(o.get("v") instanceof Double) || ((Double) o.get("v")).intValue() != 1
                || !(o.get("checked") instanceof Double)) {
            return null;
        }
        Map<String, Object> s = MiniJson.asMap(o.get("s"));
        if (s == null || s.isEmpty()) {
            return null;
        }
        Map<String, String> st = new HashMap<String, String>(s.size() * 2);
        for (Map.Entry<String, Object> e : s.entrySet()) {
            if (e.getValue() instanceof String) {
                st.put(e.getKey(), (String) e.getValue());
            }
        }
        return new RemoteHealth(((Double) o.get("checked")).longValue(), st);
    }

    public int size() {
        return status.size();
    }

    /** true = anduvo en el chequeo, false = falló, null = no se chequeó (o el chequeo es muy viejo). */
    public Boolean works(String url, long now) {
        if (checked <= 0 || checked > now + 3600000L || now - checked > MAX_AGE) {
            return null;
        }
        String s = status.get(key(url));
        return s == null ? null : Boolean.valueOf(WORKING.contains(s));
    }

    /** Cuántas de estas direcciones figuran en el chequeo (para el diagnóstico). */
    public int known(List<String> urls) {
        int n = 0;
        for (int i = 0; i < urls.size(); i++) {
            if (status.containsKey(key(urls.get(i)))) {
                n++;
            }
        }
        return n;
    }

    /** Igual que urlKey() de IPTV4FREE: SHA-1 de la dirección, en hexa, primeras 12 letras. */
    public static String key(String url) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(url.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder(12);
            for (int i = 0; i < 6; i++) {
                b.append(String.format("%02x", d[i] & 0xff));
            }
            return b.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
