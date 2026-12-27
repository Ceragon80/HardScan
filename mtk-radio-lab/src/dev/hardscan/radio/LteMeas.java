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

    void clear() {
        objects.clear(); reports.clear(); reportEvent.clear(); ids.clear(); gap = null; sMeasure = null;
        tm = cqi = sr = srs = ulPower = pdschPa = altCqi = sps = null; pa = -1; qam256 = null; scells.clear();
    }

    /** SCells added by RRC (sCellToAddModList-r10): index → "earfcn/pci" (+ DL bandwidth), kept until RRC release. */
    final Map<Integer, String> scells = new TreeMap<>();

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
        /** Target cell of the handover (EARFCN −1 = same carrier) and its RACH settings as in LteSib.Result, or null. */
        int targetEarfcn = -1, targetPci = -1;
        int[] targetRach;
        boolean measConfig;
        /** Measurement gap set up by this message, null when it does not touch the gap. */
        String gap;
    }

    /** RRCConnectionSetup (DL-CCCH): radioResourceConfigDedicated of the new connection, with CQI/SR/SRS/TM. */
    Reconf setup(byte[] r, int d, int n) {
        Reconf out = new Reconf();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(2) != 3) return null;
            b.read(2);
            if (b.read(1) != 0 || b.read(3) != 0) return null;
            b.flag();                                               // nonCriticalExtension
            clear();
            phySetup = true;
            try { radioResource(b, out); } finally { phySetup = false; }
        } catch (IndexOutOfBoundsException e) {
            qam256 = null; altCqi = null;
            out.json.append(",\"partial\":true");
        }
        return out;
    }

    Reconf reconfiguration(byte[] r, int d, int n) {
        Reconf out = new Reconf();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(4) != 4) return null;
            b.read(2);
            if (b.read(1) != 0 || b.read(3) != 0) return null;
            boolean meas = b.flag(), mob = b.flag(), nas = b.flag(), rrd = b.flag();
            boolean sec = b.flag(), nce = b.flag();
            if (meas) { measConfig(b, out); out.measConfig = true; }
            if (mob) mobility(b, out);
            if (nas) { int k = b.read(4) + 1; for (int i = 0; i < k; i++) b.skip(8 * b.length()); out.json.append(",\"nasPdus\":").append(k); }
            radioResourceDone = false;
            if (rrd) radioResource(b, out);
            if (sec) throw new IndexOutOfBoundsException();             // securityConfigHO comes only with a handover
            if (nce && (!rrd || radioResourceDone)) nonCritical(b, out);
        } catch (IndexOutOfBoundsException e) {
            qam256 = null; altCqi = null;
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
                out.gap = gap.replace(" (", ", ").replace(" мс)", " ms").replace("смещение", "offset:");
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
        out.targetEarfcn = earfcn; out.targetPci = pci;
        b.skip(16);                                                 // newUE-Identity (C-RNTI): never kept
        targetCommon(b, rach, out);
        // The rest is not read: the reconfiguration stops here
        throw new IndexOutOfBoundsException();
    }

    /** radioResourceConfigCommon of the target cell: the phone uses it instead of SIB2, which it may never read there. */
    private static void targetCommon(OtaScan.Bits b, boolean dedicated, Reconf out) {
        boolean ext = b.flag(), rach = b.flag(), pdsch = b.flag(), phich = b.flag(), pucch = b.flag(), srs = b.flag();
        boolean power = b.flag(), antenna = b.flag(), pMax = b.flag(), tdd = b.flag();
        StringBuilder j = new StringBuilder();
        int step = 0, transMax = 0, window = 0, timer = 0;
        if (rach) {
            boolean rachExt = b.flag();
            boolean groupA = b.flag();
            b.read(4);
            if (groupA) { b.flag(); b.read(4); b.read(2); b.read(3); }
            step = 2 * b.read(2);
            int target = -120 + 2 * b.read(4);
            transMax = new int[]{3, 4, 5, 6, 7, 8, 10, 20, 50, 100, 200, -1, -1, -1, -1, -1}[b.read(4)];
            window = new int[]{2, 3, 4, 5, 6, 7, 8, 10}[b.read(3)];
            timer = 8 * (b.read(3) + 1);
            b.read(3);
            if (rachExt) b.extensions();
            j.append("\"powerRampingStepDb\":").append(step).append(",\"preambleInitialTargetDbm\":").append(target)
                .append(",\"preambleTransMax\":").append(transMax).append(",\"raResponseWindowSf\":").append(window)
                .append(",\"macContentionResolutionSf\":").append(timer).append(',');
        }
        boolean prachInfo = b.flag();
        j.append("\"rootSequenceIndex\":").append(b.read(10));
        int prachIndex = prachInfo ? b.read(6) : -1;
        if (prachInfo) { j.append(",\"prachConfigIndex\":").append(prachIndex); b.skip(12); }
        if (pdsch) { j.append(",\"referenceSignalPowerDbm\":").append(b.read(7) - 60); b.read(2); }
        b.skip(21);                                                 // pusch-ConfigCommon
        if (phich) b.skip(3);
        if (pucch) b.skip(23);
        if (srs && b.flag()) b.skip(9);                             // srs-MaxUpPts has one value: no bits after its flag
        if (power) b.skip(8 + 3 + 5 + 10 + 3);
        if (antenna) b.skip(2);
        if (pMax) b.skip(6);
        if (tdd) b.skip(7);
        boolean extendedCp = b.flag();
        j.append(",\"extendedCp\":").append(extendedCp);
        if (ext) b.extensions();
        if (rach) out.targetRach = new int[]{transMax, step, timer, window, extendedCp ? 1 : 0, prachIndex};
        if (dedicated) j.append(",\"dedicatedPreamble\":").append(b.read(6));
        out.json.append(",\"targetRach\":{").append(j).append('}');
    }

    private void radioResource(OtaScan.Bits b, Reconf out) {
        boolean ext = b.flag(), srb = b.flag(), drbAdd = b.flag(), drbRel = b.flag(), mac = b.flag();
        boolean sps = b.flag(), phy = b.flag();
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
        if (sps) {
            String v = spsConfig(b);
            if (!v.isEmpty()) {
                this.sps = v;
                out.json.append(",\"sps\":\"").append(v).append('"');
                out.text.append(out.text.length() == 0 ? "" : " · ").append(v);
            }
        }
        if (phy) {
            String p = physical(b);
            if (p.equals("PHY")) p = "PHY (без CQI/SR/SRS/TM)";
            out.json.append(",\"phy\":\"").append(p).append('"');
            out.text.append(out.text.length() == 0 ? "" : " · ").append(p);
        }
        if (ext) b.extensions();                                    // rlf-TimersAndConstants-r9, measSubframePatternPCell-r10, …
        radioResourceDone = true;
    }

    /** RRCConnectionReconfiguration-v890 → v920 → v1020: the SCell lists of carrier aggregation. */
    private void nonCritical(OtaScan.Bits b, Reconf out) {
        boolean late = b.flag(), v920 = b.flag();
        if (late) b.skip(8 * b.length());
        if (!v920) return;
        boolean other = b.flag(), full = b.flag(), v1020 = b.flag();
        if (other) {
            boolean e = b.flag(), prox = b.flag();
            if (prox) b.skip(2);
            if (e) b.extensions();
        }
        if (full) { b.read(1); out.json.append(",\"fullConfig\":true"); }
        if (!v1020) return;
        boolean rel = b.flag(), add = b.flag();
        b.flag();                                                   // v1130 and later
        StringBuilder t = new StringBuilder();
        if (rel) {
            int k = b.read(2) + 1;
            for (int i = 0; i < k; i++) { int id = b.read(3) + 1; scells.remove(id); t.append(t.length() == 0 ? "" : " ").append("−SCell").append(id); }
        }
        try {
            if (add) {
                int k = b.read(2) + 1;
                for (int i = 0; i < k; i++) {
                    boolean e = b.flag(), idP = b.flag(), common = b.flag(), ded = b.flag();
                    int id = b.read(3) + 1;
                    String cell = scells.getOrDefault(id, "(изменение)");
                    if (cell.contains(" · ")) cell = cell.substring(0, cell.indexOf(" · "));
                    if (idP) { int pci = b.read(9), f = b.read(16); cell = f + "/" + pci; }
                    scells.put(id, cell);
                    t.append(t.length() == 0 ? "" : " ").append("+SCell").append(id).append(' ').append(cell);
                    if (common) {
                        String bw = scellCommon(b);
                        scells.put(id, cell + " " + bw);
                        t.append(' ').append(bw);
                    }
                    if (ded) {
                        String d;
                        try { d = scellDedicated(b); }
                        catch (PartialScell ps) {
                            if (!ps.text.isEmpty()) { scells.put(id, scells.get(id) + " · " + ps.text); t.append(" [").append(ps.text).append(']'); }
                            throw ps;
                        }
                        if (!d.isEmpty()) {
                            scells.put(id, scells.get(id) + " · " + d);
                            t.append(" [").append(d).append(']');
                        }
                    }
                    if (e) b.extensions();
                }
            }
        } finally {
            if (t.length() > 0) {
                out.json.append(",\"scells\":\"").append(t).append('"');
                out.text.append(out.text.length() == 0 ? "" : " · ").append(t);
            }
        }
    }

    private static final int[] SPS_SF = {10, 20, 32, 40, 64, 80, 128, 160, 320, 640, -1, -1, -1, -1, -1, -1};

    /**
     * SPS-Config (36.331): semi-persistent scheduling, the VoLTE voice grant. C-RNTI of SPS is skipped, not logged.
     * DL: interval, HARQ processes, n1PUCCH list; UL: interval, implicitReleaseAfter, p0-Persistent.
     */
    static String spsConfig(OtaScan.Bits b) {
        boolean rnti = b.flag(), dl = b.flag(), ul = b.flag();
        if (rnti) b.read(16);
        StringBuilder t = new StringBuilder();
        if (dl) {
            if (b.flag()) {
                boolean e = b.flag();
                int iv = SPS_SF[b.read(4)], procs = b.read(3) + 1, n = b.read(2) + 1;
                for (int i = 0; i < n; i++) b.read(11);
                if (e) b.extensions();
                t.append("SPS DL ").append(iv).append(" мс, процессов ").append(procs);
            } else t.append("SPS DL снят");
        }
        if (ul) {
            if (t.length() > 0) t.append(", ");
            if (b.flag()) {
                boolean e = b.flag(), p0 = b.flag(), two = b.flag();
                int iv = SPS_SF[b.read(4)], rel = new int[]{2, 3, 4, 8}[b.read(2)];
                t.append("SPS UL ").append(iv).append(" мс, неявное снятие после ").append(rel);
                if (p0) { int nom = b.read(8) - 126, ue = b.read(4) - 8; t.append(String.format(Locale.ROOT, ", P0 %d/%+d дБм", nom, ue)); }
                if (two) t.append(", два интервала (TDD)");
                if (e) b.extensions();
            } else t.append("SPS UL снят");
        }
        return t.toString();
    }

    /**
     * RadioResourceConfigDedicatedSCell-r10 → PhysicalConfigDedicatedSCell-r10 (checked with pycrate on 1796793568284):
     * DL part (TM, cross-carrier scheduling, CSI-RS, P-A), the UL part when it holds only cqi-ReportConfigSCell-r10
     * (aperiodic CQI mode), and from the extensions altCQI-Table-r12 (256QAM on the SCell).
     */
    private static String scellDedicated(OtaScan.Bits b) {
        boolean we = b.flag(), phy = b.flag();
        StringBuilder t = new StringBuilder();
        if (phy) {
            boolean e = b.flag(), nonUl = b.flag(), ul = b.flag();
            if (nonUl) {
                boolean ant = b.flag(), cross = b.flag(), csi = b.flag(), pdsch = b.flag();
                if (ant) {
                    boolean cb = b.flag();
                    int mode = b.read(4) + 1;
                    if (cb) b.skip(b.length());
                    if (b.flag()) b.read(1);
                    add(t, "TM" + mode);
                }
                if (cross) {
                    if (b.flag()) { int cell = b.read(3); int start = b.read(2) + 1; add(t, "планирование с ячейки " + cell + ", PDSCH с символа " + start); }
                    else if (b.flag()) add(t, "CIF");
                }
                if (csi) {
                    boolean rs = b.flag(), zp = b.flag();
                    if (rs && b.flag()) { int ports = new int[]{1, 2, 4, 8}[b.read(2)]; b.read(5); b.read(8); b.read(5); add(t, "CSI-RS " + ports + " порт."); }
                    if (zp && b.flag()) { b.read(16); b.read(8); }
                }
                if (pdsch) add(t, "P-A " + P_A[b.read(3)] + " дБ");
            }
            if (ul) {
                boolean[] o = new boolean[7];
                for (int k = 0; k < 7; k++) o[k] = b.flag();
                boolean onlyCqi = o[3];
                for (int k = 0; k < 7; k++) if (k != 3 && o[k]) onlyCqi = false;
                if (!onlyCqi) { add(t, "UL CA"); throw new PartialScell(t.toString()); }
                boolean ap = b.flag(), per = b.flag(), pmi = b.flag();
                if (ap) add(t, "CQI апериод. " + new String[]{"rm12", "rm20", "rm22", "rm30", "rm31", "rm32", "?", "?"}[b.read(3)]);
                b.read(3);
                if (per) throw new PartialScell(t.toString());
            }
            if (e) {
                OtaScan.Bits[] x = b.extensions();
                if (x.length > 1 && x[1] != null) {
                    OtaScan.Bits g = x[1];
                    boolean ai = g.flag(), eimta = g.flag(), cqi = g.flag();
                    g.flag(); g.flag();                             // uplinkPowerControlDedicatedSCell-v1250, csi-RS-Config-v1250
                    if (ai) g.read(1);
                    if (!eimta && cqi) {
                        boolean sp = g.flag(), both = g.flag(), apv = g.flag(), alt = g.flag();
                        if (!sp && !both && !apv && alt) add(t, g.read(2) == 0 ? "256QAM" : "256QAM (по набору подкадров)");
                    }
                }
            }
        }
        if (we) b.extensions();
        return t.toString();
    }

    private static void add(StringBuilder t, String s) { t.append(t.length() == 0 ? "" : ", ").append(s); }

    /** Thrown when an SCell entry has an UL part: what was read so far is kept, the rest of the message is not walked. */
    static final class PartialScell extends IndexOutOfBoundsException {
        final String text;
        PartialScell(String text) { this.text = text; }
    }

    private static final String[] BW_MHZ = {"1.4", "3", "5", "10", "15", "20"};

    /** RadioResourceConfigCommonSCell-r10 up to the DL bandwidth (the rest is walked when there is no UL part). */
    private static String scellCommon(OtaScan.Bits b) {
        boolean e = b.flag(), ul = b.flag();
        boolean mbsfn = b.flag(), tdd = b.flag();
        int bw = b.read(3);
        String out = bw < 6 ? BW_MHZ[bw] + " МГц" : "?";
        int ports = new int[]{1, 2, 4, -1}[b.read(2)];
        out += ", " + ports + " порт" + (ports == 1 ? "" : "а");
        if (mbsfn) throw new IndexOutOfBoundsException();
        b.read(1); b.read(2);                                       // phich
        b.read(7); b.read(2);                                       // pdsch-ConfigCommon
        if (tdd) { b.read(3); b.read(4); out += ", TDD"; }
        if (ul) {                                                   // ul-Configuration-r10: UL CA on this SCell
            boolean pmax = b.flag(), prach = b.flag();
            boolean f = b.flag(), w = b.flag();
            int ulf = f ? b.read(16) : -1, ulbw = w ? b.read(3) : -1;
            b.read(5);                                              // additionalSpectrumEmissionSCell
            out += ", UL CA" + (ulf >= 0 ? " " + ulf : "") + (ulbw >= 0 && ulbw < 6 ? " " + BW_MHZ[ulbw] + " МГц" : "");
            if (pmax) out += ", P-Max " + (b.read(6) - 30) + " дБм";
            b.read(8); b.read(3);                                   // p0-NominalPUSCH, alpha
            if (b.flag()) { boolean up = b.flag(); b.read(3); b.read(4); b.read(1); if (up) b.read(1); }   // SRS common
            b.read(1);                                              // ul-CyclicPrefixLength
            if (prach) b.read(6);
            b.read(2); b.read(1); b.read(7); b.read(1);             // pusch-ConfigBasic
            b.read(1); b.read(5); b.read(1); b.read(3);             // ul-ReferenceSignalsPUSCH
        }
        if (e) b.extensions();
        return out;
    }

    /** Set when radioResourceConfigDedicated was walked to its end, so the r10 SCell list after it can be read. */
    private boolean radioResourceDone;

    static final String[] P_A = {"-6", "-4.77", "-3", "-1.77", "0", "1", "2", "3"};

    /** CQI/PMI periodicity of cqi-pmi-ConfigIndex, FDD (36.213 table 7.2.2-1A). */
    static int cqiPeriod(int i) {
        if (i <= 1) return 2; if (i <= 6) return 5; if (i <= 16) return 10; if (i <= 36) return 20; if (i <= 76) return 40;
        if (i <= 156) return 80; if (i <= 316) return 160; if (i == 317) return -1; if (i <= 349) return 32; if (i <= 413) return 64;
        if (i <= 541) return 128; return -1;
    }
    /** SR periodicity of sr-ConfigIndex (36.213 table 10.1.5-1). */
    static int srPeriod(int i) {
        if (i <= 4) return 5; if (i <= 14) return 10; if (i <= 34) return 20; if (i <= 74) return 40; if (i <= 154) return 80;
        if (i <= 156) return 2; return 1;
    }
    /** SRS periodicity of srs-ConfigIndex, FDD (36.213 table 8.2-1). */
    static int srsPeriod(int i) {
        if (i <= 1) return 2; if (i <= 6) return 5; if (i <= 16) return 10; if (i <= 36) return 20; if (i <= 76) return 40;
        if (i <= 156) return 80; if (i <= 316) return 160; if (i <= 636) return 320; return -1;
    }

    /** Last PhysicalConfigDedicated parts of this SIM, kept until RRC release; shown on the measurement page. */
    /** Index of P-A in P_A, −1 when not given. */
    int pa = -1;
    String tm, cqi, sr, srs, ulPower, pdschPa, altCqi, sps;
    /** PDSCH MCS table of the PCell: TRUE 256QAM (altCQI-Table-r12), FALSE 64QAM (full setup without it), null unknown. */
    Boolean qam256;
    /** Set while the radioResourceConfigDedicated of an RRC Connection Setup is walked: it is a full configuration. */
    private boolean phySetup;

    /** PhysicalConfigDedicated (36.331 Rel-8 root, v920 and r10 antenna info from the extensions). */
    private String physical(OtaScan.Bits b) {
        boolean ext = b.flag();
        boolean[] p = new boolean[10];
        for (int i = 0; i < 10; i++) p[i] = b.flag();
        StringBuilder t = new StringBuilder("PHY");
        if (p[0]) { pa = b.read(3); pdschPa = "P-A " + P_A[pa] + " дБ"; t.append(' ').append(pdschPa); }
        if (p[1]) {                                                 // pucch-ConfigDedicated
            boolean tdd = b.flag();
            if (b.flag()) { b.read(2); b.read(11); }
            if (tdd) b.read(1);
        }
        if (p[2]) b.read(12);                                       // pusch-ConfigDedicated: beta offsets
        if (p[3]) {
            boolean filter = b.flag();
            int p0Pusch = b.read(4) - 8; boolean dMcs = b.read(1) == 1, acc = b.flag();
            int p0Pucch = b.read(4) - 8, srsOff = b.read(4);
            String f = "";
            if (filter) { if (b.flag()) throw new IndexOutOfBoundsException(); f = ", фильтр fc" + b.read(5); }
            ulPower = String.format(Locale.ROOT, "P0-UE PUSCH %+d, PUCCH %+d дБ, ΔMCS %s, накопление TPC %s, P_SRS offset %d%s",
                p0Pusch, p0Pucch, dMcs ? "вкл" : "выкл", acc ? "да" : "нет", srsOff, f);
            t.append(" · ").append(ulPower);
        }
        for (int i = 4; i <= 5; i++) if (p[i] && b.flag()) { b.read(16); if (b.flag()) b.read(5); else b.read(4); }   // tpc-PDCCH
        if (p[6]) {
            boolean ap = b.flag(), per = b.flag();
            StringBuilder c = new StringBuilder("CQI");
            if (ap) c.append(" апериод. ").append(new String[]{"rm12", "rm20", "rm22", "rm30", "rm31", "?", "?", "?"}[b.read(3)]);
            c.append(" · Δ EPRE ").append(b.read(3) - 1);
            if (per) {
                if (b.flag()) {
                    boolean ri = b.flag();
                    b.read(11);
                    int idx = b.read(10);
                    String fmt = b.flag() ? "subband k=" + (b.read(2) + 1) : "wideband";
                    int riIdx = ri ? b.read(10) : -1;
                    boolean sim = b.flag();
                    int period = cqiPeriod(idx);
                    c.append(" · период. ").append(fmt).append(", ").append(period < 0 ? "?" : period + " мс").append(" (I ").append(idx).append(')');
                    if (riIdx >= 0) c.append(", RI I ").append(riIdx);
                    if (sim) c.append(", ACK/NACK+CQI");
                } else c.append(" · период. выкл");
            }
            cqi = c.toString();
            t.append(" · ").append(cqi);
        }
        if (p[7]) {
            if (b.flag()) {
                int bw = b.read(2), hop = b.read(2), pos = b.read(5); boolean dur = b.flag();
                int idx = b.read(10), comb = b.read(1), cs = b.read(3);
                int period = srsPeriod(idx);
                srs = "SRS BW " + bw + ", hop " + hop + ", " + (dur ? "периодический" : "однократный") + ", " + (period < 0 ? "?" : period + " мс")
                    + " (I " + idx + "), comb " + comb + ", CS " + cs;
            } else srs = "SRS выкл";
            t.append(" · ").append(srs);
        }
        if (p[8]) {
            if (!b.flag()) {
                boolean cb = b.flag();
                int mode = b.read(3) + 1;
                if (cb) { int[] len = {2, 4, 6, 64, 4, 16, 4, 16}; b.skip(len[b.read(3)]); }
                if (b.flag()) b.read(1);
                tm = "TM" + mode;
            } else tm = "TM по умолчанию";
            t.append(" · ").append(tm);
        }
        if (p[9]) {
            if (b.flag()) {
                b.read(11);
                int idx = b.read(8), max = new int[]{4, 8, 16, 32, 64, -1, -1, -1}[b.read(3)];
                sr = "SR " + srPeriod(idx) + " мс (I " + idx + "), dsr-TransMax " + max;
            } else sr = "SR выкл";
            t.append(" · ").append(sr);
        }
        Boolean table = phySetup ? Boolean.FALSE : qam256;
        qam256 = null; // A truncated extension cannot confirm either table.
        if (ext) {
            OtaScan.Bits[] e = b.extensions();
            // Groups: [0] v920, [1] r10, [2] additionalSpectrumEmissionCA-r10, [3] r11, [4] v1250 (cqi-ReportConfigPCell-v1250)
            if (e.length > 4 && e[4] != null) {
                try {
                    OtaScan.Bits g = e[4];
                    boolean ant = g.flag(), eimta = g.flag(), eimtaP = g.flag(), pucch = g.flag(), cqiP = g.flag();
                    g.skip(3);
                    if (ant) g.read(1);
                    if (eimta || eimtaP) throw new IndexOutOfBoundsException();
                    if (pucch && g.flag()) g.read(11);
                    if (cqiP) {
                        boolean pat = g.flag(), both = g.flag(), ap = g.flag(), alt = g.flag();
                        if (pat && g.flag()) g.skip(10);
                        if (both || ap) throw new IndexOutOfBoundsException();
                        if (alt) {
                            int v = g.read(2);
                            table = v == 0 ? Boolean.TRUE : null; // CSI subset or reserved: no unique table
                            altCqi = new String[]{"все подкадры", "набор CSI 1", "набор CSI 2", "?"}[v];
                            t.append(" · altCQI-Table: ").append(altCqi);
                        }
                    }
                } catch (IndexOutOfBoundsException ignored) {
                    table = null; altCqi = null;
                }
            }
            if (e.length > 1 && e[1] != null) {                     // r10 group: antennaInfo-r10 first
                OtaScan.Bits g = e[1];
                boolean ant = g.flag();
                g.skip(10);
                if (ant && !g.flag()) { g.flag(); tm = "TM" + (g.read(4) + 1); t.append(" · ").append(tm).append(" (r10)"); }
            }
        }
        qam256 = table;
        return t.toString();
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

    private static final String[] RLF_CAUSE = {"T310 истёк", "проблема RACH", "превышено число повторов RLC", "T312 истёк"};

    /**
     * UEInformationResponse-r9 (UL-DCCH c1 index 11): the UE's own report of a past failure, asked by the network after
     * reconnection. RACH report (preambles, contention), RLF report (last serving RSRP/RSRQ, neighbours, failed cell,
     * RLF or handover failure, cause, time since the failure, whether a QCI-1 voice bearer was up) and the
     * connection-establishment failure report. Layout checked with pycrate (RRCLTE) on the captures. C-RNTI and the
     * UE location (locationInfo) are skipped, never written. Returns {json, text, event or null}; null if not this message.
     */
    /** rachSummary: R9 preambles, contention; R11 preambles, contention, maximum power, seconds since the failure; 0 preambles = no report. */
    static String[] ueInfo(byte[] r, int d, int n, int[] rachSummary) {
        OtaScan.Bits b = new OtaScan.Bits(r, d, n);
        StringBuilder j = new StringBuilder(), t = new StringBuilder();
        String[] ev = {null};
        try {
            if (b.read(1) != 0 || b.read(4) != 11) return null;
            b.read(2);
            if (b.read(1) != 0 || b.read(2) != 0) return null;
            boolean rach = b.flag(), rlf = b.flag(), nce = b.flag();
            if (rach) {
                int pre = b.read(8) + 1; boolean cont = b.flag();
                if(pre<=200) {
                    j.append(",\"rachPreambles\":").append(pre).append(",\"rachContention\":").append(cont);
                    add(t, "RACH: преамбул " + pre + (cont ? ", конфликт" : ""));
                    rachSummary[0]=pre;
                    rachSummary[1]=cont?1:0;
                }
            }
            if (rlf) rlfReport(b, j, t, ev);
            if (nce) {
                boolean late = b.flag(), v1020 = b.flag();
                if (late) b.skip(8 * b.length());
                if (v1020) {
                    boolean log = b.flag(), v1130 = b.flag();
                    if (log) throw new IndexOutOfBoundsException();     // logged MDT measurements: not walked
                    if (v1130) {
                        boolean cef = b.flag();
                        b.flag();                                       // further nonCriticalExtension (mobility history): not read
                        if (cef) connEstFail(b, j, t, ev, rachSummary);
                    }
                }
            }
        } catch (IndexOutOfBoundsException e) {
            if (j.length() == 0) return null;
            j.append(",\"partial\":true");
        }
        if (t.length() == 0) t.append("пустой отчёт");
        return new String[]{j.toString(), t.toString(), ev[0]};
    }

    /** UEInformationRequest-r9 (DL-DCCH c1 index 9): which reports the network asks for. Null if not this message. */
    static String ueInfoRequest(byte[] r, int d, int n) {
        OtaScan.Bits b = new OtaScan.Bits(r, d, n);
        try {
            if (b.read(1) != 0 || b.read(4) != 9) return null;
            b.read(2);
            if (b.read(1) != 0 || b.read(2) != 0) return null;
            b.flag();
            boolean rach = b.flag(), rlf = b.flag();
            return (rach ? "отчёт RACH" : "") + (rach && rlf ? " и " : "") + (rlf ? "отчёт о сбое (RLF)" : "") + (!rach && !rlf ? "без отчётов" : "");
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static void rlfReport(OtaScan.Bits b, StringBuilder j, StringBuilder t, String[] ev) {
        boolean ext = b.flag(), neigh = b.flag(), qP = b.flag();
        int rsrp = b.read(7) - 140; String rsrq = qP ? fmtHalf(b.read(6) - 40) : null;
        StringBuilder rt = new StringBuilder("сбой связи · последняя сота RSRP ").append(rsrp).append(rsrq != null ? " RSRQ " + rsrq : "");
        j.append(",\"rlfLastRsrp\":").append(rsrp);
        if (rsrq != null) j.append(",\"rlfLastRsrq\":").append(rsrq);
        if (neigh) {
            String nb = neighbours(b);
            if (!nb.isEmpty()) {
                j.append(",\"rlfNeighbours\":\"").append(nb).append('"');
                rt.append(" · соседи ").append(nb);
            }
        }
        String type = null, cause = null, cell = null, since = null, voice = null;
        if (ext) {
            OtaScan.Bits[] x = b.extensions();
            try {
                if (x.length > 0 && x[0] != null) {
                    OtaScan.Bits g = x[0];
                    boolean loc = g.flag(), failed = g.flag(), reest = g.flag(), tconn = g.flag(), ftype = g.flag(), prev = g.flag();
                    if (loc) skipLocation(g);
                    if (failed) cell = g.flag() ? "PCI " + g.read(9) + " EARFCN " + g.read(16) : cgiText(g);
                    String re = reest ? cgiText(g) : null;
                    int tc = tconn ? g.read(10) : -1;
                    if (ftype) type = g.flag() ? "неудачный хэндовер (HOF)" : "потеря радиосвязи (RLF)";
                    String pv = prev ? cgiText(g) : null;
                    if (cell != null) j.append(",\"rlfCell\":\"").append(cell).append('"');
                    if (re != null) { j.append(",\"rlfReestablishCell\":\"").append(re).append('"'); rt.append(" · восстановление на ").append(re); }
                    if (tc >= 0) { j.append(",\"rlfTimeConnFailureMs\":").append(tc * 100); rt.append(String.format(Locale.ROOT, " · через %.1f с после хэндовера", tc / 10.0)); }
                    if (pv != null) { j.append(",\"rlfPreviousCell\":\"").append(pv).append('"'); rt.append(" · хэндовер из ").append(pv); }
                    if (type != null) j.append(",\"rlfType\":\"").append(ftype && type.contains("HOF") ? "hof" : "rlf").append('"');
                }
                if (x.length > 1 && x[1] != null && x[1].flag()) {
                    int f = x[1].read(18) + 65536;
                    j.append(",\"rlfCellEarfcn\":").append(f);
                }
                if (x.length > 2 && x[2] != null) {
                    OtaScan.Bits g = x[2];
                    if (g.flag()) {
                        g.flag(); g.flag();
                        g.read(16);                                     // C-RNTI: not written
                        cause = RLF_CAUSE[g.read(2)];
                        int sec = g.read(18);
                        since = sec < 120 ? sec + " с" : sec < 7200 ? sec / 60 + " мин" : sec / 3600 + " ч";
                        j.append(",\"rlfCause\":\"").append(cause).append("\",\"rlfSinceS\":").append(sec);
                    }
                }
                if (x.length > 3 && x[3] != null) {
                    OtaScan.Bits g = x[3];
                    boolean tac = g.flag(), q = g.flag();
                    g.flag(); g.flag();
                    if (tac) { int v = g.read(16); j.append(",\"rlfCellTac\":").append(v); if (cell != null) cell += " TAC " + v; }
                    if (q) {                                            // extended RSRQ range (below -19.5 dB)
                        String v = fmtHalf(g.read(7) - 30 - 40);
                        j.append(",\"rlfLastRsrqExt\":").append(v);
                        int at = rt.indexOf(" RSRQ ");
                        if (at >= 0) { int e = rt.indexOf(" ", at + 6); rt.replace(at, e < 0 ? rt.length() : e, " RSRQ " + v); }
                    }
                }
                if (x.length > 4 && x[4] != null && x[4].flag()) { voice = "шёл голосовой вызов (QCI 1)"; j.append(",\"rlfVoice\":true"); }
            } catch (IndexOutOfBoundsException e) {
                j.append(",\"rlfPartial\":true");
            }
        }
        StringBuilder head = new StringBuilder(type != null ? type : "сбой связи");
        if (cause != null) head.append(", ").append(cause);
        if (cell != null) head.append(" · сота ").append(cell);
        if (since != null) head.append(" · ").append(since).append(" назад");
        if (voice != null) head.append(" · ").append(voice);
        add(t, "Отчёт RLF: " + head + " · " + rt.substring(rt.indexOf("последняя")));
        ev[0] = "Отчёт о сбое: " + head + " · RSRP " + rsrp;
    }

    private static void connEstFail(OtaScan.Bits b, StringBuilder j, StringBuilder t, String[] ev, int[] rachSummary) {
        boolean ext = b.flag(), loc = b.flag(), neigh = b.flag(), v1130 = b.flag();
        String cell = cgiText(b);
        if (loc) skipLocation(b);
        boolean qP = b.flag();
        int rsrp = b.read(7) - 140; String rsrq = qP ? fmtHalf(b.read(6) - 40) : null;
        String nb = neigh ? neighbours(b) : null;
        int pre = b.read(8) + 1; boolean cont = b.flag(), maxTx = b.flag(); int sec = b.read(18);
        if (pre <= 200 && sec <= 172800) {      // ranges of TS 36.331
            rachSummary[2] = pre; rachSummary[3] = cont ? 1 : 0; rachSummary[4] = maxTx ? 1 : 0; rachSummary[5] = sec;
        }
        j.append(",\"cefCell\":\"").append(cell).append("\",\"cefRsrp\":").append(rsrp);
        if (rsrq != null) j.append(",\"cefRsrq\":").append(rsrq);
        if (nb != null) j.append(",\"cefNeighbours\":\"").append(nb).append('"');
        j.append(",\"cefPreambles\":").append(pre).append(",\"cefContention\":").append(cont).append(",\"cefMaxTxPower\":").append(maxTx).append(",\"cefSinceS\":").append(sec);
        String h = "неудачное установление соединения · сота " + cell + " · RSRP " + rsrp + (rsrq != null ? " RSRQ " + rsrq : "")
            + " · преамбул " + pre + (cont ? ", конфликт" : "") + (maxTx ? ", мощность на максимуме" : "") + " · " + (sec < 120 ? sec + " с" : sec / 60 + " мин") + " назад";
        add(t, "Отчёт ConnEstFail: " + h + (nb != null ? " · соседи " + nb : ""));
        if (ev[0] == null) ev[0] = "Отчёт о сбое: " + h;
        if (v1130) throw new IndexOutOfBoundsException();
        if (ext) b.extensions();
    }

    /** measResultNeighCells-r9/-r11: EUTRA per frequency, UTRA per frequency, GERAN cells. */
    private static String neighbours(OtaScan.Bits b) {
        boolean eu = b.flag(), ut = b.flag(), ge = b.flag(), cd = b.flag();
        StringBuilder s = new StringBuilder();
        if (eu) {
            int nf = b.read(3) + 1;
            for (int f = 0; f < nf; f++) {
                int earfcn = b.read(16), k = b.read(3) + 1;
                s.append(s.length() == 0 ? "" : "; ").append(earfcn).append(':');
                for (int i = 0; i < k; i++) {
                    boolean cgi = b.flag(); int pci = b.read(9);
                    if (cgi) cgiEutra(b);
                    boolean e = b.flag(), pp = b.flag(), qp = b.flag();
                    String p = pp ? "" + (b.read(7) - 140) : "?", q = qp ? fmtHalf(b.read(6) - 40) : "?";
                    if (e) b.extensions();
                    s.append(' ').append(pci).append(' ').append(p).append('/').append(q);
                }
            }
        }
        if (ut) {
            int nf = b.read(3) + 1;
            for (int f = 0; f < nf; f++) {
                int uarfcn = b.read(14), k = b.read(3) + 1;
                s.append(s.length() == 0 ? "" : "; ").append("3G ").append(uarfcn).append(':');
                for (int i = 0; i < k; i++) {
                    if (b.flag()) throw new IndexOutOfBoundsException();
                    boolean tdd = b.flag(); int psc = b.read(tdd ? 7 : 9);
                    boolean e = b.flag(), rp = b.flag(), ep = b.flag();
                    String rscp = rp ? "" + (b.read(7) - 5 - 116) : "?";
                    if (ep) b.read(6);
                    if (e) b.extensions();
                    s.append(" PSC ").append(psc).append(' ').append(rscp);
                }
            }
        }
        if (ge) {
            int k = b.read(3) + 1;
            s.append(s.length() == 0 ? "" : "; ").append("2G:");
            for (int i = 0; i < k; i++) {
                boolean cgi = b.flag(); int arfcn = b.read(10); b.flag();
                int bsic = 8 * b.read(3) + b.read(3);
                if (cgi) throw new IndexOutOfBoundsException();
                boolean e = b.flag(); int rssi = b.read(6) - 110;
                if (e) b.extensions();
                s.append(' ').append(arfcn).append('/').append(bsic).append(' ').append(rssi);
            }
        }
        if (cd) throw new IndexOutOfBoundsException();
        return s.toString();
    }

    /** LocationInfo-r10 is skipped: it is the UE's position and is never written. */
    private static void skipLocation(OtaScan.Bits b) {
        boolean ext = b.flag(), hv = b.flag(), tod = b.flag();
        if (b.flag()) { b.read(7); b.skip(8 * b.length()); }        // locationCoordinates: extension alternative (open type)
        else { b.read(1); b.skip(8 * b.length()); }
        if (hv) b.skip(8 * b.length());
        if (tod) b.skip(8 * b.length());
        if (ext) b.extensions();
    }

    /** CellGlobalIdEUTRA as "250-01 ECI 0x7c45d12 (eNB 509021/18)". */
    private static String cgiText(OtaScan.Bits b) {
        String mcc = null;
        if (b.flag()) mcc = "" + b.read(4) + b.read(4) + b.read(4);
        int digits = b.read(1) + 2;
        StringBuilder mnc = new StringBuilder();
        for (int i = 0; i < digits; i++) mnc.append(b.read(4));
        int eci = b.read(28);
        return (mcc != null ? mcc + "-" : "") + mnc + String.format(Locale.ROOT, " ECI %d (eNB %d/%d)", eci, eci >> 8, eci & 255);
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
    /** Dedicated physical layer and SCells of the connection (NSG «PHY config» / «CA»). */
    void phyOverview(StringBuilder t, String prefix) {
        if (tm == null && cqi == null && sr == null && srs == null && ulPower == null && pdschPa == null && qam256 == null && sps == null && scells.isEmpty()) return;
        t.append(prefix).append("Физический уровень (RRC)\n");
        if (qam256 != null) t.append("    Таблица MCS DL: ").append(qam256 ? "256QAM (altCQI " + altCqi + ")" : "64QAM").append('\n');
        if (tm != null || pdschPa != null) t.append("    ").append(tm != null ? tm : "").append(tm != null && pdschPa != null ? " · " : "").append(pdschPa != null ? pdschPa : "").append('\n');
        if (cqi != null) t.append("    ").append(cqi).append('\n');
        if (sr != null) t.append("    ").append(sr).append('\n');
        if (srs != null) t.append("    ").append(srs).append('\n');
        if (ulPower != null) t.append("    ").append(ulPower).append('\n');
        if (sps != null) t.append("    ").append(sps).append(" (VoLTE)\n");
        for (Map.Entry<Integer, String> e : scells.entrySet()) t.append("    SCell").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
    }

    void overview(StringBuilder t, String prefix) {
        phyOverview(t, prefix);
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
