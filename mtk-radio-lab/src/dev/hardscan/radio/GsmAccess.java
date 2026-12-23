package dev.hardscan.radio;

import java.util.Locale;

/**
 * 2G access and packet summary per SIM for the GSM page: establishment cause and number of Channel Requests,
 * time to Immediate Assignment and to the traffic channel (Assignment Command), ciphering, GPRS suspension,
 * and for (E)GPRS the uplink coding scheme from Packet Uplink Ack/Nack and the downlink quality (BEP, C)
 * from EGPRS Packet Downlink Ack/Nack (TS 44.060 11.2.28, 11.2.6a, 12.5.5).
 */
final class GsmAccess {
    private static final long WINDOW_MS = 10_000;

    private static final class Slot {
        String start; long startMs = -1;
        String cause; long reqMs = -1, lastReqMs = -1; int requests;
        String ia, iaFields; long iaMs = -1;
        String cipher, suspend;
        String assign; long assignMs = -1;
        long releaseMs = -1;
        String pktCause, pktIa; long pktReqMs = -1, pktLastReqMs = -1, pktIaMs = -1; int pktRequests;
        // packet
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
            x.reqMs = nowMs; x.requests = 0; x.cause = cause;
            x.ia = null; x.iaMs = -1; x.cipher = null; x.assign = null; x.assignMs = -1; x.suspend = null; x.releaseMs = -1;
        }
        x.requests++;
        x.lastReqMs = nowMs;
    }

    synchronized void immediateAssignment(int slot, String text, long nowMs, String fields) {
        Slot x = s[slot];
        if (text.startsWith("TBF")) { x.pktIa = text; x.pktIaMs = nowMs; }
        else { x.ia = text; x.iaMs = nowMs; x.iaFields = fields; }
    }
    synchronized void cipher(int slot, String text) { s[slot].cipher = text; }
    synchronized void suspension(int slot, String text) { s[slot].suspend = text; }
    synchronized void assignment(int slot, String text, long nowMs) { s[slot].assign = text; s[slot].assignMs = nowMs; }
    synchronized void release(int slot, long nowMs) { s[slot].releaseMs = nowMs; }

    /** RLC/MAC control block (MAC header 1 octet, message type in octet 2). */
    /** Returns JSON fields for the log row, or null. */
    synchronized String rlcMac(int slot, byte[] r, int d, int n, boolean ul, long nowMs) {
        if (n < 4 || (r[d] & 255) >> 6 != 1) return null;
        String out;
        Slot x = s[slot];
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d + 1, n - 1);
            int type = b.read(6);
            if (!ul && type == 9) {                                  // Packet Uplink Ack/Nack
                b.read(2);                                           // page mode
                if (b.read(2) != 0) return null;
                b.read(5);                                           // uplink TFI
                boolean egprs = b.flag();
                int code;
                if (egprs) { if (b.read(2) != 0) return null; code = b.read(4); } else code = b.read(2);
                // PACCH is shared: GPRS-format Ack/Nack for other mobiles' TBFs (other TFI, bitmap all ones) come on the same PDCH.
                // This phone asked for EGPRS (11-bit RA), so a GPRS-format one is not ours (1796935294978: 17 "CS-4" among MCS-5…8).
                if (!egprs && x.pktCause != null && x.pktCause.startsWith("EGPRS")) return ",\"otherMs\":true";
                x.ulMcs.addLast(new long[]{nowMs, code, egprs ? 1 : 0});
                x.acks.addLast(new long[]{nowMs, 1});
                out = ",\"ulCoding\":\"" + mcs(code, egprs) + "\"";
            } else if (ul && type == 8) {                            // EGPRS Packet Downlink Ack/Nack
                b.read(5); b.read(1);                                // downlink TFI, MS out of memory
                x.acks.addLast(new long[]{nowMs, 0});
                out = "";
                if (b.flag()) {
                    StringBuilder j = new StringBuilder();
                    if (b.flag()) { x.gmskBep = b.read(5); x.gmskCv = b.read(3); j.append(",\"gmskMeanBep\":").append(x.gmskBep).append(",\"gmskCvBep\":").append(x.gmskCv); }
                    if (b.flag()) { x.pskBep = b.read(5); x.pskCv = b.read(3); j.append(",\"pskMeanBep\":").append(x.pskBep).append(",\"pskCvBep\":").append(x.pskCv); }
                    x.cValue = b.read(6);
                    out = j.append(",\"cDbm\":").append(x.cValue - 110).toString();
                }
            } else return null;
            x.packetMs = nowMs;
            while (!x.ulMcs.isEmpty() && nowMs - x.ulMcs.peekFirst()[0] > WINDOW_MS) x.ulMcs.removeFirst();
            while (!x.acks.isEmpty() && nowMs - x.acks.peekFirst()[0] > WINDOW_MS) x.acks.removeFirst();
            return out;
        } catch (IndexOutOfBoundsException e) {
            return null;                                             // truncated block
        }
    }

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
        String cause, assignment, cipher, ulCoding;
        int requests, delayMs = -1, gmskBep = -1, gmskCv = -1, pskBep = -1, pskCv = -1;
        boolean released;
    }
    synchronized Shown shown(int slot, long nowMs) {
        Slot x = s[slot];
        Shown v = new Shown();
        v.cause = x.cause; v.requests = x.requests; v.cipher = x.cipher; v.assignment = x.iaFields;
        if (x.ia == null) v.assignment = null;
        if (x.iaMs >= x.reqMs && x.reqMs >= 0) v.delayMs = (int) (x.iaMs - x.reqMs);
        v.released = x.releaseMs >= 0 && x.releaseMs >= x.reqMs;
        if (x.packetMs >= 0 && nowMs - x.packetMs <= WINDOW_MS) {
            long[] last = x.ulMcs.peekLast();
            if (last != null) v.ulCoding = mcs((int) last[1], last[2] == 1);
            v.gmskBep = x.gmskBep; v.gmskCv = x.gmskCv; v.pskBep = x.pskBep; v.pskCv = x.pskCv;
        }
        return v;
    }

    synchronized boolean page(StringBuilder t, int slot, long nowMs) {
        Slot x = s[slot];
        int len = t.length();
        if (x.reqMs >= 0) {
            t.append("  Доступ: ").append(x.start != null && x.startMs >= 0 && Math.abs(x.reqMs - x.startMs) < 3000 ? x.start + " · " : "")
                .append(x.cause).append(" · запросов канала ").append(x.requests).append('\n');
            if (x.ia != null) t.append(String.format(Locale.ROOT, "  Назначение через %d мс: %s%n", Math.max(0, x.iaMs - x.reqMs), x.ia));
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
