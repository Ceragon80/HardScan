package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;

/** Session-scoped JSONL samples of the rendered view. Never writes from accept(). */
final class ScreenAudit {
    static final int CAPACITY = 256;
    static final long HEARTBEAT_MS = 5_000;
    static final int MAX_STATE_CHARS = 8_192;

    private ArrayDeque<Row> pending = new ArrayDeque<>();
    private volatile boolean active;

    boolean active() { return active; }
    private String lastState;
    private long lastAcceptedMs;
    private long dropped;
    private long lastDroppedMs;

    synchronized void start() {
        cancel();
        active = true;
    }

    /**
     * elapsedMs uses the same elapsed-realtime clock as the modem journal; safeJson must be an
     * allowlisted, compact JSONObject.toString() of the actual rendered state.
     * Never pass a source report or arbitrary view text containing private data.
     */
    synchronized void accept(long elapsedMs, String safeJson) {
        if (!active || elapsedMs < 0 || elapsedMs < lastAcceptedMs || safeJson == null
                || safeJson.length() < 2 || safeJson.length() > MAX_STATE_CHARS
                || safeJson.charAt(0) != '{' || safeJson.charAt(safeJson.length() - 1) != '}'
                || safeJson.indexOf('\r') >= 0 || safeJson.indexOf('\n') >= 0) return;
        if (safeJson.equals(lastState) && elapsedMs - lastAcceptedMs < HEARTBEAT_MS) return;
        if (pending.size() == CAPACITY) {
            lastDroppedMs = pending.removeFirst().elapsedMs;
            dropped++;
        }
        pending.addLast(new Row(elapsedMs, safeJson));
        lastState = safeJson;
        lastAcceptedMs = elapsedMs;
    }

    // Recording owner serializes these two operations with its other Writer calls.
    // The audit lock is only taken to detach the queue; accept() never waits on disk.
    void drain(Writer out) throws IOException {
        write(out, false);
    }

    void finish(Writer out) throws IOException {
        write(out, true);
    }

    synchronized void cancel() {
        active = false;
        pending.clear();
        lastState = null;
        lastAcceptedMs = 0;
        dropped = 0;
        lastDroppedMs = 0;
    }

    private void write(Writer out, boolean finish) throws IOException {
        final ArrayDeque<Row> batch;
        final long overflow;
        final long overflowMs;
        synchronized (this) {
            if (finish) {
                active = false;
                lastState = null;
            }
            if (pending.isEmpty()) return;
            batch = pending;
            pending = new ArrayDeque<>();
            overflow = dropped;
            overflowMs = lastDroppedMs;
            dropped = 0;
            lastDroppedMs = 0;
        }
        if (overflow > 0) {
            out.write("{\"source\":\"mtk.live.ui_state_overflow\",\"elapsedMs\":" + overflowMs
                    + ",\"dropped\":" + overflow + "}\n");
        }
        for (Row row : batch) {
            out.write("{\"source\":\"mtk.live.ui_state\",\"elapsedMs\":" + row.elapsedMs
                    + ",\"screen\":" + row.safeJson + "}\n");
        }
    }

    private static final class Row {
        final long elapsedMs;
        final String safeJson;

        Row(long elapsedMs, String safeJson) {
            this.elapsedMs = elapsedMs;
            this.safeJson = safeJson;
        }
    }
}
