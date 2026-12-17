#!/bin/sh
# Offline check of the decoders on a raw recording (raw-*.bin.gz from the phone).
# Needs a JDK and an android.jar with the full framework classes (android-all.jar from Robolectric works):
#   ANDROID_ALL=/path/android-all.jar sh tools/offline/run.sh raw-XXXX.bin.gz out.jsonl
# Prints the overview and the detailed blocks; writes the decoded journal rows to out.jsonl.
set -e
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../../src/dev/hardscan/radio"
out=$(mktemp -d)
# Cloud UI uses Google Play services, which is unnecessary for offline decoding.
compile_decoders() {
    for file in "$src"/*.java; do
        case "${file##*/}" in ReportProvider.java|CloudJob.java|CloudPanel.java|RadioActivity.java|LiveSession.java|CaptureService.java) continue;; esac
        set -- "$@" "$file"
    done
    javac -nowarn -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_ALL" -d "$out" "$@" "$here/LiveRaw.java" "$here/GraphPreview.java"
}
compile_decoders
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out:$ANDROID_ALL" dev.hardscan.radio.LiveRaw "$1" "$2"
