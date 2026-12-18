package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Uplink power and downlink MCS of the data SIM from the DMF trace, over a sliding window of 5 s.
 *
 * Meaning checked on recordings 1796839289462 (speed test, 1425/356) and 1796876468626 (3623/467):
 *  - lte_pathloss[0] = SIB2 referenceSignalPower − RSRP within about 2 dB (PL 127 at RSRP −111, 133 at −116, 138 at −120);
 *  - lte_power[0] = PUSCH transmit power, dBm: 21–23 at those path losses, where P0 + α·PL (−96 + 133) far exceeds
 *    Pcmax 23, in step with PHR −15…−20 dB from ICD 0x1d401;
 *  - lte_power / lte_pathloss without an index are running sums of the same samples and are not shown;
 *  - pwr_lte changes every few ms (15…23): a transmit power, which channel is unknown, shown raw.
 */
final class LtePowerMcs {
    static final long WINDOW_MS = Long.getLong("power.window", 5000);
    private static final String[] KEYS = {"lte_power[0]", "lte_pathloss[0]", "pwr_lte", "lte_dl_mcs", "cqi_codeword_0",
        "rank_indicator", "dl_bler", "ul_bler", "ul_grant", "tx_antenna", "rsrq_rx0", "rsrq_rx1", "rsrp_rx0", "rsrp_rx1"};
    private final Map<String, ArrayDeque<long[]>> series = new HashMap<>();
    private long lastMs;

    LtePowerMcs() { for (String k : KEYS) series.put(k, new ArrayDeque<>()); }

    synchronized void accept(String field, int value, long timeMs) {
        ArrayDeque<long[]> q = series.get(field);
        if (q == null) return;
        q.addLast(new long[]{timeMs, value});
        if (timeMs > lastMs) lastMs = timeMs;
        while (q.size() > 2000) q.pollFirst();
    }

    synchronized void reset() { for (ArrayDeque<long[]> q : series.values()) q.clear(); }

    /** {last, min, mean*10, max, n} of a field over the window, or null. */
    private int[] stats(String field) {
        ArrayDeque<long[]> q = series.get(field);
        while (!q.isEmpty() && lastMs - q.peekFirst()[0] > WINDOW_MS) q.pollFirst();
        if (q.isEmpty()) return null;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE; long sum = 0;
        for (long[] s : q) { min = (int) Math.min(min, s[1]); max = (int) Math.max(max, s[1]); sum += s[1]; }
        return new int[]{(int) q.peekLast()[1], min, (int) Math.round(sum * 10.0 / q.size()), max, q.size()};
    }

    private static String fmt(int[] s, String unit) {
        return String.format(Locale.ROOT, "%d%s (5 с: %d…%d, ср %.1f, n %d)", s[0], unit, s[1], s[3], s[2] / 10.0, s[4]);
    }

    /** Modulation of a PDSCH MCS: 64QAM table 36.213 7.1.7.1-1, or the 256QAM table 7.1.7.1-1A when RRC set altCQI-Table-r12. */
    static String modulation(int mcs, boolean qam256) {
        if (qam256) return mcs <= 4 ? "QPSK" : mcs <= 10 ? "16QAM" : mcs <= 19 ? "64QAM" : mcs <= 27 ? "256QAM" : "повтор";
        return mcs <= 9 ? "QPSK" : mcs <= 16 ? "16QAM" : mcs <= 28 ? "64QAM" : "повтор";
    }
    private static int bucket(int mcs, boolean qam256) {
        String m = modulation(mcs, qam256);
        return m.equals("QPSK") ? 0 : m.equals("16QAM") ? 1 : m.equals("64QAM") ? 2 : m.equals("256QAM") ? 3 : 4;
    }

