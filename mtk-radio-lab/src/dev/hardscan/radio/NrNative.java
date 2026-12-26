package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 5G records of stream 0x00 (codes 0x90xx, 0x95xx, 0x96xx): levels, grants, power, access, rates, the settings of the cell
 * and the coming and going of the 5G leg of an LTE anchor. Bits are counted after the version byte. Only the versions seen
 * in a recording are read; see docs/nr-nsa-280.md. RNTI values are not read at all.
 */
final class NrNative {
    static final int NONE = RadioState.NONE, CARRIERS = 4;
    /** Shown values are not older than this. */
    static final long FRESH = 5000;
    static final int[] MHZ = {5, 10, 15, 20, 25, 30, 40, 50, 60, 80, 90, 100, 70, 200, 400};
    private static final int[] SCS = {15, 30, 60, 120, 240};
    private static final String[] PERIOD = {"0.5 ms", "0.625 ms", "1 ms", "1.25 ms", "2 ms", "2.5 ms", "3 ms", "4 ms", "5 ms", "10 ms"};

    /** One component carrier; 0 is the primary one. */
    static final class Cc {
        int pci = NONE, arfcn = NONE;
        /** Average, antenna 0 and 1; dB(m). */
        final int[] rsrp = {NONE, NONE, NONE}, sinr = {NONE, NONE, NONE};
        int rsrq = NONE, rssi = NONE, beam = NONE;
        long at;
        int csiRsrp = NONE, csiSinr = NONE;
        long csiAt;
        /** Of the last second, in %: BLER, initial BLER, residual BLER, use of the PRBs; then assignments and KB/s. */
        final int[] dl = {NONE, NONE, NONE, NONE}, ul = {NONE, NONE, NONE, NONE};
        int dlGrants = NONE, ulGrants = NONE;
        long dlKb = -1, ulKb = -1, dlKb1 = -1, dlAt, ulAt;
        /** Of the DCIs of the last second: mean RB, median MCS, layers, commonest modulation (index of MOD). */
        int dlRb = NONE, ulRb = NONE, dlMcs = NONE, ulMcs = NONE, dlLayers = NONE, ulLayers = NONE, dlMod = NONE, ulMod = NONE;
        /** Share of the grants of the last full second: QPSK (with BPSK), 16QAM, 64QAM, 256QAM; null without a grant. */
        int[] dlShare, ulShare;
        long shareAt, ulShareAt, grantAt, ulGrantAt;
        int pusch = NONE, pcmax = NONE, pathLoss = NONE, target = NONE, sar = NONE, pucch = NONE, pucchFormat = NONE;
        long puschAt, pucchAt;
        PowerNeed need = new PowerNeed();
        int cqi0 = NONE, cqi1 = NONE, rank = NONE, table = NONE;
        long cqiAt, rankAt;
        private int[] dlSum = new int[4], ulSum = new int[4];
        private long from = -1;
    }

    /** Settings of the primary cell, 0x9014. */
    static final class Config {
        int pci = NONE, ssb = NONE, band = NONE, ulBand = NONE, pointA = NONE, ulPointA = NONE, scs = NONE, dlMhz = NONE, ulMhz = NONE, dlRb = NONE, ulRb = NONE,
            maxLayers = NONE, hopping = NONE, powerClass = NONE, pMax = NONE, cell = NONE, prach = NONE;
        boolean dl256, ul256;
        /** Centre of the channel as an ARFCN. */
        int dlCentre = NONE, ulCentre = NONE;
        String cp, tdd, tddSlots, tddSymbols;
        long at;
    }

    /** What the broadcast channel of a cell says, 0x900a. */
    static final class Mib {
        int pci = NONE;
        boolean scs30, barred;
        /** The four low bits of k_SSB; the fifth one is not in the record. */
        int offset;
        /**
         * Does the cell send SIB1? Without it no phone can stay on the cell by itself, only as the leg of an LTE anchor. In FR1 a k_SSB
         * above 23 says no (TS 38.213 13); with 15 kHz a real offset is under 12, with 30 kHz it goes to 23, so there 8 … 15 is not decided.
         */
        Boolean sib1() { return offset < 8 ? Boolean.TRUE : !scs30 && offset > 11 ? Boolean.FALSE : null; }
    }

    /** The last random access, 0x9006, 0x9580 … 0x9582. */
    static final class Rach {
        String event, type, result, format;
        int ssb = NONE, power = NONE, config = NONE, ta = NONE, msg3 = NONE, attempts = NONE, maxAttempts = NONE, delay = NONE, preamble = NONE, target = NONE;
        long at;
    }

