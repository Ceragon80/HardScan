package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * GSM system information read on BCCH (TS 44.018): SI1 (cell allocation), SI2/SI2bis/SI2ter (BA list of idle mode),
 * SI2quater (priorities, 3G and LTE neighbour frequencies for reselection from 2G) and SI13 (GPRS: RAC, NMO, EGPRS,
 * DTM). Checked on 1796839467224 / 1796842013410: the SI2+SI2bis+SI2ter lists equal the frequencies the modem measures
 * (0x1520); SI2quater of Beeline cells lists EARFCN 525, 1575, 1724, 3250, 3623, all seen as LTE cells.
 */
final class GsmSysInfo {
    private GsmSysInfo() {}

    /** Bit reader for rest octets; throws at the end so that a wrong branch cannot produce values. */
    static final class Csn {
        private final byte[] r;
        private final int start, bits;
        int p;

        Csn(byte[] r, int start, int len) { this.r = r; this.start = start; this.bits = len * 8; }

        int get(int n) {
            if (p + n > bits) throw new IndexOutOfBoundsException();
            int x = 0;
            for (int i = 0; i < n; i++, p++) x = x << 1 | (r[start + p / 8] >> (7 - p % 8) & 1);
            return x;
        }

        boolean opt() { return get(1) == 1; }

        /** CSN.1 L/H: H when the bit differs from the 0x2b padding at this position. */
        boolean high() {
            int pad = 0x2b >> (7 - p % 8) & 1;
            return get(1) != pad;
        }
    }