    /**
     * Page section; rsrp of the data SIM's PCell (dBm, or MIN_VALUE), its SIB1/SIB2 (may be null) and the ICD PHR line.
     */
    synchronized boolean page(StringBuilder t, int rsrp, OtaScan.CellSi si, String phr, Boolean qam256) {
        boolean q256 = Boolean.TRUE.equals(qam256);
        int len = t.length();
        int[] ptx = stats("lte_power[0]"), pl = stats("lte_pathloss[0]"), pw = stats("pwr_lte");
        if (ptx != null || pl != null || pw != null || phr != null) {
            t.append("Передатчик (UL)\n");
            int pcmax = si != null && si.pMax != Integer.MIN_VALUE ? Math.min(23, si.pMax) : 23;
            if (ptx != null) t.append("  PUSCH Tx ").append(fmt(ptx, " дБм")).append(ptx[0] >= pcmax - 1 ? " · у предела Pcmax " + pcmax : "").append('\n');
            if (pw != null) t.append("  pwr_lte (канал не известен) ").append(fmt(pw, "")).append('\n');
            if (phr != null) t.append("  PHR ").append(phr).append('\n');
            if (pl != null) {
                t.append("  Потери PL ").append(fmt(pl, " дБ")).append('\n');
                if (si == null || si.rsPower == Integer.MIN_VALUE) t.append("  SIB2 соты ещё не прочитан: проверки PL = RS − RSRP нет\n");
                else {
                    t.append("  RS SIB2 ").append(si.rsPower).append(" дБм");
                    if (rsrp != Integer.MIN_VALUE) t.append(" − RSRP ").append(rsrp).append(" = ").append(si.rsPower - rsrp).append(" дБ");
                    t.append('\n');
                    if (si.p0Pusch != Integer.MIN_VALUE && si.alpha >= 0) {
                        double open = si.p0Pusch + si.alpha * pl[0];
                        t.append(String.format(Locale.ROOT, "  P0 %d + α %s·PL = %.0f дБм на 1 RB%s\n", si.p0Pusch, trim(si.alpha), open,
                            open >= pcmax ? " → ограничено Pcmax" : ""));
                    }
                }
            }
        }
        int[] mcs = stats("lte_dl_mcs"), cqi = stats("cqi_codeword_0"), ri = stats("rank_indicator"), tx = stats("tx_antenna");
        int[] dlb = stats("dl_bler"), ulb = stats("ul_bler"), grant = stats("ul_grant");
        if (mcs != null || cqi != null || dlb != null || ri != null) {
            t.append("Приём (DL)\n");
            if (mcs != null) {
                t.append("  MCS DL ").append(fmt(mcs, "")).append(' ').append(modulation(mcs[0], q256)).append('\n');
                int[] m = new int[5]; int n = 0, zero = 0;
                for (long[] s : series.get("lte_dl_mcs")) {
                    int v = (int) s[1];
                    m[bucket(v, q256)]++; n++;
                    if (v == 0) zero++;
                }
                String table = qam256 == null ? "таблица 64QAM (256QAM не известен: RRC Setup не попал в запись)"
                    : q256 ? "таблица 256QAM по RRC" : "таблица 64QAM по RRC";
                t.append(String.format(Locale.ROOT, "  Модуляция (%s): QPSK %d%% · 16QAM %d%% · 64QAM %d%%%s · повтор %d%%\n", table,
                    100 * m[0] / n, 100 * m[1] / n, 100 * m[2] / n, q256 ? String.format(Locale.ROOT, " · 256QAM %d%%", 100 * m[3] / n) : "", 100 * m[4] / n));
                t.append("  из них MCS 0: ").append(100 * zero / n).append("% (может означать отсутствие назначения)\n");
            }
            if (cqi != null) t.append("  CQI CW0 ").append(fmt(cqi, "")).append('\n');
            // DMF rank_indicator is rank − 1: its shares matched the ICD 0x415f rank (2/3/4) in recording 1796910299934
            if (ri != null) t.append(String.format(Locale.ROOT, "  RI из отчёта %d (5 с: %d…%d, ср %.1f)\n", ri[0] + 1, ri[1] + 1, ri[3] + 1, ri[2] / 10.0 + 1));
            int[] q0 = stats("rsrq_rx0"), q1 = stats("rsrq_rx1"), p0 = stats("rsrp_rx0"), p1 = stats("rsrp_rx1");
            if (p0 != null && p1 != null) t.append(String.format(Locale.ROOT, "  RSRP Rx0 / Rx1 %d / %d дБм (ср %.1f / %.1f)\n", p0[0], p1[0], p0[2] / 10.0, p1[2] / 10.0));
            if (q0 != null && q1 != null) t.append(String.format(Locale.ROOT, "  RSRQ Rx0 / Rx1 %d / %d дБ (ср %.1f / %.1f)\n", q0[0], q1[0], q0[2] / 10.0, q1[2] / 10.0));
            if (dlb != null) t.append("  BLER DL (код ≈ %) ").append(fmt(dlb, "")).append('\n');
        }
        if (ulb != null || grant != null || tx != null) {
            t.append("Планирование UL\n");
            if (ulb != null) t.append("  BLER UL (код ≈ %) ").append(fmt(ulb, "")).append('\n');
            if (grant != null) t.append("  Грант UL (код) ").append(fmt(grant, "")).append('\n');
            if (tx != null) t.append("  Tx антенн ").append(tx[0]).append('\n');
        }
        return t.length() > len;
    }

    /** One line for the overview and the log, or null. */
    synchronized String summary() {
        int[] ptx = stats("lte_power[0]"), pl = stats("lte_pathloss[0]"), mcs = stats("lte_dl_mcs");
        if (ptx == null && mcs == null) return null;
        StringBuilder s = new StringBuilder();
        if (ptx != null) s.append("Tx ").append(ptx[0]).append(" дБм");
        if (pl != null) s.append(s.length() > 0 ? " · " : "").append("PL ").append(pl[0]).append(" дБ");
        if (mcs != null) s.append(s.length() > 0 ? " · " : "").append(String.format(Locale.ROOT, "MCS DL ср %.1f", mcs[2] / 10.0));
        return s.toString();
    }

    synchronized String json() {
        StringBuilder j = new StringBuilder();
        for (String k : KEYS) {
            int[] s = stats(k);
            if (s == null) continue;
            j.append(j.length() == 0 ? "" : ",").append('"').append(k.replace("[0]", "0")).append("\":{\"last\":").append(s[0])
                .append(",\"min\":").append(s[1]).append(",\"mean\":").append(s[2] / 10.0).append(",\"max\":").append(s[3]).append(",\"n\":").append(s[4]).append('}');
        }
        return j.toString();
    }

    private static String trim(double v) { return v == Math.floor(v) ? String.valueOf((int) v) : String.valueOf(v); }
}