    static final class View {
        /** A 5G cell serves now. */
        boolean active;
        /** It is the added leg of an LTE anchor. */
        boolean nsa;
        /** The modem has written 5G records in this session: Android's word about the leg is not needed. */
        boolean known;
        String state, cause;
        long stateAt, since;
        int added, released, failed;
        /** Times 5G was joined; a change of the anchor within GAP is the same one. Its start, −1 = before the recording, and how long the last and the longest were, ms. */
        int legs;
        long legSince = -1, legGone = -1, legLast = -1, legBest = -1;
        static final long GAP = 2000;
        void join(long now) {
            if (legGone < 0 || now - legGone > GAP || now < legGone) { legs++; legSince = now; }
            legGone = -1;
        }
        void leave(long now) {
            legGone = now;
            if (legSince < 0) return;
            legLast = now - legSince; legBest = Math.max(legBest, legLast);
        }
        final Cc[] cc = new Cc[CARRIERS];
        Config config;
        Mib mib;
        Rach rach;
        List<NrScan.Measured> neighbours = Collections.emptyList();
        long neighboursAt;
        /** bit/s: MAC, RLC, PDCP; −1 without data. */
        final long[] dl = {-1, -1, -1}, ul = {-1, -1, -1};
        long rateAt;
        int ta = NONE;
        long taAt;
        /** Way to the cell from the timing advance, metres. */
        double metres = Double.NaN;
        /** Power headroom, dB; share of the last second with the transmitter and the receiver of the serving cell on, %. */
        int phr = NONE, txTime = NONE, rxTime = NONE;
        /** MAC timers of 5G that ran out since the start, by their number in 0x9583; recoveries of a lost beam begun. */
        final int[] ranOut = new int[5];
        int beamFailures;
        /** Radio link monitoring: T310 (0 not running), indications in and out of synchronisation. */
        int t310 = NONE, inSync = NONE, outSync = NONE;
        long phrAt, timeAt, linkAt;
        /** Counted since the start: RLC up {PDUs, repeated, given up}, PDCP down {PDUs, missing}. */
        final long[] rlcUl = new long[3], pdcpDl = new long[2];
        NrDetail detail = new NrDetail();
        Cc primary() { return cc[0]; }
    }

    static final String[] MOD = {"QPSK", "16QAM", "64QAM", "256QAM"};
    private static final String[] STATE = {"NULL", "IDLE (любая сота)", "IDLE", "CONNECTING", "CONNECTED", "RELEASING", "MOBILITY OUT", "MOBILITY IN", "INACTIVE",
        "EN-DC", "EN-DC SCG SUSPENDED", "NR-DC", "NR-DC SCG SUSPENDED"};
    private static final String[] EVENT = {null, "UL data", "PDCCH order", "CCCH", "Beam failure", "SI request", "SCG modify", "Abort"};
    private static final String[] REASON = {"Connection request", "SCG modification", "UL data arrival", "PDCCH order", "Beam failure recovery", "SI request"};
    private static final String[] RESULT = {"Success", "Failed at RAR", "CR timer expired", "CR failed", "Aborted"};
    private static final String[] FORMAT = {"0", "1", "2", "3", "A1", "A2", "A3", "B1", "B2", "B3", "B4", "C0", "C2"};

    private static final class State {
        final View v = new View();
        /** NARFCN * 1024 + PCI -> level and its time. */
        final java.util.LinkedHashMap<Long, NrScan.Measured> near = new java.util.LinkedHashMap<>();
        final java.util.HashMap<Long, Long> nearAt = new java.util.HashMap<>();
        long servedAt, loggedAt;
        boolean gone = true;
    }
    private final State[] sims = {new State(), new State()};
    private final StringBuilder pending = new StringBuilder();
    private RadioEvents events;

    void events(RadioEvents e) { events = e; }

    static boolean accepts(int code) { int f = code >> 8; return f == 0x90 || f == 0x91 || f == 0x95 || f == 0x96; }

    // ---- bits ----
    private byte[] r;
    private int b;
    long u(int off, int n) {
        long v = 0;
        for (int i = 0; i < n; ) {
            int at = off + i, take = Math.min(8 - (at & 7), n - i);
            v |= (long) ((r[b + (at >> 3)] & 255) >> (at & 7) & (1 << take) - 1) << i;
            i += take;
        }
        return v;
    }
    int n(int off, int n) { return (int) u(off, n); }
    int s(int off, int n) { long v = u(off, n); return (int) (v >> n - 1 != 0 ? v - (1L << n) : v); }

