package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * GSM radio resource messages (3GPP TS 44.018) that the modem logs in plain form in stream 0x00 during a GSM call:
 * internal messages 0x153a (downlink on the main channel: FACCH/SDCCH), 0x153b (downlink SACCH, with the L2 pseudo
 * length byte), 0x1764/0x1765/0x176a (uplink). Peer buffer: u16 L3 length | 6 bytes | L3 message.
 * Found in 1796832728635 (CSFB call, SIM1): 134 measurement reports in 55 s of conversation (one per 480 ms),
 * SI5 / SI5ter / SI6 on SACCH, a handover command to 743 / BSIC 32 that matched Android's CellInfo after the handover,
 * channel mode modify (AMR), physical information (TA), channel release, and the CC messages of the call.
 */
final class GsmRrScan {
    private static final long FRESH_MS = 10000;
    private final RadioEvents events;
    private final StringBuilder pending = new StringBuilder();
    long messages, decoded;
    int slot;   // the SIM in GSM, set from MIPC
    /** SIM proven by SI6 of this dedicated session (its CI is the idle serving cell of exactly one SIM), -1 none. */
    int lockedSlot = -1;
    GsmIdleScan idle;

    GsmRrScan(RadioEvents events) { this.events = events; }

    private final TreeSet<Integer> si5 = new TreeSet<>(), si5bis = new TreeSet<>(), si5ter = new TreeSet<>();
    private final List<Integer> ba = new ArrayList<>();
    private int cid = -1, lac = -1, mcc = -1, mnc = -1, ta = -1, arfcn = -1, bsic = -1, hoCount;
    private String codec, lastSi = "", lastMr = "", lastText;
    private long mrMs;

    static final class Ncell {
        int rxlev, index, bsic, arfcn;
    }

    private int rxFull, rxSub, qFull, qSub;
    private boolean dtx, valid;
    private final List<Ncell> ncells = new ArrayList<>();

    void record(byte[] r, int len, long nowMs) {
        if (len < 44 || (r[5] & 255) != 0) return;
        int msg = u16(r, 14);
        boolean dl = msg == 0x153a || msg == 0x153b, ul = msg == 0x1764 || msg == 0x1765 || msg == 0x176a;
        if (!dl && !ul) return;
        long ll = u32(r, 16), pl = u32(r, 20);
        if (32 + ll + pl > len || pl < 10) return;
        int p = (int) (32 + ll), end = p + (int) pl, o = p + 8;
        if ((r[o] & 0x0f) != 6 && (r[o] & 0x0f) != 3 && (r[o] & 3) == 1 && (r[o + 1] & 0x0f) == 6) o++;   // SACCH pseudo length
        if (o + 2 > end) return;
        messages++;
        int pd = r[o] & 0x0f, type = r[o + 1] & 255;
        if (pd == 5) { mm(r, o + 2, end, type & 0x3f, dl, nowMs); return; }
        if (pd == 3) { cc(r, o + 2, end, type & 0x3f, dl, (r[o] & 0x80) != 0, nowMs); return; }
        if (pd != 6) return;
        int b = o + 2;
        if (dl) {
            if ((type == 0x1d || type == 0x05 || type == 0x06) && b + 16 <= end) neighbourList(r, b, type, nowMs);
            else if (type == 0x1e && b + 7 <= end) si6(r, b, nowMs);
            else if (type == 0x2d && b + 1 <= end) { ta = r[b] & 255; decoded++; row("gsm_physical_info", ",\"ta\":" + ta, nowMs); }
            else if (type == 0x2b && b + 7 <= end) handover(r, b, end, nowMs);
            else if (type == 0x2e && b + 4 <= end) { decoded++; mode(r, b + 4, end, "gsm_assignment", ",\"channel\":" + channel(r, b), nowMs); }
            else if (type == 0x10 && b + 4 <= end) { decoded++; codec = modeName(r[b + 3] & 255, null); mode(r, b + 4, end, "gsm_channel_mode_modify", ",\"channel\":" + channel(r, b) + ",\"channelMode\":" + (r[b + 3] & 255), nowMs); }
            else if (type == 0x0d && b + 1 <= end) { decoded++; row("gsm_channel_release", ",\"rrCause\":" + (r[b] & 255), nowMs); released = true; dedicated = false; chan = null; codec = null; events.add(nowMs, slot, "2G: канал освобождён"); lockedSlot = -1; }
        } else if (type == 0x15 && b + 16 <= end) measurementReport(r, b, nowMs);
        else if (type == 0x2c) { decoded++; row("gsm_handover_complete", "", nowMs); }
    }

