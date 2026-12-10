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
                if (b.opt()) b.get(7);
                if (b.opt()) b.get(7);
                if (b.opt()) {
                    if (b.opt()) b.get(3);
                    while (b.opt()) {
                        if (b.get(1) != 0) return null;
                        q.utranFdd.add(b.get(14));
                        b.get(1);
                        int n = b.get(5);
                        b.get(n < P_FDD.length ? P_FDD[n] : 0);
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
                if (b.opt()) b.get(10);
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
            if (b.opt()) b.get(7);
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
                    if (b.opt()) { q.utranPriority = b.get(3); b.get(10); }
                    while (b.opt()) {
                        while (b.opt()) b.get(5);
                        if (b.opt()) b.get(3);
                        b.get(5);
                        if (b.opt()) b.get(5);
                        if (b.opt()) b.get(5);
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
        if (q.utranPriority >= 0) t.append(",\"utranPriority\":").append(q.utranPriority);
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