    /** body: the version byte; n: bytes with it. */
    synchronized void record(int code, int slot, byte[] rec, int body, int n, long nowMs) {
        r = rec; b = body + 1;
        int v = rec[body] & 255, bits = (n - 1) * 8;
        State s = sims[slot];
        // The settings of the link and the timers come before the first measurement of the new leg.
        if (NrDetail.reads(code) && (!s.gone || NrDetail.early(code))) s.v.detail.read(code, v, bits, this, slot, events, nowMs);
        switch (code) {
            case 0x9001: if (v == 5 && bits >= 88) serving(s, slot, bits, nowMs); break;
            case 0x9002: if (v == 3 && bits >= 56) near(s, bits, nowMs); break;
            case 0x9023: if (v == 4 && bits >= 24) csi(s, bits, nowMs); break;
            case 0x9015: if (v == 6 && bits >= 24) quality(s, bits, nowMs); break;
            case 0x9007: if (v == 10 && bits >= 232) downlink(s, nowMs); break;
            case 0x9003: if (v == 10 && bits >= 200) uplink(s, nowMs); break;
            case 0x9028: if (v == 3 && bits >= 184) grants(s, nowMs); break;
            case 0x9009: if (v == 9 && bits >= 24) shares(s, bits, nowMs); break;
            case 0x9011: if (v == 9 && bits >= 24) pusch(s, bits, nowMs); break;
            case 0x900e: if (v == 9 && bits >= 24) pucch(s, bits, nowMs); break;
            case 0x9014: if (v == 24 && bits >= 2464) config(s, nowMs); break;
            case 0x900a: if (v == 3 && bits >= 120) broadcast(s, slot, bits, nowMs); break;
            case 0x9006: if (v == 11 && bits >= 376) access(s, nowMs); break;
            case 0x9580: if (v == 3 && bits >= 144) { Rach a = rach(s, nowMs); a.type = name(REASON, n(21, 3)) + (n(24, 1) == 1 ? " · contention" : ""); a.target = s(120, 16); a.maxAttempts = n(136, 8); } break;
            case 0x9581: if (v == 2 && bits >= 136) finished(s, slot, nowMs); break;
            case 0x9082: if (v == 2 && bits >= 88) { long d = u(56, 32); if (d < 60000) rach(s, nowMs).delay = (int) d; } break;
            // The timing advance in force, in Ts = 1/30.72 MHz. The commands of 0x9584 are steps to it, not the value.
            case 0x9506: if (v == 3 && bits >= 56 && !s.gone && n(0, 2) == 0) advance(s, u(24, 32), nowMs); break;
            // Cell group 1 | timer 3 (0 time alignment, 1 window of the answer, 2 contention resolution, 3 backoff, 4 beam failure recovery) | 2 (0 started, 2 ran out).
            case 0x9583: if (v == 2 && bits >= 24) timer(s, slot, n(1, 3), n(4, 2), nowMs); break;
            case 0x9500: if (v == 2 && bits >= 32 && !s.gone && n(24, 2) == 0) { s.v.phr = s(0, 8); s.v.phrAt = nowMs; } break;
            case 0x9502: if (v == 2 && bits >= 29 && !s.gone) { s.v.t310 = n(14, 2); s.v.inSync = n(16, 4); s.v.outSync = n(24, 5); s.v.linkAt = nowMs; } break;
            case 0x9512: if (v == 1 && bits >= 120 && !s.gone && n(1, 4) == 0) {
                long tx = u(24, 32), rx = u(56, 32);
                if (tx <= 1000000 && rx <= 1000000) { s.v.txTime = (int) Math.round(tx / 1e4); s.v.rxTime = (int) Math.round(rx / 1e4); s.v.timeAt = nowMs; }
            } break;
            // The bytes of 0x90ac (RLC down) are not those of the data: 1.2 KB where 87 KB came. NrDetail takes its packets.
            case 0x90ae: if (v == 3 && bits >= 56 && count(s.v.rlcUl, u(24, 32), 120, bits, 1216, 96, 288)) s.v.rlcUl[2] += u(0, 24); break;
            case 0x90d6: if (v == 1) count(s.v.pdcpDl, n(0, 8), 56, bits, 1280, 320, 192); break;
            // The dictionary puts the PDCP rates 24 bits lower; there the values are nonsense, here they agree with RLC.
            case 0x9080: if (v == 4 && bits >= 184) rate(s.v.dl, 0, u(56, 40), s, nowMs); break;
            case 0x90aa: if (v == 2 && bits >= 120) rate(s.v.dl, 1, u(56, 40), s, nowMs); break;
            case 0x90d4: if (v == 3 && bits >= 120) rate(s.v.dl, 2, u(56, 40), s, nowMs); break;
            case 0x9081: if (v == 3 && bits >= 88) rate(s.v.ul, 0, u(24, 32), s, nowMs); break;
            case 0x90ab: if (v == 1 && bits >= 56) rate(s.v.ul, 1, u(24, 32), s, nowMs); break;
            case 0x90d5: if (v == 2 && bits >= 56) rate(s.v.ul, 2, u(24, 32), s, nowMs); break;
            case 0x9602: if (v == 5 && bits >= 16) state(s, slot, n(0, 8), n(8, 8), nowMs); break;
            case 0x9601: if (v == 5 && bits >= 376) cell(s, nowMs); break;
            case 0x9610: if (v == 2 && bits >= 184) leg(s, slot, nowMs); break;
            default:
        }
    }

    private static String name(String[] of, int i) { return i < of.length ? of[i] : null; }

    /** The carrier the record is about; another cell on it starts anew. Null for an index that is not kept. */
    private static Cc carrier(State s, int index, int pci) {
        if (index >= CARRIERS || pci > 1007) return null;
        Cc c = s.v.cc[index];
        if (c == null || pci >= 0 && c.pci != NONE && c.pci != pci) c = s.v.cc[index] = new Cc();
        if (pci >= 0) c.pci = pci;
        return c;
    }
    /** For the records without a cell in them. */
    private static Cc carrier(State s, int index) { return carrier(s, index, -1); }