    /** Mobility management, TS 24.008 §9.2 (UL types carry N(SD) in bits 7-8, masked off). In 1796842165133 SIM1 lost
     *  LTE, tried the 2G network 250-01 and got LOCATION UPDATING REJECT cause 11. Identities (IMSI, TMSI) are never
     *  written: only their type. */
    private void mm(byte[] r, int b, int end, int type, boolean dl, long nowMs) {
        String name, extra = "";
        int cause = -1;
        switch (type) {
            case 0x08: name = "location_updating_request";
                if (b < end) extra = ",\"luType\":" + (r[b] & 3) + ",\"luTypeName\":\"" + luType(r[b] & 3) + "\"";
                break;
            case 0x02: name = "location_updating_accept";
                if (b + 5 <= end) extra = ",\"lac\":" + ((r[b + 3] & 255) << 8 | (r[b + 4] & 255));
                break;
            case 0x04: name = "location_updating_reject"; if (b < end) cause = r[b] & 255; break;
            case 0x18: name = "identity_request"; if (b < end) extra = ",\"identityType\":" + (r[b] & 7); break;
            case 0x19: name = "identity_response"; break;
            case 0x12: name = "authentication_request"; break;
            case 0x14: name = "authentication_response"; break;
            case 0x11: name = "authentication_reject"; break;
            case 0x1a: name = "tmsi_reallocation_command"; break;
            case 0x24: name = "cm_service_request";
                if (b < end) extra = ",\"serviceType\":" + (r[b] & 15);
                break;
            case 0x21: name = "cm_service_accept"; break;
            case 0x22: name = "cm_service_reject"; if (b < end) cause = r[b] & 255; break;
            case 0x01: name = "imsi_detach_indication"; break;
            default: return;
        }
        decoded++;
        if (cause >= 0) extra += ",\"cause\":" + cause + ",\"causeName\":\"" + mmCause(cause) + "\"";
        row("gsm_mm", ",\"dir\":\"" + (dl ? "dl" : "ul") + "\",\"msg\":\"" + name + "\"" + extra, nowMs);
        if (type == 0x04) events.add(nowMs, slot, "2G: отказ в регистрации (" + cause + " " + mmCause(cause) + ")");
        else if (type == 0x02) events.add(nowMs, slot, "2G: регистрация принята");
        else if (type == 0x22) events.add(nowMs, slot, "2G: отказ в обслуживании (" + cause + " " + mmCause(cause) + ")");
        else if (type == 0x11) events.add(nowMs, slot, "2G: отказ в аутентификации");
    }

    private static String luType(int t) {
        return t == 0 ? "обычное" : t == 1 ? "периодическое" : t == 2 ? "IMSI attach" : "резерв";
    }

    /** Reject causes of TS 24.008 §10.5.3.6 and Annex G. */
    static String mmCause(int c) {
        switch (c) {
            case 2: return "IMSI неизвестен в HLR";
            case 3: return "недопустимая MS";
            case 4: return "IMSI неизвестен в VLR";
            case 5: return "IMEI не принят";
            case 6: return "недопустимое ME";
            case 11: return "PLMN не разрешена";
            case 12: return "LA не разрешена";
            case 13: return "роуминг в LA не разрешён";
            case 15: return "нет подходящих сот в LA";
            case 17: return "сбой сети";
            case 22: return "перегрузка";
            case 25: return "не авторизован для CSG";
            case 32: return "услуга не поддерживается";
            case 33: return "услуга не подписана";
            case 34: return "услуга временно недоступна";
            case 38: return "вызов не идентифицирован";
            case 95: return "семантически неверное сообщение";
            case 96: return "неверный обязательный элемент";
            case 111: return "ошибка протокола";
            default: return "причина " + c;
        }
    }

    /** SI5 / SI5bis / SI5ter: neighbour cell description, 16 octets (TS 44.018 10.5.2.22 / 10.5.2.22a). */
    private void neighbourList(byte[] r, int b, int type, long nowMs) {
        TreeSet<Integer> set = new TreeSet<>();
        String fmt = frequencies(r, b, type == 0x06, set);
        if (fmt == null) return;
        decoded++;
        TreeSet<Integer> dst = type == 0x1d ? si5 : type == 0x05 ? si5bis : si5ter;
        dst.clear();
        dst.addAll(set);
        // BA(SACCH) order for BCCH-FREQ-NCELL: SI5 + SI5bis by increasing ARFCN (ARFCN 0 last), then SI5ter.
        ba.clear();
        TreeSet<Integer> main = new TreeSet<>(si5);
        main.addAll(si5bis);
        for (int a : main) if (a != 0) ba.add(a);
        if (main.contains(0)) ba.add(0);
        for (int a : si5ter) if (!main.contains(a)) ba.add(a);
        String s = "\"si5\":" + si5 + ",\"si5bis\":" + si5bis + ",\"si5ter\":" + si5ter;
        if (s.equals(lastSi)) return;
        lastSi = s;
        row("gsm_neighbour_list", ",\"format\":\"" + fmt + "\"," + s.replace(" ", "") + ",\"ba\":" + ba.toString().replace(" ", ""), nowMs);
    }

