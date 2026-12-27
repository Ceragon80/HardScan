package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Map;
import java.util.TreeMap;

/**
 * EM messages the modem sends only when asked with AT+EINFO (native/session.c). Their first frames go to the log as they came,
 * so that the meaning of the fields can be checked against known values. On the screens are the counters of HSPA: EmUmtsScan.
 */
final class EmAsked {
    static final String PREF = "emRequest";
    /** Message, its number in AT+EINFO (#MSG_EM_ID_MAPPING), what it holds. Numbers of the subscriber are in MASKED only. */
    private static final Object[][] LIST = {
        {16498, 24, "2G: успешность процедур"},
        {16485, 11, "2G: блоки RLC, кодировка, BEP, помеха по таймслотам"}, {16486, 12, "2G: состояние TBF"}, {16487, 13, "2G: настройки GPRS соты"},
        {16491, 16, "2G: соседи 3G, итог замера"}, {16492, 17, "2G: соседи 3G, пороги"}, {16493, 18, "2G: соседи 4G, итог замера"}, {16494, 19, "2G: соседи 4G, пороги"},
        {16500, 26, "2G: обрыв связи"}, {16501, 28, "2G: поиск соты"}, {16545, 57, "2G: LLC"},
        {16514, 53, "2G и 3G: состояние MM"}, {16515, 56, "2G и 3G: состояние GMM, таймеры"}, {16518, 361, "2G и 3G: счётчики RAU"},
        {16521, 394, "2G и 3G: отказ в регистрации"}, {16523, 396, "Сбой доступа"}, {16525, 307, "2G и 3G: отказ процедуры"},
        {16624, 174, "3G: BLER HS-DSCH, CQI"}, {16626, 176, "3G: ACK E-DCH"}, {16628, 178, "3G: сводка HSPA"},
        {16653, 194, "3G: MAC E-DCH"}, {16654, 195, "3G: MAC HS-DSCH"},
        {16574, 503, "3G: соты HSPA"}, {16575, 504, "3G: BLER транспортных каналов"},
        {16750, 935, "4G: время кадра"}, {16755, 940, "4G: Timing Advance"},
        {16837, 975, "VoLTE: потери, джиттер, задержка"},
    };
    /** Message and the places of TMSI, IMSI, P-TMSI and TLLI in it {from, to}: never written. The modem also leaves
     *  scraps of foreign memory in the unused fields of 16515. */
    private static final int[][] MASKED = {{16514, 73, 77}, {16514, 89, 98}, {16515, 69, 73}, {16515, 79, 102}, {16515, 103, 116}};
    private static final int HEAD = 28, MAX = 640, KEEP = 40;

    /**
     * What the modem sends by itself and the 2G pages live on: 16473, 16478, 16479, 16481, 16512, 16546, 16557. They are asked for too
     * and, being the modem's own, are not switched off at the end: the plus sign says so to session.c.
     * Those of 3G (16562, 16564, 16571, 16633) are not here. With the request on they were gone on both recordings of 3G,
     * and asking for them brought none back: the antennas went as well. See docs/umts-empty-349.md.
     */
    private static final int[] OWN = {0, 5, 6, 8, 51, 58, 950};
    /** Set once the request has been switched off for the sake of the 3G pages. */
    private static final String REVIEWED = "emRequest349";

    /** The request empties the 3G pages: a phone that has it on from an older version gets it off, once. True if it was on. */
    static boolean review(android.content.SharedPreferences p) {
        if (p.getBoolean(REVIEWED, false)) return false;
        boolean on = p.getBoolean(PREF, false);
        p.edit().putBoolean(REVIEWED, true).putBoolean(PREF, false).apply();
        return on;
    }

    static String argument() {
        StringBuilder b = new StringBuilder();
        for (Object[] m : LIST) b.append(b.length() == 0 ? "" : ",").append(m[1]);
        for (int n : OWN) b.append(",+").append(n);
        return b.toString();
    }

    private final byte[] frame = new byte[MAX];
    private int pos;
    private final Map<Integer, Integer> count = new TreeMap<>();
    private final StringBuilder pending = new StringBuilder();

    void breakFrame() { pos = 0; }

    void accept(int c, long nowMs) {
        if (pos == 0 && c != 0x13) return;
        frame[pos++] = (byte) c;
        if (pos == HEAD && !known()) {
            // The true head may begin inside the false one.
            byte[] rest = java.util.Arrays.copyOfRange(frame, 1, HEAD);
            pos = 0;
            for (byte b : rest) accept(b & 255, nowMs);
        } else if (pos > HEAD && pos == size()) { done(nowMs); pos = 0; }
    }

    private int size() { return (frame[1] & 255) | (frame[2] & 255) << 8; }
    private int u32(int o) { return (frame[o] & 255) | (frame[o + 1] & 255) << 8 | (frame[o + 2] & 255) << 16 | (frame[o + 3] & 255) << 24; }
    private boolean known() {
        if (size() < 60 || size() > MAX || u32(16) != 101 || u32(24) != size() - 52) return false;
        for (Object[] m : LIST) if ((Integer) m[0] == u32(20)) return true;
        return false;
    }

    private void done(long nowMs) {
        int id = u32(20), n = count.merge(id, 1, Integer::sum);
        if (n > KEEP) return;
        for (int[] m : MASKED) if (m[0] == id) for (int i = m[1]; i < m[2] && i < size(); i++) frame[i] = 0;
        pending.append("{\"source\":\"%SRC%.em_asked\",\"id\":").append(id).append(",\"module\":").append((frame[8] & 255) | (frame[9] & 255) << 8)
            .append(",\"n\":").append(n).append(",\"from56\":\"");
        for (int i = 56; i < size(); i++) pending.append(Character.forDigit(frame[i] >> 4 & 15, 16)).append(Character.forDigit(frame[i] & 15, 16));
        pending.append("\",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** What came, for the report of the session. */
    String summary() { return count.isEmpty() ? "нет" : count.toString(); }

    void flush(Writer out, String source) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", source));
        pending.setLength(0);
    }
}
