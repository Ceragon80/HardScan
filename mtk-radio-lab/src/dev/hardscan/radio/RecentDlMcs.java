package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;

final class RecentDlMcs {
    private static final long WINDOW_MS = 5000;
    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private long sum;

    void add(int value, long nowMs) {
        expire(nowMs);
        if (value < 0 || value > 31) return;
        samples.addLast(new Sample(value, nowMs));
        sum += value;
    }

    String display(long nowMs) {
        expire(nowMs);
        return samples.isEmpty() ? "—" :
            String.format(Locale.ROOT, "%.1f · n=%d", (double) sum / samples.size(), samples.size());
    }

    void clear() {
        samples.clear();
        sum = 0;
    }

    private void expire(long nowMs) {
        while (!samples.isEmpty() && nowMs - samples.getFirst().receivedMs >= WINDOW_MS)
            sum -= samples.removeFirst().value;
    }

    private static final class Sample {
        final int value;
        final long receivedMs;

        Sample(int value, long receivedMs) {
            this.value = value;
            this.receivedMs = receivedMs;
        }
    }
}
