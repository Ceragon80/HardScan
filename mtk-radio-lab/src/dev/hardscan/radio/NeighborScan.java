package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * LTE measurements from internal modem messages (stream 0x00, record type 0), MOLY.NR17.R1.TC8.PR1.SP.V3.P34.
 * Names are hidden in this MDDB; the layouts were matched against the EL1 cell trace.
 *
 * Message 0x59ff (from module 0x309 = SIM1, 0x30a = SIM2): per-frequency measurement results.
 * Local structure: u8 ref | u8 | u16 length | …, frequency slots of 424 bytes from offset 248:
 * u32 EARFCN | u8 | u8 | u8 | u8 cells, then up to 18 cells of 22 bytes:
 * u16 PCI | s16 RSRP | s16 RSRQ | s16 RSSI | s16 RSSI | s16 RSSI | s16 | s16 SINR | s16 | u32 flag,
 * all levels in quarter dB, 0x7fff = not measured.
 *
 * Message 0x5bed (from module 0x2d8 = SIM1, 0x2d9 = SIM2): serving cell.
 * u8 | u8 | u16 length | u32 | u32 EARFCN | u16 PCI | s16 | s16 | s16 RSRP | s16 RSRQ | s16 SINR | s16, quarter dB.
 */
final class NeighborScan {
    static final int MEAS = 0x59ff, SERVING = 0x5bed;
    private static final long FRESH_MS = 10000;

    long messages, cellsDecoded;

    static final class Cell {
        int earfcn, pci, rsrpQ, rsrqQ, rssiQ, sinrQ;
        boolean serving;
        long ms;
    }

    @SuppressWarnings("unchecked")
    private final Map<Long, Cell>[] cells = new Map[]{new HashMap<Long, Cell>(), new HashMap<Long, Cell>()};
    private final StringBuilder pending = new StringBuilder();
    private final String[] lastRow = new String[4];

    void record(byte[] r, int len, long nowMs) {
        if (len < 40 || (r[5] & 255) != 0) return;
        int src = u16(r, 8), msg = u16(r, 14);
        long ll = u32(r, 16);
        if (ll > len - 32) return;
        if (msg == MEAS && (src == 0x309 || src == 0x30a)) meas(r, 32, (int) Math.min(ll, u16(r, 34)), src - 0x309, nowMs);
        else if (msg == SERVING && (src == 0x2d8 || src == 0x2d9) && ll >= 26) serving(r, 32, src - 0x2d8, nowMs);
    }

    private void meas(byte[] r, int b, int length, int slot, long nowMs) {
        messages++;
        List<Cell> found = new ArrayList<>();
        for (int o = 248; o + 8 <= length; o += 424) {
            long earfcn = u32(r, b + o);
            int n = r[b + o + 7] & 255;
            if (earfcn == 0 || earfcn > 70000 || n > 18) continue;
            for (int k = 0; k < n; k++) {
                int c = b + o + 8 + 22 * k;
                if (c + 22 > b + length) break;
                int pci = u16(r, c), rsrp = s16(r, c + 2);
                if (pci > 1007 || rsrp == 0x7fff || rsrp >= 0 || rsrp < -180 * 4) continue;
                Cell cell = put(slot, (int) earfcn, pci, nowMs);
                cell.rsrpQ = rsrp;
                cell.rsrqQ = s16(r, c + 4);
                cell.rssiQ = s16(r, c + 6);
                cell.sinrQ = s16(r, c + 14);
                found.add(cell);
            }
        }
        if (found.isEmpty()) return;
        cellsDecoded += found.size();
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_meas\",\"sim\":").append(slot + 1).append(",\"cells\":[");
        for (int i = 0; i < found.size(); i++) {
            Cell c = found.get(i);
            if (i > 0) row.append(',');
            row.append("{\"earfcn\":").append(c.earfcn).append(",\"pci\":").append(c.pci)
                .append(",\"rsrp\":").append(q(c.rsrpQ)).append(",\"rsrq\":").append(q(c.rsrqQ))
                .append(",\"rssi\":").append(q(c.rssiQ)).append(",\"sinr\":").append(q(c.sinrQ)).append('}');
        }
        row.append(']');
        emit(slot, row.toString(), nowMs);
    }

    private void emit(int slot, String row, long nowMs) {
        if (row.equals(lastRow[slot])) return;
        lastRow[slot] = row;
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void serving(byte[] r, int b, int slot, long nowMs) {
        long earfcn = u32(r, b + 8);
        int pci = u16(r, b + 12), rsrp = s16(r, b + 18);
        if (earfcn == 0 || earfcn > 70000 || pci > 1007 || rsrp >= 0 || rsrp < -180 * 4) return;
        messages++;
        for (Cell c : cells[slot].values()) c.serving = false;
        Cell cell = put(slot, (int) earfcn, pci, nowMs);
        cell.serving = true;
        cell.rsrpQ = rsrp;
        cell.rsrqQ = s16(r, b + 20);
        cell.sinrQ = s16(r, b + 22);
        cellsDecoded++;
        emit(2 + slot, new StringBuilder("{\"source\":\"%SRC%.lte_serving_meas\",\"sim\":").append(slot + 1)
            .append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci)
            .append(",\"rsrp\":").append(q(cell.rsrpQ)).append(",\"rsrq\":").append(q(cell.rsrqQ))
            .append(",\"sinr\":").append(q(cell.sinrQ)).toString(), nowMs);
    }

    private Cell put(int slot, int earfcn, int pci, long nowMs) {
        long key = (long) earfcn << 16 | pci;
        Map<Long, Cell> m = cells[slot];
        Cell c = m.get(key);
        if (c == null) {
            if (m.size() >= 256) m.clear();
            c = new Cell();
            c.earfcn = earfcn;
            c.pci = pci;
            c.rssiQ = 0x7fff;
            m.put(key, c);
        }
        c.ms = nowMs;
        return c;
    }

    private static String q(int v) {
        if (v == 0x7fff || v == -0x8000) return "null";
        return v % 4 == 0 ? Integer.toString(v / 4) : String.format(Locale.ROOT, "%.2f", v / 4.0);
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    String summary(long nowMs, int dataSlot) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            List<Cell> fresh = new ArrayList<>();
            for (Cell c : cells[slot].values()) if (nowMs - c.ms <= FRESH_MS) fresh.add(c);
            if (fresh.isEmpty()) continue;
            Collections.sort(fresh, (a, b) -> a.serving != b.serving ? (a.serving ? -1 : 1) : Integer.compare(b.rsrpQ, a.rsrpQ));
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append('\n');
            t.append("EARFCN  PCI   RSRP   RSRQ   SINR\n");
            int shown = 0;
            for (Cell c : fresh) {
                if (shown++ == 10) break;
                t.append(String.format(Locale.ROOT, "%6d %4d %6.1f %6.1f %6s%s\n", c.earfcn, c.pci, c.rsrpQ / 4.0, c.rsrqQ / 4.0,
                    c.sinrQ == 0x7fff ? "—" : String.format(Locale.ROOT, "%.1f", c.sinrQ / 4.0), c.serving ? "  ◀ обсл." : ""));
            }
            if (fresh.size() > 10) t.append("… ещё ").append(fresh.size() - 10).append('\n');
        }
        if (t.length() == 0) return "";
        return "\nИзмерения RRC/MEAS модема (по SIM, 10 с)\n" + t;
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
