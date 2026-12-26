package dev.hardscan.radio;

import java.util.Locale;

/**
 * 2G access and packet summary per SIM for the GSM page: establishment cause and number of Channel Requests,
 * time to Immediate Assignment and to the traffic channel (Assignment Command), ciphering, GPRS suspension,
 * and for (E)GPRS the uplink coding scheme from Packet Uplink Ack/Nack and the downlink quality (BEP, C)
 * from EGPRS Packet Downlink Ack/Nack (TS 44.060 11.2.28, 11.2.6a, 12.5.5).
 */
final class GsmAccess implements GsmIdleScan.Llc {
    private static final long WINDOW_MS = 10_000;
    /** Accesses in a row without an answer that are more than bad luck. */
    static final int SILENT = 3;

    private static final class Slot {
        String start; long startMs = -1;
        String cause; long reqMs = -1, lastReqMs = -1; int requests, silent; boolean heard;
        String ia, iaFields; long iaMs = -1, reqTick = -1, iaTick = -1;
        String cipher, suspend;
        String assign; long assignMs = -1;
        long releaseMs = -1;
        String pktCause, pktIa; long pktReqMs = -1, pktLastReqMs = -1, pktIaMs = -1; int pktRequests;
        // packet
        final GprsTbf tbf = new GprsTbf();
        final java.util.ArrayDeque<long[]> ulMcs = new java.util.ArrayDeque<>();   // {ms, code, egprs 1/0}
        final java.util.ArrayDeque<long[]> acks = new java.util.ArrayDeque<>();      // {ms, 1 = Packet Uplink Ack/Nack, 0 = DL}
        long packetMs = -1;
        int cValue = -1, gmskBep = -1, gmskCv = -1, pskBep = -1, pskCv = -1;
    }

    private final Slot[] s = {new Slot(), new Slot()};

    synchronized void procedure(int slot, String name, long nowMs) {
        Slot x = s[slot];
        x.start = name; x.startMs = nowMs;     // CM Service Request comes with the RACH, Paging Response / LU Request after the assignment
    }

    synchronized void channelRequest(int slot, String cause, long nowMs) {
        Slot x = s[slot];
        if (cause.contains("GPRS")) {                // packet access: kept apart, so the last call stays on the page
            if (x.pktLastReqMs < 0 || nowMs - x.pktLastReqMs > 3000 || x.pktIaMs >= x.pktLastReqMs) {
                x.pktReqMs = nowMs; x.pktRequests = 0; x.pktCause = cause; x.pktIa = null; x.pktIaMs = -1;
            }
            x.pktRequests++;
            x.pktLastReqMs = nowMs;
            return;
        }
        // A new attempt: > 3 s after the last request, or the last one was already answered
        if (x.lastReqMs < 0 || nowMs - x.lastReqMs > 3000 || x.iaMs >= x.lastReqMs) {
            x.silent = x.requests > 0 && !x.heard && nowMs - x.lastReqMs < 60000 ? x.silent + 1 : 0;
            x.reqMs = nowMs; x.reqTick = tick; x.iaTick = -1; x.requests = 0; x.cause = cause; x.heard = false;
            x.ia = null; x.iaMs = -1; x.cipher = null; x.assign = null; x.assignMs = -1; x.suspend = null; x.releaseMs = -1;
        }
        x.requests++;
        x.lastReqMs = nowMs;
    }

    synchronized void immediateAssignment(int slot, String text, long nowMs, String fields) {
        Slot x = s[slot];
        if (text.startsWith("TBF")) { x.pktIa = text; x.pktIaMs = nowMs; }
        else { x.silent = 0; x.heard = true; x.ia = text; x.iaMs = nowMs; x.iaTick = tick; x.iaFields = fields; }
    }
    synchronized void cipher(int slot, String text) { s[slot].cipher = text; answered(slot); }
    synchronized void suspension(int slot, String text) { s[slot].suspend = text; }
    synchronized void assignment(int slot, String text, long nowMs) { s[slot].assign = text; s[slot].assignMs = nowMs; answered(slot); }
    synchronized void release(int slot, long nowMs) { s[slot].releaseMs = nowMs; answered(slot); }
    /** A message of a dedicated channel: the access was heard even if its assignment was not traced. */
    private void answered(int slot) { s[slot].silent = 0; s[slot].heard = true; }

