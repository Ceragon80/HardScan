package dev.hardscan.radio;

import java.util.Locale;

/**
 * GSM RR access and dedicated-channel messages from the OTA trace (type 0x1f7 CCCH, 0x1f4 SACCH/main DCCH):
 * Channel Request (establishment cause), Immediate Assignment (channel or TBF, page mode, TA),
 * Ciphering Mode Command (A5/n), Assignment Command (channel and mode), GPRS Suspension Request (cause).
 * Identities (TLLI, request reference random bits) are never put in the output.
 *
 * Channel Request record: 2 bytes. Byte 1 = 0 → 8-bit RA (TS 44.018 table 9.9); byte 1 ≠ 0 → 11-bit EGPRS
 * Packet Channel Request (TS 44.060 11.2.5a), RA11 = (byte1 & 7) << 8 | byte0. Checked on 8 recordings:
 * location updating 0x05–0x0f, paging response 0x8b/0x8c, MO speech 0x42/0x4c (TCH/H sufficient, NECI 1),
 * packet signalling 0x6xx (110011 + random), one-phase access 0x16a/0x16d/0x16e (multislot class 11).
 */
final class GsmDed {
    private GsmDed() {}

    /** Cell Allocation (SI1) by BCCH ARFCN, BSIC by ARFCN and the camped cell per SIM, set by GsmIdleScan. */
    private static final java.util.Map<Integer, java.util.TreeSet<Integer>> CA = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> BSIC = new java.util.HashMap<>();
    private static final int[] SERVING = {-1, -1};

    static synchronized void cellAllocation(int arfcn, java.util.Set<Integer> set) {
        if (CA.size() < 256 || CA.containsKey(arfcn)) CA.put(arfcn, new java.util.TreeSet<>(set));
    }

    static synchronized void bsic(int arfcn, int bsic) { if (BSIC.size() < 1024) BSIC.put(arfcn, bsic); }

    static synchronized void serving(int slot, int arfcn) { if (slot >= 0 && slot < 2) SERVING[slot] = arfcn; }

    /** The CA of the cell that sent the assignment: the camped cell when its CA is long
     *  enough (a list shorter than the highest MA index belongs to another cell, as after a reselection in
     *  1796847398830), otherwise the only cell with BCC = TSC and a long enough CA. Ordered as in
     *  TS 44.018 10.5.2.21: increasing ARFCN, ARFCN 0 last. */
    /** CA of the last SI1 seen on each SIM's BCCH in the OTA trace, which carries no ARFCN: the camped cell's CA
     *  when the modem's own BCCH record (with ARFCN) did not come, as right after a CSFB redirect. */
    private static final java.util.TreeSet<Integer>[] LAST_SI1 = newSets();

    @SuppressWarnings("unchecked")
    private static java.util.TreeSet<Integer>[] newSets() { return new java.util.TreeSet[2]; }

    static synchronized void lastSi1(int slot, java.util.TreeSet<Integer> ca) { LAST_SI1[slot] = ca; }

    /** True when the last {@link #caList} answer is the camped cell's CA with its BSIC not yet known. */
    private static boolean unchecked;

    private static synchronized java.util.List<Integer> caList(int slot, int tsc, int need, java.util.TreeSet<Integer> override) {
        java.util.TreeSet<Integer> ca = override;
        unchecked = false;
        if (ca == null) {
            int sv = slot >= 0 && slot < 2 ? SERVING[slot] : -1;
            java.util.TreeSet<Integer> own = CA.get(sv);
            if (own == null && slot >= 0 && slot < 2) own = LAST_SI1[slot];
            // An assignment always concerns the cell whose CCCH/SACCH carried it, the camped cell. Hopping channels
            // may use any TSC (only the BCCH carrier must use TSC = BCC), so the TSC selects a cell only as a fallback.
            if (own != null && own.size() >= need) ca = own;
            else {
                for (java.util.Map.Entry<Integer, java.util.TreeSet<Integer>> e : CA.entrySet()) {
                    Integer bb = BSIC.get(e.getKey());
                    if (bb == null || (bb & 7) != tsc || e.getValue().size() < need) continue;
                    if (ca != null && !ca.equals(e.getValue())) return null;   // ambiguous
                    ca = e.getValue();
                }
            }
        }
        if (ca == null || ca.size() < need) return null;
        java.util.List<Integer> l = new java.util.ArrayList<>();
        for (int a : ca) if (a != 0) l.add(a);
        if (ca.contains(0)) l.add(0);
        return l;
    }

