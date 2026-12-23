package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * LTE physical layer traces of the MTK DSP stream (block stream 0x96).
 *
 * Records: u8 sequence/type (low 3 bits 1), u8 flags(2) | length(6), payload; 0x07 bytes pad.
 * Payload: u16 L1 trace id (MDDB "l1module"), arguments at fixed offsets.
 * 94 % of the records of a field capture matched the MDDB table by id and length.
 * Ids and layouts below are those of MOLY.NR17.R1.TC8.PR1.SP.V3.P34; a record is used only when
 * its length equals the table length, so other firmware falls back to "no data".
 * Byte 0 of each decoded trace holds the SIM index (bits 0-1, equal to the SIM slot) and the carrier (bits 2-4/2-7).
 */
final class LteL1Stream {
    static final int UL_GRANT = 0x19f8, UL_GRANT_TDD = 0x19f7;
    static final int RX_INFO = 0x1c0e, CRC_FAIL = 0x1c1d, OS_RSRP = 0xb041, TB_INFO = 0xb304, SNR_BLER = 0xb311;
    private static final int[][] LENGTHS = {{RX_INFO, 14}, {CRC_FAIL, 17}, {OS_RSRP, 9}, {TB_INFO, 20}, {SNR_BLER, 10}};

    // P34 EL1 EM PWR INFO: signed dBm, signed 16-bit SIM. No proven cell identity.
    static final class Tx {
        final int pusch, pucch;
        final long at, puschAt, pucchAt;
        Tx(int pusch, int pucch, long at, Tx old) {
            this.at=at;
            this.pusch=valid(pusch)==RadioState.NONE && old!=null ? old.pusch : valid(pusch);
            this.pucch=valid(pucch)==RadioState.NONE && old!=null ? old.pucch : valid(pucch);
            puschAt=valid(pusch)==RadioState.NONE && old!=null ? old.puschAt : at;
            pucchAt=valid(pucch)==RadioState.NONE && old!=null ? old.pucchAt : at;
        }
        private static int valid(int v) { return v > -50 && v <= 26 ? v : RadioState.NONE; }
        boolean fresh(long now) { return now >= at && now - at <= 3000; }
    }
    final Tx[] tx = new Tx[2];
    private final StringBuilder pendingTx = new StringBuilder();
    final LteModulation[] modulation = {new LteModulation(1, pendingTx), new LteModulation(2, pendingTx)};

    void flushTx(Writer out, boolean live) throws IOException {
        if (pendingTx.length() == 0) return;
        out.write(pendingTx.toString().replace("%SRC%", live ? "mtk.live" : "nsg")
            .replace("%TIME%", live ? "elapsedMs" : "byteOffset"));
        pendingTx.setLength(0);
    }
    /**
     * Downlink cyclic prefix of a carrier, by its frequency in 100 kHz: 0 normal, 1 extended. From 0x1e9d, the receiver's
     * set-up, whose dictionary text is "freq, band, cp_type (NCP/ECP), frame_type"; 3 stands there before the cell search ends.
     */
    private final Map<Long, Integer> prefix = new java.util.concurrent.ConcurrentHashMap<>();
    int prefix(double mhz) { Integer v = Double.isNaN(mhz) ? null : prefix.get(Math.round(mhz * 10)); return v == null ? RadioState.NONE : v; }
    private boolean normalHead;
    private int state, need, fill; // 0 head, 1 length, 2 body
    private final byte[] p = new byte[64];
    long records, decoded;

    static final class Carrier {
        final int sim, cc;
        int cqi = Integer.MIN_VALUE, ri, riMax, mcs = -1, snr = Integer.MIN_VALUE, blerX100 = -1;
        long cqiSum, cqiN, snrSum, snrN;
        int[] rsrp;
        int tbs1, tbs2;
        long tput1, tput2, maxTb;
        long crcOne, crcMedium, crcLong, crcConsecutive;
        boolean crcSeen, tbSeen;
        long lastMs, mcsMs, displayMs;
        int displayMcs=-1;
        boolean mcsPending;

        boolean freshMcs(long now) {
            return mcs >= 0 && now >= mcsMs && now - mcsMs <= 5000;
        }

        Carrier(int sim, int cc) {
            this.sim = sim;
            this.cc = cc;
        }
    }

    private final Map<Integer, Carrier> carriers = new TreeMap<>();

    /** Last PDSCH MCS of a carrier while fresh (5 s), else -1. */
    synchronized Carrier lastMcs(int sim,int cc) {
        Carrier k=carriers.get(sim*16+cc);
        return k!=null && k.displayMcs>=0 ? k : null;
    }
    synchronized Carrier mcsReport(int sim, int cc, long nowMs) {
        Carrier k = carriers.get(sim * 16 + cc);
        return k != null && k.freshMcs(nowMs) ? k : null;
    }
    private long nextWrite = Long.MIN_VALUE;

