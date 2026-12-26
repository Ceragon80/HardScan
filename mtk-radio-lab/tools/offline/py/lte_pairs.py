"""LTE: what the app shows against records of the modem it does not read.
  java ... dev.hardscan.radio.ShownDump raw.bin > shown.tsv;  python3 -I tools/offline/py/lte_pairs.py raw.bin shown.tsv
Prints the difference (shown minus second source) and the worst moment. Holds no data of a recording."""
import sys, os, bisect
from collections import defaultdict
sys.dont_write_bytecode = True
_p = os.path.join(os.path.dirname(os.path.abspath(sys.argv[0])), 'survey.py')
g = {'__file__': _p, '__name__': 'survey'}; exec(compile(open(_p).read().replace('\nmain(sys.argv[1:])', '\n'), _p, 'exec'), g)
V = {0x7101:5,0x7001:4,0x7002:3,0x701b:1,0x701c:1,0x701d:1,0x7010:1,0x7013:2,0x7086:1,0x7087:1,0x7084:1,0x7500:1,0x7105:3,0x7104:1,0x7080:3,0x7081:3,0x7012:1}
S = [defaultdict(lambda: ([], [])) for _ in range(2)]
def put(i, k, t, v): S[i][k][0].append(t); S[i][k][1].append(v)
MHZ = [1.4, 3, 5, 10, 15, 20]
for t, sim, code, size, b in g['icd'](g['stream'](sys.argv[1]), list(V)):
    if sim not in (1, 2) or not b or b[0] != V[code]: continue
    x = int.from_bytes(b[1:], 'little'); bits = 8 * (len(b) - 1); i = sim - 1
    n = lambda o, l: x >> o & (1 << l) - 1
    s = lambda o, l: n(o, l) - ((1 << l) if n(o + l - 1, 1) else 0)
    if code == 0x7101:
        if n(0, 8) == 0 and 0 < n(56, 8) < 98: put(i, 'l3', t, (n(24, 32), n(8, 16), n(56, 8) - 140, n(64, 8) / 2 - 19.5, n(72, 8) / 2 - 23))
        for k in range(min(16, n(96, 8))):
            o = 2456 + 48 * k
            if o + 48 <= bits and 0 < n(o + 16, 8) < 98: put(i, 'near', t, (n(24, 32), n(o, 16), n(o + 16, 8) - 140))
        for f in range(min(4, n(632, 8))):
            o = 664 + 1792 * f
            for k in range(min(6, n(o, 8))):
                q = o + 64 + 64 * k
                if 0 < n(q + 16, 8) < 98 and n(q, 16) < 504: put(i, 'near', t, (n(o + 32, 32), n(q, 16), n(q + 16, 8) - 140))
    elif code == 0x7001 and n(9, 3) == 0:
        r = s(56 + 32, 16)
        if -140 < r < -30: put(i, 'l1', t, (n(24, 17), n(0, 9), r, s(56 + 80, 8), s(56 + 160, 8), s(56 + 112, 16)))
    elif code == 0x7001:
        r = s(56 + 32, 16)
        if -140 < r < -30: put(i, 'l1s', t, (n(24, 17), n(0, 9), r, s(56 + 160, 8)))
    elif code in (0x701c, 0x701d):
        c = n(14, 3); put(i, 'dl%d' % c, t, (n(24, 32), n(56, 7), n(63, 7), n(70, 10)))
    elif code == 0x701b: put(i, 'ul%d' % n(14, 3), t, (n(24, 32), n(56, 7), n(63, 7)))
    elif code == 0x7010 and n(9, 3) == 0:
        for k in range(n(19, 5)):
            o = 24 + 96 * k
            for j in range(min(2, n(o + 30, 2))): put(i, 'phich', t, n(o + 32 + 32 * j, 1))
    elif code == 0x7013:
        for k in range(n(0, 5)):
            o = 24 + 64 * k
            if o + 56 > bits or n(o + 44, 3): continue
            if n(o + 16, 3) == 1: put(i, 'cqi', t, n(o + 32, 4))
            if n(o + 16, 3) == 2: put(i, 'ri', t, n(o + 29, 2) + 1)
    elif code == 0x7086: put(i, 'rlcdl', t, n(24, 32))
    elif code == 0x7087: put(i, 'rlcul', t, n(24, 32))
    elif code == 0x7080: put(i, 'macdl', t, (n(24, 32), n(56, 32)))
    elif code == 0x7081: put(i, 'macul', t, (n(24, 32), n(56, 32)))
    elif code == 0x7500: put(i, 'phr', t, s(0, 8))
    elif code == 0x7012 and n(9, 3) == 0 and n(19, 5): put(i, 'pucch', t, (n(24 + 24, 8), s(24 + 64, 8)))
    elif code == 0x7105: put(i, 'ca', t, (n(24, 32), n(56, 16), MHZ[min(5, n(88, 8))], n(16, 8)))
    elif code == 0x7104 and n(0, 8) == 0 and n(64, 8): put(i, 'mib', t, (n(24, 32), n(8, 16), n(56, 8), n(64, 8)))
A = [defaultdict(list), defaultdict(list)]
for l in open(sys.argv[2]):
    z, i, k, v = l.rstrip('\n').split('\t'); A[int(i)][k].append((int(z), float(v)))
def near(k, i, t, gap):
    a, v = S[i][k]; j = bisect.bisect(a, t); b = [q for q in (j - 1, j) if 0 <= q < len(a) and abs(a[q] - t) <= gap]
    return v[min(b, key=lambda q: abs(a[q] - t))] if b else None
