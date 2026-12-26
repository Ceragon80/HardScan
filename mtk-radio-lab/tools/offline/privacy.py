#!/usr/bin/env python3
"""Are numbers of the owner's recordings in what is about to be committed?

  python3 -I tools/offline/privacy.py live-1.jsonl [live-2.jsonl ...]

Takes cells, areas, stations, channels and addresses out of the journals and looks for them in the added lines
of `git diff HEAD` and in new files. Prints the lines; exit 1 when there are any. A short number (a PCI) is not
looked for: it is in any text. Read the diff with your own eyes too: names and phone numbers are not in the journals."""
import json, re, subprocess, sys
KEYS = {'tac', 'eci', 'enb', 'earfcn', 'fromEarfcn', 'toEarfcn', 'fromEci', 'toEci', 'fromEnb', 'nrarfcn', 'ssbArfcn', 'lac', 'cid', 'cellId', 'rnc', 'uarfcn', 'apn', 'ip', 'lat', 'lon'}
seen = set()
def walk(v):
    if isinstance(v, dict):
        for k, x in v.items():
            if k in KEYS and not isinstance(x, (dict, list, bool)) and len(str(x)) >= 4 and str(x) not in ('2147483647', '-2147483648', '65535', 'None', 'null'): seen.add(str(x))
            walk(x)
    elif isinstance(v, list):
        for x in v: walk(x)
if len(sys.argv) < 2: sys.exit(__doc__)
for f in sys.argv[1:]:
    for l in open(f, errors='replace'):
        if any('"%s"' % k in l for k in KEYS):
            try: walk(json.loads(l))
            except ValueError: pass
run = lambda *a: subprocess.run(a, capture_output=True, text=True, errors='replace').stdout
root = run('git', 'rev-parse', '--show-toplevel').strip()
lines = [l for l in run('git', '-C', root, 'diff', 'HEAD').split('\n') if l.startswith('+') and not l.startswith('+++')]
for f in run('git', '-C', root, 'ls-files', '--others', '--exclude-standard').split('\n'):
    if f:
        try: lines += [f + ': ' + l for l in open(root + '/' + f, encoding='utf8')]
        except UnicodeDecodeError: print('not text, look yourself:', f)
bad = 0
for l in lines:
    hit = {w for w in re.findall(r'(?<![\w.])[\w.]{4,}(?![\w.])', l) if w in seen}
    if hit: bad += 1; print(sorted(hit), l.strip()[:200])
print(len(seen), 'numbers looked for in', len(lines), 'lines;', bad, 'lines to look at')
sys.exit(bad > 0)
