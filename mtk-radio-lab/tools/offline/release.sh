#!/bin/bash
# After the push of a new version: waits for the build, checks number and certificate, writes the status and pushes it.
#   bash mtk-radio-lab/tools/offline/release.sh 3.23 3.24 'что нового, коротко'
# Old version, new version, note; TRAILER= in the environment is put under the commit message. Prints the link for the owner. Needs gh with access to the repository.
cd "$(dirname "$0")/../../.." || exit 1
[ $# = 3 ] || { sed -n 2,4p "$0"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "есть незаписанные правки"; exit 1; }
[ -z "$(git log origin/radio-lab..HEAD --oneline)" ] || { echo "есть неотправленные коммиты"; exit 1; }
S=$(git rev-parse HEAD); R=repos/Ceragon80/HardScan; O=$(mktemp)
for i in $(seq 55); do
  l=$(gh api "$R/actions/runs?head_sha=$S" -q '.workflow_runs[]|select(.name=="MTK Radio Lab APK")|"\(.id) \(.status) \(.conclusion) \(.check_suite_id)"' 2>/dev/null | head -1)
  read -r id status result suite <<< "$l"; [ "$status" = completed ] && break; sleep 10
done
[ "$result" = success ] || { echo "сборка: $l"; exit 1; }
{ echo "$l"; gh api "$R/actions/runs/$id/artifacts" -q '.artifacts[]|"\(.id) \(.digest)"'
  for c in $(gh api "$R/check-suites/$suite/check-runs" -q '.check_runs[].id'); do gh api "$R/check-runs/$c/annotations" -q '.[].message'; done; } > "$O"
python3 -B mtk-radio-lab/tools/offline/status.py "$O" "$1" "$2" "$3" "$S" && git commit -qam "Status: Radio Lab $2 verified build${TRAILER:+

$TRAILER}" && git push -q origin radio-lab
git status -sb | head -2
