package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MIPC traffic between the modem and Android, as the modem logs it in stream 0x00.
 *
 * Internal message record (type 0): 32-byte header 15 | u32 length | 00 F8 F8 | u16 src | u16 dst |
 * u16 sap | u16 msg | u32 local length | u32 peer length | ..., then the local structure and the peer
 * buffer. The MIPC port messages carry "/dev/ttyCMIPC…" in the local structure; the peer buffer is
 * 8 bytes, then the MIPC message: 84 19 54 24 | u32 | u8 SIM (1 = SIM1, 2 = SIM2) | u8 | u16 msg id |
 * u16 transaction | u16 payload length | TLVs u16 type | u16 length | value, each padded to 8 bytes.
 * Arrays are nested TLVs numbered 0x7fff, 0x7ffe … (or 0xffff …).
 *
 * The modem zeroes cell identities in the logged copies (cell lists, CGI), but not signal values and
 * physical channel configurations, which are decoded here.
 */
final class MipcScan {
    static final int SIGNAL_IND = 0x4402, GET_SIGNAL_CNF = 0x412, PCC_IND = 0x4419, PCC_CNF = 0x4c8;
    private static final long FRESH_MS = 60000;

    long messages, decoded;
    private final RadioEvents events;

    MipcScan() { this(new RadioEvents()); }

    MipcScan(RadioEvents events) { this.events = events; }

    static final class Signal {
        long ms;
        int rsrp, rsrq, rssnr, cqi, ta;          // LTE_SIGNAL_V1: -dBm, -dB, 0.1 dB, index, Ts units
        boolean lte;
        int rssiQ = Integer.MIN_VALUE, rsrqQ, rsrpQ, sinrQ, act; // raw report, quarter dB
        int gsmAsu = -1, gsmBer = 99, gsmTa = Integer.MAX_VALUE;  // GSM_SIGNAL: ASU 0..31, BER 0..7 (99 unknown), TA
    }

    static final class Carrier {
        int rat, status, dlBwKHz, ulBwKHz, dlChannel, ulChannel, pci, band;
    }

    private final Signal[] signal = {new Signal(), new Signal()};
    @SuppressWarnings("unchecked")
    private final List<Carrier>[] carriers = new List[]{new ArrayList<Carrier>(), new ArrayList<Carrier>()};
    private final long[] carriersMs = new long[2];
    private final StringBuilder pending = new StringBuilder();

    /** One complete record of stream 0x00 (r[0..len)); records of other kinds are ignored. */
    void record(byte[] r, int len, long nowMs) {
        if (len < 32 || (r[5] & 255) != 0) return;
        long ll = u32(r, 16), pl = u32(r, 20);
        if (ll > len || 32 + ll + pl > len || pl < 24 || !contains(r, 32, (int) (32 + ll), TTY)) return;
        int m = (int) (32 + ll + 8);
        if ((r[m] & 255) != 0x84 || (r[m + 1] & 255) != 0x19 || (r[m + 2] & 255) != 0x54 || (r[m + 3] & 255) != 0x24) return;
        messages++;
        int simBits = r[m + 8] & 255;
        int slot = simBits == 1 ? 0 : simBits == 2 ? 1 : -1;
        int msg = u16(r, m + 10);
        int end = (int) Math.min(len, m + 16L + u16(r, m + 14));
        if (slot < 0) return;
        if (msg == SIGNAL_IND || msg == GET_SIGNAL_CNF) signal(r, m, end, slot, msg, nowMs);
        else if (msg == PCC_IND || msg == PCC_CNF) carriers(r, m, end, slot, msg, nowMs);
        else if (msg == REG_CNF) registration(r, m, end, slot, nowMs);
        else if (msg == CALL_IND) call(r, m, end, slot, nowMs);
        else if (msg == CALL_INFO) callInfo(r, m, end, slot, nowMs);
    }

    static final int REG_CNF = 0x408, CALL_IND = 0x4901, CALL_INFO = 0x4902;
    private final String[] regText = new String[2], lastReg = new String[2], callText = new String[2];
    private final long[] regMs = new long[2], callMs = new long[2], callStart = {-1, -1}, regLac = {-1, -1}, regCid = {-1, -1};
    private final int[] regAct = {-1, -1};
    private final String[] regPlmn = new String[2], callReport = new String[2];
    private final CallState[] cs = new CallState[2];
    private final long[] lastCsfbEnd = {-1, -1}, paging = {-1, -1};

    void pagingTick(int slot, long t) { paging[slot] = t; }

    /** One call from creation (0x82 outgoing, 0 incoming) to its end (0x85), times in modem ms from creation. */
    static final class CallState {
        boolean incoming, lte;
        /** The network of a circuit call: 2, 3 or 0 while unknown; lte = the SIM was in LTE when the call began. */
        int net;
        int mode = -1, cause = -1;
        long startTick, proceeding = -1, alerting = -1, connect = -1, disconnect = -1, gsmMs = -1, pagingMs = -1;
        int channelChanges;
    }

    /** GSM radio resource messages seen for this SIM (GsmRrScan): a CS call in progress then runs on GSM, also when
     *  MIPC registration reads 0 / "нет" during the call (1796837839202). */
    void gsmSeen(int slot) {
        if (cs[slot] != null) cs[slot].net = 2;
    }

