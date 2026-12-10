package dev.hardscan.radio;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * RRCConnectionReconfiguration (measConfig, mobilityControlInfo, radioResourceConfigDedicated up to mac-MainConfig / DRX)
 * and MeasurementReport, 36.331 r8 root layout with r9/r10 additions skipped by length, unaligned PER.
 * The measurement configuration is cumulative per SIM (add/modify/remove), so a report's measId names its event.
 * newUE-Identity (C-RNTI) is skipped and never logged.
 */
final class LteMeas {
    /** Current configuration of one SIM: object id → text, report config id → text, meas id → {object, report}. */
    final Map<Integer, String> objects = new TreeMap<>(), reports = new TreeMap<>(), reportEvent = new TreeMap<>();
    final Map<Integer, int[]> ids = new TreeMap<>();
    String gap, sMeasure, drx, filter;

    void clear() { objects.clear(); reports.clear(); reportEvent.clear(); ids.clear(); gap = null; sMeasure = null; }

    private static final int[] TTT = {0, 40, 64, 80, 100, 128, 160, 256, 320, 480, 512, 640, 1024, 1280, 2560, 5120};
    private static final String[] INTERVAL = {"120 мс", "240 мс", "480 мс", "640 мс", "1024 мс", "2048 мс", "5120 мс", "10240 мс", "1 мин", "6 мин", "12 мин", "30 мин", "60 мин", "?", "?", "?"};
    private static final String[] AMOUNT = {"1", "2", "4", "8", "16", "32", "64", "∞"};
    private static final int[] Q_OFFSET = {-24, -22, -20, -18, -16, -14, -12, -10, -8, -6, -5, -4, -3, -2, -1, 0, 1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24};
    private static final int[] FC = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 13, 15, 17, 19};

    /** Result of one RRCConnectionReconfiguration: JSON fields and a one-line text; handover target if any. */
    static final class Reconf {
        final StringBuilder json = new StringBuilder();
        final StringBuilder text = new StringBuilder();
        String handover;
        boolean measConfig;
    }

    Reconf reconfiguration(byte[] r, int d, int n) {
        Reconf out = new Reconf();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(4) != 4) return null;
            b.read(2);
            if (b.read(1) != 0 || b.read(3) != 0) return null;
            boolean meas = b.flag(), mob = b.flag(), nas = b.flag(), rrd = b.flag();
            b.flag(); b.flag();                                    // securityConfigHO, nonCriticalExtension
            if (meas) { measConfig(b, out); out.measConfig = true; }
            if (mob) mobility(b, out);
            if (nas) { int k = b.read(4) + 1; for (int i = 0; i < k; i++) b.skip(8 * b.length()); out.json.append(",\"nasPdus\":").append(k); }
            if (rrd) radioResource(b, out);
        } catch (IndexOutOfBoundsException e) {
            if (out.handover == null) out.json.append(",\"partial\":true");   // a handover stops at mobilityControlInfo on purpose
        }
        return out;
    }

    private void measConfig(OtaScan.Bits b, Reconf out) {
        boolean ext = b.flag();
        boolean[] p = new boolean[11];
        for (int i = 0; i < 11; i++) p[i] = b.flag();
        int added = 0, addedReports = 0, addedIds = 0;
        StringBuilder objJson = new StringBuilder(), repJson = new StringBuilder(), idJson = new StringBuilder();
        if (p[0]) { int k = b.read(5) + 1; for (int i = 0; i < k; i++) objects.remove(b.read(5) + 1); }
        if (p[1]) {
            int k = b.read(5) + 1;
            for (int i = 0; i < k; i++) { int id = b.read(5) + 1; String o = measObject(b); objects.put(id, o); added++; addList(objJson, id, o); }
        }
        if (p[2]) { int k = b.read(5) + 1; for (int i = 0; i < k; i++) { int id = b.read(5) + 1; reports.remove(id); reportEvent.remove(id); } }
        if (p[3]) {
            int k = b.read(5) + 1;
            for (int i = 0; i < k; i++) { int id = b.read(5) + 1; String[] rc = reportConfig(b); reports.put(id, rc[1]); reportEvent.put(id, rc[0]); addedReports++; addList(repJson, id, rc[1]); }
        }
        if (p[4]) { int k = b.read(5) + 1; for (int i = 0; i < k; i++) ids.remove(b.read(5) + 1); }
        if (p[5]) {
            int k = b.read(5) + 1;
            for (int i = 0; i < k; i++) { int id = b.read(5) + 1, o = b.read(5) + 1, rc = b.read(5) + 1; ids.put(id, new int[]{o, rc}); addedIds++; addList(idJson, id, o + "/" + rc); }
        }
        if (p[6]) quantity(b);
        if (p[7]) {
            if (b.flag()) {
                b.flag();
                gap = b.flag() ? "gp1 (80 мс), смещение " + b.read(7) : "gp0 (40 мс), смещение " + b.read(6);
            } else gap = null;
        }
        if (p[8]) { int v = b.read(7); sMeasure = v == 0 ? null : (v - 140) + " дБм"; }
        if (p[9]) throw new IndexOutOfBoundsException();       // HRPD pre-registration: not walked
        if (p[10]) { if (b.flag()) b.skip(3 + 3 + 4 + 4 + 2 + 2); }
        if (ext) b.extensions();
        if (objJson.length() > 0) out.json.append(",\"measObjects\":{").append(objJson).append('}');
        if (repJson.length() > 0) out.json.append(",\"reportConfigs\":{").append(repJson).append('}');
        if (idJson.length() > 0) out.json.append(",\"measIds\":{").append(idJson).append('}');
        if (gap != null) out.json.append(",\"measGap\":\"").append(gap).append('"');
        out.json.append(",\"measObjectsAdded\":").append(added).append(",\"reportConfigsAdded\":").append(addedReports).append(",\"measIdsAdded\":").append(addedIds);
        out.text.append("измерения: объектов ").append(added).append(", событий ").append(addedReports).append(", measId ").append(addedIds);
    }

    private static void addList(StringBuilder j, int id, String text) {
        j.append(j.length() == 0 ? "" : ",").append('"').append(id).append("\":\"").append(text.replace("\"", "'")).append('"');
    }

    private static String measObject(OtaScan.Bits b) {
        if (b.flag()) throw new IndexOutOfBoundsException();   // later measObject types
        int c = b.read(2);
        StringBuilder t = new StringBuilder();
        switch (c) {
            case 0: {
                boolean e = b.flag(), off = b.flag(), crm = b.flag(), cadd = b.flag(), brm = b.flag(), badd = b.flag(), cgi = b.flag();
                int f = b.read(16);
                b.read(3); b.flag(); b.read(2);
                t.append("LTE ").append(f);
                if (off) { int o = Q_OFFSET[b.read(5)]; if (o != 0) t.append(String.format(Locale.ROOT, " offsetFreq %+d", o)); }
                if (crm) { int k = b.read(5) + 1; b.skip(5 * k); }
                if (cadd) {
                    int k = b.read(5) + 1;
                    StringBuilder cells = new StringBuilder();
                    for (int i = 0; i < k; i++) {
                        b.read(5);
                        int pci = b.read(9), o = Q_OFFSET[b.read(5)];
                        cells.append(i == 0 ? "" : " ").append(pci).append(o != 0 ? String.format(Locale.ROOT, "(%+d)", o) : "");
                    }
                    t.append(" · CIO ").append(cells);
                }
                if (brm) { int k = b.read(5) + 1; b.skip(5 * k); }
                if (badd) {
                    int k = b.read(5) + 1;
                    StringBuilder bl = new StringBuilder();
                    for (int i = 0; i < k; i++) { b.read(5); boolean range = b.flag(); bl.append(i == 0 ? "" : " ").append(b.read(9)); if (range) bl.append('+').append(b.read(4)); }
                    t.append(" · чёрный список ").append(bl);
                }
                if (cgi) t.append(" · CGI PCI ").append(b.read(9));
                if (e) b.extensions();
                break;
            }
            case 1: {
                boolean e = b.flag(), off = b.flag(), crm = b.flag(), cadd = b.flag(), cgi = b.flag();
                t.append("3G ").append(b.read(14));
                if (off) b.read(5);
                if (crm) { int k = b.read(5) + 1; b.skip(5 * k); }
                if (cadd) {
                    boolean tdd = b.flag();
                    int k = b.read(5) + 1;
                    t.append(" · PSC");
                    for (int i = 0; i < k; i++) { b.read(5); t.append(' ').append(b.read(tdd ? 7 : 9)); }
                }
                if (cgi) b.read(b.flag() ? 7 : 9);
                if (e) b.extensions();
                break;
            }
            case 2: {
                boolean e = b.flag(), off = b.flag(), ncc = b.flag(), cgi = b.flag();
                boolean[] pcs = new boolean[1];
                String a = LteSib.carrierFreqsGeran(b, pcs);
                t.append("2G ").append(a.split(",").length).append(" частот (").append(a.length() > 40 ? a.substring(0, 40) + "…" : a).append(')');
                if (off) b.read(5);
                if (ncc) b.read(8);
                if (cgi) b.read(6);
                if (e) b.extensions();
                break;
            }
            default: throw new IndexOutOfBoundsException();
        }
        return t.toString();
    }

    private static String thresholdEutra(OtaScan.Bits b) {
        if (b.flag()) return "RSRQ " + fmtHalf(b.read(6) - 40);
        int v = b.read(7);
        // Range 97 (−43 dBm) is the top of the RSRP scale: as A2/A5 threshold-1 it always holds, as A1 never
        return "RSRP " + (v - 140) + (v == 97 ? " (макс. шкалы)" : "");
    }

    private static String fmtHalf(int halves) {
        return halves % 2 == 0 ? "" + halves / 2 : String.format(Locale.ROOT, "%.1f", halves / 2.0);
    }

    /** {event name, full text}. */
    private static String[] reportConfig(OtaScan.Bits b) {
        boolean interRat = b.flag();
        boolean ext = b.flag();
        String ev;
        StringBuilder t = new StringBuilder();
        boolean event = !b.flag();
        if (event) {
            if (!interRat) {
                if (b.flag()) {
                    // eventA6-r10 and later: in an extension of the CHOICE
                    b.read(1); int idx = b.read(6);
                    OtaScan.Bits o = b.sub(8 * b.length());
                    ev = idx == 0 ? "A6" : "A?";
                    if (idx == 0) t.append("A6 смещение ").append(fmtHalf(o.read(6) - 30)).append(" дБ");
                } else {
                    int id = b.read(3);
                    ev = "A" + (id + 1);
                    switch (id) {
                        case 0: case 1: case 3: t.append(ev).append(' ').append(thresholdEutra(b)); break;
                        case 2: t.append("A3 смещение ").append(fmtHalf(b.read(6) - 30)).append(" дБ"); b.flag(); break;
                        case 4: t.append("A5 ").append(thresholdEutra(b)).append(" / ").append(thresholdEutra(b)); break;
                        default: throw new IndexOutOfBoundsException();
                    }
                }
            } else {
                if (b.flag()) throw new IndexOutOfBoundsException();
                boolean b2 = b.flag();
                ev = b2 ? "B2" : "B1";
                t.append(ev).append(' ');
                if (b2) t.append(thresholdEutra(b)).append(" / ");
                int c = b.read(2);
                if (c == 0) t.append(b.flag() ? "3G Ec/N0 " + String.format(Locale.ROOT, "%.1f", b.read(6) / 2.0 - 24.5) : "3G RSCP " + (b.read(7) - 5 - 116));
                else if (c == 1) t.append("2G RSSI ").append(b.read(6) - 110);
                else { t.append("CDMA ").append(b.read(6)); }
            }
            int hyst = b.read(5), ttt = TTT[b.read(4)];
            t.append(" · гист. ").append(fmtHalf(hyst)).append(" дБ · TTT ").append(ttt).append(" мс");
        } else {
            int purpose = b.read(interRat ? 2 : 1);
            ev = purpose == (interRat ? 2 : 1) ? "CGI" : "период.";
            t.append(ev);
        }
        if (!interRat) { boolean rsrq = b.flag(); boolean both = b.flag(); t.append(" · по ").append(rsrq ? "RSRQ" : "RSRP").append(both ? ", отчёт RSRP+RSRQ" : ""); }
        int cells = b.read(3) + 1;
        String interval = INTERVAL[b.read(4)], amount = AMOUNT[b.read(3)];
        t.append(" · ").append(interval).append(" × ").append(amount);
        if (ext) b.extensions();
        return new String[]{ev, t.toString()};
    }

    private void quantity(OtaScan.Bits b) {
        boolean ext = b.flag(), eutra = b.flag(), utra = b.flag(), geran = b.flag(), cdma = b.flag();
        if (eutra) {
            boolean p = b.flag(), q = b.flag();
            int fp = 4, fq = 4;
            if (p) { if (b.flag()) throw new IndexOutOfBoundsException(); fp = FC[b.read(4)]; }
            if (q) { if (b.flag()) throw new IndexOutOfBoundsException(); fq = FC[b.read(4)]; }
            filter = "фильтр L3 RSRP k=" + fp + ", RSRQ k=" + fq;
        }
        if (utra) { boolean f = b.flag(); b.read(1); if (f) { b.flag(); b.read(4); } }
        if (geran) { if (b.flag()) { b.flag(); b.read(4); } }
        if (cdma) throw new IndexOutOfBoundsException();
        if (ext) b.extensions();
    }

    private static void mobility(OtaScan.Bits b, Reconf out) {
        boolean ext = b.flag(), freq = b.flag(), bw = b.flag(), ase = b.flag(), rach = b.flag();
        int pci = b.read(9);
        int earfcn = -1;
        if (freq) { boolean ul = b.flag(); earfcn = b.read(16); if (ul) b.read(16); }
        if (bw) { boolean ul = b.flag(); b.read(4); if (ul) b.read(4); }
        if (ase) b.read(5);
        int t304 = new int[]{50, 100, 150, 200, 500, 1000, 2000, -1}[b.read(3)];
        out.handover = (earfcn >= 0 ? earfcn + "/" : "своя частота/") + pci;
        out.json.append(",\"handoverTo\":\"").append(out.handover).append("\",\"t304Ms\":").append(t304);
        out.text.append(out.text.length() == 0 ? "" : " · ").append("хэндовер → ").append(out.handover).append(", T304 ").append(t304).append(" мс");
        // newUE-Identity (C-RNTI), radioResourceConfigCommon and the rest are not read: the reconfiguration stops here
        throw new IndexOutOfBoundsException();
    }

    private void radioResource(OtaScan.Bits b, Reconf out) {
        boolean ext = b.flag(), srb = b.flag(), drbAdd = b.flag(), drbRel = b.flag(), mac = b.flag();
        b.flag(); b.flag();                                         // sps-Config, physicalConfigDedicated
        StringBuilder bearers = new StringBuilder();
        if (srb) {
            int k = b.read(1) + 1;
            for (int i = 0; i < k; i++) {
                boolean e = b.flag(), rlcP = b.flag(), lcP = b.flag();
                int id = b.read(1) + 1;
                if (rlcP && !b.flag()) rlc(b);
                if (lcP && !b.flag()) logicalChannel(b);
                if (e) b.extensions();
                bearers.append(bearers.length() == 0 ? "" : " ").append("SRB").append(id);
            }
        }
        if (drbAdd) {
            int k = b.read(4) + 1;
            for (int i = 0; i < k; i++) {
                boolean e = b.flag(), eps = b.flag(), pdcp = b.flag(), rlcP = b.flag(), lcid = b.flag(), lc = b.flag();
                int ebi = eps ? b.read(4) : -1;
                int id = b.read(5) + 1;
                if (pdcp) pdcp(b);
                String mode = rlcP ? rlc(b) : "";
                if (lcid) b.read(3);
                String prio = lc ? logicalChannel(b) : "";
                if (e) b.extensions();
                bearers.append(bearers.length() == 0 ? "" : " ").append("DRB").append(id).append(ebi >= 0 ? "(EBI " + ebi + ")" : "")
                    .append(mode.isEmpty() ? "" : " " + mode).append(prio.isEmpty() ? "" : " " + prio);
            }
        }
        if (drbRel) { int k = b.read(4) + 1; for (int i = 0; i < k; i++) bearers.append(" −DRB").append(b.read(5) + 1); }
        if (bearers.length() > 0) {
            out.json.append(",\"bearers\":\"").append(bearers).append('"');
            out.text.append(out.text.length() == 0 ? "" : " · ").append(bearers);
        }
        if (mac && !b.flag()) {
            String m = macMain(b);
            out.json.append(",\"mac\":\"").append(m).append('"');
            out.text.append(out.text.length() == 0 ? "" : " · ").append(m);
        }
        // sps-Config, physicalConfigDedicated and the r10 SCell list (nonCriticalExtension) are not walked
    }

    private static String rlc(OtaScan.Bits b) {
        if (b.flag()) throw new IndexOutOfBoundsException();
        int c = b.read(2);
        switch (c) {
            case 0: b.read(6); b.read(3); b.read(4); b.read(3); b.read(5); b.read(6); return "AM";
            case 1: b.read(1); b.read(1); b.read(5); return "UM";
            case 2: b.read(1); return "UM-UL";
            default: b.read(1); b.read(5); return "UM-DL";
        }
    }

    private static String logicalChannel(OtaScan.Bits b) {
        boolean ext = b.flag(), ul = b.flag();
        String s = "";
        if (ul) {
            boolean lcg = b.flag();
            int prio = b.read(4) + 1;
            b.read(4); b.read(3);
            int g = lcg ? b.read(2) : -1;
            s = "P" + prio + (g >= 0 ? " LCG" + g : "");
        }
        if (ext) b.extensions();
        return s;
    }

    private static void pdcp(OtaScan.Bits b) {
        boolean ext = b.flag(), discard = b.flag(), am = b.flag(), um = b.flag();
        if (discard) b.read(3);
        if (am) b.read(1);
        if (um) b.read(1);
        if (b.flag()) { boolean e = b.flag(); if (b.flag()) b.read(14); b.skip(9); if (e) b.extensions(); }
        if (ext) b.extensions();
    }

    private static final int[] DRX_LONG = {10, 20, 32, 40, 64, 80, 128, 160, 256, 320, 512, 640, 1024, 1280, 2048, 2560};
    private static final int[] DRX_ON = {1, 2, 3, 4, 5, 6, 8, 10, 20, 30, 40, 50, 60, 80, 100, 200};
    private static final int[] DRX_INACT = {1, 2, 3, 4, 5, 6, 8, 10, 20, 30, 40, 50, 60, 80, 100, 200, 300, 500, 750, 1280, 1920, 2560, 0, -1, -1, -1, -1, -1, -1, -1, -1, -1};
    private static final int[] DRX_RETX = {1, 2, 4, 6, 8, 16, 24, 33};
    private static final int[] DRX_SHORT = {2, 5, 8, 10, 16, 20, 32, 40, 64, 80, 128, 160, 256, 320, 512, 640};

    private String macMain(OtaScan.Bits b) {
        boolean ext = b.flag(), ulSch = b.flag(), drxP = b.flag(), phrP = b.flag();
        StringBuilder t = new StringBuilder("MAC");
        if (ulSch) {
            boolean h = b.flag(), bsr = b.flag();
            if (h) t.append(" maxHARQ-Tx ").append(new int[]{1, 2, 3, 4, 5, 6, 7, 8, 10, 12, 16, 20, 24, 28, -1, -1}[b.read(4)]);
            if (bsr) b.read(4);
            b.read(3);
            if (b.flag()) t.append(" TTI bundling");
        }
        if (drxP) {
            if (b.flag()) {
                boolean shortP = b.flag();
                int on = DRX_ON[b.read(4)], inact = DRX_INACT[b.read(5)], retx = DRX_RETX[b.read(3)];
                int c = b.read(4), cycle = DRX_LONG[c];
                b.read(32 - Integer.numberOfLeadingZeros(cycle - 1));
                String s = "";
                if (shortP) { int sc = DRX_SHORT[b.read(4)], timer = b.read(4) + 1; s = ", короткий " + sc + " мс ×" + timer; }
                drx = "DRX цикл " + cycle + " мс, onDuration " + on + ", inactivity " + inact + ", retx " + retx + s;
            } else drx = "DRX выкл";
            t.append(" · ").append(drx);
        }
        int tat = new int[]{500, 750, 1280, 1920, 2560, 5120, 10240, -1}[b.read(3)];
        t.append(" · TAT ").append(tat < 0 ? "∞" : tat + " мс");
        if (phrP && b.flag()) {
            int per = new int[]{10, 20, 50, 100, 200, 500, 1000, -1}[b.read(3)];
            int pro = new int[]{0, 10, 20, 50, 100, 200, 500, 1000}[b.read(3)];
            int pl = new int[]{1, 3, 6, -1}[b.read(2)];
            t.append(" · PHR ").append(per < 0 ? "∞" : per + " мс").append("/").append(pro).append(" мс, ΔPL ").append(pl < 0 ? "∞" : pl + " дБ");
        }
        if (ext) b.extensions();
        return t.toString();
    }

    /** MeasurementReport: JSON fields and text, with the event from the current configuration. */
    String[] report(byte[] r, int d, int n) {
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(4) != 1) return null;
            if (b.read(1) != 0 || b.read(3) != 0) return null;
            b.flag();
            boolean ext = b.flag(), neigh = b.flag();
            int measId = b.read(5) + 1;
            int rsrp = b.read(7) - 140;
            int rsrq = b.read(6) - 40;
            int[] link = ids.get(measId);
            String ev = link != null ? reportEvent.get(link[1]) : null;
            String obj = link != null ? objects.get(link[0]) : null;
            StringBuilder j = new StringBuilder(",\"measId\":").append(measId);
            if (ev != null) j.append(",\"event\":\"").append(ev).append('"');
            if (obj != null) j.append(",\"object\":\"").append(obj.length() > 60 ? obj.substring(0, 60) : obj).append('"');
            j.append(",\"pcellRsrp\":").append(rsrp).append(",\"pcellRsrq\":").append(fmtHalf(rsrq));
            StringBuilder t = new StringBuilder("MR ").append(ev != null ? ev + " #" + measId : "measId " + measId).append(" · PCell ").append(rsrp).append('/').append(fmtHalf(rsrq));
            StringBuilder cells = new StringBuilder();
            if (neigh) {
                if (b.flag()) throw new IndexOutOfBoundsException();
                int c = b.read(2);
                int k = b.read(3) + 1;
                String freq = obj != null ? obj.split(" ")[0] + " " + (obj.split(" ").length > 1 ? obj.split(" ")[1] : "") : "";
                for (int i = 0; i < k; i++) {
                    if (c == 0) {
                        boolean cgi = b.flag();
                        int pci = b.read(9);
                        if (cgi) cgiEutra(b);
                        boolean e = b.flag(), pp = b.flag(), qp = b.flag();
                        String p = pp ? "" + (b.read(7) - 140) : "?", q = qp ? fmtHalf(b.read(6) - 40) : "?";
                        if (e) b.extensions();
                        cells.append(cells.length() == 0 ? "" : " | ").append(pci).append(' ').append(p).append('/').append(q);
                    } else if (c == 1) {
                        if (b.flag()) throw new IndexOutOfBoundsException();   // cgi-Info
                        boolean tdd = b.flag();
                        int psc = b.read(tdd ? 7 : 9);
                        boolean e = b.flag(), rp = b.flag(), ep = b.flag();
                        String rscp = rp ? "" + (b.read(7) - 5 - 116) : "?", ecno = ep ? String.format(Locale.ROOT, "%.1f", b.read(6) / 2.0 - 24.5) : "?";
                        if (e) b.extensions();
                        cells.append(cells.length() == 0 ? "" : " | ").append("PSC ").append(psc).append(' ').append(rscp).append('/').append(ecno);
                    } else if (c == 2) {
                        boolean cgi = b.flag();
                        int arfcn = b.read(10); b.flag();
                        int bsic = 8 * b.read(3) + b.read(3);
                        if (cgi) throw new IndexOutOfBoundsException();
                        boolean e = b.flag();
                        int rssi = b.read(6) - 110;
                        if (e) b.extensions();
                        cells.append(cells.length() == 0 ? "" : " | ").append(arfcn).append('/').append(bsic).append(' ').append(rssi);
                    } else throw new IndexOutOfBoundsException();
                }
                j.append(",\"neighbourRat\":\"").append(new String[]{"LTE", "3G", "2G"}[c]).append("\",\"neighbours\":\"").append(cells).append('"');
                t.append(" · ").append(c == 0 ? freq.trim() + ": " : c == 1 ? "3G: " : "2G: ").append(cells);
            }
            if (ext) {
                OtaScan.Bits[] add = b.extensions();
                if (add.length > 1 && add[1] != null) {
                    OtaScan.Bits g = add[1];
                    boolean loc = g.flag(), serv = g.flag();
                    if (!loc && serv) {
                        int k = g.read(3) + 1;
                        StringBuilder sc = new StringBuilder();
                        for (int i = 0; i < k; i++) {
                            boolean e = g.flag(), sp = g.flag(), bp = g.flag();
                            int id = g.read(3);
                            if (sp) sc.append(sc.length() == 0 ? "" : " | ").append("SCell").append(id).append(' ').append(g.read(7) - 140).append('/').append(fmtHalf(g.read(6) - 40));
                            if (bp) { g.read(9); g.read(7); g.read(6); }
                            if (e) break;
                        }
                        if (sc.length() > 0) { j.append(",\"servFreq\":\"").append(sc).append('"'); t.append(" · ").append(sc); }
                    }
                }
            }
            return new String[]{j.toString(), t.toString()};
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static void cgiEutra(OtaScan.Bits b) {
        boolean list = b.flag();
        plmn(b); b.read(28); b.read(16);
        if (list) { int k = b.read(3) + 1; for (int i = 0; i < k; i++) plmn(b); }
    }

    private static void plmn(OtaScan.Bits b) {
        if (b.flag()) b.read(12);
        int digits = b.read(1) + 2;
        b.read(4 * digits);
    }

    /** Overview lines of the configuration: measId → object and event. */
    void overview(StringBuilder t, String prefix) {
        if (ids.isEmpty()) return;
        t.append(prefix).append("Конфигурация измерений");
        if (filter != null) t.append(" · ").append(filter);
        if (sMeasure != null) t.append(" · s-Measure ").append(sMeasure);
        if (gap != null) t.append(" · gap ").append(gap);
        t.append('\n');
        for (Map.Entry<Integer, int[]> e : ids.entrySet()) {
            String o = objects.get(e.getValue()[0]), rc = reports.get(e.getValue()[1]);
            t.append("    ").append(e.getKey()).append(": ").append(o != null ? o : "объект " + e.getValue()[0]).append(" — ").append(rc != null ? rc : "отчёт " + e.getValue()[1]).append('\n');
        }
        if (drx != null) t.append("    ").append(drx).append('\n');
    }
}