    void accept(int c, long nowMs) {
        if (state == 0) {
            if (c == 7) return;
            if ((c & 7) == 0) return; // not a record head, wait
            normalHead = (c & 7) == 1;
            state = 1;
            return;
        }
        if (state == 1) {
            need = c & 0x3f;
            fill = 0;
            state = need == 0 ? 0 : 2;
            if (need == 0) records++;
            return;
        }
        p[fill++] = (byte) c;
        if (fill == need) {
            state = 0;
            records++;
            record(nowMs);
        }
    }

    private void record(long nowMs) {
        if (need < 3) return;
        int id = (int) u(0, 2);
        if (id == 0x16cd && normalHead && need == 10) {
            int slot = s16(8);
            if (slot == 0 || slot == 1) {
                int pusch = Tx.valid(p[3]), pucch = Tx.valid(p[4]);
                tx[slot] = new Tx(p[3], p[4], nowMs, tx[slot]);
                if (pusch != RadioState.NONE || pucch != RadioState.NONE) {
                    pendingTx.append("{\"source\":\"%SRC%.lte_tx_power\",\"sim\":").append(slot + 1)
                        .append(",\"%TIME%\":").append(nowMs).append(",\"dspTraceId\":").append(id);
                    if (pusch != RadioState.NONE) pendingTx.append(",\"puschDbm\":").append(pusch);
                    if (pucch != RadioState.NONE) pendingTx.append(",\"pucchDbm\":").append(pucch);
                    pendingTx.append("}\n");
                }
            }
            return;
        }
        if (id == 0x1e9d && normalHead && need == 57) {
            int band = p[7] & 255, cp = p[8] & 255, frame = p[9] & 255;
            // The frame structure must be the one of the band: this also guards against another firmware's layout.
            if (cp <= 1 && frame == (band >= 33 && band <= 53 ? 1 : 0)) prefix.put(u(3, 4), cp);
            return;
        }
        if ((id == UL_GRANT && need == 10 || id == UL_GRANT_TDD && need == 11) && normalHead) {
            // SIM as 1 and 2, carrier as 2 and 3: blocks and RB per second equal both uplinks of EM 16735.
            // TDD (B38) has a record of its own with one more byte at the end: 108 of 108 sizes fit their MCS and RB.
            // Byte 3 is set with MCS 29 on a few RB: no block of data, only channel reports are asked for.
            int cc = (p[4] & 7) - 2;
            if ((p[2] == 1 || p[2] == 2) && p[3] == 0 && (cc == 0 || cc == 1)) modulation[p[2] - 1].add(true, cc, p[7] & 255, 8 * (int) u(5, 2), p[9] & 255, nowMs);
            return;
        }
        int expected = -1;
        for (int[] l : LENGTHS) if (l[0] == id) expected = l[1];
        if (expected < 0 || need - 2 != expected) return;
        int b0 = p[2] & 255;
        int sim = b0 & 3, cc = (b0 >> 2) & 7;
        Carrier k = carrier(sim, cc);
        switch (id) {
            case RX_INFO: {
                cc = (b0 >> 2) & 0x3f;
                if (cc > 7) return;
                k = carrier(sim, cc);
                boolean pdsch = (p[3] & 2) != 0;
                k.cqi = p[5];
                k.cqiSum += k.cqi;
                k.cqiN++;
                k.ri = p[6] & 255;
                k.riMax = p[7] & 255;
                if (normalHead && sim < 2) modulation[sim].rank(cc, k.ri, nowMs);
                if (pdsch) {
                    k.mcs = p[8] & 255;
                    if (k.mcs > 31) k.mcs = -1;
                    k.mcsMs = nowMs;
                    k.mcsPending = k.mcs >= 0;
                    if(k.mcsPending){ k.displayMs=nowMs; k.displayMcs=k.mcs; }
                    k.maxTb = u(9, 4);
                    if (normalHead && sim < 2) modulation[sim].add(false, cc, p[8] & 255, (int) Math.min(k.maxTb, 1 << 20), 0, nowMs);
                }
                break;
            }
            case CRC_FAIL:
                cc = (b0 >> 2) & 0x3f;
                if (cc > 7) return;
                k = carrier(sim, cc);
                k.crcOne = u(3, 4);
                k.crcMedium = u(7, 4);
                k.crcLong = u(11, 4);
                k.crcConsecutive = u(15, 4);
                k.crcSeen = true;
                break;
            case OS_RSRP:
                k.rsrp = new int[]{s16(3), s16(5), s16(7), s16(9)};
                break;
            case TB_INFO:
                k.tbs1 = (int) u(5, 2);
                k.tbs2 = (int) u(7, 2);
                k.tput1 = u(9, 4);
                k.tput2 = u(13, 4);
                k.tbSeen = true;
                break;
            case SNR_BLER: {
                long w = u(3, 4);
                k.snr = (byte) ((w >> 4) & 255);
                k.snrSum += k.snr;
                k.snrN++;
                k.blerX100 = (int) u(9, 2);
                break;
            }
            default:
                return;
        }
        k.lastMs = nowMs;
        decoded++;
    }

