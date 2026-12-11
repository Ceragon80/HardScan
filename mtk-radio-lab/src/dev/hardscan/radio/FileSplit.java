package dev.hardscan.radio;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a large export into parts below the chat upload limit. A .jsonl file is cut only at line ends, so every
 * part is a valid journal on its own; any other file (raw .bin.gz) is cut by bytes and is joined back with
 * {@code cat name.part1of3 name.part2of3 name.part3of3 > name}.
 */
final class FileSplit {
    static final long LIMIT = 29_000_000L;

    private FileSplit() {}

    /** Part boundaries [start, end) of the file; one part if it fits. */
    static List<long[]> parts(java.io.File f, long limit) throws IOException {
        List<long[]> out = new ArrayList<>();
        long len = f.length();
        boolean lines = f.getName().endsWith(".jsonl");
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long start = 0;
            while (start < len) {
                long end = Math.min(len, start + limit);
                if (lines && end < len) {
                    long cut = lastNewline(r, start, end);
                    if (cut > start) end = cut;
                }
                out.add(new long[]{start, end});
                start = end;
            }
        }
        if (out.isEmpty()) out.add(new long[]{0, 0});
        return out;
    }

    /** Position just after the last '\n' in [start, end), or -1. */
    private static long lastNewline(RandomAccessFile r, long start, long end) throws IOException {
        byte[] buf = new byte[65536];
        long pos = end;
        while (pos > start) {
            int n = (int) Math.min(buf.length, pos - start);
            r.seek(pos - n);
            r.readFully(buf, 0, n);
            for (int i = n - 1; i >= 0; i--) if (buf[i] == '\n') return pos - n + i + 1;
            pos -= n;
        }
        return -1;
    }

    static String partName(String name, int index, int count) {
        return name + ".part" + (index + 1) + "of" + count;
    }

    static void copy(java.io.File f, long start, long end, OutputStream out) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            r.seek(start);
            byte[] buf = new byte[1 << 16];
            long left = end - start;
            while (left > 0) {
                int n = r.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("файл короче, чем ожидалось");
                out.write(buf, 0, n);
                left -= n;
            }
        }
    }
}