    /** 0x9001: PCI 10 | group | carrier 4 | SCS 3 | SCG | … NARFCN 22 | band 9 | beams 5, then 32 bytes for each beam. */
    private void serving(State s, int slot, int bits, long now) {
        int pci = n(0, 10), arfcn = n(24, 22), count = n(56, 5);
        if (pci > 1007 || arfcn == 0 || count == 0 || 88 + 256 * count > bits || n(11, 4) >= CARRIERS) return;
        int o = 88;
        for (int i = 0; i < count; i++) if (n(88 + 256 * i + 40, 1) == 1) { o = 88 + 256 * i; break; }
        int rsrp = s(o + 64, 16), rsrq = s(o + 128, 8), sinr = s(o + 224, 8);
        if (rsrp < -160 || rsrp > -20 || rsrq < -50 || rsrq > 25 || sinr < -30 || sinr > 50) return;
        Cc c = carrier(s, n(11, 4), pci);
        c.arfcn = arfcn;
        c.rsrp[0] = rsrp; c.rsrq = rsrq; c.sinr[0] = sinr; c.beam = n(o + 32, 8);
        for (int k = 0; k < 2; k++) {
            int p = s(o + 80 + 16 * k, 16), q = s(o + 232 + 8 * k, 8);
            c.rsrp[k + 1] = p < -160 || p > -20 ? NONE : p;
            c.sinr[k + 1] = q < -30 || q > 50 ? NONE : q;
        }
        int rssi = s(o + 160, 16);
        c.rssi = rssi < -130 || rssi > 0 ? NONE : rssi;
        c.at = now;
        View v = s.v;
        v.known = true;
        if (n(11, 4) != 0) return;
        v.nsa = n(18, 1) == 1;
        s.servedAt = now;
        if (s.gone) { s.gone = false; v.since = now; }
        if (now - s.loggedAt < 1000 && now >= s.loggedAt) return;
        s.loggedAt = now;
        pending.append("{\"source\":\"%SRC%.nr_cell\",\"sim\":").append(slot + 1).append(",\"nsa\":").append(v.nsa).append(",\"arfcn\":").append(arfcn).append(",\"pci\":").append(pci)
            .append(",\"band\":").append(n(46, 9)).append(",\"rsrp\":").append(rsrp).append(",\"rsrq\":").append(rsrq).append(",\"sinr\":").append(sinr);
        put("csiRsrp", c.csiRsrp, c.csiAt, now); put("csiSinr", c.csiSinr, c.csiAt, now); put("cqi", c.cqi0, c.cqiAt, now); put("rank", c.rank, c.rankAt, now);
        put("pusch", c.pusch, c.puschAt, now); put("pucch", c.pucch, c.pucchAt, now); put("pathLoss", c.pathLoss, c.puschAt, now);
        put("blerDl", c.dl[0], c.dlAt, now); put("blerUl", c.ul[0], c.ulAt, now); put("rbDl", c.dlRb, c.grantAt, now); put("rbUl", c.ulRb, c.ulGrantAt, now);
        put("mcsDl", c.dlMcs, c.grantAt, now); put("mcsUl", c.ulMcs, c.ulGrantAt, now); put("layersDl", c.dlLayers, c.grantAt, now);
        if (now - v.rateAt <= FRESH) pending.append(",\"macDl\":").append(v.dl[0]).append(",\"macUl\":").append(v.ul[0]);
        put("ta", v.ta, now, now); put("phr", v.phr, v.phrAt, now); put("txTime", v.txTime, v.timeAt, now); put("rxTime", v.rxTime, v.timeAt, now);
        put("t310", v.t310, v.linkAt, now); put("outSync", v.outSync, v.linkAt, now);
        pending.append(v.detail.copy(now).json());
        if (v.rlcUl[1] + v.pdcpDl[1] > 0) pending.append(",\"rlcRetxUl\":").append(v.rlcUl[1]).append(",\"pdcpLost\":").append(v.pdcpDl[1]);
        pending.append(",\"elapsedMs\":").append(now).append("}\n");
    }
    private void put(String key, int value, long at, long now) { if (value != NONE && now - at <= FRESH) pending.append(",\"").append(key).append("\":").append(value); }

    /** 0x9002: NARFCN 22 | … cells 5, then 28 bytes for each cell from bit 88. */
    private void near(State s, int bits, long now) {
        int arfcn = n(0, 22);
        for (int i = 0, o = 56; i < n(34, 5) && o + 32 <= bits; i++) {
            int cells = n(o, 5);
            o += 32;
            for (int k = 0; k < cells && o + 224 <= bits; k++, o += 224) {
                NrScan.Measured m = new NrScan.Measured();
                m.arfcn = arfcn; m.pci = n(o, 10); m.beam = n(o + 10, 8);
                m.rsrp = s(o + 32, 16); m.rsrq = s(o + 96, 8); m.sinr = s(o + 192, 8);
                if (arfcn == 0 || m.pci > 1007 || m.rsrp < -160 || m.rsrp > -20) continue;
                long key = arfcn * 1024L + m.pci;
                s.near.put(key, m); s.nearAt.put(key, now);
                s.v.neighboursAt = now;
            }
        }
        while (s.near.size() > 32) { Long first = s.near.keySet().iterator().next(); s.near.remove(first); s.nearAt.remove(first); }
    }

    private void csi(State s, int bits, long now) {
        int count = n(10, 5), o = 24 + 192 * (count - 1);
        if (count == 0 || o + 192 > bits) return;
        int sinr = s(o + 64, 16), rsrp = s(o + 144, 16);
        Cc c = carrier(s, n(16, 4), n(0, 10));
        if (c == null || rsrp < -160 || rsrp > -20 || sinr < -30 || sinr > 60) return;
        c.csiRsrp = rsrp; c.csiSinr = sinr; c.csiAt = now;
    }

    private void quality(State s, int bits, long now) {
        for (int i = 0, o = 24; i < n(0, 5) && o + 288 <= bits; i++, o += 288) {
            Cc c = carrier(s, n(o + 87, 4));
            if (c == null) continue;
            if (n(o + 27, 1) == 1) {
                c.cqi0 = n(o + 28, 4); c.cqi1 = n(o + 32, 1) == 1 ? n(o + 33, 4) : NONE; c.cqiAt = now;
                c.table = n(o + 109, 1) == 1 ? n(o + 110, 2) : NONE;
            }
            if (n(o + 37, 1) == 1 && n(o + 38, 8) < 8) { c.rank = n(o + 38, 8) + 1; c.rankAt = now; }
        }
    }

