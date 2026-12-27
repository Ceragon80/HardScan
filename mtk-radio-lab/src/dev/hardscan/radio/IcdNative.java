package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Arrays;

/**
 * ICD records that the modem writes into stream 0x00 on their own, next to the 0x15 records, once the ICD+ commands
 * (the ones NSG sends) are applied. They are not the 0xd673 messages IcdScan reads: 1.35 looked only there and wrongly
 * concluded that the modem ignores the commands.
 *   record 0x11: u32 type | length << 8, u32 flags | code << 16, u32 sum of both, u48 epoch ms, u16, body;
 *   event  0x20: the same without the sum.
 * Flags: low nibble 8, next nibble 1 = SIM1, 2 = SIM2, 0 = common. The body starts with the u8 version of the ICD document;
 * bit fields are counted after it, the lowest bit first. See docs/lte-249-native-icd.md.
 */
final class IcdNative {
    /** Records of the two access events and the serving cell go to the reader that already knows them. */
    interface Known { void icd(int code, int slot, byte[] r, int body, int n, long nowMs); }

    static final int CARRIERS = 8;
    static final int NONE = RadioState.NONE;
    /** Longest record seen is 17 KB (a filter status); measurement records stay below 4 KB. */
    private static final int MAX = 1 << 15;

    /** One second of one carrier, as published for the screen. */
    static final class Cc {
        int pci = NONE;
        /** PUSCH: last power dBm, last Pcmax, last path loss, mean RB, last MCS, layers, hopping (0 off, 1 on). */
        int pusch = NONE, pcmax = NONE, pathLoss = NONE, ulRb = NONE, ulMcs = NONE, ulMod = NONE, layers = NONE, hop = NONE, ulBlocks, ulRetx;
        /** The last PUSCH report was of bundles: each block goes in four subframes. */
        boolean bundled;
        int pucch = NONE;
        final PowerNeed need = new PowerNeed();
        final int[] ulShare = new int[4];
        long ulAt, pucchAt, mcsAt, pcmaxAt;
        /** PDSCH: mean RB, layers of the last block, mode, blocks and failures, per codeword last MCS and modulation. */
        int dlRb = NONE, dlLayers = NONE, tm = NONE, dlBlocks, dlFailed, dlGrants;
        final int[] mcs = {NONE, NONE}, mod = {NONE, NONE}, dlShare = new int[4];
        long dlAt;
        int cqi0 = NONE, cqi1 = NONE, ri = NONE;
        long cqiAt;
        /** CQI of codeword 0 by subbands of the last report on PUSCH, relative to subWide: 0, 1, 2 (2 or more), −1 (−1 or less). */
        int[] sub;
        int subWide = NONE, subSize;
        long subAt;
        /** SRS: the calculated power before the limit; the phone sends min(this, Pcmax), TS 36.213 5.1.3.1. */
        int srs = NONE;
        long srsAt;
        /** Subframes of the last second with 1, 2 and 3 symbols of PDCCH. */
        final int[] cfi = new int[3];
        long cfiAt;
        /** Mean size of a transport block of the last second, bytes; retransmissions count as they came. */
        int dlTbs = NONE;
        /** MAC of the last second, bit/s, padding included; −1 before the first record. */
        long dlRate = -1, ulRate = -1, dlRateAt, ulRateAt;
        private final int[] cfiSum = new int[3];
        private long cfiFrom;
    }

    /** What the modem itself says about the network and its own state; one per SIM. */
    static final class Radio {
        /** Feature id of 0x7625 -> its text and time. */
        final java.util.TreeMap<Integer, String> feature = new java.util.TreeMap<>();
        final java.util.HashMap<Integer, Long> featureAt = new java.util.HashMap<>();
        /** Mobility procedure of 0x7626 -> attempts, successes; counted by the modem, not by the recording. */
        final java.util.TreeMap<Integer, int[]> mobility = new java.util.TreeMap<>();
        /** T300, T301, T310, N310, T311, N311 at work in the cell timersCell (EARFCN << 10 | PCI). */
        int[] timers;
        int timersCell = -1;
        /** RF temperature, degrees Celsius. */
        int temperature = NONE;
        long temperatureAt;
        /** DRX: share of time awake over the last full window, percent. */
        int awake = NONE;
        long awakeAt;
        /** MAC settings of the access in the cell rachCell, 0x7585; null before the first one. */
        Access access;
        int cell = -1, accessCell = -1;
        /** 0x7018 of the PCell: greatest rate of the present settings, bit/s; period and offset of the measurement gap, 0 = off. */
        long maxDl, maxUl;
        int gap = NONE, gapOffset = NONE, srsPeriod = NONE;
        /** Mean delays of the last second with an access, ms: first preamble to its answer; trigger to success. */
        int answerMs = NONE, accessMs = NONE;
        long accessAt;
        /** Last handover inside LTE: how it ended (1 done, 2 failed), its time and the cause of the failure. */
        int handover, handoverMs = NONE, handoverCause;
        long handoverAt;
        private long handoverFrom;
        /** Antenna the phone transmits with, from 1, and the levels it compares, dBm. */
        int txAntenna = NONE, txMoves;
        int[] txLevels;
        long txAt;
        /** Algorithms of SRB1; header compression by EPS bearer: 0 off, 1 both ways, 2 uplink only, and its first profile. */
        int cipher = NONE, integrity = NONE;
        final java.util.TreeMap<Integer, int[]> rohc = new java.util.TreeMap<>();
        /** MAC settings of the connection, 0x7584 and 0x7586: cycle, on duration, inactivity, repeat, short cycle, its time, ms; cycle 0 = no DRX. */
        int[] drx;
        /** Greatest number of uplink HARQ transmissions; BSR timers, ms, 65535 = never; TTI bundling; TA timer, 0 = never; period of the SR, 0 = none. */
        int harqUl = NONE, bsrPeriod, bsrRetx, taTimer = NONE, srPeriod = NONE;
        boolean bundling;
        /** RLC of the bearers by number, 1 = DRB1: mode, SN down, SN up, reordering, status prohibit, poll repeat ms, repeats, priority. */
        java.util.TreeMap<Integer, int[]> bearers = new java.util.TreeMap<>();
        /** Losses of service by the modem since the start: number, whole time and the last one, ms; from when it is out, −1 in service; searches meanwhile. */
        int outages, searches;
        long outageMs, outageLast, outageFrom = -1, searchAt;
        String outage(long nowMs) {
            if (outages == 0) return null;
            long all = outageMs + (outageFrom < 0 ? 0 : Math.max(0, nowMs - outageFrom));
            return (outageFrom >= 0 ? "сейчас · " : "") + outages + " раз · " + String.format(java.util.Locale.ROOT, "%.0f с", all / 1000.) + (searches > 0 ? " · поисков " + searches : "");
        }
        /** 0x770b: LTE allowed, reason if not, events against VoLTE; 5G core allowed, reason if not; null before it. */
        int[] ability;
        /** Events of the measurement configuration, as the modem holds it. */
        Event[] events;
        /** RRC timers by RRC_TIMER: limit, time it ran when it was last stopped, ms, and how often it ran out. */
        final int[][] rrc = new int[RRC_TIMER.length][];
        /** Padding in the MAC data of the last second with traffic, percent; −1 = no traffic yet. */
        final double[] padding = {-1, -1};
        final long[] paddingAt = new long[2];
        /** Down and up, all carriers without the padding, bit/s. */
        final long[] net = {-1, -1}, netAt = new long[2];
        private final long[] rateMs = new long[2];
        /** Paging of this SIM, 0x7501: cell as earfcn<<10|pci, cycle in frames, nB code, frame within the cycle, subframe. The frame
         *  comes from the subscriber's number, so it is for the screen only. */
        int[] paging;
        /** MAC timers of random access that ran out since the start: no answer to the preamble, no Msg4, waits by order of the network; time alignment lost. */
        int noAnswer, noMsg4, backoff, unaligned;
        long noAnswerAt;
        /** Preambles in a row without an answer: now and the most. */
        int silent, silentMost;
        /** Registration in 4G and its state in detail, TS 24.301; the modem writes a change only. */
        int emm, emmSub;
        long emmAt;
        /** Losses of service since the modem was switched on, its own counter for this SIM; NONE before the first one of the record. */
        int lost = NONE;
        /** Length of T3412, s; 0 = not told. */
        int tauPeriod;
        /** The other SIM took the radio from this one: how often, for how long in all and the last time, ms, and what for. */
        int taken, takenLast;
        long takenMs;
        String takenBy;
        /** 0 DSDS, 1 DR-DSDS, 2 DSDA, 3 DR-DSDA. */
        int twoSims = NONE;
        long twoSimsAt;
        /** Cells of 2G {ARFCN, BSIC or −1, RSSI} and 3G {UARFCN, PSC, RSCP, Ec/N0} measured from LTE; levels in quarters of a dB. */
        int[][] near2g, near3g;
        /** 5G cells measured from LTE: NARFCN, PCI, RSRP, RSRQ and SINR in quarters of a dB. */
        int[][] near5g;
        long near5gAt;
        /** Receive paths of a carrier, 0x701a: RSRP, RSSI, SINR and RSRQ of Rx0 … Rx3, dB; NONE = path is off. */
        final int[][][] paths = new int[3][][];
        final long[] pathsAt = new long[3];
        /** 0x770f: UE mode, SMS, usage, voice (reads «IMS only» on a phone that goes to 2G for its calls: not shown), SIB2 offers 5G, 5G leg connected. */
        int[] service;
        /** 0x7619: report of overheating asked for and sent, LTE, then NSA. */
        int[] overheating;
        long near2gAt, near3gAt;
        /** PUCCH of the last second: subframes by format 1, 1a, 1b, 2, 2a, 2b, 3, 4, 5; the correction g(i) of its power, dB. */
        int[] pucch;
        int pucchG = NONE;
        long pucchAt;
        private final int[] pucchSum = new int[9];
        private long pucchFrom;
        /** Beginning of the frame of the PCell by the clock of the modem, 0x7004; the one of the cell before stays for the difference. */
        Frame frame, frameBefore;
        private long drxFrom, drxLast, awakeMs;
        private int drxState = NONE;
    }

    /** Names of 0x7606; T320 and the others are not shown. */
    static final String[] RRC_TIMER = {"T300", "T301", "T302", "T303", "T304", "T305", "T306", "T311"};

