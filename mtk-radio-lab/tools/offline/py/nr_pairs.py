"""5G: one value from two independent records. Usage: python3 -I tools/offline/py/nr_pairs.py raw.bin
Prints the difference (first minus second), share of pairs within the step, and the worst moment. Holds no data of a recording."""
import sys, struct, math, os, bisect
from collections import defaultdict
sys.dont_write_bytecode = True
_a = sys.argv; sys.argv = ['survey.py', 'none']
src = open(os.path.join(os.path.dirname(os.path.abspath(_a[0])), 'survey.py')).read().replace('\nmain(sys.argv[1:])', '\n')
g = {'__file__': os.path.join(os.path.dirname(os.path.abspath(_a[0])), 'survey.py'), '__name__': 'survey'}; exec(compile(src, 'survey.py', 'exec'), g); sys.argv = _a
WANT = [0x9001,0x9022,0x9033,0x9023,0x9101,0x9013,0x9011,0x9037,0x9500,0x9592,0x9080,0x9081,0x9007,0x9003,0x9083,0x9084,0x9028,0x9009,0x90aa,0x90ab,0x90d4,0x90d5,0x90ed,0x90ee,0x9506,0x9584,0x9025,0x7080,0x7081]
BY = [defaultdict(lambda: ([], [])) for _ in range(16)]   # SIM -> name -> (times, values); both SIMs write rates
T0 = None
def put(k, t, v): R[k][0].append(t); R[k][1].append(v)
VERSION = {0x9001:5,0x9022:4,0x9033:3,0x9023:4,0x9101:2,0x9013:5,0x9011:9,0x9037:4,0x9500:2,0x9592:1,0x9080:4,0x9081:3,0x9007:10,0x9003:10,0x9083:2,0x9084:4,0x9028:3,0x9009:9,0x90aa:2,0x90ab:1,0x90d4:3,0x90d5:2,0x90ed:2,0x90ee:1,0x9506:3,0x9584:3,0x9025:6,0x7080:3,0x7081:3}
for tick, sim, code, size, b in g['icd'](g['stream'](_a[1]), WANT):
    if not b or b[0] != VERSION.get(code): continue
    x = int.from_bytes(b[1:], 'little'); bits = 8 * (len(b) - 1); t = tick
    if T0 is None: T0 = t
    n = lambda o, l: x >> o & (1 << l) - 1
    s = lambda o, l: n(o, l) - ((1 << l) if n(o + l - 1, 1) else 0)
    R = BY[sim]
    if code == 0x9001:
        if n(11, 4) or not n(24, 22): continue
        c = n(56, 5); o = next((88 + 256 * i for i in range(c) if n(88 + 256 * i + 40, 1)), 88)
        r = s(o + 64, 16)
        if not -160 < r < -20: continue
        put('rsrp', t, r); put('sinr', t, s(o + 224, 8)); put('rsrq', t, s(o + 128, 8)); put('ant', t, [s(o + 80 + 16 * i, 16) for i in range(2)]); put('rssi', t, s(o + 160, 16)); put('cell', t, (n(0, 10), n(o + 32, 8)))
    elif code in (0x9022, 0x9023):
        if n(16, 4): continue
        for i in range(n(10, 5)):
            o = 24 + 192 * i
            if o + 192 > bits: break
            put('ssb' if code == 0x9022 else 'trs', t, (n(0, 10), n(o + 160, 8), s(o + 144, 16), s(o + 64, 16), tuple(s(o + 80 + 16 * j, 16) for j in range(4))))
    elif code == 0x9033 and not n(16, 4):
        o = 56 + 160 * (n(10, 5) - 1)
        put('beam', t, (n(0, 10), n(20, 1), s(o + 144, 16), s(o + 64, 16), tuple(s(o + 80 + 16 * i, 16) for i in range(4)), tuple(s(o + 16 * i, 16) for i in range(4))))
    elif code == 0x9101 and n(0, 8) == 0 and 0 < n(56, 8) < 127: put('l3', t, (n(8, 16), n(56, 8) - 156, n(64, 8) / 2 - 43, n(72, 8) / 2 - 23))
    elif code == 0x9013 and n(24, 2) and not n(27, 4):
        put('tas', t, [(n(88 + 64 * i + 25, 7), s(88 + 64 * i + 32, 16), s(88 + 64 * i, 8)) for i in range(5) if n(88 + 64 * i + 16, 1)])
    elif code == 0x9011 and not n(11, 4):
        for i in range(n(19, 5)):
            o = 24 + 192 * i
            put('pusch', t, dict(pl=n(o + 48, 8), pcmax=s(o + 96, 8), target=s(o + 104, 8), power=s(o + 112, 8), mpr=s(o + 144, 16), ampr=s(o + 160, 16), rb=n(o + 19, 9), tb=n(o + 64, 32)))
    elif code == 0x9037 and not n(42, 3): put('stat', t, (n(48, 8), s(56, 8), s(64, 8), s(120, 16), s(136, 16)))
    elif code == 0x9500 and not n(24, 2): put('phr', t, s(0, 8))
    elif code == 0x9592: put('ce', t, (n(24, 2), n(35, 8), [n(56 + 8 * i, 8) for i in range(max(0, min(28, n(35, 8))))]))
    elif code == 0x9080: put('macdl', t, (n(56, 64), n(120, 64), n(312, 64)))
    elif code == 0x9081: put('macul', t, (n(24, 32), n(56, 32), n(152, 32)))
    elif code == 0x90aa: put('rlcdl', t, n(56, 40))
    elif code == 0x90ab: put('rlcul', t, n(24, 32))
    elif code == 0x90d4: put('pdcpdl', t, n(56, 40))
    elif code == 0x90d5: put('pdcpul', t, n(24, 32))
    elif code == 0x90ed: put('sdapdl', t, n(32, 64))
    elif code == 0x90ee: put('sdapul', t, n(0, 32))
    elif code == 0x9007 and not n(45, 4): put('phydl', t, dict(bler=n(17, 7), kb=n(56, 32) + n(88, 32), tb=n(152, 32), grants=n(216, 16)))
    elif code == 0x9003 and not n(14, 3): put('phyul', t, dict(bler=n(17, 7), kb=n(56, 32), tb=n(152, 32), grants=n(184, 16)))
    elif code == 0x9083:
        for i in range(n(17, 5)):
            o = 24 + 384 * i
            if o + 128 <= bits and n(o + 14, 4) == 0: put('tbdl', t, n(o + 64, 32))
    elif code == 0x9084:
        for i in range(n(17, 5)):
            o = 24 + 352 * i
            if o + 128 <= bits and n(o + 14, 4) == 0: put('tbul', t, n(o + 32, 16))
    elif code == 0x9028: put('stats', t, dict(ul=n(24, 13) + n(37, 13), dl=n(56, 13) + n(69, 13), dlrb=n(129, 9), ulrb=n(120, 9), dlmcs=n(104, 5), ulmcs=n(99, 5), dllay=n(111, 2) + 1, ullay=n(109, 2) + 1, dlmod=n(97, 2), k0=n(82, 6), k1=n(88, 6), k2=n(50, 6)))
    elif code == 0x9009:
        for i in range(n(13, 5)):
            o = 24 + 224 * i
            if o + 224 > bits: break
            if n(o + 32, 1): put('gul', t, n(o + 32, 96))
            if n(o + 128, 1): put('gdl', t, n(o + 128, 96))
    elif code in (0x7080, 0x7081): put('ltedl' if code == 0x7080 else 'lteul', t, (n(24, 32) - n(56, 32)) if bits >= 88 else 0)
    elif code == 0x9506 and not n(0, 2): put('ta', t, n(24, 32))
    elif code == 0x9584: put('tac', t, n(15, 6))
