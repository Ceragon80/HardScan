#!/bin/bash
# A few tests at once, quickly, while working: test.sh CaShareTest SteadyTest. Before a release the whole check.sh.
# Classes stay in $CACHE/quick, to run the tools of this folder: java -cp $CACHE/quick:$CACHE/run.jar dev.hardscan.radio.PagePreview …
set -e
cd "$(dirname "$0")/../.."
CACHE=${CACHE:-$HOME/.cache/radio-lab}; O=$CACHE/quick
[ -f "$CACHE/api34.jar" ] && [ -f "$CACHE/run.jar" ] || { echo "сначала bash tools/offline/check.sh"; exit 1; }
rm -rf "$O"; mkdir -p "$O"
javac -nowarn -encoding UTF-8 -proc:none -cp "$CACHE/api34.jar" -d "$O" $(ls src/dev/hardscan/radio/*.java | grep -vE '/(CloudJob|CloudPanel|CloudAuth|RadioActivity)\.java') \
    tools/offline/stub/*.java tools/offline/{GraphPreview,Feed,JumpAudit,PlacesMaker,BlinkAudit,PagePreview}.java $(grep -L Cloud tests/*.java)
for t in "$@"; do java -Djava.awt.headless=true -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "$O:$CACHE/run.jar" "dev.hardscan.radio.$t" 2>&1 | tail -5 & done; wait