    /**
     * Place of the primary synchronisation signal in a half frame, in samples of 1.92 MHz (16 Ts). It is measured when the
     * serving cell changes; the cell itself is named by the next 0x7001 whose PCI mod 3 is the index of the signal.
     */
    static final class Frame {
        static final int HALF = 9600, TS = 16;
        int index, place, cell = -1;
        long at;
        /** The signal ends slot 0 in FDD and is the third symbol of subframe 1 in TDD (36.211 6.11.1.2), normal prefix. */
        int start() {
            double[] b = RadioState.lteBand(cell >> 10);
            return b == null || b[4] < 0 ? NONE : Math.floorMod(place - (b[4] == 0 ? 2204 : 832), HALF);
        }
        /** How much later this frame begins than the other one, samples; NONE when it cannot be told. */
        int after(Frame x) {
            // The clocks part by some samples in an hour.
            if (x == null || x.cell < 0 || start() == NONE || x.start() == NONE || Math.abs(at - x.at) > 600000) return NONE;
            int d = Math.floorMod(start() - x.start(), HALF);
            return d > HALF / 2 ? d - HALF : d;
        }
    }

    /** One event of 0x7616. Thresholds are in dBm or dB, hysteresis and offset in dB. */
    static final class Event {
        /** 1–6 are A1–A6, 7 and 8 are B1 and B2; rat 0 GERAN, 1 UTRA, 3 LTE, 4 NR. */
        int id, type, rat, ttt, channel;
        double hysteresis, offset;
        String first, second;
        String name() { return type < 7 ? "A" + type : "B" + (type - 6); }
        String text() {
            StringBuilder b = new StringBuilder();
            if (type == 3 || type == 6) b.append(number(offset, true)).append(" дБ");
            else b.append(first).append(second == null ? "" : " / " + second);
            if (hysteresis != 0) b.append(" · гист. ").append(number(hysteresis, false));
            return b.append(" · ").append(ttt).append(" мс").toString();
        }
        private static String number(double v, boolean sign) {
            String t = v == Math.rint(v) ? Long.toString(Math.round(v)) : String.format(java.util.Locale.ROOT, "%.1f", v);
            return sign && v > 0 ? "+" + t : t;
        }
    }

    /** 0x7585: what SIB2 or the handover command set for the random access. */
    static final class Access {
        int step, preambles, target, contention, msg3, groupA, groupB, window;
    }

    /** RLC and PDCP downlink of one second, all radio bearers together. */
    static final class Bearer {
        long at;
        /** Uplink PDCP of the same second; the waiting time is that of a packet in the PDCP buffer, ms. */
        long ulAt;
        int ulPdu, ulDropped, ulWait = NONE, ulWaitMax = NONE;
        int pdu, retx, dup, dropped, nack, umLost;
        /** Uplink RLC of one second: PDUs with repeats, repeats, missing PDUs in the reports of the cell, reports that did not come. */
        long rlcAt;
        int rlcPdu, rlcRetx, rlcNack, rlcExpired;
        int pdcp = NONE, pdcpLost, rohcFail, pdcpDup;
    }

    private static final class Sum {
        long from = -1;
        int pci = NONE, ulBlocks, ulRetx, ulRb, dlBlocks, dlFailed, dlRb, dlGrants, hop, layers = NONE;
        long dlBytes;
        final int[] ul = new int[4], dl = new int[4], mcs = {NONE, NONE}, mod = {NONE, NONE};
        int ulMod = NONE, dlLayers = NONE, tm = NONE;
        void clear(long at) {
            from = at; dlBytes = 0; ulBlocks = ulRetx = ulRb = dlBlocks = dlFailed = dlRb = dlGrants = hop = 0;
            Arrays.fill(ul, 0); Arrays.fill(dl, 0); Arrays.fill(mcs, NONE); Arrays.fill(mod, NONE);
            ulMod = dlLayers = tm = layers = NONE;
        }
    }

    private final Cc[][] cc = new Cc[2][CARRIERS];
    private final Sum[][] ulSum = new Sum[2][CARRIERS], dlSum = new Sum[2][CARRIERS];
    private final Bearer[] bearer = new Bearer[2];
    private final Radio[] radio = {new Radio(), new Radio()};
    private final int[] prefixCell = {-1, -1}, prefix = {NONE, NONE};
    private final StringBuilder pending = new StringBuilder();
    private final Known known;
    final IcdVoice voice = new IcdVoice();
    /** SIP of the calls over IMS. */
    final ImsCall ims = new ImsCall();
    { voice.ims = ims; }
    final NrNative nr = new NrNative();
    long records;

    IcdNative(Known known) { this.known = known; }

    // ---- framing ----
    private final byte[] rec = new byte[MAX];
    /** Trial mode of the developer, else null. */
    StreamCheck check;
    private int fill, need;

    void accept(int c, long nowMs) {
        if (fill == 0 && c != 0x11 && c != 0x20) return;
        rec[fill++] = (byte) c;
        if (fill <= 18 && !check()) resync(nowMs);
        else if (fill >= 17 && fill == need) { fill = 0; done(nowMs); }
    }

    /** Header test at the byte that completes each part of it. */
    private boolean check() {
        boolean sum = rec[0] == 0x11;
        int stamp = sum ? 12 : 8;
        if (fill == 4) { need = u16(1); return rec[3] == 0 && need > stamp + 8 && need < MAX; }
        if (fill == 5) return (rec[4] & 15) == 8 && (rec[4] & 255) >> 4 <= 2;
        if (fill == 8) { int f = code() >> 8; return sum ? f == 0x20 || f == 0x23 || f >= 0x70 && f <= 0x72 || f >= 0x90 && f <= 0x91 || f >= 0xf0 && f <= 0xf2
            : f == 0x22 || f >= 0x75 && f <= 0x77 || f >= 0x95 && f <= 0x96 || f >= 0xf5 && f <= 0xf7; }
        if (sum && fill == 12) return (int) u32(8) == (int) u32(0) + (int) u32(4);
        // Epoch ms of 2001 … 2033: the two highest bytes of the 48-bit clock are 0x00db … 0x01cf.
        if (fill == stamp + 6 && !(u16(stamp + 4) >= 0xdb && u16(stamp + 4) <= 0x1cf)) return false;
        return true;
    }

    /** The bytes after a false start may hold a true one; every replay is shorter than the one before. */
    private void resync(long nowMs) {
        byte[] rest = Arrays.copyOfRange(rec, 1, fill);
        fill = 0;
        for (byte b : rest) accept(b & 255, nowMs);
    }

    private int code() { return u16(6); }
    private int u16(int o) { return (rec[o] & 255) | (rec[o + 1] & 255) << 8; }
    private long u32(int o) { return (u16(o) | (long) u16(o + 2) << 16) & 0xffffffffL; }
    private int bits(int b, int off, int n) {
        int v = 0;
        for (int i = 0; i < n; i++) v |= (rec[b + (off + i >> 3)] >> (off + i & 7) & 1) << i;
        return v;
    }

