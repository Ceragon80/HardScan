package dev.hardscan.radio;

import java.util.ArrayDeque;

/**
 * Shares of the RI values the phone reported, from the modem's cumulative DMF counters rank_indicator_cnt_0..3.
 * A block is: lte_dl_frequency_band, rank_indicator (RI − 1), then nine rows of four counters, one row per band.
 * Checked on 292 blocks of two field journals: every step raised one row, by one, in the column of that block's RI.
 * These are reports about the channel, not the number of layers the base station actually used.
 */
final class DmfRank {
    static final long WINDOW_MS = 10000, CHART_MS = 60000;
    private static final int SIZE = 36;
    private static final long GAP_MS = 2000;

    /** Snapshot for the screen: report counts of the window, their last time, and counts per second of the last minute. */
    static final class Usage {
        final int[] counts = new int[4];
        final int[][] seconds = new int[60][4];
        long at;
        int total() { return counts[0] + counts[1] + counts[2] + counts[3]; }
    }

    private static final class Step {
        final long at;
        final int[] add;
        Step(long at, int[] add) { this.at = at; this.add = add; }
    }

    @SuppressWarnings("unchecked")
    private final ArrayDeque<Step>[] steps = new ArrayDeque[]{new ArrayDeque<Step>(), new ArrayDeque<Step>()};
    private int band = -1, ri = -1, blockBand = -1, filled = -1;
    private int[] block = new int[SIZE], last;
    private long lastAt;

    /** The band of a completed block, or −1. The caller then names the SIM with {@link #add}. */
    int accept(String field, int value) {
        if (field.equals("lte_dl_frequency_band")) { band = value; return -1; }
        if (field.equals("rank_indicator")) {
            blockBand = band; band = -1;
            ri = value; filled = 0;
            return -1;
        }
        if (!field.startsWith("rank_indicator_cnt_") || filled < 0) return -1;
        if (value < 0 || field.length() != 20 || field.charAt(19) - '0' != filled % 4) { filled = -1; return -1; }
        block[filled++] = value;
        if (filled < SIZE) return -1;
        filled = -1;
        return blockBand > 0 ? blockBand : 0;
    }

    /** slot −1: the block moves the baseline but belongs to nobody known. */
    void add(int slot, long now) {
        int[] before = last;
        long gap = now - lastAt;
        last = block; block = new int[SIZE]; lastAt = now;
        if (slot < 0 || before == null || gap < 0 || gap > GAP_MS) return;
        int row = -1, sum = 0;
        int[] add = new int[4];
        for (int i = 0; i < SIZE; i++) {
            int d = last[i] - before[i];
            if (d == 0) continue;
            if (d < 0 || row >= 0 && row != i / 4) return;
            row = i / 4; add[i % 4] = d; sum += d;
            if (sum > 1000) return;
        }
        if (row < 0 || ri < 0 || ri > 3 || add[ri] == 0) return;
        ArrayDeque<Step> q = steps[slot];
        q.addLast(new Step(now, add));
        while (now - q.peekFirst().at > CHART_MS) q.removeFirst();
    }

    /** epoch: start of the current cell for the shares; since: start of the screen context for the chart. */
    Usage usage(int slot, long now, long epoch, long since) {
        Usage u = new Usage();
        for (Step s : steps[slot]) {
            if (s.at > now || s.at < since || now - s.at >= CHART_MS) continue;
            int[] second = u.seconds[59 - (int) ((now - s.at) / 1000)];
            boolean current = s.at >= epoch && now - s.at <= WINDOW_MS;
            for (int i = 0; i < 4; i++) { second[i] += s.add[i]; if (current) u.counts[i] += s.add[i]; }
            if (current) u.at = s.at;
        }
        return u;
    }
}
