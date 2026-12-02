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
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/27.3.13750724}"
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang"
mkdir -p "$out/lib/arm64-v8a"
"$cc" -Wall -Wextra -Werror -Os -fPIE -pie -Wl,-z,max-page-size=16384 -Wl,--build-id -s native/session.c -o "$out/lib/arm64-v8a/libmtkcapture.so"
(cd "$out/dex" && zip -q "$out/app.apk" classes.dex)
(cd "$out" && zip -q app.apk lib/arm64-v8a/libmtkcapture.so)
"$bt/zipalign" -f 4 "$out/app.apk" "$out/aligned.apk"
ks="${DEBUG_KEYSTORE:-$HOME/.android/mtk-radio-lab-debug.jks}"
password="pass:android"
if [ -n "${SIGNING_PASSWORD_FILE:-}" ]; then
 [ -f "$ks" ]
 password="file:$SIGNING_PASSWORD_FILE"
fi
if [ ! -f "$ks" ]; then
 mkdir -p "$(dirname "$ks")"
 keytool -genkeypair -keystore "$ks" -storepass android -keypass android -alias androiddebugkey -dname "CN=Radio Lab Debug" -keyalg RSA -keysize 2048 -validity 3650
fi
"$bt/apksigner" sign --ks "$ks" --ks-pass "$password" --key-pass "$password" --out dist/MTK-Radio-Lab.apk "$out/aligned.apk"
"$bt/apksigner" verify --verbose dist/MTK-Radio-Lab.apk