    // ---- contents ----
    private void done(long nowMs) {
        int slot = ((rec[4] & 255) >> 4) - 1, stamp = rec[0] == 0x11 ? 12 : 8, body = stamp + 8, n = need - body, code = code();
        records++;
        if (check != null && n > 0 && !check.icd(code, rec[body] & 255)) return;
        if (code == 0x7704 && (rec[body] & 255) == 1 && n >= 13) { preemption(body + 1, u32(stamp) | (long) u16(stamp + 4) << 32, nowMs); return; }
        if (slot < 0 || n < (code == 0x7708 || code == 0x7602 ? 3 : 4)) return;
        long ms = u32(stamp) | (long) u16(stamp + 4) << 32;
        if (NrNative.accepts(code)) { nr.record(code, slot, rec, body, n, nowMs); return; }
        int v = rec[body] & 255, b = body + 1, end = body + n;
        switch (code) {
            case 0x7588: case 0x7006: case 0x7581: case 0x7582: case 0x7100: known.icd(code, slot, rec, body, n, nowMs); break;
            case 0x7005: if (v == 2 && n >= 16) { prefixCell[slot] = bits(b, 56, 18) << 10 | bits(b, 14, 9); prefix[slot] = bits(b, 74, 1); } break;
            case 0x7014: if (v == 2) pusch(slot, b, end, ms, nowMs); break;
            case 0x7015: if (v == 4) pcmax(slot, b, end, nowMs); break;
            case 0x7009: if (v == 1) srs(slot, b, end, nowMs); break;
            // 0x700f (PDCCH) is left out: it holds only a third to a half of the grants EM counts, so its CCE shares are wrong.
            case 0x7019: if (v == 5 && n >= 44) temperature(slot, b, nowMs); break;
            case 0x7080: if (v == 3 && n >= 16) rate(slot, body, end, 0, ms, nowMs); break;
            case 0x7081: if (v == 3 && n >= 16) rate(slot, body, end, 1, ms, nowMs); break;
            case 0x7606: if (v == 1 && n >= 8) { rrcTimer(slot, body, nowMs); known.icd(code, slot, rec, body, n, nowMs); } break;
            case 0x7106: if (v == 1 && n >= 4) near3g(slot, body, end, nowMs); break;
            case 0x7109: if (v == 2 && n >= 820) near5g(slot, b, nowMs); break;
            case 0x701a: if (v == 1 && n >= 36) paths(slot, b, nowMs); break;
            case 0x770a: if (v == 1 && n >= 154 && calls != null) {
                // Bytes 4–84 hold the number of the other side: they are never read.
                int domain = rec[b + 87] & 255, tried = rec[b + 91] & 255;
                calls.domain(slot, domain, tried, u16(b + 113));
            } break;
            case 0x770f: if (v == 1 && n >= 10) service(slot, b, nowMs); break;
            case 0x7619: if (v == 1 && n >= 5) {
                int[] o = new int[4];
                boolean ok = true;
                for (int i = 0; i < 4; i++) ok &= (o[i] = rec[b + i] & 255) < 2;
                if (ok) radio[slot].overheating = o;
            } break;
            case 0x7107: if (v == 1 && n >= 4) near2g(slot, body, end, nowMs); break;
            case 0x7708: if (v == 1 && n >= 2 && (rec[b] & 255) < 4) { radio[slot].twoSims = rec[b]; radio[slot].twoSimsAt = nowMs; } break;
            case 0x7602: if (v == 1 && (rec[b] & 255) == 3) { connecting = slot; connectingMs = ms; } break;
            case 0x7587: if (v == 1) macTimer(slot, rec[b] & 15, nowMs); break;
            case 0x7685: if (v == 1) registration(slot, rec[b] & 255, rec[b + 1] & 255, nowMs); break;
            case 0x7603: if (v == 1 && n >= 4) radio[slot].lost = u16(b + 1); break;
            case 0x7604: if ((v == 1 || v == 2) && n >= (v == 1 ? 10 : 12)) unread(slot, b, v == 1 ? 16 : 28, nowMs); break;
            case 0x7605: if (v == 1 && n >= 8) unwanted(slot, b, nowMs); break;
            case 0x7590: if (v == 1 && n >= 2 && events != null) events.add(nowMs, slot, "LTE_SR_Max", (rec[b] & 255) + " запросов без ответа"); break;
            case 0x7628: if (v == 1 && n >= 20) excluded(slot, b, nowMs); break;
            case 0x7687: if (v == 2 && n >= 8 && (rec[b] & 255) == 6 && u32(b + 3) > 0 && u32(b + 3) <= 3600L * 320 * 31) radio[slot].tauPeriod = (int) u32(b + 3); break;
            case 0x7501: if (v == 2 && n >= 12) paging(slot, b); break;
            case 0x7592: if (v == 1 && n >= 8) drx(slot, b, ms, nowMs); break;
            case 0x7625: if (v == 1) feature(slot, body, end, nowMs); break;
            case 0x7626: if (v == 1 && n >= 16) mobility(slot, b, nowMs); break;
            case 0x7012: if (v == 1) pucch(slot, b, end, nowMs); break;
            case 0x7011: if (v == 1) pucchFormats(slot, b, end, ms, nowMs); break;
            case 0x7004: if (v == 1 && n >= 8) {
                Frame f = new Frame();f.index = bits(b, 14, 2);f.place = bits(b, 40, 16);f.at = ms;
                if (f.index > 2 || f.place >= Frame.HALF) break;
                Radio x = radio[slot];
                if (x.frame != null && x.frame.cell >= 0) x.frameBefore = x.frame;
                x.frame = f;
            } break;
            case 0x7001: if (v == 4 && n >= 8) {
                Frame f = radio[slot].frame;
                if (f != null && f.cell < 0 && ms > f.at && ms - f.at < 3000 && bits(b, 9, 3) == 0 && bits(b, 0, 9) % 3 == f.index) f.cell = bits(b, 24, 17) << 10 | bits(b, 0, 9);
            } break;
            case 0x700a: if (v == 1) dci(slot, b, end, nowMs); break;
            case 0x700d: if (v == 4) pdsch(slot, b, end, ms, nowMs); break;
            case 0x7016: if (v == 1) csf(slot, b, end, nowMs); break;
            case 0x7088: if (v == 2) rlc(slot, b, end, nowMs); break;
            case 0x708d: if (v == 1) pdcp(slot, body, end, nowMs); break;
            case 0x708e: if (v == 4) pdcpUl(slot, body, end, nowMs); break;
            case 0x7621: if (v == 1 && n >= 16) timers(slot, body, nowMs); break;
            case 0x7585: if (v == 2 && n >= 12) access(slot, b, nowMs); break;
            case 0x7018: if (v == 5 && n >= 60) physical(slot, b); break;
            case 0x700e: if (v == 1) cfi(slot, b, end, nowMs); break;
            case 0x708a: if (v == 3 && n >= 12) rlcUl(slot, body, end, nowMs); break;
            case 0x7584: if (v == 2 && n >= 20) macSettings(slot, b); break;
            case 0x7586: if (v == 2 && n >= 8) ulSettings(slot, b); break;
            case 0x7580: if (v == 1 && n >= 4) radio[slot].srPeriod = rec[b] & 255; break;
            case 0x7616: if (v == 2 && n >= 4) events(slot, body, end); break;
            case 0x758e: if (v == 2 && n >= 8) bearers(slot, body, end); break;
            case 0x7700: if (v == 2 && n >= 4) inService(slot, rec[b] & 255, rec[b + 1] & 255, nowMs); break;
            case 0x7701: if (v == 2 && n >= 12 && (rec[b + 1] & 255) == 3 && radio[slot].outageFrom >= 0) {
                // The home network and its equivalents are asked for within milliseconds: one search.
                if (nowMs - radio[slot].searchAt > 500) radio[slot].searches++;
                radio[slot].searchAt = nowMs;
            } break;
            case 0x770b: if (v == 2 && n >= 36) ability(slot, b, nowMs); break;
            case 0x7082: if (v == 1 && n >= 12) delays(slot, body, nowMs); break;
            case 0x7607: if (v == 1 && n >= 24) handover(slot, b, ms, nowMs); break;
            case 0x7017: if (v == 2 && n >= 16) antenna(slot, b, body, nowMs); break;
            case 0x758c: if (v == 2 && n >= 8) security(slot, body, end, nowMs); break;
            case 0x2000: if (v == 2) ims.message(slot, rec, b, n, ms, nowMs, pending); break;
            // u8 request or response, method, timer; the third one (2, absorb) ends every transaction and tells nothing.
            case 0x2203: if (v == 1 && n >= 4 && (rec[b + 2] & 255) < 2 && (rec[b + 1] & 255) < EmVolteScan.METHODS.length && events != null)
                events.add(nowMs, slot, "IMS_SIP_Timer_Expired", EmVolteScan.METHODS[rec[b + 1] & 255] + (rec[b + 2] == 0 ? " · request" : " · transaction")); break;
            case 0x2200: case 0x2220: case 0x2222: case 0x2223: case 0x2224: case 0x2225: case 0x2226:
                voice.record(code, slot, rec, body, n, ms, nowMs, pending); break;
            default:
        }
    }

    /** Last C-RNTI of the PDSCH records by carrier, in memory only: a fifth of the PCell records names a wrong PCI
     *  and mode while the connection is the same. */
    private final int[][] lastId = new int[2][CARRIERS];

    /** The carrier with this cell on it; another cell on the same index starts anew. */
    private Cc carrier(int slot, int index, int pci) {
        Cc c = cc[slot][index];
        if (c == null || c.pci != pci) { c = cc[slot][index] = new Cc(); c.pci = pci; }
        return c;
    }
    private static Sum sum(Sum[] all, int index, int pci) {
        Sum s = all[index];
        if (s == null || s.pci != pci) { s = all[index] = new Sum(); s.pci = pci; }
        return s;
    }

    /** 0x7014 v2: PCI 9 | carrier 3 | 7 | reports 5, then reports of 20 bytes. */
    private void pusch(int slot, int b, int end, long ms, long nowMs) {
        int pci = bits(b, 0, 9), index = bits(b, 9, 3), count = bits(b, 19, 5);
        if (pci > 503 || b + 3 + 20 * count > end) return;
        Cc c = carrier(slot, index, pci);
        Sum s = sum(ulSum[slot], index, pci);
        if (s.from < 0 || ms < s.from || ms - s.from > 2000) s.clear(ms);
        for (int i = 0; i < count; i++) {
            int r = b + 3 + 20 * i, rb = bits(r, 74, 7), power = rec[r + 16], mod = bits(r, 14, 2), hop = bits(r, 46, 2);
            if (rb < 1 || rb > 100 || power < -60 || power > 33) continue;
            c.pusch = power;
            c.pathLoss = bits(r, 32, 8);
            s.ulRb += rb;
            s.ulBlocks++;
            // Shares count new blocks, as the shares from the DSP stream do.
            if (bits(r, 96, 5) > 0) s.ulRetx++; else s.ul[mod]++;
            s.ulMod = mod;
            s.layers = bits(r, 101, 1);
            if (hop == 1 || hop == 2) s.hop = 1;
            c.ulAt = nowMs;
        }
        if (ms - s.from < 1000 || s.ulBlocks == 0) return;
        c.ulRb = Math.round((float) s.ulRb / s.ulBlocks);
        c.ulBlocks = s.ulBlocks;
        c.ulRetx = s.ulRetx;
        c.bundled = bundled(c.ulBlocks, c.ulRetx, index == 0 && radio[slot].bundling);
        c.ulMod = s.ulMod;
        // 1 is what a single-antenna uplink writes (4260 of 4260 reports); 0 is not proven to be anything.
        c.layers = s.layers == 1 ? 1 : NONE;
        c.hop = s.hop;
        System.arraycopy(s.ul, 0, c.ulShare, 0, 4);
        pending.append("{\"source\":\"%SRC%.lte_icd_pusch\",\"sim\":").append(slot + 1).append(",\"cc\":").append(index).append(",\"pci\":").append(pci)
            .append(",\"dbm\":").append(c.pusch).append(",\"pathLoss\":").append(c.pathLoss).append(",\"rb\":").append(c.ulRb)
            .append(",\"blocks\":").append(c.ulBlocks).append(",\"retx\":").append(c.ulRetx).append(c.bundled ? ",\"ttiBundling\":true" : "").append(",\"hopping\":").append(c.hop)
            .append(",\"mod\":").append(Arrays.toString(c.ulShare)).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        s.clear(ms);
    }

    /** 0x7015 v4: the same head, records of 20 bytes; s16 Pcmax at bit 128, s16 f(i) at 80: it changes by the TPC of s8 @72 in 99.3 % of 21 519 blocks. */
    private void pcmax(int slot, int b, int end, long nowMs) {
        int pci = bits(b, 0, 9), count = bits(b, 19, 5);
        if (pci > 503 || count == 0 || b + 3 + 20 * count > end) return;
        int v = (short) bits(b + 3 + 20 * (count - 1), 128, 16);
        if (v < -10 || v > 33) return;
        Cc c = carrier(slot, bits(b, 9, 3), pci);
        c.pcmax = v;
        c.pcmaxAt = nowMs;
        for (int i = 0; i < count; i++) { int r = b + 3 + 20 * i; c.need.add((short) bits(r, 112, 16), (short) bits(r, 128, 16), bits(r, 22, 2) == 1 ? (short) bits(r, 80, 16) : 999, nowMs); }
    }

    /** 0x7012 v1: the same head, records of 12 bytes and 4 more for each of the M associated subframes. */
    private void pucch(int slot, int b, int end, long nowMs) {
        int pci = bits(b, 0, 9), count = bits(b, 19, 5), r = b + 3;
        if (pci > 503) return;
        for (int i = 0; i < count && r + 12 <= end; i++) {
            int power = rec[r + 8], m = rec[r + 9];
            if (m < 0 || m > 9 || power < -60 || power > 33) return;
            Cc c = carrier(slot, bits(b, 9, 3), pci);
            c.pucch = power;
            c.pucchAt = nowMs;
            r += 12 + 4 * m;
        }
    }

