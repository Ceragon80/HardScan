package dev.hardscan.radio;

import dev.hardscan.radio.ServingCellHistory;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

final class LteCarrierMcsDisplay {
    private static final long MAX_AGE_MS = 5000;
    private static final long MAX_FIRST_MARKER_BYTES = 256;
    private ServingCellHistory.Identity candidate;
    private int mcs;
    private int reportCount;
    private long reportElapsedMs;
    private long reportOffset;
    private long rntiOffset;
    private final Map<Integer, Sample> latest = new TreeMap();
    private Next next = Next.IDLE;
    private int candidateIndex = -1;

    private enum Next {
        IDLE,
        END_TIME,
        RNTI,
        INDEX
    }

    LteCarrierMcsDisplay() {
    }

    void accept(String str, int i, long j, long j2, long j3, boolean z, ServingCellHistory servingCellHistory) {
        if (str.equals("lte_dl_mcs")) {
            this.reportCount++;
            this.next = (this.reportCount == 1 && z) ? Next.END_TIME : Next.IDLE;
            this.mcs = i;
            this.reportOffset = j;
            this.reportElapsedMs = j3;
            return;
        }
        if (this.next != Next.IDLE) {
            if (j - this.reportOffset > MAX_FIRST_MARKER_BYTES) {
                this.next = Next.IDLE;
                return;
            }
            if (this.next == Next.END_TIME && str.equals("end_time_decoding")) {
                this.next = Next.RNTI;
                return;
            }
            if (this.next == Next.RNTI && str.equals("rnti_type")) {
                this.rntiOffset = j;
                this.next = Next.INDEX;
                return;
            }
            if (this.next == Next.INDEX && str.equals("carrier_index") && j == this.rntiOffset) {
                this.candidateIndex = i;
                this.candidate = servingCellHistory.carrierIdentity(i, j2);
            }
            this.next = Next.IDLE;
        }
    }

    void interruptPrefix() {
        this.next = Next.IDLE;
    }

    void finish(int i, ServingCellHistory servingCellHistory, long j) {
        if (this.reportCount == 1 && this.candidate != null && i == this.candidateIndex && servingCellHistory.carrierIdentity(i, j) == this.candidate) {
            this.latest.put(Integer.valueOf(i), new Sample(this.candidate, this.mcs, this.reportElapsedMs));
        }
        this.next = Next.IDLE;
        this.reportCount = 0;
        this.candidate = null;
        this.candidateIndex = -1;
    }

    String display(ServingCellHistory servingCellHistory, long j, long j2) {
        StringJoiner stringJoiner = new StringJoiner("\n", "\n\nMCS DL · по контексту отчёта\n", "");
        stringJoiner.setEmptyValue("");
        for (Map.Entry<Integer, Sample> entry : this.latest.entrySet()) {
            int iIntValue = entry.getKey().intValue();
            Sample value = entry.getValue();
            if (j2 - value.elapsedMs < MAX_AGE_MS && servingCellHistory.carrierIdentity(iIntValue, j) == value.identity) {
                stringJoiner.add((iIntValue == 0 ? "PCC" : "SCC " + iIntValue) + " · EARFCN " + value.identity.earfcn + " · PCI " + value.identity.pci + "   " + value.mcs);
            }
        }
        return stringJoiner.toString();
    }

    private static final class Sample {
        final long elapsedMs;
        final ServingCellHistory.Identity identity;
        final int mcs;

        Sample(ServingCellHistory.Identity identity, int i, long j) {
            this.identity = identity;
            this.mcs = i;
            this.elapsedMs = j;
        }
    }
}
