package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

final class LteCellConfiguration {
    private static final long CONFIG_RECORD_BYTES = 4096;
    private static final long PRIMARY_MATCH_BYTES = 16 * 1024 * 1024;
    private static final long PRIMARY_MATCH_MS = 2000;

    private int stage, band, earfcn, dlCode;
    private long startOffset;
    private Pending pending;
    private Sample latest;

    private static final class Pending {
        final int band, earfcn, dlCode, ulCode;
        final long offset, timeMs;
        boolean dlVerified;
        Integer ulEarfcn;

        Pending(int band, int earfcn, int dlCode, int ulCode, long offset, long timeMs) {
            this.band = band;
            this.earfcn = earfcn;
            this.dlCode = dlCode;
            this.ulCode = ulCode;
            this.offset = offset;
            this.timeMs = timeMs;
        }
    }

    static final class Sample {
        final ServingCellHistory.Identity primary;
        final int band, dlCode, ulCode;
        final Integer ulEarfcn;

        Sample(ServingCellHistory.Identity primary, Pending config) {
            this.primary = primary;
            band = config.band;
            dlCode = config.dlCode;
            ulCode = config.ulCode;
            ulEarfcn = config.ulEarfcn;
        }
    }

    void reset() {
        stage = 0;
        pending = null;
        latest = null;
    }

    void accept(String key, int value, long offset, long timeMs) {
        if (stage != 0 && offset - startOffset > CONFIG_RECORD_BYTES) stage = 0;
        switch (key) {
            case "freq_band_indicator":
                band = value;
                startOffset = offset;
                stage = value > 0 ? 1 : 0;
                break;
            case "serv_earfcn":
                if (stage == 1) {
                    earfcn = value;
                    stage = value >= 0 ? 2 : 0;
                }
                break;
            case "dl_bandwidth":
                stage = stage == 2 ? 3 : 0;
                dlCode = value;
                break;
            case "ul_bandwidth":
                if (stage == 3) pending = new Pending(band, earfcn, dlCode, value, offset, timeMs);
                stage = 0;
                break;
            case "dl_frequency":
                if (pending != null && offset - pending.offset <= CONFIG_RECORD_BYTES)
                    pending.dlVerified = value == pending.earfcn;
                break;
            case "ul_frequency":
                if (pending != null && pending.dlVerified && offset - pending.offset <= CONFIG_RECORD_BYTES &&
                    value >= 0) pending.ulEarfcn = value;
                break;
        }
    }

    void observePrimary(ServingCellHistory.Identity primary, long offset, long timeMs, int part,
                        boolean live, Writer output) throws IOException {
        if (pending == null) return;
        if (offset - pending.offset > PRIMARY_MATCH_BYTES || timeMs - pending.timeMs > PRIMARY_MATCH_MS) {
            pending = null;
            return;
        }
        if (primary == null || primary.earfcn != pending.earfcn) return;
        latest = new Sample(primary, pending);
        output.write((live ? "{\"source\":\"mtk.live.lte_cell_configuration\",\"timeMs\":" + timeMs :
            "{\"source\":\"nsg.dmf.lte_cell_configuration\"") +
            ",\"part\":" + part + ",\"byteOffset\":" + pending.offset + ",\"primaryByteOffset\":" + offset +
            ",\"band\":" + latest.band + ",\"earfcn\":" + primary.earfcn + ",\"pci\":" + primary.pci +
            ",\"dlBandwidthCode\":" + latest.dlCode + ",\"ulBandwidthCode\":" + latest.ulCode +
            ",\"ulEarfcn\":" + latest.ulEarfcn + "}\n");
        pending = null;
    }

    Sample forPrimary(ServingCellHistory.Identity primary) {
        return latest != null && latest.primary == primary ? latest : null;
    }
}