    /** 0x7011 v1: the same head and size of the records; what each PUCCH carried. */
    private void pucchFormats(int slot, int b, int end, long ms, long nowMs) {
        if (bits(b, 0, 9) > 503) return;
        Radio x = radio[slot];
        if (ms - x.pucchFrom >= 1000 || ms < x.pucchFrom) {
            int all = 0;
            for (int k : x.pucchSum) all += k;
            if (all > 0 && ms - x.pucchFrom < 3000) { x.pucch = x.pucchSum.clone(); x.pucchAt = nowMs; }
            Arrays.fill(x.pucchSum, 0);
            x.pucchFrom = ms;
        }
        for (int i = 0, r = b + 3; i < bits(b, 19, 5) && r + 12 <= end; i++) {
            int format = bits(r, 14, 4), m = rec[r + 9], g = (short) u16(r + 10);
            if (format > 8 || m < 0 || m > 9 || Math.abs(g) > 141) return;
            x.pucchSum[format]++;
            x.pucchG = g;
            r += 12 + 4 * m;
        }
    }

    /** 0x7009 v1: the same head, records of 16 bytes; only where SRS is on for both the UE and the cell (0 = enable). */
    private void srs(int slot, int b, int end, long nowMs) {
        int pci = bits(b, 0, 9), count = bits(b, 19, 5);
        if (pci > 503 || b + 3 + 16 * count > end) return;
        for (int i = 0; i < count; i++) {
            int r = b + 3 + 16 * i, power = (short) bits(r, 96, 16);
            if (bits(r, 14, 2) != 0 || power < -60 || power > 60) continue;
            Cc c = carrier(slot, bits(b, 9, 3), pci);
            c.srs = power;
            c.srsAt = nowMs;
        }
    }

    /** 0x7019 v5: s16 RF temperature at bit 264; 0 stands in records without a measurement. */
    private void temperature(int slot, int b, long nowMs) {
        int t = (short) bits(b, 264, 16);
        if (t < -30 || t > 120 || t == 0) return;
        Radio x = radio[slot];
        if (x.temperature != t && nowMs - x.temperatureAt >= 1000 || x.temperature == NONE) pending.append("{\"source\":\"%SRC%.rf_temperature\",\"sim\":").append(slot + 1)
            .append(",\"celsius\":").append(t).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        else if (x.temperature != t) return;
        x.temperature = t;
        x.temperatureAt = nowMs;
    }

    /** 0x7592 v1: a change of the DRX state (bit 24 valid, bit 25 active); windows of at least two seconds. */
    private void drx(int slot, int b, long ms, long nowMs) {
        if (bits(b, 24, 1) == 0) return;
        Radio x = radio[slot];
        int state = bits(b, 25, 1);
        // A silence longer than any DRX cycle (2560 ms) is a released connection, not a state.
        if (x.drxState == NONE || ms < x.drxLast || ms - x.drxLast > 5000) { x.drxFrom = ms; x.awakeMs = 0; }
        else if (x.drxState == 1) x.awakeMs += ms - x.drxLast;
        x.drxState = state;
        x.drxLast = ms;
        if (ms - x.drxFrom < 2000) return;
        x.awake = (int) Math.round(100.0 * x.awakeMs / (ms - x.drxFrom));
        x.awakeAt = nowMs;
        x.drxFrom = ms;
        x.awakeMs = 0;
    }

