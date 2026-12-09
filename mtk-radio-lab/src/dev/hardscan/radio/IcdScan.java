package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ICD records that the modem carries in internal message 0xd673 (MSG_ID_MT_SAF_ICD_INFO_IND, stream 0x00).
 * Local structure, 40 bytes: … | u32 ICD code @12 | …; the peer buffer is the ICD record itself.
 * The destination module tells the SIM: 0x3b0 = SIM1, 0x3b1 = SIM2.
 *
 * Code 0x415f, 2084 bytes: LTE component carriers with their measurements, about once a second per SIM.
 *  - @16 u8 number of carriers; carrier configs of 32 bytes from @28:
 *    u16 PCI (0xffff = none) | u16 | u32 DL EARFCN | u32 UL EARFCN | …  (index 0 = PCell)
 *  - measurement blocks of 192 bytes from @166, one per carrier, s16 in whole dB:
 *    +14 RSSI rx0, rx1 | +18 RSRP rx0, rx1 | +22 RSRQ rx0, rx1 | +26 SINR rx0, rx1 | +30 RSRP | +32 RSRQ | +34 SINR
 *    +168 RSSI rx0..rx3 | +176 RSRP rx0..rx3 | +184 SINR rx0..rx3 (-255 = no such antenna).
 *    RSRP -140 = carrier not measured (configured but not active).
 * Checked against the EL1 cell trace: RSRP/RSSI per antenna within 1 dB for PCell and SCell.
 */
final class IcdScan {
    static final int MSG = 0xd673, CA_MEAS = 0x415f;
    private static final int CFG = 28, BLOCK = 166, BLOCK_SIZE = 192, MAX_CC = 4;
    private static final long FRESH_MS = 10000;

    long messages, decoded;

    static final class Cc {
        int index, earfcn, ulEarfcn, pci, rsrp, rsrq, sinr;
        int[] rssi2 = new int[2], rsrp2 = new int[2], rssi4 = new int[4], rsrp4 = new int[4], sinr4 = new int[4], raw = new int[4];
        boolean measured;
    }

    @SuppressWarnings("unchecked")
    private final List<Cc>[] carriers = new List[]{new ArrayList<Cc>(), new ArrayList<Cc>()};
    private final long[] ms = new long[2];
    private final String[] lastRow = new String[2];
    private final StringBuilder pending = new StringBuilder();

    void record(byte[] r, int len, long nowMs) {
        if (len < 72 || (r[5] & 255) != 0 || u16(r, 14) != MSG) return;
        long ll = u32(r, 16), pl = u32(r, 20);
        if (ll < 16 || 32 + ll + pl > len) return;
        messages++;
        int dst = u16(r, 10), slot = dst - 0x3b0;
        if (slot < 0 || slot > 1) return;
        long code = u32(r, 32 + 12);
        int p = (int) (32 + ll), body = p + 8, n = (int) pl - 8;
        if (code == CA_MEAS) {
            if (pl >= BLOCK + BLOCK_SIZE * MAX_CC) carriers(r, p, slot, nowMs);
            return;
        }
        // Codes of the other families come in pairs: the SIM1 code and the SIM2 code = SIM1 code + 1.
        long base = code - slot;
        if (n <= 0) return;
        if (base == CELL && n >= 34) cell(r, body, slot, nowMs);
        else if (base == CA_CONFIG && n >= 20) caConfig(r, body, n, slot, nowMs);
        else if (base == DL_RATE && n >= 16) rate(slot, true, u32(r, body + 8) | (long) u32(r, body + 12) << 32, nowMs);
        else if (base == UL_RATE && n >= 8) rate(slot, false, u32(r, body + 4), nowMs);
        else if (base == PDN && n >= 16) apn(r, body, n, slot, nowMs);
        else if (base == UL_HARQ && n >= 12 + 132) ulHarq(r, body, n, slot, nowMs);
    }