    private Carrier carrier(int sim, int cc) {
        int key = sim * 16 + cc;
        Carrier k = carriers.get(key);
        if (k == null) {
            k = new Carrier(sim, cc);
            carriers.put(key, k);
        }
        return k;
    }

    private long u(int o, int n) {
        long v = 0;
        for (int i = n - 1; i >= 0; i--) v = v << 8 | (p[2 + o - 2 + i] & 255);
        return v;
    }

    private int s16(int o) {
        return (short) u(o, 2);
    }

    /** Write one summary row per carrier every interval (live: ms of elapsed time, import: stream bytes). */
    void maybeWrite(Writer out, String source, long clock, long interval, boolean live) throws IOException {
        if (carriers.isEmpty()) return;
        if (nextWrite == Long.MIN_VALUE) nextWrite = clock + interval;
        if (clock < nextWrite) return;
        nextWrite = clock + interval;
        for (Carrier k : carriers.values()) {
            if (k.cqiN == 0 && k.snrN == 0 && k.rsrp == null && !k.tbSeen && !k.crcSeen) continue;
            StringBuilder s = new StringBuilder("{\"source\":\"").append(source).append("\",\"sim\":").append(k.sim)
                .append(",\"cc\":").append(k.cc);
            if (k.cqiN > 0) s.append(",\"cqiAvg\":").append(String.format(Locale.ROOT, "%.2f", (double) k.cqiSum / k.cqiN))
                .append(",\"cqiN\":").append(k.cqiN).append(",\"ri\":").append(k.ri).append(",\"riMax\":").append(k.riMax);
            // Import clocks are byte offsets. Both exports consume a report only once.
            if (k.mcsPending && (!live || k.freshMcs(clock))) s.append(",\"maxMcs\":").append(k.mcs).append(",\"maxTbSize\":").append(k.maxTb);
            if (k.snrN > 0) s.append(",\"snrAvg\":").append(String.format(Locale.ROOT, "%.2f", (double) k.snrSum / k.snrN))
                .append(",\"blerX100\":").append(k.blerX100);
            if (k.rsrp != null) s.append(",\"rsrp\":[").append(k.rsrp[0]).append(',').append(k.rsrp[1]).append(',')
                .append(k.rsrp[2]).append(',').append(k.rsrp[3]).append(']');
            if (k.tbSeen) s.append(",\"tbs\":[").append(k.tbs1).append(',').append(k.tbs2).append("],\"tputCode\":[")
                .append(k.tput1).append(',').append(k.tput2).append(']');
            if (k.crcSeen) s.append(",\"crcFail\":[").append(k.crcOne).append(',').append(k.crcMedium).append(',')
                .append(k.crcLong).append(',').append(k.crcConsecutive).append(']');
            s.append(live ? ",\"elapsedMs\":" : ",\"byteOffset\":").append(clock).append("}\n");
            out.write(s.toString());
            k.mcsPending = false;
            k.cqiSum = k.cqiN = k.snrSum = k.snrN = 0;
        }
    }

    String summary(long nowMs, int dataSim) {
        StringBuilder t = new StringBuilder("\nL1 LTE · поток DSP MTK\n");
        boolean any = false;
        for (Carrier k : carriers.values()) {
            if (nowMs - k.lastMs > 5000) continue;
            any = true;
            t.append(k.sim == dataSim ? "SIM данных" : "SIM " + k.sim).append(" · CC").append(k.cc).append('\n');
            if (k.cqi != Integer.MIN_VALUE) t.append("  CQI ").append(k.cqi).append(" · RI код ").append(k.ri).append(" (макс ").append(k.riMax).append(')')
                .append(k.freshMcs(nowMs) ? " · MCS DL · максимум в отчёте " + k.mcs : "").append('\n');
            if (k.snr != Integer.MIN_VALUE) t.append("  SNR ").append(k.snr).append(" дБ · BLER ×100 ").append(k.blerX100).append('\n');
            if (k.rsrp != null) t.append("  RSRP 4 антенны ").append(k.rsrp[0]).append(" / ").append(k.rsrp[1]).append(" / ")
                .append(k.rsrp[2]).append(" / ").append(k.rsrp[3]).append(" дБм\n");
            if (k.tbSeen) t.append("  TBS ").append(k.tbs1).append(" / ").append(k.tbs2).append(" · tput код ").append(k.tput1).append(" / ").append(k.tput2).append('\n');
            if (k.crcSeen) t.append("  CRC ошибки (кор/сред/длин/подряд) ").append(k.crcOne).append(" / ").append(k.crcMedium).append(" / ")
                .append(k.crcLong).append(" / ").append(k.crcConsecutive).append('\n');
        }
        if (!any) t.append(records == 0 ? "Нет потока DSP\n" : "Ожидание L1-трасс\n");
        return t.toString();
    }
}
