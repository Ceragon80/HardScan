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
        if (u32(r, 32 + 12) == CA_MEAS && pl >= BLOCK + BLOCK_SIZE * MAX_CC) carriers(r, (int) (32 + ll), slot, nowMs);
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
            if (ms[slot] == 0 || nowMs - ms[slot] > FRESH_MS) continue;
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append('\n');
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
        return "\nНесущие LTE · ICD 0x415f (по SIM)\n" + t;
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
