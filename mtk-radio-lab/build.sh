#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bt="${BUILD_TOOLS:-${ANDROID_HOME:-}/build-tools/35.0.0}"
api="${ANDROID_JAR:-${ANDROID_HOME:-}/platforms/android-35/android.jar}"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/classes" "$out/dex" dist
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -source 8 -target 8 -bootclasspath "$api:$bt/core-lambda-stubs.jar" -d "$out/classes" src/dev/hardscan/radio/*.java
(cd "$out/classes" && zip -qr "$out/classes.jar" .)
"$bt/d8" --min-api 30 --lib "$api" --output "$out/dex" "$out/classes.jar"
"$bt/aapt2" link --manifest AndroidManifest.xml -I "$api" -o "$out/app.apk"
(cd "$out/dex" && zip -q "$out/app.apk" classes.dex)
"$bt/zipalign" -f 4 "$out/app.apk" "$out/aligned.apk"
ks="${DEBUG_KEYSTORE:-$HOME/.android/mtk-radio-lab-debug.jks}"
if [ ! -f "$ks" ]; then
 mkdir -p "$(dirname "$ks")"
 keytool -genkeypair -keystore "$ks" -storepass android -keypass android -alias androiddebugkey -dname "CN=Radio Lab Debug" -keyalg RSA -keysize 2048 -validity 3650
fi
"$bt/apksigner" sign --ks "$ks" --ks-pass pass:android --key-pass pass:android --out dist/MTK-Radio-Lab.apk "$out/aligned.apk"
"$bt/apksigner" verify --verbose dist/MTK-Radio-Lab.apk
