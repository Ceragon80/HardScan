package dev.hardscan.radio;

import java.util.Locale;

/**
 * LTE RRC dedicated messages (36.331 r8 root + the r9/r10 extensions read here), unaligned PER.
 * RRCConnectionRelease: release cause, redirection target, dedicated idle priorities with T320,
 * and the v920 list of GERAN/UTRA cells given for the redirection. Identities never appear in these fields.
 */
final class LteRrc {
    private LteRrc() {}

    static final class Release {
        String cause = "?", redirect, priorities;
        int t320Min = -1;
        final StringBuilder cells = new StringBuilder();
        int cellCount;
        String json() {
            StringBuilder j = new StringBuilder(",\"releaseCause\":\"").append(cause).append('"');
            if (redirect != null) j.append(",\"redirect\":\"").append(redirect).append('"');
            if (priorities != null) j.append(",\"idlePriorities\":\"").append(priorities).append('"');
            if (t320Min >= 0) j.append(",\"t320Min\":").append(t320Min);
            if (cellCount > 0) j.append(",\"redirectCells\":").append(cellCount).append(",\"redirectCellList\":\"").append(cells).append('"');
            return j.toString();
        }
        String text() {
            StringBuilder t = new StringBuilder("RRC Release: ").append(cause);
            if (redirect != null) t.append(" · перенаправление ").append(redirect);
            if (cellCount > 0) t.append(" · соты ").append(cells);
            if (priorities != null) t.append(" · приоритеты ").append(priorities).append(t320Min >= 0 ? " на " + t320Min + " мин" : "");
            return t.toString();
        }
    }

    private static final String[] CAUSE = {"loadBalancingTAURequired", "other", "csFallbackHighPriority", "rrcSuspend"};

    /** DL-DCCH message body; null if it is not an RRCConnectionRelease the r8 layout covers. */
    static Release release(byte[] r, int d, int n) {
        Release out = new Release();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(4) != 5) return null;
            b.read(2);                                   // rrc-TransactionIdentifier
            if (b.read(1) != 0 || b.read(2) != 0) return null;
            boolean redirect = b.flag(), idle = b.flag(), nce = b.flag();
            out.cause = CAUSE[b.read(2)];
            if (redirect) {
                if (b.flag()) { out.redirect = "(расширение)"; return out; }
                int c = b.read(3);
                switch (c) {
                    case 0: out.redirect = "LTE " + b.read(16); break;
                    case 1: { boolean[] pcs = new boolean[1]; out.redirect = "2G ARFCN " + LteSib.carrierFreqsGeran(b, pcs); break; }
                    case 2: out.redirect = "3G FDD " + b.read(14); break;
                    case 3: out.redirect = "3G TDD " + b.read(14); break;
                    default: out.redirect = "CDMA2000"; return out;
                }
            }
            if (idle) {
                boolean ext = b.flag();
                boolean[] p = new boolean[7];
                for (int i = 0; i < 7; i++) p[i] = b.flag();
                StringBuilder pr = new StringBuilder();
                if (p[0]) { int k = b.read(3) + 1; for (int i = 0; i < k; i++) pr.append(pr.length() == 0 ? "" : ", ").append("LTE ").append(b.read(16)).append(" P").append(b.read(3)); }
                if (p[1]) {
                    int k = b.read(4) + 1;
                    for (int i = 0; i < k; i++) {
                        boolean[] pcs = new boolean[1];
                        String a = LteSib.carrierFreqsGeran(b, pcs);
                        pr.append(pr.length() == 0 ? "" : ", ").append("2G ").append(a.indexOf(',') > 0 ? a.substring(0, a.indexOf(',')) + "…" : a).append(" P").append(b.read(3));
                    }
                }
                if (p[2]) { int k = b.read(4) + 1; for (int i = 0; i < k; i++) pr.append(pr.length() == 0 ? "" : ", ").append("3G ").append(b.read(14)).append(" P").append(b.read(3)); }
                if (p[3]) { int k = b.read(4) + 1; for (int i = 0; i < k; i++) pr.append(pr.length() == 0 ? "" : ", ").append("3G TDD ").append(b.read(14)).append(" P").append(b.read(3)); }
                if (p[4] || p[5]) { out.priorities = pr + " …"; return out; }
                if (p[6]) out.t320Min = new int[]{5, 10, 20, 30, 60, 120, 180, -1}[b.read(3)];
                out.priorities = pr.length() == 0 ? null : pr.toString();
                if (ext) b.extensions();
            }
            if (nce) {
                // v890: lateNonCriticalExtension, then v920 with cellInfoList-r9
                boolean late = b.flag(), v920 = b.flag();
                if (late) b.skip(8 * b.length());
                if (v920) {
                    boolean list = b.flag();
                    b.flag();
                    if (list) {
                        if (b.flag()) return out;            // utra-TDD-r10 and later
                        int c = b.read(2);
                        if (c == 0) {
                            int k = b.read(5) + 1;
                            out.cellCount = k;
                            for (int i = 0; i < k; i++) {
                                int ncc = b.read(3), bcc = b.read(3);
                                int arfcn = b.read(10);
                                b.flag();
                                int si = b.read(4) + 1;
                                for (int s = 0; s < si; s++) b.skip(8 * (b.read(5) + 1));
                                out.cells.append(i == 0 ? "" : " ").append(String.format(Locale.ROOT, "%d/%d", arfcn, 8 * ncc + bcc));   // ARFCN/BSIC
                            }
                        } else if (c == 1 || c == 2) {
                            int k = b.read(4) + 1;
                            out.cellCount = k;
                            for (int i = 0; i < k; i++) {
                                int psc = b.read(c == 1 ? 9 : 7);
                                b.skip(8 * b.length());
                                out.cells.append(i == 0 ? "" : " ").append(c == 1 ? "PSC " : "ID ").append(psc);
                            }
                        }
                    }
                }
            }
        } catch (IndexOutOfBoundsException e) {
            // keep what was read
        }
        return out;
    }
}