    static final class Eutran implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        final List<Integer> earfcn = new ArrayList<>();
        int priority = -1, threshHigh, threshLow = -1, qrxlevmin = Integer.MIN_VALUE;
    }

    static final class Si2quater implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        int index, count, geranPriority = -1, threshPrioSearch = -1, threshGsmLow = -1, qsearchI = -1;
        final List<Eutran> eutran = new ArrayList<>();
        final List<Integer> utranFdd = new ArrayList<>();
        int utranPriority = -1;
        /** UTRAN FDD neighbours of this instance; index of the first one in the cell's 3G neighbour list. */
        List<Utran> utran = new ArrayList<>();
        int indexStart3g;
        int fddQoffset = -1, fddRepQuant = -1, fddQmin = -1, fddQminOffset = -1, fddRscpMin = -1;
        int utranThresh = -1, utranQrxlevmin = Integer.MIN_VALUE;
        /** Repeated UTRAN priority parameters: 3G list index → {priority or -1, THRESH high dB, low dB or -1, QRXLEVMIN dBm or MIN}. */
        java.util.TreeMap<Integer, int[]> utranPrio = new java.util.TreeMap<>();

        /** A cache file written before 1.47 lacks the 3G fields: give them their "absent" values, not 0/null. */
        private void readObject(java.io.ObjectInputStream in) throws java.io.IOException, ClassNotFoundException {
            utran = new ArrayList<>();
            utranPrio = new java.util.TreeMap<>();
            fddQoffset = fddRepQuant = fddQmin = fddQminOffset = fddRscpMin = utranThresh = -1;
            utranQrxlevmin = Integer.MIN_VALUE;
            in.defaultReadObject();
        }
    }

    /** One UTRAN FDD frequency of SI2quater: UARFCN and its cells, each 10-bit value = diversity (bit 10) + PSC. */
    static final class Utran implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        int uarfcn;
        final List<Integer> cells = new ArrayList<>();
    }

    /** FDD_CELL_INFORMATION (TS 44.018 9.1.54): n W fields of 10,9,9,8,8,8,8,7… bits decoded with the range 1024
     *  tree of Annex J; FDD_Indic0 adds the value 0. Values 1..1023 = (diversity bit << 9) | primary scrambling code. */
    static List<Integer> fddCells(Csn b, boolean indic0, int n) {
        List<Integer> out = new ArrayList<>();
        if (indic0) out.add(0);
        int[] w = new int[n + 1];
        for (int k = 1; k <= n; k++) w[k] = b.get(10 - (31 - Integer.numberOfLeadingZeros(k)));
        for (int k = 1; k <= n && w[k] != 0; k++) {
            int idx = k, j = Integer.highestOneBit(k), v = w[idx];
            while (idx > 1) {
                if (2 * idx < 3 * j) { idx -= j / 2; v = Math.floorMod(v + w[idx] - 1024 / j - 1, 2 * 1024 / j - 1) + 1; }
                else { idx -= j; v = Math.floorMod(v + w[idx] - 1, 2 * 1024 / j - 1) + 1; }
                j /= 2;
            }
            out.add(v);
        }
        return out;
    }

    /** FDD_Qmin (TS 45.008 9): Ec/No threshold in dB. */
    static final int[] FDD_QMIN = { -20, -6, -18, -8, -16, -10, -14, -12 };

    /** FDD_Qoffset: 0 = always, else −28…+28 dB in steps of 4. */
    static String fddQoffset(int v) { return v == 0 ? "всегда" : (-32 + 4 * v) + " дБ"; }

    /** Qsearch_I: search 3G when RxLev is below (0..6) or above (8..14) the level, always (7) or never (15). */
    static String qsearch(int v) {
        return v < 7 ? "ниже " + (-98 + 4 * v) + " дБм" : v == 7 ? "всегда" : v < 15 ? "выше " + (-78 + 4 * (v - 8)) + " дБм" : "никогда";
    }

    private static final int[] P_FDD = { 0, 10, 19, 28, 36, 44, 52, 60, 67, 74, 81, 88, 95, 102, 109, 116, 122 };
    private static final int[] P_TDD = { 0, 9, 17, 25, 32, 39, 46, 53, 59, 65, 71, 77, 83, 89, 95, 101, 106, 111, 116, 121, 126 };

    private static void thresholds(Csn b) {
        for (int i = 0; i < 2; i++)
            if (b.opt()) { b.get(3); if (b.opt()) b.get(6); if (b.opt()) b.get(3); }
    }

    /** SI2quater rest octets (TS 44.018 10.5.2.33b), up to the Rel-8 E-UTRAN neighbour cells. Null when it does not
     *  parse. The GPRS E-UTRAN measurement parameters sit between the E-UTRAN measurement parameters and the
     *  neighbour list; without them the EARFCN list of Beeline's SI2quater did not line up. */
    static Si2quater si2quater(byte[] r, int p, int len) {
        Csn b = new Csn(r, p, len);
        Si2quater q = new Si2quater();
        try {
            b.get(3);                       // BA_IND, 3G_BA_IND, MP_CHANGE_MARK
            q.index = b.get(4);
            q.count = b.get(4);
            if (b.opt()) b.get(3);          // Measurement parameters
            if (b.opt())                    // GPRS real time difference
                for (int size = 6; size <= 12; size += 6)
                    if (b.opt()) {
                        if (b.opt()) b.get(5);
                        do { while (b.get(1) == 0) b.get(size); } while (b.get(1) == 0);
                    }
            if (b.opt()) { if (b.opt()) b.get(5); b.get(6); int n = b.get(7); for (int i = 0; i < n; i++) b.get(7); }
            if (b.opt()) b.get(b.get(7));   // GPRS report priority
            if (b.opt()) {                  // GPRS measurement parameters
                if (b.opt()) b.get(2);
                if (b.opt()) b.get(2);
                b.get(2);
                for (int i = 0; i < 5; i++) if (b.opt()) b.get(6);
            }
            if (b.opt()) { b.get(2); if (b.opt()) b.get(9); }   // NC measurement parameters
            if (b.opt()) b.get(b.get(8) + 1);                  // extension
            if (b.opt()) {                                     // 3G neighbour cell description
                if (b.opt()) q.indexStart3g = b.get(7);
                if (b.opt()) b.get(7);
                if (b.opt()) {
                    if (b.opt()) b.get(3);
                    while (b.opt()) {
                        if (b.get(1) != 0) return null;
                        Utran u = new Utran();
                        u.uarfcn = b.get(14);
                        q.utranFdd.add(u.uarfcn);
                        boolean indic0 = b.get(1) == 1;
                        int n = b.get(5);
                        if (n > 16) return null;
                        int at = b.p;
                        u.cells.addAll(fddCells(b, indic0, n));
                        b.p = at + P_FDD[n];
                        q.utran.add(u);
                    }
                }
                if (b.opt()) {
                    if (b.opt()) b.get(1);
                    while (b.opt()) {
                        if (b.get(1) != 0) return null;
                        b.get(15);
                        int n = b.get(5);
                        b.get(n < P_TDD.length ? P_TDD[n] : 0);
                    }
                }
            }
            if (b.opt()) {                                     // 3G measurement parameters
                q.qsearchI = b.get(4);
                b.get(1);
                if (b.opt()) { q.fddQoffset = b.get(4); q.fddRepQuant = b.get(1); b.get(2); q.fddQmin = b.get(3); }
                if (b.opt()) b.get(6);
            }
            if (b.opt()) {                                     // GPRS 3G measurement parameters
                b.get(5);
                if (b.opt()) b.get(3);
                if (b.opt()) b.get(6);
                if (b.opt()) b.get(2);
                if (b.opt()) b.get(6);
            }
            if (!b.high()) return q;                           // Rel-5
            if (b.opt()) { q.fddQminOffset = b.get(3); q.fddRscpMin = b.get(4); }
            if (b.opt()) { if (b.opt()) b.get(6); }
            if (!b.high()) return q;                           // Rel-6
            b.get(1);
            if (!b.high()) return q;                           // Rel-7
            if (b.opt()) b.get(6);
            if (b.opt()) b.get(6);
            if (!b.high()) return q;                           // Rel-8
            if (b.opt()) {                                     // priority and E-UTRAN parameters
                if (b.opt()) { q.geranPriority = b.get(3); q.threshPrioSearch = b.get(4); q.threshGsmLow = b.get(4); b.get(4); }
                if (b.opt()) {                                 // 3G priority parameters
                    b.get(2);
                    if (b.opt()) { q.utranPriority = b.get(3); q.utranThresh = 2 * b.get(5); q.utranQrxlevmin = -119 + 2 * b.get(5); }
                    while (b.opt()) {
                        List<Integer> idx = new ArrayList<>();
                        while (b.opt()) idx.add(b.get(5));
                        int[] v = { -1, 0, -1, Integer.MIN_VALUE };
                        if (b.opt()) v[0] = b.get(3);
                        v[1] = 2 * b.get(5);
                        if (b.opt()) v[2] = 2 * b.get(5);
                        if (b.opt()) v[3] = -119 + 2 * b.get(5);
                        for (int x : idx) q.utranPrio.put(x, v);
                    }
                }
                if (b.opt()) {                                 // E-UTRAN parameters
                    b.get(3);                                  // CCN_ACTIVE, Start, Stop
                    if (b.opt()) {                             // E-UTRAN measurement parameters
                        b.get(7);
                        if (b.get(1) == 0) thresholds(b);
                        else { if (b.opt()) b.get(6); if (b.opt()) b.get(6); b.get(1); }
                    }
                    if (b.opt()) { b.get(7); thresholds(b); }  // GPRS E-UTRAN measurement parameters
                    while (b.opt()) {
                        Eutran e = new Eutran();
                        while (b.opt()) { e.earfcn.add(b.get(16)); if (b.opt()) b.get(3); }
                        if (e.earfcn.isEmpty()) return null;
                        if (b.opt()) e.priority = b.get(3);
                        e.threshHigh = 2 * b.get(5);
                        if (b.opt()) e.threshLow = 2 * b.get(5);
                        if (b.opt()) e.qrxlevmin = -140 + 2 * b.get(5);
                        q.eutran.add(e);
                    }
                }
            }
            return q;
        } catch (IndexOutOfBoundsException end) {
            return q.eutran.isEmpty() && q.utranFdd.isEmpty() ? null : q;
        }
    }

    static String si2quaterJson(Si2quater q) {
        StringBuilder t = new StringBuilder(",\"index\":").append(q.index).append(",\"count\":").append(q.count);
        if (q.geranPriority >= 0) t.append(",\"geranPriority\":").append(q.geranPriority).append(",\"threshPrioritySearch\":").append(q.threshPrioSearch)
            .append(",\"threshGsmLow\":").append(q.threshGsmLow);
        if (q.qsearchI >= 0) t.append(",\"qsearchI\":").append(q.qsearchI);
        if (!q.utranFdd.isEmpty()) t.append(",\"utranFdd\":").append(q.utranFdd);
        if (q.utranPriority >= 0) t.append(",\"utranPriority\":").append(q.utranPriority).append(",\"utranThreshDb\":").append(q.utranThresh)
            .append(",\"utranQrxlevminDbm\":").append(q.utranQrxlevmin);
        if (!q.utran.isEmpty()) {
            t.append(",\"utran\":[");
            for (int i = 0; i < q.utran.size(); i++) {
                Utran u = q.utran.get(i);
                t.append(i == 0 ? "" : ",").append("{\"uarfcn\":").append(u.uarfcn).append(",\"psc\":[");
                for (int k = 0; k < u.cells.size(); k++) t.append(k == 0 ? "" : ",").append(u.cells.get(k) & 511);
                t.append("]}");
            }
            t.append("],\"indexStart3g\":").append(q.indexStart3g);
        }
        if (q.fddQoffset >= 0) t.append(",\"fddQoffset\":\"").append(fddQoffset(q.fddQoffset)).append("\",\"fddQminDb\":").append(FDD_QMIN[q.fddQmin])
            .append(",\"fddRepQuant\":\"").append(q.fddRepQuant == 0 ? "RSCP" : "Ec/No").append('"');
        if (q.fddQminOffset >= 0) t.append(",\"fddQminOffsetDb\":").append(2 * q.fddQminOffset).append(",\"fddRscpMinDbm\":").append(-114 + 2 * q.fddRscpMin);
        if (!q.utranPrio.isEmpty()) {
            t.append(",\"utranPriorities\":[");
            int i = 0;
            for (java.util.Map.Entry<Integer, int[]> e : q.utranPrio.entrySet()) {
                int[] v = e.getValue();
                t.append(i++ == 0 ? "" : ",").append("{\"index\":").append(e.getKey());
                if (v[0] >= 0) t.append(",\"priority\":").append(v[0]);
                t.append(",\"threshHighDb\":").append(v[1]);
                if (v[2] >= 0) t.append(",\"threshLowDb\":").append(v[2]);
                if (v[3] != Integer.MIN_VALUE) t.append(",\"qrxlevminDbm\":").append(v[3]);
                t.append('}');
            }
            t.append(']');
        }
        t.append(",\"eutran\":[");
        for (int i = 0; i < q.eutran.size(); i++) {
            Eutran e = q.eutran.get(i);
            t.append(i == 0 ? "" : ",").append("{\"earfcn\":").append(e.earfcn);
            if (e.priority >= 0) t.append(",\"priority\":").append(e.priority);
            t.append(",\"threshHighDb\":").append(e.threshHigh);
            if (e.threshLow >= 0) t.append(",\"threshLowDb\":").append(e.threshLow);
            if (e.qrxlevmin != Integer.MIN_VALUE) t.append(",\"qrxlevminDbm\":").append(e.qrxlevmin);
            t.append('}');
        }
        return t.append(']').toString();
    }

    /** SI13 rest octets (10.5.2.37b) without PBCCH: RAC, NMO, T3192, EGPRS and DTM support. Null if absent. */
    static String si13(byte[] r, int p, int len) {
        Csn b = new Csn(r, p, len);
        try {
            if (!b.high()) return null;
            int mark = b.get(3);
            b.get(4);
            if (b.opt()) return null;                          // GPRS mobile allocation: not decoded
            if (b.opt()) return null;                          // PBCCH present (not used any more)
            int rac = b.get(8);
            b.get(1);
            int prio = b.get(3), nco = b.get(2), nmo = b.get(2);
            int t3168 = b.get(3);
            int t3192 = b.get(3);
            int drxMax = b.get(3); b.get(2);
            int bsCvMax = b.get(4);
            if (b.opt()) b.get(9);
            boolean egprs = false, dtm = false;
            if (b.opt()) {
                int ext = b.get(6) + 1, end = b.p + ext;
                egprs = b.opt();
                if (egprs) b.get(5);
                b.get(1);
                dtm = b.opt();
                b.p = end;
            }
            int[] t3192ms = { 500, 1000, 1500, 0, 80, 120, 160, 200 };
            return ",\"bcchChangeMark\":" + mark + ",\"rac\":" + rac + ",\"nmo\":\"" + (nmo == 0 ? "I" : nmo == 1 ? "II" : nmo == 2 ? "III" : "?")
                + "\",\"priorityAccessThr\":" + prio + ",\"networkControlOrder\":" + nco + ",\"t3168Ms\":" + (t3168 + 1) * 500 + ",\"t3192Ms\":" + t3192ms[t3192]
                + ",\"drxTimerMaxS\":" + (drxMax == 0 ? 0 : 1 << (drxMax - 1)) + ",\"bsCvMax\":" + bsCvMax
                + ",\"egprs\":" + egprs + ",\"dtm\":" + dtm;
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    static String list(TreeSet<Integer> s) {
        return s.toString().replace(" ", "");
    }
}
