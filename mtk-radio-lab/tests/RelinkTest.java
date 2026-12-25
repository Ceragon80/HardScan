package dev.hardscan.radio;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/** A broken modem link: the waits, the words, the raw file that goes on, and a storage that refuses to write. */
public final class RelinkTest {
    private static void expect(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static byte[] frame(int stream, int body) {
        byte[] b = new byte[16 + body];
        b[0] = (byte) 0xac; b[1] = (byte) 0xca; b[2] = (byte) 0xef; b[3] = 0x10; b[4] = (byte) body; b[8] = 0x10; b[9] = (byte) stream;
        for (int i = 16; i < b.length; i++) b[i] = (byte) i;
        return b;
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[9];
        for (int n; (n = in.read(b)) != -1; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    private static void pauses() {
        Relink r = new Relink();
        int[] short_ = {1, 2, 4, 8, 16, 30, 30};
        for (int s : short_) expect(r.pauseAfter(2000) == s, "pause " + s);
        expect(r.pauseAfter(3_600_000) == 1, "a good hour starts over");
        expect(r.pauseAfter(100) == 2, "and grows again");
        expect(r.breaks == 9, "counted");
    }

    private static void words() {
        expect(Relink.reason("capture_started\ncapture_end=output_timeout detail=0", null, false).contains("остановилось"), "timeout");
        expect(Relink.reason("capture_started\ncapture_end=app_stop", null, true).contains("30 с"), "silence wins over app_stop");
        expect(Relink.reason("stock_route_reason=tty_node_symlink errno=0", null, false).contains("занят"), "busy port");
        expect(Relink.reason("", "X", false).equals("ошибка чтения"), "reader");
        String d = Relink.describe(new IllegalStateException("250991234567890"));
        expect(d.startsWith("IllegalStateException @ RelinkTest.java:") && !d.contains("250"), d);
        expect(Relink.describe(new IOException("ENOSPC")).startsWith("IOException: ENOSPC"), "input error");
    }

    private static void rawGoesOn() throws IOException {
        File f = Files.createTempFile("relink", ".gz").toFile();
        try {
            byte[] a = frame(0, 40), b = frame(0x96, 20), cut = Arrays.copyOf(frame(0, 60), 30);
            ByteArrayOutputStream one = new ByteArrayOutputStream(), want = new ByteArrayOutputStream();
            one.write(a); one.write(cut);
            RawTee tee = new RawTee(new ByteArrayInputStream(one.toByteArray()));
            tee.target(f, 1 << 20, 1 << 21);
            expect(Arrays.equals(all(tee), one.toByteArray()), "first link");
            // The next run of the helper starts in the middle of a frame.
            byte[] tail = {1, 2, 3};
            ByteArrayOutputStream two = new ByteArrayOutputStream();
            two.write(tail); two.write(b); two.write(a);
            tee.source(new ByteArrayInputStream(two.toByteArray()));
            expect(Arrays.equals(all(tee), two.toByteArray()), "second link");
            tee.finish();
            want.write(a); want.write(cut); want.write(b); want.write(a);
            try (InputStream in = new GZIPInputStream(new FileInputStream(f))) {
                expect(Arrays.equals(in.readAllBytes(), want.toByteArray()), "one archive over the break");
            }
        } finally { Files.deleteIfExists(f.toPath()); }
    }

    /** /dev/full takes no byte: the reader still gets all the data and the recording is marked as failed. */
    private static void fullStorage() throws IOException {
        File full = new File("/dev/full");
        if (!full.exists()) return;
        ByteArrayOutputStream src = new ByteArrayOutputStream();
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < 4000; i++) { byte[] m = frame(0, 100); byte[] noise = new byte[100]; r.nextBytes(noise); System.arraycopy(noise, 0, m, 16, 100); src.write(m); }
        RawTee tee = new RawTee(new ByteArrayInputStream(src.toByteArray()));
        tee.target(full, 1 << 20, 1 << 21);
        expect(tee.failure != null, "a file that cannot be opened is told, not thrown");
        try {
            java.lang.reflect.Field out = RawTee.class.getDeclaredField("out");
            out.setAccessible(true);
            tee.failure = null;
            out.set(tee, new BufferedOutputStream(new FileOutputStream(full), 1000));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        expect(Arrays.equals(all(tee), src.toByteArray()), "the modem data go on");
        expect(tee.failure != null, "the copy tells why it ended");
        GateWriter gate = new GateWriter();
        gate.open(full);
        for (int i = 0; i < 1000; i++) gate.write("{\"source\":\"x\",\"n\":" + i + "}\n");
        gate.flush();
        expect(gate.failure() != null && gate.recording(), "the journal tells why it ended");
        gate.closeTarget();
        expect(!gate.recording(), "closed");
    }

    private static void rawKept() throws IOException {
        File dir = Files.createTempDirectory("prune").toFile();
        for (int i = 1; i <= 5; i++) new File(dir, "raw-100" + i + ".bin.gz").createNewFile();
        new File(dir, "live-1001.jsonl").createNewFile();
        LiveSession.pruneRaw(dir, new File(dir, "raw-1006.bin.gz"));
        String[] left = dir.list();
        Arrays.sort(left);
        expect(Arrays.toString(left).equals("[live-1001.jsonl, raw-1004.bin.gz, raw-1005.bin.gz]"), Arrays.toString(left));
        for (String n : left) new File(dir, n).delete();
        dir.delete();
    }

    public static void main(String[] args) throws IOException {
        pauses(); words(); rawGoesOn(); fullStorage(); rawKept();
        System.out.println("RelinkTest OK");
    }
}