    /** 0x7625 v1: u8 feature, u8 length, u8, text of the modem ("4G/4x4 MIMO PCell band 38"). */
    private void feature(int slot, int body, int end, long nowMs) {
        int id = rec[body + 1] & 255, n = Math.min(rec[body + 2] & 255, end - body - 4);
        if (id > 47) return;
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < n; i++) { int c = rec[body + 4 + i]; if (c == 0) break; if (c < 32) return; t.append((char) c); }
        Radio x = radio[slot];
        synchronized (x) {
            if (!t.toString().equals(x.feature.put(id, t.toString()))) pending.append("{\"source\":\"%SRC%.lte_network_feature\",\"sim\":").append(slot + 1)
                .append(",\"feature\":").append(id).append(",\"elapsedMs\":").append(nowMs).append("}\n");
            x.featureAt.put(id, nowMs);
        }
    }

    /** For the list of events; null in tests of the records alone. */
    LteEvents events;
    CallPath calls;
    /** SIM that asked for a connection last, by the modem's clock. */
    private int connecting = -1, victim = -1;
    private long connectingMs, takenFrom;
    private String takenFor;
    /** Bits of 0x7704, "others" left out. */
    private static final String[] PROCEDURE = {null, "SMS", "MMS", "звонок", "AFR", "регистрация IMS", "подписка IMS", "регистрация C2K", "пейджинг",
        "Attach 2G/3G", "Attach 4G", "Attach 5G", "Detach 2G/3G", "Detach 4G", "Detach 5G", "RAU", "LAU", "TAU", "регистрация 5G"};

    /**
     * 0x7704 v1: u8 0 begin, 1 end; u8 C2K; two u32 of procedures, of the data SIM and of the one that interrupts it. The record
     * names no SIM: in all seven cases met, the other SIM had begun a connection (0x7602, state 3) up to 5 ms before.
     */
    private void preemption(int b, long ms, long nowMs) {
        if ((rec[b] & 255) == 0) {
            victim = -1;
            if (connecting < 0 || ms < connectingMs || ms - connectingMs > 50) return;
            victim = 1 - connecting;
            takenFrom = ms;
            long what = u32(b + 7);
            StringBuilder t = new StringBuilder();
            for (int i = 1; i < PROCEDURE.length; i++) if ((what >> i & 1) != 0) t.append(t.length() == 0 ? "" : " + ").append(PROCEDURE[i]);
            takenFor = t.length() == 0 ? "другое" : t.toString();
            if (events != null) events.add(nowMs, victim, "SIM_Preemption", "радио занимает SIM" + (connecting + 1) + ": " + takenFor);
        } else if (victim >= 0) {
            int slot = victim;
            long lasted = ms - takenFrom;
            victim = -1;
            if (lasted < 0 || lasted > 600000) return;
            Radio x = radio[slot];
            x.takenBy = takenFor; x.taken++; x.takenLast = (int) lasted; x.takenMs += lasted;
            if (events != null) events.add(nowMs, slot, "SIM_Preemption_End", "радио вернулось через " + lasted + " мс · " + x.takenBy);
            pending.append("{\"source\":\"%SRC%.sim_preemption\",\"sim\":").append(slot + 1).append(",\"by\":\"").append(x.takenBy)
                .append("\",\"ms\":").append(lasted).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        }
    }

    /** Causes of 0x7628 that say something of the cell; the others are internal or of an operator. */
    private static String excludeCause(int c) {
        switch (c) {
            case 1: return "запрещена в SIB1";
            case 4: return "ошибка чтения SIB";
            case 5: return "сбой аутентификации";
            case 6: return "SIB не принят";
            case 7: return "TAC в списке запрещённых";
            case 8: return "чужая сеть";
            case 9: return "неверный диапазон в SIB1";
            case 10: return "закрытая группа CSG";
            case 11: return "неудачный перевыбор";
            case 12: return "сбой RACH";
            case 13: return "повторные сбои переустановления";
            case 14: return "повторные сбои хэндовера";
            case 15: return "пинг-понг перенаправлений";
            case 17: return "запрещена NAS";
            default: return "причина " + c;
        }
    }
    /** 0x7604: PCI 16 @8, EARFCN 32 @24, blocks read @56 (bit 0 MIB, 1 SIB1, …). */
    private void unread(int slot, int b, int width, long nowMs) {
        int pci = bits(b, 8, 16), earfcn = bits(b, 24, 32), mask = bits(b, 56, width);
        if (pci > 503 || earfcn < 0 || earfcn > 262143) return;
        StringBuilder got = new StringBuilder();
        for (int i = 0; i < width; i++) if ((mask >> i & 1) != 0) got.append(got.length() == 0 ? "" : ", ").append(i == 0 ? "MIB" : "SIB" + (i < 27 ? i : i == 27 ? "26a" : "27"));
        if (events != null) events.add(nowMs, slot, "LTE_SIB_Read_Failure", earfcn + ", " + pci + " · прочитано: " + (got.length() == 0 ? "ничего" : got));
        pending.append("{\"source\":\"%SRC%.lte_sib_unread\",\"sim\":").append(slot + 1).append(",\"earfcn\":").append(earfcn)
            .append(",\"pci\":").append(pci).append(",\"readMask\":").append(mask).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    /** 0x7605 v1: PCI 16 @8, EARFCN 32 @24. The event is LTE_Cell_Excluded: 0x7628 has always come with it, and with the cause. */
    private void unwanted(int slot, int b, long nowMs) {
        int pci = bits(b, 8, 16), earfcn = bits(b, 24, 32);
        if (pci > 503 || earfcn < 0 || earfcn > 262143) return;
        pending.append("{\"source\":\"%SRC%.lte_cell_blacklisted\",\"sim\":").append(slot + 1).append(",\"earfcn\":").append(earfcn)
            .append(",\"pci\":").append(pci).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    private void excluded(int slot, int b, long nowMs) {
        int pci = bits(b, 8, 16), earfcn = bits(b, 24, 32), cause = bits(b, 144, 8);
        if (bits(b, 0, 8) != 0 || pci > 503 || earfcn < 0 || earfcn > 262143) return;
        if (events != null) events.add(nowMs, slot, "LTE_Cell_Excluded", earfcn + ", " + pci + " · " + excludeCause(cause));
        pending.append("{\"source\":\"%SRC%.lte_cell_excluded\",\"sim\":").append(slot + 1).append(",\"earfcn\":").append(earfcn)
            .append(",\"pci\":").append(pci).append(",\"cause\":").append(cause).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** The gap after which a preamble begins a new row. */
    private static final long ROW_MS = 10000;
    /** 0x7587 v1: timer 2 (0 time alignment, 1 window of the answer, 2 contention resolution, 3 backoff) | 2 (0 started, 1 stopped, 2 ran out). */
    private void macTimer(int slot, int t, long nowMs) {
        Radio r = radio[slot];
        if (t == 5) { r.silent = 0; return; } // The answer has come.
        if (t >> 2 != 2) return;
        switch (t & 3) {
            case 0: r.unaligned++; if (events != null) events.add(nowMs, slot, "LTE_UL_Sync_Lost", "timeAlignmentTimer"); break;
            case 1:
                if (nowMs - r.noAnswerAt > ROW_MS) r.silent = 0;
                r.noAnswer++; r.noAnswerAt = nowMs;
                r.silentMost = Math.max(r.silentMost, ++r.silent);
                // One is common, a row of them is an uplink that is not heard.
                if (events != null && (r.silent == 3 || r.silent % 10 == 0)) events.add(nowMs, slot, "LTE_RACH_No_Answer", r.silent + " подряд");
                break;
            case 2: r.noMsg4++; if (events != null) events.add(nowMs, slot, "LTE_RACH_No_Msg4", null); break;
            default: r.backoff++;
        }
    }

    private static final String[] EMM = {"", "Null", "Deregistered", "Registering", "Registered", "TAU in progress", "Service Request", "Deregistering"},
        OUT = {"", "No IMSI", "PLMN Search", "Attach Needed", "No Cell", "Attempting to Attach", "Normal Service", "Limited Service"},
        IN = {"", "Normal Service", "Update Needed", "Attempting to Update", "No Cell", "PLMN Search", "Limited Service", "IMSI Detach", "Attempting to Update MM"};
    static String emm(int state, int sub) {
        if (state < 1 || state >= EMM.length) return null;
        String[] in = state == 2 ? OUT : state == 4 ? IN : null;
        return EMM[state] + (in == null || sub < 1 || sub >= in.length ? "" : " · " + in[sub]);
    }
    /** 0x7685 v1: state, state in detail. */
    private void registration(int slot, int state, int sub, long nowMs) {
        String name = emm(state, sub);
        if (name == null) return;
        Radio r = radio[slot];
        boolean same = r.emm == state && r.emmSub == sub;
        r.emm = state; r.emmSub = sub; r.emmAt = nowMs;
        if (same) return;
        // The search for a cell goes to and fro for minutes: only what the network has to do with is an event.
        if (events != null && (state == 2 && (sub == 5 || sub == 7) || state == 4 && (sub == 3 || sub == 6 || sub == 8))) events.add(nowMs, slot, "LTE_EMM_State", name);
        pending.append("{\"source\":\"%SRC%.lte_emm_state\",\"sim\":").append(slot + 1).append(",\"state\":").append(state).append(",\"substate\":").append(sub)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void paging(int slot, int b) {
        int cycle = bits(b, 41, 4), nB = bits(b, 45, 8), pf = bits(b, 66, 10), sub = bits(b, 76, 4);
        if (cycle > 3 || nB > 7 || pf >= 32 << cycle || sub > 9) return;
        radio[slot].paging = new int[]{bits(b, 24, 17) << 10 | bits(b, 14, 9), 32 << cycle, nB, pf, sub};
    }

    /** 0x7626 v1: u8 procedure, status 0 begin, 1 success, 2 failure; u32 attempts at bit 56, successes at 88. */
    private void mobility(int slot, int b, long nowMs) {
        mobility(slot, bits(b, 0, 8), bits(b, 8, 8), bits(b, 56, 32), bits(b, 88, 32), nowMs);
    }
    /** Also from the EM frame 16672, which has the same numbers; a result named by both is written once. */
    void mobility(int slot, int id, int status, int tries, int good, long nowMs) {
        if (id > 58 || status > 2 || good < 0 || good > tries || tries > 10_000_000) return;
        Radio x = radio[slot];
        int[] was;
        synchronized (x) {
            was = x.mobility.get(id);
            x.mobility.put(id, new int[]{tries, good, status > 0 ? tries : was == null ? -1 : was[2]});
        }
        if (status > 0 && (was == null || was[2] != tries)) pending.append("{\"source\":\"%SRC%.lte_mobility\",\"sim\":").append(slot + 1).append(",\"procedure\":").append(id)
            .append(",\"success\":").append(status == 1).append(",\"attempts\":").append(tries).append(",\"successes\":").append(good)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private final long[] cellKey = {-1, -1}, cellSince = new long[2];

    /** Features named on this cell. A reconnection to the same cell keeps them; the first ones may precede the screen by a moment. */
    java.util.TreeMap<Integer, String> features(int slot, int earfcn, int pci, long nowMs) {
        java.util.TreeMap<Integer, String> out = new java.util.TreeMap<>();
        if (earfcn < 0 || pci < 0) return out;
        long key = earfcn * 1000L + pci;
        if (cellKey[slot] != key) { cellKey[slot] = key; cellSince[slot] = nowMs - 1000; }
        Radio x = radio[slot];
        synchronized (x) { for (java.util.Map.Entry<Integer, String> e : x.feature.entrySet()) if (x.featureAt.get(e.getKey()) >= cellSince[slot]) out.put(e.getKey(), e.getValue()); }
        return out;
    }
    java.util.TreeMap<Integer, int[]> mobility(int slot) { Radio x = radio[slot]; synchronized (x) { return new java.util.TreeMap<>(x.mobility); } }
    Radio radio(int slot) { return radio[slot]; }

    /** 0x700a v1: records 5 | 19, then records of 28 bytes; the first uplink grant at bit 32. The carrier has no PCI here. */
    private void dci(int slot, int b, int end, long nowMs) {
        int count = bits(b, 0, 5);
        if (b + 3 + 28 * count > end) return;
        for (int i = 0; i < count; i++) {
            int r = b + 3 + 28 * i;
            Cc c = cc[slot][bits(r, 17, 3)];
            if (c == null || bits(r, 32, 1) == 0) continue;
            c.ulMcs = bits(r, 33, 5);
            c.mcsAt = nowMs;
        }
    }

    /** 0x700d v4: 3 | PCI 9 | category 5 | TM 4 | 3 | records 5 | 27, then records of 8 bytes and 12 for each stream. */
    private void pdsch(int slot, int b, int end, long ms, long nowMs) {
        int pci = bits(b, 3, 9), tm = bits(b, 17, 4), count = bits(b, 24, 5), r = b + 7;
        if (pci > 503) return;
        for (int i = 0; i < count && r + 8 <= end; i++) {
            int index = bits(r, 14, 3), rb = bits(r, 21, 7), rnti = bits(r, 32, 3), layers = bits(r, 51, 3), streams = bits(r, 62, 2);
            int r0 = r, t = r + 8;
            r = t + 12 * streams;
            if (r > end) return;
            if (rnti > 1 || streams == 0 || streams > 2) continue;
            int id = bits(r0, 35, 16);
            Cc had = cc[slot][index];
            boolean same = had != null && had.pci != pci && id != 0 && id == lastId[slot][index];
            lastId[slot][index] = id;
            int cell = same ? had.pci : pci;
            Cc c = carrier(slot, index, cell);
            Sum s = sum(dlSum[slot], index, cell);
            if (s.from < 0 || ms < s.from || ms - s.from > 2000) s.clear(ms);
            s.dlRb += rb;
            s.dlGrants++;
            s.dlLayers = layers;
            if (!same) s.tm = tm;
            Arrays.fill(s.mcs, NONE);
            Arrays.fill(s.mod, NONE);
            for (int k = 0; k < streams; k++, t += 12) {
                int cw = bits(t, 49, 1), mod = bits(t, 68, 2);
                s.dlBlocks++;
                s.dlBytes += bits(t, 4, 16);
                if (bits(t, 0, 1) == 0) s.dlFailed++;
                if (bits(t, 65, 3) == 0) s.dl[mod]++;
                s.mcs[cw] = bits(t, 20, 5);
                s.mod[cw] = mod;
            }
            if (ms - s.from < 1000 && c.dlAt != 0 && nowMs - c.dlAt < 1000) continue;
            c.dlRb = Math.round((float) s.dlRb / s.dlGrants);
            c.dlLayers = s.dlLayers;
            if (s.tm != NONE) c.tm = s.tm;
            c.dlBlocks = s.dlBlocks;
            c.dlGrants = s.dlGrants;
            c.dlFailed = s.dlFailed;
            c.dlTbs = Math.round((float) s.dlBytes / s.dlBlocks);
            c.dlAt = nowMs;
            System.arraycopy(s.mcs, 0, c.mcs, 0, 2);
            System.arraycopy(s.mod, 0, c.mod, 0, 2);
            System.arraycopy(s.dl, 0, c.dlShare, 0, 4);
            pending.append("{\"source\":\"%SRC%.lte_icd_pdsch\",\"sim\":").append(slot + 1).append(",\"cc\":").append(index).append(",\"pci\":").append(cell)
                .append(",\"tm\":").append(c.tm).append(",\"layers\":").append(c.dlLayers).append(",\"rb\":").append(c.dlRb)
                .append(",\"blocks\":").append(c.dlBlocks).append(",\"failed\":").append(c.dlFailed).append(",\"tbs\":").append(c.dlTbs)
                .append(",\"mod\":").append(Arrays.toString(c.dlShare)).append(",\"elapsedMs\":").append(nowMs).append("}\n");
            s.clear(ms);
        }
    }

    /**
     * 0x7080 / 0x7081 v3, every second: bits of the SIM, padding, u32 carriers, then {index, bits, padding}. The sum of the
     * downlink equals the blocks of 0x7083; the value counts bits since the record before, so a late record is divided by its time.
     */
    private void rate(int slot, int body, int end, int way, long ms, long nowMs) {
        long all = u32(body + 4), padding = u32(body + 8), count = u32(body + 12);
        if (count > CARRIERS || body + 16 + 12 * count > end || padding > all) return;
        Radio x = radio[slot];
        long time = ms - x.rateMs[way];
        x.rateMs[way] = ms;
        if (time < 900 || time > 5000) time = 1000;
        x.net[way] = (all - padding) * 1000 / time; x.netAt[way] = nowMs;
        if (all > 0) { x.padding[way] = 100.0 * padding / all; x.paddingAt[way] = nowMs; }
        long[] bits = new long[CARRIERS];
        boolean[] is = new boolean[CARRIERS];
        is[0] = true; // An idle second lists no carrier at all.
        for (int i = 0; i < count; i++) {
            long index = u32(body + 16 + 12 * i);
            if (index >= CARRIERS) return;
            is[(int) index] = true;
            bits[(int) index] = u32(body + 20 + 12 * i);
        }
        for (int i = 0; i < CARRIERS; i++) {
            Cc c = cc[slot][i];
            if (c == null || !is[i]) continue;
            long v = bits[i] * 1000 / time;
            if (way == 0) { c.dlRate = v; c.dlRateAt = nowMs; } else { c.ulRate = v; c.ulRateAt = nowMs; }
        }
        if (all > 0) pending.append("{\"source\":\"%SRC%.lte_icd_mac_rate\",\"sim\":").append(slot + 1).append(",\"uplink\":").append(way == 1).append(",\"bits\":").append(all)
            .append(",\"padding\":").append(padding).append(",\"ms\":").append(time).append(",\"carriers\":").append(Arrays.toString(bits)).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** Bits of LTE alone without the padding, bit/s; −1 when the modem has not told for two and a half seconds. */
    synchronized long net(int slot, int way, long nowMs) { Radio x = radio[slot]; return x.netAt[way] > 0 && nowMs - x.netAt[way] <= 2500 ? x.net[way] : -1; }

    /** 0x7606 v1: name, state 0 started, 1 stopped, 2 ran out; u32 time left, ms. */
    private void rrcTimer(int slot, int body, long nowMs) {
        int name = rec[body + 1] & 255, state = rec[body + 2] & 255;
        long left = u32(body + 4);
        if (name >= RRC_TIMER.length || state > 2 || left > 60000) return;
        int[][] all = radio[slot].rrc;
        int[] was = all[name], t = was == null ? new int[]{NONE, NONE, 0} : was.clone();
        if (state == 0) t[0] = (int) left;
        else if (t[0] == NONE || left > t[0]) return;
        else if (state == 2) t[2]++;
        else t[1] = t[0] - (int) left;
        all[name] = t;
        if (state > 0) pending.append("{\"source\":\"%SRC%.lte_icd_rrc_timer\",\"sim\":").append(slot + 1).append(",\"timer\":\"").append(RRC_TIMER[name]).append("\",\"limitMs\":").append(t[0])
            .append(",\"ranMs\":").append(state == 2 ? t[0] : t[1]).append(",\"expired\":").append(state == 2).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x7106 v1: frequencies, then 80 bytes for each: u8 cells, u32 UARFCN at +4, cells of 12 bytes from +8. */
    private void near3g(int slot, int body, int end, long nowMs) {
        int count = Math.min(16, rec[body + 1] & 255);
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int i = 0; i < count && body + 84 + 80 * i <= end; i++) {
            int f = body + 4 + 80 * i, cells = Math.min(6, rec[f] & 255), channel = (int) u32(f + 4);
            for (int k = 0; k < cells; k++) {
                int c = f + 8 + 12 * k, level = (int) u32(c + 4), quality = (int) u32(c + 8);
                if (channel > 0 && channel <= 16383 && u16(c) < 512 && level >= -480 && level <= -60 && quality >= -120 && quality <= 0) l.add(new int[]{channel, u16(c), level, quality});
            }
        }
        l.sort((p, q) -> q[2] - p[2]);
        radio[slot].near3g = l.toArray(new int[0][]);
        radio[slot].near3gAt = nowMs;
    }
    /** 0x7109 v2: six frequencies of 136 bytes from byte 3: u32 NARFCN, u8 SCS, u8 cells, then 16 bytes for each cell from +8. */
    private void near5g(int slot, int b, long nowMs) {
        int count = rec[b + 1] & 255;
        if ((rec[b] & 255) != 1 || count < 1 || count > 6) return;
        java.util.List<int[]> all = new java.util.ArrayList<>();
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < count; i++) {
            int f = b + 3 + 136 * i, cells = rec[f + 5] & 255;
            long arfcn = u32(f);
            if (arfcn < 1 || arfcn > 3279165 || cells > 8) return;
            for (int k = 0; k < cells; k++) {
                int c = f + 8 + 16 * k, pci = u16(c), p = (int) u32(c + 4), q = (int) u32(c + 8), sinr = (int) u32(c + 12);
                if (pci > 1007 || p < -640 || p > -80 || q < -200 || q > 80) continue;
                all.add(new int[]{(int) arfcn, pci, p, q, sinr < -160 || sinr > 200 ? NONE : sinr});
                t.append(t.length() > 0 ? "," : "").append("{\"nrarfcn\":").append(arfcn).append(",\"pci\":").append(pci).append(",\"rsrpDbm\":").append(p / 4.).append(",\"rsrqDb\":").append(q / 4.).append('}');
            }
        }
        if (all.isEmpty()) return;
        Radio x = radio[slot];
        x.near5g = all.toArray(new int[0][]);
        x.near5gAt = nowMs;
        pending.append("{\"source\":\"%SRC%.nr_from_lte\",\"sim\":").append(slot + 1).append(",\"cells\":[").append(t).append("],\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x701a v1: carrier 3 | … from bit 24 four s16 of each: RSRP, RSSI, SINR, RSRQ. A path that is off says −255 or 0. */
    private final Still[][][] still = new Still[2][3][2];
    { for (Still[][] a : still) for (Still[] c : a) for (int i = 0; i < 2; i++) c[i] = new Still(); }
    private void paths(int slot, int b, long nowMs) {
        int cc = bits(b, 0, 3);
        if (cc > 2) return;
        int[][] x = new int[4][4];
        boolean any = false;
        for (int r = 0; r < 4; r++) {
            int p = (short) u16(b + 3 + 2 * r);
            boolean on = p >= -140 && p <= -30;
            any |= on;
            for (int k = 0; k < 4; k++) x[k][r] = on ? (short) u16(b + 3 + 8 * k + 2 * r) : NONE;
        }
        if (!any) return;
        // RSRQ is reported from −34 to 2.5 dB (TS 36.133 9.1.7): −42 or 7 is RSRP and RSSI of different moments.
        for (int r = 0; r < 4; r++) if (x[3][r] != NONE && (x[3][r] < -34 || x[3][r] > 3)) x[3][r] = NONE;
        // The receiver is off and the record repeats its last levels; of an idle SIM only the SINR stands.
        if (!still[slot][cc][0].live(x[0], nowMs)) { radio[slot].paths[cc] = null; return; }
        if (!still[slot][cc][1].live(x[2], nowMs)) java.util.Arrays.fill(x[2], NONE);
        radio[slot].paths[cc] = x;
        radio[slot].pathsAt[cc] = nowMs;
    }

    /** 0x770f v1: how the phone is set for voice and SMS, and what the modem holds of 5G. The cell in it is not taken. */
    /** 0x7700 v2: 0 out of service, 1 in service, 2 no change; the network of it: 1 GSM, 2 WCDMA, 4 LTE, 128 NR. */
    private void inService(int slot, int event, int rat, long nowMs) {
        Radio x = radio[slot];
        String net = rat == 1 ? "2G" : rat == 2 ? "3G" : rat == 4 ? "LTE" : rat == 128 ? "5G" : null;
        if (event > 1 || net == null || event == 0 == x.outageFrom >= 0) return;
        if (event == 0) { x.outages++; x.outageFrom = nowMs; }
        else { x.outageLast = nowMs - x.outageFrom; x.outageMs += x.outageLast; x.outageFrom = -1; }
        if (events != null) events.add(nowMs, slot, event == 0 ? "Out_Of_Service" : "In_Service", event == 0 ? "потеряна сеть " + net : net + " · без сети " + String.format(java.util.Locale.ROOT, "%.1f с", x.outageLast / 1000.));
        pending.append("{\"source\":\"%SRC%.ue_in_service\",\"sim\":").append(slot + 1).append(",\"in\":").append(event == 1).append(",\"rat\":").append(rat);
        if (event == 1) pending.append(",\"outMs\":").append(x.outageLast);
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    private void ability(int slot, int b, long nowMs) {
        long against = u32(b + 7);
        int[] o = {rec[b + 5] & 255, rec[b + 6] & 255, (int) (against & 0xffff), rec[b + 12] & 255, rec[b + 13] & 255};
        if (o[0] > 1 || o[3] > 1 || against > 0xffff || java.util.Arrays.equals(o, radio[slot].ability)) return;
        radio[slot].ability = o;
        pending.append("{\"source\":\"%SRC%.ue_ability\",\"sim\":").append(slot + 1).append(",\"s1\":").append(o[0]).append(",\"s1Reason\":").append(o[1]).append(",\"volteEvents\":").append(o[2])
            .append(",\"n1\":").append(o[3]).append(",\"n1Reason\":").append(o[4]).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    /** What stands against VoLTE; the bits of 0x770b. */
    static String volte(int events) {
        if (events == 0) return "препятствий нет";
        String[] name = {null, null, null, null, null, null, null, null, "сеть не даёт голос в IMS", "нет регистрации IMS", "отказ сети по данным", "IMS не ответила вовремя", "нет адреса IMS (PCO)", "запрет соты (SSAC)", "роуминг", "пауза APN IMS"};
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < name.length; i++) if (name[i] != null && (events >> i & 1) != 0) t.append(t.length() == 0 ? "" : ", ").append(name[i]);
        return t.length() == 0 ? "#" + events : t.toString();
    }
    /** Why the modem keeps a core network off; the rare reasons stay a number. */
    static String reason(int n) {
        switch (n) {
            case 0: return "";
            case 1: case 2: return "сеть в списке запрещённых";
            case 3: case 4: case 5: return "настройка оператора";
            case 11: case 12: return "данные выключены";
            case 13: return "роуминг не разрешён";
            case 14: return "голос важнее данных";
            case 15: case 40: return "режим SA не включён";
            case 16: return "выключено в настройках";
            case 39: return "нет поддержки";
            case 42: return "нет услуги данных";
            default: return "причина " + n;
        }
    }

    /** 0x758e v2: all the bearers of the connection after a change; an empty list comes at its end. */
    private void bearers(int slot, int body, int end) {
        long count = u32(body + 4);
        if (count > 37 || body + 8 + 28 * count > end) return;
        java.util.TreeMap<Integer, int[]> all = new java.util.TreeMap<>();
        for (int i = 0; i < count; i++) {
            int r = body + 8 + 28 * i, rb = rec[r] & 255, mode = rec[r + 1] & 255;
            if (rb < 32 && mode < 4) all.put(rb + 1, new int[]{mode, rec[r + 12] & 255, rec[r + 13] & 255, u16(r + 16), u16(r + 18), u16(r + 14), rec[r + 2] & 255, rec[r + 20] == 1 ? rec[r + 21] & 255 : NONE});
        }
        radio[slot].bearers = all;
    }

    private void service(int slot, int b, long nowMs) {
        int[] o = {rec[b] & 255, rec[b + 1] & 255, rec[b + 2] & 255, rec[b + 3] & 255, rec[b + 7] & 255, rec[b + 8] & 255};
        if (o[0] > 4 || o[1] > 1 || o[2] > 1 || o[3] > 3 || o[4] > 1 || o[5] > 1 || java.util.Arrays.equals(o, radio[slot].service)) return;
        radio[slot].service = o;
        pending.append("{\"source\":\"%SRC%.ue_service\",\"sim\":").append(slot + 1).append(",\"mode\":").append(o[0]).append(",\"sms\":").append(o[1]).append(",\"usage\":").append(o[2])
            .append(",\"voice\":").append(o[3]).append(",\"sib2Endc\":").append(o[4]).append(",\"scg\":").append(o[5]).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x7107 v1: the count may be 20 and more, but the record holds the first six; BSIC 255 = not read. */
    private void near2g(int slot, int body, int end, long nowMs) {
        int count = Math.min(6, rec[body + 1] & 255);
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int i = 0; i < count && body + 12 + 8 * i <= end; i++) {
            int c = body + 4 + 8 * i, bsic = rec[c] & 255, level = (int) u32(c + 4);
            if (u16(c + 2) < 1024 && level >= -480 && level <= -100) l.add(new int[]{u16(c + 2), bsic < 64 ? bsic : -1, level});
        }
        l.sort((p, q) -> q[2] - p[2]);
        radio[slot].near2g = l.toArray(new int[0][]);
        radio[slot].near2gAt = nowMs;
    }

    /** 0x7016 v1: records 5 | 19, then records of 32 bytes: CQI report on PUSCH. The carrier has no PCI here. */
    private void csf(int slot, int b, int end, long nowMs) {
        int count = bits(b, 0, 5);
        if (b + 3 + 32 * count > end) return;
        for (int i = 0; i < count; i++) {
            int r = b + 3 + 32 * i, mode = bits(r, 14, 3);
            Cc c = cc[slot][bits(r, 52, 3)];
            if (c == null || mode > 5) continue;
            c.ri = bits(r, 17, 2) + 1;
            c.cqi0 = bits(r, 19, 4);
            // The second codeword is reported in modes 1-2, 2-2 and 3-1, and exists from rank 2 on.
            c.cqi1 = (mode == 0 || mode == 2 || mode == 4) && c.ri > 1 ? bits(r, 23, 4) : NONE;
            c.cqiAt = nowMs;
            // Modes 3-0 and 3-1, TS 36.213 table 7.2.1-2: the offset level of each subband.
            int n = bits(r, 36, 4);
            if (mode < 3 || mode > 4 || n < 2 || n > 13) continue;
            int[] sub = new int[n];
            for (int k = 0; k < n && sub != null; k++) {
                int v = bits(r, 64 + 4 * k, 4);
                if (v > 3) sub = null; else sub[k] = v == 3 ? -1 : v;
            }
            if (sub == null) continue;
            c.sub = sub; c.subWide = c.cqi0; c.subSize = bits(r, 32, 4); c.subAt = nowMs;
        }
    }

    private Bearer second(int slot, long nowMs) {
        Bearer old = bearer[slot];
        if (old != null && nowMs - old.at < 300) return old;
        return bearer[slot] = new Bearer();
    }
    private int count(int o) { return (int) Math.min(1 << 24, u32(o)); }

    /** 0x7088 v2: u24 bearers | u32 ms, then 220 bytes per bearer; counters of this second come first. */
    private void rlc(int slot, int b, int end, long nowMs) {
        int count = bits(b, 0, 24);
        if (count > 20 || b + 7 + 220 * count > end) return;
        Bearer s = second(slot, nowMs);
        s.at = nowMs;
        s.pdu = s.retx = s.dup = s.dropped = s.nack = s.umLost = 0;
        for (int i = 0; i < count; i++) {
            int r = b + 7 + 220 * i;
            s.pdu += count(r + 16); s.retx += count(r + 48); s.dup += count(r + 56); s.dropped += count(r + 64);
            s.nack += count(r + 76) + count(r + 80); s.umLost += count(r + 84);
        }
        if (s.pdu > 0) pending.append("{\"source\":\"%SRC%.lte_icd_rlc_dl\",\"sim\":").append(slot + 1).append(",\"pdu\":").append(s.pdu).append(",\"retx\":").append(s.retx)
            .append(",\"dup\":").append(s.dup).append(",\"dropped\":").append(s.dropped).append(",\"nack\":").append(s.nack)
            .append(",\"umLost\":").append(s.umLost).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x708d v1: u32 version | u32 bearers, then 136 bytes per bearer. */
    private void pdcp(int slot, int body, int end, long nowMs) {
        long count = u32(body + 4);
        if (count > 20 || body + 8 + 136 * count > end) return;
        Bearer s = second(slot, nowMs);
        s.at = nowMs;
        s.pdcp = s.pdcpLost = s.rohcFail = s.pdcpDup = 0;
        for (int i = 0; i < count; i++) {
            int r = body + 8 + 136 * i;
            s.pdcp += count(r + 40); s.pdcpLost += count(r + 20); s.rohcFail += count(r + 12); s.pdcpDup += count(r + 52);
        }
        if (s.pdcp > 0) pending.append("{\"source\":\"%SRC%.lte_icd_pdcp_dl\",\"sim\":").append(slot + 1).append(",\"pdu\":").append(s.pdcp).append(",\"lost\":").append(s.pdcpLost)
            .append(",\"rohcFail\":").append(s.rohcFail).append(",\"dup\":").append(s.pdcpDup).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x708e v4: u32 version | u32 bearers, then 112 bytes per bearer; the counters are those of the last second. */
    private void pdcpUl(int slot, int body, int end, long nowMs) {
        long count = u32(body + 4);
        if (count > 20 || body + 8 + 112 * count > end) return;
        Bearer s = second(slot, nowMs);
        if (s.at == 0) s.at = nowMs;
        s.ulAt = nowMs;
        s.ulPdu = s.ulDropped = 0; s.ulWait = s.ulWaitMax = NONE;
        long sum = 0;
        for (int i = 0; i < count; i++) {
            int r = body + 8 + 112 * i, pdu = count(r + 28);
            s.ulPdu += pdu; s.ulDropped += count(r + 40);
            if (pdu == 0) continue;
            sum += (long) pdu * count(r + 96);
            s.ulWaitMax = Math.max(s.ulWaitMax == NONE ? 0 : s.ulWaitMax, count(r + 100));
        }
        if (s.ulPdu == 0) return;
        s.ulWait = (int) Math.min(Integer.MAX_VALUE, Math.round((double) sum / s.ulPdu));
        pending.append("{\"source\":\"%SRC%.lte_icd_pdcp_ul\",\"sim\":").append(slot + 1).append(",\"pdu\":").append(s.ulPdu).append(",\"dropped\":").append(s.ulDropped)
            .append(",\"waitMs\":").append(s.ulWait).append(",\"waitMaxMs\":").append(s.ulWaitMax).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static final int[][] TIMER = {{100, 200, 300, 400, 600, 1000, 1500, 2000}, {100, 200, 300, 400, 600, 1000, 1500, 2000},
        {0, 50, 100, 200, 500, 1000, 2000}, {1, 2, 3, 4, 6, 8, 10, 20}, {1000, 3000, 5000, 10000, 15000, 20000, 30000}, {1, 2, 3, 4, 5, 6, 8, 10}};
    /**
     * 0x7621 v1. The document numbers the values from 1, the modem sends the RRC index from 0: all six agreed with SIB2
     * of the same cell only so. T302 and T304 are left out: their 0 may be "not set" as well as the first value.
     */
    private void timers(int slot, int body, long nowMs) {
        int[] at = {8, 9, 12, 14, 13, 15}, out = new int[6];
        for (int i = 0; i < 6; i++) {
            int k = rec[body + at[i]] & 255;
            if (k >= TIMER[i].length) return;
            out[i] = TIMER[i][k];
        }
        int pci = u16(body + 2);
        long earfcn = u32(body + 4);
        if (pci > 503 || earfcn > 262143) return;
        Radio x = radio[slot];
        synchronized (x) { x.timers = out; x.timersCell = (int) earfcn << 10 | pci; }
        pending.append("{\"source\":\"%SRC%.lte_icd_timers\",\"sim\":").append(slot + 1).append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci)
            .append(",\"t300\":").append(out[0]).append(",\"t301\":").append(out[1]).append(",\"t310\":").append(out[2]).append(",\"n310\":").append(out[3])
            .append(",\"t311\":").append(out[4]).append(",\"n311\":").append(out[5]).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    /** T300, T301, T310, N310, T311, N311 of this cell, or null. */
    int[] timers(int slot, int earfcn, int pci) {
        Radio x = radio[slot];
        synchronized (x) { return earfcn >= 0 && pci >= 0 && x.timersCell == (earfcn << 10 | pci) ? x.timers : null; }
    }

    /** 0x700e v1: 19 | records 5, then SFN 10 | subframe 4 | PCI 9 | CFI 2 | carrier 3. Idle records have no carrier here and are left out. */
    private void cfi(int slot, int b, int end, long nowMs) {
        int count = bits(b, 19, 5);
        if (b + 3 + 4 * count > end) return;
        for (int i = 0; i < count; i++) {
            int r = b + 3 + 4 * i, value = bits(r, 23, 2);
            Cc c = cc[slot][bits(r, 25, 3)];
            if (c == null || value == 0 || c.pci != bits(r, 14, 9)) continue;
            if (nowMs < c.cfiFrom || nowMs - c.cfiFrom > 3000) { Arrays.fill(c.cfiSum, 0); c.cfiFrom = nowMs; }
            c.cfiSum[value - 1]++;
            if (nowMs - c.cfiFrom < 1000) continue;
            System.arraycopy(c.cfiSum, 0, c.cfi, 0, 3);
            c.cfiAt = nowMs;
            Arrays.fill(c.cfiSum, 0);
            c.cfiFrom = nowMs;
        }
    }

    /** 0x708a v3: u32 bearers at body+4, their time at +8, then 132 bytes per bearer; the bytes agree with the used grants. */
    private void rlcUl(int slot, int body, int end, long nowMs) {
        long count = u32(body + 4);
        if (count > 20 || body + 12 + 132 * count > end) return;
        Bearer s = second(slot, nowMs);
        if (s.at == 0) s.at = nowMs;
        s.rlcAt = nowMs;
        s.rlcPdu = s.rlcRetx = s.rlcNack = s.rlcExpired = 0;
        for (int i = 0; i < count; i++) {
            int r = body + 12 + 132 * i;
            s.rlcPdu += count(r + 12) + count(r + 36); s.rlcRetx += count(r + 36);
            s.rlcNack += count(r + 48) + count(r + 52); s.rlcExpired += count(r + 64);
        }
        if (s.rlcPdu > 0) pending.append("{\"source\":\"%SRC%.lte_icd_rlc_ul\",\"sim\":").append(slot + 1).append(",\"pdu\":").append(s.rlcPdu).append(",\"retx\":").append(s.rlcRetx)
            .append(",\"nack\":").append(s.rlcNack).append(",\"pollExpired\":").append(s.rlcExpired).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x7584 v2: cause 2 | TA timer 14 | … | DRX at bit 56. All of it agreed with mac-MainConfig of the RRC messages. */
    private void macSettings(int slot, int b) {
        Radio x = radio[slot];
        int cause = bits(b, 0, 2);
        if (cause > 1) { x.drx = null; x.taTimer = x.harqUl = x.srPeriod = NONE; x.events = null; return; }
        x.taTimer = bits(b, 2, 14);
        boolean on = bits(b, 56, 1) == 1, brief = on && bits(b, 57, 1) == 1;
        x.drx = on ? new int[]{bits(b, 64, 12), bits(b, 88, 11), bits(b, 99, 12), bits(b, 111, 9), brief ? bits(b, 120, 10) : 0, brief ? bits(b, 130, 14) : 0} : new int[6];
    }

    /**
     * TTI bundling (36.321 5.4.2.1) sends a block in four subframes in a row, and three of them count as repeats: 75 % without a single
     * loss. The setting of the MAC tells it; without the record a whole number of fours does.
     */
    static boolean bundled(int blocks, int retx, boolean setting) {
        return blocks >= 4 && 4L * retx >= 3L * blocks && (setting || blocks >= 100 && blocks % 4 == 0);
    }
    /** Share of the repeats the base station asked for, percent. */
    static double repeats(int blocks, int retx, boolean bundled) { return bundled ? 100.0 * (4L * retx - 3L * blocks) / blocks : 100.0 * retx / blocks; }

    /** 0x7586 v2: SR 1 | HARQ 5 | TTI bundling 1 | … | periodic BSR 16 at 24 | repeat of the BSR 16; no HARQ number is a reset. */
    private void ulSettings(int slot, int b) {
        Radio x = radio[slot];
        int harq = bits(b, 1, 5);
        x.harqUl = harq == 0 ? NONE : harq;
        x.bundling = bits(b, 6, 1) == 1;
        x.bsrPeriod = bits(b, 24, 16);
        x.bsrRetx = bits(b, 40, 16);
    }

    /** 0x7616 v2: u8 events at body+1, then 28 bytes each; the same values as in the RRC reconfiguration. */
    private void events(int slot, int body, int end) {
        int count = rec[body + 1] & 255;
        if (count > 64 || body + 4 + 28 * count > end) return;
        java.util.List<Event> l = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            int r = body + 4 + 28 * i;
            Event e = new Event();
            e.id = rec[r]; e.type = rec[r + 3]; e.rat = rec[r + 4];
            if (rec[r + 1] != 2 || e.type < 1 || e.type > 8) continue;
            e.hysteresis = rec[r + 5] / 2.0;
            e.ttt = u16(r + 6);
            e.channel = (int) u32(r + 8);
            e.first = threshold(r + 16);
            e.second = e.type == 5 || e.type == 8 ? threshold(r + 20) : null;
            e.offset = rec[r + 24] / 2.0;
            l.add(e);
        }
        radio[slot].events = l.toArray(new Event[0]);
    }
    /** Ranges of TS 36.331 6.3.5 and, for NR, TS 38.133 10.1. */
    private String threshold(int r) {
        int rat = rec[r], what = rec[r + 1], v = (short) u16(r + 2);
        double x;
        if (rat == 3) x = what == 1 ? v - 140 : (v - 40) / 2.0;
        else if (rat == 4) x = what == 1 ? v - 156 : what == 2 ? (v - 87) / 2.0 : (v - 46) / 2.0;
        else if (rat == 1) x = what == 1 ? v - 115 : (v - 49) / 2.0;
        else if (rat == 0) x = v - 110;
        else return "?";
        return Event.number(x, false) + (what == 1 || rat == 0 ? " дБм" : " дБ");
    }

    /** 0x7018 v5 of the PCell. It comes just before 0x7585 of a new cell, so it also names the cell of that one. */
    private void physical(int slot, int b) {
        int pci = bits(b, 5, 9), earfcn = bits(b, 24, 17);
        if (bits(b, 44, 3) != 0 || pci > 503) return;
        Radio x = radio[slot];
        x.cell = earfcn << 10 | pci;
        x.maxDl = u32(b + 31);
        x.maxUl = u32(b + 15);
        x.gap = rec[b + 51] == 1 ? rec[b + 52] == 0 ? 40 : rec[b + 52] == 1 ? 80 : NONE : 0;
        x.gapOffset = rec[b + 53] & 255;
        x.srsPeriod = bits(b, 280, 1) == 0 ? 0 : new int[]{2, 5, 10, 20, 40, 80, 160, 320}[bits(b, 281, 3)];
    }

    /** 0x7585 v2; all zero is a reset of the MAC, not a setting. Agreed with SIB2 of three cells and two operators. */
    private void access(int slot, int b, long nowMs) {
        Access a = new Access();
        a.step = rec[b + 1] & 255;
        a.preambles = rec[b + 2] & 255;
        a.target = rec[b + 3];
        a.contention = bits(b, 40, 7);
        a.msg3 = bits(b, 52, 4);
        a.groupA = bits(b, 56, 6);
        a.groupB = bits(b, 62, 6);
        a.window = bits(b, 74, 4);
        Radio x = radio[slot];
        if (a.preambles == 0 || a.target > -90 || a.target < -120 || x.cell < 0) return;
        Access o = x.access;
        boolean same = o != null && x.accessCell == x.cell && o.step == a.step && o.preambles == a.preambles && o.target == a.target
            && o.contention == a.contention && o.msg3 == a.msg3 && o.groupA == a.groupA && o.groupB == a.groupB && o.window == a.window;
        x.access = a;
        x.accessCell = x.cell;
        if (same) return;
        pending.append("{\"source\":\"%SRC%.lte_icd_rach_config\",\"sim\":").append(slot + 1).append(",\"earfcn\":").append(x.cell >> 10).append(",\"pci\":").append(x.cell & 1023)
            .append(",\"stepDb\":").append(a.step).append(",\"maxPreambles\":").append(a.preambles).append(",\"targetDbm\":").append(a.target)
            .append(",\"contentionSf\":").append(a.contention).append(",\"msg3Harq\":").append(a.msg3).append(",\"groupA\":").append(a.groupA)
            .append(",\"groupB\":").append(a.groupB).append(",\"windowSf\":").append(a.window).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    /** Settings of the access in this cell, or null. */
    Access access(int slot, int earfcn, int pci) {
        Radio x = radio[slot];
        return earfcn >= 0 && pci >= 0 && x.accessCell == (earfcn << 10 | pci) ? x.access : null;
    }

    /** 0x7082 v1 comes every second; zeros without an access. */
    private void delays(int slot, int body, long nowMs) {
        long answer = u32(body + 4), whole = u32(body + 8);
        if (whole == 0 || whole > 60000 || answer > whole) return;
        Radio x = radio[slot];
        x.answerMs = (int) answer;
        x.accessMs = (int) whole;
        x.accessAt = nowMs;
    }

    /** 0x7607 v1: beginning and end are two events; the time between them is the handover. */
    private void handover(int slot, int b, long ms, long nowMs) {
        Radio x = radio[slot];
        int state = rec[b + 1] & 255;
        if (state == 0) { x.handoverFrom = ms; return; }
        if (state > 2 || x.handoverFrom == 0 || ms < x.handoverFrom || ms - x.handoverFrom > 10000) return;
        x.handover = state;
        x.handoverMs = (int) (ms - x.handoverFrom);
        x.handoverCause = rec[b + 2] & 255;
        x.handoverAt = nowMs;
        x.handoverFrom = 0;
        pending.append("{\"source\":\"%SRC%.lte_icd_handover\",\"sim\":").append(slot + 1).append(",\"success\":").append(state == 1).append(",\"cause\":").append(x.handoverCause)
            .append(",\"durationMs\":").append(x.handoverMs).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x7017 v2, PCell only; 0 is not an antenna, −255 is a level that was not measured. */
    private void antenna(int slot, int b, int body, long nowMs) {
        int e = body + 4, at = bits(e, 3, 4), n = Math.min(5, bits(e, 13, 3));
        if (bits(b, 0, 1) == 0 || bits(e, 0, 3) != 0 || at < 1 || at > 12) return;
        int[] level = new int[n];
        boolean any = false;
        for (int i = 0; i < n; i++) {
            int v = (short) u16(e + 2 + 2 * i);
            level[i] = v > -140 && v <= -40 ? v : NONE; // −140 is an antenna without a measurement
            any |= level[i] != NONE;
        }
        Radio x = radio[slot];
        if (x.txAntenna != NONE && x.txAntenna != at) x.txMoves++;
        x.txAntenna = at;
        x.txAt = nowMs;
        x.txLevels = any ? level : null;
    }

    /** 0x758c v2: u32 count at body+4, then 32 bytes for each radio bearer; 33 is SRB1, below 32 are the DRBs. */
    private void security(int slot, int body, int end, long nowMs) {
        long count = u32(body + 4);
        if (count < 1 || count > 37 || body + 8 + 32 * count > end) return;
        Radio x = radio[slot];
        synchronized (x) {
            for (int i = 0; i < count; i++) {
                int r = body + 8 + 32 * i, rb = rec[r] & 255, cipher = rec[r + 4] & 255, integrity = rec[r + 5] & 255, eps = rec[r + 30] & 255, rohc = rec[r + 8] & 255;
                if (rb == 33 && cipher <= 3 && integrity <= 3) {
                    if (cipher != x.cipher || integrity != x.integrity) pending.append("{\"source\":\"%SRC%.lte_icd_security\",\"sim\":").append(slot + 1)
                        .append(",\"eea\":").append(cipher).append(",\"eia\":").append(integrity).append(",\"elapsedMs\":").append(nowMs).append("}\n");
                    // A new connection starts on SRB1 without security.
                    if (cipher == 0 && integrity == 0) x.rohc.clear();
                    x.cipher = cipher;
                    x.integrity = integrity;
                } else if (rb < 32 && eps >= 5 && eps <= 15 && rohc <= 2) x.rohc.put(eps, new int[]{rohc, rec[r + 10] > 0 ? u16(r + 12) : NONE});
            }
        }
    }
    java.util.TreeMap<Integer, int[]> rohc(int slot) { Radio x = radio[slot]; synchronized (x) { return new java.util.TreeMap<>(x.rohc); } }

    /** The carriers of a SIM as they are now; the caller checks cell and age. */
    Cc[] view(int slot) { return cc[slot].clone(); }
    Bearer bearers(int slot) { return bearer[slot]; }
    /** Downlink cyclic prefix of the cell from its synchronisation signal: 0 normal, 1 extended. */
    int prefix(int slot, int earfcn, int pci) { return earfcn >= 0 && pci >= 0 && prefixCell[slot] == (earfcn << 10 | pci) ? prefix[slot] : NONE; }

    void flush(Writer out, String prefix) throws IOException {
        nr.flush(out, prefix);
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }
}
