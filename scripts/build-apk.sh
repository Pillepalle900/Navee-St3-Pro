#!/usr/bin/env bash
# Builds, signs and verifies the ST3 Pro Firmware Tool APK without Gradle,
# using the raw Android SDK command line tools (aapt2, javac, d8,
# apksigner, zipalign). Useful in environments where a full Gradle +
# Google Maven sync is undesirable.
#
# Usage: ANDROID_SDK_ROOT=/opt/android-sdk BUILD_TOOLS=34.0.0 scripts/build-apk.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP="$ROOT/app"
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-/opt/android-sdk}"
BUILD_TOOLS_VERSION="${BUILD_TOOLS:-34.0.0}"
PLATFORM="${PLATFORM:-android-34}"
BT="$ANDROID_SDK_ROOT/build-tools/$BUILD_TOOLS_VERSION"
ANDROID_JAR="$ANDROID_SDK_ROOT/platforms/$PLATFORM/android.jar"
OUT="$ROOT/build"
CACHE="$ROOT/.cache"
# The d8 bundled with build-tools 34.0.0 (R8 8.2.2) crashes on the
# MethodParameters attributes that JDK 21 emits for enums/anonymous classes,
# so a current standalone D8 is fetched from Google Maven once and cached.
R8_VERSION="${R8_VERSION:-8.13.25}"
R8_JAR="${R8_JAR:-$CACHE/r8-$R8_VERSION.jar}"
PACKAGE_PATH="de/scooter/stunlock"
APP_ID="de.scooter.stunlock"

rm -rf "$OUT"
mkdir -p "$OUT/aapt2-compiled" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/unsigned" 

echo "== aapt2 compile resources =="
"$BT/aapt2" compile --dir "$APP/src/main/res" -o "$OUT/aapt2-compiled" --no-crunch

echo "== aapt2 link (resources.arsc, manifest, R.java, base apk) =="
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$APP/src/main/AndroidManifest.xml" \
  -A "$APP/src/main/assets" \
  --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --auto-add-overlay \
  -o "$OUT/unsigned/base.apk" \
  "$OUT"/aapt2-compiled/*.flat

echo "== javac =="
SOURCES_FILE="$OUT/sources.txt"
find "$APP/src/main/java" "$OUT/gen" -name '*.java' > "$SOURCES_FILE"
javac -encoding UTF-8 --release 8 -Xlint:-options \
  -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" \
  @"$SOURCES_FILE"

echo "== d8 (dex) =="
if [ ! -f "$R8_JAR" ]; then
  mkdir -p "$(dirname "$R8_JAR")"
  curl -fsSL -o "$R8_JAR" \
    "https://maven.google.com/com/android/tools/r8/$R8_VERSION/r8-$R8_VERSION.jar"
fi
find "$OUT/classes" -name '*.class' > "$OUT/classfiles.txt"
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 26 \
  --output "$OUT/dex" --lib "$ANDROID_JAR" @"$OUT/classfiles.txt"

echo "== package (merge classes.dex into base.apk) =="
cp "$OUT/unsigned/base.apk" "$OUT/unsigned/app.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned/app.apk" classes.dex)

echo "== zipalign =="
"$BT/zipalign" -f -p 4 "$OUT/unsigned/app.apk" "$OUT/unsigned/app-aligned.apk"

echo "== debug keystore + sign =="
KEYSTORE="$CACHE/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=ST3ProFirmwareTool, OU=dev, O=dev, L=dev, S=dev, C=DE"
fi
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/app-release.apk" \
  "$OUT/unsigned/app-aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --print-certs "$OUT/app-release.apk"

echo
echo "Built: $OUT/app-release.apk"
