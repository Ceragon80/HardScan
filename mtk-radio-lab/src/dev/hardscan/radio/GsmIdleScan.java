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
 * GSM in idle mode, per SIM, from stream 0x00 (recording 1796839467224, both SIMs camped on GSM):
 * <ul>
 * <li>0x1395 (GSM L1 → RR, dst 0x111 SIM1 / 0x112 SIM2): every block read on BCCH / CCCH. Peer-less, local body:
 *     u32 FN @8, u16 ARFCN @12, channel @14 (5 BCCH, 8/9 paging/AGCH), L2 pseudo length @15, L3 from @16.
 *     Carries SI1/SI2/SI2quater/SI3/SI4/SI13 of the serving cell, SI3 of neighbours (their CI and LAC), paging and
 *     immediate assignment.</li>
 * <li>0x1523: serving cell RxLev, i16 quarter dB @4. Follows MIPC's GSM RSSI of each SIM (SIM2 −105 → −91 dBm).</li>
 * <li>0x1520: the BA list with levels: count @5, ARFCN u16 ×32 @8, RxLev i16 quarter dB ×32 @72; 0x0001 = not yet
 *     measured.</li>
 * </ul>
 */
final class GsmIdleScan {
    private static final long FRESH_MS = 10000;
    private final RadioEvents events;
    private final StringBuilder pending = new StringBuilder();
    long decoded;
    /** Set by the caller while the SIM in GSM has a call: 0x1520 keeps coming then, as the BA list of the call. */
    boolean dedicated;
    long mrCount;
    private long lastMrCount;
    private int baWithoutMr;

    /** In a call: a measurement report arrived since the last few BA lists (a release can be missing from the log). */
    boolean inCall() { return dedicated && baWithoutMr < 3; }
    private final Sim[] sims = { new Sim(), new Sim() };

    GsmIdleScan(RadioEvents events) { this.events = events; }

    static final class Ncell {
        int arfcn;
        double dbm;
    }

    static final class Cell {
        int ci = -1, lac = -1, mcc = -1, mnc = -1, crh = -1, txMax = -1, accessMin = -1;
        boolean neci, acs;
    }

    private static final class Sim {
        int arfcn = -1, pagings, immAssign, candidate = -1, candidateCount;
        double rxlev = Double.NaN;
        long rxMs, measMs;
        final Map<Integer, Cell> cells = new HashMap<>();
        final List<Ncell> ba = new ArrayList<>();
        String lastCell = "";
    }

