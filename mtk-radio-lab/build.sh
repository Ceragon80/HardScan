#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bt="${BUILD_TOOLS:-${ANDROID_HOME:-}/build-tools/35.0.0}"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p dist
# Resolve the Play services AAR resources and manifests in an isolated Android project.
cp -R src assets res "$out/"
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
# Run host tests against the release Java classes before signing in CI.
if [ "${GITHUB_ACTIONS:-}" = true ]; then
  framework="$out/android-all.jar"
  curl --fail --silent --show-error --location --retry 3 \
    https://repo.maven.apache.org/maven2/org/robolectric/android-all/12.1-robolectric-8229987/android-all-12.1-robolectric-8229987.jar -o "$framework"
  echo "75e7ac8ad3817d4cdfa24c8479ea8244b752575b03122d79d1e5a4f6e4f33879  $framework" | sha256sum -c -
  auth=$(find "$out/build/intermediates/javac" -path '*/dev/hardscan/radio/CloudAuth.class' -print -quit)
  test -n "$auth"
  classes=${auth%/dev/hardscan/radio/CloudAuth.class}
  java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -proc:none -cp "$classes:$framework" \
    -d "$out/host-tests" tests/{CaShareTest,MenuTest,SteadyTest,CloudAuthTest,CloudTest,LteReportTest,ManualExportTest,CaCardTest,RawTeeTest,RelinkTest,TimingAdvanceTest,OverviewLayoutTest,CarrierLayoutTest,P34RadioTest,EmLteScanTest,EmNetTest,GsmScreenTest,NrTest,UmtsTest,GsmTreeTest,SignalTest,SpeedTestTest,FaultTest,ReportTest,DriveTest,HelpTest,DesignTest,VolteEventsTest,ScreenAuditTest,UiScreenTraceTest,ExpertLteTest,ExpertLteEventsTest,PcellNearBlerTest,IcdNativeTest,NrNativeTest,AndroidOnlyTest,MapTest,PageSwipeTest,ModemLockTest,ModemProbeTest,AndroidToldTest,QosAskedTest,HeatTest,LinkCheckTest,CallPathTest,ImsCallTest}.java
  for test in CaShareTest MenuTest SteadyTest CloudAuthTest CloudTest LteReportTest ManualExportTest CaCardTest RawTeeTest RelinkTest TimingAdvanceTest OverviewLayoutTest CarrierLayoutTest P34RadioTest EmLteScanTest EmNetTest GsmScreenTest NrTest UmtsTest GsmTreeTest SignalTest SpeedTestTest FaultTest ReportTest DriveTest HelpTest DesignTest VolteEventsTest ScreenAuditTest UiScreenTraceTest ExpertLteTest ExpertLteEventsTest PcellNearBlerTest IcdNativeTest NrNativeTest AndroidOnlyTest MapTest PageSwipeTest ModemLockTest ModemProbeTest AndroidToldTest QosAskedTest HeatTest LinkCheckTest CallPathTest ImsCallTest; do
    java -cp "$out/host-tests:$classes:$framework" "dev.hardscan.radio.$test" intents
  done
fi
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
