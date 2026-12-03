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
        boolean dlVerified, supplementClosed;
        Integer ulEarfcn;
        NetworkIdentity network;
        private int networkStage, tac, eci, mcc;

        Pending(int band, int earfcn, int dlCode, int ulCode, long offset, long timeMs) {
            this.band = band;
            this.earfcn = earfcn;
            this.dlCode = dlCode;
            this.ulCode = ulCode;
            this.offset = offset;
            this.timeMs = timeMs;
        }

        void acceptSupplement(String key, int value) {
            if (supplementClosed) return;
            switch (key) {
                case "freq_band_indicator":
                    supplementClosed = true;
                    break;
                case "tracking_area_code":
                    if (network == null) {
                        tac = value;
                        networkStage = value >= 0 && value <= 65535 ? 1 : 0;
                    }
                    break;
                case "dl_frequency":
                    dlVerified = value == earfcn;
                    networkStage = dlVerified && networkStage == 1 ? 2 : 0;
                    break;
                case "ul_frequency":
                    if (dlVerified && value >= 0) ulEarfcn = value;
                    break;
                case "cell_id":
                    eci = value;
                    networkStage = networkStage == 2 && value >= 0 && value <= 0x0fffffff ? 3 : 0;
                    break;
                case "mcc":
                    mcc = value;
                    networkStage = networkStage == 3 && value > 0 && value <= 999 ? 4 : 0;
                    break;
                case "mnc":
                    if (networkStage == 4 && value >= 0 && value <= 999)
                        network = new NetworkIdentity(mcc, value, tac, eci);
                    networkStage = 0;
                    break;
            }
        }
    }

    static final class NetworkIdentity {
        final int mcc, mnc, tac, eci;

        NetworkIdentity(int mcc, int mnc, int tac, int eci) {
            this.mcc = mcc;
            this.mnc = mnc;
            this.tac = tac;
            this.eci = eci;
        }

        boolean sameCell(NetworkIdentity other) {
            return mcc == other.mcc && mnc == other.mnc && eci == other.eci;
        }

        String json() {
            return "{\"mcc\":" + mcc + ",\"mnc\":" + mnc +
                ",\"tac\":" + tac + ",\"eci\":" + eci + "}";
        }
    }

    static final class Sample {
        final ServingCellHistory.Identity primary;
        final int band, dlCode, ulCode;
        final Integer ulEarfcn;
        final NetworkIdentity network;

        Sample(ServingCellHistory.Identity primary, Pending config) {
            this.primary = primary;
            band = config.band;
            dlCode = config.dlCode;
            ulCode = config.ulCode;
            ulEarfcn = config.ulEarfcn;
            network = config.network;
        }
    }

    void reset() {
        stage = 0;
        pending = null;
        latest = null;
    }

    void accept(String key, int value, long offset, long timeMs) {
        if (stage != 0 && offset - startOffset > CONFIG_RECORD_BYTES) stage = 0;
        if (pending != null && offset - pending.offset <= CONFIG_RECORD_BYTES)
            pending.acceptSupplement(key,value);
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
            ",\"ulEarfcn\":" + latest.ulEarfcn + ",\"networkIdentity\":" +
            (latest.network == null ? "null" : latest.network.json()) + "}\n");
        pending = null;
    }

    Sample forPrimary(ServingCellHistory.Identity primary) {
        return latest != null && latest.primary == primary ? latest : null;
    }
}
