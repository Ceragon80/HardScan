package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;

final class DataCellHistory {
    private static final int MAX_ROWS = 12;
    private Integer lastEci;
    private final ArrayDeque<String> rows = new ArrayDeque<>();
    private String lastCell = "";
    private long sessionStartMs = -1;

    DataCellHistory() {
    }

    void start(long j) {
        if (this.sessionStartMs < 0) {
            this.sessionStartMs = j;
        }
    }

    void observe(long j, int i, int i2, int i3, int i4, Integer num) {
        start(j);
        String str = i2 + ":" + i + ":" + i3 + ":" + i4;
        if (str.equals(this.lastCell) && (this.lastEci == null || num == null || num.equals(this.lastEci))) {
            if (num != null) {
                this.lastEci = num;
            }
        } else {
            this.lastCell = str;
            this.lastEci = num;
            if (this.rows.size() == MAX_ROWS) {
                this.rows.removeFirst();
            }
            this.rows.addLast(String.format(Locale.ROOT, "+%.1f с   SIM %d · EARFCN %d · PCI %d", Double.valueOf((j - this.sessionStartMs) / 1000.0d), Integer.valueOf(i2 + 1), Integer.valueOf(i3), Integer.valueOf(i4)));
        }
    }

    String display() {
        return String.join("\n", this.rows);
    }
}