    static final int UL_HARQ = 0x5c229;
    static final int CELL = 0x5c401, CA_CONFIG = 0x5c415, DL_RATE = 0x5c241, UL_RATE = 0x5c245, PDN = 0x1da01;

    static final class CellId {
        int cc, band, earfcn, ulEarfcn, pci, mcc, mnc, mncDigits, tac, dlBw, ulBw;
        long eci;
    }

    @SuppressWarnings("unchecked")
    private final java.util.Map<Integer, CellId>[] cellIds = new java.util.Map[]{new java.util.TreeMap<Integer, CellId>(), new java.util.TreeMap<Integer, CellId>()};
    private final long[] cellMs = new long[2], dlBps = {-1, -1}, ulBps = {-1, -1}, rateMs = new long[2];
    private final String[] apn = new String[2], lastCell = new String[8], lastCa = new String[2];
    private final StringBuilder[] caText = {new StringBuilder(), new StringBuilder()};
    private final long[] caMs = new long[2];

    /** 0x5c401: one carrier's identity. u8 version | u8 carrier index | u16 band | u32 EARFCN | u16 MCC | u16 MNC |
     *  u8 MNC digits | u8 DL bandwidth (100 kHz) | u8 UL bandwidth | u8 | u16 | u16 TAC | u32 EARFCN | u32 UL EARFCN |
     *  u32 ECI | u16 PCI | …; 0xffff… = not known (SCells carry no PLMN, TAC or ECI). */
    private void cell(byte[] r, int b, int slot, long nowMs) {
        CellId c = new CellId();
        c.cc = r[b + 1] & 255;
        c.band = u16(r, b + 2);
        c.earfcn = (int) u32(r, b + 4);
        c.mcc = u16(r, b + 8);
        c.mnc = u16(r, b + 10);
        c.mncDigits = r[b + 12] & 255;
        c.dlBw = r[b + 13] & 255;
        c.ulBw = r[b + 14] & 255;
        c.tac = u16(r, b + 18);
        c.ulEarfcn = (int) u32(r, b + 24);
        c.eci = u32(r, b + 28);
        c.pci = u16(r, b + 32);
        if (c.cc > 7 || c.earfcn <= 0 || c.earfcn > 70000 || c.pci > 1007) return;
        decoded++;
        cellIds[slot].put(c.cc, c);
        cellMs[slot] = nowMs;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_cell_identity\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c401\",\"cc\":").append(c.cc).append(",\"band\":").append(c.band)
            .append(",\"earfcn\":").append(c.earfcn).append(",\"pci\":").append(c.pci)
            .append(",\"dlBwKHz\":").append(c.dlBw * 100).append(",\"ulBwKHz\":").append(c.ulBw == 255 ? 0 : c.ulBw * 100);
        if (c.ulEarfcn != -1 && c.ulEarfcn != 0xffffffffL) row.append(",\"ulEarfcn\":").append(c.ulEarfcn & 0xffffffffL);
        if (c.mcc != 0xffff) row.append(",\"mcc\":").append(c.mcc).append(",\"mnc\":\"").append(mnc(c)).append('"');
        if (c.tac != 0xffff) row.append(",\"tac\":").append(c.tac);
        if (c.eci != 0xffffffffL) row.append(",\"eci\":").append(c.eci).append(",\"enb\":").append(c.eci >> 8).append(",\"cellId\":").append(c.eci & 255);
        String s = row.toString();
        int key = slot * 4 + Math.min(c.cc, 3);
        if (s.equals(lastCell[key])) return;
        lastCell[key] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static String mnc(CellId c) {
        return c.mncDigits == 3 ? String.format(Locale.ROOT, "%03d", c.mnc) : String.format(Locale.ROOT, "%02d", c.mnc);
    }

