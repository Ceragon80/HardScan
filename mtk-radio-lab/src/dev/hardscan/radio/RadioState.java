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
        boolean active;
    }

    static final class Neighbour {
        String label;
        int level = NONE, quality = NONE;
    }

    static final class Sim {
        int slot;
        boolean data;
        String tech, rrc, plmn, cell, extra;
        int band = NONE, earfcn = NONE, pci = NONE;
        double bwMHz;
        // LTE
        int rsrp = NONE, rsrq = NONE, sinr = NONE, rssi = NONE, cqi = NONE, ri = NONE, blerDl = NONE, blerUl = NONE;
        double dlMbps = -1, ulMbps = -1;
        // GSM (in a call or idle)
        int rxlev = NONE, rxqual = NONE, ci = NONE, c1 = NONE;
        String codec, ta;
        final List<Carrier> carriers = new ArrayList<>();
        final List<Neighbour> neighbours = new ArrayList<>();
        int handovers, releases;

        boolean lte() { return "LTE".equals(tech); }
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
            boolean callHere = cells.gsmIdle.inCall() && cells.gsm.slot == slot;
            if (!callHere && cells.gsmIdle.active(slot, nowMs) && cells.gsmIdle.lastMs(slot) >= cells.gsm.lastMs()) cells.gsmIdle.fill(m, slot, nowMs);
            else {
                cells.gsm.fill(m, slot, nowMs);
                if ("2G".equals(m.tech) && m.ci == NONE) m.ci = cells.gsmIdle.dedicatedCi(slot, nowMs);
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
