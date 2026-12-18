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

/**
 * Copies the modem stream into a gzip file for offline decoding of the binary frames.
 * The first {@link #LIMIT} bytes are copied as they are. Afterwards, keep stream 0x00 (internal messages and L1 cells)
 * and stream 0x96 (DSP, including LTE Tx power), within the configured total. DSP may use at most
 * one quarter of the remaining budget; once exhausted, later DSP frames are omitted. Frames: AC CA EF 10 | u32 length | u8 | u8 stream |
 * 6 bytes | body. The cut at {@link #LIMIT} falls inside a frame; the copy then resumes at the next frame
 * header, which offline readers find by its magic.
 */
final class RawTee extends FilterInputStream {
    static final long LIMIT = 64L * 1024 * 1024, TOTAL = 192L * 1024 * 1024;
    private static final int MAX_FRAME = 1 << 20;
    private static final byte[] MAGIC = {(byte) 0xac, (byte) 0xca, (byte) 0xef, 0x10};
    private OutputStream out;
    long copied, filtered;
    private final byte[] hdr = new byte[16];
    private int hn;
    private long rem;
    private boolean keep;
    private long limit, total;
    private long dspCopied;

    RawTee(InputStream in, File target) throws IOException {
        this(in, target, LIMIT, TOTAL);
    }

    RawTee(InputStream in, File target, long limit, long total) throws IOException {
        super(in);
        this.limit = limit;
        this.total = total;
        out = new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(target), 65536) {
            { def.setLevel(Deflater.BEST_SPEED); }
        }, 65536);
    }

    /** No file yet: the copy starts with {@link #target}. */
    RawTee(InputStream in) {
        super(in);
    }

    /** Switches the copy to a new file (null: stop copying); the previous file is closed first. */
    synchronized void target(File f, long limit, long total) throws IOException {
        finish();
        copied = filtered = dspCopied = 0;
        hn = 0;
        rem = 0;
        keep = false;
        this.limit = limit;
        this.total = total;
        if (f == null) return;
        out = new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(f), 65536) {
            { def.setLevel(Deflater.BEST_SPEED); }
        }, 65536);
    }

    static File forLog(File log) {
        return new File(log.getParentFile(), log.getName().replace("live-", "raw-").replace(".jsonl", ".bin.gz"));
    }

    @Override public int read() throws IOException {
        int c = super.read();
        if (c >= 0) tee(new byte[]{(byte) c}, 0, 1);
        return c;
    }

    @Override public int read(byte[] b, int off, int len) throws IOException {
        int n = super.read(b, off, len);
        if (n > 0) tee(b, off, n);
        return n;
    }

    private synchronized void tee(byte[] b, int off, int n) throws IOException {
        if (out == null) return;
        if (copied < limit) {
            int k = (int) Math.min(n, limit - copied);
            out.write(b, off, k);
            copied += k;
            off += k;
            n -= k;
        }
        int end = off + n;
        while (off < end && out != null) {
            if (rem > 0) {
                int k = (int) Math.min(rem, end - off);
                if (keep) write(b, off, k);
                off += k;
                rem -= k;
                continue;
            }
            byte c = b[off++];
            if (hn < 4 && c != MAGIC[hn]) {
                hn = c == MAGIC[0] ? 1 : 0;
                hdr[0] = MAGIC[0];
                continue;
            }
            hdr[hn++] = c;
            if (hn < 16) continue;
            hn = 0;
            long length = (hdr[4] & 255) | (hdr[5] & 255) << 8 | (hdr[6] & 255) << 16 | (long) (hdr[7] & 255) << 24;
            if (length > MAX_FRAME) continue;
            long frameBytes = 16 + length;
            boolean dsp = (hdr[9] & 255) == 0x96;
            long dspBudget = (total - limit) / 4;
            // Stop DSP at the first frame that does not fit; do not splice its byte stream.
            keep = frameBytes <= total - copied && (hdr[9] == 0
                    || (dsp && frameBytes <= dspBudget - dspCopied));
            if (dsp) dspCopied = keep ? dspCopied + frameBytes : dspBudget;
            if (keep) {
                write(hdr, 0, 16);
                filtered++;
            }
            rem = length;
        }
    }

    private void write(byte[] b, int off, int n) throws IOException {
        out.write(b, off, n);
        copied += n;
    }

    synchronized void finish() throws IOException {
        if (out == null) return;
        OutputStream o = out;
        out = null;
        o.close();
    }

    @Override public void close() throws IOException {
        try { finish(); } finally { super.close(); }
    }
}
