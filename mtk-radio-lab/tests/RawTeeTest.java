package dev.hardscan.radio;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

public final class RawTeeTest {
    private static byte[] frame(int stream, int marker) {
        return new byte[]{(byte) 0xac, (byte) 0xca, (byte) 0xef, 0x10, 4, 0, 0, 0, 0x10, (byte) stream,
                0, 0, 0, 0, 0, 0, (byte) marker, 0, 0, 0};
    }

    private static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p);
        return out.toByteArray();
    }

    private static void check(File f, long limit, long total, byte[] input, byte[] wanted) throws IOException {
        try (RawTee tee = new RawTee(new ByteArrayInputStream(input))) {
            tee.target(f, limit, total);
            byte[] split = new byte[7];
            while (tee.read(split) != -1) { }
        }
        try (InputStream in = new GZIPInputStream(new FileInputStream(f))) {
            if (!Arrays.equals(wanted, in.readAllBytes())) throw new AssertionError("raw archive differs");
        }
    }

    public static void main(String[] args) throws IOException {
        File f = Files.createTempFile("rawtee-test", ".gz").toFile();
        try {
            byte[] prefix = new byte[8], dsp = frame(0x96, 1), other = frame(0x52, 2), msg = frame(0, 3);
            check(f, 8, 88, concat(prefix, dsp, other, dsp, msg, msg, msg, msg),
                    concat(prefix, dsp, msg, msg, msg));
            check(f, 8, 88, concat(prefix, msg, other, msg, msg, msg, msg),
                    concat(prefix, msg, msg, msg, msg));
            check(f, 8, 87, concat(prefix, dsp, msg, msg, msg, msg), concat(prefix, msg, msg, msg));
            byte[] bigger = Arrays.copyOf(dsp, 32);
            bigger[4] = 16;
            check(f, 8, 88, concat(prefix, bigger, dsp, msg), concat(prefix, msg));
        } finally {
            Files.deleteIfExists(f.toPath());
        }
        System.out.println("RawTeeTest OK");
    }
}
