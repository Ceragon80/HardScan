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
    /** Idle camps on a 2G cell (first camp and every reselection) per SIM: proof that the SIM is on GSM. */
    final int[] camps = new int[2];
    /** SIM (0/1) whose CCCH carried the latest immediate assignment, -1 none yet. */
    int iaSlot = -1;
    long mrCount;
    private long lastMrCount;
    private int baWithoutMr;

    /** In a call: a measurement report or the L1 report of the dedicated channel came since the last few BA lists (a
     *  release can be missing from the log). After the handover of 1798171785089 the trace held no more measurement
     *  reports for the 26 s left of the call, while the L1 reports went on to its end. */
    boolean inCall() { return dedicated && baWithoutMr < 3; }
    private final Sim[] sims = { new Sim(), new Sim() };

    /** Receives the size of every LLC frame between LLC and RLC. */
    interface Llc {
        void frame(int slot, boolean uplink, int tlli, int octets, long nowMs);
        /** N(U) of a downlink UI frame. */
        void number(int slot, int sapi, int n, long nowMs);
        /** Blocks the downlink RLC took in order, then sizes of some of them. */
        void delivered(int slot, int blocks, long nowMs);
        void block(int slot, int octets, long nowMs);
    }
    Llc llc;

    GsmIdleScan(RadioEvents events) { this.events = events; }

    static final class Ncell {
        int arfcn;
        double dbm;
    }

    static final class Cell {
        int ci = -1, lac = -1, mcc = -1, mnc = -1, crh = -1, txMax = -1, accessMin = -1;
        int cro = -1, tempOffset, penaltyTime;   // SI3 rest octets, optional selection parameters (TS 44.018 10.5.2.34)
        boolean neci, acs;
        // SI3 control channel description, cell options and RACH control parameters (TS 44.018 10.5.2.11/3/29); -1 = not read
        int bsAgBlksRes = -1, ccchConf = -1, bsPaMfrms = -1, t3212 = -1, rlt = -1, dtx = -1, maxRetrans = -1, txInteger = -1;
        boolean att, pwrc, barred, reNotAllowed;
        /** When SI3 was last read on its own channel; 0 when only the signalling trace had it. */
        long readMs;
    }

    /** One cell of the modem's GSM report 0x803: ARFCN, BSIC, RxLev, and CI/LAC when it has read the cell's BCCH. */
    static final class EmCell {
        int arfcn, bsic, rxlev, ci = -1, lac = -1, mcc = -1, mnc = -1;
    }

    private static final class Sim {
        int arfcn = -1, pagings, immAssign, candidate = -1, candidateCount;
        double rxlev = Double.NaN;
        long rxMs, measMs;
        final Map<Integer, Cell> cells = new HashMap<>();
        final List<Ncell> ba = new ArrayList<>();
        final Map<Integer, Cell> byCi = new HashMap<>();
        List<EmCell> em = new ArrayList<>();
        EmCell emServing;
        Cell traced;
        long tracedMs;
        String tracedGprs;
        long emMs;
        String lastCell = "";
        int blocksSinceEm;
        final Map<String, String> lastSi = new HashMap<>();
        final Map<Integer, java.util.TreeMap<Integer, GsmSysInfo.Si2quater>> si2q = new HashMap<>();
        final Map<Integer, String> gprs = new HashMap<>();
        /** When each neighbour ARFCN entered the modem's list of strongest cells: the T of the C2 penalty timer. */
        final Map<Integer, Long> seenMs = new HashMap<>();
        /** 0x1524 in dedicated mode: C/I (dB), maximum MS power (dBm), two unnamed quality bytes, time. */
        int idleQ = -1, idleQRow = -1;
        long idleQMs = -1;
        int l1Ci = -1, l1MaxDbm = -1, l1Q = -1, l1S = -1;
        long l1Ms = -1;
    }

    private final int[] rlcCount = new int[2];
    /** SIM of the last block count: the blocks themselves bear 0x11c for either SIM (SIM2 in 1798171785089). */
    private int rlcSlot = -1;
    private void downFrame(byte[] r, int len, int slot, long nowMs) {
        int octets = u16(r, 40);
        llc.frame(slot, false, u16(r, 36) | u16(r, 38) << 16, octets, nowMs);
        // The frame itself @60: address, then a UI control field 110xx, N(U) of 9 bits, E, PM (TS 44.064 6.3.4).
        if (octets < 4 || len < 64 || (r[61] & 0xe0) != 0xc0) return;
        int control = (r[61] & 255) << 8 | r[62] & 255;
        // Dummy frames of an idle flow, 43 C0 01 and 2B to the end, have no number of their own.
        if (control == 0xc001 && r[63] == 0x2b) return;
        llc.number(slot, r[60] & 15, control >> 2 & 511, nowMs);
    }
    /**
     * Record type 2: a downlink RLC data block of 0x11c, one octet of flags and the data. Every block with an LLC boundary comes twice,
     * under 0x1d and 0x1b, blocks without one under 0x1c, so 0x1c and 0x1d give each block once.
     */
    void block(byte[] r, int len, long nowMs) {
        int octets = len - 16, rlc = u16(r, 14);
        if (llc == null || octets < 20 || octets > 74 || u16(r, 10) != 0x11c0 || u16(r, 12) != 0 || rlc < 0x11c || rlc > 0x11d) return;
        if (u16(r, 8) != 0x1c && u16(r, 8) != 0x1d) return;
        int slot = rlcSlot >= 0 ? rlcSlot : rlc - 0x11c;
        llc.block(slot, octets, nowMs);
        if (rlcCount[slot] > 0) row(slot, "gsm_rlc_dl", ",\"blocks\":" + rlcCount[slot] + ",\"octets\":" + octets, nowMs);
        rlcCount[slot] = 0;
    }

    void record(byte[] r, int len, long nowMs) {
        if (len < 40 || (r[5] & 255) != 0) return;
        int msg = u16(r, 14), dst = u16(r, 10), src = u16(r, 8);
        if (msg == 0x803 && (src == 0x111 || src == 0x112) && (dst == 0xea || dst == 0xeb) && len >= 32 + 84) { em(r, len, src - 0x111, nowMs); return; }
        // LLC 0x122/0x123: frames from the downlink RLC 0x11c, frames to the uplink one 0x113; TLLI @36, octets in the last field.
        if (msg == 0x1a39 && (dst == 0x122 || dst == 0x123) && src >= 0x11c && src <= 0x11d && len >= 42 && u16(r, 34) == 8 && llc != null)
            downFrame(r, len, dst - 0x122, nowMs);
        // 0x113 → RLC 0x11c, body of 14: @38 blocks in order, @40 number of the first one modulo 588.
        else if (msg == 0x182e && (dst == 0x11c || dst == 0x11d) && src >= 0x113 && src <= 0x114 && len >= 46 && u16(r, 34) == 14 && llc != null) {
            if (u16(r, 40) < 588 && u16(r, 38) > 0 && u16(r, 38) <= 588) { rlcSlot = dst - 0x11c; rlcCount[rlcSlot] = u16(r, 38); llc.delivered(dst - 0x11c, u16(r, 38), nowMs); }
        } else if (msg == 0x12a8 && (src == 0x122 || src == 0x123) && dst >= 0x113 && dst <= 0x114 && len >= 58 && u16(r, 34) == 24 && llc != null)
            llc.frame(src - 0x122, true, u16(r, 36) | u16(r, 38) << 16, u16(r, 56), nowMs);
        if (dst != 0x111 && dst != 0x112) return;
        int slot = dst - 0x111, b = 32;
        Sim s = sims[slot];
        if (msg == 0x1524 && len >= b + 32) {
            // GSM L1 → RR in dedicated mode, 32-byte body: @4/@6 RxLev full/sub (int16, 1/4 dBm) @8/@9 RxQual full/sub
            // @12 u16 maximum MS power (dBm, NSG "MS TxPower 33 dBm") @20 0..24 @21 1 = dedicated @24 C/I (dB) @30 15..29.
            // C/I checked against NSG on cell 47 (Beeline, RxLev −85, RxQual 0): NSG 5.8–6.2 dB, here 5–9 dB on the
            // same cell and level; 3–6 when RxQual is 7, 13–19 after a handover to a near cell. @20 and @30 still unnamed.
            if ((r[b + 21] & 255) != 1 || (r[b + 8] & 255) > 7) return;
            s.l1Ci = r[b + 24] & 255;
            s.l1MaxDbm = u16(r, b + 12);
            s.l1Q = r[b + 20] & 255;
            s.l1S = r[b + 30] & 255;
            s.l1Ms = nowMs;
            baWithoutMr = 0;   // this report comes twice a second only on a dedicated channel
            decoded++;
            row(slot, "gsm_l1_dedicated", ",\"rxlevFullDbm\":" + ((short) u16(r, b + 4)) / 4.0 + ",\"rxlevSubDbm\":" + ((short) u16(r, b + 6)) / 4.0
                + ",\"rxqualFull\":" + (r[b + 8] & 255) + ",\"ciDb\":" + s.l1Ci + ",\"txMaxDbm\":" + s.l1MaxDbm
                + ",\"q20\":" + s.l1Q + ",\"q30\":" + s.l1S, nowMs);
        } else if (msg == 0x1523 && len >= b + 6) {
            int v = (short) u16(r, b + 4);
            if (v == 1 || v == 0) return;
            // @8 u16, 0 on a packet channel: the same scale as @30 of 0x1524, which falls as RxQual rises (six calls, correlation −0.4 … −0.8).
            int q = len >= b + 10 ? u16(r, b + 8) : 0;
            if (q > 0 && q <= 31) { s.idleQ = q; s.idleQMs = nowMs; if (q != s.idleQRow) row(slot, "gsm_idle_quality", ",\"arfcn\":" + s.arfcn + ",\"quality31\":" + q, nowMs); s.idleQRow = q; }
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
            s.blocksSinceEm++;
            boolean emFresh = s.emServing != null && nowMs - s.emMs <= EM_CAMP_MS && s.blocksSinceEm <= EM_CAMP_BLOCKS
                && s.emServing.arfcn == arfcn;
            if (type == 0x21 || type == 0x22 || type == 0x24) { s.pagings++; if (!emFresh) serving(slot, s, arfcn, false, nowMs); }
            else if (type == 0x3f) { s.immAssign++; iaSlot = slot; if (!emFresh) serving(slot, s, arfcn, false, nowMs); }
            else if (type == 0x1b && p + 14 <= len) {
                Cell c = cell(s, arfcn);
                c.ci = u16be(r, p);
                lai(c, r, p + 2);
                selection(c, r, p + 11);
                si3Control(c, r, p + 7);
                rach(c, r, p + 13);
                if (p + 20 <= len) restOctets(c, r, p + 16);
                s.byCi.put(c.ci, c);c.readMs = nowMs;SI3_CACHE.put(key(c), c);
                decoded++;
                if (ch == 5 && arfcn != s.arfcn && s.arfcn >= 0)
                    row(slot, "gsm_bcch_neighbour", ",\"arfcn\":" + arfcn + ",\"plmn\":\"" + plmn(c) + "\",\"lac\":" + c.lac + ",\"cid\":" + c.ci, nowMs);
                else cellRow(slot, s, arfcn, c, nowMs);
            } else if (type == 0x1c && p + 7 <= len) {
                Cell c = cell(s, arfcn);
                lai(c, r, p);
                selection(c, r, p + 5);
                decoded++;
            } else if (ch == 5 || ch == 7) sysInfo(slot, s, arfcn, type, r, p, Math.min(len, o + 23), nowMs);
        }
    }

    /** 0x803 (GSM RR → MMI, ≈ every 2 s per SIM, 6200 bytes, src 0x111 SIM1 / 0x112 SIM2), local body:
     *  @8 serving MCC, MNC, LAC, CI, index (u16 each) | @20 u16 n | @22 n × (MCC, MNC, LAC, CI, index) of neighbours
     *  whose BCCH was read | @82 u16 m | @84 m × (u16 ARFCN, u8 BSIC (0xff unknown), u8 RxLev 0..63, u16 0).
     *  The serving cell is the last entry. 1796842013410: SIM2 512/36 CI 1276 LAC 519 and SIM1 45/58 CI 35397 as in
     *  Android; ARFCN 97 holds BSIC 8 → CI 2641 and BSIC 37 → CI 5552. */
    private void em(byte[] r, int len, int slot, long nowMs) {
        int b = 32, m = u16(r, b + 82), n = u16(r, b + 20);
        if (m == 0 || m > 32 || n > 6 || b + 84 + 6 * m > len) return;
        List<EmCell> l = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            int o = b + 84 + 6 * i;
            EmCell c = new EmCell();
            c.arfcn = u16(r, o);
            c.bsic = r[o + 2] & 255;
            c.rxlev = r[o + 3] & 255;
            if (c.arfcn > 1023 || c.rxlev > 63) return;
            if (c.bsic != 0xff) GsmDed.bsic(c.arfcn, c.bsic);
            l.add(c);
        }
        for (int i = -1; i < n; i++) {
            int o = i < 0 ? b + 8 : b + 22 + 10 * i, idx = u16(r, o + 8);
            if (idx >= m) continue;
            EmCell c = l.get(idx);
            c.mcc = u16(r, o);
            c.mnc = u16(r, o + 2);
            c.lac = u16(r, o + 4);
            c.ci = u16(r, o + 6);
        }
        Sim s = sims[slot];
        s.emServing = l.get(m - 1);
        s.em = l.subList(0, m - 1);
        s.emMs = nowMs;
        java.util.Set<Integer> now = new java.util.HashSet<>();
        for (EmCell c : s.em) { now.add(c.arfcn); if (!s.seenMs.containsKey(c.arfcn)) s.seenMs.put(c.arfcn, nowMs); }
        s.seenMs.keySet().retainAll(now);
        s.blocksSinceEm = 0;
        if (!dedicated && s.emServing.arfcn >= 0) serving(slot, s, s.emServing.arfcn, true, nowMs);
        decoded++;
        EmCell sv = s.emServing;
        StringBuilder t = new StringBuilder(",\"serving\":").append(emJson(s, sv, true, nowMs)).append(",\"neighbours\":[");
        for (int i = 0; i < s.em.size(); i++) t.append(i == 0 ? "" : ",").append(emJson(s, s.em.get(i), false, nowMs));
        t.append(']');
        if (inCall()) t.append(",\"dedicated\":true");
        row(slot, "gsm_idle_cells", t.toString(), nowMs);
    }

    private String emJson(Sim s, EmCell c, boolean serving, long nowMs) {
        StringBuilder t = new StringBuilder("{\"arfcn\":").append(c.arfcn);
        if (c.bsic != 0xff) t.append(",\"bsic\":").append(c.bsic);
        t.append(",\"rxlevDbm\":").append(c.rxlev - 110);
        if (c.ci >= 0) t.append(",\"lac\":").append(c.lac).append(",\"cid\":").append(c.ci);
        int[] k = c12(s, c, serving, nowMs);
        if (k != null) {
            t.append(",\"c1\":").append(k[0]).append(",\"c2\":").append(k[1]);
            if (k[2] > 0) t.append(",\"penaltyLeftS\":").append(k[2]);
        }
        return t.append('}').toString();
    }

    /** C1 and C2 of TS 45.008 §6.4 from the cell's own SI3 (found by CI): {C1, C2, seconds of penalty left}.
     *  C2 = C1 + 2·CRO − 10·TEMPORARY_OFFSET while T < PENALTY_TIME (20·(PT+1) s), T counted from when the neighbour
     *  entered the modem's list of strongest cells; TEMPORARY_OFFSET 7 is infinity (C2 shown as C1 − 70 then).
     *  PENALTY_TIME 31: C2 = C1 − 2·CRO with no timer. The serving cell has no penalty. Without parameters C2 = C1. */
    private int[] c12(Sim s, EmCell e, boolean serving, long nowMs) {
        if (e.ci < 0) return null;
        Cell c = s.byCi.get(e.ci);
        if (c == null || c.accessMin < 0 || c.txMax < 0) return null;
        int p = dcs(e.arfcn) ? 30 : 33;
        int c1 = e.rxlev - c.accessMin - Math.max(txDbm(e.arfcn, c.txMax) - p, 0);
        if (c.cro < 0) return new int[] { c1, c1, 0 };
        if (c.penaltyTime == 31) return new int[] { c1, c1 - 2 * c.cro, 0 };
        int c2 = c1 + 2 * c.cro, left = 0;
        Long since = serving ? null : s.seenMs.get(e.arfcn);
        if (since != null && c.tempOffset > 0) {
            long pt = 20_000L * (c.penaltyTime + 1), t = nowMs - since;
            if (t < pt) { c2 -= c.tempOffset == 7 ? 70 : 10 * c.tempOffset; left = (int) ((pt - t + 999) / 1000); }
        }
        return new int[] { c1, c2, left };
    }

    /** SI3 rest octets: L/H bits against the 0x2b padding; H first = optional selection parameters present:
     *  CBQ(1) CELL_RESELECT_OFFSET(6) TEMPORARY_OFFSET(3) PENALTY_TIME(5). */
    private static void restOctets(Cell c, byte[] r, int p) {
        int bit0 = (r[p] & 255) >> 7;
        if (bit0 == 0) { c.cro = 0; c.tempOffset = 0; c.penaltyTime = 0; return; }   // L: no parameters, C2 = C1
        long v = 0;
        for (int i = 0; i < 4; i++) v = v << 8 | (r[p + i] & 255);
        c.cro = (int) (v >> 24) & 63;              // bits 2..7 (after the H bit and CBQ)
        c.tempOffset = (int) (v >> 21) & 7;
        c.penaltyTime = (int) (v >> 16) & 31;
    }

    /** SI1, SI2, SI2bis, SI2ter, SI2quater, SI13 of the serving cell and of neighbours whose BCCH the modem reads;
     *  one row per new content. end = the 23-octet block after the pseudo length. */
    private void sysInfo(int slot, Sim s, int arfcn, int type, byte[] r, int p, int end, long nowMs) {
        String name, body;
        String key = arfcn + "/" + type;
        if ((type == 0x19 || type == 0x1a || type == 0x02 || type == 0x03) && p + 16 <= end) {
            java.util.TreeSet<Integer> set = new java.util.TreeSet<>();
            String fmt = GsmRrScan.frequencies(r, p, type == 0x03, set);
            if (fmt == null) return;
            name = type == 0x19 ? "si1" : type == 0x1a ? "si2" : type == 0x02 ? "si2bis" : "si2ter";
            if (type == 0x19) GsmDed.cellAllocation(arfcn, set);
            body = ",\"" + (type == 0x19 ? "cellAllocation" : "ba") + "\":" + GsmSysInfo.list(set) + ",\"format\":\"" + fmt + "\"";
            if (type == 0x1a && p + 17 <= end) body += ",\"nccPermitted\":" + (r[p + 16] & 255);
        } else if (type == 0x07 && p + 3 <= end) {
            GsmSysInfo.Si2quater q = GsmSysInfo.si2quater(r, p, end - p);
            if (q == null) return;
            java.util.TreeMap<Integer, GsmSysInfo.Si2quater> m = s.si2q.get(arfcn);
            if (m == null) s.si2q.put(arfcn, m = new java.util.TreeMap<>());
            m.put(q.index, q);
            Cell cc = s.cells.get(arfcn);
            if (cc != null && cc.ci >= 0) {
                String ck = cc.mcc + "-" + cc.mnc + "/" + cc.lac + "/" + cc.ci;
                java.util.TreeMap<Integer, GsmSysInfo.Si2quater> cm = SI2Q_CACHE.get(ck);
                if (cm == null) SI2Q_CACHE.put(ck, cm = new java.util.TreeMap<>());
                cm.put(q.index, q);
            }
            name = "si2quater";
            body = GsmSysInfo.si2quaterJson(q);
            key += "/" + q.index;
        } else if (type == 0x00 && p + 3 <= end) {
            body = GsmSysInfo.si13(r, p, end - p);
            if (body == null) return;
            s.gprs.put(arfcn, body);
            name = "si13";
        } else return;
        decoded++;
        if (body.equals(s.lastSi.get(key))) return;
        s.lastSi.put(key, body);
        row(slot, "gsm_" + name, ",\"arfcn\":" + arfcn + body, nowMs);
    }

    private Cell cell(Sim s, int arfcn) {
        Cell c = s.cells.get(arfcn);
        if (c == null) s.cells.put(arfcn, c = new Cell());
        return c;
    }

    /** 0x803 names the serving cell directly (1796844363451: 512 → 585 → 96 → 512, the same moments as MIPC CID).
     *  Paging still counts when it comes from another ARFCN than the last 0x803 (back from LTE, 0x803 not yet sent:
     *  CSFB to 47 in 1796837839202) or when 0x803 is stale; two consecutive blocks are needed then. */
    private static final long EM_CAMP_MS = 6000;
    /** Same, counted in 0x1395 blocks of this SIM (usually 1–30 between two 0x803; none while the SIM is in LTE). */
    private static final int EM_CAMP_BLOCKS = 60;

    /** Paging and AGCH are read only on the cell the SIM is camped on; a lone block from another ARFCN is not a
     *  reselection (SIM2 in 1796839467224 read one more paging block on 89 after moving to 585). */
    private void serving(int slot, Sim s, int arfcn, boolean fromModem, long nowMs) {
        if (arfcn == s.arfcn) { s.candidate = -1; return; }
        if (!fromModem && s.arfcn >= 0 && (arfcn != s.candidate || ++s.candidateCount < 2)) {
            if (arfcn != s.candidate) { s.candidate = arfcn; s.candidateCount = 1; }
            return;
        }
        s.candidate = -1;
        int old = s.arfcn;
        s.arfcn = arfcn;
        GsmDed.serving(slot, arfcn);
        camps[slot]++;
        Cell c = s.cells.get(arfcn);
        events.add(nowMs, slot, "2G: " + (old < 0 ? "сота" : "перевыбор " + old + " →") + " ARFCN " + arfcn + (c != null && c.ci >= 0 ? " CID " + c.ci : ""));
        row(slot, "gsm_idle_camp", ",\"arfcn\":" + arfcn + (old >= 0 ? ",\"from\":" + old : "") + ",\"by\":\"" + (fromModem ? "rr_report" : "paging") + "\"", nowMs);
    }

    private void cellRow(int slot, Sim s, int arfcn, Cell c, long nowMs) {
        String k = arfcn + "/" + c.ci + "/" + c.lac + "/" + c.crh + "/" + c.accessMin + "/" + c.txMax + "/" + c.cro;
        if (k.equals(s.lastCell) || arfcn != s.arfcn) return;
        s.lastCell = k;
        row(slot, "gsm_idle_cell", ",\"arfcn\":" + arfcn + ",\"plmn\":\"" + plmn(c) + "\",\"lac\":" + c.lac + ",\"cid\":" + c.ci
            + ",\"crhDb\":" + 2 * c.crh + ",\"rxlevAccessMinDbm\":" + (c.accessMin - 110) + ",\"txPwrMaxCchDbm\":" + txDbm(arfcn, c.txMax)
            + ",\"neci\":" + c.neci + ",\"acs\":" + c.acs
            + (c.t3212 >= 0 ? ",\"t3212Deci\":" + c.t3212 + ",\"att\":" + c.att + ",\"bsAgBlksRes\":" + c.bsAgBlksRes
                + ",\"ccchConf\":" + c.ccchConf + ",\"bsPaMfrms\":" + c.bsPaMfrms + ",\"pwrc\":" + c.pwrc + ",\"dtx\":" + c.dtx
                + ",\"radioLinkTimeout\":" + c.rlt : "")
            + (c.maxRetrans >= 0 ? ",\"maxRetrans\":" + c.maxRetrans + ",\"txInteger\":" + c.txInteger
                + ",\"cellBarred\":" + c.barred + ",\"reestablishAllowed\":" + !c.reNotAllowed : "")
            + (c.cro >= 0 ? ",\"croDb\":" + 2 * c.cro + ",\"tempOffsetDb\":" + 10 * c.tempOffset + (c.penaltyTime == 31 ? ",\"croNegative\":true" : ",\"penaltyTimeS\":" + (20 * c.penaltyTime + 20)) : ""), nowMs);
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
    static int txDbm(int arfcn, int n) {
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

    private static final int[] TX_INTEGER = {3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 16, 20, 25, 32, 50};

    /** Control channel description (3 octets) and BCCH cell options (1 octet) of SI3. */
    private static void si3Control(Cell c, byte[] r, int p) {
        int a = r[p] & 255, b = r[p + 1] & 255, o = r[p + 3] & 255;
        c.att = (a & 0x40) != 0;
        c.bsAgBlksRes = (a >> 3) & 7;
        c.ccchConf = a & 7;
        c.bsPaMfrms = (b & 7) + 2;
        c.t3212 = r[p + 2] & 255;
        c.pwrc = (o & 0x40) != 0;
        c.dtx = (o >> 4) & 3;
        c.rlt = 4 * ((o & 15) + 1);
    }

    /** RACH control parameters, first octet (access classes are not kept). */
    private static void rach(Cell c, byte[] r, int p) {
        int a = r[p] & 255;
        c.maxRetrans = new int[]{1, 2, 4, 7}[a >> 6];
        c.txInteger = TX_INTEGER[(a >> 2) & 15];
        c.barred = (a & 2) != 0;
        c.reNotAllowed = (a & 1) != 0;
    }

    private static String plmn(Cell c) {
        return c.mcc + "-" + (c.mnc < 10 ? "0" : "") + c.mnc;
    }

    long lastMs(int slot) { return sims[slot].rxMs; }

    /** SI3 as the signalling trace carries it, without an ARFCN: identified by the CI and LAC inside. p: after the message type. */
    void si3(int slot, byte[] r, int p, int end, long nowMs) {
        if (p + 14 > end) return;
        Cell c = new Cell();
        c.ci = u16be(r, p);
        lai(c, r, p + 2);
        si3Control(c, r, p + 7);
        selection(c, r, p + 11);
        rach(c, r, p + 13);
        if (p + 20 <= end) restOctets(c, r, p + 16);
        Sim s = sims[slot];
        if (s.traced == null || s.traced.ci != c.ci || s.traced.lac != c.lac) s.tracedGprs = null;
        s.traced = c;
        SI3_CACHE.put(key(c), c);
        s.tracedMs = nowMs;
    }

    /** SI13 has no identity of its own: taken for the cell whose SI3 was read just before it. */
    void si13(int slot, byte[] r, int p, int end, long nowMs) {
        Sim s = sims[slot];
        if (s.traced != null && nowMs - s.tracedMs <= 2000) s.tracedGprs = GsmSysInfo.si13(r, p, end - p);
    }

    /** Quality of the reception in idle mode, 1 … 31, the more the better; −1 unknown. */
    int idleQuality(int slot, long nowMs) { Sim s = sims[slot]; return s.idleQMs >= 0 && nowMs >= s.idleQMs && nowMs - s.idleQMs <= 15000 ? s.idleQ : -1; }

    /** SI3 of the cells read while the app runs: the phone does not read it again when a recording starts on the same cell. */
    private static final Map<String, Cell> SI3_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static String key(Cell c) { return c.mcc + "-" + c.mnc + "/" + c.lac + "/" + c.ci; }
    Cell knownCell(int mcc, int mnc, int lac, int ci) { return SI3_CACHE.get(mcc + "-" + mnc + "/" + lac + "/" + ci); }

    /** Parameters of the serving 2G cell of this SIM, or null while its SI3 has not been read. */
    Cell servingCell(int slot, int ci, int lac) {
        Sim s = sims[slot];
        Cell c = s.byCi.get(ci);
        if (c != null && c.lac == lac) return c;
        return s.traced != null && s.traced.ci == ci && s.traced.lac == lac ? s.traced : null;
    }

    /** Identity from the modem's own GSM report 0x803: {ci, lac, mcc, mnc}, or null. */
    int[] servingIdentity(int slot, long nowMs) {
        Sim s = sims[slot];
        EmCell c = s.emServing;
        return c == null || c.ci < 0 || nowMs - s.emMs > FRESH_MS ? null : new int[] {c.ci, c.lac, c.mcc, c.mnc, c.arfcn, c.bsic};
    }

    /** The same from SI3 read on this channel since the phone came to the cell: 0x803 is silent while the SIM is not registered. */
    int[] readIdentity(int slot, int arfcn, int bsic, long since) {
        Cell c = sims[slot].cells.get(arfcn);
        return c == null || c.ci < 0 || since < 0 || c.readMs == 0 || c.readMs < since ? null : new int[] {c.ci, c.lac, c.mcc, c.mnc, arfcn, bsic};
    }

    /** JSON fields of SI13 of a cell, or null. */
    String gprs(int slot, int arfcn, Cell cell) {
        Sim s = sims[slot];
        String own = s.gprs.get(arfcn);
        return own != null ? own : cell != null && cell == s.traced ? s.tracedGprs : null;
    }

    /** Cells of 0x803 with calculated C1 and C2; the serving one first. */
    List<EmGsmScan.Cell> screenCells(int slot, long nowMs) {
        List<EmGsmScan.Cell> l = new ArrayList<>();
        Sim s = sims[slot];
        if (s.emServing == null || nowMs - s.emMs > FRESH_MS) return l;
        for (int i = -1; i < s.em.size(); i++) {
            EmCell e = i < 0 ? s.emServing : s.em.get(i);
            EmGsmScan.Cell c = new EmGsmScan.Cell();
            c.arfcn = e.arfcn; c.dbm = e.rxlev - 110; c.bsic = e.bsic == 0xff ? -1 : e.bsic;
            int[] k = inCall() ? null : c12(s, e, i < 0, nowMs);
            if (k != null) { c.c1 = k[0]; c.c2 = k[1]; }
            l.add(c);
        }
        return l;
    }

    /** Search threshold for 3G and its offset from SI2quater of a cell: {Qsearch_I, FDD_Qoffset}, null when not read. */
    String[] search(int slot, int arfcn) {
        java.util.TreeMap<Integer, GsmSysInfo.Si2quater> q = sims[slot].si2q.get(arfcn);
        String[] out = new String[2];
        if (q != null) for (GsmSysInfo.Si2quater x : q.values()) {
            if (x.qsearchI >= 0) out[0] = GsmSysInfo.qsearch(x.qsearchI);
            if (x.fddQoffset >= 0) out[1] = GsmSysInfo.fddQoffset(x.fddQoffset);
        }
        return out;
    }

    /** True while idle measurements of this SIM are fresh. */
    boolean active(int slot, long nowMs) {
        Sim s = sims[slot];
        return s.rxMs != 0 && nowMs - s.rxMs <= FRESH_MS;
    }

    /** C/I of the dedicated channel (0x1524) while fresh, else RadioState.NONE. */
    /** BCCH ARFCN of the cell the SIM camped on before the call (-1 when unknown). */
    int campArfcn(int slot) { return sims[slot].arfcn; }

    int dedicatedCi(int slot, long nowMs) {
        Sim s = sims[slot];
        // Zero stands for "not measured yet" in the first seconds of a call.
        return s.l1Ms >= 0 && nowMs - s.l1Ms <= FRESH_MS && s.l1Ci > 0 ? s.l1Ci : RadioState.NONE;
    }

    /** The SIM's idle GSM cell for the graphic screen. */
    void fill(RadioState.Sim m, int slot, long nowMs) {
        Sim s = sims[slot];
        if (!active(slot, nowMs)) return;
        if (m.lte() && m.rsrp != RadioState.NONE) return;
        m.tech = "2G";
        m.rrc = s.l1Ms >= 0 && nowMs - s.l1Ms <= FRESH_MS ? "разговор" : "простой";
        m.earfcn = s.arfcn;
        Cell c = s.cells.get(s.arfcn);
        EmCell es = s.emServing != null && s.emServing.arfcn == s.arfcn ? s.emServing : null;
        if (c != null && c.ci >= 0) { m.plmn = RadioState.operator(c.mcc, c.mnc); m.cell = "LAC " + c.lac + " · CID " + c.ci; }
        else if (es != null && es.ci >= 0) { m.plmn = RadioState.operator(es.mcc, es.mnc); m.cell = "LAC " + es.lac + " · CID " + es.ci; }
        if (!Double.isNaN(s.rxlev)) m.rxlev = (int) Math.round(s.rxlev);
        int c1 = c1(s);
        if (c1 != Integer.MIN_VALUE) m.c1 = c1;
        if (s.l1Ms >= 0 && nowMs - s.l1Ms <= FRESH_MS && s.l1Ci > 0) m.ci = s.l1Ci;
    }

    void overview(StringBuilder t, int slot, long nowMs) {
        Sim s = sims[slot];
        if (!active(slot, nowMs)) return;
        Cell c = s.cells.get(s.arfcn);
        t.append("  2G простой ARFCN ").append(s.arfcn);
        EmCell es = s.emServing != null && s.emServing.arfcn == s.arfcn ? s.emServing : null;
        if (c != null && c.ci >= 0) t.append(" · ").append(plmn(c)).append(" LAC ").append(c.lac).append(" CID ").append(c.ci);
        else if (es != null && es.ci >= 0) t.append(" · ").append(es.mcc).append('-').append(es.mnc < 10 ? "0" : "").append(es.mnc).append(" LAC ").append(es.lac).append(" CID ").append(es.ci);
        t.append('\n').append(String.format(Locale.ROOT, "  RxLev %.0f дБм", s.rxlev));
        int c1 = c1(s);
        if (c1 != Integer.MIN_VALUE) t.append("  C1 ").append(c1);
        if (c != null && c.crh >= 0) t.append("  CRH ").append(2 * c.crh).append(" дБ  мин. доступ ").append(c.accessMin - 110);
        if (c != null && c.cro > 0 || c != null && c.tempOffset > 0)
            t.append("  CRO ").append(c.penaltyTime == 31 ? "−" : "+").append(2 * c.cro).append(" дБ")
                .append(c.penaltyTime == 31 ? "" : c.tempOffset > 0 ? ", штраф " + (c.tempOffset == 7 ? "∞" : 10 * c.tempOffset + " дБ") + " на " + (20 * c.penaltyTime + 20) + " с" : "");
        t.append("  пейджинг ").append(s.pagings).append('\n');
        if (c != null && c.t3212 >= 0)
            t.append("  T3212 ").append(c.t3212).append(" × 6 мин · BS_AG_BLKS_RES ").append(c.bsAgBlksRes).append(" · BS_PA_MFRMS ")
                .append(c.bsPaMfrms).append(" · CCCH ").append(c.ccchConf).append(" · RLT ").append(c.rlt)
                .append(" · RACH: повторов ").append(c.maxRetrans).append(", Tx-integer ").append(c.txInteger)
                .append(c.barred ? " · сота закрыта (CBA)" : " · доступ открыт").append(c.neci ? " · NECI" : "").append(c.reNotAllowed ? " · без восстановления" : "").append('\n');
        if (s.l1Ms >= 0 && nowMs - s.l1Ms <= FRESH_MS)
            t.append("  Разговор: C/I ").append(s.l1Ci).append(" дБ · мощность телефона макс. ").append(s.l1MaxDbm)
                .append(" дБм · L1 q ").append(s.l1Q).append("/24, s ").append(s.l1S).append(" (q и s — без названия)\n");
        java.util.TreeMap<Integer, GsmSysInfo.Si2quater> q = s.si2q.get(s.arfcn);
        if (q != null) {
            StringBuilder e = new StringBuilder();
            for (GsmSysInfo.Si2quater x : q.values())
                for (GsmSysInfo.Eutran g : x.eutran) {
                    e.append(e.length() == 0 ? "" : " | ");
                    for (int i = 0; i < g.earfcn.size(); i++) e.append(i == 0 ? "" : ",").append(g.earfcn.get(i));
                    if (g.priority >= 0) e.append(" P").append(g.priority);
                    e.append(" порог ").append(g.threshHigh).append(" дБ");
                }
            if (e.length() > 0) t.append("  LTE из 2G: ").append(e).append('\n');
            String u = utranText(q);
            if (!u.isEmpty()) t.append(u);
        }
        String g = s.gprs.get(s.arfcn);
        if (g != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"rac\":(\\d+).*\"nmo\":\"([^\"]+)\".*\"egprs\":(\\w+),\"dtm\":(\\w+)").matcher(g);
            java.util.regex.Matcher tm = java.util.regex.Pattern.compile("\"t3168Ms\":(\\d+),\"t3192Ms\":(\\d+)").matcher(g);
            String timers = tm.find() ? " · T3168 " + tm.group(1) + " мс, T3192 " + tm.group(2) + " мс" : "";
            if (m.find()) t.append("  GPRS: RAC ").append(m.group(1)).append(" · NMO ").append(m.group(2)).append(m.group(3).equals("true") ? " · EDGE" : "")
                .append(m.group(4).equals("true") ? " · DTM" : "").append(timers).append('\n');
        }
        if (s.emServing != null && nowMs - s.emMs <= FRESH_MS) {
            EmCell sv = s.emServing;
            int[] k = c12(s, sv, true, nowMs);
            t.append("  BSIC ").append(sv.bsic == 0xff ? "?" : String.valueOf(sv.bsic)).append(k != null ? "  C2 " + k[1] : "").append('\n');
            List<EmCell> l = new ArrayList<>(s.em);
            Collections.sort(l, (x, y) -> y.rxlev - x.rxlev);
            t.append("  Соседи 2G:");
            for (int i = 0; i < l.size() && i < 6; i++) {
                EmCell n = l.get(i);
                int[] kn = c12(s, n, false, nowMs);
                t.append(i == 0 ? " " : " | ").append(n.arfcn).append('/').append(n.bsic == 0xff ? "?" : String.valueOf(n.bsic)).append(' ').append(n.rxlev - 110);
                if (kn != null) t.append(" C2 ").append(kn[1]).append(kn[2] > 0 ? " (штраф ещё " + kn[2] + " с)" : "");
                if (n.ci >= 0) t.append(" CID ").append(n.ci);
            }
            t.append('\n');
        } else if (!s.ba.isEmpty() && nowMs - s.measMs <= FRESH_MS) {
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

    /** 3G neighbours of SI2quater (all instances): UARFCN with PSCs and priority, then the 3G measurement parameters. */
    static String utranText(java.util.TreeMap<Integer, GsmSysInfo.Si2quater> q) {
        List<Integer> freqs = new ArrayList<>();
        Map<Integer, List<Integer>> psc = new java.util.LinkedHashMap<>();
        java.util.TreeMap<Integer, int[]> prio = new java.util.TreeMap<>();
        GsmSysInfo.Si2quater meas = null, dflt = null, rel5 = null;
        for (GsmSysInfo.Si2quater x : q.values()) {
            for (GsmSysInfo.Utran u : x.utran) {
                if (!freqs.contains(u.uarfcn)) freqs.add(u.uarfcn);
                List<Integer> l = psc.get(u.uarfcn);
                if (l == null) psc.put(u.uarfcn, l = new ArrayList<>());
                for (int v : u.cells) if (!l.contains(v & 511)) l.add(v & 511);
            }
            for (int f : x.utranFdd) if (!freqs.contains(f)) freqs.add(f);
            prio.putAll(x.utranPrio);
            if (x.fddQoffset >= 0) meas = x;
            if (x.qsearchI >= 0 && meas == null) meas = x;
            if (x.utranPriority >= 0) dflt = x;
            if (x.fddQminOffset >= 0) rel5 = x;
        }
        if (freqs.isEmpty() && dflt == null) return "";
        StringBuilder t = new StringBuilder("  3G из 2G:");
        for (int i = 0; i < freqs.size(); i++) {
            int f = freqs.get(i);
            t.append(i == 0 ? " " : " | ").append(f);
            List<Integer> l = psc.get(f);
            if (l != null && !l.isEmpty()) {
                Collections.sort(l);
                t.append(" PSC ");
                for (int k = 0; k < l.size(); k++) t.append(k == 0 ? "" : ",").append(l.get(k));
            }
            int[] v = prio.get(i);
            if (v != null) {
                if (v[0] >= 0) t.append(" P").append(v[0]);
                t.append(" порог ").append(v[1]).append(" дБ");
                if (v[3] != Integer.MIN_VALUE) t.append(" мин. ").append(v[3]).append(" дБм");
            }
        }
        if (dflt != null) t.append(freqs.isEmpty() ? " " : " · ").append("по умолчанию P").append(dflt.utranPriority).append(" порог ")
            .append(dflt.utranThresh).append(" дБ, мин. ").append(dflt.utranQrxlevmin).append(" дБм");
        t.append('\n');
        if (meas != null) {
            t.append("  Поиск 3G: Qsearch_I ").append(GsmSysInfo.qsearch(meas.qsearchI));
            if (meas.fddQoffset >= 0) t.append(" · FDD_Qoffset ").append(GsmSysInfo.fddQoffset(meas.fddQoffset)).append(" · FDD_Qmin ")
                .append(GsmSysInfo.FDD_QMIN[meas.fddQmin]).append(" дБ · отчёт ").append(meas.fddRepQuant == 0 ? "RSCP" : "Ec/No");
            if (rel5 != null) t.append(" · FDD_RSCPmin ").append(-114 + 2 * rel5.fddRscpMin).append(" дБм");
            t.append('\n');
        }
        return t.toString();
    }

    private void row(int slot, String src, String body, long nowMs) {
        pending.append("{\"source\":\"%SRC%.").append(src).append("\",\"sim\":").append(slot + 1).append(body)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    int servingArfcn(int slot) { return sims[slot].arfcn; }

    int servingCid(int slot) {
        Sim s = sims[slot];
        if (s.emServing != null && s.emServing.arfcn == s.arfcn && s.emServing.ci >= 0) return s.emServing.ci;
        Cell c = s.cells.get(s.arfcn);
        return c != null ? c.ci : -1;
    }

    /** Serving RxLev in dBm: 0x1523 when present, else the RxLev of 0x803. NaN when unknown. */
    double servingDbm(int slot) {
        Sim s = sims[slot];
        if (!Double.isNaN(s.rxlev)) return s.rxlev;
        return s.emServing != null && s.emServing.arfcn == s.arfcn ? s.emServing.rxlev - 110 : Double.NaN;
    }

    /** SI2quater of every cell read while the app runs, by "mcc-mnc/lac/ci": a later recording on the same cell
     *  may miss parts (1796846392604 read 1 of 3 parts of cell 48; the part with 1724 was read in 1796842013410). */
    static final Map<String, java.util.TreeMap<Integer, GsmSysInfo.Si2quater>> SI2Q_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    /** True when the last {@link #eutran} answer came from {@link #SI2Q_CACHE}. */
    boolean eutranFromCache;

    /** SI2quater entry of 2G cell {@code arfcn} that lists {@code earfcn}; null when not listed or not read. */
    GsmSysInfo.Eutran eutran(int slot, int arfcn, int earfcn) {
        eutranFromCache = false;
        GsmSysInfo.Eutran e = find(sims[slot].si2q.get(arfcn), earfcn);
        if (e != null) return e;
        Cell c = sims[slot].cells.get(arfcn);
        if (c == null || c.ci < 0) return null;
        e = find(SI2Q_CACHE.get(c.mcc + "-" + c.mnc + "/" + c.lac + "/" + c.ci), earfcn);
        eutranFromCache = e != null;
        return e;
    }

    private static GsmSysInfo.Eutran find(java.util.TreeMap<Integer, GsmSysInfo.Si2quater> m, int earfcn) {
        if (m == null) return null;
        for (GsmSysInfo.Si2quater q : m.values()) for (GsmSysInfo.Eutran e : q.eutran) if (e.earfcn.contains(earfcn)) return e;
        return null;
    }

    boolean si2quaterRead(int slot, int arfcn) { return sims[slot].si2q.containsKey(arfcn); }

    /** "read/total" instances of SI2quater of this cell, e.g. "1/3", this recording first, else the cache (then
     *  prefixed "cache:"); null when none read. */
    String si2quaterParts(int slot, int arfcn) {
        java.util.TreeMap<Integer, GsmSysInfo.Si2quater> m = sims[slot].si2q.get(arfcn);
        String pre = "";
        Cell c = sims[slot].cells.get(arfcn);
        if ((m == null || m.isEmpty()) && c != null && c.ci >= 0) { m = SI2Q_CACHE.get(c.mcc + "-" + c.mnc + "/" + c.lac + "/" + c.ci); pre = "cache:"; }
        return m == null || m.isEmpty() ? null : pre + m.size() + "/" + (m.firstEntry().getValue().count + 1);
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
