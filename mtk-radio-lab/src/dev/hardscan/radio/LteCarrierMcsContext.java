package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

final class LteCarrierMcsContext {
    private static final int MAX_MARKERS = 32;
    private static final long FIRST_MARKER_BYTES = 256;
    private static final long GROUP_BYTES = 1024;

    private enum Next { IDLE, END_TIME, RNTI, INDEX }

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

    private final Writer output;
    private final List<Marker> markers = new ArrayList<>();
    private Next next = Next.IDLE;
    private long firstOffset, receivedMs, receivedElapsedMs;
    private int mcs, endTime, rnti, part;
    private boolean live;
    long exported;

    LteCarrierMcsContext(Writer output) {
        this.output = output;
    }

    void accept(String key, int value, long offset, long timeMs, long elapsedMs, int part, boolean live,
                ServingCellHistory history) throws IOException {
        if (next != Next.IDLE && offset - firstOffset <= (markers.isEmpty() ? FIRST_MARKER_BYTES : GROUP_BYTES)) {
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
        output.write(row.append("]}\n").toString());
        exported++;
        markers.clear();
    }
}
