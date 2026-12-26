#!/usr/bin/env python3
"""What a raw recording holds, and what of it the app does not read yet.

  survey.py codes  raw.bin            all native ICD codes: count, lengths
  survey.py em     raw.bin            all EM frames: id, count, length, different contents
  survey.py unread raw.bin [...]      ICD codes and EM ids that src/ does not name; --- = not in the documents either
  survey.py show   7604,7590 raw.bin  bodies of these ICD codes in the order of time: ms, SIM, code, bytes from the version on
  survey.py bodies 7604 raw.bin       how often each body came
  survey.py layout 7604               the fields of the code by docs/icd.json.gz (offset and length in bits after the version)
  survey.py fields 7604 raw.bin [...] every field of the code with the values it took, by the layout; "=" marks one value only
  survey.py emshow 16715 raw.bin      different contents of this EM id, u32 words that change

raw.bin is the recording unpacked; parts are joined with cat first: cat *.part?of? | gzip -dc > raw.bin
Run with python3 -I. Nothing is written; the output has data of real cells, so it does not go to the repository.
"""
import collections, glob, gzip, json, os, re, struct, sys
ROOT = os.path.dirname(os.path.abspath(__file__)) + '/../../..'
MARK = b'\xac\xca\xef\x10'

def stream(path):
    b = open(path, 'rb').read(); o = 0; s = bytearray()
    while True:
        if b[o:o + 4] != MARK:
            o = b.find(MARK, o)
            if o < 0: break
        if o + 16 > len(b): break
        n, = struct.unpack_from('<I', b, o + 4)
        if b[o + 8] != 0x10 or n > 16 << 20: o += 4; continue
        if b[o + 9] == 0: s += b[o + 16:o + 16 + n]
        o += 16 + n
    return bytes(s)

def icd(s, want=None):
    """(ms, SIM, code, length, body from the version byte on)"""
    tail = rb'..\x00[\x08\x18\x28]' + (b'.(?:' + b'|'.join(re.escape(struct.pack('<H', c)) for c in want) + b')' if want else b'')
    end = 0
    for m in re.finditer(rb'[\x11\x20](?=' + tail + b')', s, re.S):
        r = m.start()
        if r < end or r + 20 > len(s): continue
        n = s[r + 1] | s[r + 2] << 8
        if s[r] == 0x11:
            a, c, d = struct.unpack_from('<III', s, r)
            if d != (a + c) & 0xffffffff: continue
            h = 12
        else:
            h = 8
            if not 0xdb <= struct.unpack_from('<H', s, r + 12)[0] <= 0x1cf: continue
        if n < h + 6 or r + n > len(s): continue
        end = r + n
        yield int.from_bytes(s[r + h:r + h + 6], 'little'), s[r + 4] >> 4, s[r + 6] | s[r + 7] << 8, n, s[r + h + 8:r + n]

def em(s):
    """(source module, id, payload)"""
    for m in re.finditer(rb'\x13(?=..\x00.{12}\x65\x00\x00\x00)', s, re.S):
        r = m.start(); n = s[r + 1] | s[r + 2] << 8
        if n < 60 or r + n > len(s): continue
        i, z = struct.unpack_from('<II', s, r + 20)
        if z == n - 52: yield struct.unpack_from('<H', s, r + 8)[0], i, s[r + 60:r + n]

def names():
    d = json.load(gzip.open(ROOT + '/docs/icd.json.gz'))
    return {int(v['info']['Code'], 16): (k, v) for k, v in d.items() if 'info' in v}

def size(table, kind, seen=()):
    """Bits of one record; None when its length varies."""
    if kind not in table or kind in seen: return None
    end = 0
    for r in table[kind]['Data'].values():
        try: name, t, n, at, bits = [str(z).strip() for z in list(r)[:5]]; at = int(at)
        except ValueError: return None
        if t in table: one = size(table, t, seen + (kind,)); bits = one
        else: bits = int(bits) if bits.isdigit() else None
        if bits is None or not n.isdigit(): return None
        end = max(end, at + bits * (int(n) if t in table else 1))
    return end

def walk(table, kind, v, total, base, path, out, ctx, depth=0):
    """Collects (path, value) of all plain fields; returns False where the layout does not fit the body."""
    for r in table[kind]['Data'].values():
        q = [str(z).strip() for z in r]
        try: name, t, n, at, bits = q[:5]; at = base + int(at)
        except ValueError: return False
        if t in table and depth < 5:
            many = int(n) if n.isdigit() else next((ctx[k] for k in reversed(list(ctx)) if re.search(r'number|num ', k, re.I)), None)
            one = size(table, t)
            if many is None or one is None and many > 1 or many > 256: return False
            for i in range(many):
                if at + (one or 0) * (i + 1) > total: return False
                if not walk(table, t, v, total, at + (one or 0) * i, path + name + '/', out, dict(ctx), depth + 1): return False
        elif bits.isdigit() and int(bits) <= 64:
            if at + int(bits) > total: return False
            x = v >> at & (1 << int(bits)) - 1
            if t.startswith(('INT', 'SINT')) and x >> int(bits) - 1: x -= 1 << int(bits)
            ctx[name] = x
            if not re.search('reserved|padding', name, re.I): out.append((path + name, x, ' '.join(q[5:])))
    return True