    /** Bit map 0 and variable bit map formats; the range formats are not decoded (null). */
    /** Frequency lists of TS 44.018 10.5.2.13 / 10.5.2.22 / 10.5.2.22a / 10.5.2.1b (16 octets): bit map 0, variable bit
     *  map and the range 1024/512/256/128 formats (Annex J). In the extended lists (SI2ter/SI5ter) bits 7-5 of the
     *  first octet are multiband/BA-IND, so only bit 8 and bits 4-2 identify the format. Range formats were not met in
     *  the recordings yet. */
    static String frequencies(byte[] r, int b, boolean ext, TreeSet<Integer> out) {
        int f = r[b] & 255;
        if ((f & (ext ? 0x80 : 0xc0)) == 0) {
            for (int k = 0; k < 16; k++) for (int bit = 0; bit < 8; bit++) {
                if (k == 0 && bit >= 4) continue;
                if ((r[b + k] >> bit & 1) != 0) out.add(k == 0 ? 121 + bit : 8 * (15 - k) + bit + 1);
            }
            return "bitmap0";
        }
        if ((f & 0x8e) == 0x8e) {
            int orig = (f & 1) << 9 | (r[b + 1] & 255) << 1 | (r[b + 2] & 255) >> 7;
            out.add(orig);
            // RRFCN n = 1..7: octet index 2, bits 6..0; n = 8..: following octets, bits 7..0.
            for (int n = 1; n < 112; n++) {
                int k = n <= 7 ? 2 : 3 + (n - 8) / 8, pos = n <= 7 ? 7 - n : 7 - (n - 8) % 8;
                if (k >= 16) break;
                if ((r[b + k] >> pos & 1) != 0) out.add((orig + n) % 1024);
            }
            return "variable";
        }
        int range = (f & 0x88) == 0x80 ? 1024 : (f & 0x8e) == 0x88 ? 512 : (f & 0x8e) == 0x8a ? 256 : (f & 0x8e) == 0x8c ? 128 : 0;
        if (range == 0) return null;
        int[] bits = new int[128];
        for (int i = 0; i < 128; i++) bits[i] = r[b + i / 8] >> (7 - i % 8) & 1;
        Bits in = new Bits(bits);
        int orig = 0;
        if (range == 1024) { in.p = 5; if (in.get(1) == 1) out.add(0); }
        else { in.p = 7; orig = in.get(10); out.add(orig); }
        int size = range == 1024 ? 10 : range == 512 ? 9 : range == 256 ? 8 : 7;
        List<Integer> w = new ArrayList<>();
        w.add(0);
        outer:
        for (int level = 1; size > 0; level *= 2, size--)
            for (int i = 0; i < level; i++) {
                if (in.p + size > 128) break outer;
                w.add(in.get(size));
            }
        for (int k = 1; k < w.size() && w.get(k) != 0; k++) {
            int idx = k, j = Integer.highestOneBit(k), n = w.get(idx);
            while (idx > 1) {
                if (2 * idx < 3 * j) { idx -= j / 2; n = Math.floorMod(n + w.get(idx) - range / j - 1, 2 * range / j - 1) + 1; }
                else { idx -= j; n = Math.floorMod(n + w.get(idx) - 1, 2 * range / j - 1) + 1; }
                j /= 2;
            }
            out.add(range == 1024 ? n : (orig + n) % 1024);
        }
        return "range" + range;
    }

    /** RADIO_LINK_TIMEOUT of SI6 (SACCH blocks), the value used in dedicated mode; -1 unknown. */
    int rltSacch = -1;

    /** SI6: cell identity, location area and SACCH cell options (radio link timeout) of the serving cell. */
    private void si6(byte[] r, int b, long nowMs) {
        int c = u16be(r, b);
        int m = (r[b + 2] & 15) * 100 + (r[b + 2] >> 4 & 15) * 10 + (r[b + 3] & 15);
        int d3 = r[b + 3] >> 4 & 15, n = (r[b + 4] & 15) * 10 + (r[b + 4] >> 4 & 15);
        if (d3 != 15) n = n * 10 + d3;
        int l = u16be(r, b + 5);
        int opt = b + 7 < r.length ? r[b + 7] & 255 : -1;          // Cell Options (SACCH), 10.5.2.3a
        int rl = opt < 0 ? -1 : 4 * ((opt & 15) + 1);
        decoded++;
        si6Ms = nowMs;
        if (idle != null && lockedSlot < 0) {
            boolean s0 = idle.servingCid(0) == c, s1 = idle.servingCid(1) == c;
            if (s0 != s1) { lockedSlot = s1 ? 1 : 0; slot = lockedSlot; }
        }
        if (c == cid && l == lac && rl == rltSacch) return;
        cid = c; lac = l; mcc = m; mnc = n; rltSacch = rl;
        row("gsm_si6", ",\"cid\":" + c + ",\"lac\":" + l + ",\"mcc\":" + m + ",\"mnc\":" + n
            + (opt < 0 ? "" : ",\"radioLinkTimeout\":" + rl + ",\"pwrc\":" + ((opt & 0x40) != 0) + ",\"dtxCode\":" + ((opt >> 4 & 3) | (opt >> 5 & 4))), nowMs);
    }

