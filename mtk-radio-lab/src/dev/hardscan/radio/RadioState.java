package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

/**
 * Numbers for the graphic screen (RadioGraphView), refreshed with the NSG pages during a live capture:
 * per SIM the serving cell, signal, carriers, throughput and neighbours, plus a short history for the charts.
 * The decoders fill a Sim through their fill(...) methods; nothing here is written to the journal.
 */
final class RadioState {
    static final int NONE = Integer.MIN_VALUE;
    static final int HISTORY = 180;

    static final class Carrier {
        String label;
        int rsrp = NONE, rsrq = NONE, sinr = NONE;
        double bwMHz;
        boolean active, androidOnly;
        long configUntil, rxUntil;
    }

    static final class Neighbour {
        String label;
        int level = NONE, quality = NONE;
    }

    static final class Sim {
        int slot;
        boolean data, android;
        String tech, rrc, plmn, cell, extra, icon, androidCa;
        /** Android: service state other than in service, roaming / shared network (MOCN) note. */
        String service, roam;
        int band = NONE, earfcn = NONE, pci = NONE;
        double bwMHz;
        // LTE
        int rsrp = NONE, rsrq = NONE, sinr = NONE, rssi = NONE, cqi = NONE, ri = NONE, blerDl = NONE, blerUl = NONE;
        double dlMbps = -1, ulMbps = -1;
        // GSM (in a call or idle)
        int rxlev = NONE, rxqual = NONE, ci = NONE, c1 = NONE;
        String codec, ta;
        // LTE, computed (1.58): path loss = SIB2 referenceSignalPower − RSRP; Tx ≈ Pcmax − PHR; DL modulation by MCS.
        int pathLoss = NONE, txDbm = NONE, mcsDl = NONE;
        String modDl;
        final List<Carrier> carriers = new ArrayList<>();
        final List<Neighbour> neighbours = new ArrayList<>();
        int handovers, releases;

        boolean lte() { return "LTE".equals(tech); }
        /** LTE, NR and 3G share the RSRP/RSRQ/SINR fields (RSCP and Ec/No in 3G). */
        boolean rsrpLike() { return "LTE".equals(tech) || "NR".equals(tech) || "3G".equals(tech); }
        boolean empty() { return tech == null; }
    }

    /** One second of the charts. */
    static final class Point {
        long ms;
        int rsrp = NONE, sinr = NONE, rxlev = NONE;
        double dl = -1, ul = -1;
    }

    static final class Snap {
        long nowMs;
        int dataSlot = -1;
        final Sim[] sims = {new Sim(), new Sim()};
        List<String> events = new ArrayList<>();
        /** GPS line of the screen (Android location), or null. */
        String gps;
        @SuppressWarnings("unchecked")
        final List<Point>[] history = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    }

    static volatile Snap latest;
    @SuppressWarnings("unchecked")
    private static final List<Point>[] hist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    private static long lastPointMs = -1;

    private RadioState() {}

    static synchronized void reset() {
        latest = null;
        hist[0].clear();
        hist[1].clear();
        lastPointMs = -1;
    }