    /** Engineering frames of this SIM's 3G cell are arriving. */
    void umtsSeen(int slot) {
        if (cs[slot] != null && cs[slot].net == 0) cs[slot].net = 3;
    }

    /** Any call of this SIM exists. */
    boolean calling(int slot) { return cs[slot] != null; }

    /** A call of this SIM is being set up or in progress (any domain; mode not known before ALERTING). */
    boolean callActive(int slot) {
        CallState c = cs[slot];
        return c != null && c.net == 0 && c.mode != 0;
    }

    /** A VoLTE call (mode 20) of this SIM is set up or in progress. */
    boolean volteCall(int slot) {
        CallState c = cs[slot];
        return c != null && c.mode == 20;
    }
    private long tick = -1;

    void tick(long t) { tick = t; }

    /** Russian networks by MCC-MNC; others as the bare code. */
    static String operator(String plmn) {
        String n;
        switch (plmn == null ? "" : plmn) {
            case "25001": n = "МТС"; break;
            case "25002": n = "МегаФон"; break;
            case "25099": n = "Билайн"; break;
            case "25020": n = "Tele2"; break;
            case "25011": n = "Yota"; break;
            case "25062": n = "Т-Мобайл"; break;
            case "25060": n = "Волна"; break;
            default: return plmn;
        }
        return n + " (" + plmn + ")";
    }

    CallPath calls;

    /** LTE, LTE with CA, LTE with a 5G leg. */
    static boolean lte(int act) { return act == 0x1000 || act == 0x2000 || act == 0x4000; }

    /** Access technology bits of MIPC (as in SIGNAL "act"): 1/2/4 GSM, GPRS, EDGE; 8.. UMTS family; 0x1000 LTE. */
    static String act(int a) {
        if (a == 0x1000) return "LTE";
        // 0x2000: reported for an LTE cell (same TAC and ECI as the earlier LTE report), probably LTE with CA.
        if (a == 0x2000) return "LTE-CA?";
        // 0x4000: TAC and ECI of the anchor, and it comes with the 5G leg.
        if (a == 0x4000) return "LTE+5G";
        if (a > 0x4000) return "NR?" + a;
        if (a >= 8) return "HSPA";
        if (a >= 4) return "UMTS";
        if (a >= 1) return a == 1 ? "GSM" : a == 2 ? "GPRS" : "2G";
        return "нет";
    }

    /** Bits of the access technology: 1 and 2 always came with a GSM level, 4, 24 and 96 (HSPA) never did, and in
     *  1798171607200 4 and 96 alternated on a 3G cell the whole time. */
    static boolean gsm(int act) { return act >= 1 && act <= 3; }
    static boolean umts(int act) { return act >= 4 && act < 0x1000; }

