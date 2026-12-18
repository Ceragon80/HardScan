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
        for (int chunk : new int[]{1, 7, 8192}) {
            try (RawTee tee = new RawTee(new ByteArrayInputStream(input))) {
                tee.target(f, limit, total);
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
            byte[] bigOther = frame(0x52, Arrays.copyOf(dsp, (1 << 20) + 1));
            check(f, 0, 256, concat(bigOther, msg), msg);
            check(f, 1 << 21, 1 << 22, concat(bigOther, msg), concat(bigOther, msg));
        } finally {
            Files.deleteIfExists(f.toPath());
        }
        System.out.println("RawTeeTest OK");
    }
}
