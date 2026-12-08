#!/usr/bin/env python3
"""Decode a raw MTK modem stream (Radio Lab raw-*.bin.gz) with the phone's MDDB.

Stream: blocks  ACCA EF10 | u32 length | u8 0x10 | u8 stream | u16 seq | u32 time | payload
  stream 0x00  protocol stack: records 0x15 | u32 total length | u8 type | 0xF8 | u8 ~type ...
               type 1 trace: header 16 bytes, trace id = bytes 8..11 (MDDB "trace" key),
                             payload = arguments, length = MDDB length
               type 3 DMF text, type 5 time, type 0 internal message, type 2/7 other
  stream 0x9a, 0xa9, 0x96  L1 / DSP streams (not decoded yet)

  raw_decode.py MDDB.EDB raw.bin.gz [filter-regex]   -> decoded trace lines
"""
import gzip, re, struct, sys
import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import mddb_tool  # noqa: E402

SIZE = {0: ('b', 1), 9: ('B', 1), 0xf: ('B', 1), 1: ('i', 4), 2: ('I', 4), 4: ('I', 4), 5: ('I', 4), 6: ('I', 4),
        0xa: ('h', 2), 0xb: ('H', 2), 0xd: ('H', 2), 0xe: ('H', 2), 0x10: ('H', 2), 3: ('Q', 8)}
HEX = {5, 0xd, 0xe}
MAGIC = b'\xac\xca\xef\x10'


def streams(d):
    out, o = {}, 0
    while o + 16 <= len(d):
        if d[o:o + 4] != MAGIC:
            n = d.find(MAGIC, o + 1)
            if n < 0:
                break
            o = n
            continue
        ln = struct.unpack_from('<I', d, o + 4)[0]
        out.setdefault(d[o + 9], []).append(d[o + 16:o + 16 + ln])
        o += 16 + ln
    return {k: b''.join(v) for k, v in out.items()}


def records(s):
    o = 0
    while o + 8 <= len(s):
        if s[o] != 0x15:
            n = s.find(b'\x15', o + 1)
            if n < 0:
                break
            o = n
            continue
        ln = struct.unpack_from('<I', s, o + 1)[0]
        if ln < 8 or ln > 1 << 20:
            o += 1
            continue
        yield s[o:o + ln]
        o += ln


class Traces:
    def __init__(self, db):
        self.db, self.t = db, {}
        for k, v in db.cf['trace']:
            if len(v) < 16:
                continue
            _a, b, nm, fm = struct.unpack_from('<IIII', v, 0)
            args = [v[i + 1] for i in range(16, len(v), 10)]
            self.t[k] = (b, db.s(nm), db.s(fm), args)

    def decode(self, r):
        t = self.t.get(r[8:12])
        if not t or not t[2]:
            return None
        b, nm, fm, args = t
        p = r[16:]
        if len(p) != b or any(k not in SIZE for k in args):
            return None
        vals, o = [], 0
        for k in args:
            f, n = SIZE[k]
            v = struct.unpack_from('<' + f, p, o)[0]
            o += n
            vals.append('0x%x' % v if k in HEX else str(v))
        it = iter(vals)
        return re.sub('%', lambda m: next(it, '?'), fm)


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return
    db = mddb_tool.Mddb(sys.argv[1])
    tr = Traces(db)
    flt = re.compile(sys.argv[3]) if len(sys.argv) > 3 else None
    data = gzip.open(sys.argv[2]).read() if sys.argv[2].endswith('.gz') else open(sys.argv[2], 'rb').read()
    for r in records(streams(data).get(0, b'')):
        if r[5] == 1:
            line = tr.decode(r)
        elif r[5] == 3:
            line = r[16:].split(b'\0')[0].decode('latin1')
        else:
            continue
        if line and (not flt or flt.search(line)):
            print(line)


if __name__ == '__main__':
    main()