R = max(BY, key=lambda q: len(q['rsrp'][0]))   # the SIM with 5G
if not R['rsrp'][0]: sys.exit('no 5G in this recording')
D = defaultdict(list)
def near(k, t, gap):
    a, v = R[k]; i = bisect.bisect(a, t); best = None
    for j in (i - 1, i):
        if 0 <= j < len(a) and abs(a[j] - t) <= gap and (best is None or abs(a[j] - t) < abs(a[best] - t)): best = j
    return None if best is None else v[best]
def window(k, t, back): a, v = R[k]; return v[bisect.bisect(a, t - back):bisect.bisect(a, t)]
def cmp(name, t, a, b): D[name].append((a - b, t, a, b))
on = lambda r: [q for q in r if -150 <= q <= -20]
for t, r, q, rq, an, rs, (pci, beam) in zip(R['rsrp'][0], R['rsrp'][1], R['sinr'][1], R['rsrq'][1], R['ant'][1], R['rssi'][1], R['cell'][1]):
    y = next((w for w in window('ssb', t + 60, 120)[::-1] if w[:2] == (pci, beam)), None)
    if y:
        cmp('RSRP 9001-9022 same beam', t, r, y[2]); cmp('SINR 9001-9022 same beam', t, q, y[3])
        if on(y[4]): cmp('RSRP 9001 - best path 9022', t, r, max(on(y[4])))
        for i in range(2):
            for j in range(4):
                if -150 <= y[4][j] <= -20 and len(on(an)) == 2: cmp('ant%d 9001-9022 rx%d' % (i, j), t, an[i], y[4][j])
    y = near('beam', t, 200)
    if y and y[0] == pci:
        w = 'SSB' if not y[1] else 'TRS'; cmp('RSRP 9001-9033 ' + w, t, r, y[2]); cmp('SINR 9001-9033 ' + w, t, q, y[3])
        if len(on(y[4])) > 1 and len(on(an)) == 2: 
            for i in range(2):
                for j in range(4):
                    if -150 <= y[4][j] <= -20: cmp('ant%d 9001-9033 rx%d' % (i, j), t, an[i], y[4][j])
        if on(y[4]): cmp('RSRP 9001 - best path 9033', t, r, max(on(y[4])))
    y = near('trs', t, 200)
    if y and y[0] == pci: cmp('RSRP 9001-9023 TRS', t, r, y[2]); cmp('SINR 9001-9023 TRS', t, q, y[3])
    y = near('l3', t, 300)
    if y and y[0] == pci: cmp('RSRP 9001-9101 L3', t, r, y[1]); cmp('RSRQ 9001-9101 L3', t, rq, y[2]); cmp('SINR 9001-9101 L3', t, q, y[3])
    y = near('tas', t, 300)
    if y:
        cmp('RSRP 9001 - best antenna 9013', t, r, max(z[1] for z in y))
        for z in y:
            for i, w in enumerate(on(an)): cmp('ant%d 9001 - antenna %d 9013' % (i, z[0]), t, w, z[1])
        w = window('pusch', t + 100, 200)
        if w: cmp('PUSCH power 9011 - strongest antenna 9013', t, max(z['power'] for z in w), max(z[2] for z in y))
    y = near('pusch', t, 200)
    if y: 
        cmp('path loss 9011 + RSRP 9001', t, y['pl'] + r, 0)
        z = near('tas', t, 300); tx = [q for q in z or () if -50 < q[2] <= 33]
        if len(tx) == 1:
            cmp('path loss 9011 + RSRP of Tx antenna 9013', t, y['pl'] + tx[0][1], 0)
            cmp('best antenna - Tx antenna 9013, dB', t, max(q[1] for q in z), tx[0][1])
            cmp('path loss 9011 + best antenna 9013', t, y['pl'] + max(q[1] for q in z), 0)
        z = near('trs', t, 200)
        if z and z[0] == pci: cmp('path loss 9011 + RSRP TRS 9023', t, y['pl'] + z[2], 0)
        z = near('l3', t, 300)
        if z and z[0] == pci: cmp('path loss 9011 + RSRP L3 9101', t, y['pl'] + z[1], 0)
    if rs > -130: cmp('RSRQ - (RSRP-RSSI)', t, rq, r - rs)