    private void downlink(State s, long now) {
        Cc c = carrier(s, n(45, 4));
        if (c == null || n(17, 7) > 100) return;
        // The fourth is the use of the PRBs by the dictionary; under load it read 40 to 124 at random, so grants() counts it.
        // Without a block there are no errors to count: the zero there is not a good reception.
        boolean none = n(216, 16) == 0;
        for (int i = 0; i < 3; i++) { int x = n(17 + 7 * i, 7); c.dl[i] = none || x > 100 ? NONE : x; }
        c.dlKb = u(56, 32); c.dlKb1 = u(88, 32); c.dlGrants = n(216, 16); c.dlAt = now;
    }
    private void uplink(State s, long now) {
        Cc c = carrier(s, n(14, 3));
        if (c == null || n(17, 7) > 100) return;
        boolean none = n(184, 16) == 0;
        for (int i = 0; i < 3; i++) { int x = n(17 + 7 * i, 7); c.ul[i] = none || x > 100 ? NONE : x; }
        c.ulKb = u(56, 32); c.ulGrants = n(184, 16); c.ulAt = now;
    }

    /** Share of the resource blocks of a second given to the phone, %. Slots are told for TDD only; in FDD every slot counts. */
    private static int use(int grants, int rb, int slots, Config g, boolean up) {
        int all = g == null ? NONE : up ? g.ulRb : g.dlRb;
        if (all == NONE || all <= 0 || slots == 0 && (g.tdd != null || g.scs == NONE)) return NONE;
        if (slots == 0) slots = 1000 * g.scs / 15;
        return (int) Math.min(100, Math.round(100. * grants * rb / slots / all));
    }

    /** 0x9028: DCIs of the last second of the cell; the frequency in it is empty, so the carrier is found by its PCI. */
    private void grants(State s, long now) {
        int pci = n(152, 10);
        Cc c = null;
        for (Cc x : s.v.cc) if (x != null && x.pci == pci) { c = x; break; }
        if (c == null) return;
        int ul = n(24, 13) + n(37, 13), dl = n(56, 13) + n(69, 13);
        c.dlGrants = dl; c.ulGrants = ul; c.grantAt = c.ulGrantAt = now;
        Config g = s.v.config != null && s.v.config.pci == pci ? s.v.config : null;
        c.dl[3] = use(dl, n(129, 9), n(216, 13), g, false); c.ul[3] = use(ul, n(120, 9), n(202, 13), g, true);
        c.dlRb = c.dlMcs = c.dlLayers = c.dlMod = c.ulRb = c.ulMcs = c.ulLayers = c.ulMod = NONE;
        if (dl > 0) { c.dlRb = n(129, 9); c.dlMcs = n(104, 5); c.dlLayers = n(111, 2) + 1; c.dlMod = n(97, 2); }
        if (ul > 0) { c.ulRb = n(120, 9); c.ulMcs = n(99, 5); c.ulLayers = n(109, 2) + 1; c.ulMod = Math.min(3, Math.max(0, n(94, 3) - 1)); }
    }

    /** 0x9009: every grant; 28 bytes each: the uplink one from bit 32, the downlink one from bit 128. */
    private void shares(State s, int bits, long now) {
        Cc c = carrier(s, n(10, 3), n(0, 10));
        if (c == null) return;
        if (c.from < 0 || now < c.from || now - c.from > 3000) { c.from = now; Arrays.fill(c.dlSum, 0); Arrays.fill(c.ulSum, 0); }
        else if (now - c.from >= 1000) {
            if (total(c.dlSum) > 0) { c.dlShare = c.dlSum; c.shareAt = now; }
            if (total(c.ulSum) > 0) { c.ulShare = c.ulSum; c.ulShareAt = now; }
            c.dlSum = new int[4]; c.ulSum = new int[4]; c.from = now;
        }
        for (int i = 0, o = 24; i < n(13, 5) && o + 224 <= bits; i++, o += 224) {
            if (n(o + 32, 1) == 1) c.ulSum[Math.min(3, Math.max(0, n(o + 32 + 37, 3) - 1))]++;
            if (n(o + 128, 1) == 1) c.dlSum[n(o + 128 + 40, 2)]++;
        }
    }
    static int total(int[] a) { int n = 0; if (a != null) for (int x : a) n += x; return n; }

    /** The field "transmitted power" is always 0; the configured power is the limited one: min(target, Pcmax). */
    private void pusch(State s, int bits, long now) {
        int count = n(19, 5), o = 24 + 192 * (count - 1);
        if (count == 0 || o + 192 > bits) return;
        int power = s(o + 112, 8), max = s(o + 96, 8);
        Cc c = carrier(s, n(11, 4), n(0, 10));
        if (c == null || power < -60 || power > 33) return;
        c.pusch = power; c.pcmax = max < -10 || max > 33 ? NONE : max; c.target = s(o + 104, 8); c.pathLoss = n(o + 48, 8); c.puschAt = now;
        int back = n(o + 32, 8); c.sar = back < 40 ? back : NONE;
        for (int i = 0; i < count; i++) c.need.add(s(24 + 192 * i + 104, 8), s(24 + 192 * i + 96, 8), now);
    }
    private void pucch(State s, int bits, long now) {
        int count = n(19, 5), o = 24 + 160 * (count - 1);
        if (count == 0 || o + 144 > bits) return;
        int power = s(o + 64, 8);
        Cc c = carrier(s, n(11, 4), n(0, 10));
        if (c == null || power < -60 || power > 33) return;
        c.pucch = power; c.pucchFormat = n(o + 17, 4); c.pucchAt = now;
    }