def text(*globs): return ' '.join(open(f, errors='ignore').read().lower() for g in globs for f in glob.glob(ROOT + g))

def main(a):
    if len(a) < 2: print(__doc__); return
    what = a[0]
    if what == 'layout':
        for c in a[1].split(','):
            k, v = names()[int(c, 16)]; print('##', c, k, '-', v['info'].get('Desc', ''))
            for t, x in v['table'].items():
                print(t)
                for r in x['Data'].values(): print('   ', ' ; '.join(str(z).replace('\n', ' ')[:200] for z in r))
    elif what == 'codes':
        C = collections.defaultdict(collections.Counter); N = names()
        for _, _, c, n, _ in icd(stream(a[1])): C[c][n] += 1
        for c in sorted(C): print(f'{c:04x}', sum(C[c].values()), dict(C[c].most_common(3)), N.get(c, ('?',))[0])
    elif what == 'em':
        C = collections.Counter(); L = {}; D = collections.defaultdict(set)
        for _, i, p in em(stream(a[1])):
            C[i] += 1; L[i] = len(p)
            if len(D[i]) < 500: D[i].add(p)
        for i in sorted(C): print(i, C[i], 'bytes', L[i], 'different', len(D[i]), '' if any(any(p) for p in D[i]) else 'all zero')
    elif what == 'unread':
        src = text('/src/dev/hardscan/radio/*.java'); doc = text('/docs/*.md', '/*.md'); N = names()
        C = collections.Counter(); E = collections.Counter(); V = collections.defaultdict(set); F = collections.defaultdict(set)
        for f in a[1:]:
            s = stream(f)
            for _, _, c, _, _ in icd(s): C[c] += 1; F[c].add(f)
            for _, i, p in em(s):
                E[i] += 1; F['e', i].add(f)
                if len(V[i]) < 500: V[i].add(p)
        for c in sorted(C):
            h = '%04x' % c
            if h in src or c not in N and len(F[c]) < 2 and C[c] < 5: continue
            print('ICD', h, C[c], 'in', len(F[c]), 'DOC' if h in doc else '---', N.get(c, ('?',))[0])
        for i in sorted(E):
            if re.search(r'\b%d\b' % i, src): continue
            print('EM', i, E[i], 'in', len(F['e', i]), 'DOC' if re.search(r'\b%d\b' % i, doc) else '---', 'different', len(V[i]), '' if any(any(p) for p in V[i]) else 'all zero')
    elif what in ('show', 'bodies'):
        want = [int(c, 16) for c in a[1].split(',')]; t0 = None; B = collections.Counter()
        for ms, sim, c, n, p in icd(stream(a[2]), want):
            if t0 is None: t0 = ms
            if what == 'show': print(ms - t0, 'S%d' % sim, '%04x' % c, p[:48].hex())
            else: B['%04x' % c, p.hex()[:200]] += 1
        for (c, p), n in B.most_common(60): print(n, c, p)
    elif what == 'fields':
        want = [int(c, 16) for c in a[1].split(',')]; N = names(); V = collections.defaultdict(collections.Counter); T = {}; G = collections.Counter()
        for f in a[2:]:
            for _, _, c, _, p in icd(stream(f), want):
                if c not in N: continue
                table = N[c][1]['table']; out = []
                kind = next((str(r[1]).strip() for q in table.values() for r in map(list, q['Data'].values()) if str(r[0]).strip() == str(p[0]) and str(r[1]).strip() in table), None)
                ok = kind in table and walk(table, kind, int.from_bytes(p[1:], 'little'), 8 * (len(p) - 1), 0, '', out, {})
                G[c, ok] += 1
                for name, x, d in out: V[c, p[0], name][x] += 1; T[c, p[0], name] = d
        for c in want:
            print('## %04x' % c, N.get(c, ('?',))[0], 'fits', G[c, True], 'does not', G[c, False])
            for (k, ver, name), n in V.items():
                if k == c: print(' ', '=' if len(n) == 1 else len(n), 'v%d' % ver, name, dict(n.most_common(6)), '|', T[k, ver, name][:110])
    elif what == 'emshow':
        L = []
        for m, i, p in em(stream(a[2])):
            if i == int(a[1]) and (not L or L[-1][1] != p): L.append((m, p))
        n = min((len(p) for _, p in L), default=0)
        moving = [o for o in range(0, n - 3, 4) if len({p[o:o + 4] for _, p in L}) > 1]
        print(len(L), 'changes;', n, 'bytes; offsets that change:', moving[:80])
        for m, p in L[:30]: print('module', m, {o: struct.unpack_from('<i', p, o)[0] for o in moving[:14]})
main(sys.argv[1:])