    void record(byte[] r, int len, long nowMs) {
        if (len < 40 || (r[5] & 255) != 0) return;
        int msg = u16(r, 14), dst = u16(r, 10);
        if (dst != 0x111 && dst != 0x112) return;
        int slot = dst - 0x111, b = 32;
        Sim s = sims[slot];
        if (msg == 0x1523 && len >= b + 6) {
            int v = (short) u16(r, b + 4);
            if (v == 1 || v == 0) return;
            s.rxlev = v / 4.0;
            s.rxMs = nowMs;
            decoded++;
        } else if (msg == 0x1520 && len >= b + 136) {
            int n = r[b + 5] & 255;
            if (n == 0 || n > 32) return;
            List<Ncell> l = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int v = (short) u16(r, b + 72 + 2 * i);
                if (v == 1 || v == 0) continue;
                Ncell c = new Ncell();
                c.arfcn = u16(r, b + 8 + 2 * i);
                c.dbm = v / 4.0;
                l.add(c);
            }
            if (l.isEmpty()) return;
            s.ba.clear();
            s.ba.addAll(l);
            s.measMs = nowMs;
            if (mrCount == lastMrCount) baWithoutMr++; else baWithoutMr = 0;
            lastMrCount = mrCount;
            decoded++;
            measRow(slot, s, nowMs);
        } else if (msg == 0x1395 && len >= b + 20) {
            int arfcn = u16(r, b + 12), ch = r[b + 14] & 255, o = b + 16;
            if ((r[o] & 0x0f) != 6) return;
            int type = r[o + 1] & 255, p = o + 2;
            if (type == 0x21 || type == 0x22 || type == 0x24) { s.pagings++; serving(slot, s, arfcn, nowMs); }
            else if (type == 0x3f) { s.immAssign++; serving(slot, s, arfcn, nowMs); }
            else if (type == 0x1b && p + 14 <= len) {
                Cell c = cell(s, arfcn);
                c.ci = u16be(r, p);
                lai(c, r, p + 2);
                selection(c, r, p + 11);
                decoded++;
                if (ch == 5 && arfcn != s.arfcn && s.arfcn >= 0)
                    row(slot, "gsm_bcch_neighbour", ",\"arfcn\":" + arfcn + ",\"plmn\":\"" + plmn(c) + "\",\"lac\":" + c.lac + ",\"cid\":" + c.ci, nowMs);
                else cellRow(slot, s, arfcn, c, nowMs);
            } else if (type == 0x1c && p + 7 <= len) {
                Cell c = cell(s, arfcn);
                lai(c, r, p);
                selection(c, r, p + 5);
                decoded++;
            }
        }
    }

    private Cell cell(Sim s, int arfcn) {
        Cell c = s.cells.get(arfcn);
        if (c == null) s.cells.put(arfcn, c = new Cell());
        return c;
    }

    /** Paging and AGCH are read only on the cell the SIM is camped on; a lone block from another ARFCN is not a
     *  reselection (SIM2 in 1796839467224 read one more paging block on 89 after moving to 585). */
    private void serving(int slot, Sim s, int arfcn, long nowMs) {
        if (arfcn == s.arfcn) { s.candidate = -1; return; }
        if (s.arfcn >= 0 && (arfcn != s.candidate || ++s.candidateCount < 2)) {
            if (arfcn != s.candidate) { s.candidate = arfcn; s.candidateCount = 1; }
            return;
        }
        s.candidate = -1;
        int old = s.arfcn;
        s.arfcn = arfcn;
        Cell c = s.cells.get(arfcn);
        events.add(nowMs, slot, "2G: " + (old < 0 ? "сота" : "перевыбор " + old + " →") + " ARFCN " + arfcn + (c != null && c.ci >= 0 ? " CID " + c.ci : ""));
        row(slot, "gsm_idle_camp", ",\"arfcn\":" + arfcn + (old >= 0 ? ",\"from\":" + old : ""), nowMs);
    }

    private void cellRow(int slot, Sim s, int arfcn, Cell c, long nowMs) {
        String k = arfcn + "/" + c.ci + "/" + c.lac + "/" + c.crh + "/" + c.accessMin + "/" + c.txMax;
        if (k.equals(s.lastCell) || arfcn != s.arfcn) return;
        s.lastCell = k;
        row(slot, "gsm_idle_cell", ",\"arfcn\":" + arfcn + ",\"plmn\":\"" + plmn(c) + "\",\"lac\":" + c.lac + ",\"cid\":" + c.ci
            + ",\"crhDb\":" + 2 * c.crh + ",\"rxlevAccessMinDbm\":" + (c.accessMin - 110) + ",\"txPwrMaxCchDbm\":" + txDbm(arfcn, c.txMax)
            + ",\"neci\":" + c.neci + ",\"acs\":" + c.acs, nowMs);
    }

    /** One row per BA list report: the modem sends it about every 2 s per SIM. */
    private void measRow(int slot, Sim s, long nowMs) {
        StringBuilder b = new StringBuilder();
        b.append(",\"arfcn\":").append(s.arfcn);
        if (!Double.isNaN(s.rxlev)) b.append(",\"rxlevDbm\":").append(fmt(s.rxlev));
        int c1 = c1(s);
        if (c1 != Integer.MIN_VALUE) b.append(",\"c1\":").append(c1);
        b.append(",\"ba\":[");
        for (int i = 0; i < s.ba.size(); i++) {
            Ncell n = s.ba.get(i);
            Cell c = s.cells.get(n.arfcn);
            b.append(i == 0 ? "" : ",").append("{\"arfcn\":").append(n.arfcn).append(",\"dbm\":").append(fmt(n.dbm));
            if (c != null && c.ci >= 0 && n.arfcn != s.arfcn) b.append(",\"cid\":").append(c.ci).append(",\"lac\":").append(c.lac);
            b.append('}');
        }
        b.append("],\"pagings\":").append(s.pagings);
        if (inCall()) b.append(",\"dedicated\":true");
        row(slot, "gsm_idle_meas", b.toString(), nowMs);
    }

    /** C1 of TS 45.008 §6.4: (RLA − RXLEV_ACCESS_MIN) − max(MS_TXPWR_MAX_CCH − P, 0), P = class 4 GSM900 / class 1 DCS. */
    private static int c1(Sim s) {
        Cell c = s.cells.get(s.arfcn);
        if (c == null || c.accessMin < 0 || c.txMax < 0 || Double.isNaN(s.rxlev)) return Integer.MIN_VALUE;
        int p = dcs(s.arfcn) ? 30 : 33;
        return (int) Math.round(s.rxlev - (c.accessMin - 110) - Math.max(txDbm(s.arfcn, c.txMax) - p, 0));
    }

    private static boolean dcs(int arfcn) { return arfcn >= 512 && arfcn <= 885; }

    /** MS_TXPWR_MAX_CCH power control level to dBm, TS 45.005 §4.1.1. */
    private static int txDbm(int arfcn, int n) {
        if (n < 0) return -1;
        if (dcs(arfcn)) return n <= 15 ? 30 - 2 * n : n == 29 ? 36 : n == 30 ? 34 : 32;
        return n <= 2 ? 39 : 43 - 2 * n;
    }

    private static void lai(Cell c, byte[] r, int p) {
        int a = r[p] & 255, b = r[p + 1] & 255, d = r[p + 2] & 255;
        c.mcc = (a & 15) * 100 + (a >> 4) * 10 + (b & 15);
        c.mnc = (b >> 4) == 15 ? (d & 15) * 10 + (d >> 4) : (d & 15) * 100 + (d >> 4) * 10 + (b >> 4);
        c.lac = u16be(r, p + 3);
    }

    private static void selection(Cell c, byte[] r, int p) {
        c.crh = (r[p] & 255) >> 5;
        c.txMax = r[p] & 31;
        c.acs = (r[p + 1] & 0x80) != 0;
        c.neci = (r[p + 1] & 0x40) != 0;
        c.accessMin = r[p + 1] & 63;
    }

    private static String plmn(Cell c) {
        return c.mcc + "-" + (c.mnc < 10 ? "0" : "") + c.mnc;
    }

    long lastMs(int slot) { return sims[slot].rxMs; }

    /** True while idle measurements of this SIM are fresh. */
    boolean active(int slot, long nowMs) {
        Sim s = sims[slot];
        return s.rxMs != 0 && nowMs - s.rxMs <= FRESH_MS;
    }

    void overview(StringBuilder t, int slot, long nowMs) {
        Sim s = sims[slot];
        if (!active(slot, nowMs)) return;
        Cell c = s.cells.get(s.arfcn);
        t.append("  2G простой ARFCN ").append(s.arfcn);
        if (c != null && c.ci >= 0) t.append(" · ").append(plmn(c)).append(" LAC ").append(c.lac).append(" CID ").append(c.ci);
        t.append('\n').append(String.format(Locale.ROOT, "  RxLev %.0f дБм", s.rxlev));
        int c1 = c1(s);
        if (c1 != Integer.MIN_VALUE) t.append("  C1 ").append(c1);
        if (c != null && c.crh >= 0) t.append("  CRH ").append(2 * c.crh).append(" дБ  мин. доступ ").append(c.accessMin - 110);
        t.append("  пейджинг ").append(s.pagings).append('\n');
        if (!s.ba.isEmpty() && nowMs - s.measMs <= FRESH_MS) {
            List<Ncell> l = new ArrayList<>(s.ba);
            Collections.sort(l, (x, y) -> Double.compare(y.dbm, x.dbm));
            t.append("  Соседи 2G (BA ").append(l.size()).append("):");
            for (int i = 0; i < l.size() && i < 6; i++) {
                Ncell n = l.get(i);
                Cell nc = s.cells.get(n.arfcn);
                t.append(i == 0 ? " " : " | ").append(n.arfcn).append(' ').append(Math.round(n.dbm));
                if (nc != null && nc.ci >= 0 && n.arfcn != s.arfcn) t.append(" CID ").append(nc.ci);
            }
            t.append('\n');
        }
    }

    private void row(int slot, String src, String body, long nowMs) {
        pending.append("{\"source\":\"%SRC%.").append(src).append("\",\"sim\":").append(slot + 1).append(body)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    private static String fmt(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    private static int u16(byte[] r, int o) { return (r[o] & 255) | (r[o + 1] & 255) << 8; }

    private static int u16be(byte[] r, int o) { return (r[o] & 255) << 8 | (r[o + 1] & 255); }
}
