package dev.hardscan.radio;

import dev.hardscan.radio.ServingCellHistory;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

final class LteCarrierMcsContext {
    private static final long FIRST_MARKER_BYTES = 256;
    private static final long GROUP_BYTES = 1024;
    private static final int MAX_MARKERS = 32;
    private static final int MAX_QUALITY_MARKERS = 32;
    private static final long QUALITY_BYTES = 8192;
    private int endTime;
    long exported;
    private long firstOffset;
    private boolean live;
    private int mcs;
    private final Writer output;
    private int part;
    private int previousJ;
    private long receivedElapsedMs;
    private long receivedMs;
    private int rnti;
    private final List<Marker> markers = new ArrayList();
    private final List<QualityMarker> qualityMarkers = new ArrayList();
    private Next next = Next.IDLE;
    private long previousJOffset = -1;

    private enum Next {
        IDLE,
        END_TIME,
        RNTI,
        INDEX,
        QUALITY
    }

    private static final class Marker {
        final long byteOffset;
        final int carrierIndex;
        final ServingCellHistory.Identity observed;
        final int rntiType;

        Marker(int i, int i2, long j, ServingCellHistory.Identity identity) {
            this.carrierIndex = i;
            this.rntiType = i2;
            this.byteOffset = j;
            this.observed = identity;
        }
    }

    private static final class QualityMarker {
        final Integer adjacentJ;
        final String key;
        final long offset;
        final int raw;

        QualityMarker(String str, int i, long j, Integer num) {
            this.key = str;
            this.raw = i;
            this.offset = j;
            this.adjacentJ = num;
        }
    }

    LteCarrierMcsContext(Writer writer) {
        this.output = writer;
    }

    void accept(String str, int i, long j, long j2, long j3, int i2, boolean z, ServingCellHistory servingCellHistory) throws IOException {
        long j4 = j;
        if (this.next != Next.IDLE && this.next != Next.QUALITY) {
            if (j4 - this.firstOffset <= (this.markers.isEmpty() ? FIRST_MARKER_BYTES : GROUP_BYTES)) {
                if (this.next == Next.END_TIME && str.equals("end_time_decoding")) {
                    this.endTime = i;
                    this.next = Next.RNTI;
                    return;
                }
                if (this.next == Next.RNTI && str.equals("rnti_type")) {
                    this.rnti = i;
                    this.next = Next.INDEX;
                    return;
                } else if (this.next == Next.INDEX && str.equals("carrier_index") && i >= 0 && i < 32) {
                    this.markers.add(new Marker(i, this.rnti, j, z ? servingCellHistory.carrierIdentity(i, j2) : null));
                    if (this.markers.size() == 32) {
                        finish("carrier_marker_limit", str, j4);
                        return;
                    } else {
                        this.next = Next.RNTI;
                        return;
                    }
                }
            }
        }
        if (!this.markers.isEmpty() && j4 - this.firstOffset <= QUALITY_BYTES && !str.equals("mcs") && !str.equals("temp_total_dl_mcs") && !str.equals("lte_dl_mcs") && !str.equals("servindex") && !str.equals("carrier_index") && !str.equals("end_time_decoding")) {
            this.next = Next.QUALITY;
            if (str.equals("crc_result") || str.equals("fail_cnt")) {
                this.qualityMarkers.add(new QualityMarker(str, i, j, (str.equals("crc_result") && this.previousJOffset == j4) ? Integer.valueOf(this.previousJ) : null));
                if (this.qualityMarkers.size() == 32) {
                    finish("quality_marker_limit", str, j4);
                    return;
                }
            }
            if (!str.equals("j")) {
                j4 = -1;
            }
            this.previousJOffset = j4;
            this.previousJ = i;
            return;
        }
        finish(j4 - this.firstOffset > QUALITY_BYTES ? "quality_byte_limit" : "field_boundary", str, j4);
        if (str.equals("lte_dl_mcs")) {
            this.mcs = i;
            this.firstOffset = j4;
            this.receivedMs = j2;
            this.receivedElapsedMs = j3;
            this.part = i2;
            this.live = z;
            this.next = Next.END_TIME;
        }
    }

    void boundary() throws IOException {
        finish("trace_boundary", null, -1L);
    }

    private void finish(String str, String str2, long j) throws IOException {
        String str3;
        this.next = Next.IDLE;
        this.previousJOffset = -1L;
        if (this.markers.isEmpty()) {
            return;
        }
        if (this.live) {
            str3 = "{\"source\":\"mtk.live.lte_dl_mcs_context\",\"timeMs\":" + this.receivedMs + ",\"receivedElapsedMs\":" + this.receivedElapsedMs;
        } else {
            str3 = "{\"source\":\"nsg.dmf.lte_dl_mcs_context\"";
        }
        StringBuilder sb = new StringBuilder(str3);
        sb.append(",\"part\":").append(this.part).append(",\"byteOffset\":").append(this.firstOffset).append(",\"lteDlMcsRaw\":").append(this.mcs).append(",\"endTimeDecodingRaw\":").append(this.endTime).append(",\"endReason\":\"").append(str).append('\"');
        if (str2 != null) {
            sb.append(",\"endField\":\"").append(str2).append("\",\"endByteOffset\":").append(j);
        }
        sb.append(",\"followingCarrierMarkers\":[");
        for (int i = 0; i < this.markers.size(); i++) {
            Marker marker = this.markers.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"carrierIndex\":").append(marker.carrierIndex).append(",\"rntiTypeRaw\":").append(marker.rntiType).append(",\"byteOffset\":").append(marker.byteOffset);
            if (marker.observed != null) {
                sb.append(",\"observedEarfcn\":").append(marker.observed.earfcn).append(",\"observedPci\":").append(marker.observed.pci);
            }
            sb.append('}');
        }
        sb.append("],\"followingQualityMarkers\":[");
        for (int i2 = 0; i2 < this.qualityMarkers.size(); i2++) {
            QualityMarker qualityMarker = this.qualityMarkers.get(i2);
            if (i2 > 0) {
                sb.append(',');
            }
            sb.append("{\"field\":\"").append(qualityMarker.key).append("\",\"rawValue\":").append(qualityMarker.raw).append(",\"byteOffset\":").append(qualityMarker.offset);
            if (qualityMarker.adjacentJ != null) {
                sb.append(",\"adjacentJRaw\":").append(qualityMarker.adjacentJ);
            }
            sb.append('}');
        }
        this.output.write(sb.append("]}\n").toString());
        this.exported++;
        this.markers.clear();
        this.qualityMarkers.clear();
    }
}