    /** Mobile Allocation (10.5.2.21): bit 1 of the last octet = first CA frequency. Appends "MA …" to t and j. */
    static void mobileAllocation(byte[] r, int o, int len, int slot, int tsc, java.util.TreeSet<Integer> override, StringBuilder t, StringBuilder j) {
        if (len <= 0) return;
        StringBuilder idx = new StringBuilder();
        int count = 0, max = 0;
        for (int i = 0; i < 8 * len; i++) {
            if ((r[o + len - 1 - i / 8] >> (i % 8) & 1) == 0) continue;
            count++;
            max = i + 1;
            idx.append(idx.length() == 0 ? "" : ",").append(i + 1);
        }
        if (count == 0) return;
        java.util.List<Integer> ca = caList(slot, tsc, max, override);
        StringBuilder ma = new StringBuilder();
        if (ca != null) for (String k : idx.toString().split(",")) ma.append(ma.length() == 0 ? "" : ",").append(ca.get(Integer.parseInt(k) - 1));
        j.append(",\"maIndex\":[").append(idx).append(']');
        if (ca != null && ma.length() > 0) {
            j.append(",\"ma\":[").append(ma).append(']');
            if (unchecked) j.append(",\"maBsicChecked\":false");
            t.append(" · MA ").append(ma).append(" (").append(count).append(" част.").append(unchecked ? ", BSIC соты не проверен" : "").append(')');
        } else t.append(" · MA ").append(count).append(" част. (список частот соты не прочитан)");
    }

    /** {json fields starting with a comma, short text} or null. o = offset of the RR protocol discriminator (0x06). */
    /** RR cause, TS 44.018 10.5.2.31. */
    private static String[] release(int c) {
        return new String[]{",\"rrCause\":" + c, Causes.radio(c)};
    }

    static String[] decode(String name, byte[] r, int d, int n, int type) { return decode(name, r, d, n, type, -1); }