for t, (pl, po, pc, m, am) in zip(*R['stat']):
    w = window('pusch', t + 5, 105)
    if w: cmp('path loss 9037-9011', t, pl, w[-1]['pl']); cmp('PUSCH power 9037-9011', t, po, sum(z['power'] for z in w) / len(w)); cmp('Pcmax 9037-9011', t, pc, w[-1]['pcmax']); cmp('MPR+A-MPR 9037-9011', t, m + am, w[-1]['mpr'] + w[-1]['ampr'])
def ph(i): return i - 33 if i < 55 else 22 + 2 * (i - 55)
# EN-DC sends the report of several cells: map, LTE (with its Pcmax when it sends), then 5G and its Pcmax at the end.
for t, (kind, ln, by) in zip(*R['ce']):
    if ln < 2 or kind and ln not in (4, 5): continue
    a, b = by[-2:]
    y = near('phr', t, 40)
    if y is not None: cmp('PHR 9500-9592 sent to the cell', t, y, ph(a & 63))
    w = near('pusch', t, 40)
    if w: cmp('Pcmax 9011-9592', t, w['pcmax'], (b & 63) - 30); cmp('PHR 9592-(Pcmax-target)', t, ph(a & 63), w['pcmax'] - w['target'])
for way in ('dl', 'ul'):
    for t, y in zip(*R['mac' + way]):
        if y[0] < 3e5: continue
        a, v = R['mac' + way]; i = a.index(t); step = t - a[i - 1] if i else 0
        if not 200 < step < 2500: continue
        cmp(way + ' period ms', t, step, 0)
        tb = 8000 * sum(window('tb' + way, t + 5, step)) / step
        for name, z in (('rlc', near('rlc' + way, t, 100)), ('pdcp', near('pdcp' + way, t, 300)), ('sdap', near('sdap' + way, t, 300)), ('blocks', tb), ('phy', (near('phy' + way, t, 300) or {}).get('kb', None))):
            if z is None: continue
            if name == 'phy': z *= 8000 
            cmp('%s %% %s of MAC' % (way, name), t, 100 * z / y[0], 100)
        cmp(way + ' % SCG of MAC', t, 100 * y[2] / y[0], 100); cmp(way + ' % padding of MAC', t, 100 * y[1] / y[0], 0)
