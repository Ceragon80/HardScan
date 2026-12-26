package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.Locale;

final class SpeedTestEvents {
    enum Event {
        PORTAL_SHOWN, RADIO_SHOWN, PORTAL_LOADING, PORTAL_LOADED, PORTAL_LOAD_FAILED, BROWSER_OPENED;

        private final String label = name().toLowerCase(Locale.ROOT);
    }

    private static final class Mark {
        final Event event;
        final long timeMs, elapsedMs;

        Mark(Event event, long timeMs, long elapsedMs) {
            this.event = event;
            this.timeMs = timeMs;
            this.elapsedMs = elapsedMs;
        }
    }

    private final ArrayDeque<Mark> pending = new ArrayDeque<>();
    private boolean closed;

    synchronized void add(Event event, long timeMs, long elapsedMs) {
        if (!closed) pending.addLast(new Mark(event, timeMs, elapsedMs));
    }

    private final StringBuilder results = new StringBuilder();
    /** A line of the built-in speed test: start and result, numbers only. */
    synchronized void add(String line) {
        if (!closed && results.length() < 65536) results.append(line).append('\n');
    }
    private synchronized String drainResults() {
        String s = results.toString();
        results.setLength(0);
        return s;
    }

    synchronized void close() {
        closed = true;
    }

    private synchronized Mark[] drain() {
        Mark[] marks = pending.toArray(new Mark[0]);
        pending.clear();
        return marks;
    }

    void writeTo(Writer log) throws IOException {
        String lines = drainResults();
        if (!lines.isEmpty()) log.write(lines);
        for (Mark mark : drain()) {
            log.write("{\"source\":\"android.speedtest.navigation\",\"event\":\"" + mark.event.label +
                "\",\"timeMs\":" + mark.timeMs + ",\"elapsedMs\":" + mark.elapsedMs + "}\n");
        }
    }
}
