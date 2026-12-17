# 📺 TV Canales

App de Android, liviana (≈130 KB), para **mirar canales de TV en vivo gratuitos**: canales argentinos, fútbol, noticias, documentales y películas. Funciona en el **celular** (con gestos) y en **Android TV / TV stick** (con el control remoto).

Abrís la app y empieza a reproducir. Deslizás (o usás ▲ ▼ del control) para cambiar de canal. Nada más… y si querés más, tiene guía, favoritos, guía de programación, Chromecast y ventana flotante.

> **📥 Descargar:** [tvcanales.apk (última versión)](https://github.com/jorgefinelli90/TV/raw/main/apk/tvcanales.apk) · también está en la carpeta [`apk/`](apk/)

---

## Índice

- [Qué hace](#qué-hace)
- [Instalación](#instalación)
- [Cómo se usa](#cómo-se-usa)
- [De dónde salen los canales](#de-dónde-salen-los-canales)
- [Guía de programación](#guía-de-programación)
- [Transmitir a Chromecast o a la TV](#transmitir-a-chromecast-o-a-la-tv)
- [Problemas comunes](#problemas-comunes)
- [Compilar desde el código](#compilar-desde-el-código)
- [Cómo está hecha](#cómo-está-hecha)
- [Historial de versiones](#historial-de-versiones)
- [Créditos y aviso legal](#créditos-y-aviso-legal)

---

## Qué hace

**Mirar**
- Arranca reproduciendo sola: en el último canal que viste o, si se elige así, en el primero (**El Trece**).
- Orden de los primeros canales: El Trece (1080p) · ESPN Premium · Telefe Buenos Aires · y después una lista de canales argentinos elegida a mano, seguida del resto.
- **Verifica cada canal** antes de mostrarlo. Si no anda, prueba **otra señal del mismo canal** y, si ninguna funciona, pasa solo al siguiente.
- **Cambio de canal casi instantáneo:** con Wi-Fi, mientras mirás un canal, deja preparado el siguiente en la dirección en que venías cambiando.
- **Ficha del canal** al cambiar: logo, número, país, categoría, de qué lista viene, calidad real del video y, si hay guía, *Ahora / Después*.

**Encontrar**
- **Guía** con grilla de logos y pestañas: ⭐ Favoritos · 🇦🇷 Argentina · ⚽ Fútbol · 📰 Noticias · 🎙️ Streaming · 🌍 Documentales · 🎬 Películas · 🕘 Recientes · 📺 Todo · 🧭 Interior y más.
- **Pestaña Argentina como una grilla de cable:** después de El Trece, ESPN Premium y Telefe Buenos Aires vienen unos 45 canales por categoría (aire, noticias, deportes, películas y series, interés general, cultura, infantiles y música), los más vistos primero. Los canales del interior, radios, religiosos y otras versiones del mismo canal no se borran: pasan a **🧭 Interior y más**.
- En Fútbol, Noticias, Documentales y Películas aparecen **primero los canales argentinos**.
- **🌍 Documentales:** después de los argentinos vienen, en este orden, los de la lista de 22 (Discovery, Animal Planet, TLC, HGTV, Food Network, History, NatGeo y demás) que tengan una señal **gratis y publicada por el propio dueño**. Hoy son tres: HGTV y Food Network de Italia (en italiano) y National Geographic Abu Dhabi (en árabe). El resto no tiene versión gratis y legal.
- **Noticias argentinas en vivo:** TN, C5N, A24, Crónica TV y LN+ siempre están, con el vivo de YouTube de cada canal. C5N, LN+ y Crónica entran solo así; TN y A24 lo tienen de respaldo de su señal de siempre.
- **🎙️ Streaming:** los canales de streaming argentinos en vivo (Luzu TV, Bondi Live, Olga, La Casa, AZZ, Urbana Play, Vorterix, Gelatina, Blender y Neura), los más vistos primero. Solo aparecen como vivos mientras están transmitiendo.
- Búsqueda por nombre y filtros por **país** y **categoría**.
- **Canales repetidos unificados:** si un canal viene de varias listas o en varias calidades, aparece una sola vez y las otras direcciones quedan de respaldo.
- **Canales caídos ocultos**, o grises al final de la guía si así se elige. Además de lo que prueba cada equipo, la app usa la **revisión nocturna** (ver abajo) para no mostrar señales que desaparecieron.

**Comodidades**
- ⭐ Favoritos (mantener apretado un canal en la guía) y 🕘 Recientes (los últimos 40).
- 📺 **Favoritos en el inicio de la tele** (Android TV 8 o más nuevo): una fila *Favoritos* de TV Canales con tus canales, en tu orden (hasta 20). Tocás uno y la app abre directo en ese canal. Se actualiza sola cuando agregás, quitás o reordenás favoritos. En algunos Google TV la fila puede no aparecer o hay que activarla en *Personalizar canales* del inicio.
- ⏸️ **Pausar y volver atrás en vivo:** tocá la pantalla y usá la barra de abajo (⏪ 30 s · ⏸ · 30 s ⏩ · 🔴 Vivo), o las teclas ⏯ ⏪ ⏩ del control. Con Wi-Fi la app va guardando hasta **30 minutos** del canal que mirás desde que arranca; con datos móviles empieza a guardar recién cuando ponés pausa (para no gastar el doble). Lo guardado se borra al cambiar de canal o salir de la app. Anda con los canales HLS (casi todos); si uno no se puede, la app lo dice.
- ↩️ **Volver al canal anterior:** doble toque en el celular o tecla *LAST* del control.
- **Números del control remoto** para ir directo a un canal de la pestaña.
- ⏰ **Temporizador de apagado:** 15 min a 2 h; avisa un minuto antes.
- 🔔 **Avisame cuando empiece:** en **Programación**, tocá un programa que todavía no empezó y te llega una notificación cuando arranca. Tocarla abre ese canal. Otro toque al programa quita el aviso.
- 🖼️ **Ventana flotante (Picture-in-Picture)**, con botones de canal anterior y siguiente. Puede activarse sola al salir de la app.
- 📲 **Pasar favoritos y ajustes a otro equipo:** *Ajustes → Exportar* arma un código de texto (favoritos, recientes, orden de pestañas, fuentes y ajustes). En la TV, *Ajustes → Recibir desde el celular* muestra una dirección para abrir en el navegador del celular y pegar el código; la TV pregunta antes de importar. También se puede importar un código copiado en el mismo equipo.
- 📡 **Chromecast y TVs con DLNA** (Samsung, LG, Philips, Sony…). El cambio de canal y el volumen se manejan desde el celular.
- 📊 **Estado y diagnóstico:** muestra qué listas cargaron, cuántos canales andan, si la guía se bajó y los últimos errores. Se puede **compartir** como texto.

---

## Instalación

### En el celular

1. Bajá el [APK](https://github.com/jorgefinelli90/TV/raw/main/apk/tvcanales.apk) desde el celular.
2. Abrilo. Android te va a pedir permiso para *instalar apps de fuentes desconocidas* para el navegador o el administrador de archivos: aceptá.
3. Listo: aparece como **TV Canales**.

### En un Android TV / TV stick

**Opción A: desde la PC, con `adb`** (recomendada)

1. En el stick: *Ajustes → Preferencias del dispositivo → Información →* hacé clic 7 veces en *Compilación* para habilitar las opciones de desarrollador.
2. En *Opciones de desarrollador*, activá **Depuración por ADB** (y *Depuración por red*, si aparece).
3. Buscá la IP del stick en *Ajustes → Red*.
4. En la PC, con las [platform-tools de Android](https://developer.android.com/tools/releases/platform-tools):

   ```bash
   adb connect 192.168.0.XX:5555
   adb install -r tvcanales.apk
   ```

   Si pregunta en la TV *¿Permitir la depuración?*, aceptá.

**Opción B: sin PC.** Instalá *Downloader* (de AFTVnews) desde la tienda del stick, escribí este enlace y seguí los pasos:

```
https://github.com/jorgefinelli90/TV/raw/main/apk/tvcanales.apk
```

La app aparece en el inicio del Android TV con su banner.

### Actualizar

Desde la 2.6, **la app avisa sola** cuando hay una versión nueva en GitHub: se fija al abrir (cada 12 horas como mucho), avisa **una sola vez por versión** y, si decís *Actualizar*, baja el APK y abre el instalador de Android para que confirmes. Con datos móviles no baja nada sin preguntarte. La primera vez, Android pide permiso para que TV Canales instale actualizaciones (*Permitir de esta fuente*). También podés buscar a mano en *Ajustes → Buscar actualización*.

A mano: instalá el APK nuevo **encima** del anterior: se conservan favoritos, recientes y ajustes.
Si Android dice que *el paquete entra en conflicto con uno existente*, es porque ese APK se firmó con otra llave. En ese caso, desinstalá la versión vieja primero.

### Permisos que usa

| Permiso | Para qué |
|---|---|
| Internet / estado de red | Bajar las listas, la guía y los videos; no gastar datos móviles de más |
| Wi-Fi / multicast | Encontrar Chromecasts y TVs en tu red. *Recibir desde el celular* abre una página en la red de la casa (puerto 8765) solo mientras esa pantalla está abierta |
| Servicio en primer plano, wake lock, notificaciones | Que la transmisión a la TV siga con la pantalla del celular apagada, con su notificación para cortarla. Las notificaciones también son para los avisos de "Avisame cuando empiece" |
| Instalar paquetes | Abrir el instalador de Android con la versión nueva bajada de este repo. Siempre confirmás vos |
| Escribir canales de la TV (`WRITE_EPG_DATA`) | Solo en Android TV: armar la fila *Favoritos* en el inicio. La app escribe únicamente su propia fila; no ve ni toca los canales de otras apps |

No pide cuenta, no tiene publicidad propia y no manda datos a ningún servidor propio.

---

## Cómo se usa

### En el celular

| Gesto | Qué hace |
|---|---|
| Deslizar ← → | Canal siguiente / anterior (dentro de la pestaña elegida) |
| Tocar el video | Muestra la ficha del canal |
| Tocar la ficha | Programación del canal |
| **Doble toque** | Vuelve al canal anterior |
| 🔍 (arriba a la derecha) | Guía: pestañas, búsqueda y filtros |
| ☰ (arriba a la izquierda) | Menú |
| Teclas de volumen | Volumen (del celular o de la TV si estás transmitiendo) |
| Tocar la pantalla → barra de abajo | ⏪ 30 s · ⏸ pausa · 30 s ⏩ · 🔴 Vivo (pausar y volver atrás en vivo) |
| En la guía, mantener apretado un canal | Agregarlo o quitarlo de favoritos |
| **Mantener 1 s una pestaña** y arrastrar | Cambiarla de lugar en la barra (queda guardado) |
| En ⭐ Favoritos, **mantener 1 s un canal** y arrastrar | Cambiar el orden de los favoritos; soltarlo en 🗑 arriba lo quita |

### Con el control remoto

| Tecla | Qué hace |
|---|---|
| ▲ ▼ / CH+ CH− | Cambiar de canal |
| ◀ ▶ | Bajar / subir el volumen |
| Números | Ir al canal con ese número en la pestaña |
| OK | Menú (en la tele, de un solo toque) |
| MENU | Menú (otra vez lo cierra) |
| 🔴 Roja | Ocultar el canal (en la guía, el marcado). Otra roja enseguida lo deshace |
| 🟢 Verde | Agregar o quitar de favoritos (en la guía, el marcado) |
| 🟡 Amarilla | Canal anterior |
| 🔵 Azul | Abrir o cerrar la guía de canales |
| INFO | Programación del canal |
| GUIDE / SEARCH | Guía de canales |
| LAST | Canal anterior |
| ⏯ / ⏪ / ⏩ (teclas multimedia) | Pausar y seguir, volver 30 s, adelantar 30 s; en pausa, OK sigue. También desde el menú (OK) |
| En la guía, **OK sostenido 1 s** sobre una pestaña o un favorito | Moverlo con ◀ ▶ (y ▲ ▼ en favoritos); OK para dejarlo |

### El menú

- **En la tele** es más simple, en dos columnas de una línea por opción (▲ ▼ para moverse, ◀ ▶ para pasar de columna). *Este canal:* 🔍 Guía · ⭐ Favorito · 🙈 Ocultar · ↩️ Anterior · 📅 Programación · ⏰ Apagado, con el punto de la tecla de colores que hace lo mismo. *Más opciones:* ⚙️ Ajustes · 📡 Chromecast · 🖼️ Flotante · ➕ Fuentes · 🔄 Actualizar · 📊 Diagnóstico. Lo que tiene el foco se ve en azul con borde blanco, y abajo de la guía hay una ayuda con las cuatro teclas de colores.
- **Canales ocultos:** Ajustes → 🙈 Canales ocultos muestra la lista para que vuelva uno o todos.
- **Mirar:** 🔍 Guía · 📡 Chromecast / TV · ⭐ Favorito · 📅 Programa · ↩️ Anterior · 🖼️ Flotante · ⏰ Apagado.
- **Canales:** ➕ Fuentes de canales · 🔄 Actualizar lista · ⚙️ Ajustes · 📊 Estado y diagnóstico.
- **Ajustes:** ocultar canales sin señal · volver a probarlos · al abrir, seguir con el último canal · precargar el canal siguiente (prendido de fábrica) · buscar actualización · ventana flotante al salir de la app.

---

## De dónde salen los canales

Todo se baja de internet al abrir la app: **no hay canales dentro del APK**. Las listas extra se guardan 12 horas, así que funcionan aunque una fuente no conteste.

| Lista | Qué trae | Se puede apagar |
|---|---|---|
| [iptv-org · español](https://iptv-org.github.io/iptv/languages/spa.m3u) | Lista principal: canales en castellano | No |
| [iptv-org · Argentina](https://github.com/iptv-org/iptv/blob/master/streams/ar.m3u) | Todas las señales argentinas | Sí |
| [Pluto TV Argentina](https://github.com/BuddyChewChew/pluto) | ≈200 canales: películas, documentales, series, novelas | Sí |
| [Catálogo IPTV4FREE](https://github.com/searadacunha/IPTV4FREE) | ≈900 canales verificados (Portugal, Francia, deportes, cine…) | Sí |
| [M3UPT](https://m3upt.com/iptv) | Portugal y más | Sí |
| [Free-TV](https://github.com/Free-TV/IPTV) | ≈1.800 canales abiertos del mundo | Sí |
| [iptv-org · completa](https://iptv-org.github.io/iptv/index.m3u) | Todos los idiomas | Sí |

- Se descarta lo que el reproductor del celular no puede abrir: enlaces de **YouTube**, **DASH (.mpd)** y películas a pedido (VOD). Las excepciones son los canales de la pestaña Streaming y los de noticias argentinas (abajo).

### Revisión nocturna

Todas las noches (5:41, hora argentina) GitHub corre [`.github/workflows/revision-nocturna.yml`](.github/workflows/revision-nocturna.yml): arma la misma lista que la app, prueba cada señal con el mismo chequeo (`tools/Revision.java`) y publica en la rama [`health`](https://github.com/jorgefinelli90/TV/tree/health):

- `health.json`: el estado de cada señal. La app lo baja una vez por día (es chico) y oculta las señales que **desaparecieron dos noches seguidas** (no existen, no hay servidor, no son video).
- `canales.m3u`: **los canales que andan, para cualquier reproductor IPTV**. Sirve, por ejemplo, para un **iPhone**: en una app como *IPTVX*, *GSE Smart IPTV* o *VLC*, agregá la lista con esta dirección (trae la guía de programación):

  `https://raw.githubusercontent.com/jorgefinelli90/TV/health/canales.m3u`

  No incluye los canales que se ven por YouTube, Twitch o Kick (esos necesitan la app).
- `README.md`: resumen de la revisión y motivos de las fallas.

GitHub prueba desde fuera de la Argentina, y muchas señales argentinas solo se ven desde acá (contestan 403). Por eso **lo bloqueado por país, lo lento y lo que falla una sola noche nunca se oculta**: queda como "inestable" y cada equipo lo prueba por su cuenta. También se puede correr a mano desde la pestaña *Actions* del repositorio (*Run workflow*).

### Noticias argentinas por YouTube

TN, C5N, A24, Crónica TV y LN+ transmiten las 24 horas, gratis, en el vivo de su propio canal de YouTube. Las listas los traen solo así (o no los traen), y por eso C5N, LN+ y Crónica no aparecían. Están escritos en `Streaming.java` (`LIVE_NEWS`), con la página `youtube.com/c/canal/live` que usa [Free-TV](https://github.com/Free-TV/IPTV), y se reproducen igual que los de streaming.

- Si el canal ya está en las listas con otra señal (TN y A24), YouTube queda como **última señal de respaldo**: primero se prueba la de siempre.
- Si no está (C5N, LN+, Crónica), se agrega y la grilla lo pone en su lugar en 🇦🇷 Argentina y 📰 Noticias. Esos no se ocultan como caídos y, si YouTube los bloquea, avisan y ofrecen abrir el vivo en la app de YouTube, en vez de saltar al siguiente.

### Los 22 de Documentales

La lista y su orden están en `Documentales.java` (`BRANDS`). Solo se destacan las señales que el propio dueño publica gratis (`OFFICIAL`):

- **HGTV** y **Food Network**: Warner Bros. Discovery las transmite abiertas en Italia (en italiano). Pueden no andar fuera de Italia.
- **National Geographic**: Abu Dhabi Media publica abierta la de Abu Dhabi (en árabe).

Las copias de Discovery, History, NatGeo y demás que aparecen en algunas listas, con IPs sueltas o de cableoperadores, son señales pagas retransmitidas sin permiso: **no se destacan**. Los otros 19 no tienen hoy versión gratis y legal. People+Arts y Liv pasaron a ser Investigation Discovery; Discovery Travel & Living pasó a ser TLC; Discovery Civilization cerró en 2022. Si alguna marca abre una señal gratis, se suma a `OFFICIAL` y aparece sola en su lugar.

### Canales de streaming

La pestaña **🎙️ Streaming** no sale de una lista: los canales están escritos en `Streaming.java`. Cada uno apunta a la página `youtube.com/@canal/live`, que siempre lleva al vivo del día, así que no hace falta saber el id del video. Al verificar el canal, la app lee esa página, saca la lista **HLS** que YouTube publica para los vivos y la reproduce como cualquier otro canal. Olga y Vorterix tienen además su canal de **Twitch** de respaldo, y Luzu su canal de **Kick** (`kick.com/luzutv`): si YouTube no anda, se prueba el otro. De Kick se leen los datos públicos del canal (`kick.com/api/v2/channels/canal`), que dicen si está en vivo y cuál es su lista HLS. Para sumar otro canal que se mude a Kick alcanza con escribir su canal en `Streaming.CHANNELS`.

Si un canal no está transmitiendo, queda como caído y se vuelve a mirar a los 10 minutos. Con datos móviles no se verifican de antemano: se resuelven recién cuando elegís el canal.

El orden sale de los rankings de noviembre de 2026: primero los más vistos en vivo según [Data Trip](https://www.thedatatrip.com) (promedio de espectadores simultáneos en YouTube) y después, para los que no tienen ese dato, por vistas del mes según [YouTube Rating](https://youtuberating.com/argentina/streaming). Luzu dejó Twitch en 2025 y transmite en Kick.
- Para saber qué canales andan se combinan dos cosas: la verificación propia de la app y el [chequeo diario de IPTV4FREE](https://github.com/searadacunha/IPTV4FREE/tree/health).
- Muchos canales son **gratuitos con publicidad** (Pluto TV) o señales que los propios canales publican. Algunos pueden estar **bloqueados por país** o caerse sin aviso: la app los saltea sola.

---

## Guía de programación

- **Pluto TV:** guía de [i.mjh.nz](https://github.com/matthuisman/i.mjh.nz) (≈7,6 MB comprimida). Cubre todos los canales de Pluto Argentina.
- **Canales argentinos:** [epg-argentina](https://github.com/norbeex34/epg-argentina) (≈470 KB comprimida, se actualiza todos los días). Usa los mismos identificadores que las listas de iptv-org, así que empareja directo: Telefe, El Trece, TN, América, TV Pública, A24, Canal 26, El Nueve, Net TV, Encuentro, DeporTV, TyC Sports, Pakapaka y otros, unos 37 canales argentinos.
- **Respaldo:** [epgshare01](https://epgshare01.online/epgshare01/) (`epg_ripper_AR1`), para lo que no traiga la anterior. Tiene Telefe, El Trece, América y TV Pública, pero no TN, A24, Canal 26 ni El Nueve.
- Las guías se leen en ese orden y la primera que trae un canal gana.
- Se baja cada 12 horas en segundo plano. Con datos móviles no se vuelve a bajar salvo que sea muy vieja.
- Los canales se emparejan con la guía por su identificador (primero la variante exacta, como `@SD` o `@South`) y, si no coincide, por el nombre, sin cruzar países. Cada canal toma la programación de una sola entrada de la guía, así no se repiten programas.
- C5N, LN+ y Crónica se ven por YouTube, pero todavía no tienen guía: ninguna de las dos fuentes trae su programación.
- Se ve en la ficha del canal (*Ahora · quedan X min / Después*), en la grilla y en **Programación** (tocando la ficha, tecla INFO o menú).
- **Avisos:** en Programación, un toque (u OK con el control) sobre un programa que viene lo marca con 🔔 *Te aviso*. La alarma no es exacta (no pide el permiso de alarmas exactas): el aviso llega entre un minuto antes y un minuto después del comienzo. Si el equipo se reinicia, los avisos se vuelven a programar la próxima vez que se abre la app. Se guardan hasta 30.

---

## Transmitir a Chromecast o a la TV

Menú → **📡 Chromecast / TV**. Busca en tu Wi-Fi:

- **Chromecast** y TVs con Google Cast (protocolo propio de Cast, sin librerías de Google).
- **TVs con DLNA / UPnP** (Samsung, LG, Philips, Sony…), aunque no tengan Chromecast. Primero se les manda un flujo de video continuo y, si no lo aceptan, HLS.

El celular hace de intermediario (*proxy*) para que la TV pueda abrir canales que exigen datos especiales en el pedido. Por eso el celular tiene que quedar **en la misma red Wi-Fi**. La transmisión sigue con la pantalla apagada, y se corta desde la notificación o desde el menú.

Si un Chromecast no aparece, se puede escribir su IP a mano (puerto 8009).

---

## Problemas comunes

| Problema | Qué probar |
|---|---|
| Un canal no carga | La app prueba sus otras señales y pasa sola al siguiente. Si un canal que querés aparece "sin señal", entrá a *Ajustes → Volver a probar los canales sin señal* |
| No aparece la TV o el Chromecast | Mismo Wi-Fi, TV prendida (no en espera) y sin "aislamiento de clientes" en el router. En la TV, activá DLNA o "compartir contenido". Para Chromecast, probá con la IP |
| La guía no muestra "Ahora" | *Estado y diagnóstico* dice si se bajó y cuántos canales cubre. *Actualizar lista* la vuelve a bajar |
| No se instala encima de la versión anterior | El APK nuevo se firmó con otra llave: desinstalá la vieja primero |
| Algo raro | **Menú → 📊 Estado y diagnóstico → Compartir**, y mandá el texto |

---

## Compilar desde el código

La app se arma **sin Gradle ni Android Studio**, con las herramientas de Android que vienen en Ubuntu/Debian. Es Java 8 sin librerías externas.

### Requisitos (Ubuntu / Debian)

```bash
sudo apt-get update
sudo apt-get install -y openjdk-21-jdk-headless aapt apksigner zipalign \
    dalvik-exchange android-sdk-platform-23 python3
```

### Armar el APK

```bash
./build.sh                 # => build/tvcanales.apk
```

### Publicar una versión

1. Subí `versionCode` y `versionName` en `AndroidManifest.xml` y agregá una fila al historial de versiones.
2. Armá el APK **con tu llave** (`TVCANALES_KEYSTORE=/ruta/a/la/llave ./build.sh`) y copialo a `apk/tvcanales.apk`.
3. Actualizá `apk/version.json` con el mismo número y nombre, y las novedades (un texto o una lista):

   ```json
   {
     "versionCode": 17,
     "versionName": "2.6",
     "novedades": ["La app avisa cuando hay versión nueva y se actualiza sola"]
   }
   ```

4. Subí el APK y `version.json` **en el mismo commit**. Las apps instaladas lo ven en las horas siguientes.

`version.json` nunca tiene que anunciar un número más nuevo que el APK de `apk/`: la app compara el APK bajado con el número anunciado y, si no coinciden, no lo instala (las pruebas también lo revisan contra `AndroidManifest.xml`).

El script compila el Java, lo pasa a `classes.dex`, empaqueta recursos y manifiesto, agrega `supportsPictureInPicture` al manifiesto ya compilado (con `tools/patch_manifest.py`) y alinea y firma el APK.

### La llave de firma

Android solo instala una actualización encima de otra si las dos están firmadas con **la misma llave**. Por seguridad, la llave **no está en el repositorio** (ver `.gitignore`).

- Guardala fuera del repo e indicá dónde está:

  ```bash
  TVCANALES_KEYSTORE=/ruta/segura/debug.keystore ./build.sh
  ```

- O copiala como `debug.keystore` en la carpeta del proyecto (git la ignora).
- Si no hay llave, `build.sh` crea una nueva y avisa. Los APK firmados con esa llave no se instalan encima de los anteriores.

### Pruebas

```bash
./build.sh test
```

Corren en la JVM, sin celular. Cubren el lector de listas M3U, el orden de canales, la verificación de canales, el protocolo Cast con un Chromecast simulado, DLNA con una TV simulada, el relé de video, las fuentes, la unificación de duplicados, las pestañas, la grilla de cable, la guía de programación, los avisos de programas, exportar e importar favoritos (con la página para recibirlos simulada), los 22 de Documentales, la fila de favoritos del inicio de la tele, el chequeo de IPTV4FREE y los canales de streaming (con un YouTube, un Twitch y un Kick simulados).

Para sumar pruebas con datos reales, pasá rutas a archivos bajados:

```bash
REAL_CATALOG=catalog.json REAL_FREETV=playlist.m3u8 REAL_PLUTO=pluto_ar.m3u \
REAL_PLUTOEPG=all.xml.gz REAL_HEALTH=health.json ./build.sh test
```

Para ver cuántos canales argentinos empareja una guía (cualquiera de las dos), con la lista `ar.m3u` de iptv-org:

```bash
REAL_AR=ar.m3u REAL_AREPG=guia.xml.gz ./build.sh test
```

Muestra cuántos canales tienen *Ahora*, cuáles de los principales (Telefe, El Trece, TN, América, TV Pública, A24…) tienen guía y cuáles no están en la lista.

---

## Cómo está hecha

```
AndroidManifest.xml      manifiesto (minSdk 21, targetSdk 33, celular + Android TV)
build.sh                 armado y pruebas, sin Gradle
res/drawable/            íconos y banner (los genera tools/make_icons.py)
tools/
  make_icons.py          dibuja íconos, banner y los íconos de la ventana flotante
  patch_manifest.py      agrega supportsPictureInPicture al manifiesto binario
  Revision.java          la revisión nocturna (la corre .github/workflows/revision-nocturna.yml)
src/app/tvcanales/
  MainActivity.java      pantalla, reproductor, gestos, control remoto, guía, menú, ficha, ventana flotante
  M3u.java               lector de listas M3U (#EXTINF, tvg-id, logo, categoría, cabeceras)
  ChannelOrder.java      orden de la lista principal (El Trece, ESPN Premium, Telefe BA, lista elegida…)
  Sources.java           fuentes extra, unión y unificación de canales repetidos
  Tabs.java              pestañas: Argentina, Fútbol, Noticias, Documentales, Películas…
  Documentales.java      los 22 canales de Documentales, su orden y cuáles tienen señal oficial y gratis
  Grilla.java            grilla de cable de la pestaña Argentina: qué canales entran y en qué orden
  Streaming.java         pestaña Streaming y noticias por YouTube: canales, y cómo llegar a su vivo en YouTube, Twitch o Kick
  Labels.java            nombres de países y categorías en castellano
  StreamProbe.java       verificación de canales (memoria de vivos y caídos)
  Timeshift.java         pausar y volver atrás: guarda los segmentos del vivo y se los sirve al reproductor con retraso
  RemoteHealth.java      chequeo diario de IPTV4FREE (y lector de la revisión nocturna, que usa el mismo formato)
  Nightly.java           revisión nocturna: qué se da por caído, noches seguidas, health.json y canales.m3u
  Epg.java               lector XMLTV propio, liviano y en una sola pasada
  LogoLoader.java        logos con caché en memoria y en disco
  CastClient.java        protocolo Google Cast (CASTV2) sin librerías
  CastDiscovery.java     búsqueda de Chromecasts (mDNS) y de TVs (SSDP)
  SsdpDiscovery.java     búsqueda UPnP / DLNA
  DlnaClient.java        control de TVs DLNA (AVTransport, RenderingControl)
  CastController.java    conexión, formato y volumen para Chromecast y DLNA
  StreamProxy.java       proxy local para la TV: reescribe HLS y arma flujo MPEG-TS continuo
  CastService.java       servicio en primer plano mientras se transmite
  Reminders.java         "Avisame cuando empiece": lista de avisos, cuándo avisar y cuándo despertar
  ReminderReceiver.java  la alarma del aviso: muestra la notificación y programa la siguiente
  Backup.java            exportar e importar favoritos y ajustes: el código de texto y qué claves se pasan
  HomeRow.java           fila Favoritos del inicio de Android TV: qué canales van y qué se cambia (lógica pura)
  HomeChannel.java       fila Favoritos: la escribe en el proveedor de canales de la tele, en segundo plano
  ImportServer.java      página chiquita en la red de la casa para mandar el código desde el celular a la TV
  MiniJson.java          JSON mínimo
  Filters.java           opciones de los filtros de país y categoría de la guía
  Preload.java           cuándo se precarga el canal siguiente y cuál
  Update.java            actualización desde GitHub: lee apk/version.json y decide cuándo avisar
  ApkProvider.java       le pasa al instalador de Android el APK bajado (solo ese archivo, solo lectura)
test/                    pruebas en la JVM
```

Decisiones de diseño:

- **Sin dependencias:** usa el reproductor del sistema (`MediaPlayer`), Java 8 sin lambdas y nada de Gradle, para que el APK sea mínimo y arranque rápido incluso en sticks viejos.
- **Todo en segundo plano:** listas, guía, logos y verificaciones corren en hilos propios. La pantalla siempre responde.
- **Se cuida el consumo:** la precarga y la descarga de la guía se frenan con datos móviles. La precarga también se puede apagar en *Ajustes → Precargar el canal siguiente*, por ejemplo si el Wi-Fi es lento o tiene límite.

---

## Historial de versiones

| Versión | Cambios |
|---|---|
| **4.2** | Revisión nocturna: todas las noches GitHub prueba todas las señales y publica qué anda; la app oculta las que desaparecieron dos noches seguidas (nunca lo bloqueado por país). Publica también `canales.m3u` para usar los canales en cualquier reproductor IPTV, por ejemplo en un iPhone |
| **4.1** | Pausar y volver atrás en vivo: la app guarda hasta 30 minutos del canal que estás mirando (en Wi-Fi de entrada; con datos, desde que ponés pausa) y te deja pausar, volver y adelantar de a 30 segundos y volver al vivo. Se borra al cambiar de canal. Solo canales HLS (la mayoría) |
| **4.0** | **Menú de la tele más rápido y simple:** OK abre el menú de un toque, aparece sin animación, en dos columnas de una línea y con el foco bien marcado. La guía abre más rápido (los nombres de los canales se preparan una sola vez) y no se redibuja si no cambió nada. **Teclas de colores:** 🔴 ocultar canal (con lista en Ajustes para que vuelva), 🟢 favorito, 🟡 canal anterior, 🔵 guía. En el celular no cambia nada |
| **3.9** | **Favoritos en el inicio de Android TV:** una fila con tus favoritos en el inicio de la tele (Android 8+); tocás uno y abre directo en ese canal. Nuevo permiso `WRITE_EPG_DATA`, solo para escribir esa fila |
| **3.8** | **Documentales con los 22 canales:** después de los argentinos van, en orden, los de la lista que tienen señal gratis y oficial (hoy HGTV, Food Network y National Geographic). Las copias pagas sin permiso no se destacan |
| **3.7** | **Pasar favoritos y ajustes a otro equipo:** Ajustes → Exportar arma un código; en la TV, Ajustes → Recibir desde el celular lo toma desde el navegador del celular (mismo Wi-Fi). Los favoritos se suman, los ajustes se reemplazan, y siempre pregunta antes |
| **3.6** | **Avisame cuando empiece:** en Programación se toca un programa que viene y llega una notificación cuando arranca; tocarla abre ese canal. Sin permisos nuevos |
| **3.5** | **Kick de respaldo:** si el vivo de YouTube de Luzu TV no anda, se prueba su canal de Kick. Si Kick frena el pedido, Diagnóstico lo dice (no lo confunde con "no está en vivo") |
| **3.4** | **C5N, LN+ y Crónica TV en vivo** desde el vivo de YouTube de cada canal, en su lugar de la grilla (Argentina y Noticias). TN y A24 suman YouTube como señal de respaldo. Si YouTube los bloquea, avisa y ofrece abrirlos en la app de YouTube |
| **3.3** | Acomodar a gusto: manteniendo 1 s una pestaña de la guía se arrastra a otro lugar de la barra, y en Favoritos se arrastran los canales para cambiar el orden (o a 🗑 para quitarlos). Con el control: OK sostenido 1 s y las flechas. El orden queda guardado |
| **3.2** | YouTube: primero la página móvil como iPhone, después las apps de YouTube con versiones de 2026 (TV, web móvil, web, Android) y la sesión de visitante de la página. Si YouTube igual lo bloquea, un toque abre el vivo en la app de YouTube. El aviso ya no queda tapado por el cartel del canal (antes el toque no hacía nada). Diagnóstico dice qué contestó cada paso |
| **3.1** | Streaming: los canales no se ocultan nunca (marcan "🔴 en vivo" o "fuera del aire ahora"), y si elegís uno que no está transmitiendo te avisa en vez de saltar a otro. YouTube se lee como Safari y, si la página no trae el vivo, se le pide como sus apps (Android VR, iOS, TV); el motivo de cada falla queda en Diagnóstico |
| **3.0** | La actualización ya no puede leer una copia vieja de GitHub: pide el último commit y baja aviso y APK de ese commit exacto. Las ventanas no se apilan ni se cortan abajo (los botones de "Hay una versión nueva" quedaban fuera de la pantalla). Interruptores de Ajustes con palanca visible |
| **2.9** | Pestaña nueva **🎙️ Streaming** con los canales de streaming argentinos en vivo (Luzu TV, Bondi Live, Olga, La Casa, AZZ, Urbana Play, Vorterix, Gelatina, Blender y Neura), los más vistos primero. Se reproducen desde el vivo de YouTube, con Twitch de respaldo para Olga y Vorterix |
| **2.8** | **Pestaña Argentina ordenada como una grilla de cable**: por categoría y con los de más rating primero (SMAD para aire, Kantar IBOPE para cable). El interior, radios y religiosos pasan a la pestaña nueva **🧭 Interior y más**. Fútbol y Noticias ponen primero a los argentinos con más rating. **⭐ Favoritos** pasa a ser la primera pestaña |
| **2.7** | Grilla: las iniciales de respaldo ya no se ven detrás de los logos; buscador oscuro y redondeado |
| **2.6** | **Se actualiza desde GitHub**: avisa una vez por versión cuando hay una nueva en `apk/version.json`, la baja (con datos móviles pregunta antes) y abre el instalador de Android. *Ajustes → Buscar actualización* para buscar a mano |
| **2.5** | Interruptor **Precargar el canal siguiente** en Ajustes (prendido de fábrica). Apagado, la app no prepara el canal de al lado y el diagnóstico lo muestra |
| **2.4** | **Mismo estilo en todas las ventanas**: elegir Chromecast/TV, escribir la IP, la programación del canal, el diagnóstico y los filtros de país y categoría ahora se abren como hoja (abajo en el celular, al centro en la TV), con el filtro elegido marcado y el programa en el aire destacado |
| **2.3** | **Guía argentina nueva** ([epg-argentina](https://github.com/norbeex34/epg-argentina)): suma TN, A24, Canal 26, El Nueve, Net TV, Encuentro y DeporTV; epgshare01 queda de respaldo. Ya no se repiten programas cuando la guía trae varias variantes del mismo canal, y la TV Pública se reconoce aunque venga sin identificador |
| **2.2** | Botón **Chromecast / TV** en la primera fila del menú |
| **2.1** | Menú nuevo con íconos (hoja que sube en el celular), ajustes con interruptores, pestaña **⚽ Fútbol**, guía con pestañas redondeadas |
| **2.0** | **Estado y diagnóstico** compartible, canales caídos ocultos o al final, **volver al canal anterior**, **temporizador de apagado**, seguir con el último canal al abrir |
| **1.9** | **Guía de programación** (Ahora / Después), pestaña **Noticias**, canales argentinos primero en cada pestaña |
| **1.8** | **Pestañas** y grilla con **logos**, **Pluto TV Argentina**, canales repetidos unificados con señales de respaldo, **favoritos**, **recientes**, números del control, **precarga** del canal siguiente |
| **1.7** | Fuentes del repo **IPTV4FREE**, M3UPT, Free-TV e iptv-org completa |
| **1.6** | Transmisión a **TVs con DLNA** (no solo Chromecast) |
| **1.5** | El Trece primero, filtros por **país** y **categoría** |
| **1.4** | Menú, **Chromecast**, **ventana flotante** |
| **1.3** | ESPN Premium corregido (sacada la versión solo audio) |
| **1.2** | Versión para celular: gestos, búsqueda, verificación de canales con salto automático |
| **1.0 – 1.1** | Primera versión: abre y reproduce, cambio de canal y volumen con el control; orden de canales elegido |

---

## Créditos y aviso legal

- Listas: [iptv-org](https://github.com/iptv-org/iptv), [Free-TV/IPTV](https://github.com/Free-TV/IPTV), [IPTV4FREE](https://github.com/searadacunha/IPTV4FREE), [M3UPT](https://m3upt.com), [BuddyChewChew/pluto](https://github.com/BuddyChewChew/pluto).
- Guías: [i.mjh.nz (Matt Huisman)](https://github.com/matthuisman/i.mjh.nz), [epg-argentina](https://github.com/norbeex34/epg-argentina), [epgshare01](https://epgshare01.online).

**TV Canales no aloja ni retransmite contenido propio.** Solo reproduce direcciones públicas que figuran en listas de terceros, tal como lo haría cualquier reproductor (VLC, Kodi…). Los canales, marcas y logos pertenecen a sus dueños. Si alguna señal no debería estar disponible, el reclamo corresponde a la lista de origen. Usala respetando las leyes de tu país.
