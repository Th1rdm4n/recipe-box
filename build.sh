#!/bin/bash
# Recipe Box — manual build-tools pipeline (no Gradle: Java networking is
# blocked on this VM, and none is needed — everything below is local).
#   aapt package (resources + R.java) -> javac -> d8 -> aapt add classes.dex
#   -> zipalign -> apksigner (debug key) -> verify + badging
set -euo pipefail

source "$HOME/workspace/tools/android-env.sh"
cd "$(dirname "$0")"

BT="$ANDROID_HOME/build-tools/34.0.0"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
SRC=app/src/main
BUILD=build
OUT=Recipe-Box.apk
# Bundled ZXing core (QR setup sharing, v1.8.0; Apache-2.0, see
# third-party/ZXing-LICENSE.txt). Fetched with curl from Maven Central
# (Java downloads are blocked on this VM):
#   curl -o libs/core-3.5.4.jar \
#     https://repo1.maven.org/maven2/com/google/zxing/core/3.5.4/core-3.5.4.jar
ZXING=libs/core-3.5.4.jar
if [ ! -f "$ZXING" ]; then
    echo "Missing $ZXING — fetch it with curl from Maven Central (see build.sh header)" >&2
    exit 1
fi

rm -rf "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

echo "== aapt: package resources + generate R.java =="
"$BT/aapt" package -f \
    -M "$SRC/AndroidManifest.xml" \
    -S "$SRC/res" \
    -A "$SRC/assets" \
    -I "$AJAR" \
    -J "$BUILD/gen" \
    -F "$BUILD/unsigned.apk"

echo "== javac =="
javac -encoding UTF-8 --release 8 -cp "$AJAR:$ZXING" -d "$BUILD/classes" \
    $(find "$SRC/java" "$BUILD/gen" -name '*.java')

echo "== d8 =="
# build-tools 34's bundled d8 (R8 8.2.2) crashes with an internal NPE
# on the ZXing jar (pdf417 DecodedBitStreamParser$Mode) — same failure
# as the Jetpack Tiles jars. The cmdline-tools r8.jar (8.2.33+) dexes
# it cleanly, so prefer that; fall back to a local libs/r8.jar, then
# to build-tools d8 (which will fail on ZXing until it is fixed).
R8JAR=""
for cand in "$ANDROID_HOME/cmdline-tools/latest/lib/r8.jar" "libs/r8.jar"; do
    if [ -f "$cand" ]; then R8JAR="$cand"; break; fi
done
if [ -n "$R8JAR" ]; then
    java -cp "$R8JAR" com.android.tools.r8.D8 --min-api 26 --lib "$AJAR" \
        --output "$BUILD/dex" $(find "$BUILD/classes" -name '*.class') "$ZXING"
else
    "$BT/d8" --min-api 26 --lib "$AJAR" --output "$BUILD/dex" \
        $(find "$BUILD/classes" -name '*.class') "$ZXING"
fi

echo "== add dex =="
cp "$BUILD/unsigned.apk" "$BUILD/staged.apk"
( cd "$BUILD/dex" && "$BT/aapt" add ../staged.apk classes*.dex >/dev/null )

echo "== zipalign + sign =="
"$BT/zipalign" -f 4 "$BUILD/staged.apk" "$BUILD/aligned.apk"
"$BT/apksigner" sign \
    --ks "$HOME/.android/debug.keystore" \
    --ks-pass pass:android --key-pass pass:android \
    --out "$OUT" "$BUILD/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --print-certs "$OUT"
"$BT/aapt" dump badging "$OUT" | head -6
ls -la "$OUT"
