package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

final class LteCarrierMcsContext {
    private static final int MAX_MARKERS = 32;
    private static final long FIRST_MARKER_BYTES = 256;
    private static final long GROUP_BYTES = 1024;
    private static final long QUALITY_BYTES = 8192;
    private static final int MAX_QUALITY_MARKERS = 32;

    private enum Next { IDLE, END_TIME, RNTI, INDEX, QUALITY }

    private static final class Marker {
        final int carrierIndex, rntiType;
        final long byteOffset;
        final ServingCellHistory.Identity observed;

        Marker(int carrierIndex, int rntiType, long byteOffset, ServingCellHistory.Identity observed) {
            this.carrierIndex = carrierIndex;
            this.rntiType = rntiType;
            this.byteOffset = byteOffset;
            this.observed = observed;
        }
    }

    private static final class QualityMarker {
        final String key;
        final int raw;
        final long offset;
        final Integer adjacentJ;

        QualityMarker(String key, int raw, long offset, Integer adjacentJ) {
            this.key = key;
            this.raw = raw;
            this.offset = offset;
            this.adjacentJ = adjacentJ;
        }
    }

    private final Writer output;
    private final List<Marker> markers = new ArrayList<>();
    private final List<QualityMarker> qualityMarkers = new ArrayList<>();
    private Next next = Next.IDLE;
    private long firstOffset, receivedMs, receivedElapsedMs;
    private long previousJOffset = -1;
    private int previousJ;
    private int mcs, endTime, rnti, part;
    private boolean live;
    long exported;

    LteCarrierMcsContext(Writer output) {
        this.output = output;
    }

    void accept(String key, int value, long offset, long timeMs, long elapsedMs, int part, boolean live,
                ServingCellHistory history) throws IOException {
        if (next != Next.IDLE && next != Next.QUALITY &&
            offset - firstOffset <= (markers.isEmpty() ? FIRST_MARKER_BYTES : GROUP_BYTES)) {
            if (next == Next.END_TIME && key.equals("end_time_decoding")) {
                endTime = value;
                next = Next.RNTI;
                return;
            }
            if (next == Next.RNTI && key.equals("rnti_type")) {
                rnti = value;
                next = Next.INDEX;
                return;
            }
            if (next == Next.INDEX && key.equals("carrier_index") && value >= 0 && value < MAX_MARKERS) {
                markers.add(new Marker(value, rnti, offset, live ? history.carrierIdentity(value, timeMs) : null));
                if (markers.size() == MAX_MARKERS) boundary();
                else next = Next.RNTI;
                return;
            }
        }
        if (!markers.isEmpty() && offset - firstOffset <= QUALITY_BYTES &&
            !key.equals("mcs") && !key.equals("temp_total_dl_mcs") && !key.equals("lte_dl_mcs") &&
            !key.equals("servindex") && !key.equals("carrier_index") && !key.equals("end_time_decoding")) {
            next = Next.QUALITY;
            if (key.equals("crc_result") || key.equals("fail_cnt")) {
                Integer adjacentJ = key.equals("crc_result") && previousJOffset == offset ? previousJ : null;
                qualityMarkers.add(new QualityMarker(key, value, offset, adjacentJ));
                if (qualityMarkers.size() == MAX_QUALITY_MARKERS) boundary();
            }
            previousJOffset = key.equals("j") ? offset : -1;
            previousJ = value;
            return;
        }
        boundary();
        if (key.equals("lte_dl_mcs")) {
            mcs = value;
            firstOffset = offset;
            receivedMs = timeMs;
            receivedElapsedMs = elapsedMs;
            this.part = part;
            this.live = live;
            next = Next.END_TIME;
        }
    }

    void boundary() throws IOException {
        next = Next.IDLE;
        previousJOffset = -1;
        if (markers.isEmpty()) return;
        StringBuilder row = new StringBuilder(live
            ? "{\"source\":\"mtk.live.lte_dl_mcs_context\",\"timeMs\":" + receivedMs + ",\"receivedElapsedMs\":" + receivedElapsedMs
            : "{\"source\":\"nsg.dmf.lte_dl_mcs_context\"");
        row.append(",\"part\":").append(part).append(",\"byteOffset\":").append(firstOffset)
            .append(",\"lteDlMcsRaw\":").append(mcs).append(",\"endTimeDecodingRaw\":").append(endTime)
            .append(",\"followingCarrierMarkers\":[");
        for (int index = 0; index < markers.size(); index++) {
            Marker marker = markers.get(index);
            if (index > 0) row.append(',');
            row.append("{\"carrierIndex\":").append(marker.carrierIndex).append(",\"rntiTypeRaw\":")
                .append(marker.rntiType).append(",\"byteOffset\":").append(marker.byteOffset);
            if (marker.observed != null)
                row.append(",\"observedEarfcn\":").append(marker.observed.earfcn)
                    .append(",\"observedPci\":").append(marker.observed.pci);
            row.append('}');
        }
        row.append("],\"followingQualityMarkers\":[");
        for (int index = 0; index < qualityMarkers.size(); index++) {
            QualityMarker marker = qualityMarkers.get(index);
            if (index > 0) row.append(',');
            row.append("{\"field\":\"").append(marker.key).append("\",\"rawValue\":")
                .append(marker.raw).append(",\"byteOffset\":").append(marker.offset);
            if (marker.adjacentJ != null) row.append(",\"adjacentJRaw\":").append(marker.adjacentJ);
            row.append('}');
        }
        output.write(row.append("]}\n").toString());
        exported++;
        markers.clear();
        qualityMarkers.clear();
    }
}
