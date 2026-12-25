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
 * Starting at the first valid frame, copy whole frames from all streams up to {@link #LIMIT}.
 * At the next frame, switch permanently to the filtered tail: stream 0x00 (ICD/L1) and bounded
 * stream 0x96 (DSP), within the configured total. Do not cut a frame at the mode transition.
 * With {@link #targetWindows} the tail also has short windows of every other stream (DSP of each network), spread
 * over the whole recording: without them only the first seconds of those streams were ever saved.
 * Frames: AC CA EF 10 | u32 length | 0x10 | u8 stream | 6 bytes | body.
 */
final class RawTee extends FilterInputStream {
    static final long LIMIT = 64L * 1024 * 1024, TOTAL = 192L * 1024 * 1024;
    private static final int MAX_TAIL_FRAME = 1 << 20, MAX_FRAME = 16 << 20;
    private static final byte[] MAGIC = {(byte) 0xac, (byte) 0xca, (byte) 0xef, 0x10};
    private OutputStream out;
    long copied, filtered;
    private final byte[] hdr = new byte[16];
    private int hn;
    private long rem;
    private boolean keep, tail;
    private long limit, total;
    private long dspCopied, dspReserve = -1;
    /** All other streams in the tail: WINDOW_NS out of each PERIOD_NS, no more than WINDOW_BYTES each and `others` in all. */
    static final long PERIOD_NS = 15_000_000_000L, WINDOW_NS = 2_000_000_000L, WINDOW_BYTES = 4L << 20, WINDOWS_TOTAL = 48L << 20;
    private long others, othersCopied, windowNs, windowCopied;
    private boolean windowOpen, windowEver;
    java.util.function.LongSupplier clock = System::nanoTime;
    private static final long NANOS_PER_MS = 1_000_000L;
    private boolean started, dspSeen, writingDsp;
    private long startedNs, dspOmittedMs, dspOmittedOffset, dspStartOffset, dspFrames;
    private String dspReason;

    static final class DspStatus {
        final String status, reason;
        final long atMs, archiveOffset, retainedFrames;

        DspStatus(String status, String reason, long atMs, long archiveOffset, long retainedFrames) {
            this.status = status;
            this.reason = reason;
            this.atMs = atMs;
            this.archiveOffset = archiveOffset;
            this.retainedFrames = retainedFrames;
        }
    }

    synchronized DspStatus dspStatus() {
        return new DspStatus(!started ? "not_created" : dspReason != null ? "cutoff"
                : dspSeen ? "retained" : "absent", dspReason, dspOmittedMs, dspOmittedOffset, dspFrames);
    }

    private void startArchiveClock() {
        started = true;
        startedNs = System.nanoTime();
    }

    RawTee(InputStream in, File target) throws IOException {
        this(in, target, LIMIT, TOTAL);
    }

    RawTee(InputStream in, File target, long limit, long total) throws IOException {
        super(in);
        this.limit = limit;
        this.total = total;
        out = new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(target), 65536, true) {
            { def.setLevel(Deflater.BEST_SPEED); }
        }, 65536);
        startArchiveClock();
    }

    /** No file yet: the copy starts with {@link #target}. */
    RawTee(InputStream in) {
        super(in);
    }

    /** The next capture goes on in the same file: the modem link was opened again. */
    synchronized void source(InputStream next) {
        in = next;
        hn = 0;
        rem = 0;
        if (writingDsp) {
            writingDsp = false;
            if (dspReason == null) omitDsp("incomplete_frame", dspStartOffset);
        }
    }

    /** Reads that brought data, for the watch over a silent modem. */
    volatile long reads;
    /** Why the copy ended before the recording did: no room on the storage. The capture itself goes on. */
    volatile String failure;
    private static final long FLUSH_NS = 5_000_000_000L;
    private long flushedNs;

    /** Ends only the copy. */
    synchronized void abandon(String why) {
        if (out == null) return;
        failure = why;
        try { finish(); } catch (IOException ignored) { out = null; }
    }

    /** Switches the copy to a new file (null: stop copying); the previous file is closed first. */
    synchronized void target(File f, long limit, long total) throws IOException {
        target(f, limit, total, -1);
    }

    /** The usual long recording. The windows have room of their own, so the streams kept in full lose nothing. */
    synchronized void targetWindows(File f) throws IOException {
        targetWindows(f, 16L << 20, (256L << 20) + WINDOWS_TOTAL, WINDOWS_TOTAL);
    }

    synchronized void targetWindows(File f, long limit, long total, long windows) throws IOException {
        target(f, limit, total);
        others = windows;
    }

    private boolean inWindow(long frameBytes) {
        long now = clock.getAsLong();
        if (!windowEver || now - windowNs >= PERIOD_NS) {
            windowEver = windowOpen = true;
            windowNs = now;
            windowCopied = 0;
        }
        // A window ends at the first frame that does not fit; frames after a hole would only confuse a reader.
        if (now - windowNs > WINDOW_NS || windowCopied + frameBytes > WINDOW_BYTES || othersCopied + frameBytes > others) windowOpen = false;
        return windowOpen;
    }

    /** From the first whole frame keep the diagnostic streams; leave room for ICD context. */
    synchronized void targetDspWindow(File f) throws IOException {
        target(f, 0, TOTAL, TOTAL * 3 / 4);
    }

    synchronized void target(File f, long limit, long total, long dspReserve) throws IOException {
        finish();
        this.dspReserve = dspReserve;
        copied = filtered = dspCopied = others = othersCopied = windowCopied = 0;
        windowOpen = windowEver = false;
        started = dspSeen = writingDsp = false;
        dspReason = null;
        failure = null;
        dspOmittedMs = dspOmittedOffset = dspStartOffset = dspFrames = 0;
        hn = 0;
        rem = 0;
        keep = tail = false;
        this.limit = limit;
        this.total = total;
        if (f == null) return;
        startArchiveClock();
        try {
            out = new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(f), 65536, true) {
                { def.setLevel(Deflater.BEST_SPEED); }
            }, 65536);
        } catch (IOException e) {
            failure = String.valueOf(e.getMessage());
        }
    }

    static File forLog(File log) {
        return new File(log.getParentFile(), log.getName().replace("live-", "raw-").replace(".jsonl", ".bin.gz"));
    }

    @Override public int read() throws IOException {
        int c = super.read();
        if (c >= 0) copy(new byte[]{(byte) c}, 0, 1);
        return c;
    }

    @Override public int read(byte[] b, int off, int len) throws IOException {
        int n = super.read(b, off, len);
        if (n > 0) copy(b, off, n);
        return n;
    }

    /** The modem data go on to the reader whatever happens to the file. */
    private void copy(byte[] b, int off, int n) {
        reads++;
        try {
            tee(b, off, n);
            synchronized (this) {
                long now = System.nanoTime();
                // What is on the storage can be read even if the system ends the process.
                if (out != null && now - flushedNs >= FLUSH_NS) { flushedNs = now; out.flush(); }
            }
        } catch (IOException e) {
            abandon(String.valueOf(e.getMessage()));
        }
    }

    private synchronized void tee(byte[] b, int off, int n) throws IOException {
        if (out == null) return;
        int end = off + n;
        while (off < end && out != null) {
            if (rem > 0) {
                int k = (int) Math.min(rem, end - off);
                if (keep) write(b, off, k);
                off += k;
                rem -= k;
                if (rem == 0 && writingDsp) {
                    dspFrames++;
                    writingDsp = false;
                }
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
            if (hdr[8] != 0x10 || length > MAX_FRAME) continue;
            long frameBytes = 16 + length;
            boolean dsp = (hdr[9] & 255) == 0x96;
            if (dsp) dspSeen = true;
            if (frameBytes > limit - copied) tail = true;
            if (!tail) {
                keep = frameBytes <= total - copied;
            } else {
                long dspBudget = dspReserve>=0 ? dspReserve : (total - others - limit) / 4;
                int maxTailFrame=dspReserve>=0 ? MAX_FRAME : MAX_TAIL_FRAME;
                // Stop DSP at the first frame that does not fit; do not splice its byte stream.
                keep = length <= maxTailFrame && frameBytes <= total - copied && (hdr[9] == 0
                        || (dsp && frameBytes <= dspBudget - dspCopied));
                if (!dsp && hdr[9] != 0 && others > 0 && frameBytes <= total - copied && inWindow(frameBytes)) {
                    keep = true;
                    othersCopied += frameBytes;
                    windowCopied += frameBytes;
                }
                if (dsp) dspCopied = keep ? dspCopied + frameBytes : dspBudget;
            }
            if (dsp && !keep && dspReason == null) {
                omitDsp(tail && dspReserve<0 && length > MAX_TAIL_FRAME ? "frame_size"
                        : frameBytes > total - copied ? "archive_limit" : "dsp_budget", copied);
            }
            if (keep) {
                if (dsp) {
                    writingDsp = length != 0;
                    dspStartOffset = copied;
                }
                write(hdr, 0, 16);
                if (dsp && length == 0) dspFrames++;
                if (tail) filtered++;
            }
            rem = length;
        }
    }

    private void omitDsp(String reason, long offset) {
        dspReason = reason;
        dspOmittedMs = (System.nanoTime() - startedNs) / NANOS_PER_MS;
        dspOmittedOffset = offset;
    }

    private void write(byte[] b, int off, int n) throws IOException {
        out.write(b, off, n);
        copied += n;
    }

    synchronized void finish() throws IOException {
        if (out == null) return;
        OutputStream o = out;
        out = null;
        if (writingDsp && dspReason == null) omitDsp("incomplete_frame", dspStartOffset);
        o.close();
    }

    @Override public void close() throws IOException {
        try { finish(); } finally { super.close(); }
    }
}
