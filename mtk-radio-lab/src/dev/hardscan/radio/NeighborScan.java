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
 * Message 0x59ff (from module 0x309 = SIM1, 0x30a = SIM2): measurement results. Local structure:
 * u8 ref | u8 | u16 length | …; three variants, told apart by the length:
 *  - 95: serving cell. s16 RSRP @24 | s16 RSRQ @34 | s16 SINR @50 | s16 RSSI @60. No cell identity:
 *    the EARFCN/PCI come from the MIPC PCell or from message 0x5bed.
 *  - 632: cells on the serving frequency. u8 cells @218, cells from @220 (EARFCN not carried).
 *  - otherwise (2360, 4056): other frequencies, slots of 424 bytes from @248:
 *    u32 EARFCN | u8 | u8 | u8 | u8 cells, then the cells.
 * Cell, 22 bytes: u16 PCI | s16 RSRP | s16 RSRQ | s16 RSSI | s16 RSSI | s16 RSSI | s16 | s16 SINR | s16 | u32 flag.
 * All levels in quarter dB, 0x7fff = not measured.
 *
 * Message 0x5bed (from module 0x2d8 = SIM1, 0x2d9 = SIM2): serving cell.
 * u8 | u8 | u16 length | u32 | u32 EARFCN | u16 PCI | s16 | s16 | s16 RSRP | s16 RSRQ | s16 SINR | s16, quarter dB.
 */
final class NeighborScan {
    static final int MEAS = 0x59ff, SERVING = 0x5bed;
    private static final long FRESH_MS = 10000;

    long messages, cellsDecoded;

    static final class Cell {
        int earfcn, pci, rsrpQ, rsrqQ, rssiQ, sinrQ; // rsrpQ 0: no level yet
        boolean serving;
        long ms;
    }

    @SuppressWarnings("unchecked")
    private final Map<Long, Cell>[] cells = new Map[]{new HashMap<Long, Cell>(), new HashMap<Long, Cell>()};
    private final StringBuilder pending = new StringBuilder();
    private final String[] lastRow = new String[6];
    private final int[] servEarfcn = new int[2], servPci = {-1, -1}, idleEarfcn = new int[2], idlePci = new int[2];
    private final long[] idleMs = new long[2];
    private final Cell[] connected = new Cell[2];
    private final int[] hintEarfcn = new int[2], hintPci = new int[2];
    private final MipcScan mipc;

    NeighborScan(MipcScan mipc) {
        this.mipc = mipc;
    }

    /** Serving cell of the data SIM from the DMF trace (servindex 0). The modem sends the MIPC carrier
     *  report only on change, so a capture started during a connection has none until the next change. */
    void dataServing(int slot, int earfcn, int pci) {
        if (slot < 0 || slot > 1 || earfcn <= 0 || earfcn > 70000 || pci < 0 || pci > 1007) return;
        // The data SIM changes a moment before or after its cell: the other SIM's own PCell is not this one's.
        int[] other = mipc == null ? null : mipc.lteServing(1 - slot);
        if (other != null && other[0] == earfcn && other[1] == pci && mipc.lteServing(slot) == null) return;
        hintEarfcn[slot] = earfcn;
        hintPci[slot] = pci;
        hintEarfcn[1 - slot] = 0;
    }

