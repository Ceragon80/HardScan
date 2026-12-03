package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

final class PeriodicLteIdentity {
    private static final long MAX_REPORT_BYTES = 4096;
    private static final long MAX_MATCH_BYTES = 16 * 1024 * 1024;
    private static final long MAX_MATCH_MS = 2000;
    private static final String[] FIELDS = {
        "mcc", "mnc", "tracking_area_code", "cell_id", "dl_frequency", "freq_band_indicator", "physical_cell_id"
    };

    static final class Sample {
        final ServingCellHistory.Identity primary;
        final LteCellConfiguration.NetworkIdentity network;
        final int band;

        Sample(ServingCellHistory.Identity primary, LteCellConfiguration.NetworkIdentity network, int band) {
            this.primary = primary;
            this.network = network;
            this.band = band;
        }
    }

    private static final class Pending {
        final LteCellConfiguration.NetworkIdentity network;
        final int earfcn, band, pci;
        final long offset, timeMs;

        Pending(int[] values, long offset, long timeMs) {
            network = new LteCellConfiguration.NetworkIdentity(values[0], values[1], values[2], values[3]);
            earfcn = values[4];
            band = values[5];
            pci = values[6];
            this.offset = offset;
            this.timeMs = timeMs;
        }
    }

    private final int[] values = new int[FIELDS.length];
    private int stage;
    private long startOffset;
    private Pending pending;
    private Sample latest;

    void reset() {
        resetParser();
        latest = null;
    }

    void resetParser() {
        stage = 0;
        pending = null;
    }

    void accept(String key, int value, long offset, long timeMs) {
        if (offset - startOffset > MAX_REPORT_BYTES || !key.equals(FIELDS[stage])) stage = 0;
        if (!key.equals(FIELDS[stage])) return;
        if (stage == 0) startOffset = offset;
        values[stage++] = value;
        if (stage != FIELDS.length) return;
        stage = 0;
        if (values[0] <= 0 || values[0] > 999 || values[1] < 0 || values[1] > 999 ||
            values[2] < 0 || values[2] > 65535 || values[3] < 0 || values[3] >= 0x0fffffff ||
            values[4] < 0 || values[4] >= 262144 || values[5] <= 0 || values[5] == Integer.MAX_VALUE ||
            values[6] < 0 || values[6] > 503) return;
        pending = new Pending(values, offset, timeMs);
    }

    void observePrimary(ServingCellHistory.Identity primary, long offset, long timeMs,
                        int part, boolean live, Writer output) throws IOException {
        if (pending == null || primary == null) return;
        if (offset - pending.offset > MAX_MATCH_BYTES || timeMs - pending.timeMs > MAX_MATCH_MS) {
            pending = null;
            return;
        }
        if (pending.earfcn != primary.earfcn || pending.pci != primary.pci) return;
        latest = new Sample(primary, pending.network, pending.band);
        output.write((live ? "{\"source\":\"mtk.live.lte_serving_identity\",\"timeMs\":" + timeMs :
            "{\"source\":\"nsg.dmf.lte_serving_identity\"") +
            ",\"part\":" + part + ",\"byteOffset\":" + pending.offset + ",\"primaryByteOffset\":" + offset +
            ",\"band\":" + latest.band + ",\"earfcn\":" + primary.earfcn + ",\"pci\":" + primary.pci +
            ",\"networkIdentity\":" + latest.network.json() + "}\n");
        pending = null;
    }

    Sample forPrimary(ServingCellHistory.Identity primary) {
        return latest != null && latest.primary == primary ? latest : null;
    }
}
