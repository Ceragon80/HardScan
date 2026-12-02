package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;

final class ServingCellHistory {
    private static final int MAX_ITEMS = 12;
    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private int pendingPci = -1;
    private boolean primary;
    private int lastPci = -1;
    private int lastEarfcn = -1;
    private long startMs = -1;

    void accept(String key, int value, long receivedMs) {
        if (startMs < 0) startMs = receivedMs;
        // Only use the observed three adjacent fields for the primary carrier.
        switch (key) {
            case "servindex":
                primary = value == 0;
                pendingPci = -1;
                return;
            case "physical_cell_id":
                if (primary && pendingPci < 0 && value >= 0 && value <= 503) {
                    pendingPci = value;
                    return;
                }
                break;
            case "serv_earfcn":
                if (primary && pendingPci >= 0 && value >= 0 && value <= 262143) {
                    remember(value, pendingPci, receivedMs);
                }
                break;
            default:
                break;
        }
        primary = false;
        pendingPci = -1;
    }

    private void remember(int earfcn, int pci, long receivedMs) {
        if (earfcn == lastEarfcn && pci == lastPci) return;
        lastEarfcn = earfcn;
        lastPci = pci;
        if (entries.size() >= MAX_ITEMS) entries.removeFirst();
        double seconds = Math.max(0, receivedMs - startMs) / 1000.0;
        entries.addLast(String.format(Locale.ROOT, "+%.1f с   EARFCN %d · PCI %d", seconds, earfcn, pci));
    }

    String display() {
        return String.join("\n", entries);
    }
}