    /** Own flows and LLC traffic of a SIM. */
    public synchronized void frame(int slot, boolean uplink, int tlli, int octets, long nowMs) {
        s[slot].tbf.tlli(tlli);
        s[slot].tbf.llc(uplink, octets, nowMs);
    }
    public synchronized void number(int slot, int sapi, int n, long nowMs) { s[slot].tbf.number(sapi, n, nowMs); }
    public synchronized void delivered(int slot, int blocks, long nowMs) { s[slot].tbf.delivered(blocks, nowMs); }
    /** Modem clock at the message, 15625 a second; the phone reads many messages at once, so its own clock gives 0 ms. */
    long tick = -1;
    private static int delay(Slot x) {
        if (x.reqMs < 0 || x.iaMs < x.reqMs) return -1;
        return (int) (x.reqTick >= 0 && x.iaTick >= x.reqTick ? Math.round((x.iaTick - x.reqTick) / 15.625) : x.iaMs - x.reqMs);
    }
    public synchronized void block(int slot, int octets, long nowMs) { s[slot].tbf.block(octets, nowMs); }

    /** RLC/MAC control block (MAC header 1 octet, message type in octet 2): JSON fields for the log row, or null. */
    synchronized String rlcMac(int slot, byte[] r, int d, int n, boolean ul, long nowMs) {
        if (n < 4 || (r[d] & 255) >> 6 != 1) return null;
        Slot x = s[slot];
        StringBuilder out = new StringBuilder();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d + 1, n - 1);
            int type = b.read(6);
            if (!ul) {
                if (type != 2 && type != 7 && type != 8 && type != 9 && type != 10) return null;
                if (!x.tbf.down(type, b, nowMs)) return ",\"own\":false";
                out.append(",\"own\":true");
                if (type == 9) {
                    x.ulMcs.addLast(new long[]{nowMs, x.tbf.coding, x.tbf.egprs ? 1 : 0});
                    x.acks.addLast(new long[]{nowMs, 1});
                    out.append(",\"ulCoding\":\"").append(mcs(x.tbf.coding, x.tbf.egprs)).append('"');
                } else {
                    field(out, "dlTfi", x.tbf.dl.tfi); field(out, "ulTfi", x.tbf.ul.tfi);
                    field(out, "dlWindow", x.tbf.dl.window); field(out, "ulWindow", x.tbf.ul.window);
                    out.append(",\"dlSlots\":\"").append(GprsTbf.slotText(x.tbf.dl.slots)).append("\",\"ulSlots\":\"").append(GprsTbf.slotText(x.tbf.ul.slots)).append('"');
                    field(out, "ta", x.tbf.ta);
                }
            } else if (type == 5) {                                  // Packet Resource Request
                if (b.flag()) b.read(2);
                if (b.flag()) x.tbf.tlli(b.read(32));
                return null;
            } else if (type == 8) {                                  // EGPRS Packet Downlink Ack/Nack
                x.tbf.downlinkAck(b.read(5), nowMs); b.read(1);      // MS out of memory
                x.acks.addLast(new long[]{nowMs, 0});
                field(out, "dlTfi", x.tbf.dl.tfi);
                if (b.flag()) {
                    if (b.flag()) { x.gmskBep = b.read(5); x.gmskCv = b.read(3); field(out, "gmskMeanBep", x.gmskBep); field(out, "gmskCvBep", x.gmskCv); }
                    if (b.flag()) { x.pskBep = b.read(5); x.pskCv = b.read(3); field(out, "pskMeanBep", x.pskBep); field(out, "pskCvBep", x.pskCv); }
                    x.cValue = b.read(6);
                    out.append(",\"cDbm\":").append(x.cValue - 110);
                    for (int k = 0; k < 2; k++) if (b.flag()) for (int i = 0; i < 8; i++) if (b.flag()) b.read(4);
                }
                try { x.tbf.downlinkBlocks(b, nowMs); } catch (IndexOutOfBoundsException e) { /* the quality is good without the bitmap */ }
            } else return null;
        } catch (IndexOutOfBoundsException e) {
            return null;                                             // truncated block
        }
        x.packetMs = nowMs;
        while (!x.ulMcs.isEmpty() && nowMs - x.ulMcs.peekFirst()[0] > WINDOW_MS) x.ulMcs.removeFirst();
        while (!x.acks.isEmpty() && nowMs - x.acks.peekFirst()[0] > WINDOW_MS) x.acks.removeFirst();
        return out.toString();
    }
    private static void field(StringBuilder t, String name, int v) { if (v >= 0) t.append(",\"").append(name).append("\":").append(v); }

    static String mcs(int code, boolean egprs) {
        if (!egprs) return "CS-" + (code + 1);
        if (code <= 8) return "MCS-" + (code + 1);
        if (code == 9) return "MCS-5-7";
        if (code == 10) return "MCS-6-9";
        return "код " + code;
    }

    /** MEAN_BEP (TS 45.008 8.2.5): 0 → log10(BEP) > −0.60 … 31 → < −3.60, step 0.1. */
    static String bep(int v) {
        if (v >= 31) return "31 (BEP < 10^-3.6)";
        double hi = -0.60 - 0.10 * (v - 1);
        return String.format(Locale.ROOT, "%d (BEP ≈ 10^%.1f)", v, v == 0 ? -0.6 : hi - 0.05);
    }

    /** Values of the 2G pages; null or negative when unknown. */
    static final class Shown {
        String cause, assignment, cipher, ulCoding, dlCoding;
        int requests, unanswered, delayMs = -1, gmskBep = -1, gmskCv = -1, pskBep = -1, pskCv = -1;
        boolean released;
        // Own packet flows; index 0 downlink, 1 uplink
        final int[] tfi = {-1, -1}, window = {-1, -1};
        final String[] slots = {null, null};
        final double[] llcKbps = {Double.NaN, Double.NaN}, errors = {Double.NaN, Double.NaN};
        double rlcUlKbps = Double.NaN, rlcDlKbps = Double.NaN;
        /** Downlink LLC frames missing by their numbers, percent. */
        double llcLost = Double.NaN;
        int ta = -1;
    }
    synchronized Shown shown(int slot, long nowMs) {
        Slot x = s[slot];
        Shown v = new Shown();
        v.cause = x.cause; v.requests = x.requests; v.cipher = x.cipher; v.assignment = x.iaFields;
        if (x.ia == null) v.assignment = null;
        v.delayMs = delay(x);
        // The phone waits five seconds for the answer (T3126).
        if (x.lastReqMs >= 0 && nowMs - x.lastReqMs <= 30000) v.unanswered = x.silent + (x.requests > 0 && !x.heard && nowMs - x.lastReqMs > 5000 ? 1 : 0);
        v.released = x.releaseMs >= 0 && x.releaseMs >= x.reqMs;
        if (x.packetMs >= 0 && nowMs - x.packetMs <= WINDOW_MS) {
            v.gmskBep = x.gmskBep; v.gmskCv = x.gmskCv; v.pskBep = x.pskBep; v.pskCv = x.pskCv;
        }
        GprsTbf p = x.tbf;
        GprsTbf.Flow[] flows = {p.dl, p.ul};
        for (int i = 0; i < 2; i++) {
            v.llcKbps[i] = p.llcKbps(flows[i], nowMs);
            v.errors[i] = p.errors(flows[i], nowMs);
            if (!p.active(flows[i], nowMs)) continue;
            v.tfi[i] = flows[i].tfi; v.window[i] = flows[i].window;
            if (flows[i].slots != 0) v.slots[i] = GprsTbf.slotText(flows[i].slots);
            v.ta = p.ta;
        }
        if (p.coding >= 0 && v.tfi[1] >= 0) v.ulCoding = mcs(p.coding, p.egprs);
        v.rlcUlKbps = p.rlcKbps(nowMs);
        v.rlcDlKbps = p.receivedKbps(nowMs);
        v.llcLost = p.lostFrames(nowMs);
        if (p.dlCoding(nowMs) >= 0) v.dlCoding = mcs(p.dlCoding(nowMs), true);
        return v;
    }

    synchronized boolean page(StringBuilder t, int slot, long nowMs) {
        Slot x = s[slot];
        int len = t.length();
        if (x.reqMs >= 0) {
            t.append("  Доступ: ").append(x.start != null && x.startMs >= 0 && Math.abs(x.reqMs - x.startMs) < 3000 ? x.start + " · " : "")
                .append(x.cause).append(" · запросов канала ").append(x.requests).append('\n');
            if (x.ia != null) t.append(String.format(Locale.ROOT, "  Назначение через %d мс: %s%n", Math.max(0, delay(x)), x.ia));
            if (x.suspend != null) t.append("  ").append(x.suspend).append('\n');
            if (x.cipher != null) t.append("  Шифрование ").append(x.cipher).append('\n');
            if (x.assign != null) {
                t.append("  Канал разговора");
                if (x.iaMs >= 0 && x.assignMs >= x.iaMs) t.append(String.format(Locale.ROOT, " через %.1f с после назначения", (x.assignMs - x.iaMs) / 1000.0));
                t.append(": ").append(x.assign).append('\n');
            }
            if (x.releaseMs >= 0 && x.releaseMs >= x.reqMs)
                t.append(String.format(Locale.ROOT, "  Канал освобождён через %.1f с после запроса%n", (x.releaseMs - x.reqMs) / 1000.0));
        }
        if (x.pktReqMs >= 0) {
            t.append("  Пакетный доступ: ").append(x.pktCause).append(" · запросов ").append(x.pktRequests).append('\n');
            if (x.pktIa != null) t.append(String.format(Locale.ROOT, "  Назначение через %d мс: %s%n", Math.max(0, x.pktIaMs - x.pktReqMs), x.pktIa));
        }
        if (x.packetMs >= 0 && nowMs - x.packetMs <= 3 * WINDOW_MS) {
            t.append("  (E)GPRS");
            if (!x.ulMcs.isEmpty()) {
                long[] last = x.ulMcs.peekLast();
                java.util.TreeMap<String, Integer> h = new java.util.TreeMap<>();
                for (long[] m : x.ulMcs) h.merge(mcs((int) m[1], m[2] == 1), 1, Integer::sum);
                t.append(" · вверх ").append(mcs((int) last[1], last[2] == 1)).append(" (10 с: ");
                boolean first = true;
                for (java.util.Map.Entry<String, Integer> e : h.entrySet()) {
                    if (!first) t.append(", ");
                    t.append(e.getKey()).append(" ×").append(e.getValue());
                    first = false;
                }
                t.append(')');
            }
            t.append('\n');
            if (x.cValue >= 0) {
                t.append("  Приём (EGPRS DL Ack/Nack): C ").append(x.cValue - 110).append(" дБм");
                if (x.pskBep >= 0) t.append(" · 8PSK MEAN_BEP ").append(bep(x.pskBep)).append(" CV ").append(x.pskCv);
                if (x.gmskBep >= 0) t.append(" · GMSK MEAN_BEP ").append(bep(x.gmskBep)).append(" CV ").append(x.gmskCv);
                t.append('\n');
            }
            int up = 0, down = 0;
            for (long[] a : x.acks) if (a[1] == 1) up++; else down++;
            t.append(String.format(Locale.ROOT, "  Ack/Nack за 10 с: передача %d, приём %d%n", up, down));
        }
        return t.length() > len;
    }

}