    static synchronized void update(L1CellScan cells, AndroidGsmCell gsm, int dataSlot, long nowMs) {
        Snap s = new Snap();
        s.nowMs = nowMs;
        s.dataSlot = dataSlot;
        for (int slot = 0; slot < 2; slot++) {
            Sim m = s.sims[slot];
            m.slot = slot;
            m.data = slot == dataSlot;
            cells.icd.fill(m, slot, nowMs);
            if (m.rsrp == NONE && (m.tech == null || m.lte())) {
                // 0x415f comes about once a second while connected; the serving cell of 0x59ff/0x5bed fills the gaps.
                NeighborScan.Cell sc = cells.meas.servingCell(slot, nowMs);
                if (sc != null) {
                    m.tech = "LTE";
                    if (m.earfcn == NONE && sc.earfcn > 0) { m.earfcn = sc.earfcn; m.pci = sc.pci; } // 0x59ff v95 may lack the identity
                    m.rsrp = Math.round(sc.rsrpQ / 4f);
                    m.rsrq = Math.round(sc.rsrqQ / 4f);
                    m.sinr = Math.round(sc.sinrQ / 4f);
                }
            }
            pcellBw(m);
            if (m.lte()) lteExtras(m, cells, slot, nowMs);
            // The PCell row of a configured CA set without 0x415f: it carries the serving cell's level.
            if (m.rsrp != NONE) for (Carrier k : m.carriers)
                if (k.label.startsWith("PCell") && !k.active) { k.active = true; k.rsrp = m.rsrp; k.rsrq = m.rsrq; k.sinr = m.sinr; }
            boolean callHere = cells.gsmIdle.inCall() && cells.gsm.slot == slot;
            if (!callHere && cells.gsmIdle.active(slot, nowMs) && cells.gsmIdle.lastMs(slot) >= cells.gsm.lastMs()) cells.gsmIdle.fill(m, slot, nowMs);
            else {
                cells.gsm.fill(m, slot, nowMs);
                if ("2G".equals(m.tech) && m.ci == NONE) m.ci = cells.gsmIdle.dedicatedCi(slot, nowMs);
                // Hopping channel and no handover: the call stays on the cell it was set up on (camped before the call).
                if ("2G".equals(m.tech) && m.earfcn == NONE && cells.gsmIdle.campArfcn(slot) > 0) m.earfcn = cells.gsmIdle.campArfcn(slot);
            }
            m.ta = AndroidLteTa.line(slot, nowMs);
            if (m.ta != null) m.ta = m.ta.replaceFirst("^TA ", "");
            if (cells.sip.codec != null && cells.sip.slot == slot) m.codec = cells.sip.codec;
        }
        s.events = cells.events.recent(8);
        boolean second = lastPointMs < 0 || nowMs - lastPointMs >= 1000 || nowMs < lastPointMs;
        for (int slot = 0; slot < 2; slot++) {
            List<Point> h = hist[slot];
            Sim m = s.sims[slot];
            if (second && !m.empty()) {
                Point p = new Point();
                p.ms = nowMs;
                p.rsrp = m.rsrp;
                p.sinr = m.sinr;
                p.rxlev = m.rxlev;
                p.dl = m.dlMbps;
                p.ul = m.ulMbps;
                h.add(p);
                while (h.size() > HISTORY) h.remove(0);
            }
            s.history[slot].addAll(h);
        }
        if (second) lastPointMs = nowMs;
        latest = s;
    }

    /** Path loss, estimated PUSCH power and DL modulation of an LTE SIM from data already decoded. */
    static void lteExtras(Sim m, L1CellScan cells, int slot, long nowMs) {
        OtaScan.CellSi si = m.earfcn != NONE && m.pci != NONE ? cells.ota.cellInfo(slot, m.earfcn, m.pci) : null;
        if (si != null && si.rsPower != Integer.MIN_VALUE && m.rsrp != NONE) {
            int pl = si.rsPower - m.rsrp;
            if (pl > 40 && pl < 180) m.pathLoss = pl;
        }
        int ph = cells.icd.phrDb(slot, nowMs);
        if (ph != NONE) {
            int pcmax = si != null && si.pMax != Integer.MIN_VALUE ? Math.min(23, si.pMax) : 23;
            m.txDbm = Math.min(pcmax, pcmax - ph);   // PHR = Pcmax − P_PUSCH; negative PHR: power-limited at Pcmax
        }
        int mcs = cells.dsp.mcs(slot, 0, nowMs);
        if (mcs >= 0 && mcs <= 31) {
            m.mcsDl = mcs;
            m.modDl = modulation(mcs, Boolean.TRUE.equals(cells.ota.meas[slot].qam256));
        }
    }

    /** Downlink carrier frequency in MHz of an LTE EARFCN or GSM ARFCN (common bands), NaN when unknown. */
    static double dlMHz(String tech, int ch) {
        if (ch == NONE || ch < 0) return Double.NaN;
        if ("2G".equals(tech)) {
            if (ch <= 124) return 935 + 0.2 * ch;
            if (ch >= 975 && ch <= 1023) return 935 + 0.2 * (ch - 1024);
            if (ch >= 512 && ch <= 885) return 1805.2 + 0.2 * (ch - 512);
            return Double.NaN;
        }
        if (!"LTE".equals(tech)) return Double.NaN;
        // {first EARFCN, last EARFCN, F_DL_low MHz}; TS 36.101 table 5.7.3-1
        double[][] t = {{0, 599, 2110}, {1200, 1949, 1805}, {2750, 3449, 2620}, {3450, 3799, 925}, {6150, 6449, 791},
            {9210, 9659, 758}, {9870, 9919, 462.5}, {9920, 10359, 1452}, {37750, 38249, 2570}, {38650, 39649, 2300},
            {39650, 41589, 2496}, {41590, 43589, 3400}};
        for (double[] b : t) if (ch >= b[0] && ch <= b[1]) return b[2] + 0.1 * (ch - b[0]);
        return Double.NaN;
    }

    /** DL modulation of an MCS index (3GPP TS 36.213 tables 7.1.7.1-1 and -1A for 256QAM). */
    static String modulation(int mcs, boolean qam256) {
        if (mcs >= 29) return null;   // retransmission indices carry no modulation
        if (qam256) return mcs <= 4 ? "QPSK" : mcs <= 10 ? "16QAM" : mcs <= 19 ? "64QAM" : mcs <= 27 ? "256QAM" : null;
        return mcs <= 9 ? "QPSK" : mcs <= 16 ? "16QAM" : "64QAM";
    }