    /** Handover command: cell description (BCCH ARFCN, NCC, BCC), first channel, reference, power, optional IEs. */
    private void handover(byte[] r, int b, int end, long nowMs) {
        int a = (r[b] >> 6 & 3) << 8 | (r[b + 1] & 255);
        int ncc = r[b] >> 3 & 7, bcc = r[b] & 7;
        decoded++;
        hoCount++;
        String from = arfcn >= 0 ? arfcn + "/" + (bsic >= 0 ? String.valueOf(bsic) : "?") : "?";
        arfcn = a;
        bsic = ncc * 8 + bcc;
        mode(r, b + 7, end, "gsm_handover_command", ",\"arfcn\":" + a + ",\"bsic\":" + bsic + ",\"channel\":" + channel(r, b + 2)
            + ",\"hoRef\":" + (r[b + 5] & 255) + ",\"power\":" + (r[b + 6] & 31), nowMs);
        events.add(nowMs, slot, "2G хэндовер " + from + " → " + a + "/" + bsic);
    }

    private String chanType;

    /** The dedicated channel of the last assignment, handover or mode change; null after the release. */
    static final class Chan { String type; int tn, tsc, arfcn = -1, maio = -1, hsn = -1; boolean hopping; }
    Chan chan;
    /** Receives a call control message for the signalling page: name, direction, text without numbers. */
    interface Calls { void message(int slot, String name, boolean dl, String text); }
    Calls calls;

    private boolean released;

    private String channel(byte[] r, int b) {
        if (released) { arfcn = -1; bsic = -1; hoCount = 0; released = false; }   // next call: forget the old cell
        int ct = r[b] >> 3 & 31, tn = r[b] & 7, tsc = r[b + 1] >> 5 & 7;
        boolean hop = (r[b + 1] & 0x10) != 0;
        String type = ct == 1 ? "TCH/F" : (ct & 0x1e) == 2 ? "TCH/H" : (ct & 0x1c) == 4 ? "SDCCH/4" : (ct & 0x18) == 8 ? "SDCCH/8" : ct >= 28 ? "TCH VAMOS" : "ct" + ct;
        chanType = type;
        chan = new Chan();
        chan.type = type; chan.tn = tn; chan.tsc = tsc; chan.hopping = hop;
        if (hop) { chan.maio = (r[b + 1] & 15) << 2 | (r[b + 2] & 255) >> 6; chan.hsn = r[b + 2] & 63; }
        else chan.arfcn = (r[b + 1] & 3) << 8 | (r[b + 2] & 255);
        String s = "{\"type\":\"" + type + "\",\"tn\":" + tn + ",\"tsc\":" + tsc + ",\"hopping\":" + hop;
        if (!hop) {
            int a = (r[b + 1] & 3) << 8 | (r[b + 2] & 255);
            s += ",\"arfcn\":" + a;
            // A channel without hopping before any handover: in 1796813113582 and 1796837839202 it was on the BCCH
            // carrier of the serving cell (47, as Android showed), so it stands for the serving ARFCN until a handover.
            if (arfcn < 0) { arfcn = a; bsic = -1; }
        }
        return s + "}";
    }

    /** Optional IEs of assignment / handover / mode modify: channel mode (0x63) and multi-rate configuration (0x03). */
    private void mode(byte[] r, int o, int end, String src, String head, long nowMs) {
        int cm = -1;
        String amr = null;
        while (o < end) {
            int t = r[o] & 255;
            if (t >= 0x80) { o++; continue; }                       // half-octet IEs (synchronisation, cipher mode)
            if (t == 0x63 && o + 2 <= end) { cm = r[o + 1] & 255; o += 2; continue; }
            if (t == 0x03 && o + 2 <= end) {
                int l = r[o + 1] & 255;
                if (o + 2 + l > end || l < 2) break;
                amr = amrModes(r[o + 3] & 255, r[o + 2] & 255);
                o += 2 + l;
                continue;
            }
            int tv = tvLength(t);
            if (tv > 0) { o += tv; continue; }
            if (tlv(t) && o + 2 <= end) { o += 2 + (r[o + 1] & 255); continue; }
            break;
        }
        if (cm >= 0 || amr != null) codec = modeName(cm >= 0 ? cm : -1, amr);
        StringBuilder s = new StringBuilder(head);
        if (cm >= 0) s.append(",\"channelMode\":").append(cm);
        if (codec != null) s.append(",\"codec\":\"").append(codec).append('"');
        row(src, s.toString(), nowMs);
    }

    private String amrSet;

    private String modeName(int cm, String amr) {
        if (amr != null) amrSet = amr;
        String v;
        switch (cm) {
            case 0x00: v = "сигнализация"; break;
            case 0x01: v = "FR/HR"; break;
            case 0x21: v = "EFR"; break;
            case 0x41: v = "AMR"; break;          // speech version 3
            case 0x81: v = "OFR AMR-WB"; break;   // version 4 (O-TCH)
            case 0x82: v = "AMR-WB"; break;       // version 5: FR AMR-WB, HD voice (seen in 1796837839202)
            case 0x83: v = "OHR AMR"; break;      // version 6
            case 0xc1: v = "FR/HR"; break;        // 0xc_: the same speech versions in VAMOS mode
            case 0xc2: v = "EFR"; break;
            case 0xc3: v = "AMR"; break;
            case 0xc5: v = "AMR-WB"; break;
            case -1: v = codec == null ? "AMR" : codec.replaceAll(" .*", ""); break;
            default: v = String.format(Locale.ROOT, "режим 0x%02x", cm);
        }
        if ((cm == 0x41 || cm == 0x81 || cm == 0x82 || cm == 0x83 || cm == 0xc3 || cm == 0xc5 || cm == -1) && amrSet != null) v += " " + amrSet;
        return cm >= 0xc0 ? v + " · VAMOS" : v;
    }

