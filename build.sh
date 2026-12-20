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
javac -encoding UTF-8 --release 8 -cp "$AJAR" -d "$BUILD/classes" \
    $(find "$SRC/java" "$BUILD/gen" -name '*.java')

echo "== d8 =="
"$BT/d8" --min-api 26 --lib "$AJAR" --output "$BUILD/dex" \
    $(find "$BUILD/classes" -name '*.class')

echo "== add classes.dex =="
cp "$BUILD/unsigned.apk" "$BUILD/staged.apk"
( cd "$BUILD/dex" && "$BT/aapt" add ../staged.apk classes.dex >/dev/null )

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