    private void broadcast(State s, int slot, int bits, long now) {
        for (int i = 0, o = 56; i < n(19, 5) && o + 64 <= bits; i++, o += 64) {
            // The offset has another meaning in FR2, where the index of the SSB may pass 7.
            if (n(o + 10, 1) != 1 || n(o, 10) > 1007 || n(o + 22, 6) > 7) continue;
            Mib m = new Mib();
            m.pci = n(o, 10); m.scs30 = n(o + 28, 1) == 1; m.offset = n(o + 32, 4); m.barred = n(o + 45, 1) == 0;
            Mib old = s.v.mib; s.v.mib = m;
            if (old != null && old.pci == m.pci && old.offset == m.offset && old.barred == m.barred) continue;
            pending.append("{\"source\":\"%SRC%.nr_mib\",\"sim\":").append(slot + 1).append(",\"pci\":").append(m.pci).append(",\"barred\":").append(m.barred)
                .append(",\"scsCommon\":").append(m.scs30 ? 30 : 15).append(",\"ssbOffset\":").append(m.offset).append(",\"sib1\":").append(m.sib1())
                .append(",\"elapsedMs\":").append(now).append("}\n");
        }
    }

    private void config(State s, long now) {
        Config c = new Config();
        c.pci = n(5, 10); c.ssb = n(24, 22); c.band = n(46, 9);
        if (c.pci > 1007 || c.ssb == 0) return;
        c.ulPointA = n(2331, 22); c.pointA = n(216, 22); c.ulBand = n(238, 9); c.cp = n(247, 1) == 1 ? "Extended" : "Normal";
        c.prach = n(248, 8);
        int hop = n(376, 2);
        c.hopping = hop > 2 ? NONE : hop;
        c.ul256 = n(380, 1) == 1; c.dl256 = n(955, 1) == 1;
        c.maxLayers = n(956, 3) + 1;
        c.ulMhz = width(n(1817, 4)); c.dlMhz = width(n(1821, 4));
        c.ulRb = n(1848 + 12, 9); c.dlRb = n(1944 + 12, 9);
        int scs = n(1944 + 21, 3);
        c.scs = scs < SCS.length ? SCS[scs] : NONE;
        int pc = n(2328, 3);
        c.powerClass = pc == 0 || pc > 4 ? NONE : pc;
        if (n(2360, 1) == 1) c.pMax = s(2361, 8);
        c.ulCentre = centre(u(2392, 32)); c.dlCentre = centre(u(2424, 32));
        c.cell = n(2456, 8);
        if (n(56, 1) == 1) {
            String[] slots = new String[2], symbols = new String[2], period = new String[2];
            for (int i = 0; i < 2; i++) {
                int o = 56 + 64 * i;
                if (n(o, 1) == 0) continue;
                period[i] = name(PERIOD, n(o + 1, 4)); slots[i] = n(o + 5, 9) + " / " + n(o + 14, 9); symbols[i] = n(o + 23, 4) + " / " + n(o + 27, 4);
            }
            c.tdd = two(period); c.tddSlots = two(slots); c.tddSymbols = two(symbols);
        }
        c.at = now;
        s.v.config = c;
    }
    private static String two(String[] a) { return a[0] == null ? null : a[1] == null ? a[0] : a[0] + " · " + a[1]; }
    private static int width(int i) { return i < MHZ.length ? MHZ[i] : NONE; }
    /** The centre comes in steps of 5 kHz, that is as an ARFCN below 3 GHz; above it is not checked, so nothing is told. */
    private static int centre(long v) { return v > 0 && v < 600000 ? (int) v : NONE; }

    private static Rach rach(State s, long now) {
        // The four records of one access come together; a new access starts anew.
        if (s.v.rach == null || now - s.v.rach.at > 2000 || now < s.v.rach.at) s.v.rach = new Rach();
        s.v.rach.at = now;
        return s.v.rach;
    }
    private void access(State s, long now) {
        Rach a = rach(s, now);
        a.event = name(EVENT, n(17, 3));
        if (n(56, 1) == 1) { a.ssb = n(24, 6); a.format = name(FORMAT, n(90, 4)); a.config = n(98, 9); a.power = s(120, 8); }
        if (n(184, 1) == 1) a.ta = n(233, 12);
        if (n(280, 1) == 1) a.msg3 = s(352, 8);
    }
    private void finished(State s, int slot, long now) {
        Rach a = rach(s, now);
        a.attempts = n(1, 8); a.result = name(RESULT, n(9, 3)); a.preamble = n(15, 6);
        if (n(9, 3) == 0) a.ta = n(56, 11);
        pending.append("{\"source\":\"%SRC%.nr_rach\",\"sim\":").append(slot + 1).append(",\"pci\":").append(n(120, 16)).append(",\"attempts\":").append(a.attempts)
            .append(",\"result\":\"").append(a.result).append("\",\"ta\":").append(n(56, 11)).append(",\"elapsedMs\":").append(now).append("}\n");
        if (events != null && n(9, 3) != 0) events.lte.add(now, slot, "NR Random Access Failure", String.valueOf(a.result));
    }

