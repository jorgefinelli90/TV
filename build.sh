#!/usr/bin/env bash
# Compila TV Canales sin Gradle, con las herramientas de Android de Ubuntu/Debian.
#   ./build.sh         -> genera build/tvcanales.apk
#   ./build.sh test    -> corre las pruebas en la JVM (no hace falta un celular)
# La llave de firma se busca en $TVCANALES_KEYSTORE o, si no está definida, en ./debug.keystore.
set -euo pipefail
cd "$(dirname "$0")"

SDK=/usr/lib/android-sdk
JAR=$SDK/platforms/android-23/android.jar
DX=$SDK/build-tools/debian/dx
OUT=build

if [ "${1:-}" = "test" ]; then
  rm -rf $OUT/test && mkdir -p $OUT/test
  javac --release 8 -Xlint:-options -d $OUT/test src/app/tvcanales/M3u.java src/app/tvcanales/Labels.java src/app/tvcanales/ChannelOrder.java \
    src/app/tvcanales/StreamProbe.java src/app/tvcanales/MiniJson.java src/app/tvcanales/CastClient.java \
    src/app/tvcanales/StreamProxy.java src/app/tvcanales/CastController.java \
    src/app/tvcanales/CastTarget.java src/app/tvcanales/DlnaClient.java src/app/tvcanales/SsdpDiscovery.java src/app/tvcanales/Sources.java src/app/tvcanales/Tabs.java src/app/tvcanales/Grilla.java src/app/tvcanales/Epg.java src/app/tvcanales/RemoteHealth.java src/app/tvcanales/Filters.java src/app/tvcanales/Preload.java src/app/tvcanales/Update.java src/app/tvcanales/Streaming.java src/app/tvcanales/Reminders.java src/app/tvcanales/Backup.java src/app/tvcanales/ImportServer.java src/app/tvcanales/Documentales.java src/app/tvcanales/HomeRow.java src/app/tvcanales/TvKeys.java src/app/tvcanales/Timeshift.java src/app/tvcanales/Nightly.java \
    test/M3uTest.java test/StreamProbeTest.java test/CastTest.java test/DlnaTest.java test/SourcesTest.java test/EpgTest.java test/FiltersTest.java test/PreloadTest.java test/UpdateTest.java test/GrillaTest.java test/StreamingTest.java test/OrderTest.java test/RemindersTest.java test/BackupTest.java test/DocumentalesTest.java test/HomeRowTest.java test/TvMenuTest.java test/TimeshiftTest.java test/NightlyTest.java
  # certificado de mentira para el "Chromecast" de las pruebas
  keytool -genkeypair -keystore $OUT/test/fake.jks -storepass changeit -keypass changeit -alias fake \
    -keyalg RSA -keysize 2048 -validity 30 -dname "CN=fake-chromecast" >/dev/null 2>&1
  java -cp $OUT/test M3uTest
  java -cp $OUT/test StreamProbeTest
  java -Dtest.keystore=$OUT/test/fake.jks -cp $OUT/test CastTest
  java -cp $OUT/test DlnaTest
  java -Dreal.catalog="${REAL_CATALOG:-}" -Dreal.freetv="${REAL_FREETV:-}" -Dreal.pluto="${REAL_PLUTO:-}" -Dreal.health="${REAL_HEALTH:-}" -cp $OUT/test SourcesTest
  java -Dreal.pluto="${REAL_PLUTO:-}" -Dreal.plutoepg="${REAL_PLUTOEPG:-}" \
    -Dreal.ar="${REAL_AR:-}" -Dreal.arepg="${REAL_AREPG:-}" -cp $OUT/test EpgTest
  java -cp $OUT/test FiltersTest
  java -cp $OUT/test PreloadTest
  java -cp $OUT/test UpdateTest
  java -Dreal.ar="${REAL_AR:-}" -Dreal.freetv="${REAL_FREETV:-}" -cp $OUT/test GrillaTest
  java -cp $OUT/test OrderTest
  java -cp $OUT/test TimeshiftTest
  java -cp $OUT/test NightlyTest
  java -cp $OUT/test StreamingTest
  java -cp $OUT/test RemindersTest
  java -cp $OUT/test BackupTest
  java -Dreal.freetv="${REAL_FREETV:-}" -Dreal.pluto="${REAL_PLUTO:-}" -cp $OUT/test DocumentalesTest
  java -cp $OUT/test HomeRowTest
  java -cp $OUT/test TvMenuTest
  exit 0
fi

rm -rf $OUT && mkdir -p $OUT/classes $OUT/gen

# Íconos
mkdir -p res/drawable
python3 tools/make_icons.py res/drawable

# Java -> .class (Java 8, sin lambdas) -> classes.dex
javac --release 8 -Xlint:-options -cp "$JAR" -d $OUT/classes src/app/tvcanales/*.java
"$DX" --dex --min-sdk-version=21 --output=$OUT/classes.dex $OUT/classes

# Recursos + manifest -> APK sin firmar, y le sumo el dex
aapt package -f -M AndroidManifest.xml -S res -I "$JAR" -F $OUT/unsigned.apk
(cd $OUT && aapt add unsigned.apk classes.dex >/dev/null)

# aapt (con el android.jar 23) no conoce supportsPictureInPicture: se agrega al manifest ya compilado
python3 tools/patch_manifest.py $OUT/unsigned.apk $OUT/patched.apk
mv $OUT/patched.apk $OUT/unsigned.apk

# Alinear y firmar (clave de depuración propia, se crea la primera vez)
KS="${TVCANALES_KEYSTORE:-debug.keystore}"
if [ ! -f "$KS" ]; then
  echo "AVISO: no encontré la llave de firma ($KS): creo una nueva." >&2
  echo "       Un APK firmado con otra llave no se instala encima del anterior (hay que desinstalar primero)." >&2
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias tvcanales -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=TV Canales" >/dev/null 2>&1
fi
zipalign -f -p 4 $OUT/unsigned.apk $OUT/aligned.apk
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out $OUT/tvcanales.apk $OUT/aligned.apk
apksigner verify --verbose $OUT/tvcanales.apk | head -5
echo "APK listo: $OUT/tvcanales.apk ($(du -h $OUT/tvcanales.apk | cut -f1))"