    /** Multi-rate configuration (TS 44.018 10.5.2.21aa): octet 3 bits 8–6 speech version (1 AMR, 2 AMR-WB),
     *  octet 4 the set of codec modes: AMR-NB 4.75 … 12.2 kbit/s (bits 1–8), AMR-WB 6.60, 8.85, 12.65, 15.85, 23.85 (bits 1–5). */
    private static String amrModes(int set, int first) {
        if ((first >> 5) == 2) {
            String[] wb = {"6.60", "8.85", "12.65", "15.85", "23.85"};
            StringBuilder s = new StringBuilder();
            for (int i = 4; i >= 0; i--) if ((set >> i & 1) != 0) s.append(s.length() == 0 ? "" : "/").append(wb[i]);
            return s.toString();
        }
        String[] nb = {"4.75", "5.15", "5.90", "6.70", "7.40", "7.95", "10.2", "12.2"};
        StringBuilder s = new StringBuilder();
        for (int i = 7; i >= 0; i--) if ((set >> i & 1) != 0) s.append(s.length() == 0 ? "" : "/").append(nb[i]);
        return s.toString();
    }

    private static int tvLength(int t) {
        switch (t) {
            case 0x02: case 0x12: case 0x1e: case 0x69: return 10;
            case 0x62: return 17;
            case 0x11: case 0x13: case 0x14: case 0x15: case 0x16: case 0x17: case 0x18: case 0x66: case 0x7d: return 2;
            case 0x64: case 0x1c: case 0x1d: return 4;
            case 0x7c: return 3;
            default: return 0;
        }
    }

    private static boolean tlv(int t) {
        return t == 0x05 || t == 0x10 || t == 0x72 || t == 0x7b || t == 0x19 || t == 0x21 || t == 0x01 || t == 0x04 || t == 0x76;
    }

    /** Measurement report (TS 44.018 10.5.2.20): serving RXLEV/RXQUAL full and sub, then up to 6 neighbours. */
    private void measurementReport(byte[] r, int b, long nowMs) {
        int[] v = new int[128];
        for (int i = 0; i < 16 * 8; i++) v[i] = r[b + i / 8] >> (7 - i % 8) & 1;
        Bits in = new Bits(v);
        in.get(1);   // BA-USED
        dtx = in.get(1) == 1;
        rxFull = in.get(6);
        in.get(1);
        valid = in.get(1) == 0;
        rxSub = in.get(6);
        in.get(1);
        qFull = in.get(3);
        qSub = in.get(3);
        int n = in.get(3);
        int sim = lockedSlot >= 0 ? lockedSlot : slot;
        if (last == null || last.slot != sim || nowMs - last.at > 3000) { pendingLast = new Quality(); pendingLast.slot = sim; }
        if (valid) { if (pendingLast != null) { last = pendingLast; pendingLast = null; } last.add(rxSub - 110, qSub, nowMs); }
        decoded++;
        if (!dedicated) sessionMs = nowMs - 3000;   // the channel is a little older than its first report
        mrMs = nowMs; dedicated = true; mrCount++;
        ncells.clear();
        if (n != 7) for (int i = 0; i < n; i++) {
            Ncell c = new Ncell();
            c.rxlev = in.get(6);
            c.index = in.get(5);
            c.bsic = in.get(6);
            c.arfcn = c.index < ba.size() ? ba.get(c.index) : -1;
            ncells.add(c);
        }
        StringBuilder s = new StringBuilder(",\"valid\":").append(valid).append(",\"dtx\":").append(dtx)
            .append(",\"rxlevFull\":").append(rxFull).append(",\"rxlevSub\":").append(rxSub)
            .append(",\"rxlevFullDbm\":").append(rxFull - 110).append(",\"rxlevSubDbm\":").append(rxSub - 110)
            .append(",\"rxqualFull\":").append(qFull).append(",\"rxqualSub\":").append(qSub).append(",\"ncells\":[");
        for (int i = 0; i < ncells.size(); i++) {
            Ncell c = ncells.get(i);
            s.append(i == 0 ? "" : ",").append("{\"index\":").append(c.index).append(",\"bsic\":").append(c.bsic)
                .append(",\"rxlevDbm\":").append(c.rxlev - 110);
            if (c.arfcn >= 0) s.append(",\"arfcn\":").append(c.arfcn);
            s.append('}');
        }
        s.append(']');
        if (n == 7) s.append(",\"ncellInfo\":\"нет\"");
        String t = s.toString();
        if (t.equals(lastMr)) return;
        lastMr = t;
        row("gsm_meas_report", t, nowMs);
    }

