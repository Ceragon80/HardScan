package dev.hardscan.radio;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

public final class RawTeeTest {
    private static byte[] frame(int stream, byte[] payload) {
        byte[] frame = new byte[16 + payload.length];
        byte[] header = {(byte) 0xac, (byte) 0xca, (byte) 0xef, 0x10,
                (byte) payload.length, (byte) (payload.length >>> 8), (byte) (payload.length >>> 16), 0,
                0x10, (byte) stream};
        System.arraycopy(header, 0, frame, 0, header.length);
        System.arraycopy(payload, 0, frame, 16, payload.length);
        return frame;
    }

    private static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p);
        return out.toByteArray();
    }

    private static void check(File f, long limit, long total, byte[] input, byte[] wanted) throws IOException {
        check(f,limit,total,-1,input,wanted);
    }

    private static void check(File f,long limit,long total,long dsp,byte[] input,byte[] wanted) throws IOException {
        for (int chunk : new int[]{1, 7, 8192}) {
            try (RawTee tee = new RawTee(new ByteArrayInputStream(input))) {
                tee.target(f, limit, total,dsp);
                ByteArrayOutputStream forwarded = new ByteArrayOutputStream();
                if (chunk == 1) {
                    int c;
                    while ((c = tee.read()) != -1) forwarded.write(c);
                } else {
                    byte[] split = new byte[chunk];
                    int n;
                    while ((n = tee.read(split)) != -1) forwarded.write(split, 0, n);
                }
                if (!Arrays.equals(input, forwarded.toByteArray())) throw new AssertionError("live stream differs");
            }
            try (InputStream in = new GZIPInputStream(new FileInputStream(f))) {
                if (!Arrays.equals(wanted, in.readAllBytes()))
                    throw new AssertionError("raw archive differs for " + limit + "/" + total + " @ " + chunk);
            }
        }
    }

    private static void diagnostic(File f, byte[] input, long limit, long total,
                                   String status, String reason, long retained, long offset) throws IOException {
        try (RawTee tee = new RawTee(new ByteArrayInputStream(input))) {
            if (!"not_created".equals(tee.dspStatus().status)) throw new AssertionError("no raw target");
            tee.target(f, limit, total);
            byte[] chunk = new byte[8192];
            while (tee.read(chunk) != -1) { }
            tee.finish();
            RawTee.DspStatus a = tee.dspStatus();
            if (!status.equals(a.status) || !java.util.Objects.equals(reason, a.reason)
                    || retained != a.retainedFrames || offset != a.archiveOffset || a.atMs < 0)
                throw new AssertionError(a.status + "/" + a.reason + "@" + a.archiveOffset);
            tee.target(f, limit, total);
            if (!"absent".equals(tee.dspStatus().status) || tee.dspStatus().retainedFrames != 0)
                throw new AssertionError("new recording inherited DSP state");
        }
    }

    /** Each frame of another stream comes one second after the one before: 0, 1, 2 s of every 15 are kept. */
    private static void windows(File f, long budget, int... kept) throws IOException {
        byte[] msg = frame(0, new byte[4]);
        ByteArrayOutputStream in = new ByteArrayOutputStream(), wanted = new ByteArrayOutputStream();
        for (int i = 0; i < 34; i++) {
            byte[] other = frame(0x9c, new byte[]{(byte) i, 1, 2, 3});
            in.write(other);in.write(msg);
            for (int k : kept) if (k == i) wanted.write(other);
            wanted.write(msg);
        }
        long[] now = {-1_000_000_000L};
        try (RawTee tee = new RawTee(new ByteArrayInputStream(in.toByteArray()))) {
            tee.clock = () -> now[0] += 1_000_000_000L;
            tee.targetWindows(f, 0, 1 << 20, budget);
            byte[] chunk = new byte[7];
            while (tee.read(chunk) != -1) { }
        }
        try (InputStream saved = new GZIPInputStream(new FileInputStream(f))) {
            if (!Arrays.equals(wanted.toByteArray(), saved.readAllBytes())) throw new AssertionError("windows of other streams, budget " + budget);
        }
    }

    public static void main(String[] args) throws IOException {
        File f = Files.createTempFile("rawtee-test", ".gz").toFile();
        try {
            byte[] partialStart = {0, 0, (byte) 0xac, 0};
            byte[] msg = frame(0, new byte[4]), other = frame(0x52, new byte[4]);
            byte[] firstMsg = frame(0, new byte[20]);
            byte[] dsp = frame(0x96, new byte[]{1, 10, (byte) 0xcd, 0x16, 0, 20, -7, 0, 0, 0, 0, 0});
            byte[] fixture = concat(firstMsg, dsp, msg);
            check(f, 26, 256, concat(partialStart, fixture), fixture);
            check(f, 20, 256, concat(partialStart, other, other, fixture), concat(other, fixture));
            check(f, 20, 100, concat(partialStart, other, msg, msg, msg, msg, msg),
                    concat(other, msg, msg, msg, msg));
            byte[] biggerDsp = frame(0x96, new byte[30]);
            check(f, 0, 256, concat(dsp, biggerDsp, dsp, msg), concat(dsp, msg));
            // Diagnostic window excludes unrelated frames and keeps complete DSP beyond normal quota.
            check(f, 0, 256, 192, concat(other,dsp,biggerDsp,dsp,msg), concat(dsp,biggerDsp,dsp,msg));
            check(f, 0, 110, 82, concat(other,dsp,biggerDsp,dsp,msg), concat(dsp,biggerDsp,msg));
            byte[] bigOther = frame(0x52, Arrays.copyOf(dsp, (1 << 20) + 1));
            check(f, 0, 256, concat(bigOther, msg), msg);
            check(f, 1 << 21, 1 << 22, concat(bigOther, msg), concat(bigOther, msg));
            windows(f, 1000, 0, 1, 2, 15, 16, 17, 30, 31, 32);
            windows(f, 80, 0, 1, 2, 15);
            windows(f, 0);
            diagnostic(f, fixture, 26, 256, "retained", null, 1, 0);
            diagnostic(f, msg, 26, 256, "absent", null, 0, 0);
            diagnostic(f, concat(dsp, biggerDsp, dsp, msg), 0, 256, "cutoff", "dsp_budget", 1, 28);
            diagnostic(f, concat(msg, frame(0x96, new byte[(1 << 20) + 1])), 0, 8 << 20,
                    "cutoff", "frame_size", 0, 20);
            diagnostic(f, concat(msg, msg, dsp), 0, 40, "cutoff", "archive_limit", 0, 40);
            diagnostic(f, Arrays.copyOf(dsp, dsp.length - 1), 0, 256, "cutoff", "incomplete_frame", 0, 0);
        } finally {
            Files.deleteIfExists(f.toPath());
        }
        System.out.println("RawTeeTest OK");
    }
}
