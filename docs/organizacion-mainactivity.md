# Cómo dividir MainActivity

Medido sobre la versión 2.6: `MainActivity.java` tiene 4.392 líneas, 156 métodos privados y unos 115 campos.

## Qué hay adentro (por secciones del archivo)

| Sección | Líneas | A dónde iría |
|---|---:|---|
| estilo (hojas, botones, filas, colores) | 553 | `Sheets` |
| búsqueda + grilla de canales (`GuideAdapter`, `Cell`) | 506 | `ChannelGrid` |
| ciclo de vida | 320 | queda en `MainActivity` |
| Chromecast (diálogo, conexión, control) | 274 | `CastUi` |
| reproductor + superficie de video | 293 | `Player` |
| guía de programación (bajada, lectura, horarios) | 264 | `EpgLoader` |
| diagnóstico | 253 | `Diag` |
| actualización | 236 | `Updater` |
| otras fuentes | 227 | `SourcesLoader` |
| temporizadores | 187 | queda |
| precarga | 177 | `Preloader` |
| ventana flotante | 156 | `Pip` |
| gestos y teclas | 150 | queda |
| lista de canales | 145 | queda |
| pestañas, favoritos, recientes | 144 | queda |
| cambio de canal | 90 | queda |
| carteles | 80 | queda |
| temporizador de apagado | 68 | queda |
| menú | 18 | queda (usa `Sheets`) |

Con eso, `MainActivity` bajaría a unas 1.300 líneas: ciclo de vida, teclas, cambio de canal, pestañas y el pegamento entre las partes.

## Cómo hacerlo sin cambiar nada de lo que se ve

1. **Primero la lógica pura, con pruebas.** Todo lo que no toca Android sale a clases que se prueban en la JVM. Ya está hecho así `Filters`, `Preload`, `Update` y `Epg.upcoming`. En esta rama salieron tres más: `Sources.indexOfKey`, `ChannelOrder.initials` y `Labels.fileAge`, con `test/OrganizacionTest.java`.
2. **Después, una parte por PR.** Cada parte pasa a una clase del mismo paquete que recibe la `MainActivity` en el constructor (`final MainActivity a;`) y se lleva sus campos. El código se mueve tal cual: sin renombrar, sin "aprovechar" para mejorar nada. Así el diff es solo mover y cambiar `foo` por `a.foo`.
3. **Orden sugerido, de menos a más riesgo:** `Sheets` → `Diag` → `Updater` → `SourcesLoader` → `EpgLoader` → `Preloader` → `Pip` → `CastUi` → `ChannelGrid` → `Player`. El reproductor va último porque es lo que más estado comparte (superficie, precarga, casting, ventana flotante).
4. **Sin librerías y sin cambiar `build.sh`:** las clases nuevas entran solas porque se compila `src/app/tvcanales/*.java`.

## Qué cubren las pruebas y qué no

Las pruebas de `test/` corren en la JVM y no pueden crear vistas, reproductores ni diálogos de Android. Por eso, siguiendo la consigna ("hacelo solo si las pruebas lo cubren"), en esta rama **solo se movió lógica pura**, que sí quedó probada. Mover el resto es seguro como cambio mecánico, pero cada PR necesitaría una pasada a mano en un dispositivo:

- Abrir el menú y cada hoja (país, categoría, diagnóstico, horarios, Chromecast, Ajustes).
- Cambiar de canal con el control y con gestos; probar que la precarga siga funcionando.
- Buscar un canal y navegar la grilla con el control de la TV.
- Mandar a Chromecast y volver.
- Ventana flotante (salir con Home mientras se reproduce).
- Buscar actualización desde Ajustes.

Si querés, avanzo con `Sheets` (el más grande y el de menos riesgo) en su propia rama y lo probás con esa lista antes de seguir.