    /** 0x5c415: carrier aggregation. u8 version | u8 | u8 | u8 SCells | u32 PCell EARFCN | u16 PCI | u16 band |
     *  4 bytes | u32 UL EARFCN, then SCells of 24 bytes: u32 EARFCN | u16 PCI | u16 band | u8 | u8 flag | … | u32 SCell index @20. */
    private void caConfig(byte[] r, int b, int n, int slot, long nowMs) {
        int count = r[b + 3] & 255;
        if (count > 7 || 20 + 24 * count > n) return;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_ca_config\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c415\",\"pcell\":{\"earfcn\":").append(u32(r, b + 4)).append(",\"pci\":").append(u16(r, b + 8))
            .append(",\"band\":").append(u16(r, b + 10)).append("},\"scells\":[");
        StringBuilder text = new StringBuilder();
        for (int k = 0; k < count; k++) {
            int o = b + 20 + 24 * k;
            if (k > 0) row.append(',');
            row.append("{\"index\":").append(u32(r, o + 20)).append(",\"earfcn\":").append(u32(r, o)).append(",\"pci\":").append(u16(r, o + 4))
                .append(",\"band\":").append(u16(r, o + 6)).append(",\"flag\":").append(r[o + 9] & 255).append('}');
            text.append(" + B").append(u16(r, o + 6)).append(' ').append(u32(r, o)).append('/').append(u16(r, o + 4));
        }
        row.append(']');
        caText[slot].setLength(0);
        caText[slot].append("B").append(u16(r, b + 10)).append(' ').append(u32(r, b + 4)).append('/').append(u16(r, b + 8)).append(text);
        caMs[slot] = nowMs;
        String s = row.toString();
        if (s.equals(lastCa[slot])) return;
        lastCa[slot] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x5c241 (DL, u64 @8) and 0x5c245 (UL, u32 @4): modem throughput in bit/s, about once a second. */
    private void rate(int slot, boolean dl, long bps, long nowMs) {
        if (bps < 0 || bps > 10_000_000_000L) return;
        decoded++;
        if (dl) dlBps[slot] = bps;
        else ulBps[slot] = bps;
        rateMs[slot] = nowMs;
        pending.append("{\"source\":\"%SRC%.lte_throughput\",\"sim\":").append(slot + 1).append(",\"icd\":\"")
            .append(dl ? "0x5c241\",\"dlBps\":" : "0x5c245\",\"ulBps\":").append(bps).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private final long[] harqMs = new long[2];
    private final int[] harqTb = new int[2], harqNack = new int[2];

    /** 0x5c229: uplink HARQ statistics of the last period. u8 version | u8 | u16 | u32 blocks | u32 period ms, then
     *  blocks of 132 bytes from @12; in a block from +8: u32 TBs | u32 ACK | u32 bytes | u32 | u32 ACKed bytes |
     *  u32 NACK | u32 | u32 DTX (TBs = ACK + NACK + DTX), then the same counters since the session start.
     *  Bytes per second follow the UL rate (0x5c245), not the DL rate: checked in a download-then-upload test. */
    private void ulHarq(byte[] r, int b, int n, int slot, long nowMs) {
        long blocks = u32(r, b + 4), period = u32(r, b + 8);
        if (blocks < 1 || blocks > 8 || 12 + 132 * blocks > n || period == 0 || period > 60000) return;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_ul_harq\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c229\",\"periodMs\":").append(period).append(",\"blocks\":[");
        long tb = 0, nack = 0;
        for (int k = 0; k < blocks; k++) {
            int o = b + 12 + 132 * k;
            long t = u32(r, o + 8), ack = u32(r, o + 12), bytes = u32(r, o + 16), acked = u32(r, o + 24), nk = u32(r, o + 28), dtx = u32(r, o + 36);
            tb += t;
            nack += nk;
            if (k > 0) row.append(',');
            row.append("{\"id\":").append(r[o] & 255).append(",\"tb\":").append(t).append(",\"ack\":").append(ack)
                .append(",\"nack\":").append(nk).append(",\"dtx\":").append(dtx).append(",\"bytes\":").append(bytes)
                .append(",\"ackedBytes\":").append(acked).append('}');
        }
        row.append(']');
        if (tb > 0) row.append(",\"nackPct\":").append(String.format(Locale.ROOT, "%.1f", 100.0 * nack / tb));
        harqTb[slot] = (int) Math.min(Integer.MAX_VALUE, tb * 1000 / period);
        harqNack[slot] = (int) nack;
        harqMs[slot] = nowMs;
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x1da01: PDN context; the APN is stored as a length-prefixed DNS name (labels). */
    private void apn(byte[] r, int b, int n, int slot, long nowMs) {
        for (int i = 0; i < n; i++) {
            int total = r[b + i] & 255;
            if (total < 3 || total > 100 || i + 1 + total > n) continue;
            StringBuilder name = new StringBuilder();
            int j = i + 1, labels = 0;
            boolean ok = true;
            while (j < i + 1 + total) {
                int l = r[b + j] & 255;
                if (l == 0 || j + 1 + l > i + 1 + total) { ok = false; break; }
                for (int k = 0; k < l; k++) {
                    int ch = r[b + j + 1 + k] & 255;
                    if (ch <= 32 || ch >= 127) { ok = false; break; }
                }
                if (!ok) break;
                if (labels++ > 0) name.append('.');
                name.append(new String(r, b + j + 1, l, java.nio.charset.StandardCharsets.US_ASCII));
                j += 1 + l;
            }
            if (!ok || j != i + 1 + total || labels < 2) continue;
            decoded++;
            String a = name.toString();
            if (!a.equals(apn[slot])) {
                apn[slot] = a;
                pending.append("{\"source\":\"%SRC%.lte_pdn\",\"sim\":").append(slot + 1).append(",\"icd\":\"0x1da01\",\"apn\":\"")
                    .append(a).append("\",\"elapsedMs\":").append(nowMs).append("}\n");
            }
            return;
        }
    }

    private void carriers(byte[] r, int p, int slot, long nowMs) {
        List<Cc> list = new ArrayList<>();
        for (int k = 0; k < MAX_CC; k++) {
            int c = p + CFG + 32 * k;
            int pci = u16(r, c);
            long earfcn = u32(r, c + 4);
            if (pci == 0xffff || pci > 1007 || earfcn == 0 || earfcn > 70000) continue;
            Cc cc = new Cc();
            cc.index = k;
            cc.pci = pci;
            cc.earfcn = (int) earfcn;
            cc.ulEarfcn = (int) u32(r, c + 8);
            int b = p + BLOCK + BLOCK_SIZE * k;
            cc.rssi2[0] = s16(r, b + 14);
            cc.rssi2[1] = s16(r, b + 16);
            cc.rsrp2[0] = s16(r, b + 18);
            cc.rsrp2[1] = s16(r, b + 20);
            cc.rsrp = s16(r, b + 30);
            cc.rsrq = s16(r, b + 32);
            cc.sinr = s16(r, b + 34);
            for (int i = 0; i < 4; i++) {
                cc.rssi4[i] = s16(r, b + 168 + 2 * i);
                cc.rsrp4[i] = s16(r, b + 176 + 2 * i);
                cc.sinr4[i] = s16(r, b + 184 + 2 * i);
                cc.raw[i] = s16(r, b + 38 + 2 * i);
                if (cc.rsrp4[i] == -255) cc.rssi4[i] = cc.sinr4[i] = -255;
            }
            cc.measured = cc.rsrp > -140 && cc.rsrp < 0;
            list.add(cc);
        }
        if (list.isEmpty()) return;
        carriers[slot] = list;
        ms[slot] = nowMs;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_cc_meas\",\"sim\":").append(slot + 1).append(",\"icd\":\"0x415f\",\"carriers\":[");
        for (int i = 0; i < list.size(); i++) {
            Cc c = list.get(i);
            if (i > 0) row.append(',');
            row.append("{\"cc\":").append(c.index).append(",\"earfcn\":").append(c.earfcn).append(",\"ulEarfcn\":").append(c.ulEarfcn)
                .append(",\"pci\":").append(c.pci).append(",\"measured\":").append(c.measured);
            if (c.measured) {
                row.append(",\"rsrp\":").append(c.rsrp).append(",\"rsrq\":").append(c.rsrq).append(",\"sinr\":").append(c.sinr)
                    .append(",\"rssiRx\":").append(arr(c.rssi4)).append(",\"rsrpRx\":").append(arr(c.rsrp4))
                    .append(",\"sinrRx\":").append(arr(c.sinr4)).append(",\"raw38\":").append(arr(c.raw));
            }
            row.append('}');
        }
        row.append(']');
        String s = row.toString();
        if (s.equals(lastRow[slot])) return;
        lastRow[slot] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static String arr(int[] v) {
        StringBuilder t = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) t.append(',');
            t.append(v[i] == -255 ? "null" : Integer.toString(v[i]));
        }
        return t.append(']').toString();
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    String summary(long nowMs, int dataSlot) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            boolean meas = ms[slot] != 0 && nowMs - ms[slot] <= FRESH_MS;
            boolean id = cellMs[slot] != 0 && nowMs - cellMs[slot] <= FRESH_MS * 6;
            boolean rate = rateMs[slot] != 0 && nowMs - rateMs[slot] <= FRESH_MS;
            if (!meas && !id && !rate) continue;
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append('\n');
            CellId pc = cellIds[slot].get(0);
            if (id && pc != null && pc.eci != 0xffffffffL)
                t.append(String.format(Locale.ROOT, "  %d-%s TAC %d eNB %d сота %d (ECI %d)\n", pc.mcc, mnc(pc), pc.tac, pc.eci >> 8, pc.eci & 255, pc.eci));
            if (caMs[slot] != 0 && nowMs - caMs[slot] <= FRESH_MS * 6 && caText[slot].length() > 0) t.append("  CA: ").append(caText[slot]).append('\n');
            if (rate) t.append(String.format(Locale.ROOT, "  DL %.2f Мбит/с  UL %.2f Мбит/с\n", Math.max(0, dlBps[slot]) / 1e6, Math.max(0, ulBps[slot]) / 1e6));
            if (harqMs[slot] != 0 && nowMs - harqMs[slot] <= FRESH_MS && harqTb[slot] > 0)
                t.append(String.format(Locale.ROOT, "  UL HARQ %d TB/с  NACK %.1f %%\n", harqTb[slot], 100.0 * harqNack[slot] / harqTb[slot]));
            if (apn[slot] != null) t.append("  APN ").append(apn[slot]).append('\n');
            if (!meas) continue;
            for (Cc c : carriers[slot]) {
                t.append(c.index == 0 ? "  PCell " : "  SCell" + c.index + " ").append(c.earfcn).append('/').append(c.pci);
                if (!c.measured) {
                    t.append("  не измеряется\n");
                    continue;
                }
                t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SINR %d\n", c.rsrp, c.rsrq, c.sinr));
                StringBuilder rx = new StringBuilder();
                for (int i = 0; i < 4; i++) if (c.rsrp4[i] != -255) rx.append(rx.length() == 0 ? "" : " / ").append(c.rsrp4[i]);
                if (rx.length() > 0) t.append("    RSRP по антеннам ").append(rx).append('\n');
            }
        }
        if (t.length() == 0) return "";
        return "\nICD модема · соты, несущие, скорость (по SIM)\n" + t;
    }

    private static int u16(byte[] r, int o) {
        return (r[o] & 255) | (r[o + 1] & 255) << 8;
    }

    private static int s16(byte[] r, int o) {
        return (short) u16(r, o);
    }

    private static long u32(byte[] r, int o) {
        return (u16(r, o) | (long) u16(r, o + 2) << 16) & 0xffffffffL;
    }
}
