package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;

/** Recent radio events of both SIMs (handovers, RRC, reselections, calls) for the overview, newest last. */
final class RadioEvents {
    private static final int KEEP = 10;
    private final ArrayDeque<String> list = new ArrayDeque<>();
    private long firstMs = -1;
    /** The same time line for the «Events» page, under the names of NSG. */
    final LteEvents lte = new LteEvents();

    void start(long nowMs) {
        if (firstMs < 0) firstMs = nowMs;
    }

    synchronized void add(long nowMs, int slot, String text) {
        start(nowMs);
        list.addLast(String.format(Locale.ROOT, "%6.1f с SIM%d %s", (nowMs - firstMs) / 1000.0, slot + 1, text));
        while (list.size() > KEEP) list.removeFirst();
    }

    /** The last n events, newest first, for the graphic screen. */
    synchronized java.util.List<String> recent(int n) {
        java.util.List<String> r = new java.util.ArrayList<>();
        java.util.Iterator<String> it = list.descendingIterator();
        while (it.hasNext() && r.size() < n) r.add(it.next().trim());
        return r;
    }

    synchronized String text() {
        if (list.isEmpty()) return "";
        StringBuilder t = new StringBuilder("События (время от начала записи)\n");
        for (String s : list) t.append("  ").append(s).append('\n');
        return t.toString();
    }
}
