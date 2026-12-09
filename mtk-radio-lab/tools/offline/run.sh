#!/bin/sh
# Offline check of the decoders on a raw recording (raw-*.bin.gz from the phone).
# Needs a JDK and an android.jar with the full framework classes (android-all.jar from Robolectric works):
#   ANDROID_ALL=/path/android-all.jar sh tools/offline/run.sh raw-XXXX.bin.gz out.jsonl
# Prints the overview and the detailed blocks; writes the decoded journal rows to out.jsonl.
set -e
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../../src/dev/hardscan/radio"
out=$(mktemp -d)
javac -nowarn -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_ALL" -d "$out" "$src"/*.java "$here/LiveRaw.java"
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out:$ANDROID_ALL" dev.hardscan.radio.LiveRaw "$1" "$2"
