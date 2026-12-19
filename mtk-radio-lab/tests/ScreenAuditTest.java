package dev.hardscan.radio;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

public final class ScreenAuditTest {
    private static final String BLANK = "{\"mode\":\"android\",\"ta\":{\"displayed\":null}}";
    private static final String MODEM = "{\"mode\":\"modem\",\"ta\":{\"displayed\":9}}";

    private static void expect(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static JSONObject row(String[] lines, int index, long elapsed) throws Exception {
        JSONObject row = new JSONObject(lines[index]);
        expect(row.getLong("elapsedMs") == elapsed, "row timestamp at index " + index);
        return row;
    }

    private static void session() throws Exception {
        ScreenAudit audit = new ScreenAudit();
        StringWriter first = new StringWriter();
        audit.accept(0, BLANK);
        audit.drain(first);
        expect(first.getBuffer().length() == 0, "inactive never writes");
        audit.start();
        audit.accept(0, BLANK);
        audit.drain(first);
        audit.accept(4_999, BLANK);
        audit.accept(5_000, BLANK);
        audit.accept(5_001, MODEM);
        audit.accept(5_002, MODEM);
        audit.accept(5_003, BLANK);
        audit.accept(5_002, MODEM);
        audit.finish(first);
        audit.accept(10_003, MODEM);
        audit.drain(first);
        String[] lines = first.toString().split("\n");
        expect(lines.length == 4, "first row, blank heartbeat and two immediate transitions");
        expect("mtk.live.ui_state".equals(row(lines, 0, 0).getString("source")), "schema tag");
        expect(row(lines, 1, 5_000).getJSONObject("screen").getJSONObject("ta").isNull("displayed"),
                "absent stays null");
        expect(row(lines, 2, 5_001).getJSONObject("screen").getJSONObject("ta").getInt("displayed") == 9,
                "rendered TA stays numeric");
        expect("android".equals(row(lines, 3, 5_003).getJSONObject("screen").getString("mode")),
                "switch back recorded");

        StringWriter second = new StringWriter();
        audit.start();
        audit.accept(0, BLANK);
        audit.accept(1, "{\n}");
        audit.accept(2, "[]");
        audit.accept(3, null);
        audit.accept(4, "{\"x\":\"" + "a".repeat(ScreenAudit.MAX_STATE_CHARS) + "\"}");
        audit.finish(second);
        expect(second.toString().split("\n").length == 1, "new session resets dedup; invalid frames ignored");
        audit.start();
        audit.accept(0, MODEM);
        audit.cancel();
        StringWriter cancelled = new StringWriter();
        audit.finish(cancelled);
        expect(cancelled.getBuffer().length() == 0, "cancel discards recording");
    }

    private static void overflow() throws Exception {
        ScreenAudit audit = new ScreenAudit();
        audit.start();
        for (int i = 0; i < ScreenAudit.CAPACITY + 2; i++) {
            audit.accept(i, "{\"i\":" + i + "}");
        }
        StringWriter out = new StringWriter();
        audit.drain(out);
        audit.accept(1_000, MODEM);
        audit.finish(out);
        String[] lines = out.toString().split("\n");
        expect(lines.length == ScreenAudit.CAPACITY + 2, "bounded rows plus one overflow and finish row");
        JSONObject overflow = row(lines, 0, 1);
        expect("mtk.live.ui_state_overflow".equals(overflow.getString("source")), "overflow tag");
        expect(overflow.getLong("dropped") == 2, "eviction count");
        expect(row(lines, 1, 2).getJSONObject("screen").getInt("i") == 2, "oldest rows evicted");
        row(lines, lines.length - 1, 1_000);
    }

    private static void doesNotBlockOnOutput() throws Exception {
        ScreenAudit audit = new ScreenAudit();
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        audit.start();
        audit.accept(0, BLANK);
        Thread drain = new Thread(() -> {
            try {
                audit.drain(new Writer() {
                    @Override public void write(char[] buf, int off, int len) throws IOException {
                        writing.countDown();
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("timed out");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                    }
                    @Override public void flush() {}
                    @Override public void close() {}
                });
            } catch (Throwable t) {
                error.set(t);
            }
        });
        drain.start();
        expect(writing.await(5, TimeUnit.SECONDS), "writer entered");
        audit.accept(1, MODEM);
        release.countDown();
        drain.join(5_000);
        expect(!drain.isAlive() && error.get() == null, "writer was not holding accept lock");
        StringWriter out = new StringWriter();
        audit.finish(out);
        row(out.toString().split("\n"), 0, 1);
    }

    private static void lateStartupMetadata() throws Exception {
        java.nio.file.Path first=java.nio.file.Files.createTempFile("screen-first",".jsonl");
        java.nio.file.Path second=java.nio.file.Files.createTempFile("screen-second",".jsonl");
        try(GateWriter gate=new GateWriter()) {
            gate.write("app\n");
            gate.open(first.toFile());
            gate.endHeader();
            gate.write("stream\n");
            gate.appendHeader("metadata\n");
            gate.closeTarget();
            gate.appendHeader("first-frame-delay\n");
            gate.open(second.toFile());
            gate.closeTarget();
            expect(java.nio.file.Files.readString(first).equals("app\nstream\nmetadata\n"),"metadata can arrive after streaming");
            expect(java.nio.file.Files.readString(second).equals("app\nmetadata\nfirst-frame-delay\n"),"next recording retains startup facts, not old samples");
        } finally {
            java.nio.file.Files.deleteIfExists(first);
            java.nio.file.Files.deleteIfExists(second);
        }
    }

    public static void main(String[] args) throws Exception {
        session();
        overflow();
        doesNotBlockOnOutput();
        lateStartupMetadata();
        System.out.println("ScreenAuditTest OK");
    }
}
