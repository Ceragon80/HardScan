#!/bin/bash
# Are the fields of every message on the screen read to the end? Counts by kind: OK, PART (stopped), REST (bytes left), HEX, NONE.
#   bash tools/offline/messages.sh CLASSES raw.bin [...]     CLASSES: the folder check.sh prints
# Several recordings go side by side, no more than three at once. Prints names and counts only, no contents.
R=$(cd "$(dirname "$0")/../.." && pwd); C=$1; shift; JAR=${CACHE:-$HOME/.cache/radio-lab}/run.jar
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$R" || exit 1
T=$(mktemp -d); trap 'rm -r "$T"' EXIT
# The app does not keep the messages; a copy of LteSignal that does stands before it.
sed 's/^        length=data.length;/&Kept.ALL.add(this);/; $a final class Kept { static final java.util.List<LteSignal> ALL=new java.util.ArrayList<>(); }' src/dev/hardscan/radio/LteSignal.java > "$T/LteSignal.java"
cat > "$T/Messages.java" <<'J'
package dev.hardscan.radio;
import java.io.*;import java.util.*;
public class Messages { public static void main(String[] a) throws Exception {
  RrcTree.umts=new RrcTree(new FileInputStream("assets/umts_rrc.bin"));NasTree.shared=new NasTree(new FileInputStream("assets/nas.txt"));
  new Feed(a[0],60000,(z,s)->{});
  for(LteSignal m:Kept.ALL) {
    String d;try { d=m.details(RrcTree.shared); } catch(RuntimeException e) { d="дальше не разобрано"; }
    boolean bytes=m.layer()!=null&&!d.contains("полей нет")&&NasTree.shared.text(m.uplink,m.data())==null&&GsmTree.text(m.type,m.data())==null&&m.length>0;
    System.out.println((d.contains("дальше не разобрано")?"PART":d.contains("не разобран:")?"REST":bytes?"HEX":d.contains("не разбираются")||d.contains("Нет описания")?"NONE":"OK")+"\t"+m.tag()+"\t"+m.name);
  } } }
J
sed -i 's/^    private boolean nr()/    byte[] data() { return data; }\n&/' "$T/LteSignal.java"
javac -nowarn -encoding UTF-8 -cp "$C:$JAR" -d "$T/o" "$T"/*.java || exit 1
one() { java -Xmx1g -Djava.awt.headless=true -Dstdout.encoding=UTF-8 -cp "$T/o:$C:$JAR" dev.hardscan.radio.Messages "$1" > "$T/$2.txt"; }
n=0
for f in "$@"; do while [ "$(jobs -rp | wc -l)" -ge 3 ]; do wait -n; done; n=$((n+1)); one "$f" $n & done; wait
echo "Всего:"; cat "$T"/*.txt | cut -f1 | sort | uniq -c
echo "Не до конца:"; cat "$T"/*.txt | grep -v ^OK | sort | uniq -c | sort -rn
