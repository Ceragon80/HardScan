package dev.hardscan.radio;

import java.util.Locale;

/**
 * Plain EPS NAS messages from the modem trace (24.301): TAU Accept and EMM Information. The trace carries them
 * deciphered. Identities (GUTI, MS identity) are skipped and never logged.
 */
final class LteNas {
    private LteNas() {}

    /** {json fields, text[, QCI for a validated EPS QoS IE]} or null. */
    static String[] decode(String name, byte[] r, int d, int n) {
        try {
            if ((r[d] & 15) == 2 && n >= 3) return esm(r, d, d + n);
            int h = (r[d] & 255) >> 4;
            int o = d + (h >= 1 && h <= 4 ? 6 : 0);                 // security-protected header: skip MAC and SQN
            int end = d + n;
            if (o + 2 > end) return null;
            int type = r[o + 1] & 255;
            if (type == 0x49) return tauAccept(r, o + 2, end);
            if (type == 0x61) return emmInformation(r, o + 2, end);
            return null;
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    /** ESM bearer messages (24.301 8.3): EPS bearer identity in the header, EPS QoS (9.9.4.3): QCI and MBR/GBR.
     *  The APN and the TFT are not output. json carries "ebi"; text starts with "EBI n". */
    private static String[] esm(byte[] r, int d, int end) {
        int ebi = (r[d] & 255) >> 4, type = r[d + 2] & 255, o = d + 3;
        int qos = -1;
        switch (type) {
            case 0xc1: qos = o; break;                               // Activate Default: EPS QoS LV first
            case 0xc5: qos = o + 1; break;                           // Activate Dedicated: linked EBI (half octet + spare), then EPS QoS LV
            case 0xc9:                                               // Modify: optional IEs, EPS QoS is IEI 0x5b TLV
                if (o + 1 < end && (r[o] & 255) == 0x5b) qos = o + 1;
                break;
            case 0xcd: {                                             // Deactivate: ESM cause
                if (o >= end) return null;
                int c = r[o] & 255;
                return new String[]{",\"ebi\":" + ebi + ",\"esmCause\":" + c, "EBI " + ebi + " снят, причина " + c + (c == 36 ? " (штатное отключение)" : "")};
            }
            default: return null;
        }
        if (qos < 0 || qos + 2 > end) return new String[]{",\"ebi\":" + ebi, "EBI " + ebi};
        int len = r[qos] & 255, q = r[qos + 1] & 255;
        StringBuilder j = new StringBuilder(",\"ebi\":").append(ebi).append(",\"qci\":").append(q);
        StringBuilder t = new StringBuilder("EBI ").append(ebi).append(" QCI ").append(q).append(" (").append(qciName(q)).append(')');
        if (type == 0xc5) j.append(",\"linkedEbi\":").append(r[o] & 15);
        if (len >= 5 && qos + 6 <= end) {
            int mu = rate(r[qos + 2] & 255), md = rate(r[qos + 3] & 255), gu = rate(r[qos + 4] & 255), gd = rate(r[qos + 5] & 255);
            j.append(",\"mbrUlKbps\":").append(mu).append(",\"mbrDlKbps\":").append(md).append(",\"gbrUlKbps\":").append(gu).append(",\"gbrDlKbps\":").append(gd);
            t.append(" · GBR ").append(gu).append('/').append(gd).append(" кбит/с");
        }
        return len>=1 && qos+1+len<=end && q>0
            ?new String[]{j.toString(), t.toString(), Integer.toString(q)}
            :new String[]{j.toString(), t.toString()};
    }

    /** APN-AMBR (9.9.4.2) of an activation or modification: {downlink, uplink} in kbit/s, or null. */
    static long[] ambr(byte[] r, int d, int n) {
        int end = d + n, o = d + 3;
        if (n < 3 || end > r.length || (r[d] & 15) != 2) return null;
        int type = r[d + 2] & 255;
        if (type == 0xc1) for (int i = 0; i < 3; i++) {              // EPS QoS, APN and PDN address: skipped, never output
            if (o >= end) return null;
            o += 1 + (r[o] & 255);
        } else if (type != 0xc9) return null;
        while (o + 1 < end) {
            int iei = r[o] & 255;
            if (iei >= 0x80) { o++; continue; }
            if (iei == 0x58 || iei == 0x32) { o += 2; continue; }    // ESM cause, LLC SAPI
            if (iei >= 0x78) {                                       // TLV-E
                if (o + 2 >= end) return null;
                o += 3 + ((r[o + 1] & 255) << 8 | r[o + 2] & 255);
                continue;
            }
            int len = r[o + 1] & 255, v = o + 2;
            if (v + len > end) return null;
            if (iei == 0x5e) {
                if (len < 2) return null;
                long dl = ambrRate(r[v] & 255, len >= 4 ? r[v + 2] & 255 : 0, len >= 6 ? r[v + 4] & 255 : 0),
                    ul = ambrRate(r[v + 1] & 255, len >= 4 ? r[v + 3] & 255 : 0, len >= 6 ? r[v + 5] & 255 : 0);
                return dl < 0 || ul < 0 ? null : new long[]{dl, ul};
            }
            o = v + len;
        }
        return null;
    }

    /** Octet 3/4, extended (100 kbit/s, then 1 and 2 Mbit/s steps up to 256) and extended-2 (256 Mbit/s steps); -1 reserved. */
    static long ambrRate(int base, int ext, int ext2) {
        if (base == 0 || ext > 0xfa || ext2 == 0xff) return -1;
        long v = ext == 0 ? rate(base) : ext <= 0x4a ? 8600 + 100L * ext : ext <= 0xba ? 1000L * (16 + ext - 0x4a) : 1000L * (128 + 2 * (ext - 0xba));
        return v + 256000L * ext2;
    }

    static String ambrText(long[] v) { return speed(v[0]) + " / " + speed(v[1]); }
    private static String speed(long kbps) {
        return kbps < 1000 ? kbps + " kbps" : new java.math.BigDecimal(kbps).movePointLeft(3).stripTrailingZeros().toPlainString() + " Mbps";
    }

    /** False for an IMSI detach, which leaves the EPS bearers alone. The phone's request carries its identity and is longer. */
    static boolean detachesEps(byte[] r, int d, int n) {
        int h = (r[d] & 255) >> 4, o = d + (h >= 1 && h <= 4 ? 6 : 0);
        if (o + 3 > d + n) return true;
        return (r[o + 2] & 7) != (d + n - o > 6 ? 2 : 3);
    }

    /** Bit rate (9.9.4.3, octets 4–7): 1–63 kbps, 64–568 in 8 kbps steps, 576–8640 in 64 kbps steps; 0xff = 0. */
    static int rate(int v) {
        if (v == 0 || v == 0xff) return 0;
        if (v < 0x40) return v;
        if (v < 0x80) return 64 + (v - 0x40) * 8;
        return 576 + (v - 0x80) * 64;
    }

    static String qciName(int q) {
        switch (q) {
            case 1: return "голос VoLTE";
            case 2: return "видео";
            case 3: return "игры реального времени";
            case 4: return "потоковое видео";
            case 5: return "сигнализация IMS";
            case 6: case 8: case 9: return "данные";
            case 7: return "голос/видео без GBR";
            case 65: case 66: return "MC push-to-talk";
            case 69: case 70: return "MC сигнализация/данные";
            default: return q >= 128 ? "оператор" : "QCI " + q;
        }
    }

    /** GPRS timer (10.5.7.3): T3412, T3423, T3402. */
    static String timer(int v) {
        int u = v >> 5, x = v & 31;
        switch (u) {
            case 0: return x * 2 + " с";
            case 1: return x + " мин";
            case 2: return x * 6 + " мин";
            default: return "выкл";
        }
    }

    /** GPRS timer 3 (10.5.7.4a): T3412 extended. */
    static String timer3(int v) {
        int u = v >> 5, x = v & 31;
        switch (u) {
            case 0: return x * 10 + " мин";
            case 1: return x + " ч";
            case 2: return x * 10 + " ч";
            case 3: return x * 2 + " с";
            case 4: return x * 30 + " с";
            case 5: return x + " мин";
            case 6: return x * 320 + " ч";
            default: return "выкл";
        }
    }

    private static final String[] RESULT = {"TA обновлена", "TA и LA обновлены (combined)", "?", "?",
        "TA обновлена, ISR активен", "TA и LA обновлены, ISR активен", "?", "?"};

    private static String[] tauAccept(byte[] r, int o, int end) {
        StringBuilder j = new StringBuilder(), t = new StringBuilder();
        int result = r[o++] & 7;
        j.append(",\"epsUpdateResult\":\"").append(RESULT[result]).append('"');
        t.append(RESULT[result]);
        while (o < end) {
            int iei = r[o] & 255;
            if (iei >= 0x80) {                                      // type 1 (half-octet) IE
                int hi = iei >> 4, v = iei & 15;
                if (hi == 0xF) { j.append(",\"additionalUpdateResult\":").append(v & 3); if ((v & 3) == 2) t.append(" · только SMS"); }
                o++;
                continue;
            }
            switch (iei) {
                case 0x5A: { String v = timer(r[o + 1] & 255); j.append(",\"t3412\":\"").append(v).append('"'); t.append(" · T3412 ").append(v); o += 2; break; }
                case 0x59: { String v = timer(r[o + 1] & 255); j.append(",\"t3423\":\"").append(v).append('"'); t.append(" · T3423 ").append(v); o += 2; break; }
                case 0x17: { String v = timer(r[o + 1] & 255); j.append(",\"t3402\":\"").append(v).append('"'); t.append(" · T3402 ").append(v); o += 2; break; }
                case 0x53: { int c = r[o + 1] & 255; j.append(",\"emmCause\":").append(c); t.append(" · причина ").append(Causes.mobility(c, true)); o += 2; break; }
                case 0x13: {                                        // LAI: PLMN + LAC
                    int lac = (r[o + 4] & 255) << 8 | (r[o + 5] & 255);
                    j.append(",\"lac\":").append(lac); t.append(" · LAC ").append(lac); o += 6; break;
                }
                case 0x54: {                                        // TAI list
                    int len = r[o + 1] & 255, p = o + 2, stop = p + len;
                    StringBuilder tacs = new StringBuilder();
                    while (p < stop) {
                        int type = (r[p] >> 5) & 3, k = (r[p] & 31) + 1;
                        p++;
                        if (type == 0) { p += 3; for (int i = 0; i < k; i++, p += 2) tacs.append(tacs.length() == 0 ? "" : ",").append((r[p] & 255) << 8 | (r[p + 1] & 255)); }
                        else if (type == 1) { p += 3; int tac = (r[p] & 255) << 8 | (r[p + 1] & 255); p += 2; tacs.append(tacs.length() == 0 ? "" : ",").append(tac); if (k > 1) tacs.append('…').append(tac + k - 1); }
                        else { for (int i = 0; i < k; i++, p += 5) tacs.append(tacs.length() == 0 ? "" : ",").append((r[p + 3] & 255) << 8 | (r[p + 4] & 255)); }
                    }
                    j.append(",\"taiList\":\"").append(tacs).append('"'); t.append(" · TAC ").append(tacs);
                    o = stop; break;
                }
                case 0x64: {                                        // EPS network feature support
                    int len = r[o + 1] & 255, v = r[o + 2] & 255;
                    boolean vops = (v & 1) != 0, emc = (v & 2) != 0;
                    j.append(",\"imsVoPs\":").append(vops).append(",\"emergencyBearer\":").append(emc);
                    t.append(" · VoLTE (IMS VoPS) ").append(vops ? "да" : "нет");
                    o += 2 + len; break;
                }
                case 0x5E: {
                    int len = r[o + 1] & 255; String v = timer3(r[o + 2] & 255);
                    j.append(",\"t3412ext\":\"").append(v).append('"'); t.append(" · T3412 ext ").append(v); o += 2 + len; break;
                }
                case 0x7A: case 0x7C: { int len = (r[o + 1] & 255) << 8 | (r[o + 2] & 255); o += 3 + len; break; }   // TLV-E
                default: o += 2 + (r[o + 1] & 255);                 // GUTI, MS identity and other TLV: skipped
            }
        }
        return new String[]{j.toString(), t.toString()};
    }

    static String[] emmInformation(byte[] r, int o, int end) {
        StringBuilder j = new StringBuilder(), t = new StringBuilder();
        while (o < end) {
            int iei = r[o] & 255;
            if (iei >= 0x80) { o++; continue; }
            if (iei == 0x47) {                                      // universal time and local time zone, BCD swapped
                int[] v = new int[7];
                for (int i = 0; i < 6; i++) { int b = r[o + 1 + i] & 255; v[i] = (b & 15) * 10 + (b >> 4 & 15); }
                int tzb = r[o + 7] & 255, q = (tzb & 15) * 10 + (tzb >> 4 & 7);
                boolean neg = (tzb & 8) != 0;
                String time = String.format(Locale.ROOT, "20%02d-%02d-%02d %02d:%02d:%02d UTC, пояс %s%.2f ч", v[0], v[1], v[2], v[3], v[4], v[5], neg ? "−" : "+", q / 4.0);
                j.append(",\"networkTime\":\"").append(time).append('"'); t.append(t.length() == 0 ? "" : " · ").append("время сети ").append(time);
                o += 8;
            } else if (iei == 0x46) {                               // local time zone
                o += 2;
            } else if (iei == 0x43 || iei == 0x45) {
                int len = r[o + 1] & 255;
                String nm = name(r, o + 2, len);
                String key = iei == 0x43 ? "fullName" : "shortName";
                j.append(",\"").append(key).append("\":\"").append(nm.replace("\"", "'")).append('"');
                if (iei == 0x43 || t.indexOf("сеть ") < 0) t.append(t.length() == 0 ? "" : " · ").append("сеть «").append(nm).append('»');
                o += 2 + len;
            } else if (iei == 0x49) {                               // network daylight saving time
                o += 3;
            } else o += 2 + (r[o + 1] & 255);
        }
        return new String[]{j.toString(), t.toString()};
    }

    /** Network name (10.5.3.5a): GSM 7-bit packed or UCS2. */
    static String name(byte[] r, int o, int len) {
        int first = r[o] & 255, scheme = first >> 4 & 7, spare = first & 7;
        if (scheme == 1) {
            StringBuilder s = new StringBuilder();
            for (int i = o + 1; i + 1 < o + len; i += 2) s.append((char) ((r[i] & 255) << 8 | (r[i + 1] & 255)));
            return s.toString();
        }
        int bits = (len - 1) * 8 - spare, chars = bits / 7;
        StringBuilder s = new StringBuilder();
        for (int c = 0; c < chars; c++) {
            int bit = c * 7, b = o + 1 + bit / 8, sh = bit % 8;
            int v = (r[b] & 255) >> sh;
            if (sh > 1 && b + 1 < o + len) v |= (r[b + 1] & 255) << (8 - sh);
            v &= 0x7f;
            s.append(v >= 32 && v < 127 && v != 0x40 && v != 0x24 ? (char) v : v == 0 ? '@' : '?');
        }
        return s.toString().trim();
    }
}
