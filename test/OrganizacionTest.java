import app.tvcanales.ChannelOrder;
import app.tvcanales.Labels;
import app.tvcanales.M3u;
import app.tvcanales.Sources;

import java.util.ArrayList;
import java.util.List;

/**
 * Pruebas de las funciones que salieron de MainActivity sin cambiar lo que hacen:
 * buscar un canal por su clave, las iniciales del recuadro sin logo y la antigüedad
 * de las copias guardadas del diagnóstico.
 */
public class OrganizacionTest {
    static int fails = 0;

    static void check(boolean cond, String msg) {
        if (!cond) {
            fails++;
            System.out.println("FALLA: " + msg);
        } else {
            System.out.println("ok:    " + msg);
        }
    }

    static M3u.Channel ch(String name, String url, String country) {
        return new M3u.Channel(name, url, "", null, "", country);
    }

    public static void main(String[] args) {
        indexOfKeyTest();
        initialsTest();
        fileAgeTest();
        if (fails > 0) {
            System.out.println(fails + " FALLAS");
            System.exit(1);
        }
        System.out.println("TODO OK");
    }

    static void indexOfKeyTest() {
        List<M3u.Channel> l = new ArrayList<M3u.Channel>();
        l.add(ch("El Trece (1080p)", "http://a/1", "AR"));
        l.add(ch("Telefe Buenos Aires", "http://a/2", "AR"));
        l.add(ch("Telefe Buenos Aires", "http://b/2", "UY"));
        check(Sources.indexOfKey(l, Sources.keyOf(l.get(1)), -1) == 1, "encuentra el canal por su clave");
        check(Sources.indexOfKey(l, Sources.keyOf(l.get(2)), -1) == 2, "mismo nombre, otro país: es otro canal");
        check(Sources.indexOfKey(l, Sources.keyOf(ch("Telefe Buenos Aires", "http://otra/x", "AR")), -1) == 1,
                "la clave no depende de la dirección cuando hay nombre");
        check(Sources.indexOfKey(l, "no|existe", 7) == 7, "si no está, devuelve el valor por defecto");
        check(Sources.indexOfKey(new ArrayList<M3u.Channel>(), "x", -1) == -1, "lista vacía");
        List<M3u.Channel> dup = new ArrayList<M3u.Channel>(l);
        dup.add(0, ch("Algo", "http://z", "AR"));
        dup.add(ch("Telefe Buenos Aires", "http://c/2", "AR"));
        check(Sources.indexOfKey(dup, Sources.keyOf(l.get(1)), -1) == 2, "con repetidos, devuelve el primero");
    }

    static void initialsTest() {
        check("ET".equals(ChannelOrder.initials("El Trece (1080p)")), "iniciales sin lo de los paréntesis");
        check("TBA".equals(ChannelOrder.initials("Telefe Buenos Aires")), "tres palabras, tres iniciales");
        check("CDL".equals(ChannelOrder.initials("Canal de la Ciudad de Buenos Aires")), "nunca más de tres");
        check("AT".equals(ChannelOrder.initials("América TV [Geo]")), "sin tildes y sin corchetes");
        check("C2".equals(ChannelOrder.initials("Canal 26")), "números");
        check("".equals(ChannelOrder.initials(null)), "nombre vacío: sin iniciales");
        check("".equals(ChannelOrder.initials("(720p)")), "solo etiquetas: sin iniciales");
    }

    static void fileAgeTest() {
        check("sin copia".equals(Labels.fileAge(false, 123, 0)), "sin archivo");
        check("1.0 MB, de hace 0 min".equals(Labels.fileAge(true, 1048576, 59999)), "menos de un minuto");
        check("2.5 MB, de hace 45 min".equals(Labels.fileAge(true, 2621440, 45 * 60000L)), "minutos");
        check("0.0 MB, de hace 59 min".equals(Labels.fileAge(true, 0, 59 * 60000L + 59999)), "justo antes de la hora");
        check("0.1 MB, de hace 1 h".equals(Labels.fileAge(true, 104858, 60 * 60000L)), "una hora");
        check("3.0 MB, de hace 26 h".equals(Labels.fileAge(true, 3145728, 26 * 3600000L + 1)), "horas");
        check("1.0 MB, de hace 0 min".equals(Labels.fileAge(true, 1048576, -5 * 60000L)), "reloj atrasado cuenta como 0");
    }
}
