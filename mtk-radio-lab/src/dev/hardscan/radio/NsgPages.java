package dev.hardscan.radio;

/**
 * Pages of the live screen in the spirit of NSG: one text per tab, rebuilt with every refresh of the live session.
 * Page 0 is the existing dashboard, built by the activity itself.
 */
final class NsgPages {
    private NsgPages() {}

    static final String[] NAMES = {"Сводка", "LTE соты", "Сота LTE", "RACH/RRC", "Измерения", "CA/MIMO", "Сигнализация", "События", "GSM"};
    static volatile String[] latest = new String[NAMES.length];

    static void update(L1CellScan cells, AndroidGsmCell gsm, int dataSlot, long nowMs) {
        String[] p = new String[NAMES.length];
        p[1] = perSim(cells, dataSlot, (t, s) -> cells.icd.cellPage(t, s, nowMs), "нет свежих измерений LTE");
        p[2] = perSim(cells, dataSlot, (t, s) -> cells.ota.configPage(t, s), "SIB соты ещё не прочитаны (появляются при выборе соты)");
        p[3] = perSim(cells, dataSlot, (t, s) -> { int len = t.length(); cells.icd.rrcStats(t, s); cells.ota.rrcPage(t, s); return t.length() > len; }, "нет данных RRC");
        p[4] = perSim(cells, dataSlot, (t, s) -> cells.ota.measPage(t, s), "конфигурация измерений приходит в RRC Reconfiguration в соединении");
        p[5] = perSim(cells, dataSlot, (t, s) -> cells.icd.mimoPage(t, s, nowMs), "нет свежих измерений несущих");
        StringBuilder sig = new StringBuilder("LTE (RRC, NAS)\n");
        cells.ota.signalling(sig, true, 60);
        sig.append("\nGSM\n");
        cells.ota.signalling(sig, false, 30);
        p[6] = sig.toString();
        String ev = cells.events.text();
        p[7] = ev.isEmpty() ? "событий пока нет" : ev;
        StringBuilder g = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder s = new StringBuilder();
            // Only a SIM that is in 2G now (or in a 2G call): the last 2G values of a SIM back in LTE would mislead
            boolean call = cells.gsmIdle.inCall() && cells.gsm.slot == slot;
            if (cells.rat.rat(slot) == 1 && !call) continue;
            if (cells.gsmIdle.active(slot, nowMs)) cells.gsmIdle.overview(s, slot, nowMs);
            if (call || cells.gsm.slot == slot && cells.rat.rat(slot) == 0) cells.gsm.overview(s, slot, nowMs);
            String a = gsm == null ? null : gsm.line(slot);
            if (a != null) s.append("  ").append(a).append('\n');
            if (s.length() > 0) g.append("━━ SIM").append(slot + 1).append(" ━━\n").append(s);
        }
        p[8] = g.length() == 0 ? "SIM сейчас не в 2G" : g.toString();
        latest = p;
    }

    interface Part { boolean add(StringBuilder t, int slot); }

    private static String perSim(L1CellScan cells, int dataSlot, Part part, String empty) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder s = new StringBuilder();
            if (!part.add(s, slot)) continue;
            t.append("━━ SIM").append(slot + 1).append(slot == dataSlot ? " · данные" : "").append(" ━━\n").append(s).append('\n');
        }
        return t.length() == 0 ? empty : t.toString();
    }
}