    /** Serving EARFCN/PCI of a slot, in order: the MIPC LTE PCell; for the data SIM, the DMF serving cell;
     *  after MIPC reported no carriers, the idle-mode serving message 0x5bed if it came later; else unknown. */
    private boolean servingId(int slot) {
        int[] p = mipc == null ? null : mipc.lteServing(slot);
        if (p != null) {
            servEarfcn[slot] = p[0];
            servPci[slot] = p[1];
            return true;
        }
        if (hintEarfcn[slot] > 0) {
            servEarfcn[slot] = hintEarfcn[slot];
            servPci[slot] = hintPci[slot];
            return true;
        }
        if (idleEarfcn[slot] > 0 && (mipc == null || idleMs[slot] >= mipc.carriersMs(slot))) {
            servEarfcn[slot] = idleEarfcn[slot];
            servPci[slot] = idlePci[slot];
            return true;
        }
        return false;
    }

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
        if (length >= 66 && length < 200) {
            servingConnected(r, b, slot, nowMs);
            return;
        }
        List<Cell> found = new ArrayList<>();
        if (length == 632) {
            long earfcn = u32(r, b + 212);
            if (earfcn == 0 && servingId(slot)) earfcn = servEarfcn[slot];
            if (earfcn > 0 && earfcn <= 70000) cells(r, b, length, 220, r[b + 218] & 255, (int) earfcn, slot, nowMs, found);
        } else for (int o = 248; o + 8 <= length; o += 424) {
            long earfcn = u32(r, b + o);
            int n = r[b + o + 7] & 255;
            if (earfcn == 0 || earfcn > 70000) continue;
            cells(r, b, length, o + 8, n, (int) earfcn, slot, nowMs, found);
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

    private void cells(byte[] r, int b, int length, int first, int n, int earfcn, int slot, long nowMs, List<Cell> found) {
        if (n > 18) return;
        for (int k = 0; k < n; k++) {
            int c = b + first + 22 * k;
            if (c + 22 > b + length) break;
            int pci = u16(r, c), rsrp = s16(r, c + 2);
            if (pci > 1007 || rsrp == 0x7fff || rsrp >= 0 || rsrp <= FLOOR) continue;
            Cell cell = put(slot, earfcn, pci, nowMs);
            cell.rsrpQ = rsrp;
            cell.rsrqQ = s16(r, c + 4);
            cell.rssiQ = s16(r, c + 6);
            cell.sinrQ = s16(r, c + 14);
            found.add(cell);
        }
    }

    /** −140 dBm (with RSRQ −19.5 and SINR −25) stands for "not measured yet" in the first moment on a new cell. */
    private static final int FLOOR = -140 * 4;

    /** Variant 95 of 0x59ff: the serving cell in connected mode, without its identity. */
    private void servingConnected(byte[] r, int b, int slot, long nowMs) {
        int rsrp = s16(r, b + 24);
        if (rsrp >= 0 || rsrp <= FLOOR) return;
        boolean known = servingId(slot);
        Cell cell = known ? serve(slot, servEarfcn[slot], servPci[slot], nowMs) : new Cell();
        if (!known) { cell.serving = true; cell.ms = nowMs; }
        connected[slot] = cell;
        cell.rsrpQ = rsrp;
        cell.rsrqQ = s16(r, b + 34);
        cell.sinrQ = s16(r, b + 50);
        cell.rssiQ = s16(r, b + 60);
        cellsDecoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_serving_meas\",\"sim\":").append(slot + 1)
            .append(",\"msg\":\"0x59ff\"");
        if (known) row.append(",\"earfcn\":").append(servEarfcn[slot]).append(",\"pci\":").append(servPci[slot]);
        row.append(",\"rsrp\":").append(q(cell.rsrpQ)).append(",\"rsrq\":").append(q(cell.rsrqQ))
            .append(",\"rssi\":").append(q(cell.rssiQ)).append(",\"sinr\":").append(q(cell.sinrQ));
        emit(4 + slot, row.toString(), nowMs);
    }

    /** The fresh serving cell of a SIM (0x5bed idle / 0x59ff connected), or null. Values in 1/4 dB. */
    Cell servingCell(int slot, long nowMs) {
        Cell k = connected[slot];
        if (k != null && nowMs - k.ms <= 10000 && nowMs >= k.ms) return k;
        for (Cell c : cells[slot].values()) if (c.serving && nowMs - c.ms <= 10000 && nowMs >= c.ms) return c;
        return null;
    }

    /** {RSRP, RSRQ} in dB of the cells measured in the last five seconds, by EARFCN * 1000 + PCI. */
    java.util.Map<Long, double[]> levels(int slot, long nowMs) {
        java.util.Map<Long, double[]> out = new java.util.HashMap<>();
        for (Cell c : cells[slot].values())
            if (c.earfcn > 0 && nowMs >= c.ms && nowMs - c.ms <= 5000 && c.rsrpQ < 0) out.put(c.earfcn * 1000L + c.pci, new double[]{c.rsrpQ / 4.0, c.rsrqQ / 4.0});
        return out;
    }

    private Cell serve(int slot, int earfcn, int pci, long nowMs) {
        for (Cell c : cells[slot].values()) c.serving = false;
        Cell cell = put(slot, earfcn, pci, nowMs);
        cell.serving = true;
        return cell;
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
        connected[slot] = null;
        idleEarfcn[slot] = (int) earfcn;
        idlePci[slot] = pci;
        idleMs[slot] = nowMs;
        Cell cell = serve(slot, (int) earfcn, pci, nowMs);
        if (rsrp <= FLOOR) { cell.rsrpQ = 0; return; } // the cell is right, its level is not there yet
        cell.rsrpQ = rsrp;
        cell.rsrqQ = s16(r, b + 20);
        cell.sinrQ = s16(r, b + 22);
        cellsDecoded++;
        emit(2 + slot, new StringBuilder("{\"source\":\"%SRC%.lte_serving_meas\",\"sim\":").append(slot + 1)
            .append(",\"msg\":\"0x5bed\",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci)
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
            for (Cell c : cells[slot].values()) if (nowMs - c.ms <= FRESH_MS && c.rsrpQ < 0) fresh.add(c);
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