    /** The PCell row takes the cell's bandwidth when its own is unknown, so the CA total can be shown. */
    private static void pcellBw(Sim r) {
        if (!(r.bwMHz > 0)) return;
        for (Carrier k : r.carriers) if (k.label.startsWith("PCell") && !(k.bwMHz > 0)) k.bwMHz = r.bwMHz;
    }

    @SuppressWarnings("unchecked")
    private static final List<Point>[] uiHist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    private static long uiLastMs = -1;

    /**
     * Screen snapshot: the modem's values where a SIM has them, Android's values otherwise and for what the modem
     * lacks (operator, band, bandwidth, cell, TA, carriers, throughput). The chart history is kept here, one point per
     * call (the UI calls once a second), so it runs with or without a capture.
     */
    static synchronized Snap merge(Snap modem, Sim[] android, int androidData, long nowMs) {
        Snap s = new Snap();
        s.nowMs = nowMs;
        s.dataSlot = androidData >= 0 ? androidData : modem != null ? modem.dataSlot : -1;
        if (modem != null) s.events = modem.events;
        for (int slot = 0; slot < 2; slot++) {
            Sim m = modem != null && !modem.sims[slot].empty() ? modem.sims[slot] : null;
            Sim a = android != null ? android[slot] : null;
            Sim r;
            if (m == null) r = a != null ? a : new Sim();
            else {
                r = m;
                if (a != null && !a.empty()) {
                    boolean same = a.tech != null && a.tech.equals(m.tech);
                    if (r.plmn == null) r.plmn = a.plmn;
                    if (same && r.band == NONE) r.band = a.band;
                    if (same && r.bwMHz <= 0) r.bwMHz = a.bwMHz;
                    if (same && r.cell == null) r.cell = a.cell;
                    if (r.ta == null) r.ta = a.ta;
                    if (same && r.rsrp == NONE && r.rxlev == NONE) {
                        r.rsrp = a.rsrp; r.rsrq = a.rsrq; r.sinr = a.sinr; r.rxlev = a.rxlev; r.rxqual = a.rxqual;
                        if (r.rssi == NONE) r.rssi = a.rssi;
                        if (r.cqi == NONE) r.cqi = a.cqi;
                    }
                    // With root the modem's carrier set is the truth; Android's list (it can lag behind) is only noted.
                    if (same && r.carriers.size() <= 1 && a.carriers.size() > 1) {
                        StringBuilder t = new StringBuilder("Android: ").append(a.carriers.size()).append(" несущие, ");
                        for (int i = 0; i < a.carriers.size(); i++) t.append(i == 0 ? "" : " + ").append(mhz(a.carriers.get(i).bwMHz));
                        r.androidCa = t.append(" МГц; модем — без SCell").toString();
                    }
                    if (same && r.neighbours.isEmpty()) r.neighbours.addAll(a.neighbours);
                    if (r.dlMbps < 0 && a.dlMbps >= 0) { r.dlMbps = a.dlMbps; r.ulMbps = a.ulMbps; }
                    if (r.extra == null) r.extra = a.extra;
                    if (r.icon == null) r.icon = a.icon;
                    if (r.service == null) r.service = a.service;
                    if (r.roam == null) r.roam = a.roam;
                }
                pcellBw(r);
            }
            r.slot = slot;
            r.data = slot == s.dataSlot;
            s.sims[slot] = r;
        }
        boolean second = uiLastMs < 0 || nowMs - uiLastMs >= 900 || nowMs < uiLastMs;
        for (int slot = 0; slot < 2; slot++) {
            List<Point> h = uiHist[slot];
            Sim m = s.sims[slot];
            if (second && !m.empty()) {
                Point p = new Point();
                p.ms = nowMs;
                p.rsrp = m.rsrp;
                p.sinr = m.sinr;
                p.rxlev = m.rxlev;
                p.dl = m.dlMbps;
                p.ul = m.ulMbps;
                h.add(p);
                while (h.size() > HISTORY) h.remove(0);
            }
            s.history[slot].addAll(h);
        }
        if (second) uiLastMs = nowMs;
        return s;
    }

    static String mhz(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    /** Russian operator names for the PLMNs seen in the recordings; others stay as MCC-MNC. */
    static String operator(int mcc, int mnc) {
        if (mcc == 250) switch (mnc) {
            case 1: return "МТС";
            case 2: return "МегаФон";
            case 11: return "Yota";
            case 20: return "Т2";
            case 99: return "Билайн";
            default: break;
        }
        return mcc + "-" + (mnc < 10 ? "0" : "") + mnc;
    }
}
