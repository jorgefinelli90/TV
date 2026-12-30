# ¿Cambiar el reproductor por ExoPlayer (Media3)?

Evaluación del 16 de diciembre de 2026, sin implementar nada. La decisión es tuya.

## En corto

**Recomendación: no cambiar por ahora.** Media3 resolvería algunos problemas, pero el APK pasaría de unos 130 KB a varios MB, habría que cambiar la forma de armarlo y, en sus versiones actuales, dejaría afuera a Android 5. Lo que más ganaríamos (los cortes de Pluto) conviene medirlo primero en el equipo.

## Qué ganaríamos

| Tema | Hoy (MediaPlayer) | Con Media3 |
|---|---|---|
| **DASH (.mpd)** | Se descartan al leer las listas | Se reproducen. En las listas de hoy son pocos: 1 argentino (Norte TV), 26 de Free-TV (varios griegos y croatas con restricción de país) y 18 del catálogo IPTV4FREE |
| **Tandas de Pluto TV** | Las tandas cambian el formato del video a mitad del stream (discontinuidades HLS). MediaPlayer a veces se traba o se corta, según el equipo | ExoPlayer maneja las discontinuidades de HLS y sigue de largo. Es la mejora más concreta |
| **Calidades** | Elige el stream y no se puede cambiar | Se puede elegir calidad o dejarla automática, y limitarla con datos móviles |
| **Audio** | El que venga por defecto | Elegir idioma cuando el canal trae varios |
| **Subtítulos** | No | Sí (WebVTT, CEA-608 en HLS) |
| **Errores y reconexión** | Códigos poco claros, según el fabricante | Errores detallados e iguales en todos los equipos |

## Qué costaría

### Tamaño del APK
Media3 necesita varios módulos (`exoplayer`, `common`, `extractor`, `datasource`, `decoder`, `container`, `database`, más `exoplayer-hls` y `exoplayer-dash`) y arrastra **Guava** (2,9 MB sin comprimir), **kotlin-stdlib** (1,7 MB, por `androidx.annotation`) y algunas librerías chicas de androidx.

- **Sin achicar el código** (como armamos hoy): estimo entre **4 y 6 MB** de APK.
- **Achicándolo con R8**: estimo entre **1,5 y 2 MB**. Google dice que R8 baja el aporte de ExoPlayer cerca de un 40 % en una app con DASH.

Los tamaños de Guava y Kotlin están medidos en Maven Central. Los de Media3 son estimaciones, porque desde acá no pude bajar los paquetes de Google Maven. Lo correcto es medirlo armando una prueba en tu PC.

### Versión mínima de Android
- Desde **Media3 1.9.0** (diciembre de 2025), el mínimo es **Android 6 (API 23)**. La app hoy arranca en **Android 5 (API 21)**, y los TV sticks viejos (por ejemplo, los primeros Fire TV, con Fire OS 5) son Android 5.1.
- Para mantener Android 5 habría que quedarse en **Media3 1.8.0** (julio de 2025), sin las correcciones que vinieron después (entre ellas, varias de HLS).

### Armado sin Gradle
Se puede, pero `build.sh` cambia bastante:

1. **Bajar las dependencias** una vez, con versión y SHA-256 fijos en un script: los `.aar` de Google Maven y los `.jar` de Maven Central (Guava, kotlin-stdlib). Hay que sacar el `classes.jar` de cada `.aar` y juntar sus reglas de ProGuard (`proguard.txt`).
2. **Cambiar `dx` por `d8`**: Media3 y Guava usan lambdas y métodos por defecto de Java 8, que `dx` no soporta. `d8` los convierte (`--min-api 21` o `23`) y viene en build-tools 28 o más nuevo, o en `r8.jar`.
3. **R8**, para que el APK no pese 5 MB: `java -cp r8.jar com.android.tools.r8.R8 --release --pg-conf reglas.pro …`. Es un paso más y hay que mantener las reglas.
4. **Multidex**: sin R8 probablemente pasamos los 64 mil métodos y `d8` arma varios `classes.dex` (Android 5 los soporta).
5. **No usar `media3-ui`**: trae recursos que habría que compilar con `aapt2`. La app ya tiene sus propios controles, así que no hace falta.
6. Nuestro código sigue en Java 8 sin lambdas y compilando contra `android.jar` 23. Media3 está compilado contra API 36, pero chequea la versión antes de usar algo nuevo.

Además, sería la primera librería externa: el repo pasaría a depender de que esas versiones sigan publicadas, y cada actualización de Media3 sería un cambio a revisar.

### Trabajo en la app
El reproductor está repartido en `MainActivity` (reproducir, precarga, reconexión, variantes, ventana flotante). Cambiarlo implica tocar todo eso y probarlo de nuevo en celular, TV y ventana flotante. El Chromecast y la TV por DLNA no cambian, porque usan su propio reproductor.

## Caminos posibles

1. **Quedarnos con MediaPlayer** (lo que recomiendo por ahora). Si querés, sumo al diagnóstico cuántas veces se corta un canal de Pluto en una tanda, para saber si el problema es real en tus equipos.
2. **Media3 1.8.0 con R8**, manteniendo Android 5. El APK queda en unos 2 MB y ganamos Pluto, DASH, calidades, audio y subtítulos. Hay que rehacer `build.sh` y queda una versión de Media3 que no se actualiza más.
3. **Media3 actual con R8**, subiendo el mínimo a Android 6. Lo mismo que el 2, con correcciones al día, pero deja afuera a los equipos con Android 5.
4. **Probar Media3 solo para Pluto y DASH**, como reproductor alternativo. Suma el mismo peso al APK y dos reproductores para mantener, así que no lo recomiendo.

## Fuentes
- Notas de versión de Media3 (`RELEASENOTES.md` de github.com/androidx/media): mínimo API 23 desde 1.9.0, última versión 1.11.1.
- `gradle/libs.versions.toml` y `libraries/*/build.gradle.kts` de github.com/androidx/media: dependencias (Guava 33.3.1-android, androidx.annotation).
- Maven Central: tamaño de `guava-33.3.1-android.jar` y `kotlin-stdlib-2.2.0.jar`.
- developer.android.com/media/media3/exoplayer/shrinking: R8 reduce cerca de un 40 % el aporte de ExoPlayer con DASH.
- Listas que usa la app (iptv-org Argentina, Free-TV, catálogo IPTV4FREE, Pluto), leídas el 16 de diciembre de 2026: cantidad de canales DASH.
