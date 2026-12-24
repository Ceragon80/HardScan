#!/usr/bin/env python3
"""Records of the DSP streams (0x9a, 0x9c, 0xa9 ...) of a raw-*.bin[.gz]: counts, or a dump of one kind.

  dsp_decode.py RAW                    streams and kinds: core, number/length, count
  dsp_decode.py RAW 9c 0600/16 [N]     first N records of one kind with their times

A record: u8 core<<3|kind, u8 length (low 6 bits), body. Kinds: 1 whole, 2 first, 3 middle, 4 last, 6 clock
(u8, u32 of 256 us). The body begins with the u16 number of the record. The dictionary has no names for them.
A raw file keeps these streams for its first 16 MB and then in windows of 2 s; a record cut by a hole is dropped.
See docs/dsp-271.md for what is known.
"""
import collections
import gzip
import os
import struct
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import raw_decode  # noqa: E402


def records(s):
    """(core, clock or None, number, payload) of one stream."""
    o, part, clock = 0, {}, None
    while o + 2 <= len(s):
        h = s[o]
        if h == 7:
            o += 1
            continue
        n = s[o + 1] & 0x3f
        p = s[o + 2:o + 2 + n]
        o += 2 + n
        kind, core = h & 7, h >> 3
        if kind == 6 and n == 5:
            clock = struct.unpack_from('<I', p, 1)[0]
            continue
        if kind == 1:
            part.pop(core, None)
            body = p
        elif kind == 2:
            part[core] = p
            continue
        elif kind == 3 and core in part:
            part[core] += p
            continue
        elif kind == 4 and core in part:
            body = part.pop(core) + p
        else:
            continue
        if len(body) >= 2:
            yield core, clock, struct.unpack_from('<H', body)[0], body[2:]


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return
    f = sys.argv[1]
    with (gzip.open(f) if f.endswith('.gz') else open(f, 'rb')) as i:
        streams = raw_decode.streams(i.read())
    if len(sys.argv) > 3:
        number, size = sys.argv[3].split('/')
        left = int(sys.argv[4]) if len(sys.argv) > 4 else 20
        for core, clock, n, p in records(streams.get(int(sys.argv[2], 16), b'')):
            if n == int(number, 16) and len(p) == int(size):
                print(core, clock, p.hex(' '))
                left -= 1
                if left <= 0:
                    return
        return
    for k, s in sorted(streams.items()):
        if k in (0, 0x96):
            continue
        c = collections.Counter((core, n, len(p)) for core, _, n, p in records(s))
        print('stream 0x%02x: %d bytes, %d records' % (k, len(s), sum(c.values())))
        print('  ' + ' '.join('%d:%04x/%d=%d' % (*q, m) for q, m in c.most_common(60)))


if __name__ == '__main__':
    main()
