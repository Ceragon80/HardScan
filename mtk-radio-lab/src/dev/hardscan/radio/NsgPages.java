package dev.hardscan.radio;

/**
 * Pages of the live screen in the spirit of NSG: one text per tab, rebuilt with every refresh of the live session.
 * Page 0 is the existing dashboard, built by the activity itself.
 */
final class NsgPages {
    private NsgPages() {}

    static final String[] NAMES = {"Сводка", "LTE соты", "Сота LTE", "RACH/RRC", "Измерения", "CA/MIMO", "Мощность/MCS", "Сигнализация", "События", "GSM"};
    static volatile String[] latest = new String[NAMES.length];

    static void update(L1CellScan cells, AndroidGsmCell gsm, int dataSlot, LtePowerMcs power, long nowMs) {
        String[] p = new String[NAMES.length];
        p[1] = perSim(cells, dataSlot, (t, s) -> {
            boolean any = cells.icd.cellPage(t, s, nowMs);
            String ta = AndroidLteTa.line(s, nowMs);
            if (ta != null) { t.append("Timing Advance (Android): ").append(ta).append('\n'); any = true; }
            return any;
        }, "нет свежих измерений LTE");
        p[2] = perSim(cells, dataSlot, (t, s) -> {
            String sc = cells.ota.sibCell(s);
            IcdScan.Cc pc = cells.icd.pcell(s);
            String pcCell = pc == null ? null : pc.earfcn + "/" + pc.pci;
            if (pcCell != null && !cells.ota.sibsReadHere(s, pcCell)) {
                SibCache.Lte e = SibCache.get(pcCell);
                if (e != null) {
                    t.append("PCell ").append(pcCell).append(" · SIB из сохранённых (прочитаны ")
                        .append(new java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.ROOT).format(new java.util.Date(e.wallMs))).append(")\n");
                    if (e.sib1 != null) t.append(e.sib1).append('\n');
                    for (String x : e.sibs) if (x != null) t.append(x).append('\n');
                    t.append('\n');
                }
                if (sc != null && !sc.equals(pcCell))
                    t.append("В этой записи SIB PCell ").append(pcCell).append(" не читались; ниже SIB соты ")
                        .append(sc).append(" (прочитаны при выборе соты, поиске или по запросу CGI)\n");
                boolean any = cells.ota.configPage(t, s);
                return any || e != null;
            }
            return cells.ota.configPage(t, s);
        }, "SIB соты ещё не прочитаны (появляются при выборе соты)");
        p[3] = perSim(cells, dataSlot, (t, s) -> { int len = t.length(); cells.icd.rrcStats(t, s); cells.ota.rrcPage(t, s); return t.length() > len; }, "нет данных RRC");
        p[4] = perSim(cells, dataSlot, (t, s) -> cells.ota.measPage(t, s), "конфигурация измерений приходит в RRC Reconfiguration в соединении");
        p[5] = perSim(cells, dataSlot, (t, s) -> {
            boolean any = cells.icd.mimoPage(t, s, nowMs);
            int l = t.length();
            t.append("BLER по несущим и кодовым словам (ICD, за 1 с)\n");
            if (!cells.icd.blerText(t, s, nowMs)) { t.setLength(l); return any; }
            return true;
        }, "нет свежих измерений несущих");
        p[6] = powerPage(cells, dataSlot, power, nowMs);
        StringBuilder sig = new StringBuilder();
        if (cells.sip.page(sig.append("VoLTE (IMS SIP)\n"))) sig.append('\n'); else sig.setLength(0);
        sig.append("LTE (RRC, NAS)\n");
        cells.ota.signalling(sig, true, 60);
        sig.append("\nGSM\n");
        cells.ota.signalling(sig, false, 30);
        p[7] = sig.toString();
        String ev = cells.events.text();
        p[8] = ev.isEmpty() ? "событий пока нет" : ev;
        StringBuilder g = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder s = new StringBuilder();
            // Only a SIM that is in 2G now (or in a 2G call): the last 2G values of a SIM back in LTE would mislead
            boolean call = cells.gsmIdle.inCall() && cells.gsm.slot == slot;
            if (cells.rat.rat(slot) == 1 && !call) continue;
            if (cells.gsmIdle.active(slot, nowMs)) cells.gsmIdle.overview(s, slot, nowMs);
            if (call || cells.gsm.slot == slot && cells.rat.rat(slot) == 0) cells.gsm.overview(s, slot, nowMs);
            cells.ota.gsmAccess.page(s, slot, nowMs);
            String a = gsm == null ? null : gsm.line(slot);
            if (a != null) s.append("  ").append(a).append('\n');
            if (s.length() > 0) g.append("━━ SIM").append(slot + 1).append(" ━━\n").append(s);
        }
        p[9] = g.length() == 0 ? "SIM сейчас не в 2G" : g.toString();
        latest = p;
    }

    /** Uplink power and DL MCS come from the DMF trace of the data SIM only; PHR from ICD for both SIMs. */
    private static String powerPage(L1CellScan cells, int dataSlot, LtePowerMcs power, long nowMs) {
        StringBuilder t = new StringBuilder();
        StringBuilder s = new StringBuilder();
        int rsrp = Integer.MIN_VALUE; OtaScan.CellSi si = null; String phr = null; Boolean q256 = null;
        if (dataSlot >= 0 && dataSlot < 2) {
            IcdScan.Cc pc = cells.icd.pcell(dataSlot);
            if (pc != null) { rsrp = pc.rsrp; si = cells.ota.cellInfo(dataSlot, pc.earfcn, pc.pci); }
            phr = cells.icd.phr(dataSlot, nowMs);
            q256 = cells.ota.meas[dataSlot].qam256;
        }
        if (power != null && power.page(s, rsrp, si, phr, q256))
            t.append("━━ ").append(dataSlot >= 0 ? "SIM" + (dataSlot + 1) + " · данные" : "SIM данных не определена").append(" ━━\n").append(s).append('\n');
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder b = new StringBuilder();
            if (cells.icd.blerText(b, slot, nowMs)) t.append("SIM").append(slot + 1).append(" · BLER/iBLER по несущим (ICD)\n").append(b);
        }
        for (int slot = 0; slot < 2; slot++) {
            String ta = AndroidLteTa.line(slot, nowMs);
            if (ta != null) t.append("SIM").append(slot + 1).append(" · Timing Advance (Android): ").append(ta).append('\n');
        }
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder b = new StringBuilder();
            if (cells.icd.taText(b, slot, nowMs)) t.append("SIM").append(slot + 1).append(" · TA / RACH (ICD+)\n").append(b);
        }
        for (int slot = 0; slot < 2; slot++) {
            if (slot == dataSlot) continue;
            String o = cells.icd.phr(slot, nowMs);
            if (o != null) t.append("━━ SIM").append(slot + 1).append(" ━━\n  PHR ").append(o).append('\n');
        }
        if (t.length() > 0) t.append("Мощность и MCS по каналам модем отдаёт только для SIM данных (трасса DMF).\n"
            + "Таблица MCS (64QAM или 256QAM) берётся из RRC: altCQI-Table-r12 в настройках физического уровня.");
        return t.length() == 0 ? "нет данных мощности и MCS (появляются при передаче данных)" : t.toString();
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
