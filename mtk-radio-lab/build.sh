#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bt="${BUILD_TOOLS:-${ANDROID_HOME:-}/build-tools/35.0.0}"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p dist
# Resolve the Play services AAR resources and manifests in an isolated Android project.
cp -R src assets "$out/"
cp cloud.gradle "$out/build.gradle"
sed 's/ package="dev.hardscan.radio.lab2"//' AndroidManifest.xml > "$out/AndroidManifest.xml"
cat > "$out/settings.gradle" <<'SETTINGS'
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = 'RadioLab'
SETTINGS
echo 'android.useAndroidX=true' > "$out/gradle.properties"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/27.3.13750724}"
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang"
mkdir -p "$out/lib/arm64-v8a"
"$cc" -Wall -Wextra -Werror -Os -fPIE -pie -Wl,-z,max-page-size=16384 -Wl,--build-id -s native/session.c -o "$out/lib/arm64-v8a/libmtkcapture.so"
if [ -z "${GRADLE_89:-}" ]; then
  curl --fail --silent --show-error --location --retry 3 https://services.gradle.org/distributions/gradle-8.9-bin.zip -o "$out/gradle.zip"
  echo "d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab  $out/gradle.zip" | sha256sum -c -
  unzip -q "$out/gradle.zip" -d "$out"
  GRADLE_89="$out/gradle-8.9/bin/gradle"
fi
env -u RADIO_LAB_KEYSTORE -u RADIO_LAB_KEYSTORE_PASSWORD -u DEBUG_KEYSTORE -u SIGNING_PASSWORD_FILE \
  "$GRADLE_89" --project-dir "$out" --no-daemon :assembleRelease
apk=$(find "$out/build/outputs/apk/release" -name '*-unsigned.apk' -print -quit)
unzip -Z1 "$apk" | grep -Fx 'lib/arm64-v8a/libmtkcapture.so'
"$bt/zipalign" -f 4 "$apk" "$out/aligned.apk"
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
"$bt/apksigner" sign --ks "$ks" --ks-pass "$password" --out dist/MTK-Radio-Lab.apk "$out/aligned.apk"
"$bt/apksigner" verify --verbose --print-certs dist/MTK-Radio-Lab.apk
