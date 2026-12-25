package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Last values used by the overview only, never by logs, app state, or graphs. */
final class OverviewHistory {
    private final Cell[] cells = {new Cell(), new Cell()};

    void update(RadioState.Snap snap) {
        for (int slot = 0; slot < cells.length; slot++) cells[slot].update(snap.sims[slot], snap.fromModem, snap.nowMs);
    }

    Cell cell(int slot) { return cells[slot]; }

    static final class Reading {
        final Object value;
        final long at;
        Reading(Object value, long at) { this.value = value; this.at = at; }
    }

    static final class Cell {
        private final Map<String,Reading> last = new HashMap<>();
        private boolean valid, modem;
        private int channel, pci, eci, tac, releases;
        private long epoch, identity, now;
        private String network;

        void update(RadioState.Sim sim, boolean modemSource, long at) {
            boolean good = sim.lte() && sim.earfcn != RadioState.NONE && sim.pci != RadioState.NONE
                    && (modemSource ? sim.pcellMs > 0 && sim.displaySince > 0 && sim.identitySince > 0
                                    : sim.eci > 0 && sim.pcellMs > 0)
                    && at >= sim.pcellMs && at - sim.pcellMs <= 10000;
            if (!valid || !good || now > at || modem != modemSource || channel != sim.earfcn || pci != sim.pci
                    || epoch != sim.displaySince || identity != sim.identitySince || releases != sim.releases
                    || conflict(eci,sim.eci) || conflict(tac,sim.tac)
                    || (network != null && sim.networkCode != null && !network.equals(sim.networkCode))) {
                last.clear();
                eci = tac = RadioState.NONE;
                network = null;
            }
            now = at;
            valid = good; modem = modemSource; channel = sim.earfcn; pci = sim.pci;
            epoch = sim.displaySince; identity = sim.identitySince; releases = sim.releases;
            if (!valid) return;
            if (sim.eci != RadioState.NONE) eci = sim.eci;
            if (sim.tac != RadioState.NONE) tac = sim.tac;
            if (sim.networkCode != null) network = sim.networkCode;
            put("RSRP",sim.rsrp); put("RSRQ",sim.rsrq); put("SINR",sim.sinr);
            put("CQI",sim.cqi); put("RI",sim.ri);
            put("RSSI", sim.rssi); put("BLER DL", sim.blerDl); put("BLER UL", sim.blerUl); put("iBLER UL", sim.iblerUl);
            put("Tx по PHR", sim.txDbm); put("Path Loss", sim.pathLoss);
            if (sim.dlMbps >= 0) put("DL",sim.dlMbps);
            if (sim.ulMbps >= 0) put("UL",sim.ulMbps);
            if (sim.bwMHz > 0) put("Ширина",sim.bwMHz);
            if (sim.rlcUl != null) put("RLC UL",sim.rlcUl);
            if (sim.broadcast != null && at <= sim.broadcastUntil) last.put("SIB1",new Reading(sim.broadcast,now));
            if (!sim.neighbours.isEmpty()) put("Соседи", new ArrayList<>(sim.neighbours));
        }

        private static boolean conflict(int old, int next) { return old != RadioState.NONE && next != RadioState.NONE && old != next; }
        private void put(String key, int value) { if (value != RadioState.NONE && value != -255 && value != 255) put(key,Integer.valueOf(value)); }
        private void put(String key, Object value) { last.put(key,new Reading(value,now)); }
        Reading get(String key) { return last.get(key); }
    }
}