for t, y in zip(*R['stats']):
    for way in ('dl', 'ul'):
        if y[way] < 30: continue
        z = near('phy' + way, t, 200); blocks = len(window('tb' + way, t + 5, 1000))
        gr = window('g' + way, t + 5, 1000)
        if len(gr) >= 20:
            f = lambda o, l: sorted(q >> o & (1 << l) - 1 for q in gr)
            mid = lambda l: l[len(l) // 2]
            up = way == 'ul'
            cmp(way + ' RB 9028 - mean of grants', t, y[way + 'rb'], sum(f(12, 9)) / len(gr))
            cmp(way + ' MCS 9028 - median of grants', t, y[way + 'mcs'], mid(f(40 if up else 76, 5)))
            cmp(way + ' layers 9028 - median of grants', t, y[way + 'lay'], mid(f(61 if up else 62, 2)) + 1)
            cmp(way + ' K 9028 - median of grants', t, y['k2' if up else 'k0'], mid(f(21 if up else 22, 6)))
            # A repeat has the NDI of the block before it in the same process.
            old, again = {}, 0
            for q in gr:
                h, nd = (q >> 48 & 15, q >> 45 & 1) if up else (q >> 47 & 15, q >> 37 & 1)
                again += old.get(h) == nd; old[h] = nd
            if z: cmp(way + ' BLER - repeats by NDI', t, z['bler'], 100 * again / len(gr))
        cmp(way + ' % grants 9009 of 9028', t, 100 * len(gr) / y[way], 100)
        if z:
            cmp(way + ' % grants 9007/9003 of 9028', t, 100 * z['grants'] / y[way], 100)
            if way == 'dl' and blocks: cmp('dl BLER - lost blocks 9083', t, z['bler'], 100 * (1 - blocks / y[way]))
last = None
for t, v in zip(*R['ta']):
    if last is not None:
        c = [q for q in window('tac', t + 5, t - last[0] + 5)]
        if c: cmp('TA change 9506 - commands 9584, steps', t, (v - last[1]) / 16, sum(q - 31 for q in c))
    last = (t, v)
for way in ('dl', 'ul'):
    for t, v in zip(*R['pdcp' + way]):
        a, b = window('rlc' + way, t + 300, 900), window('lte' + way, t + 300, 900)
        if v > 3e6 and a and b: cmp(way + ' PDCP % of RLC 5G', t, 100 * v / max(1, a[-1]), 100); cmp(way + ' PDCP % of RLC 5G + MAC LTE', t, 100 * v / (a[-1] + b[-1]), 100)
print('##', os.path.basename(_a[1]), {k: len(v[0]) for k, v in R.items()} if '-v' in _a else '')
for k, l in D.items():
    d = sorted(q[0] for q in l); m = len(d); w = max(l, key=lambda q: abs(q[0] - d[m // 2]))
    print('%-38s n%-5d 5%%:%7.1f 50%%:%7.1f 95%%:%7.1f  worst %.1f (%.1f / %.1f) at %.0f s' % (k, m, d[m * 5 // 100], d[m // 2], d[min(m - 1, m * 95 // 100)], w[0], w[2], w[3], (w[1] - T0) / 1000))
