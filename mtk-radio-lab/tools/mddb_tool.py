#!/usr/bin/env python3
"""Read an MTK MDDB_*.EDB modem database without RocksDB.

EDB ("CATD") -> LZMA-alone stream at 0x5e -> file container (u64 length, name\\0, data)
-> RocksDB 6.x SST files (no compression, block hash index, delta-encoded index).

String references: bit31 clear -> (byte_offset << 14) | bucket into column family "sp"
(16384 buckets, NUL-separated strings). bit31 set -> name hidden in this build (hash only).

  mddb_tool.py MDDB.EDB info
  mddb_tool.py MDDB.EDB l1 > l1_traces.jsonl     # L1 trace id -> name, format, argument layout
  mddb_tool.py MDDB.EDB ps > ps_traces.jsonl     # protocol stack traces with visible text
  mddb_tool.py MDDB.EDB filters                  # logger filter presets: ICD records/events enabled

Filter presets ("file" family, 40025 bytes) are control blocks for modem stream 0xa0. ICD is set by
commands 0x12 ... 07 00 03 00 <kind 0 events / 1 records> 00 <first group> <x> <last group> + bitmap,
256 bits per group: bit n of group g enables ICD code (g << 8) | n.
"""
import json, lzma, struct, sys

MK = b'\x3c\x3c\x00\x00'


def unpack_edb(data):
    if data[:4] != b'CATD':
        raise SystemExit('not an EDB (CATD) file')
    o = 0x5e
    stream = data[o:o + 5] + b'\xff' * 8 + data[o + 5:]
    raw = lzma.LZMADecompressor(format=lzma.FORMAT_ALONE).decompress(stream)
    files, p = {}, 0
    while p + 8 <= len(raw):
        n = struct.unpack_from('<Q', raw, p)[0]
        if n < 9 or p + n > len(raw):
            break
        e = raw.index(b'\0', p + 8)
        files[raw[p + 8:e].decode()] = raw[e + 1:p + n]
        p += n
    return files


def varint(b, o):
    r = s = 0
    while True:
        c = b[o]; o += 1; r |= (c & 0x7f) << s; s += 7
        if c < 0x80:
            return r, o


def _block(d, off, sz):
    b = d[off:off + sz]
    n = struct.unpack_from('<I', b, len(b) - 4)[0]
    tail = len(b) - 4
    if n >> 31:
        n &= 0x7fffffff
        tail -= 2 + struct.unpack_from('<H', b, tail - 2)[0]
    end = tail - 4 * n
    o, key = 0, b''
    while o < end:
        sh, o = varint(b, o); ns, o = varint(b, o); vl, o = varint(b, o)
        key = key[:sh] + b[o:o + ns]; o += ns
        yield key, b[o:o + vl]; o += vl


def _index(d, off, sz):
    b = d[off:off + sz]
    n = struct.unpack_from('<I', b, len(b) - 4)[0]
    end = len(b) - 4 - 4 * n
    restarts = set(struct.unpack_from('<%dI' % n, b, end))
    o = 0; po = ps = None
    while o < end:
        st = o
        sh, o = varint(b, o); ns, o = varint(b, o); o += ns
        if st in restarts:
            po, o = varint(b, o); ps, o = varint(b, o)
        else:
            dz, o = varint(b, o); dz = (dz >> 1) ^ -(dz & 1); po = po + ps + 5; ps = ps + dz
        yield po, ps


def sst_entries(d):
    """Yield (user_key, value) of one SST file. Column family name is in its properties."""
    f = d[-53:]
    _, o = varint(f, 1); _, o = varint(f, o)
    io, o = varint(f, o); isz, o = varint(f, o)
    for off, sz in _index(d, io, isz):
        for k, v in _block(d, off, sz):
            yield k[:-8], v