    /** Both SIMs write their rates, also the one without 5G. */
    private void advance(State s, long ts, long now) {
        if (ts > 1 << 20) return;
        // One step is 16 Ts at 15 kHz and half of it with each doubling of the spacing (TS 38.213 4.2).
        int scs = s.v.config == null || s.v.config.scs == NONE ? 15 : s.v.config.scs;
        s.v.ta = (int) Math.round(ts * scs / 240.); s.v.metres = ts / 30.72e6 * 299792458 / 2; s.v.taAt = now;
    }
    /** Adds the counters at these offsets of every bearer; a record of another size is not touched. */
    private boolean count(long[] to, long bearers, int from, int bits, int size, int... at) {
        if (bearers < 1 || bearers > 75 || from + bearers * size > bits) return false;
        for (int b = 0; b < bearers; b++) for (int i = 0; i < at.length; i++) to[i] += u(from + b * size + at[i], 32);
        return true;
    }
    private static void rate(long[] of, int layer, long value, State s, long now) {
        if (now - s.servedAt > FRESH || s.gone) return;
        of[layer] = value;
        s.v.rateAt = now;
    }

    private void state(State s, int slot, int state, int cause, long now) {
        s.v.state = name(STATE, state); s.v.cause = cause(cause); s.v.stateAt = now;
        if (cause == 39 || cause == 40 || state == 0) drop(s);
        pending.append("{\"source\":\"%SRC%.nr_state\",\"sim\":").append(slot + 1).append(",\"state\":").append(state).append(",\"cause\":").append(cause)
            .append(",\"elapsedMs\":").append(now).append("}\n");
    }
    private static String cause(int c) {
        switch (c) {
            case 9: return "Camped"; case 12: return "MT access"; case 13: return "MO signalling"; case 14: return "MO data"; case 15: return "MO voice call";
            case 25: return "Release: random access"; case 26: return "Release: RLC retransmissions"; case 29: return "Release: reject"; case 33: return "Connected";
            case 34: return "Re-established"; case 38: return "SCG added"; case 39: return "SCG released"; case 40: return "SCG failure"; case 44: return "Release by network";
            default: return "#" + c;
        }
    }
    /** The cell is gone: its levels must not stay on the screen as if they were of now. */
    private static void drop(State s) {
        s.gone = true;
        s.v.detail.drop();
        Arrays.fill(s.v.cc, null);
        s.v.config = null;
        s.near.clear(); s.nearAt.clear();
        Arrays.fill(s.v.dl, -1); Arrays.fill(s.v.ul, -1);
        s.v.ta = s.v.phr = s.v.txTime = s.v.rxTime = s.v.t310 = s.v.inSync = s.v.outSync = NONE; s.v.metres = Double.NaN;
    }

    private void cell(State s, long now) {
        if (n(8, 8) != 1) return;
        Cc c = carrier(s, 0, n(344, 16));
        long arfcn = u(248, 32);
        if (c != null && arfcn > 0 && arfcn <= 3279165) c.arfcn = (int) arfcn;
    }

    /** 0x9610: the anchor adds, changes or removes the 5G leg; the outcome comes as a second record. */
    private void leg(State s, int slot, long now) {
        int type = n(8, 8), status = n(16, 8);
        s.v.known = true;
        if (status != 1 && status != 2) return;
        boolean out = (type & 3) == 2;
        String cell = u(out ? 56 : 120, 32) + "/" + (out ? n(56 + 48, 16) : n(120 + 48, 16));
        String what = out ? "SCG Release" : (type & 1) != 0 ? "SCG Addition" : "SCG Change";
        if (status == 2) {
            s.v.failed++;
            int why = n(24, 8);
            cell += why == 2 ? " · неверная конфигурация" : why == 3 ? " · T304" : why == 4 ? " · доступ" : "";
        } else if (out) {
            s.v.released++; s.v.leave(now);
            if (s.v.legSince >= 0) cell += " · работала " + time(s.v.legLast);
        } else if ((type & 1) != 0) { s.v.added++; s.v.join(now); }
        pending.append("{\"source\":\"%SRC%.nr_scg\",\"sim\":").append(slot + 1).append(",\"type\":").append(type).append(",\"status\":").append(status)
            .append(",\"cause\":").append(n(24, 8)).append(",\"cell\":\"").append(cell.split(" ")[0]).append("\",\"elapsedMs\":").append(now).append("}\n");
        if (events != null) events.lte.add(now, slot, "NR " + what + (status == 2 ? " Failure" : " Success"), cell);
    }

    static String time(long ms) { return ms < 60000 ? Math.round(ms / 1000.) + " с" : ms / 60000 + " мин " + ms / 1000 % 60 + " с"; }

    private void timer(State s, int slot, int timer, int status, long now) {
        if (timer > 4) return;
        if (timer == 4 && status == 0) { s.v.beamFailures++; if (events != null) events.lte.add(now, slot, "NR Beam Failure", ""); }
        if (status == 2) {
            s.v.ranOut[timer]++;
            if (events != null && timer < 3) events.lte.add(now, slot, "NR " + new String[]{"UL Sync Lost", "RACH No Answer", "RACH No Msg4"}[timer], "");
        }
    }