    /** MIPC_NW_GET_REGISTER_STATE_CNF: tag 0x100 (38 bytes) u8 state | u8 | char[8] PLMN | char[8] PLMN |
     *  u32 LAC/TAC | u32 LAC/TAC | u32 cell id | u32 cell id | u32; tag 0x103 u32 access technology.
     *  Not zeroed in the logged copy: the LTE cell id matched the ECI from Android. */
    private void registration(byte[] r, int m, int end, int slot, long nowMs) {
        int o = m + 16, state = -1, act = -1;
        long lac = -1, cid = -1;
        String plmn = null;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            if (t == 0x100 && l >= 34) {
                state = r[v] & 255;
                StringBuilder p = new StringBuilder();
                for (int i = 2; i < 10 && r[v + i] >= '0' && r[v + i] <= '9'; i++) p.append((char) r[v + i]);
                plmn = p.toString();
                lac = u32(r, v + 18);
                cid = u32(r, v + 26);
            } else if (t == 0x103 && l >= 4) act = s32(r, v);
            o = m + ((v + l - m + 7) & ~7);
        }
        if (state < 0) return;
        decoded++;
        String a = act(act);
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.mipc_registration\",\"sim\":").append(slot + 1)
            .append(",\"msg\":\"MIPC_NW_GET_REGISTER_STATE_CNF\",\"state\":").append(state).append(",\"act\":").append(act)
            .append(",\"rat\":\"").append(a).append("\",\"plmn\":\"").append(plmn).append('"');
        boolean lte = lte(act);
        if (lac > 0 && lac != 0xffffffffL) row.append(lte ? ",\"tac\":" : ",\"lac\":").append(lac);
        if (cid > 0 && cid != 0xffffffffL) row.append(lte ? ",\"eci\":" : ",\"cid\":").append(cid);
        regText[slot] = String.format(Locale.ROOT, "%s %s %s %d %s %d", a, operator(plmn), lte ? "TAC" : "LAC", lac, lte ? "ECI" : "CID", cid);
        if (regAct[slot] != act && regMs[slot] != 0) events.add(nowMs, slot, "регистрация " + act(regAct[slot]) + " → " + a);
        // An MVNO SIM (SIM1 in 1796842165133) moves between host networks after a re-registration: 25001 -> 25099.
        if (regPlmn[slot] != null && plmn != null && !plmn.isEmpty() && !plmn.equals(regPlmn[slot]))
            events.add(nowMs, slot, "сеть " + operator(regPlmn[slot]) + " → " + operator(plmn));
        registeredLte[slot] = lte && (state == 1 || state == 5);
        if (registeredLte[slot]) lteRegs[slot]++;
        regAct[slot] = act;
        regPlmn[slot] = plmn;
        regLac[slot] = lac;
        regCid[slot] = cid;
        CallState cur = cs[slot];
        if (cur != null && (gsm(act) || umts(act))) {
            cur.net = gsm(act) ? 2 : 3;
            if (cur.lte && cur.gsmMs < 0 && tick >= cur.startTick && cur.startTick >= 0) cur.gsmMs = Math.round((tick - cur.startTick) / 15.625);
        }
        // Back on LTE after a CSFB call: time from the call's end in modem ms.
        if (lte(act) && lastCsfbEnd[slot] >= 0 && tick >= lastCsfbEnd[slot]) {
            long back = Math.round((tick - lastCsfbEnd[slot]) / 15.625);
            if (back < 60000) {
                pending.append("{\"source\":\"%SRC%.csfb_return\",\"sim\":").append(slot + 1).append(",\"lteAfterCallEndMs\":").append(back)
                    .append(",\"elapsedMs\":").append(nowMs).append("}\n");
                events.add(nowMs, slot, "возврат в LTE через " + sec(back) + " после звонка");
                if (callReport[slot] != null) callReport[slot] += " · LTE через " + sec(back);
            }
            lastCsfbEnd[slot] = -1;
        }
        regMs[slot] = nowMs;
        String s = row.toString();
        if (s.equals(lastReg[slot])) return;
        lastReg[slot] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** MIPC call status indication (0x4901, like AT+ECPI): tag 0x100 call id, 0x109 event, 0x10a cause, 0x103 mode.
     *  Seen for a CSFB call: 0x82 → 3 → 4 → 5; an aborted attempt: 0x86, 1 (cause 16), 0x81, 0x85. */
    private void call(byte[] r, int m, int end, int slot, long nowMs) {
        int o = m + 16, id = -1, event = -1, cause = -1, mode = -1;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            if (l >= 4 && t == 0x102) mode = s32(r, v);
            else if (l >= 4 && t == 0x100) id = s32(r, v);
            else if (l >= 4 && t == 0x109) event = s32(r, v);
            else if (l >= 4 && t == 0x10a) cause = s32(r, v);
            o = m + ((v + l - m + 7) & ~7);
        }
        if (event < 0) return;
        // At 0x82 (call created) the mode is not known yet and reads 0 even for a VoLTE call.
        if (event == 0x82 && mode == 0) mode = -1;
        decoded++;
        String name = callEvent(event);
        String since = "";
        if (event == 0x82 || event == 0) callStart[slot] = tick;
        else if (callStart[slot] >= 0 && tick >= callStart[slot]) since = String.valueOf(Math.round((tick - callStart[slot]) / 15.625));
        pending.append("{\"source\":\"%SRC%.mipc_call\",\"sim\":").append(slot + 1).append(",\"msg\":\"0x4901\",\"callId\":").append(id)
            .append(",\"event\":").append(event).append(",\"name\":\"").append(name).append('"');
        if (cause > 0) pending.append(",\"cause\":").append(cause);
        if (mode >= 0) pending.append(",\"mode\":").append(mode).append(",\"domain\":\"").append(callMode(mode)).append('"');
        if (!since.isEmpty()) pending.append(",\"sinceStartMs\":").append(since);
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        callTrack(slot, event, mode, cause, nowMs);
        if (calls != null && slot >= 0 && slot < 2) calls.call(slot, event, cause, tick >= 0 ? tick / 15.625 : nowMs, nowMs);
        callText[slot] = (mode >= 0 ? callMode(mode) + " · " : "") + name + (cause > 0 ? " (причина " + cause + ")" : "") + (since.isEmpty() ? "" : ", " + since + " мс от начала");
        callMs[slot] = nowMs;
        if (event == 0x85 || event == 0x81) callStart[slot] = -1;
    }

    private void callTrack(int slot, int event, int mode, int cause, long nowMs) {
        CallState c = cs[slot];
        if (event == 0x82 || event == 0) {
            c = cs[slot] = new CallState();
            c.incoming = event == 0;
            c.startTick = tick;
            c.net = gsm(regAct[slot]) ? 2 : umts(regAct[slot]) ? 3 : 0;
            c.lte = lte(regAct[slot]);
            // Incoming call: time from the RRC setup for paging in LTE (ICD 0x1d809 cause 0x0c) to the call setup.
            if (c.incoming && paging[slot] >= 0 && tick >= paging[slot] && tick - paging[slot] < 15 * 15625)
                c.pagingMs = Math.round((tick - paging[slot]) / 15.625);
            events.add(nowMs, slot, c.incoming ? "входящий вызов" : "исходящий вызов");
            return;
        }
        if (c == null) return;
        long t = tick >= c.startTick && c.startTick >= 0 ? Math.round((tick - c.startTick) / 15.625) : -1;
        if (mode >= 0 && (mode != 0 || c.mode < 0)) c.mode = mode;
        if (event == 4 && c.connect >= 0) {
            // A new traffic channel during the conversation: in the CSFB call of 1796832728635 it came with the
            // GSM cell changing from 740/BSIC 58 to 743/BSIC 32 (CellInfo), i.e. a GSM handover.
            c.channelChanges++;
            events.add(nowMs, slot, c.net == 3 ? "3G: новый канал в разговоре" : "2G: новый канал в разговоре (хэндовер GSM?)");
        }
        if (event == 3 && c.proceeding < 0) c.proceeding = t;
        else if (event == 2 && c.alerting < 0) { c.alerting = t; events.add(nowMs, slot, "гудки"); }
        else if (event == 6 && c.connect < 0) { c.connect = t; events.add(nowMs, slot, domain(c) + ": разговор"); }
        else if (event == 1 && c.disconnect < 0) { c.disconnect = t; if (cause > 0) c.cause = cause; }
        else if (event == 0x85) {
            if (c.disconnect < 0) c.disconnect = t;
            if (cause > 0 && c.cause < 0) c.cause = cause;
            callReport(slot, c, nowMs, true);
            cs[slot] = null;
        }
    }

    /** Domain of a call: VoLTE by its mode; a CS call is CSFB only when it began in LTE. */
    static String domain(CallState c) {
        if (c.mode == 20 || c.mode == 21) return callMode(c.mode);
        return c.net == 0 ? "CS" : (c.lte ? "CSFB → " : "CS ") + c.net + "G";
    }

    private void callReport(int slot, CallState c, long nowMs, boolean ended) {
        String outcome = c.connect >= 0 ? "состоялся" : c.alerting >= 0 ? "без ответа" : "не дозвонился";
        long talk = c.connect >= 0 && c.disconnect >= c.connect ? c.disconnect - c.connect : -1;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.call_report\",\"sim\":").append(slot + 1)
            .append(",\"direction\":\"").append(c.incoming ? "incoming" : "outgoing").append("\",\"domain\":\"").append(domain(c))
            .append("\",\"mode\":").append(c.mode).append(",\"outcome\":\"").append(outcome).append('"');
        if (c.proceeding >= 0) row.append(",\"proceedingMs\":").append(c.proceeding);
        if (c.alerting >= 0) row.append(",\"alertingMs\":").append(c.alerting);
        if (c.connect >= 0) row.append(",\"connectMs\":").append(c.connect);
        if (talk >= 0) row.append(",\"talkMs\":").append(talk);
        if (c.disconnect >= 0) row.append(",\"endMs\":").append(c.disconnect);
        if (c.gsmMs >= 0) row.append(",\"gsmRegisteredMs\":").append(c.gsmMs);
        if (c.pagingMs >= 0) row.append(",\"pagingToSetupMs\":").append(c.pagingMs);
        if (c.channelChanges > 0) row.append(",\"channelChangesInCall\":").append(c.channelChanges);
        if (c.lte && c.net != 0 && c.mode != 20 && c.mode != 21) lastCsfbEnd[slot] = tick;
        if (c.cause > 0) row.append(",\"cause\":").append(c.cause).append(",\"causeName\":\"").append(causeName(c.cause)).append('"');
        row.append(",\"ended\":").append(ended);
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        callReport[slot] = callText(c, ended);
        events.add(nowMs, slot, "вызов завершён: " + outcome + (talk >= 0 ? ", разговор " + sec(talk) : ""));
    }

    private static String callText(CallState c, boolean ended) {
        StringBuilder t = new StringBuilder(domain(c)).append(c.incoming ? " входящий" : " исходящий");
        if (c.pagingMs >= 0) t.append(" · вызов из сети в LTE за ").append(sec(c.pagingMs)).append(" до SETUP");
        if (c.gsmMs >= 0) t.append(" · в ").append(c.net).append("G через ").append(sec(c.gsmMs));
        if (c.alerting >= 0) t.append(" · гудки ").append(sec(c.alerting));
        if (c.connect >= 0) t.append(" · ответ ").append(sec(c.connect));
        if (c.connect >= 0 && c.disconnect >= c.connect) t.append(" · разговор ").append(sec(c.disconnect - c.connect));
        else if (c.connect >= 0) t.append(" · идёт разговор");
        if (c.channelChanges > 0) t.append(" · смен канала ").append(c.channelChanges);
        if (ended) t.append(" · ").append(c.connect >= 0 ? "завершён" : c.alerting >= 0 ? "без ответа" : "не дозвонился");
        if (c.cause > 0) t.append(" (").append(c.cause).append(' ').append(causeName(c.cause)).append(')');
        return t.toString();
    }

    private static String sec(long ms) {
        return String.format(Locale.ROOT, "%.1f с", ms / 1000.0);
    }

    /** Main CC causes of 3GPP TS 24.008 (table 10.5.123). */
    static String causeName(int c) {
        switch (c) {
            case 1: return "номер не существует";
            case 16: return "нормальное завершение";
            case 17: return "занято";
            case 18: return "нет ответа абонента";
            case 19: return "не отвечает";
            case 21: return "вызов отклонён";
            case 27: return "абонент недоступен";
            case 31: return "нормальное, без уточнения";
            case 34: return "нет свободного канала";
            case 38: return "сеть не работает";
            case 41: return "временный сбой";
            case 47: return "ресурс недоступен";
            case 102: return "истёк таймер";
            case 127: return "ошибка взаимодействия";
            default: return "код " + c;
        }
    }

    /** Short lines for the overview of one SIM: registration, GSM signal, call. */
    void overview(StringBuilder t, int slot, long nowMs) {
        Signal s = signal[slot];
        boolean reg = regMs[slot] > 0 && nowMs - regMs[slot] <= FRESH_MS * 5;
        boolean gsm = gsm(regAct[slot]);
        if (reg && gsm) {
            t.append(String.format(Locale.ROOT, "  %s %s-%s LAC %d CID %d", act(regAct[slot]), regPlmn[slot].length() >= 5 ? regPlmn[slot].substring(0, 3) : regPlmn[slot],
                regPlmn[slot].length() >= 5 ? regPlmn[slot].substring(3) : "", regLac[slot], regCid[slot]));
            String op = operator(regPlmn[slot]);
            if (op != null && !op.equals(regPlmn[slot])) t.append(" · ").append(op, 0, op.indexOf(' '));
            if (s.ms > 0 && nowMs - s.ms <= FRESH_MS && s.gsmAsu >= 0 && s.gsmAsu <= 31) {
                t.append(String.format(Locale.ROOT, " · RSSI %d дБм", -113 + 2 * s.gsmAsu));
                if (s.gsmBer >= 0 && s.gsmBer <= 7) t.append(" RxQual ").append(s.gsmBer);
                if (s.gsmTa >= 0 && s.gsmTa <= 63) t.append(" TA ").append(s.gsmTa);
            }
            t.append('\n');
        }
        CallState c = cs[slot];
        if (c != null) t.append("  Вызов: ").append(callText(c, false)).append('\n');
        else if (callReport[slot] != null) t.append("  Последний вызов: ").append(callReport[slot]).append('\n');
    }

    /** Access technology of the last registration report (−1 = none). */
    /** Registered-on-LTE reports per SIM (also when the RAT did not change since the previous report). */
    final int[] lteRegs = new int[2];

    private final boolean[] registeredLte = new boolean[2];

    long registrationUntil(int slot) { return regMs[slot] + 10000; }

    String registrationCode(int slot, RadioState.Sim m, long now) {
        String code = regPlmn[slot];
        if (!registeredLte[slot] || code == null || !code.matches("[0-9]{5,6}") || code.startsWith("000")
                || regMs[slot] <= m.identitySince || now < regMs[slot] || now - regMs[slot] > 10000
                || m.eci <= 0 || m.tac <= 0 || m.eci != regCid[slot] || m.tac != regLac[slot]) return null;
        return code.substring(0,3) + " " + code.substring(3);
    }

    private final long[] pcellKey = {-1, -1}, pcellSince = new long[2], staleCid = {-1, -1};

    /**
     * {TAC, ECI} of the registration when the modem gave it after naming this very PCell in its channel list, or null.
     * The cell report 0x5c401 comes only with a new cell or a new connection, up to minutes after the start.
     * 39 of 39 such registrations of nine captures agree with 0x5c401.
     */
    long[] pcellIdentity(int slot, int earfcn, int pci, long now) {
        if (!registeredLte[slot] || earfcn < 0 || pci < 0 || pcellKey[slot] != earfcn * 1000L + pci || regMs[slot] < pcellSince[slot]
                || now < regMs[slot] || regCid[slot] == staleCid[slot]
                || regCid[slot] <= 0 || regCid[slot] >= 0x10000000L || regLac[slot] <= 0 || regLac[slot] >= 0xffff) return null;
        return new long[]{regLac[slot], regCid[slot]};
    }

    /** Network the phone is registered in, for the same cell identity: a shared cell lists several networks. */
    String servingCode(int slot, int eci, int tac) {
        String code = regPlmn[slot];
        return !registeredLte[slot] || code == null || !code.matches("[0-9]{5,6}") || code.startsWith("000")
            || eci <= 0 || eci != regCid[slot] || tac != regLac[slot] ? null : code.substring(0, 3) + " " + code.substring(3);
    }

    long registeredLac(int slot) { return regLac[slot]; }
    long registeredCid(int slot) { return regCid[slot]; }
    String registeredPlmn(int slot) { return regPlmn[slot] == null ? "" : regPlmn[slot]; }

    /** The registration comes on a change only. Until the first one, 3G is known by the reports of the level: they name it all the time. */
    int registeredAct(int slot) {
        return regAct[slot] < 0 && umts(signal[slot].act) ? signal[slot].act : regAct[slot];
    }

    /** Call mode as in AT+ECPI: 0 CS voice (here a CSFB call), 20 IMS voice (VoLTE, checked), 21 IMS video. */
    static String callMode(int m) {
        return m == 0 ? "CS" : m == 20 ? "VoLTE" : m == 21 ? "ViLTE" : "режим " + m;
    }

    /** 0x4902: call information of another kind. Type 5 carries tag 0x134 = 1 in the CSFB call (GSM) and 4 in the
     *  VoLTE call (LTE); type 7 tag 0x13c = 1 (CSFB) or 2 (VoLTE). Written with the small tags as they are. */
    private void callInfo(byte[] r, int m, int end, int slot, long nowMs) {
        int o = m + 16;
        StringBuilder tags = new StringBuilder();
        int type = -1;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            if (t == 0x100 && l >= 4) type = s32(r, v);
            else if (l >= 1 && l <= 4) {
                int val = l == 1 ? r[v] & 255 : l == 2 ? u16(r, v) : s32(r, v);
                tags.append(tags.length() == 0 ? "" : ",").append("\"0x").append(Integer.toHexString(t)).append("\":").append(val);
            }
            o = m + ((v + l - m + 7) & ~7);
        }
        if (type < 0) return;
        decoded++;
        pending.append("{\"source\":\"%SRC%.mipc_call_info\",\"sim\":").append(slot + 1).append(",\"msg\":\"0x4902\",\"type\":").append(type)
            .append(",\"tags\":{").append(tags).append("},\"elapsedMs\":").append(nowMs).append("}\n");
    }

    static String callEvent(int e) {
        switch (e) {
            case 0: return "входящий SETUP";
            case 1: return "DISCONNECT";
            case 2: return "ALERTING (гудки)";
            case 3: return "CALL PROCEEDING";
            case 4: return "канал назначен (SYNC)";
            case 5: return "PROGRESS";
            case 6: return "CONNECT (разговор)";
            case 7: return "все вызовы завершены";
            case 0x81: return "вызов освобождён";
            case 0x82: return "исходящий вызов создан";
            case 0x84: return "событие 132 (перед CONNECT)";
            case 0x86: return "событие 134 (перед DISCONNECT)";
            case 0x85: return "вызов завершён";
            default: return "событие " + e;
        }
    }

    private final int[] modeAct = {-1, -1};
    private final long[] modeMs = new long[2];

    /** How data goes in 3G, in the words of the phone. 96 came with Android's HSPA+ and 4 with its UMTS through every change of
     *  1798175169183; 24 is two lower bits of the same field and has not been seen beside Android's word. */
    static String mode(int act) { return (act & 96) != 0 ? "H+" : (act & 24) != 0 ? "H" : "3G"; }
    String mode(int slot, long nowMs) { return modeAct[slot] < 0 || nowMs - modeMs[slot] > 10000 ? null : mode(modeAct[slot]); }

    private void dataMode(int slot, int act, long nowMs) {
        String was = mode(slot, nowMs), is = mode(act);
        modeAct[slot] = act;
        modeMs[slot] = nowMs;
        if (is.equals(was)) return;
        pending.append("{\"source\":\"%SRC%.umts_data_mode\",\"sim\":").append(slot + 1).append(",\"mode\":\"").append(is).append('"');
        if (was != null) pending.append(",\"from\":\"").append(was).append('"');
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (was != null) events.lte.dataMode(nowMs, slot, was + " → " + is);
    }

    private void signal(byte[] r, int m, int end, int slot, int msg, long nowMs) {
        int o = m + 16;
        int lteTag = msg == SIGNAL_IND ? 0x111 : 0x112;
        int rawTag = msg == SIGNAL_IND ? 0x10e : 0x10f;
        Signal s = new Signal();
        boolean any = false;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            if (t == lteTag && l >= 24) {
                s.lte = true;
                s.rsrp = s32(r, v + 4);
                s.rsrq = s32(r, v + 8);
                s.rssnr = s32(r, v + 12);
                s.cqi = s32(r, v + 16);
                s.ta = s32(r, v + 20);
                any = true;
            } else if (msg == SIGNAL_IND && t == 0x10a && l >= 12) {
                s.gsmAsu = s32(r, v);
                s.gsmBer = s32(r, v + 4);
                s.gsmTa = s32(r, v + 8);
                any = true;
            } else if (t == rawTag && l >= 36) {
                s.rssiQ = s32(r, v + 8);
                s.rsrqQ = s32(r, v + 20);
                s.rsrpQ = s32(r, v + 24);
                s.act = s32(r, v + 28);
                s.sinrQ = s32(r, v + 32);
                any = true;
            }
            o = m + ((v + l - m + 7) & ~7);
        }
        if (!any) return;
        s.ms = nowMs;
        Signal p = signal[slot];
        boolean same = p.ms == nowMs && p.lte == s.lte && p.rsrp == s.rsrp && p.rsrq == s.rsrq && p.rssnr == s.rssnr
            && p.rsrpQ == s.rsrpQ && p.rsrqQ == s.rsrqQ && p.sinrQ == s.sinrQ && p.gsmAsu == s.gsmAsu;
        signal[slot] = s;
        if (umts(s.act)) dataMode(slot, s.act, nowMs);
        if (same) return;
        decoded++;
        pending.append("{\"source\":\"%SRC%.mipc_signal\",\"sim\":").append(slot + 1)
            .append(",\"msg\":\"").append(msg == SIGNAL_IND ? "MIPC_NW_SIGNAL_IND" : "MIPC_NW_GET_SIGNAL_CNF").append('"');
        if (s.lte) pending.append(",\"rsrp\":").append(-s.rsrp).append(",\"rsrq\":").append(-s.rsrq)
            .append(",\"rssnr10\":").append(s.rssnr).append(",\"cqi\":").append(s.cqi).append(",\"ta\":").append(s.ta);
        if (s.rssiQ != Integer.MIN_VALUE) pending.append(",\"rssiQdBm\":").append(s.rssiQ).append(",\"rsrqQdB\":").append(s.rsrqQ)
            .append(",\"rsrpQdBm\":").append(s.rsrpQ).append(",\"sinrQdB\":").append(s.sinrQ).append(",\"act\":").append(s.act);
        if (s.gsmAsu >= 0 && s.gsmAsu <= 31) {
            pending.append(",\"gsmAsu\":").append(s.gsmAsu).append(",\"gsmRssiDbm\":").append(-113 + 2 * s.gsmAsu);
            if (s.gsmBer >= 0 && s.gsmBer <= 7) pending.append(",\"gsmBer\":").append(s.gsmBer);
            if (s.gsmTa >= 0 && s.gsmTa <= 255) pending.append(",\"gsmTa\":").append(s.gsmTa);
        }
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void carriers(byte[] r, int m, int end, int slot, int msg, long nowMs) {
        int o = m + 16;
        List<Carrier> v1 = new ArrayList<>(), v0 = new ArrayList<>();
        boolean empty = false;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            boolean element = (t & 0x7fff) >= 0x7fe0;
            if (msg == PCC_IND && t == 0x100 && l == 1 && r[v] == 0) empty = true;
            if (element && (l == 37 || l == 21)) {
                Carrier c = carrier(r, v, l == 37);
                if (c.dlChannel != 0 || c.dlBwKHz != 0) (l == 37 ? v1 : v0).add(c);
            }
            o = m + ((v + l - m + 7) & ~7);
        }
        List<Carrier> list = !v1.isEmpty() ? v1 : v0;
        if (list.isEmpty() && !empty) return;
        // While the cell's system information is still being read the modem reports a provisional
        // config (UL bandwidth 0, DL bandwidth from the MIB default, UL channel unknown). The row keeps
        // what the modem said; the summary keeps the full values known for the same cell.
        List<Carrier> shown = new ArrayList<>();
        for (Carrier c : list) {
            Carrier keep = c;
            if (c.ulBwKHz == 0) for (Carrier p : carriers[slot])
                if (p.dlChannel == c.dlChannel && p.pci == c.pci && p.ulBwKHz > 0) keep = p;
            shown.add(keep);
        }
        carriers[slot] = shown;
        carriersMs[slot] = nowMs;
        Carrier primary = null;
        int primaries = 0;
        for (Carrier c : list) if (c.status == 1 && (c.rat == 0x1000 || c.rat == 0x2000)) { primary = c; primaries++; }
        if (primaries == 1) {
            long cell = primary.dlChannel * 1000L + primary.pci;
            if (cell != pcellKey[slot]) {
                // The registration of the previous cell must not name the new one.
                staleCid[slot] = pcellKey[slot] < 0 ? -1 : regCid[slot];
                pcellKey[slot] = cell;
                pcellSince[slot] = nowMs;
            }
        }
        decoded++;
        pending.append("{\"source\":\"%SRC%.mipc_pcc\",\"sim\":").append(slot + 1).append(",\"msg\":\"")
            .append(msg == PCC_IND ? "MIPC_NW_PHYSICAL_CHANNEL_CONFIGS_IND" : "MIPC_NW_GET_PHYSICAL_CHANNEL_CONFIGS_CNF")
            .append("\",\"carriers\":[");
        for (int i = 0; i < list.size(); i++) {
            Carrier c = list.get(i);
            if (i > 0) pending.append(',');
            pending.append("{\"rat\":").append(c.rat).append(",\"status\":").append(c.status)
                .append(",\"dlBwKHz\":").append(c.dlBwKHz).append(",\"ulBwKHz\":").append(c.ulBwKHz)
                .append(",\"dlChannel\":").append(c.dlChannel).append(",\"ulChannel\":").append(c.ulChannel)
                .append(",\"pci\":").append(c.pci).append(",\"band\":").append(c.band).append('}');
        }
        pending.append("],\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** V1 (37 bytes): u32 rat | u8 status | u32 DL bw kHz | u32 UL bw kHz | u32 DL ch | u32 UL ch | u32 | u32 PCI | u32 band | u32.
     *  V0 (21 bytes): u32 rat | u8 status | u32 DL bw kHz | u32 DL ch | u32 | u32 PCI. */
    private static Carrier carrier(byte[] r, int v, boolean v1) {
        Carrier c = new Carrier();
        c.rat = s32(r, v);
        c.status = r[v + 4] & 255;
        c.dlBwKHz = s32(r, v + 5);
        if (v1) {
            c.ulBwKHz = s32(r, v + 9);
            c.dlChannel = s32(r, v + 13);
            c.ulChannel = s32(r, v + 17);
            c.pci = s32(r, v + 25);
            c.band = s32(r, v + 29);
        } else {
            c.ulBwKHz = -1;
            c.dlChannel = s32(r, v + 9);
            c.ulChannel = -1;
            c.pci = s32(r, v + 17);
            c.band = -1;
        }
        return c;
    }

    /** DL EARFCN and PCI of the LTE PCell last reported for this slot (fresh), or null. */
    int[] lteServing(int slot) {
        for (Carrier c : carriers[slot])
            if ((c.rat == 0x1000 || c.rat == 0x2000) && c.status == 1 && c.dlChannel > 0 && c.pci >= 0 && c.pci <= 1007) return new int[]{c.dlChannel, c.pci};
        return null;
    }

    /** Channel, scrambling code, uplink channel and band of the 3G cell, or null. */
    int[] umtsServing(int slot, long nowMs) {
        if (carriersMs[slot] <= 0 || nowMs < carriersMs[slot] || nowMs - carriersMs[slot] > 30000) return null;
        for (Carrier c : carriers[slot])
            if (umts(c.rat) && c.status == 1 && UmtsView.band(c.dlChannel) != RadioState.NONE && c.pci >= 0 && c.pci <= 511) return new int[]{c.dlChannel, c.pci, c.ulChannel, c.band};
        return null;
    }

    /** Time of the last carrier report for this slot (0 = none). */
    long carriersMs(int slot) {
        return carriersMs[slot];
    }

    /** Write decoded rows; source prefix "mtk.live" or "nsg". */
    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    static String rat(int rat) {
        switch (rat) {
            case 0x1000: return "LTE";
            case 0: return "UMTS";
            default: return "RAT" + rat;
        }
    }

    String summary(long nowMs, int dataSlot) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            Signal s = signal[slot];
            boolean sig = s.ms > 0 && nowMs - s.ms <= FRESH_MS;
            boolean cc = carriersMs[slot] > 0 && nowMs - carriersMs[slot] <= FRESH_MS * 5 && !carriers[slot].isEmpty();
            boolean reg = regMs[slot] > 0 && nowMs - regMs[slot] <= FRESH_MS * 5;
            boolean callFresh = callMs[slot] > 0 && nowMs - callMs[slot] <= FRESH_MS * 5;
            if (!sig && !cc && !reg && !callFresh) continue;
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append(":\n");
            if (reg) t.append("  Регистрация: ").append(regText[slot]).append('\n');
            if (sig && s.gsmAsu >= 0 && s.gsmAsu <= 31) t.append(String.format(Locale.ROOT, "  GSM RSSI %d дБм (ASU %d)%s%s\n", -113 + 2 * s.gsmAsu, s.gsmAsu,
                s.gsmBer >= 0 && s.gsmBer <= 7 ? "  BER " + s.gsmBer : "", s.gsmTa >= 0 && s.gsmTa <= 255 ? "  TA " + s.gsmTa : ""));
            if (callFresh) t.append("  Вызов: ").append(callText[slot]).append('\n');
            if (sig && s.lte) t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SNR %.1f  CQI %d  TA %d\n",
                -s.rsrp, -s.rsrq, s.rssnr / 10.0, s.cqi, s.ta));
            else if (sig && s.rssiQ != Integer.MIN_VALUE && s.act == 0x1000) t.append(String.format(Locale.ROOT, "  RSRP %.1f  RSRQ %.1f  RSSI %.1f\n",
                s.rsrpQ / 4.0, s.rsrqQ / 4.0, s.rssiQ / 4.0));
            if (cc) for (Carrier c : carriers[slot]) {
                t.append("  ").append(c.status == 1 ? "PCell" : c.status == 2 ? "SCell" : "CC?" + c.status).append(' ')
                    .append(rat(c.rat));
                if (c.band > 0) t.append(" B").append(c.band);
                t.append(" ch ").append(c.dlChannel).append(" PCI ").append(c.pci)
                    .append(String.format(Locale.ROOT, " %.1f МГц", c.dlBwKHz / 1000.0));
                if (c.ulBwKHz > 0 && c.ulBwKHz != c.dlBwKHz) t.append(String.format(Locale.ROOT, " (UL %.1f)", c.ulBwKHz / 1000.0));
                t.append('\n');
            }
        }
        if (t.length() == 0) return messages == 0 ? "" : "\nMIPC · модем → Android\nНет свежих данных о сигнале и несущих\n";
        return "\nMIPC · модем → Android\n" + t;
    }

    private static final byte[] TTY = "ttyCMIPC".getBytes();

    private static boolean contains(byte[] r, int from, int to, byte[] p) {
        outer:
        for (int i = from; i + p.length <= to; i++) {
            for (int j = 0; j < p.length; j++) if (r[i + j] != p[j]) continue outer;
            return true;
        }
        return false;
    }

    private static int u16(byte[] r, int o) {
        return (r[o] & 255) | (r[o + 1] & 255) << 8;
    }

    private static int s32(byte[] r, int o) {
        return u16(r, o) | u16(r, o + 2) << 16;
    }

    private static long u32(byte[] r, int o) {
        return s32(r, o) & 0xffffffffL;
    }
}