class Mddb:
    def __init__(self, path):
        files = unpack_edb(open(path, 'rb').read())
        self.cf = {}
        for name, d in files.items():
            if name.endswith('.sst'):
                ents = list(sst_entries(d))
                if ents:
                    self.cf.setdefault(self._guess(name, d, ents), []).extend(ents)
        self.pool = {struct.unpack('<I', k)[0]: v for k, v in self.cf.get('sp', [])}

    @staticmethod
    def _guess(name, d, ents):
        i = d.find(b'column.family.id')
        j = d.find(b'name', i) if i >= 0 else -1
        if j < 0:
            return name
        return d[j + 4:j + 4 + d[j - 1]].decode('latin1')

    def s(self, ref):
        if ref >> 31:
            return None
        b = self.pool.get(ref & 0x3fff, b''); o = ref >> 14
        if o >= len(b) or (o and b[o - 1] != 0):
            return None
        return b[o:b.index(b'\0', o)].decode('latin1')

    def l1(self):
        for key, v in sorted(self.cf.get('l1module', [])):
            u = lambda o: struct.unpack_from('<I', v, o)[0]
            n = u(20); o = 24
            for _ in range(n):
                tid, cls, _z = struct.unpack_from('<III', v, o)
                plen = struct.unpack_from('<H', v, o + 12)[0]
                name, fmt = u(o + 16), u(o + 20)
                na = u(o + 28); o += 32; args = []
                for _ in range(na):
                    _fl, disp, kind, off = struct.unpack_from('<HIII', v, o)
                    bits = v[o + 14:o + 18]
                    extra = None if v[o + 18:o + 22] == MK else u(o + 18)
                    a = dict(off=off, kind=kind, disp=disp)
                    if bits[:2] != b'\xff\xff':
                        a['bits'] = [bits[0], bits[1]]
                    if extra is not None:
                        a['enum'] = self.s(extra) or '#%08x' % extra
                    args.append(a); o += 22
                yield dict(module=struct.unpack('>I', key)[0], id=tid, cls=cls, len=plen,
                           name=self.s(name), fmt=self.s(fmt), args=args)

    def ps(self):
        for key, v in self.cf.get('trace', []):
            if len(v) < 16:
                continue
            a, b, name, fmt = struct.unpack_from('<IIII', v, 0)
            n, f = self.s(name), self.s(fmt)
            if n or f:
                yield dict(key=key.hex(), a=a, b=b, name=n, fmt=f)


def _blocks(b):
    o, out = 0, []
    while o + 16 <= len(b):
        if b[o:o + 4] != b'\xac\xca\xef\x10':
            o += 1
            continue
        n = struct.unpack_from('<I', b, o + 4)[0]
        out.append(b[o + 16:o + 16 + n])
        o += 16 + n
    return out


def icd_codes(db):
    """ICD code -> record name from every ICD JSON document of the database."""
    codes = {}
    for k, v in db.cf.get('file', []):
        b = v[8:]
        if b[:30].find(b'ICD_Database_Info') >= 0:
            j = json.loads(b[:b.rfind(b'}') + 1])
            for name, r in j.items():
                if isinstance(r, dict) and 'info' in r:
                    codes[int(r['info']['Code'], 16)] = name
    return codes


def filters(db):
    codes = icd_codes(db)
    for k, v in db.cf.get('file', []):
        b = v[8:]
        if b[:4] != b'\xcd\xabT$' or len(b) < 1000:
            continue
        enabled = []
        for blk in _blocks(b):
            c = blk[8:]
            if len(c) < 20 or c[0] != 0x12 or c[6:8] != b'\x07\x00':
                continue
            lo, hi, bm = c[16], c[18], c[19:]
            for g in range(hi - lo + 1):
                for bit in range(256):
                    i = g * 32 + bit // 8
                    if i < len(bm) and bm[i] >> (bit % 8) & 1:
                        enabled.append(((lo + g) << 8) | bit)
        yield k.hex(), enabled, codes


def main():
    if len(sys.argv) < 3:
        print(__doc__); return
    db = Mddb(sys.argv[1]); cmd = sys.argv[2]
    if cmd == 'info':
        for k, v in sorted(db.cf.items()):
            print(k, len(v))
        print('strings', sum(len([s for s in b.split(b'\0') if s]) for b in db.pool.values()))
    elif cmd == 'filters':
        for key, enabled, codes in filters(db):
            names = [codes[c] for c in enabled if c in codes]
            print(key, 'icd_enabled', len(names), ' '.join(names[:12]) + (' ...' if len(names) > 12 else ''))
    elif cmd in ('l1', 'ps'):
        for r in getattr(db, cmd)():
            print(json.dumps(r, ensure_ascii=False))


if __name__ == '__main__':
    main()