    /** A copy for the screen: values that went stale are left out. */
    synchronized View view(int slot, long now) {
        State s = sims[slot];
        View o = s.v, v = new View();
        v.known = o.known; v.nsa = o.nsa; v.state = o.state; v.cause = o.cause; v.stateAt = o.stateAt; v.since = o.since;
        v.added = o.added; v.released = o.released; v.failed = o.failed; v.rach = o.rach;
        v.legs = o.legs; v.legSince = o.legSince; v.legGone = o.legGone; v.legLast = o.legLast; v.legBest = o.legBest;
        v.beamFailures = o.beamFailures; System.arraycopy(o.ranOut, 0, v.ranOut, 0, v.ranOut.length);
        v.active = !s.gone && now - s.servedAt <= FRESH;
        System.arraycopy(o.rlcUl, 0, v.rlcUl, 0, 3); System.arraycopy(o.pdcpDl, 0, v.pdcpDl, 0, 2);
        v.detail = o.detail.copy(now);
        if (!v.active) return v;
        v.metres = o.metres;
        if (now - o.phrAt <= FRESH) v.phr = o.phr;
        if (now - o.timeAt <= FRESH) { v.txTime = o.txTime; v.rxTime = o.rxTime; }
        if (now - o.linkAt <= FRESH) { v.t310 = o.t310; v.inSync = o.inSync; v.outSync = o.outSync; }
        v.mib = o.mib != null && o.cc[0] != null && o.mib.pci == o.cc[0].pci ? o.mib : null;
        v.config = o.config != null && o.cc[0] != null && o.config.pci == o.cc[0].pci ? o.config : null;
        for (int i = 0; i < CARRIERS; i++) if (o.cc[i] != null && (i == 0 || now - o.cc[i].at <= FRESH)) v.cc[i] = copy(o.cc[i], now);
        v.neighbours = new ArrayList<>();
        for (java.util.Map.Entry<Long, NrScan.Measured> e : s.near.entrySet())
            if (now - s.nearAt.get(e.getKey()) <= FRESH && !(o.cc[0] != null && e.getValue().pci == o.cc[0].pci && e.getValue().arfcn == o.cc[0].arfcn)) v.neighbours.add(e.getValue());
        v.neighbours.sort((x, y) -> Double.compare(y.rsrp, x.rsrp));
        if (now - o.rateAt <= FRESH) for (int i = 0; i < 3; i++) { v.dl[i] = o.dl[i]; v.ul[i] = o.ul[i]; }
        v.rateAt = o.rateAt; v.ta = o.ta; v.taAt = o.taAt;
        return v;
    }
    private static Cc copy(Cc a, long now) {
        Cc c = new Cc();
        c.pci = a.pci; c.arfcn = a.arfcn;
        if (now - a.at <= FRESH) { for (int i = 0; i < 3; i++) { c.rsrp[i] = a.rsrp[i]; c.sinr[i] = a.sinr[i]; } c.rsrq = a.rsrq; c.rssi = a.rssi; c.beam = a.beam; c.at = a.at; }
        if (now - a.csiAt <= FRESH) { c.csiRsrp = a.csiRsrp; c.csiSinr = a.csiSinr; c.csiAt = a.csiAt; }
        if (now - a.dlAt <= FRESH) { System.arraycopy(a.dl, 0, c.dl, 0, 4); c.dlKb = a.dlKb; c.dlKb1 = a.dlKb1; c.dlAt = a.dlAt; c.dlGrants = a.dlGrants; }
        if (now - a.ulAt <= FRESH) { System.arraycopy(a.ul, 0, c.ul, 0, 4); c.ulKb = a.ulKb; c.ulAt = a.ulAt; c.ulGrants = a.ulGrants; }
        if (now - a.grantAt <= FRESH) {
            c.dlGrants = a.dlGrants; c.ulGrants = a.ulGrants; c.dlRb = a.dlRb; c.ulRb = a.ulRb; c.dlMcs = a.dlMcs; c.ulMcs = a.ulMcs;
            c.dlLayers = a.dlLayers; c.ulLayers = a.ulLayers; c.dlMod = a.dlMod; c.ulMod = a.ulMod; c.grantAt = c.ulGrantAt = a.grantAt;
        }
        if (now - a.shareAt <= FRESH) { c.dlShare = a.dlShare; c.shareAt = a.shareAt; }
        if (now - a.ulShareAt <= FRESH) { c.ulShare = a.ulShare; c.ulShareAt = a.ulShareAt; }
        if (now - a.puschAt <= FRESH) { c.pusch = a.pusch; c.pcmax = a.pcmax; c.pathLoss = a.pathLoss; c.target = a.target; c.sar = a.sar; c.puschAt = a.puschAt; }
        if (a.need.fresh(now)) c.need = a.need;
        if (now - a.pucchAt <= FRESH) { c.pucch = a.pucch; c.pucchFormat = a.pucchFormat; c.pucchAt = a.pucchAt; }
        if (now - a.cqiAt <= FRESH) { c.cqi0 = a.cqi0; c.cqi1 = a.cqi1; c.table = a.table; c.cqiAt = a.cqiAt; }
        if (now - a.rankAt <= 2 * FRESH) { c.rank = a.rank; c.rankAt = a.rankAt; }
        return c;
    }
    /** Share of one modulation in %, NaN without grants. */
    static double share(int[] a, int i) { int n = total(a); return n == 0 ? Double.NaN : 100.0 * a[i] / n; }

    synchronized void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }
}
