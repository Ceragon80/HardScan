#!/bin/bash
# All checks before a commit, side by side; about a minute and a half on four cores.
#   bash tools/offline/check.sh [raw.bin]
# With raw.bin (an unpacked recording of 30 MB or more) also a session with three breaks of the link is played.
# Needs JDK 21 and python3. The two framework jars (300 MB) come from Maven Central once, into $CACHE.
R=$(cd "$(dirname "$0")/../.." && pwd); H=$R/tools/offline; CACHE=${CACHE:-$HOME/.cache/radio-lab}
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; export PYTHONDONTWRITEBYTECODE=1
mkdir -p "$CACHE"; cd "$R" || exit 1
O=$(mktemp -d "$CACHE/run.XXXXXX") || exit 1
jar() {   # version, name, SHA-256
  [ -s "$CACHE/$2" ] || curl -fsSL "https://repo.maven.apache.org/maven2/org/robolectric/android-all/$1/android-all-$1.jar" -o "$CACHE/$2.part" && [ ! -e "$CACHE/$2.part" ] || mv "$CACHE/$2.part" "$CACHE/$2" 2>/dev/null
  echo "$3  $CACHE/$2" | sha256sum -c --status 2>/dev/null || { echo "Нет $2: android-all-$1.jar не скачан или повреждён. При ошибке 429 подождать и повторить."; return 1; }
}
# Compiled against API 34, run on the jar of the CI.
jar 14-robolectric-10818077 api34.jar 6be2218c6a53fe3c57bc22ebdc723edcb7270a8a6f187545708aa5c0ed813977 & one=$!
jar 12.1-robolectric-8229987 run.jar 75e7ac8ad3817d4cdfa24c8479ea8244b752575b03122d79d1e5a4f6e4f33879 && wait $one || exit 1
mkdir -p "$O/test" "$O/app"
SRC=$(ls src/dev/hardscan/radio/*.java)
app() {   # with the real activity; only the cloud, which needs Google Play services, is a stub
  javac -nowarn -encoding UTF-8 -proc:none -cp "$CACHE/api34.jar" -d "$O/app" $(echo "$SRC" | grep -vE '/(CloudJob|CloudPanel|CloudAuth)\.java') "$H/stub/CloudJob.java" "$H/stub/CloudPanel.java" > "$O/app.log" 2>&1 \
    && echo "OK app" || { echo "FAIL app"; grep -A3 error "$O/app.log" | head -30; return; }
  [ -n "$RAW" ] || return
  mkdir -p "$O/e2e/files" "$O/e2e/bin" "$O/e2e/out"; cp "$H/e2e/su" "$O/e2e/bin/su"; chmod +x "$O/e2e/bin/su"; cp /bin/true "$O/e2e/helper"; ln -s "$RAW" "$O/e2e/raw"
  javac -nowarn -encoding UTF-8 -cp "$O/app:$CACHE/run.jar" -d "$O/e2e/out" $(find "$H/e2e/stub" -name '*.java') "$H/e2e/Run.java" > "$O/e2e.log" 2>&1
  PATH=$O/e2e/bin:$PATH timeout 90 java -Xmx1g -cp "$O/e2e/out:$O/app:$CACHE/run.jar" dev.hardscan.radio.Run "$O/e2e/files" "$O/e2e/helper" x >> "$O/e2e.log" 2>&1
  grep -q '"linkBreaks":3' "$O"/e2e/files/live*.jsonl && grep -q 'mtk.live.take_over.*free=paused' "$O"/e2e/files/live*.jsonl && echo "OK session with 3 breaks" || { echo "FAIL session"; tail -8 "$O/e2e.log" | cut -c1-300; }
}
host() {
  javac -nowarn -encoding UTF-8 -proc:none -cp "$CACHE/api34.jar" -d "$O/test" $(echo "$SRC" | grep -vE '/(CloudJob|CloudPanel|RadioActivity)\.java') "$H/stub/CloudJob.java" "$H/stub/RadioActivity.java" tests/*.java "$H"/*.java > "$O/test.log" 2>&1 \
    || { echo "FAIL tests do not compile"; grep -A3 error "$O/test.log" | head -40; return; }
  ls tests/*.java | xargs -n1 basename -s .java | xargs -P "$(nproc)" -I{} sh -c "java -cp '$O/test:$CACHE/run.jar' dev.hardscan.radio.{} intents > '$O/{}.log' 2>&1 && echo OK {} || { echo FAIL {}; tail -6 '$O/{}.log'; }"
}
native() { python3 -B tests/session_test.py > "$O/session.log" 2>&1 && echo "OK session_test" || { echo "FAIL session_test"; tail -5 "$O/session.log"; }; }
RAW=${1:+$(realpath "$1")}
{ app & host & native & wait; } > "$O/all.log"
grep -v '^OK' "$O/all.log"; echo "OK $(grep -c '^OK' "$O/all.log"), FAIL $(grep -c '^FAIL' "$O/all.log"); классы для просмотра записей: $O/test"
! grep -q '^FAIL' "$O/all.log"