    /** Quality of the last dedicated channel, a short one of a registration too: it is gone before the screen shows it. */
    static final class Quality {
        int slot, n, levelLow, levelHigh, worst, best;
        long at;
        void add(int dbm, int q, long now) {
            levelLow = n == 0 ? dbm : Math.min(levelLow, dbm); levelHigh = n == 0 ? dbm : Math.max(levelHigh, dbm);
            best = n == 0 ? q : Math.min(best, q); worst = n == 0 ? q : Math.max(worst, q);
            n++; at = now;
        }
        private static String range(int a, int b) { return a == b ? "" + a : a + " … " + b; }
        String quality() { return range(best, worst); }
        String level() { return range(levelLow, levelHigh) + " dBm"; }
    }
    Quality last;
    private Quality pendingLast;

    static final class Bits {
        final int[] v;
        int p;
        Bits(int[] v) { this.v = v; }
        int get(int n) {
            int x = 0;
            for (int i = 0; i < n; i++) x = x << 1 | (p < v.length ? v[p++] : 0);
            return x;
        }
    }

    /** Last CC line of the call (GSM page). */
    private String ccText;
    private long ccMs;

    /** Call control, TS 24.008 §9.3 (UL types carry N(SD) in bits 7-8, masked off). The called and calling numbers are
     *  never decoded or written; from SETUP only the bearer capability (speech versions) and the supported codec list. */
    private void cc(byte[] r, int b, int end, int type, boolean dl, boolean tiFlag, long nowMs) {
        String name;
        switch (type) {
            case 0x01: name = "Alerting"; break;
            case 0x02: name = "Call Proceeding"; break;
            case 0x03: name = "Progress"; break;
            case 0x05: name = "Setup"; break;
            case 0x07: name = "Connect"; break;
            case 0x08: name = "Call Confirmed"; break;
            case 0x0f: name = "Connect Acknowledge"; break;
            case 0x25: name = "Disconnect"; break;
            case 0x2d: name = "Release"; break;
            case 0x2a: name = "Release Complete"; break;
            case 0x3d: name = "Status"; break;
            case 0x34: name = "Status Enquiry"; break;
            case 0x35: name = "Start DTMF"; break;
            case 0x36: name = "Start DTMF Acknowledge"; break;
            case 0x31: name = "Stop DTMF"; break;
            case 0x32: name = "Stop DTMF Acknowledge"; break;
            default: name = String.format(Locale.ROOT, "CC 0x%02x", type);
        }
        StringBuilder j = new StringBuilder(",\"msg\":\"").append(name).append("\",\"dir\":\"").append(dl ? "dl" : "ul").append('"');
        StringBuilder t = new StringBuilder(name);
        String causeText = null;
        try {
            int p = b;
            if (type == 0x25) {                                     // Disconnect: cause is mandatory LV
                causeText = cause(r, p + 1, r[p] & 255, j);
                p += 1 + (r[p] & 255);
            } else if (type == 0x03 && (r[p] & 255) >= 2) {          // Progress: progress indicator is mandatory LV
                int d = r[p + 2] & 0x7f;
                String pi = progress(d);
                j.append(",\"progress\":").append(d).append(",\"progressName\":\"").append(pi).append('"');
                t.append(" · ").append(pi);
                p += 1 + (r[p] & 255);
            }
            while (p < end) {
                int iei = r[p] & 255;
                if (iei == 0x2b && dl) break;
                if ((iei & 0x80) != 0) { p++; continue; }           // single-octet IEs
                if (iei == 0x34) { p += 2; continue; }             // Signal, TV
                if (p + 2 > end) break;
                int len = r[p + 1] & 255, v = p + 2;
                if (v + len > end) break;
                if (iei == 0x04 && (type == 0x05 || type == 0x08)) {
                    String sv = speechVersions(r, v, len);
                    if (sv != null) { j.append(",\"speechVersions\":\"").append(sv).append('"'); t.append(" · речь ").append(sv); }
                } else if (iei == 0x08) {
                    causeText = cause(r, v, len, j);
                } else if (iei == 0x1e && len >= 2) {
                    int d = r[v + 1] & 0x7f;
                    String pi = progress(d);
                    j.append(",\"progress\":").append(d).append(",\"progressName\":\"").append(pi).append('"');
                    t.append(" · ").append(pi);
                } else if (iei == 0x40 && type == 0x05) {
                    String sc = supportedCodecs(r, v, len);
                    if (sc != null) { j.append(",\"supportedCodecs\":\"").append(sc).append('"'); t.append(" · кодеки ").append(sc); }
                }
                p = v + len;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            j.append(",\"partial\":true");
        }
        if (causeText != null) t.append(" · ").append(causeText);
        decoded++;
        row("gsm_cc", j.toString(), nowMs);
        ccText = (dl ? "↓ " : "↑ ") + t;
        ccMs = nowMs;
        if (calls != null) calls.message(slot, name, dl, t.toString());
        if (type == 0x25 || (causeText != null && type != 0x2a)) events.add(nowMs, slot, "2G CC " + t);
    }

    /** Bearer capability (10.5.4.5): octet 3, then octets 3a… with speech version indication (bits 4-1) while ext = 0. */
    private static String speechVersions(byte[] r, int v, int len) {
        if (len < 2 || (r[v] & 7) != 0) return null;            // ITC 000 = speech
        StringBuilder s = new StringBuilder();
        int o = v;
        while ((r[o] & 0x80) == 0 && o + 1 < v + len) {
            o++;
            String n;
            switch (r[o] & 15) {
                case 0: n = "FR"; break;
                case 2: n = "EFR"; break;
                case 4: n = "AMR"; break;
                case 6: n = "OFR AMR-WB"; break;
                case 8: n = "AMR-WB"; break;
                case 1: n = "HR"; break;
                case 5: n = "HR AMR"; break;
                case 7: n = "OHR AMR-WB"; break;
                case 11: n = "OHR AMR"; break;
                default: n = "v" + (r[o] & 15);
            }
            if (s.length() > 0) s.append(", ");
            s.append(n);
        }
        return s.length() == 0 ? null : s.toString();
    }

    /** Supported codec list (10.5.4.32): {system id, length, bitmap…}; bit names for UMTS/GSM (TS 26.103). */
    private static String supportedCodecs(byte[] r, int v, int len) {
        StringBuilder s = new StringBuilder();
        String[] b1 = {"GSM FR", "GSM HR", "GSM EFR", "FR AMR", "HR AMR", "UMTS AMR", "UMTS AMR2", "TDMA EFR"};
        String[] b2 = {"PDC EFR", "FR AMR-WB", "UMTS AMR-WB", "OHR AMR", "OFR AMR-WB", "OHR AMR-WB", null, null};
        int p = v;
        while (p + 2 <= v + len) {
            int sys = r[p] & 255, l = r[p + 1] & 255;
            StringBuilder one = new StringBuilder();
            for (int k = 0; k < l && k < 2 && p + 2 + k < v + len; k++) {
                int m = r[p + 2 + k] & 255;
                for (int bit = 0; bit < 8; bit++) {
                    String n = k == 0 ? b1[bit] : b2[bit];
                    if ((m >> bit & 1) != 0 && n != null) one.append(one.length() > 0 ? ", " : "").append(n);
                }
            }
            if (one.length() > 0) s.append(s.length() > 0 ? "; " : "").append(sys == 0 ? "GSM: " : sys == 4 ? "UMTS: " : "сист. " + sys + ": ").append(one);
            p += 2 + l;
        }
        return s.length() == 0 ? null : s.toString();
    }

    private static String cause(byte[] r, int v, int len, StringBuilder j) {
        if (len < 2) return null;
        int loc = r[v] & 15, o = (r[v] & 0x80) != 0 ? v + 1 : v + 2;
        if (o >= v + len) return null;
        int c = r[o] & 0x7f;
        String n = ccCause(c), where = location(loc);
        j.append(",\"cause\":").append(c).append(",\"causeName\":\"").append(n).append("\",\"location\":\"").append(where).append('"');
        return "причина " + c + " " + n + " (" + where + ")";
    }

    static String ccCause(int c) {
        switch (c) {
            case 1: return "номер не существует";
            case 3: return "нет маршрута";
            case 6: return "канал недопустим";
            case 8: return "запрет оператора";
            case 16: return "нормальное завершение";
            case 17: return "абонент занят";
            case 18: return "абонент не отвечает";
            case 19: return "нет ответа";
            case 21: return "вызов отклонён";
            case 22: return "номер изменён";
            case 26: return "освобождение невыбранного абонента";
            case 27: return "аппарат недоступен";
            case 28: return "неверный формат номера";
            case 29: return "услуга отклонена";
            case 31: return "нормальное, без уточнения";
            case 34: return "нет свободного канала";
            case 38: return "сеть не работает";
            case 41: return "временный отказ";
            case 42: return "перегрузка";
            case 44: return "канал недоступен";
            case 47: return "ресурс недоступен";
            case 49: return "QoS недоступно";
            case 50: return "услуга не подписана";
            case 55: return "входящие запрещены в группе";
            case 57: return "нет права на услугу";
            case 58: return "услуга временно недоступна";
            case 63: return "услуга недоступна";
            case 65: return "услуга не реализована";
            case 68: return "ACM ≥ ACMmax";
            case 69: return "функция не реализована";
            case 79: return "услуга не реализована";
            case 81: return "неверный TI";
            case 88: return "несовместимый адресат";
            case 95: return "неверное сообщение";
            case 96: return "нет обязательного элемента";
            case 97: return "неизвестный тип сообщения";
            case 98: return "сообщение не к месту";
            case 99: return "неизвестный элемент";
            case 100: return "неверное содержимое элемента";
            case 101: return "сообщение не к состоянию";
            case 102: return "истёк таймер";
            case 111: return "ошибка протокола";
            case 127: return "ошибка взаимодействия";
            default: return "код " + c;
        }
    }

    private static String location(int l) {
        switch (l) {
            case 0: return "абонент";
            case 1: return "частная сеть, местный";
            case 2: return "сеть, местный абонент";
            case 3: return "транзитная сеть";
            case 4: return "сеть, удалённый абонент";
            case 5: return "частная сеть, удалённый";
            case 7: return "международная сеть";
            case 10: return "за точкой взаимодействия";
            default: return "место " + l;
        }
    }

    private static String progress(int d) {
        switch (d) {
            case 1: return "вызов не полностью ISDN";
            case 2: return "адресат не ISDN";
            case 3: return "источник не ISDN";
            case 4: return "возврат в ISDN";
            case 8: return "звуковая информация в канале";
            case 32: return "вызов полностью PLMN/ISDN";
            case 64: return "в очереди";
            default: return "индикатор " + d;
        }
    }

    private void row(String src, String body, long nowMs) {
        pending.append("{\"source\":\"%SRC%.").append(src).append("\",\"sim\":").append(slot + 1).append(body)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    long lastMs() { return mrMs; }
    /** Start of the present dedicated session. */
    long sessionMs;
    int servingArfcn() { return arfcn; }
    int servingBsic() { return bsic; }
    /** {ci, lac, mcc, mnc} of SI6 on this channel, or null. */
    int[] identity() { return released || cid < 0 || si6Ms < sessionMs ? null : new int[] {cid, lac, mcc, mnc}; }
    private long si6Ms = -1;
    String codec() { return codec; }

    /** Between the first measurement report of a call and its channel release. */
    boolean dedicated;
    long mrCount;

    /** Overview lines for the SIM in GSM, or nothing when no measurement report is fresh. */
    /** The SIM's GSM cell in a call for the graphic screen. */
    void fill(RadioState.Sim m, int s, long nowMs) {
        if (s != slot || mrMs == 0 || nowMs - mrMs > FRESH_MS) return;
        if (m.lte() && m.rsrp != RadioState.NONE) return;
        m.tech = "2G";
        m.rrc = "звонок" + (chanType != null ? " · " + chanType : "");
        if (arfcn >= 0) m.earfcn = arfcn;
        if (bsic >= 0) m.pci = bsic;
        if (cid >= 0) m.cell = "LAC " + lac + " · CID " + cid;
        if (valid) { m.rxlev = rxSub - 110; m.rxqual = qSub; }
        if (ta >= 0) m.extra = "TA " + ta + (rltSacch > 0 ? " · RLT " + rltSacch : "");
        if (codec != null) m.codec = codec;
        m.handovers = hoCount;
        List<Ncell> l = new ArrayList<>(ncells);
        java.util.Collections.sort(l, (x, y) -> y.rxlev - x.rxlev);
        for (int i = 0; i < Math.min(8, l.size()); i++) {
            Ncell c = l.get(i);
            RadioState.Neighbour n = new RadioState.Neighbour();
            n.label = (c.arfcn >= 0 ? String.valueOf(c.arfcn) : "#" + c.index) + "/" + c.bsic;
            n.level = c.rxlev - 110;
            m.neighbours.add(n);
        }
    }

    void overview(StringBuilder t, int s, long nowMs) {
        if (s != slot || mrMs == 0 || nowMs - mrMs > FRESH_MS) return;
        t.append("  2G");
        if (arfcn >= 0) t.append(" ARFCN ").append(arfcn).append(bsic >= 0 ? " BSIC " + bsic : " (по каналу)");
        if (cid >= 0) t.append(" · LAC ").append(lac).append(" CID ").append(cid);
        t.append('\n');
        // FULL counts every frame, SUB only those the BTS always sends: with downlink DTX FULL reads low and RxQual 7.
        if (valid) t.append(String.format(Locale.ROOT, "  RxLev SUB %d / FULL %d дБм  RxQual SUB %d / FULL %d%s", rxSub - 110, rxFull - 110, qSub, qFull,
            dtx ? "  DTX" : ""));
        else t.append("  измерения ещё не готовы");
        if (ta >= 0) t.append("  TA ").append(ta);
        if (rltSacch > 0) t.append("  RLT ").append(rltSacch);
        t.append('\n');
        if (codec != null) t.append("  ").append(chanType != null ? chanType + " · " : "").append("кодек ").append(codec).append(hoCount > 0 ? " · хэндоверов " + hoCount : "").append('\n');
        if (ccText != null && nowMs - ccMs < 60000) t.append("  Вызов (CC): ").append(ccText).append('\n');
        if (!ncells.isEmpty()) {
            List<Ncell> l = new ArrayList<>(ncells);
            java.util.Collections.sort(l, (x, y) -> y.rxlev - x.rxlev);
            t.append("  Соседи 2G:");
            for (int i = 0; i < l.size(); i++) {
                Ncell c = l.get(i);
                t.append(i == 0 ? " " : " | ").append(c.arfcn >= 0 ? String.valueOf(c.arfcn) : "#" + c.index).append('/').append(c.bsic).append(' ').append(c.rxlev - 110);
            }
            t.append('\n');
        }
    }

    private static int u16(byte[] r, int o) {
        return (r[o] & 255) | (r[o + 1] & 255) << 8;
    }

    private static int u16be(byte[] r, int o) {
        return (r[o] & 255) << 8 | (r[o + 1] & 255);
    }

    private static long u32(byte[] r, int o) {
        return (u16(r, o) | (long) u16(r, o + 2) << 16) & 0xffffffffL;
    }
}
