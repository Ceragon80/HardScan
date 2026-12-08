package dev.hardscan.radio;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/** Copies the first bytes of the modem stream into a gzip file for offline decoding of the binary frames. */
final class RawTee extends FilterInputStream {
    static final long LIMIT = 64L * 1024 * 1024;
    private OutputStream out;
    long copied;

    RawTee(InputStream in, File target) throws IOException {
        super(in);
        out = new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(target), 65536) {
            { def.setLevel(Deflater.BEST_SPEED); }
        }, 65536);
    }

    static File forLog(File log) {
        return new File(log.getParentFile(), log.getName().replace("live-", "raw-").replace(".jsonl", ".bin.gz"));
    }

    @Override public int read() throws IOException {
        int c = super.read();
        if (c >= 0 && out != null) { out.write(c); if (++copied >= LIMIT) finish(); }
        return c;
    }

    @Override public int read(byte[] b, int off, int len) throws IOException {
        int n = super.read(b, off, len);
        if (n > 0 && out != null) {
            int k = (int) Math.min(n, LIMIT - copied);
            out.write(b, off, k);
            copied += k;
            if (copied >= LIMIT) finish();
        }
        return n;
    }

    void finish() throws IOException {
        if (out == null) return;
        OutputStream o = out;
        out = null;
        o.close();
    }

    @Override public void close() throws IOException {
        try { finish(); } finally { super.close(); }
    }
}
