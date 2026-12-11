package dev.hardscan.radio;

/**
 * GSM MM and GPRS GMM messages of the trace (TS 24.008 9.2, 9.4): registration results, timers and areas, the way
 * NSG lists them. Identities (TMSI, P-TMSI, P-TMSI signature, IMSI, IMEI) are skipped and never output.
 */
final class GsmMm {
    private GsmMm() {}

    /** {json fields starting with a comma, text} or null. d = protocol discriminator octet (0x05 MM, 0x08 GMM). */
    static String[] decode(byte[] r, int d, int n) {
        try {
            int end = d + n;
            if (n < 2) return null;
            int pd = r[d] & 15, type = r[d + 1] & (pd == 5 ? 0x3f : 0xff), o = d + 2;
            StringBuilder j = new StringBuilder(), t = new StringBuilder();
            if (pd == 5) {
                switch (type) {
                    case 0x08: {                                            // Location Updating Request
                        int lt = r[o] & 3;
                        add(j, t, "luType", LU_TYPE[lt], "тип " + LU_TYPE[lt]);
                        if ((r[o] & 8) != 0) add(j, t, "followOn", "true", "follow-on");
                        lai(r, o + 1, j, t, "old");
                        break;
                    }
                    case 0x02: lai(r, o, j, t, ""); break;                 // Location Updating Accept
                    case 0x04: case 0x22: case 0x2d:                       // LU Reject, CM Service Reject, Abort: reject cause
                        cause(r[o] & 255, false, j, t); break;
                    case 0x32: info(r, o, end, j, t); break;               // MM Information
                    default: return null;
                }
            } else if (pd == 8) {
                switch (type) {
                    case 0x01: {                                            // Attach Request: attach type
                        int at = r[o + 1 + (r[o] & 255)] & 7;               // after the MS network capability (LV)
                        add(j, t, "attachType", at == 3 ? "combined" : at == 1 ? "GPRS" : String.valueOf(at), at == 3 ? "комбинированная (GPRS + IMSI)" : at == 1 ? "только GPRS" : "тип " + at);
                        break;
                    }
                    case 0x02: {                                            // Attach Accept
                        int res = r[o] & 7;
                        add(j, t, "attachResult", res == 3 ? "combined" : res == 1 ? "GPRS" : String.valueOf(res), res == 3 ? "GPRS + IMSI" : res == 1 ? "только GPRS" : "результат " + res);
                        timer(j, t, "t3312", "T3312", r[o + 1] & 255);
                        add(j, t, "radioPrioritySms", String.valueOf(r[o + 2] & 7), "приоритет SMS " + (r[o + 2] & 7));
                        rai(r, o + 3, j, t, "");
                        options(r, o + 9, end, j, t);
                        break;
                    }
                    case 0x04: case 0x0b:                                   // Attach Reject, RAU Reject
                        cause(r[o] & 255, true, j, t); break;
                    case 0x08: {                                            // Routing Area Update Request
                        int ut = r[o] & 7;
                        add(j, t, "updateType", UPDATE[ut], UPDATE[ut]);
                        if ((r[o] & 8) != 0) add(j, t, "followOn", "true", "follow-on");
                        rai(r, o + 1, j, t, "old");
                        break;
                    }
                    case 0x09: {                                            // Routing Area Update Accept
                        int ur = (r[o] & 255) >> 4 & 7;
                        add(j, t, "updateResult", RESULT[ur], RESULT[ur]);
                        if ((r[o] & 7) == 1) add(j, t, "forceStandby", "true", "force to standby");
                        timer(j, t, "t3312", "T3312", r[o + 1] & 255);
                        rai(r, o + 2, j, t, "");
                        options(r, o + 8, end, j, t);
                        break;
                    }
                    case 0x21: info(r, o, end, j, t); break;               // GMM Information
                    default: return null;
                }
            } else return null;
            return j.length() == 0 ? null : new String[]{ j.toString(), t.toString() };
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static final String[] LU_TYPE = { "обычное", "периодическое", "IMSI attach", "резерв" };
    private static final String[] UPDATE = { "RA", "RA + LA (combined)", "RA + LA с IMSI attach", "периодическое", "4", "5", "6", "7" };
    private static final String[] RESULT = { "RA обновлена", "RA и LA обновлены", "2", "3", "RA обновлена, ISR", "RA и LA обновлены, ISR", "6", "7" };

    private static void add(StringBuilder j, StringBuilder t, String key, String value, String text) {
        boolean raw = value.equals("true") || value.matches("-?\\d+");
        j.append(",\"").append(key).append("\":").append(raw ? value : "\"" + value + "\"");
        t.append(t.length() == 0 ? "" : " · ").append(text);
    }

    /** LAI (10.5.1.3): MCC/MNC BCD then LAC. */
    private static void lai(byte[] r, int o, StringBuilder j, StringBuilder t, String pre) {
        String plmn = plmn(r, o);
        int lac = (r[o + 3] & 255) << 8 | (r[o + 4] & 255);
        j.append(",\"").append(pre.isEmpty() ? "plmn" : pre + "Plmn").append("\":\"").append(plmn).append("\",\"").append(pre.isEmpty() ? "lac" : pre + "Lac").append("\":").append(lac);
        t.append(t.length() == 0 ? "" : " · ").append(pre.isEmpty() ? "" : "было ").append(plmn).append(" LAC ").append(lac);
    }

    /** RAI (10.5.5.15): LAI + RAC. */
    private static void rai(byte[] r, int o, StringBuilder j, StringBuilder t, String pre) {
        lai(r, o, j, t, pre);
        int rac = r[o + 5] & 255;
        j.append(",\"").append(pre.isEmpty() ? "rac" : pre + "Rac").append("\":").append(rac);
        t.append(" RAC ").append(rac);
    }

    static String plmn(byte[] r, int o) {
        int a = r[o] & 255, b = r[o + 1] & 255, c = r[o + 2] & 255;
        String mcc = "" + (a & 15) + (a >> 4) + (b & 15);
        String mnc = "" + (c & 15) + (c >> 4) + ((b >> 4) == 15 ? "" : String.valueOf(b >> 4));
        return mcc + "-" + mnc;
    }

    /** GPRS timer (10.5.7.3): unit in bits 8-6 (2 s, 1 min, 6 min, deactivated), value in bits 5-1. */
    static String timerText(int v) {
        int unit = v >> 5, x = v & 31;
        switch (unit) {
            case 0: return 2 * x + " с";
            case 1: return x + " мин";
            case 2: return 6 * x + " мин";
            case 7: return "выключен";
            default: return x + " (ед. " + unit + ")";
        }
    }

    private static void timer(StringBuilder j, StringBuilder t, String key, String label, int v) {
        String s = timerText(v);
        j.append(",\"").append(key).append("\":\"").append(s).append('"');
        t.append(t.length() == 0 ? "" : " · ").append(label).append(' ').append(s);
    }

    /** Optional IEs of Attach / RAU Accept: READY timer, T3302, T3319, T3323, cause, equivalent PLMNs; identities skipped. */
    private static void options(byte[] r, int o, int end, StringBuilder j, StringBuilder t) {
        while (o < end) {
            int iei = r[o] & 255;
            if (iei >= 0x80) { o++; continue; }                         // type 1 / type 2 IEs (cell notification, flags)
            if (iei == 0x19) { o += 4; continue; }                      // P-TMSI signature (TV)
            if (iei == 0x17) { timer(j, t, "readyTimer", "READY", r[o + 1] & 255); o += 2; continue; }
            if (iei == 0x25) { cause(r[o + 1] & 255, true, j, t); o += 2; continue; }
            int len = r[o + 1] & 255;
            if (o + 2 + len > end) return;
            if (iei == 0x2a && len >= 1) timer(j, t, "t3302", "T3302", r[o + 2] & 255);
            else if (iei == 0x37 && len >= 1) timer(j, t, "t3319", "T3319", r[o + 2] & 255);
            else if (iei == 0x38 && len >= 1) timer(j, t, "t3323", "T3323", r[o + 2] & 255);
            else if (iei == 0x4a) {
                StringBuilder p = new StringBuilder();
                for (int k = 0; k + 3 <= len; k += 3) p.append(p.length() == 0 ? "" : ",").append(plmn(r, o + 2 + k));
                j.append(",\"equivalentPlmns\":\"").append(p).append('"');
                t.append(t.length() == 0 ? "" : " · ").append("эквивалентные сети ").append(p);
            }
            o += 2 + len;
        }
    }

    /** MM Information / GMM Information: network name and time, as in EMM Information. */
    private static void info(byte[] r, int o, int end, StringBuilder j, StringBuilder t) {
        String[] e = LteNas.emmInformation(r, o, end);
        j.append(e[0]);
        t.append(e[1]);
    }

    /** MM cause (10.5.3.6) / GMM cause (10.5.5.14). */
    private static void cause(int c, boolean gmm, StringBuilder j, StringBuilder t) {
        String s = CAUSES.get(c);
        j.append(",\"causeCode\":").append(c);
        t.append(t.length() == 0 ? "" : " · ").append("причина #").append(c).append(s != null ? " " + s : "");
    }

    private static final java.util.Map<Integer, String> CAUSES = new java.util.HashMap<>();
    static {
        Object[] v = { 2, "IMSI неизвестен в HLR", 3, "абонент не разрешён", 6, "оборудование не разрешено",
            7, "GPRS не разрешён", 8, "GPRS и не-GPRS не разрешены", 9, "MS не определена сетью", 10, "неявно отсоединён",
            11, "сеть (PLMN) не разрешена", 12, "зона LA не разрешена", 13, "роуминг в этой LA не разрешён",
            14, "GPRS не разрешён в этой PLMN", 15, "нет подходящих сот в LA", 16, "MSC временно недоступен",
            17, "сбой сети", 22, "перегрузка", 32, "услуга не поддерживается", 33, "услуга не подписана",
            34, "услуга временно недоступна", 38, "вызов не найден", 40, "нет активного PDP", 95, "неверное сообщение",
            96, "неверный обязательный IE", 98, "сообщение не к месту", 111, "ошибка протокола" };
        for (int i = 0; i < v.length; i += 2) CAUSES.put((Integer) v[i], (String) v[i + 1]);
    }
}
