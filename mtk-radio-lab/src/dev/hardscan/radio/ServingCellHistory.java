package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

final class ServingCellHistory {
    private static final int MAX_ITEMS = 12;
    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private int pendingPci = -1;
    private int pendingEarfcn = -1;
    private int rsrpRaw, rsrqRaw;
    private int signalStage;
    private Measurement measurement;
    private final Map<Integer, Measurement> signals = new TreeMap<>();
    private int pendingIndex = -1;
    private static final long STALE_AFTER_MS = 6000;
    private final Map<Integer, String> carriers = new TreeMap<>();
    private final Map<Integer, Long> lastSeenMs = new TreeMap<>();
    private int lastPci = -1;
    private int lastEarfcn = -1;
    private long startMs = -1;

    boolean accept(String key, int value, long receivedMs) {
        if (signalStage != 0 && readSignal(key, value, receivedMs)) return false;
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
                    pendingEarfcn = value;
                    signalStage = 1;
                    boolean changed = index == 0 && lastEarfcn >= 0 &&
                        (value != lastEarfcn || pci != lastPci);
                    if (changed) {
                        carriers.clear();
                        lastSeenMs.clear();
                        signals.clear();
                    }
                    Measurement previous = signals.get(index);
                    if (previous != null && (previous.pci != pci || previous.earfcn != value))
                        signals.remove(index);
                    double seconds = Math.max(0, receivedMs - startMs) / 1000.0;
                    String role = index == 0 ? "PCC" : "SCC " + index;
                    carriers.put(index, String.format(Locale.ROOT,
                        "%s   EARFCN %d · PCI %d   +%.1f с", role, value, pci, seconds));
                    lastSeenMs.put(index, receivedMs);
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

    private boolean readSignal(String key, int value, long receivedMs) {
        if (signalStage == 1 && key.equals("serv_rsrp")) {
            rsrpRaw = value;
            signalStage = 2;
            return true;
        }
        if (signalStage == 2 && key.equals("serv_rsrq")) {
            rsrqRaw = value;
            signalStage = 3;
            return true;
        }
        boolean complete = signalStage == 3 && key.equals("serv_rssnr");
        if (complete) {
            measurement = new Measurement(pendingIndex, pendingPci, pendingEarfcn,
                rsrpRaw, rsrqRaw, value, receivedMs);
            signals.put(pendingIndex, measurement);
        }
        signalStage = 0;
        pendingIndex = -1;
        pendingPci = -1;
        return complete;
    }

    Measurement takeMeasurement() {
        Measurement result = measurement;
        measurement = null;
        return result;
    }

    String carrierSummary(long nowMs) {
        java.util.StringJoiner summary = new java.util.StringJoiner("\n");
        for (Map.Entry<Integer, String> carrier : carriers.entrySet()) {
            long ageMs = Math.max(0, nowMs - lastSeenMs.get(carrier.getKey()));
            summary.add(carrier.getValue() + String.format(Locale.ROOT, " · возраст %.1f с%s",
                ageMs / 1000.0, ageMs >= STALE_AFTER_MS ? " · устарело" : ""));
            Measurement signal = signals.get(carrier.getKey());
            if (signal != null) {
                summary.add(String.format(Locale.ROOT, "  Сигнал +%.1f с · %s\n  Коды RSRP %d / RSRQ %d / SINR %d",
                    Math.max(0, signal.receivedMs - startMs) / 1000.0, signal.rsrpDisplay(),
                    signal.rsrp, signal.rsrq, signal.sinr));
            }
        }
        return summary.toString();
    }

    static final class Measurement {
        final int index, pci, earfcn, rsrp, rsrq, sinr;
        final long receivedMs;

        Measurement(int index, int pci, int earfcn, int rsrp, int rsrq, int sinr, long receivedMs) {
            this.index = index;
            this.pci = pci;
            this.earfcn = earfcn;
            this.rsrp = rsrp;
            this.rsrq = rsrq;
            this.sinr = sinr;
            this.receivedMs = receivedMs;
        }

        private boolean hasSuspectTuple() {
            return rsrp == 97 && rsrq == 34 && sinr == 47;
        }

        Integer rsrpEstimateDbm() {
            return rsrp >= 1 && rsrp <= 96 ? rsrp - 140 : null;
        }

        String rsrpQuality() {
            if (hasSuspectTuple()) return "suspect_tuple";
            return rsrpEstimateDbm() == null ? "unmapped_code" : "estimated";
        }

        private String rsrpDisplay() {
            if (hasSuspectTuple()) return "RSRP — (сомнительный набор кодов)";
            Integer estimate = rsrpEstimateDbm();
            return estimate == null ? "RSRP — (шкала кода не проверена)" : "RSRP ≈ " + estimate + " дБм";
        }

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
