package dev.hardscan.radio;

/**
 * One screen of the most useful values per SIM, in the spirit of NSG / Cellular-Pro: serving cell, signal,
 * carriers, throughput, voice, neighbours and a list of recent events. Details follow in the blocks below it.
 */
final class RadioOverview {
    private RadioOverview() {}

    static String render(L1CellScan cells, AndroidGsmCell gsm, int dataSlot, long nowMs) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            StringBuilder s = new StringBuilder();
            boolean lte = cells.icd.overview(s, slot, nowMs);
            String ta = cells.icd.timingAdvance(slot, nowMs);
            if (ta != null) s.append("  TA ").append(ta.replaceFirst("^TA ", "")).append('\n');
            if (cells.sip.codec != null && cells.sip.slot == slot) s.append("  Кодек VoLTE ").append(cells.sip.codec).append('\n');
            String fail = cells.ota.lastFailure(slot);
            if (fail != null) s.append("  Последний сбой: ").append(fail).append('\n');
            int len = s.length();
            cells.mipc.overview(s, slot, nowMs);
            // A call's measurement reports win while they are newer than the idle ones of the same SIM.
            if (!(cells.gsmIdle.inCall() && cells.gsm.slot == slot) && cells.gsmIdle.active(slot, nowMs) && cells.gsmIdle.lastMs(slot) >= cells.gsm.lastMs()) cells.gsmIdle.overview(s, slot, nowMs);
            else cells.gsm.overview(s, slot, nowMs);
            String g = gsm == null ? null : gsm.line(slot);
            if (g != null) s.append("  ").append(g).append('\n');
            if (!lte && s.length() == 0) continue;
            t.append("━━ SIM").append(slot + 1).append(slot == dataSlot ? " · данные" : "").append(" ━━\n").append(s);
        }
        String ev = cells.events.text();
        if (t.length() == 0 && ev.isEmpty() && cells.ota.messages == 0) return "";
        StringBuilder o = new StringBuilder();
        cells.ota.overview(o);
        return "СВОДКА\n" + t + ev + o + "\n";
    }
}