    static String[] decode(String name, byte[] r, int d, int n, int type, int slot) {
        try {
            if (type == 0x1f7 && n <= 2 && n >= 1) return channelRequest(r[d] & 255, n >= 2 ? r[d + 1] & 255 : 0);
            if (type == 0x1f7 && name.equals("Immediate Assignment")) return immediateAssignment(r, d + 1, d + n, slot);
            if (type == 0x1f7 && name.equals("Immediate Assignment Reject")) return refused(r, d + 4, d + n);
            if (type != 0x1f4) return null;
            int o = d, end = d + n;
            switch (name) {
                case "Ciphering Mode Command": return ciphering(r[o + 2] & 255);
                case "Assignment Command": return assignment(r, o + 2, end, slot);
                case "GPRS Suspension Request": return suspension(r, o + 2, end);
                case "Channel Release": case "Handover Failure": case "Assignment Failure": case "RR Status": return release(r[o + 2] & 255);
                default: return null;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    /** Immediate Assignment Reject, TS 44.018 9.1.20: four requests of any phones, each with the wait T3122 (T3142 for GPRS). */
    private static String[] refused(byte[] r, int o, int end) {
        java.util.Set<Integer> wait = new java.util.TreeSet<>();
        for (int i = 0; i < 4 && o + 3 < end; i++, o += 4) wait.add(r[o + 3] & 255);
        if (wait.isEmpty()) return null;
        String s = wait.toString().replaceAll("[\\[\\]]", "");
        return new String[]{",\"waitS\":[" + s + "]", "нет каналов · ждать " + s + " с · запрос мог быть чужим"};
    }

    static String[] channelRequest(int b0, int b1) {
        if (b1 != 0) {
            int ra = (b1 & 7) << 8 | b0;
            String t;
            if ((ra & 0x400) == 0) t = "EGPRS однофазный доступ, мультислот-класс " + (ra >> 5 & 31) + ", приоритет " + (ra >> 3 & 3);
            else if ((ra >> 8) == 4) t = "EGPRS короткий доступ, блоков " + ((ra >> 5 & 7) + 1);
            else if ((ra >> 5) == 0x30) t = "EGPRS двухфазный доступ, приоритет " + (ra >> 3 & 3);
            else if ((ra >> 5) == 0x33) t = "EGPRS сигнализация";
            else t = String.format(Locale.ROOT, "EGPRS тип 0x%03x", ra & 0x7e0);
            return new String[]{",\"ra\":\"11 бит\",\"cause\":\"" + t + "\"", t};
        }
        String t;
        if ((b0 >> 5) == 5) t = "экстренный вызов";
        else if ((b0 >> 5) == 6) t = "восстановление вызова, TCH/F";
        else if ((b0 >> 2) == 0x1a) t = "восстановление вызова, TCH/H";
        else if ((b0 >> 2) == 0x1b) t = "восстановление вызова, 2×TCH/H";
        else if ((b0 >> 5) == 4) t = "ответ на пейджинг";
        else if ((b0 >> 4) == 2 || (b0 >> 4) == 3) t = "ответ на пейджинг";
        else if ((b0 >> 5) == 7) t = "исходящий вызов, TCH/F";
        else if ((b0 >> 4) == 4) t = "исходящий голосовой вызов, TCH/H достаточно";
        else if ((b0 >> 4) == 5) t = "исходящий вызов данных, TCH/H достаточно";
        else if ((b0 >> 4) == 0) t = "обновление местоположения";
        else if ((b0 >> 4) == 1) t = "другая процедура на SDCCH (SMS, доп. услуги)";
        else if ((b0 >> 3) == 0xe) t = "GPRS одиночный блок";
        else if (b0 == 0x67) t = "LMU";
        else if ((b0 >> 3) == 0xf && b0 != 0x7f) t = "GPRS однофазный доступ";
        else t = String.format(Locale.ROOT, "RA 0x%02x (резерв)", b0);
        return new String[]{",\"ra\":\"8 бит\",\"cause\":\"" + t + "\"", t};
    }

    /** Channel Description (10.5.2.5) / Packet Channel Description (10.5.2.25a): 3 octets. */
    static String channel(byte[] r, int o, StringBuilder j) { return channel(r, o, j, false); }

    static String channel(byte[] r, int o, StringBuilder j, boolean packet) {
        int a = r[o] & 255, b = r[o + 1] & 255, c = r[o + 2] & 255;
        int ct = a >> 3, tn = a & 7;
        String type;
        if (packet) type = "PDCH";
        else if (ct == 1) type = "TCH/F";
        else if ((ct >> 1) == 1) type = "TCH/H" + (ct & 1);
        else if ((ct >> 2) == 1) type = "SDCCH/4." + (ct & 3);
        else if ((ct >> 3) == 1) type = "SDCCH/8." + (ct & 7);
        else type = ct >= 28 ? "TCH VAMOS" : "канал " + ct;
        int tsc = b >> 5;
        StringBuilder t = new StringBuilder(type).append(" TS").append(tn).append(" TSC ").append(tsc);
        j.append(",\"channel\":\"").append(type).append("\",\"tn\":").append(tn).append(",\"tsc\":").append(tsc);
        if ((b & 16) != 0) {
            int maio = (b & 15) << 2 | c >> 6, hsn = c & 63;
            t.append(" · прыжки MAIO ").append(maio).append(" HSN ").append(hsn);
            j.append(",\"hopping\":true,\"maio\":").append(maio).append(",\"hsn\":").append(hsn);
        } else {
            int arfcn = (b & 3) << 8 | c;
            t.append(" · ARFCN ").append(arfcn);
            j.append(",\"hopping\":false,\"arfcn\":").append(arfcn);
        }
        return t.toString();
    }

    /** o = protocol discriminator; 06 3f, page mode + dedicated/TBF, channel (3), request reference (3), TA. */
    static String[] immediateAssignment(byte[] r, int o, int end) { return immediateAssignment(r, o, end, -1); }

    static String[] immediateAssignment(byte[] r, int o, int end, int slot) {
        if ((r[o] & 255) != 6 || (r[o + 1] & 255) != 0x3f || o + 10 > end) return null;
        int pm = r[o + 2] & 3, td = r[o + 2] >> 4 & 15;
        boolean tbf = (td & 1) != 0, downlink = (td & 2) != 0;
        StringBuilder j = new StringBuilder();
        String ch = channel(r, o + 3, j, tbf);
        int ra = r[o + 6] & 255, ta = r[o + 9] & 63;
        String what = tbf ? (downlink ? "TBF вниз" : "TBF вверх") : "выделенный канал";
        String[] pmName = {"обычный", "расширенный", "перегруппировка", "как прежде"};
        StringBuilder hop = new StringBuilder();
        if ((r[o + 4] & 16) != 0 && o + 11 <= end) {
            int ml = r[o + 10] & 255;
            if (ml <= 8 && o + 11 + ml <= end) mobileAllocation(r, o + 11, ml, slot, (r[o + 4] & 255) >> 5, null, hop, j);
        }
        ch += hop;
        j.append(",\"assign\":\"").append(what).append("\",\"pageMode\":\"").append(pmName[pm]).append("\",\"ta\":").append(ta);
        if (ra == 0x7f) j.append(",\"forRa\":\"11 бит\"");
        else j.append(",\"forRa\":\"").append(channelRequest(ra, 0)[1]).append('"');
        return new String[]{j.toString(), what + " " + ch + " · TA " + ta + (pm != 0 ? " · пейджинг " + pmName[pm] : "")};
    }

    static String[] ciphering(int v) {
        boolean on = (v & 1) != 0;
        int alg = v >> 1 & 7;
        boolean imeisv = (v >> 4 & 1) != 0;
        String a = on ? "A5/" + (alg + 1) : "без шифрования";
        return new String[]{",\"cipher\":\"" + a + "\",\"imeisvRequested\":" + imeisv, a + (imeisv ? " · запрошен IMEISV" : "")};
    }

    /** Channel Description 2 (3), Power Command (1), then optional IEs (TS 44.018 9.1.2). */
    static String[] assignment(byte[] r, int o, int end) { return assignment(r, o, end, -1); }

    static String[] assignment(byte[] r, int o, int end, int slot) {
        if (o + 4 > end) return null;
        StringBuilder j = new StringBuilder();
        String ch = channel(r, o, j);
        boolean hopping = (r[o + 1] & 16) != 0;
        java.util.TreeSet<Integer> cellChannels = null;
        int maAt = -1, maLen = 0;
        int p = o + 4, mode = -1;
        while (p < end) {
            int iei = r[p] & 255;
            if (iei == 0x2b) break;                             // padding
            if ((iei & 0xf0) == 0x90 || (iei & 0xf0) == 0xa0 || (iei & 0xf0) == 0x80) { p++; continue; }  // half-octet TV
            if (iei == 0x63) { mode = r[p + 1] & 255; p += 2; continue; }
            if (iei >= 0x11 && iei <= 0x18 && iei != 0x13) { p += 2; continue; }   // channel set modes
            if (iei == 0x62) {                                  // Cell Channel Description: the CA for this assignment
                if (p + 17 <= end) { cellChannels = new java.util.TreeSet<>(); if (GsmRrScan.frequencies(r, p + 1, false, cellChannels) == null) cellChannels = null; }
                p += 17; continue;
            }
            if (iei == 0x72) { maAt = p + 2; maLen = r[p + 1] & 255; p += 2 + maLen; continue; }   // Mobile Allocation, after time
            if (iei == 0x1c || iei == 0x1d) { p += 4; continue; }
            if (iei == 0x1e) { p += 10; continue; }
            if (iei == 0x7c) { p += 3; continue; }
            if (iei == 0x05 || iei == 0x10 || iei == 0x13 || iei == 0x19 || iei == 0x21 || iei == 0x03 || iei == 0x04 || iei == 0x01) {
                p += 2 + (r[p + 1] & 255); continue;
            }
            break;
        }
        String m = null;
        if (mode >= 0) {
            switch (mode) {
                case 0x00: m = "сигнализация"; break;
                case 0x01: m = "речь FR/HR"; break;
                case 0x21: m = "речь EFR"; break;
                case 0x41: m = "речь AMR"; break;
                case 0x82: m = "речь AMR-WB"; break;
                case 0xc1: m = "речь FR/HR, VAMOS"; break;
                case 0xc2: m = "речь EFR, VAMOS"; break;
                case 0xc3: m = "речь AMR, VAMOS"; break;
                case 0xc5: m = "речь AMR-WB, VAMOS"; break;
                default: m = String.format(Locale.ROOT, "режим 0x%02x", mode);
            }
            j.append(",\"channelMode\":\"").append(m).append('"');
        }
        if (hopping && maAt > 0 && maLen <= 8 && maAt + maLen <= end) {
            StringBuilder h = new StringBuilder();
            mobileAllocation(r, maAt, maLen, slot, (r[o + 1] & 255) >> 5, cellChannels, h, j);
            ch += h;
        }
        return new String[]{j.toString(), ch + (m != null ? " · " + m : "")};
    }

    /** GPRS Suspension Request (9.1.13b): TLLI (4, not output), RAI (6), suspension cause (10.5.2.47). */
    static String[] suspension(byte[] r, int o, int end) {
        if (o + 11 > end) return null;
        int lac = (r[o + 7] & 255) << 8 | r[o + 8] & 255, rac = r[o + 9] & 255, c = r[o + 10] & 255;
        String[] names = {"исходящий вызов", "обновление LA", "SMS", "другая процедура на SDCCH", "доп. услуги",
            "входящий вызов", "исходящий CS (не вызов)"};
        String cause = c < names.length ? names[c] : "причина " + c;
        return new String[]{",\"suspendCause\":\"" + cause + "\",\"lac\":" + lac + ",\"rac\":" + rac,
            "GPRS приостановлен: " + cause};
    }
}
