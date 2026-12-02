package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

final class ServingCellHistory {
    private static final int MAX_ITEMS = 12;
    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private int pendingPci = -1;
    private int pendingIndex = -1;
    private final Map<Integer, String> carriers = new TreeMap<>();
    private int lastPci = -1;
    private int lastEarfcn = -1;
    private long startMs = -1;

    boolean accept(String key, int value, long receivedMs) {
        if (startMs < 0) startMs = receivedMs;
        switch (key) {
            case "servindex":
                pendingIndex = value >= 0 && value <= 31 ? value : -1;
                pendingPci = -1;
                return false;
            case "physical_cell_id":
                if (pendingIndex >= 0 && pendingPci < 0 && value >= 0 && value <= 503) {
                    pendingPci = value;
                    return false;
                }
                break;
            case "serv_earfcn":
                if (pendingIndex >= 0 && pendingPci >= 0 && value >= 0 && value <= 262143) {
                    int index = pendingIndex;
                    int pci = pendingPci;
                    pendingIndex = -1;
                    pendingPci = -1;
                    boolean changed = index == 0 && lastEarfcn >= 0 &&
                        (value != lastEarfcn || pci != lastPci);
                    if (changed) carriers.clear();
                    double seconds = Math.max(0, receivedMs - startMs) / 1000.0;
                    String role = index == 0 ? "PCC" : "SCC " + index;
                    carriers.put(index, String.format(Locale.ROOT,
                        "%s   EARFCN %d · PCI %d   +%.1f с", role, value, pci, seconds));
                    if (index == 0) remember(value, pci, receivedMs);
                    return changed;
                }
                break;
            default:
                break;
        }
        pendingIndex = -1;
        pendingPci = -1;
        return false;
    }

    String carrierSummary() {
        return String.join("\n", carriers.values());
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