def window(k, i, t, back): a, v = S[i][k]; return v[bisect.bisect(a, t - back):bisect.bisect(a, t)]
# The clock of the replay starts at the first tick: the shift is the one at which the levels agree best.
base = min(S[i]['l1'][0][0] for i in (0, 1) if S[i]['l1'][0]); best = (1e9, 0)
for shift in range(-15000, 15001, 250):
    e = [min(20, abs(v - q[2])) for i in (0, 1) for z, v in A[i]['rsrp'][::2] for q in [near('l1', i, base + shift + z, 400)] if q]
    if len(e) > 10 and sum(e) / len(e) < best[0]: best = (sum(e) / len(e), base + shift)
T0 = best[1]; print('##', os.path.basename(sys.argv[1]), 'levels differ by %.1f dB at the best shift' % best[0])
D = defaultdict(list)
def cmp(k, z, i, a, b): D[k].append((a - b, z, i, a, b))
for i in (0, 1):
    at = {k: dict(v) for k, v in A[i].items()}; get = lambda k, z: at.get(k, {}).get(z)
    for z in at.get('pci', {}):
        t = T0 + z; cell = (get('earfcn', z), get('pci', z)); q = near('l1', i, t, 400)
        if q and q[:2] == cell:
            for k, j in (('rsrp', 2), ('rsrq', 3), ('sinr', 4), ('rssi', 5)):
                if get(k, z) is not None: cmp(k + ' - L1 0x7001', z, i, get(k, z), q[j])
        elif q: cmp('serving cell other than 0x7001 (count)', z, i, 1, 0)
        q = near('l3', i, t, 1000)
        if q and q[:2] == cell:
            for k, j in (('rsrp', 2), ('rsrq', 3), ('sinr', 4)):
                if get(k, z) is not None: cmp(k + ' - L3 0x7101', z, i, get(k, z), q[j])
        for name, k, r in (('cqi', 'cqi', 'cqi'), ('cqi native', 'cqiN0', 'cqi'), ('rank', 'ri', 'ri'), ('rank native', 'riN0', 'ri')):
            q = near(r, i, t, 400)
            if q is not None and get(k, z) is not None: cmp(name + ' - PUCCH 0x7013', z, i, get(k, z), q)
        q = near('phr', i, t, 1000)
        if q is not None and get('phr', z) is not None: cmp('PHR - event 0x7500', z, i, get('phr', z), q)
        q = near('pucch', i, t, 500)
        if q and get('pucch0', z) is not None: cmp('PUCCH power - 0x7012', z, i, get('pucch0', z), q[1])
        if q and get('pathLoss', z) is not None: cmp('path loss - 0x7012', z, i, get('pathLoss', z), q[0])
        w = window('dl0', i, t, 1000); tb = sum(q[3] for q in w)
        if tb >= 50:
            bl = sum(q[1] * q[3] for q in w) / tb
            for k in ('blerDl', 'nbler0'):
                if get(k, z) is not None: cmp(k + ' - 0x701c', z, i, get(k, z), bl)
        w = window('ul0', i, t, 1000)
        if len(w) > 5 and sum(q[0] for q in w) / len(w) > 2e5:
            for k, j in (('blerUl', 1), ('iblerUl', 2), ('nblerUl0', 1)):
                if get(k, z) is not None: cmp(k + ' - 0x701b', z, i, get(k, z), sum(q[j] for q in w) / len(w))
        w = window('phich', i, t, 1000)
        if len(w) > 50 and get('blerUl', z) is not None: cmp('blerUl - NACK of PHICH 0x7010', z, i, get('blerUl', z), 100 * (1 - sum(w) / len(w)))
        for way in ('dl', 'ul'):
            v = get(way, z)
            if not v or v < 1: continue
            for k in ('mac', 'rlc'):  # the units of 0x708b, 0x708c, 0x7090 and 0x7091 are not proven
                q = near(k + way, i, t, 700)
                if q is not None:
                    if k == 'mac': q = q[0] - q[1]
                    if q > 5e5: cmp('%s %% of %s' % (way, k), z, i, 100 * v * 1e6 / q, 100)
        q = near('mib', i, t, 60000)
        if q and q[:2] == cell and get('bw', z): cmp('bandwidth - MIB 0x7104', z, i, get('bw', z), {1: 1.4, 2: 3, 3: 5, 4: 10, 5: 15, 6: 20}.get(q[3], q[3]))
    for k, l in A[i].items():
        if k.startswith('n@') or k.startswith('crsrp@'):
            try: cell = tuple(int(q) for q in k.split('@')[1].split()[0].split('/')[:2])
            except ValueError: continue
            for z, v in l:
                if k[0] == 'n':
                    a, w = S[i]['near']; j = bisect.bisect(a, T0 + z)
                    r = [w[q][2] for q in range(max(0, j - 60), min(len(a), j + 60)) if w[q][:2] == cell and abs(a[q] - T0 - z) < 1000]
                    if r: cmp('neighbour - L3 0x7101', z, i, v, min(r, key=lambda q: abs(q - v)))
                else:
                    q = near('l1s', i, T0 + z, 500)
                    if q and q[:2] == cell: cmp('SCell rsrp - 0x7001', z, i, v, q[2])
if '-v' in sys.argv: print([{k: len(v[0]) for k, v in s.items()} for s in S])
for k, l in D.items():
    d = sorted(q[0] for q in l); m = len(d); e = 100 * sum(abs(q) <= 1 for q in d) // m; w = max(l, key=lambda q: abs(q[0] - d[m // 2]))
    print('%-36s n%-4d 5%%:%7.1f 50%%:%7.1f 95%%:%7.1f  within 1: %3d%%  worst %.1f (%.1f / %.1f) at %.0f s SIM%d' % (k, m, d[m * 5 // 100], d[m // 2], d[min(m - 1, m * 95 // 100)], e, w[0], w[3], w[4], w[1] / 1000, w[2] + 1))
