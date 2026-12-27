package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Air (OTA) messages carried by the stock emdlogger filter inside protocol-stack trace records (stream 0, record type 1).
 * A trace argument of type "byte array" starts with the marker 8f 9a 9a 8d, then u16 4, u32 message type, u16 length and
 * the message bytes. Found 10.12.2026 by searching the TAC and cell identity of SIB1 at any bit offset
 * (recordings 1796848503242 and 1796850050382); NSG on the same phone reads the same emdlogger stream.
 *
 * Message types (u32) seen, with the trace module (pairs: SIM1 module, SIM2 = SIM1 module + 1):
 *   0x2bc MIB, 0x2bd BCCH-DL-SCH, 0x2be DL-CCCH, 0x2bf DL-DCCH, 0x2c0 PCCH?, 0x2c1 UL-CCCH, 0x2c2 UL-DCCH,
 *   0x2c4 UE capability container (ERRC 0x2d6..0x2df); 0x321 NAS EPS (EMM 0x14f/0x150);
 *   0x1f4 GSM SACCH L3, 0x1f5 GSM BCCH (pseudo length), 0x1f7 GSM CCCH (and 2-byte RACH), 0xc8/0xc9 GPRS RLC/MAC DL/UL
 *   (RR 0x111/0x112); 0x191..0x194 GSM MM and GMM (0x161/0x162); 0x1a2 GSM SM (0x133/0x134).
 * Only broadcast messages (MIB, BCCH, GSM BCCH) are logged as hex: the others may carry subscriber identities.
 */
final class OtaScan {
    private static final int MARK = 0x8d9a9a8f;
    private static final int KEEP = 16, SIGNALS = 60;
    private final StringBuilder pending = new StringBuilder();
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private long firstMs = -1;
    /** The SIM on the dedicated 2G channel when proven, else -1: RR of both SIMs uses the address of the first one there. */
    int gsmSlot = -1;
    GsmIdleScan gsmIdle;
    final UmtsRrc umts = new UmtsRrc();
    final SignalFlow flow = new SignalFlow();
    /** Clock of the modem before the message, −1 without it. */
    long tick = -1;
    CallPath calls;
    private String flowExtra;
    private void flow(int slot, String net, String name, String cause, long nowMs) {
        double ms = tick >= 0 ? tick / IcdScan.TICKS_PER_MS : nowMs;
        flow.message(slot, net, name, ms, cause, nowMs);
        // The answer to the wish to leave LTE comes in another layer.
        if (net.equals("4G") && (name.equals("RRC Connection Release") || name.equals("Mobility From EUTRA Command"))) flow.message(slot, "EPS", "CS Fallback", ms, null, nowMs);
        if (calls != null && slot >= 0 && slot < 2) calls.message(slot, net, name, flowExtra, ms, nowMs);
    }
    @SuppressWarnings("unchecked")
    private final ArrayDeque<LteSignal>[] expertGsmSignal = new ArrayDeque[]{new ArrayDeque<>(), new ArrayDeque<>()};
    @SuppressWarnings("unchecked")
    private final ArrayDeque<LteSignal>[] expertLteSignal = new ArrayDeque[]{new ArrayDeque<>(), new ArrayDeque<>()};
    private final java.text.SimpleDateFormat expertClock = new java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    private final int[][] expertRachConfig = new int[2][];
    private final boolean[] expertRachHandover = new boolean[2];
    private final int[] expertRachEarfcn = {-1,-1}, expertRachPci = {-1,-1};
    private final long[] expertRachAt = new long[2];
    /** Offline analysis only (-Dota.debug): hex of every message. Never set in the app. */
    private static final boolean DEBUG = System.getProperty("ota.debug") != null;
    long messages, duplicates;
    private final int[] seenHash = new int[8], seenLen = new int[8];
    private final long[] seenMs = new long[8];
    private int seenNext;
    /** SIB1 of the last cell per SIM, for the overview. */
    final Sib1[] broadcast = new Sib1[2];
    private final String[] sib1 = new String[2];
    /** SIB2–SIB7 texts of the SIM's last cell (cleared when the cell changes), and what LTE→2G reselection needs. */
    private final String[][] sibs = new String[2][6];
    private final String[] sibCell = new String[2];
    /** Last RRC Connection Release per SIM, for LTE→2G transitions (redirect versus reselection). */
    final LteRrc.Release[] lastRelease = new LteRrc.Release[2];
    /** Measurement configuration per SIM, kept across reconfigurations, cleared on release. */
    final LteMeas[] meas = {new LteMeas(), new LteMeas()};
    final MoveCheck move = new MoveCheck();
    final String[] lastReport = new String[2];
    private static final int HISTORY = 80;
    @SuppressWarnings("unchecked")
    private final ArrayDeque<String>[] reportHistory = new ArrayDeque[]{new ArrayDeque<String>(), new ArrayDeque<String>()},
        rrcHistory = new ArrayDeque[]{new ArrayDeque<String>(), new ArrayDeque<String>()};
    private final long[] requestMs = {-1, -1};
    private String rrcLine;

    private static void addLimited(ArrayDeque<String> q, String s, int max) {
        q.addLast(s);
        while (q.size() > max) q.removeFirst();
    }

    private static final String[] EST_CAUSE = {"emergency", "highPriorityAccess", "mt-Access", "mo-Signalling", "mo-Data", "delayTolerantAccess", "mo-VoiceCall", "spare"};
    private static final String[] REEST_CAUSE = {"reconfigurationFailure", "handoverFailure", "otherFailure", "spare"};

    /** RRC establishment procedure fields (36.331 UL-CCCH / DL-CCCH), and the line for the RRC page; identities are skipped. */
    private String rrcProcedure(int type, String name, byte[] r, int d, int n, int slot, long nowMs) {
        rrcLine = null;
        try {
            Bits b = new Bits(r, d, n);
            if (type == 0x2c1 && name.equals("RRC Connection Request")) {
                b.skip(3);
                b.skip(1 + 40);                         // ue-Identity (S-TMSI or random value)
                String c = EST_CAUSE[b.read(3)];
                requestMs[slot] = nowMs;
                rrcLine = c;
                return ",\"establishmentCause\":\"" + c + "\"";
            }
            if (type == 0x2c1 && name.equals("RRC Connection Reestablishment Request")) {
                b.skip(3);
                b.skip(16);                             // C-RNTI
                int pci = b.read(9);
                b.skip(16);
                String c = REEST_CAUSE[b.read(2)];
                requestMs[slot] = nowMs;
                rrcLine = c;
                return ",\"reestablishmentCause\":\"" + c + "\",\"sourcePci\":" + pci;
            }
            if (type == 0x2be && name.equals("RRC Connection Reject")) {
                b.skip(1 + 2 + 1 + 2 + 1);
                int wait = b.read(4) + 1;
                rrcLine = "ожидание " + wait + " с";
                return ",\"waitTimeS\":" + wait;
            }
            if (type == 0x2be && (name.equals("RRC Connection Setup") || name.equals("RRC Connection Reestablishment"))) {
                rrcLine = "";
                if (requestMs[slot] >= 0 && nowMs - requestMs[slot] < 5000) { long dt = nowMs - requestMs[slot]; requestMs[slot] = -1; rrcLine = "через " + dt + " мс после запроса"; return ",\"sinceRequestMs\":" + dt; }
                return "";
            }
            if (type == 0x2bf && name.equals("RRC Connection Release")) rrcLine = "";
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
        return null;
    }
    long reports;
    final long[] lastReleaseMs = new long[2];
    /**
     * One received UEInformationResponse part: R9 rach-Report (last successful access) or R11 connEstFailReport (failed
     * establishment). A report is not a separate attempt, and none of them is the current MAC procedure.
     */
    static final class RachUe {
        final int preambles, failureAgeS;
        final boolean contention, maxTxPower;
        final long at;
        final String clock;
        RachUe(int preambles, boolean contention, boolean maxTxPower, int failureAgeS, long at, String clock) {
            this.preambles=preambles;this.contention=contention;this.maxTxPower=maxTxPower;
            this.failureAgeS=failureAgeS;this.at=at;this.clock=clock;
        }
    }
    static final int RACH_R9=0, RACH_R11=1, RACH_KEEP=8;
    /** [R9/R11][slot], newest first. Per SIM and not per cell: the UE reports about an earlier access. */
    @SuppressWarnings("unchecked")
    private final ArrayDeque<RachUe>[][] rachUe=new ArrayDeque[][]{
        {new ArrayDeque<>(),new ArrayDeque<>()},{new ArrayDeque<>(),new ArrayDeque<>()}};
    private void keepRach(int kind,int slot,RachUe v) {
        synchronized(recent) {
            rachUe[kind][slot].addFirst(v);
            while(rachUe[kind][slot].size()>RACH_KEEP) rachUe[kind][slot].removeLast();
        }
    }
    java.util.List<RachUe> expertRachReports(int kind,int slot,long now,long since) {
        java.util.List<RachUe> out=new java.util.ArrayList<>();
        synchronized(recent) { for(RachUe v:rachUe[kind][slot]) if(v.at>=since&&now>=v.at) out.add(v); }
        return out;
    }
    RachUe expertRachUe(int slot,long now,long since) {
        java.util.List<RachUe> all=expertRachReports(RACH_R9,slot,now,since);
        return all.isEmpty()?null:all.get(0);
    }

    /** Last UE Information Response (RACH / RLF / connection-failure report) per SIM, for the RACH/RRC page. */
    final String[] lastUeInfo = new String[2];
    /** Short text of the last RLF / connection-failure report per SIM (for the summary page). */
    private final String[] lastFailure = new String[2];

    String lastFailure(int slot) { synchronized (recent) { return lastFailure[slot]; } }
    private final RadioEvents events;
    OtaScan(RadioEvents events) { this.events = events; nr.events(events); }
    /** Messages of 5G. */
    final NrScan nr = new NrScan();
    NrCheck nrCheck;
    /** Per SIM and cell "EARFCN/PCI": what LTE→2G reselection needs, kept for the whole session. */
    static final class CellSi implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        int qRxLevMin = Integer.MIN_VALUE, prio = -1, threshLow = -1, pMax = Integer.MIN_VALUE;
        int rsPower = Integer.MIN_VALUE, p0Pusch = Integer.MIN_VALUE; double alpha = -1;
        /** 1 + index of P-A (LteMeas.P_A) as the station last set it; 0 unknown, also in caches older than 3.36. */
        int pa;
        /** As in LteSib.Result; 0 in caches older than 3.26. */
        int ulRb;
        String geran;
        /** RACH part of SIB2 (LteSib.Result.rachConfig) and when it was read; null in caches older than 2.12. */
        int[] rach;
        long rachWallMs;
        /** Fields of SIB2…SIB7 and SIB1, see CellParams; null in caches older than 3.07. */
        String[] config;

        /** These readings over earlier ones of the same cell: a SIB1 alone must not erase the stored SIB2/SIB3. */
        CellSi over(CellSi old) {
            if (old == null || old == this) return this;
            CellSi c = new CellSi();
            c.qRxLevMin = qRxLevMin != Integer.MIN_VALUE ? qRxLevMin : old.qRxLevMin;
            c.pMax = pMax != Integer.MIN_VALUE ? pMax : old.pMax;
            CellSi p = prio >= 0 ? this : old, s = rsPower != Integer.MIN_VALUE ? this : old, a = rach != null ? this : old;
            c.prio = p.prio; c.threshLow = p.threshLow;
            c.rsPower = s.rsPower; c.p0Pusch = s.p0Pusch; c.alpha = s.alpha; c.ulRb = s.ulRb != 0 ? s.ulRb : old.ulRb;
            c.pa = pa != 0 ? pa : old.pa;
            c.geran = geran != null ? geran : old.geran;
            c.rach = a.rach; c.rachWallMs = a.rachWallMs;
            c.config = CellParams.over(config, old.config);
            return c;
        }
    }

    /** SIB1/SIB2 of an LTE cell "earfcn/pci": this recording's readings over the stored ones, or null. */
    CellSi cellInfo(int slot, int earfcn, int pci) {
        if (slot < 0 || slot > 1) return null;
        CellSi c = cellSi[slot].get(earfcn + "/" + pci);
        SibCache.Lte e = SibCache.get(earfcn + "/" + pci);
        return e == null || e.si == null ? c : c == null ? e.si : c.over(e.si);
    }

    private void pdschPa(int slot, int earfcn, int pci) {
        int pa = meas[slot].pa + 1;
        if (pa <= 0 || earfcn < 0 || earfcn >= 65535 || pci < 0) return;
        String cell = earfcn + "/" + pci;
        cellSi(slot, cell).pa = pa;
        SibCache.pa(cell, pa);
    }

    /** True when SIBs of this cell were read in this recording on this SIM. */
    boolean sibsReadHere(int slot, String cell) { return cellSi[slot].containsKey(cell); }
    @SuppressWarnings("unchecked")
    private final java.util.Map<String, CellSi>[] cellSi = new java.util.Map[]{new java.util.HashMap<>(), new java.util.HashMap<>()};

    private CellSi cellSi(int slot, String cell) {
        CellSi c = cellSi[slot].get(cell);
        if (c == null) cellSi[slot].put(cell, c = new CellSi());
        return c;
    }

    void record(byte[] r, int len, long nowMs) {
        int m = -1;
        for (int i = 16; i + 12 <= len; i++)
            if ((r[i] & 255) == 0x8f && u32(r, i) == MARK) { m = i; break; }
        if (m < 0 || u16(r, m + 4) != 4) return;
        int type = u32(r, m + 6), n = u16(r, m + 10), d = m + 12;
        if (n <= 0 || d + n > len) return;
        int module = u16(r, 14);
        String ch = NrScan.accepts(type) ? NrScan.channel(type) : UmtsRrc.accepts(type) ? UmtsRrc.channel(type) : channel(type);
        if (ch == null) return;
        // The same message is often traced twice in a row by two trace points: keep one
        int hash = java.util.Arrays.hashCode(java.util.Arrays.copyOfRange(r, d, d + n)) * 31 + type * 7 + module;
        for (int i = 0; i < seenHash.length; i++)
            if (seenHash[i] == hash && seenLen[i] == n && Math.abs(nowMs - seenMs[i]) <= 50) { duplicates++; return; }
        seenHash[seenNext] = hash; seenLen[seenNext] = n; seenMs[seenNext] = nowMs; seenNext = (seenNext + 1) % seenHash.length;
        messages++;
        int slot = slot(module);
        if (NrScan.accepts(type)) {
            if (firstMs < 0) firstMs = nowMs;
            pending.append("{\"source\":\"%SRC%.ota\",").append(nr.message(type, java.util.Arrays.copyOfRange(r, d, d + n), slot, module, nowMs)).append("}\n");
            String[] last = nr.last(slot);
            if (last != null) flow(slot, NrScan.nas(type) ? "5GS" : "5G", last[0], last[1], nowMs);
            return;
        }
        if (UmtsRrc.accepts(type)) {
            if (firstMs < 0) firstMs = nowMs;
            umts(type, java.util.Arrays.copyOfRange(r, d, d + n), slot, module, nowMs);
            return;
        }
        boolean lte = type >= 0x2bc && type <= 0x2c4;
        if (lte || type == 0xc8 || type == 0xc9 || type >= 0x1f4 && type <= 0x1f7) in3g[slot] = false;
        int earfcn = -1, pci = -1;
        if (lte) {
            // Cell of the message: u32 EARFCN and u16 PCI among the arguments before the array.
            for (int o = 16; o + 6 <= m; o++) {
                int e = u32(r, o), p = u16(r, o + 4);
                if (e > 0 && e < 70000 && p <= 503) { earfcn = e; pci = p; break; }
            }
        }
        boolean ul = type == 0x2c1 || type == 0x2c2 || type == 0xc9;
        String name;
        String extra = "";
        switch (type) {
            case 0x2bc: name = "MIB"; extra = mib(r, d, n); break;
            case 0x2bd:
                name = bcch(r, d, n);
                if (name.equals("SIB1")) {
                    extra = sib1Json(r, d, n);
                    Sib1 s1 = sib1(r, d, n);
                    // Only identified ERRC modules, never the legacy default slot.
                    if ((module >= 0x2d6 && module <= 0x2db) || module == 0x2de || module == 0x2df) {
                        broadcast[slot] = s1;
                        if (s1 != null) { s1.earfcn = earfcn; s1.pci = pci; s1.seen = nowMs; }
                    }
                    if (s1 != null) {
                        String cell = earfcn + "/" + pci;
                        if (!cell.equals(sibCell[slot])) java.util.Arrays.fill(sibs[slot], null);
                        sibCell[slot] = cell;
                        cellSi(slot, cell).qRxLevMin = s1.qRxLevMin;
                        cellSi(slot, cell).pMax = s1.pMax;
                        cellSi(slot, cell).config = CellParams.over(CellParams.split(extra, true), cellSi(slot, cell).config);
                        sib1[slot] = sib1Text(r, d, n, earfcn, pci);
                        SibCache.put(cell, cellSi(slot, cell), sib1[slot], sibs[slot]);
                    }
                } else if (name.startsWith("System Information:")) {
                    LteSib.Result si = LteSib.decode(r, d, n);
                    extra = si.json.toString();
                    int promised = name.contains("(+") ? Integer.parseInt(name.replaceAll(".*\\(\\+(\\d+)\\).*", "$1")) + 1 : 1;
                    StringBuilder all = new StringBuilder();
                    int walked = 0;
                    for (int i = 0; i < si.text.length; i++) if (si.text[i] != null) { all.append(walked++ == 0 ? "" : ",").append("sib").append(i + 2); }
                    if (walked == promised) name = "System Information: " + all;
                    if (si.rachConfig != null && expertRrcModule(module) && earfcn >= 0 && pci >= 0) {
                        expertRachConfig[slot] = si.rachConfig; expertRachHandover[slot] = false;
                        expertRachEarfcn[slot] = earfcn; expertRachPci[slot] = pci; expertRachAt[slot] = nowMs;
                    }
                    String cell = earfcn + "/" + pci;
                    if (!cell.equals(sibCell[slot])) { java.util.Arrays.fill(sibs[slot], null); sib1[slot] = null; }
                    sibCell[slot] = cell;
                    for (int i = 0; i < si.text.length; i++) if (si.text[i] != null) sibs[slot][i] = si.text[i];
                    CellSi c = cellSi(slot, cell);
                    c.config = CellParams.over(CellParams.split(extra, false), c.config);
                    if (si.rachConfig != null && expertRrcModule(module) && earfcn >= 0 && pci >= 0) {
                        c.rach = si.rachConfig; c.rachWallMs = System.currentTimeMillis();
                    }
                    if (nrCheck != null && si.text[0] != null && RrcTree.shared != null) nrCheck.promise(slot, earfcn, pci, RrcTree.shared.text(type, java.util.Arrays.copyOfRange(r, d, d + n)));
                    if (si.servingPriority >= 0) { c.prio = si.servingPriority; c.threshLow = si.threshServingLowDb; }
                    if (si.geran.length() > 0) c.geran = si.geran.toString();
                    if (si.rsPowerDbm != Integer.MIN_VALUE) { c.rsPower = si.rsPowerDbm; c.p0Pusch = si.p0PuschDbm; c.alpha = si.alpha; c.ulRb = si.ulRb; }
                    SibCache.put(cell, c, sib1[slot], sibs[slot]);
                }
                break;
            case 0x2be: name = pick(r, d, 2, "RRC Connection Reestablishment", "RRC Connection Reestablishment Reject", "RRC Connection Reject", "RRC Connection Setup"); break;
            case 0x2bf: name = pick(r, d, 4, "CSFB Parameters Response CDMA2000", "DL Information Transfer", "Handover From EUTRA Preparation Request",
                "Mobility From EUTRA Command", "RRC Connection Reconfiguration", "RRC Connection Release", "Security Mode Command", "UE Capability Enquiry",
                "Counter Check", "UE Information Request", "Logged Measurement Configuration", "RN Reconfiguration", "RRC Connection Resume", "spare", "spare", "spare"); break;
            case 0x2c0: name = "Paging"; break;
            case 0x2c1: name = pick(r, d, 1, "RRC Connection Reestablishment Request", "RRC Connection Request"); break;
            case 0x2c2: name = pick(r, d, 4, "CSFB Parameters Request CDMA2000", "Measurement Report", "RRC Connection Reconfiguration Complete",
                "RRC Connection Reestablishment Complete", "RRC Connection Setup Complete", "Security Mode Complete", "Security Mode Failure",
                "UE Capability Information", "UL Handover Preparation Transfer", "UL Information Transfer", "Counter Check Response",
                "UE Information Response", "Proximity Indication", "RN Reconfiguration Complete", "MBMS Counting Response", "Inter-Freq RSTD Measurement Indication"); break;
            case 0x2c4: name = "UE EUTRA Capability"; break;
            case 0x321: { String[] e = emm(r, d, n); name = e[0]; ul = e[1] != null; break; }
            case 0x1f5: name = gsmRr(r[d + 2] & 255); break;
            case 0x1f7: name = n <= 2 ? "Channel Request" : gsmRr(r[d + 2] & 255); ul = n <= 2; break;
            case 0x1f4: name = gsmRr(r[d + 1] & 255); ul = ",21,22,50,52,41,23,44,40,47,39,".contains("," + (r[d + 1] & 255) + ","); break;
            case 0xc8: case 0xc9: { name = rlcMac(r, d, n, type == 0xc9); String x = gsmAccess.rlcMac(slot, r, d, n, type == 0xc9, nowMs); if (x != null) extra = x; break; }
            default: { String[] g = gsmNas(r, d, n); name = g[0]; ul = g[1] != null; }
        }
        String eventText = null;
        String detail = null;
        if (type == 0x2bf && name.equals("RRC Connection Release")) {
            LteRrc.Release rel = LteRrc.release(r, d, n);
            if (rel != null) { extra = rel.json(); eventText = rel.text(); lastRelease[slot] = rel; lastReleaseMs[slot] = nowMs; }
            meas[slot].clear();
            nr.lteRelease(slot);
        } else if (type == 0x2be && name.equals("RRC Connection Setup")) {
            LteMeas.Reconf rc = meas[slot].setup(r, d, n);
            if (rc != null) pdschPa(slot, earfcn, pci);
            if (rc != null) { extra = rc.json.toString(); if (rc.text.length() > 0) detail = rc.text.toString(); }
        } else if (type == 0x2bf && name.equals("RRC Connection Reconfiguration")) {
            meas[slot].pa = -1; // Only what this message says, and in a handover it says it of the next cell.
            LteMeas.Reconf rc = meas[slot].reconfiguration(r, d, n);
            if (rc != null) pdschPa(slot, rc.targetPci >= 0 && rc.targetEarfcn >= 0 ? rc.targetEarfcn : earfcn, rc.targetPci >= 0 ? rc.targetPci : pci);
            if (rc != null) {
                extra = rc.json.toString();
                if (rc.text.length() > 0) detail = rc.text.toString();
                if (rc.handover != null) eventText = "RRC: хэндовер → " + rc.handover;
                int target = rc.targetEarfcn >= 0 ? rc.targetEarfcn : earfcn;
                if (events != null && expertRrcModule(module)) events.lte.reconfiguration(nowMs, slot, earfcn, pci, target,
                    target >= 0 && target < 65535 ? rc.targetPci : -1, LteEvents.added(rc.json.toString()), rc.gap);
                if (rc.targetPci >= 0 && target >= 0 && target < 65535 && expertRrcModule(module)) {
                    flow(slot, "4G", "Handover", null, nowMs);
                    extra += ",\"targetEarfcn\":" + target + ",\"targetPci\":" + rc.targetPci;
                    if (rc.targetRach != null) {
                        expertRachConfig[slot] = rc.targetRach; expertRachHandover[slot] = true;
                        expertRachEarfcn[slot] = target; expertRachPci[slot] = rc.targetPci; expertRachAt[slot] = nowMs;
                        CellSi c = cellSi(slot, target + "/" + rc.targetPci);
                        c.rach = rc.targetRach; c.rachWallMs = System.currentTimeMillis();
                        SibCache.put(target + "/" + rc.targetPci, c, null, new String[0]);
                    }
                }
            }
        } else if (type == 0x2c2 && name.equals("UE Information Response")) {
            int[] rachSummary=new int[6];
            String[] u = LteMeas.ueInfo(r, d, n, rachSummary);
            if (u != null) {
                extra = u[0];
                detail = u[1];
                if (expertRrcModule(module)) {
                    String clock=expertClock.format(new java.util.Date()).substring(0,8);
                    if (rachSummary[0]>0)
                        keepRach(RACH_R9,slot,new RachUe(rachSummary[0],rachSummary[1]!=0,false,-1,nowMs,clock));
                    if (rachSummary[2]>0)
                        keepRach(RACH_R11,slot,new RachUe(rachSummary[2],rachSummary[3]!=0,rachSummary[4]!=0,rachSummary[5],nowMs,clock));
                }
                if (u[2] != null) eventText = u[2];
                if (u[2] != null) synchronized (recent) { lastFailure[slot] = String.format(Locale.ROOT, "%.0f с записи · ", (nowMs - (firstMs < 0 ? nowMs : firstMs)) / 1000.0) + u[2].replaceFirst("^Отчёт о сбое: ", ""); }
                synchronized (recent) { lastUeInfo[slot] = String.format(Locale.ROOT, "%.1f с: ", (nowMs - (firstMs < 0 ? nowMs : firstMs)) / 1000.0) + u[1]; }
            }
        } else if (type == 0x2bf && name.equals("UE Information Request")) {
            String q = LteMeas.ueInfoRequest(r, d, n);
            if (q != null) { extra = ",\"requested\":\"" + q + "\""; detail = "запрошено: " + q; }
        } else if (type == 0x2c2 && name.equals("Measurement Report")) {
            String[] mr = meas[slot].report(r, d, n);
            if (mr != null) {
                extra = mr[0];
                detail = mr[1].substring(3);
                reports++;
                move.report(slot, mr[0], nowMs);
                lastReport[slot] = mr[1];
                if (events != null && expertRrcModule(module)) events.lte.report(nowMs, slot, mr[0]);
                synchronized (recent) { addLimited(reportHistory[slot], String.format(Locale.ROOT, "%6.1f с %s", (nowMs - (firstMs < 0 ? nowMs : firstMs)) / 1000.0, mr[1]), 12); }
                if (mr[0].contains("\"event\":\"B") || mr[0].contains("\"event\":\"A3") || mr[0].contains("\"event\":\"A5")) {
                    // Periodic A3/A5 reports of the same measId come every 0.2–5 s: one event per measId per 10 s
                    String key = slot + ":" + mr[0].replaceAll("^.*?\"measId\":(\\d+).*$", "$1");
                    Long prev = mrEventMs.get(key);
                    if (prev == null || nowMs - prev >= 10000) { eventText = mr[1]; mrEventMs.put(key, nowMs); }
                }
            }
        }
        if (type == 0x1f5 && (r[d + 2] & 255) == 0x19 && n >= 19 && slot >= 0 && slot < 2) {   // SI1 seen only here, e.g. after CSFB
            java.util.TreeSet<Integer> ca = new java.util.TreeSet<>();
            if (GsmRrScan.frequencies(r, d + 3, false, ca) != null && !ca.isEmpty()) GsmDed.lastSi1(slot, ca);
        }
        if (type == 0x1f5 && gsmIdle != null && slot >= 0 && slot < 2 && n >= 17) {
            if ((r[d + 2] & 255) == 0x1b) gsmIdle.si3(slot, r, d + 3, d + n, nowMs);
            else if ((r[d + 2] & 255) == 0x00) gsmIdle.si13(slot, r, d + 3, d + n, nowMs);
        }
        if (type >= 0x191 && type <= 0x194) {
            String[] g = GsmMm.decode(r, d, n);
            if (g != null) {
                extra += g[0];
                detail = g[1];
                if (name.contains("Accept") || name.contains("Reject") || name.endsWith("Information"))
                    eventText = "2G " + name + ": " + g[1];
                if (name.endsWith("Information") && !g[1].isEmpty() && slot >= 0 && slot < 2) synchronized (recent) { nasInfo[slot] = name + ": " + g[1]; }
            }
        }
        if (type == 0x1f7 || type == 0x1f4) {
            String[] g = GsmDed.decode(name, r, d, n, type, slot);
            if (g != null) {
                extra += g[0];
                detail = g[1];
                if (name.equals("Ciphering Mode Command") || name.equals("Assignment Command") || name.equals("GPRS Suspension Request"))
                    eventText = "2G " + name + ": " + g[1];
                switch (name) {
                    case "Channel Request": gsmAccess.tick = tick; gsmAccess.channelRequest(slot, g[1], nowMs); break;
                    case "Immediate Assignment": gsmAccess.tick = tick; gsmAccess.immediateAssignment(slot, g[1], nowMs, g[0]); break;
                    case "Ciphering Mode Command": gsmAccess.cipher(slot, g[1]); break;
                    case "Assignment Command": gsmAccess.assignment(slot, g[1], nowMs); break;
                    case "GPRS Suspension Request": gsmAccess.suspension(slot, g[1]); break;
                    default:
                }
            }
            if (name.equals("Channel Release")) gsmAccess.release(slot, nowMs);
        }
        if (name.equals("CM Service Request") || name.equals("Paging Response") || name.equals("Location Updating Request")
            || name.equals("CM Re-establishment Request")) gsmAccess.procedure(slot, name, nowMs);
        if (type == 0x321 && (name.endsWith("EPS Bearer Request"))) {
            String[] nas = LteNas.decode(name, r, d, n);
            if (nas != null) {
                extra += nas[0];
                detail = nas[1];
                long[] ambr = LteNas.ambr(r, d, n);
                if (ambr != null) {
                    extra += ",\"ambrDlKbps\":" + ambr[0] + ",\"ambrUlKbps\":" + ambr[1];
                    detail += " · AMBR DL/UL " + LteNas.ambrText(ambr);
                }
                int ebi = (r[d] & 255) >> 4;
                synchronized (recent) {
                    if (name.startsWith("Deactivate")) bearers[slot].remove(ebi);
                    else if (nas[1].contains("QCI")) bearers[slot].put(ebi, nas[1]);
                    if ((module == 0x131 || module == 0x132) && ebi >= 5 && ebi <= 15) {
                        Bearer old = expertBearer[slot].get(ebi);
                        if (name.startsWith("Deactivate")) { expertBearer[slot].remove(ebi); closed.get(slot).put(ebi, nowMs); }
                        else if (nas.length>2 || old != null && ambr != null)
                            expertBearer[slot].put(ebi, new Bearer(nas.length>2 ? Integer.parseInt(nas[2]) : old.qci,
                                name.startsWith("Modify") && old != null ? old.dedicated : name.contains("Dedicated"),
                                name.startsWith("Modify") && old != null && old.active,
                                ambr != null ? LteNas.ambrText(ambr) : old != null && name.startsWith("Modify") ? old.ambr : null));
                        Bearer now = expertBearer[slot].get(ebi);
                        if (ambr != null && now != null && now.data()) { ambrText[slot] = now.ambr; ambrMs[slot] = System.currentTimeMillis(); }
                    }
                }
                if (nas[1].contains("QCI 1 ") || name.startsWith("Deactivate")) eventText = "LTE " + name.replace(" Request", "") + ": " + nas[1];
            }
        }
        if (type == 0x321 && (module == 0x131 || module == 0x132) && name.contains("EPS Bearer ") && !name.endsWith("Request")) {
            int ebi = (r[d] & 255) >> 4;
            synchronized (recent) {
                Bearer b = expertBearer[slot].get(ebi);
                if (b != null && name.startsWith("Activate"))
                    if (name.endsWith("Accept")) expertBearer[slot].put(ebi, new Bearer(b.qci, b.dedicated, true, b.ambr));
                    else expertBearer[slot].remove(ebi);
            }
        }
        if (type == 0x321 && expertNasModule(module) && (name.equals("Attach Request") || name.equals("Detach Request") && LteNas.detachesEps(r, d, n)))
            synchronized (recent) { expertBearer[slot].clear(); closed.get(slot).put(0, nowMs); }
        if (type == 0x2c4 && expertRrcModule(module) && RrcTree.shared != null) {
            String capability = RrcTree.shared.whole(type, java.util.Arrays.copyOfRange(r, d, d + n)), got = RrcTree.bandsOf(capability);
            int ports = RrcTree.ulPorts(capability);
            if (ports > 0) { extra += ",\"ulPorts\":" + ports; ulPorts = ports; if (UeProfile.keepUl(slot, ports)) SibCache.changed(); }
            UeCapability can = UeCapability.read(capability);
            if (can != null) {
                synchronized (recent) { caps[slot] = can.pack(); capsMs[slot] = System.currentTimeMillis(); }
                if (UeProfile.keepCaps(slot, can.pack(), System.currentTimeMillis())) SibCache.changed();
            }
            if (got != null) {
                extra += ",\"bands\":[" + got + "]"; detail = "диапазоны " + got;
                synchronized (recent) { bands[slot] = got; bandsMs[slot] = System.currentTimeMillis(); }
            }
        }
        if (type == 0x321 && (name.equals("TAU Accept") || name.equals("EMM Information"))) {
            String[] nas = LteNas.decode(name, r, d, n);
            if (nas != null) {
                extra += nas[0];
                if (!nas[1].isEmpty()) {
                    detail = nas[1];
                    synchronized (recent) { nasInfo[slot] = name + ": " + nas[1]; }
                }
            }
        }
        String own = null;
        if (type == 0x321 && expertNasModule(module)) {
            StringBuilder t = new StringBuilder();
            NasIds.Guti g = NasIds.guti(name, r, d, n);
            String i = NasIds.imsi(name, r, d, n);
            NasIds.Pdn p = name.equals("Activate Default EPS Bearer Request") && (module == 0x131 || module == 0x132) ? NasIds.pdn(r, d, n) : null;
            if (g != null) t.append("GUTI: ").append(g.text()).append('\n');
            if (i != null) t.append("IMSI: ").append(i).append('\n');
            if (p != null) t.append("APN: ").append(p.apn).append("\nPDN IP: ").append(p.ip).append(p.pcscf.isEmpty() ? "" : "\nP-CSCF: " + String.join(", ", p.pcscf)).append('\n');
            synchronized (recent) {
                if (name.equals("Attach Request") || name.equals("Detach Request") && LteNas.detachesEps(r, d, n)) { pdns[slot].clear(); detached[slot] = true; }
                if (g != null) { g.wallMs = System.currentTimeMillis(); guti[slot] = g; }
                if (i != null) imsi[slot] = i;
                if (p != null) {
                    long[] a = LteNas.ambr(r, d, n);
                    if (a != null) p.ambr = LteNas.ambrText(a);
                    p.wallMs = System.currentTimeMillis(); pdns[slot].put(p.ebi, p);
                }
            }
            if (t.length() > 0) own = t.toString();
        } else if (type == 0x2c1 && name.equals("RRC Connection Request") && expertRrcModule(module)) {
            NasIds.Guti g = NasIds.stmsi(r, d, n);
            if (g != null) synchronized (recent) {
                g.wallMs = System.currentTimeMillis();
                if (guti[slot] == null || !fuller(guti[slot], g)) guti[slot] = g;
            }
        }
        String rrc = rrcProcedure(type, name, r, d, n, slot, nowMs);
        if (rrc != null) { extra += rrc; if (rrc.contains("waitTime")) eventText = "RRC Connection Reject · " + rrc.replaceAll("[^0-9]", "") + " с ожидания"; }
        String cause = nasCause(type, r, d, n, name);
        if (type == 0x321 && name.endsWith("link NAS Transport")) {         // an SMS inside; only its kind and cause
            int o = (r[d] & 0xf0) != 0 ? d + 6 : d;
            String[] sms = Causes.sms(r, o + 3, d + n);
            if (sms != null) {
                detail = sms[0]; cause = sms[1];
                extra += ",\"sms\":\"" + sms[0] + "\"";
                if (expertNasModule(module)) { flow(slot, "EPS", sms[0], cause, nowMs); if (events != null && cause != null) events.lte.add(nowMs, slot, "SMS_Failure", cause); }
            }
        }
        if (cause != null) { extra += ",\"cause\":\"" + cause + "\""; eventText = name + ": " + cause; }
        if (eventText != null && events != null) events.add(nowMs, slot, eventText);
        if (events != null && (lte && expertRrcModule(module) || type == 0x321 && expertNasModule(module))) events.lte.message(nowMs, slot, name, cause);
        flowExtra = extra;
        if (lte && expertRrcModule(module)) {
            flow(slot, "4G", name, cause != null ? cause : eventText, nowMs);
            // The network answers a Service Request with bearers, not with a message of its own.
            if (name.equals("RRC Connection Reconfiguration Complete")) flow(slot, "EPS", "Radio Bearers", null, nowMs);
        } else if (type == 0x321 && expertNasModule(module)) flow(slot, "EPS", name, cause, nowMs);
        else if (type >= 0x191 && type <= 0x194 || type == 0x1a2) {
            flow(slot, "MM", name, cause, nowMs);
            if (events != null && cause != null && name.startsWith("SMS")) events.lte.add(nowMs, slot, "SMS_Failure", cause);
        }
        else if (type == 0x1f4 || type == 0x1f7 || type == 0x1f5) {
            int s = type == 0x1f4 && gsmSlot >= 0 ? gsmSlot : slot;
            boolean packet = name.equals("Channel Request") && detail != null && detail.contains("GPRS") || name.equals("Immediate Assignment") && detail != null && detail.startsWith("TBF");
            if (type == 0x1f4 && events != null && name.equals("Assignment Failure")) events.add(nowMs, s, "2G " + name + ": " + detail);
            flow(s, "2G", !packet ? name : name.equals("Channel Request") ? "Packet Channel Request" : "Packet Assignment", cause != null ? cause : detail, nowMs);
            // The assignment itself is not always traced: a message of the channel proves it.
            if (type == 0x1f4) flow(s, "2G", "Dedicated Channel", null, nowMs);
            if (name.equals("Ciphering Mode Command")) flow(s, "MM", "Security Started", null, nowMs);
        } else if (type == 0xc9 && name.equals("Packet Resource Request")) flow(slot, "2G", name, null, nowMs);
        else if (type == 0xc8 && (name.equals("Packet Uplink Assignment") || name.equals("Packet Uplink Ack/Nack")) && extra.contains("\"own\":true")) flow(slot, "2G", "Own Uplink Assignment", null, nowMs);
        if (type == 0x1a2) umts.session(slot, java.util.Arrays.copyOfRange(r, d, d + n));
        if (events != null && slot >= 0 && slot < 2 && (type == 0x1f4 || type == 0x1a2 || type >= 0x191 && type <= 0x194))
            if (type != 0x1f4 && in3g[slot]) events.lte.umts(nowMs, slot, name, cause != null ? cause : detail);
            else events.lte.gsm(nowMs, type == 0x1f4 && gsmSlot >= 0 ? gsmSlot : slot, name, cause != null ? cause : detail);
        boolean broadcast = type == 0x2bc || type == 0x2bd || type == 0x1f5;
        pending.append("{\"source\":\"%SRC%.ota\",\"sim\":").append(slot + 1).append(",\"ch\":\"").append(ch).append("\",\"dir\":\"")
            .append(ul ? "ul" : "dl").append("\",\"msg\":\"").append(name).append("\",\"type\":\"0x").append(Integer.toHexString(type))
            .append("\",\"module\":\"0x").append(Integer.toHexString(module)).append('"');
        if (earfcn >= 0) pending.append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci);
        pending.append(",\"len\":").append(n).append(extra);
        if (broadcast || DEBUG) pending.append(",\"hex\":\"").append(hex(r, d, Math.min(n, DEBUG ? 4000 : 400))).append('"');
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (type == 0xc8 || type == 0xc9) {         // GPRS RLC/MAC blocks (Ack/Nack every 20–100 ms): not in the text history
            if (!name.contains("Dummy") && !name.startsWith("RLC"))
                synchronized (recent) {
                    gsmSignal(slot, new LteSignal(name, expertClock.format(new java.util.Date()), ul, type, -1, -1,
                        extra.replace(",\"own\":true", "").replace(",\"own\":false", ", другой телефон").replaceAll("[\"{}]", "").replace(":", " ").replaceFirst("^,", "").replace(",", ", ").replace(",  ", ", ").trim(),
                        java.util.Arrays.copyOfRange(r, d, d + n)));
                }
            return;
        }
        if (firstMs < 0) firstMs = nowMs;
        String line = String.format(Locale.ROOT, "%6.1f с SIM%d %s %s %s%s", (nowMs - firstMs) / 1000.0, slot + 1, ul ? "↑" : "↓",
            lte || type == 0x321 ? "LTE" : "GSM", name, earfcn >= 0 ? " " + earfcn + "/" + pci : "") + (detail != null ? " · " + detail : "")
            + (rrcLine != null && !rrcLine.isEmpty() ? " · " + rrcLine : "") + (cause != null ? " · " + cause : "");
        synchronized (recent) {
            recent.addLast(line);
            while (recent.size() > HISTORY) recent.removeFirst();
            if ((lte && expertRrcModule(module)) || (type == 0x321 && expertNasModule(module))) {
                String expertTime = expertClock.format(new java.util.Date());
                LteSignal message = new LteSignal(name, expertTime, ul, type, earfcn, pci, cause != null ? cause : detail,
                    java.util.Arrays.copyOfRange(r, d, d + n));
                message.own = own;
                message.esm = module == 0x131 || module == 0x132;
                expertLteSignal[slot].addFirst(message);
                while (expertLteSignal[slot].size() > SIGNALS) expertLteSignal[slot].removeLast();
            }
            if (type == 0x1a2 || type >= 0x191 && type <= 0x194 || type == 0x1f4 || type == 0x1f5 || type == 0x1f7)
                gsmSignal(type == 0x1f4 && gsmSlot >= 0 ? gsmSlot : slot, new LteSignal(name, expertClock.format(new java.util.Date()), ul, type, -1, -1, cause != null ? cause : detail,
                    java.util.Arrays.copyOfRange(r, d, d + n)));
            if (rrcLine != null) addLimited(rrcHistory[slot], line, 14);
        }
    }

    /** First module of each SIM1/SIM2 pair (SIM2 = base + 1): ERRC 0x2d6/0x2d8/0x2da/0x2de, EMM 0x14f, MM/GMM 0x161,
     *  SM 0x133, GSM RR 0x111, 0x122, ESM 0x131. GSM RR 0x111 carried SIM1's location update after LTE→2G in 1796848503242.
     *  ESM: bearers of SIM2's VoLTE calls (MegaFon APN, QCI 1) came from 0x132 in 1796811252820 / 1796834235003, so 0x131
     *  is taken as SIM1 (not seen yet: SIM1 has no VoLTE). */
    private static final int[] BASES = {0x2d6, 0x2d8, 0x2da, 0x2de, 0x14f, 0x161, 0x133, 0x111, 0x122, 0x131,
        0x37e, 0x380, 0x382, 0x388, 0x38a, 0x167, 0x169, 0xb1, 0xa9};   // the last two: RRC of 3G and its broadcast;    // 5G by the table of the firmware: NRRC, its SCG, background and SI parts, VGSM, VGMM

    private static boolean expertRrcModule(int module) {
        return module >= 0x2d6 && module <= 0x2db || module == 0x2de || module == 0x2df;
    }

    private static boolean expertNasModule(int module) {
        return module == 0x14f || module == 0x150 || module == 0x131 || module == 0x132;
    }

    private static int slot(int module) {
        for (int b : BASES) if (module == b || module == b + 1) return module - b;
        return 0;
    }

    void overview(StringBuilder t) {
        for (int s = 0; s < 2; s++) {
            if (sib1[s] != null) t.append("SIM").append(s + 1).append(" ").append(sib1[s]).append('\n');
            for (String x : sibs[s]) if (x != null) t.append("SIM").append(s + 1).append(" ").append(x).append('\n');
            String g = lteToGeranText(s);
            if (g != null) t.append("SIM").append(s + 1).append(" ").append(g).append('\n');
            if (lastReport[s] != null) t.append("SIM").append(s + 1).append(" последний ").append(lastReport[s]).append('\n');
        }
        synchronized (recent) {
            if (recent.isEmpty()) return;
            int skip = Math.max(0, recent.size() - KEEP), i = 0;
            t.append("Сигнализация (последние ").append(recent.size() - skip).append(")\n");
            for (String l : recent) if (i++ >= skip) t.append("  ").append(l).append('\n');
        }
    }

    /** LTE→2G reselection to a lower-priority GERAN layer (36.304 5.2.4.5): serving Srxlev < ThreshServingLow and GERAN Srxlev > ThreshX-Low.
     *  {leave LTE below RSRP dBm, GSM above dBm, GERAN priority, serving priority}; leave = MIN_VALUE when 2G has the higher priority;
     *  null when the cell's SIB1/SIB3/SIB7 were not all read. */
    int[] lteToGeran(int slot, int earfcn, int pci) {
        CellSi c = cellInfo(slot, earfcn, pci);
        if (c == null || c.geran == null || c.prio < 0 || c.qRxLevMin == Integer.MIN_VALUE) return null;
        for (String g : c.geran.split(";")) {
            String[] f = g.split(":");
            int prio = Integer.parseInt(f[0]), low = Integer.parseInt(f[1]), min = Integer.parseInt(f[2]);
            if (prio >= 0 && prio < c.prio) return new int[]{c.qRxLevMin + c.threshLow, min + low, prio, c.prio};
            if (prio > c.prio) return new int[]{Integer.MIN_VALUE, min, prio, c.prio};
        }
        return null;
    }

    private String lteToGeranText(int slot) {
        if (sibCell[slot] == null) return null;
        String[] cell = sibCell[slot].split("/");
        int[] k = lteToGeran(slot, Integer.parseInt(cell[0]), Integer.parseInt(cell[1]));
        if (k == null) return null;
        if (k[0] == Integer.MIN_VALUE) return "LTE→2G: приоритет 2G (" + k[2] + ") выше LTE (" + k[3] + ")";
        return "LTE→2G: RSRP < " + k[0] + " дБм и GSM > " + k[1] + " дБм (P" + k[2] + " < P" + k[3] + ")";
    }

    /** NSG «LTE cell configuration» page of one SIM: MIB/SIB1–SIB7 of its last cell. */
    private final java.util.Map<String, Long> mrEventMs = new java.util.HashMap<>();
    /** Last decoded TAU Accept / EMM Information line per SIM. */
    private final String[] nasInfo = new String[2];
    /** EPS bearers per SIM seen in this recording: EBI → "EBI n QCI q (…) · GBR …". */
    @SuppressWarnings("unchecked")
    private final java.util.TreeMap<Integer, String>[] bearers = new java.util.TreeMap[]{new java.util.TreeMap<>(), new java.util.TreeMap<>()};
    @SuppressWarnings("unchecked")
    private final java.util.TreeMap<Integer, Bearer>[] expertBearer = new java.util.TreeMap[]{new java.util.TreeMap<>(), new java.util.TreeMap<>()};
    /** Last AMBR of the data bearer and bands of the phone read in this recording, with the wall clock. */
    private final String[] ambrText = new String[2], bands = new String[2];
    /** Of the phone, see RrcTree.ulPorts. */
    private volatile int ulPorts;
    int expertUlPorts() { return ulPorts > 0 ? ulPorts : UeProfile.ulPorts(); }
    private final long[] ambrMs = new long[2], bandsMs = new long[2], capsMs = new long[2];
    private final String[] caps = new String[2];
    /** {UeCapability.pack(), " ↺ date" of a saved one or ""}, null when never seen. */
    String[] expertCaps(int slot) {
        synchronized (recent) {
            if (caps[slot] != null) {
                if (UeProfile.keepCaps(slot, caps[slot], capsMs[slot])) SibCache.changed();
                return new String[]{caps[slot], ""};
            }
        }
        UeProfile old = UeProfile.saved(slot);
        return old == null || old.caps == null ? null : new String[]{old.caps, stored(old.capsMs)};
    }

    /** One EPS bearer as the NAS messages of this recording left it; its APN and address are not kept. */
    static final class Bearer {
        final int qci;
        final boolean dedicated, active;
        final String ambr;
        Bearer(int qci, boolean dedicated, boolean active, String ambr) { this.qci = qci; this.dedicated = dedicated; this.active = active; this.ambr = ambr; }
        /** QCI 5 is the signalling bearer of IMS. */
        boolean data() { return !dedicated && qci != 5 && ambr != null; }
    }

    /** When a bearer was closed; 0 stands for all of them (attach, detach). */
    private final java.util.List<java.util.Map<Integer, Long>> closed = java.util.Arrays.asList(new java.util.HashMap<>(), new java.util.HashMap<>());
    java.util.Map<Integer, Long> expertClosed(int slot) {
        synchronized (recent) { return new java.util.HashMap<>(closed.get(slot)); }
    }

    java.util.Map<Integer, Bearer> expertBearers(int slot) {
        synchronized (recent) { return new java.util.TreeMap<>(expertBearer[slot]); }
    }

    /** {AMBR, bands}: of this recording, or the saved ones of this SIM card marked with their date; null when never seen. */
    String[] expertProfile(int slot) {
        String a = null, b;
        synchronized (recent) {
            for (Bearer x : expertBearer[slot].values()) if (a == null && x.data()) a = x.ambr;
            b = bands[slot];
            if (UeProfile.keep(slot, ambrText[slot], ambrMs[slot], bands[slot], bandsMs[slot])) SibCache.changed();
        }
        UeProfile old = UeProfile.saved(slot);
        if (a == null && old != null && old.ambr != null) a = old.ambr + stored(old.ambrMs);
        if (b == null && old != null && old.bands != null) b = old.bands + stored(old.bandsMs);
        return new String[]{a, b};
    }

    /** Identities read in this recording; for the screen, never for the journal or texts that are exported. */
    private final NasIds.Guti[] guti = new NasIds.Guti[2];
    private final String[] imsi = new String[2];
    @SuppressWarnings("unchecked")
    private final java.util.TreeMap<Integer, NasIds.Pdn>[] pdns = new java.util.TreeMap[]{new java.util.TreeMap<>(), new java.util.TreeMap<>()};

    /** The connections ended in this recording: the saved ones are not shown as the present ones. */
    private final boolean[] detached = new boolean[2];

    private static boolean fuller(NasIds.Guti a, NasIds.Guti b) { return a.group >= 0 && a.code == b.code && a.tmsi == b.tmsi; }

    /** What the screen shows of one SIM: this recording first, else the saved values of the same SIM card with their date. */
    static final class Ids {
        NasIds.Guti guti;
        String gutiDate = "", imsi;
        final java.util.TreeMap<Integer, NasIds.Pdn> pdns = new java.util.TreeMap<>();
        NasIds.Pdn data, ims;
        boolean detached;
    }

    Ids expertIds(int slot) {
        Ids out = new Ids();
        synchronized (recent) {
            out.guti = guti[slot]; out.imsi = imsi[slot]; out.pdns.putAll(pdns[slot]); out.detached = detached[slot];
        }
        NasIds.Saved old = NasIds.of(slot, out.guti != null || out.imsi != null || !out.pdns.isEmpty());
        if (old == null) return out;
        synchronized (old) {
            if (out.guti == null) { out.guti = old.guti; if (old.guti != null) out.gutiDate = NasIds.date(old.guti.wallMs); }
            else if (old.guti != null && out.guti.group < 0 && fuller(old.guti, out.guti)) out.guti = old.guti;
            else if (old.guti != out.guti) { old.guti = out.guti; NasIds.changed = true; }
            if (out.imsi == null) out.imsi = old.imsi;
            else if (!out.imsi.equals(old.imsi)) { old.imsi = out.imsi; NasIds.changed = true; }
            for (NasIds.Pdn p : out.pdns.values()) {
                if (p.qci == 5) { if (old.ims != p) { old.ims = p; NasIds.changed = true; } }
                else if (p == firstData(out.pdns) && old.data != p) { old.data = p; NasIds.changed = true; }
            }
            out.data = old.data; out.ims = old.ims;
        }
        return out;
    }
    private static NasIds.Pdn firstData(java.util.TreeMap<Integer, NasIds.Pdn> all) {
        for (NasIds.Pdn p : all.values()) if (p.qci != 5) return p;
        return null;
    }

    private static String stored(long wallMs) { return " ↺ " + new java.text.SimpleDateFormat("dd.MM", Locale.ROOT).format(new java.util.Date(wallMs)); }
    /** 2G access procedure and (E)GPRS coding per SIM (GSM page). */
    final GsmAccess gsmAccess = new GsmAccess();

    /** "earfcn/pci" of the cell whose SIBs are shown for this SIM, or null. */
    String sibCell(int s) { return sibCell[s]; }

    boolean configPage(StringBuilder t, int s) {
        boolean any = false;
        if (sib1[s] != null) { t.append(sib1[s]).append('\n'); any = true; }
        for (String x : sibs[s]) if (x != null) { t.append(x).append('\n'); any = true; }
        String g = lteToGeranText(s);
        if (g != null) t.append(g).append('\n');
        return any;
    }

    /** NSG «Dedicated / measurements» page of one SIM. */
    boolean measPage(StringBuilder t, int s) {
        int len = t.length();
        meas[s].overview(t, "");
        synchronized (recent) {
            if (!reportHistory[s].isEmpty()) {
                t.append("Отчёты измерений\n");
                for (String l : reportHistory[s]) t.append("  ").append(l).append('\n');
            }
        }
        return t.length() > len;
    }

    /** NSG «RACH / RRC» page of one SIM: SIB2 RACH parameters and the recent establishment procedures. */
    boolean rrcPage(StringBuilder t, int s) {
        int len = t.length();
        if (sibs[s][0] != null) {
            String sib2 = sibs[s][0];
            int nl = sib2.indexOf('\n');
            t.append(nl > 0 ? sib2.substring(0, nl) : sib2).append('\n');
        }
        synchronized (recent) {
            if (nasInfo[s] != null) t.append("NAS ").append(nasInfo[s]).append('\n');
            for (String b : bearers[s].values()) t.append("Канал EPS ").append(b).append('\n');
            if (lastUeInfo[s] != null) t.append("Отчёт UE Information ").append(lastUeInfo[s]).append('\n');
            if (!rrcHistory[s].isEmpty()) {
                t.append("Процедуры RRC\n");
                for (String l : rrcHistory[s]) t.append("  ").append(l).append('\n');
            }
        }
        return t.length() > len;
    }

    /** LTE messages of the SIM, newest first. */
    /** A message of the IMS goes between those of the radio. */
    void ims(int slot, LteSignal m) {
        synchronized (recent) {
            expertLteSignal[slot].addFirst(m);
            while (expertLteSignal[slot].size() > SIGNALS) expertLteSignal[slot].removeLast();
        }
    }
    java.util.List<LteSignal> expertSignal(int slot) {
        synchronized (recent) { return new java.util.ArrayList<>(expertLteSignal[slot]); }
    }

    /** GSM messages of the SIM, newest first. */
    java.util.List<LteSignal> expertGsm(int slot) {
        synchronized (recent) { return new java.util.ArrayList<>(expertGsmSignal[slot]); }
    }

    /** The last RRC message of the SIM was of 3G: the mobility management messages belong there. */
    private final boolean[] in3g = new boolean[2];
    private void umts(int type, byte[] b, int slot, int module, long nowMs) {
        String name = UmtsRrc.name(type, b), tree = RrcTree.umts == null ? null : RrcTree.umts.text(type, b), detail = umts.message(slot, type, name, tree);
        boolean ul = UmtsRrc.uplink(type);
        flow(slot, "3G", name, detail, nowMs);
        if (name.equals("Security Mode Command")) flow(slot, "MM", "Security Started", null, nowMs);
        in3g[slot] = true;
        pending.append("{\"source\":\"%SRC%.ota\",\"sim\":").append(slot + 1).append(",\"rat\":\"3G\",\"ch\":\"").append(UmtsRrc.channel(type)).append("\",\"dir\":\"")
            .append(ul ? "ul" : "dl").append("\",\"msg\":\"").append(name).append("\",\"type\":\"0x").append(Integer.toHexString(type))
            .append("\",\"module\":\"0x").append(Integer.toHexString(module)).append("\",\"len\":").append(b.length);
        if (detail != null) pending.append(",\"info\":\"").append(detail).append('"').append(umts.json(slot));
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (type == UmtsRrc.PCCH) return;           // Every paging occasion: it would push out the rest.
        synchronized (recent) {
            umts.signal(slot, new LteSignal(name, expertClock.format(new java.util.Date()), ul, type, -1, -1, detail, b));
            recent.addLast(String.format(Locale.ROOT, "%6.1f с SIM%d %s 3G %s", (nowMs - firstMs) / 1000.0, slot + 1, ul ? "↑" : "↓", name) + (detail == null ? "" : " · " + detail));
            while (recent.size() > HISTORY) recent.removeFirst();
        }
        if (events != null) events.lte.umts(nowMs, slot, name, detail);
    }

    private void gsmSignal(int slot, LteSignal m) {
        if ("MM".equals(m.layer()) || "SM".equals(m.layer()) || "CC".equals(m.layer())) umts.signal(slot, m); // The same layers serve 3G.
        expertGsmSignal[slot].addFirst(m);
        while (expertGsmSignal[slot].size() > 200) expertGsmSignal[slot].removeLast();
        if (!"RMAC".equals(m.layer())) return;
        int blocks = 0;                             // Frequent blocks never push out the other messages.
        for (java.util.Iterator<LteSignal> i = expertGsmSignal[slot].iterator(); i.hasNext(); )
            if ("RMAC".equals(i.next().layer()) && ++blocks > 60) i.remove();
    }

    /** Call control is not in this trace: it comes from the RR peer buffers, without the called number. */
    void gsmCall(int slot, String name, boolean dl, String text) {
        synchronized (recent) { gsmSignal(slot, new LteSignal(name, expertClock.format(new java.util.Date()), !dl, LteSignal.CALL, -1, -1, text, new byte[0])); }
    }

    /** True when the settings came in the handover command, not in SIB2. */
    boolean expertRachFromHandover(int slot) { return expertRachHandover[slot]; }

    int[] expertRachConfig(int slot,int earfcn,int pci,long since) {
        return expertRachAt[slot]>=since && expertRachEarfcn[slot]==earfcn && expertRachPci[slot]==pci
            ?expertRachConfig[slot]:null;
    }

    /** Signalling list, filtered: LTE (RRC + NAS) or GSM. */
    void signalling(StringBuilder t, boolean lte, int max) {
        synchronized (recent) {
            java.util.List<String> l = new java.util.ArrayList<>();
            for (String x : recent) if (x.contains(" LTE ") == lte) l.add(x);
            for (int i = Math.max(0, l.size() - max); i < l.size(); i++) t.append(l.get(i)).append('\n');
        }
    }

    void flush(Writer out, String prefix) throws IOException {
        pending.append(flow.journal());
        if (calls != null) pending.append(calls.journal());
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    private static String channel(int type) {
        switch (type) {
            case 0x2bc: return "BCCH-BCH";
            case 0x2bd: return "BCCH-DL-SCH";
            case 0x2be: return "DL-CCCH";
            case 0x2bf: return "DL-DCCH";
            case 0x2c0: return "PCCH";
            case 0x2c1: return "UL-CCCH";
            case 0x2c2: return "UL-DCCH";
            case 0x2c4: return "UE-Capability";
            case 0x321: return "NAS-EPS";
            case 0x1f4: return "GSM-SACCH";
            case 0x1f5: return "GSM-BCCH";
            case 0x1f7: return "GSM-CCCH";
            case 0xc8: return "GSM-RLC/MAC-DL";
            case 0xc9: return "GSM-RLC/MAC-UL";
            case 0x191: case 0x192: case 0x193: case 0x194: return "GSM-MM";
            case 0x1a2: return "GSM-SM";
            default: return null;
        }
    }

    /** First message choice of a c1 CHOICE: one bit for c1 versus extension, then {@code bits} bits of index. */
    private static String pick(byte[] r, int d, int bits, String... names) {
        Bits b = new Bits(r, d, 8);
        if (b.read(1) != 0) return "extension";
        int i = b.read(bits);
        return i < names.length ? names[i] : "c1 " + i;
    }

    private static final String[] SIB_TYPES = {"sib2", "sib3", "sib4", "sib5", "sib6", "sib7", "sib8", "sib9", "sib10", "sib11"};

    /** BCCH-DL-SCH: SIB1, or SystemInformation with the type of its first SIB (later ones need the whole SIB decoded). */
    private static String bcch(byte[] r, int d, int n) {
        Bits b = new Bits(r, d, n);
        if (b.read(1) != 0) return "BCCH extension";
        if (b.read(1) == 1) return "SIB1";
        if (b.read(1) != 0) return "System Information (later release)";
        b.read(1);                       // nonCriticalExtension present
        int count = b.read(5) + 1;
        String first = b.read(1) == 1 ? "sib12+" : sibName(b.read(4));
        return "System Information: " + first + (count > 1 ? " (+" + (count - 1) + ")" : "");
    }

    private static String sibName(int i) {
        return i < SIB_TYPES.length ? SIB_TYPES[i] : "sib?" + i;
    }

    /** MIB: downlink bandwidth (36.331 MasterInformationBlock). */
    private static String mib(byte[] r, int d, int n) {
        if (n < 3) return "";
        int bw = (r[d] & 255) >> 5;
        int[] rb = {6, 15, 25, 50, 75, 100};
        if (bw >= rb.length) return "";
        int phich = (r[d] >> 4) & 1, res = (r[d] >> 2) & 3;
        int sfn = ((r[d] & 3) << 6 | (r[d + 1] & 255) >> 2) << 2;
        return ",\"dlBandwidthRb\":" + rb[bw] + ",\"phichDuration\":\"" + (phich == 1 ? "extended" : "normal") + "\",\"phichResource\":\""
            + new String[]{"1/6", "1/2", "1", "2"}[res] + "\",\"sfn\":" + sfn;
    }

    static final class Sib1 {
        int earfcn, pci;
        long seen;
        boolean validCodes = true;
        final java.util.List<String> plmns = new java.util.ArrayList<>();
        int tac = -1, cellIdentity = -1, qRxLevMin, pMax = Integer.MIN_VALUE, band = -1;
        boolean barred, intraFreqReselectionAllowed;
        final java.util.List<String> schedule = new java.util.ArrayList<>();
    }

    /** SystemInformationBlockType1 up to the scheduling list (36.331 r8 layout, unaligned PER). */
    static Sib1 sib1(byte[] r, int d, int n) {
        try {
            Bits b = new Bits(r, d, n);
            if (b.read(1) != 0 || b.read(1) != 1) return null;
            boolean pMax = b.read(1) == 1, tdd = b.read(1) == 1;
            b.read(1);                                   // nonCriticalExtension
            Sib1 s = new Sib1();
            boolean csgId = b.read(1) == 1;
            int plmns = b.read(3) + 1;
            s.validCodes = plmns <= 6;
            String lastMcc = "";
            for (int i = 0; i < plmns; i++) {
                String mcc = lastMcc;
                if (b.read(1) == 1) mcc = "" + b.read(4) + b.read(4) + b.read(4);
                int digits = b.read(1) + 2;
                StringBuilder mnc = new StringBuilder();
                for (int k = 0; k < digits; k++) mnc.append(b.read(4));
                s.validCodes &= mcc.length() == 3 && !mcc.equals("000") && mnc.length() == digits;
                boolean reserved = b.read(1) == 0;
                s.plmns.add(mcc + "-" + mnc + (reserved ? " (зарезервирована)" : ""));
                lastMcc = mcc;
            }
            s.tac = b.read(16);
            s.cellIdentity = b.read(28);
            s.barred = b.read(1) == 0;
            s.intraFreqReselectionAllowed = b.read(1) == 0;
            b.read(1);                                   // csg-Indication
            if (csgId) b.read(27);
            boolean offset = b.read(1) == 1;
            s.qRxLevMin = 2 * (b.read(6) - 70);
            if (offset) b.read(3);
            if (pMax) s.pMax = b.read(6) - 30;
            s.band = b.read(6) + 1;
            int si = b.read(5) + 1;
            int[] period = {8, 16, 32, 64, 128, 256, 512};
            for (int i = 0; i < si; i++) {
                int p = b.read(3);
                int k = b.read(5);
                StringBuilder sibs = new StringBuilder(i == 0 ? "sib2" : "");
                for (int j = 0; j < k; j++) {
                    String t = b.read(1) == 1 ? "ext" : "sib" + (b.read(4) + 3);
                    sibs.append(sibs.length() == 0 ? "" : "+").append(t);
                }
                s.schedule.add((p < period.length ? period[p] * 10 + " мс " : "") + (sibs.length() == 0 ? "—" : sibs));
            }
            if (tdd) b.read(7);
            return s;
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static String sib1Json(byte[] r, int d, int n) {
        Sib1 s = sib1(r, d, n);
        if (s == null) return "";
        StringBuilder j = new StringBuilder(",\"plmns\":[");
        for (int i = 0; i < s.plmns.size(); i++) j.append(i == 0 ? "" : ",").append('"').append(s.plmns.get(i)).append('"');
        j.append("],\"tac\":").append(s.tac).append(",\"eci\":").append(s.cellIdentity).append(",\"enb\":").append(s.cellIdentity >> 8)
            .append(",\"cellId\":").append(s.cellIdentity & 255).append(",\"barred\":").append(s.barred).append(",\"qRxLevMinDbm\":").append(s.qRxLevMin)
            .append(",\"band\":").append(s.band);
        if (s.pMax != Integer.MIN_VALUE) j.append(",\"pMaxDbm\":").append(s.pMax);
        j.append(",\"schedule\":[");
        for (int i = 0; i < s.schedule.size(); i++) j.append(i == 0 ? "" : ",").append('"').append(s.schedule.get(i)).append('"');
        return j.append(']').toString();
    }

    private static String sib1Text(byte[] r, int d, int n, int earfcn, int pci) {
        Sib1 s = sib1(r, d, n);
        if (s == null) return null;
        StringBuilder t = new StringBuilder("SIB1");
        if (earfcn >= 0) t.append(' ').append(earfcn).append('/').append(pci);
        t.append(" · сети ");
        for (int i = 0; i < s.plmns.size(); i++) t.append(i == 0 ? "" : ", ").append(s.plmns.get(i));
        t.append(" · TAC ").append(s.tac).append(" · eNB ").append(s.cellIdentity >> 8).append('-').append(s.cellIdentity & 255)
            .append(" · B").append(s.band).append(" · q-RxLevMin ").append(s.qRxLevMin);
        if (s.pMax != Integer.MIN_VALUE) t.append(" · P-Max ").append(s.pMax);
        if (s.barred) t.append(" · сота закрыта");
        return t.toString();
    }

    /** NAS EPS: name, and non-null second element for messages sent by the phone. */
    private static String[] emm(byte[] r, int d, int n) {
        int h = (r[d] & 255) >> 4, pd = r[d] & 15;
        if (pd == 7 && h == 12) return new String[]{"Service Request", "ul"};
        int o = d;
        if (pd == 7 && h >= 1 && h <= 4) { o = d + 6; if (n < 8) return new String[]{"NAS (защищённое)", null}; pd = r[o] & 15; }
        if (pd == 7) {
            int t = r[o + 1] & 255;
            if (t == 0x45 && d + n - o > 6) return new String[]{"Detach Request", "ul"};   // only the one of the phone carries an identity
            return new String[]{EMM.getOrDefault(t, String.format(Locale.ROOT, "EMM 0x%02x", t)), EMM_UL.indexOf("," + t + ",") >= 0 ? "ul" : null};
        }
        if (pd == 2 && o + 2 < d + n) {
            int t = r[o + 2] & 255;
            return new String[]{ESM.getOrDefault(t, String.format(Locale.ROOT, "ESM 0x%02x", t)), ESM_UL.indexOf("," + t + ",") >= 0 ? "ul" : null};
        }
        return new String[]{"NAS PD " + pd, null};
    }

    /** Messages that carry a cause besides those named «Reject»; the cause stands right after the type. */
    private static final java.util.Set<String> CAUSED = new java.util.HashSet<>(java.util.Arrays.asList("Authentication Failure", "Authentication and Ciphering Failure",
        "EMM Status", "ESM Status", "MM Status", "GMM Status", "SM Status", "Deactivate PDP Context Request"));
    /** Cause of a NAS message with its name (24.301 9.9.3.9, 24.008 10.5.3.6 / 10.5.5.14 / 10.5.6.6 / 10.5.4.11), null without one. */
    private static String nasCause(int type, byte[] r, int d, int n, String name) {
        boolean eps = type == 0x321;
        if (!eps && type != 0x1a2 && (type < 0x191 || type > 0x194) || n < 2) return null;
        int end = d + n, o = d;
        if (eps && (r[d] & 15) == 7) { int h = (r[d] & 255) >> 4; if (h >= 1 && h <= 4) o = d + 6; if (o + 2 >= end) return null; }
        int pd = r[o] & 15;
        if (pd == 9) { String[] s = Causes.sms(r, o, end); return s == null ? null : s[1]; }
        if (eps && name.equals("Detach Request")) return o + 4 < end && end - o <= 6 && r[o + 3] == 0x53 ? Causes.mobility(r[o + 4] & 255, true) : null;   // the one of the network
        if (!name.contains("Reject") && !CAUSED.contains(name)) return null;
        if (pd == 3) {                                              // length, coding and location, the cause itself
            int c = o + 3 < end && (r[o + 3] & 0x80) == 0 ? o + 5 : o + 4;
            return c < end ? "#" + (r[c] & 127) + " " + Causes.call(r[c] & 127) : null;
        }
        if (type == 0x1a2 || eps && pd == 2) { o += eps ? 3 : 2; return o < end ? Causes.session(r[o] & 255) : null; }
        return o + 2 < end ? Causes.mobility(r[o + 2] & 255, eps) : null;
    }

    private static String[] gsmNas(byte[] r, int d, int n) {
        if (n < 2) return new String[]{"?", null};
        int pd = r[d] & 15, t = r[d + 1] & 255;
        switch (pd) {
            case 5: { t &= 0x3f; return new String[]{MM.getOrDefault(t, String.format(Locale.ROOT, "MM 0x%02x", t)), MM_UL.indexOf("," + t + ",") >= 0 ? "ul" : null}; }
            case 8: return new String[]{GMM.getOrDefault(t, String.format(Locale.ROOT, "GMM 0x%02x", t)), GMM_UL.indexOf("," + t + ",") >= 0 ? "ul" : null};
            case 10: return new String[]{SM.getOrDefault(t, String.format(Locale.ROOT, "SM 0x%02x", t)), SM_UL.indexOf("," + t + ",") >= 0 ? "ul" : null};
            case 3: { t &= 0x3f; return new String[]{CC.getOrDefault(t, String.format(Locale.ROOT, "CC 0x%02x", t)), null}; }
            case 6: return new String[]{gsmRr(t), null};
            case 9: { String[] s = Causes.sms(r, d, d + n); return new String[]{s == null ? String.format(Locale.ROOT, "SMS 0x%02x", t) : s[0], null}; }
            case 11: { t &= 0x3f; return new String[]{t == 0x3b ? "SS Register" : t == 0x3a ? "SS Facility" : t == 0x2a ? "SS Release Complete" : String.format(Locale.ROOT, "SS 0x%02x", t), null}; }
            default: return new String[]{"PD " + pd + String.format(Locale.ROOT, " 0x%02x", t), null};
        }
    }

    private static String gsmRr(int t) {
        return RR.getOrDefault(t, String.format(Locale.ROOT, "RR 0x%02x", t));
    }

    private static java.util.Map<Integer, String> map(Object... kv) {
        java.util.Map<Integer, String> m = new java.util.HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((Integer) kv[i], (String) kv[i + 1]);
        return m;
    }

    private static final java.util.Map<Integer, String> EMM = map(0x41, "Attach Request", 0x42, "Attach Accept", 0x43, "Attach Complete",
        0x44, "Attach Reject", 0x45, "Detach Request", 0x46, "Detach Accept", 0x48, "TAU Request", 0x49, "TAU Accept", 0x4a, "TAU Complete",
        0x4b, "TAU Reject", 0x4c, "Extended Service Request", 0x4e, "Service Reject", 0x50, "GUTI Reallocation Command",
        0x51, "GUTI Reallocation Complete", 0x52, "Authentication Request", 0x53, "Authentication Response", 0x54, "Authentication Reject",
        0x5c, "Authentication Failure", 0x55, "Identity Request", 0x56, "Identity Response", 0x5d, "Security Mode Command",
        0x5e, "Security Mode Complete", 0x5f, "Security Mode Reject", 0x60, "EMM Status", 0x61, "EMM Information",
        0x62, "Downlink NAS Transport", 0x63, "Uplink NAS Transport", 0x64, "CS Service Notification", 0x4d, "Control Plane Service Request", 0x4f, "Service Accept",
        0x68, "Downlink Generic NAS Transport", 0x69, "Uplink Generic NAS Transport");
    private static final String EMM_UL = ",65,67,72,74,76,81,83,92,86,94,95,99,";
    private static final java.util.Map<Integer, String> ESM = map(0xc1, "Activate Default EPS Bearer Request", 0xc2, "Activate Default EPS Bearer Accept",
        0xc3, "Activate Default EPS Bearer Reject", 0xc5, "Activate Dedicated EPS Bearer Request", 0xc6, "Activate Dedicated EPS Bearer Accept",
        0xc7, "Activate Dedicated EPS Bearer Reject", 0xc9, "Modify EPS Bearer Request", 0xca, "Modify EPS Bearer Accept",
        0xcd, "Deactivate EPS Bearer Request", 0xce, "Deactivate EPS Bearer Accept", 0xd0, "PDN Connectivity Request",
        0xd1, "PDN Connectivity Reject", 0xd2, "PDN Disconnect Request", 0xd9, "ESM Information Request", 0xda, "ESM Information Response",
        0xdb, "ESM Notification", 0xe8, "ESM Status", 0xcb, "Modify EPS Bearer Reject", 0xd3, "PDN Disconnect Reject", 0xd4, "Bearer Resource Allocation Request",
        0xd5, "Bearer Resource Allocation Reject", 0xd6, "Bearer Resource Modification Request", 0xd7, "Bearer Resource Modification Reject", 0xdc, "ESM Dummy Message", 0xeb, "ESM Data Transport");
    static String session(int type) { return ESM.getOrDefault(type, String.format(Locale.ROOT, "ESM 0x%02x", type)); }
    private static final String ESM_UL = ",194,195,198,199,202,203,206,208,210,212,214,218,";
    private static final java.util.Map<Integer, String> MM = map(0x01, "IMSI Detach Indication", 0x02, "Location Updating Accept",
        0x04, "Location Updating Reject", 0x08, "Location Updating Request", 0x11, "Authentication Reject", 0x12, "Authentication Request",
        0x14, "Authentication Response", 0x1c, "Authentication Failure", 0x18, "Identity Request", 0x19, "Identity Response",
        0x1a, "TMSI Reallocation Command", 0x1b, "TMSI Reallocation Complete", 0x21, "CM Service Accept", 0x22, "CM Service Reject",
        0x23, "CM Service Abort", 0x25, "CM Service Prompt", 0x28, "CM Re-establishment Request", 0x30, "MM Null", 0x24, "CM Service Request", 0x29, "Abort", 0x31, "MM Status", 0x32, "MM Information");
    private static final String MM_UL = ",1,8,20,28,25,27,35,36,40,";
    private static final java.util.Map<Integer, String> GMM = map(0x01, "GPRS Attach Request", 0x02, "GPRS Attach Accept", 0x03, "GPRS Attach Complete",
        0x04, "GPRS Attach Reject", 0x05, "GPRS Detach Request", 0x06, "GPRS Detach Accept", 0x08, "Routing Area Update Request",
        0x09, "Routing Area Update Accept", 0x0a, "Routing Area Update Complete", 0x0b, "Routing Area Update Reject", 0x0c, "GPRS Service Request",
        0x0d, "GPRS Service Accept", 0x0e, "GPRS Service Reject", 0x10, "P-TMSI Reallocation Command", 0x11, "P-TMSI Reallocation Complete",
        0x12, "Authentication and Ciphering Request", 0x13, "Authentication and Ciphering Response", 0x14, "Authentication and Ciphering Reject",
        0x1c, "Authentication and Ciphering Failure", 0x15, "GMM Identity Request", 0x16, "GMM Identity Response", 0x20, "GMM Status", 0x21, "GMM Information");
    private static final String GMM_UL = ",1,3,8,10,12,17,19,28,22,";
    private static final java.util.Map<Integer, String> SM = map(0x41, "Activate PDP Context Request", 0x42, "Activate PDP Context Accept",
        0x43, "Activate PDP Context Reject", 0x44, "Request PDP Context Activation", 0x46, "Deactivate PDP Context Request",
        0x47, "Deactivate PDP Context Accept", 0x48, "Modify PDP Context Request", 0x49, "Modify PDP Context Accept",
        0x4a, "Modify PDP Context Request", 0x4b, "Modify PDP Context Accept", 0x4c, "Modify PDP Context Reject", 0x4d, "Activate Secondary PDP Context Request",
        0x4e, "Activate Secondary PDP Context Accept", 0x4f, "Activate Secondary PDP Context Reject", 0x55, "SM Status",
        0x45, "Request PDP Context Activation Reject", 0x5b, "Request Secondary PDP Context Activation", 0x5c, "Request Secondary PDP Context Activation Reject", 0x5d, "SM Notification");
    private static final String SM_UL = ",65,73,74,77,";
    private static final java.util.Map<Integer, String> CC = map(0x01, "Alerting", 0x02, "Call Proceeding", 0x03, "Progress", 0x05, "Setup",
        0x07, "Connect", 0x08, "Call Confirmed", 0x0f, "Connect Acknowledge", 0x25, "Disconnect", 0x2d, "Release", 0x2a, "Release Complete",
        0x3d, "Status", 0x34, "Status Enquiry", 0x0e, "Emergency Setup", 0x04, "CC Establishment", 0x06, "CC Establishment Confirmed", 0x0b, "Recall", 0x09, "Start CC",
        0x17, "Modify", 0x1f, "Modify Complete", 0x13, "Modify Reject", 0x10, "User Information", 0x18, "Hold", 0x19, "Hold Acknowledge", 0x1a, "Hold Reject", 0x1c, "Retrieve",
        0x1d, "Retrieve Acknowledge", 0x1e, "Retrieve Reject", 0x39, "Congestion Control", 0x3e, "Notify", 0x35, "Start DTMF", 0x36, "Start DTMF Acknowledge", 0x37, "Start DTMF Reject",
        0x31, "Stop DTMF", 0x32, "Stop DTMF Acknowledge", 0x3a, "Facility");
    private static final java.util.Map<Integer, String> RR = map(0x3f, "Immediate Assignment", 0x39, "Immediate Assignment Extended",
        0x3a, "Immediate Assignment Reject", 0x21, "Paging Request Type 1", 0x22, "Paging Request Type 2", 0x24, "Paging Request Type 3",
        0x19, "System Information Type 1", 0x1a, "System Information Type 2", 0x02, "System Information Type 2bis", 0x03, "System Information Type 2ter",
        0x07, "System Information Type 2quater", 0x1b, "System Information Type 3", 0x1c, "System Information Type 4",
        0x1d, "System Information Type 5", 0x05, "System Information Type 5bis", 0x06, "System Information Type 5ter",
        0x1e, "System Information Type 6", 0x00, "System Information Type 13", 0x15, "Measurement Report", 0x16, "Classmark Change",
        0x2e, "Assignment Command", 0x29, "Assignment Complete", 0x2b, "Handover Command", 0x2c, "Handover Complete", 0x28, "Handover Failure", 0x2f, "Assignment Failure", 0x0d, "Channel Release",
        0x35, "Ciphering Mode Command", 0x34, "GPRS Suspension Request", 0x32, "Ciphering Mode Complete", 0x10, "Channel Mode Modify", 0x17, "Channel Mode Modify Acknowledge",
        0x12, "RR Status", 0x27, "Paging Response", 0x13, "Classmark Enquiry", 0x2d, "Physical Information",
        0x3b, "Additional Assignment", 0x08, "RR Cell Change Order", 0x23, "PDCH Assignment Command", 0x0a, "Partial Release", 0x0f, "Partial Release Complete", 0x14, "Frequency Redefinition",
        0x30, "Configuration Change Command", 0x31, "Configuration Change Acknowledge", 0x33, "Configuration Change Reject", 0x36, "Extended Measurement Report", 0x37, "Extended Measurement Order",
        0x38, "Application Information", 0x20, "Notification/NCH", 0x26, "Notification/Response", 0x04, "System Information Type 9", 0x18, "System Information Type 8", 0x1f, "System Information Type 7",
        0x3d, "System Information Type 16", 0x3e, "System Information Type 17", 0x40, "System Information Type 18", 0x41, "System Information Type 19", 0x42, "System Information Type 20",
        0x46, "System Information Type 21", 0x48, "DTM Assignment Failure", 0x49, "DTM Reject", 0x4a, "DTM Request", 0x4b, "Packet Assignment (DTM)", 0x4c, "DTM Assignment Command",
        0x4d, "DTM Information", 0x4e, "Packet Notification", 0x60, "UTRAN Classmark Change", 0x63, "Inter System to UTRAN Handover Command");

    /** GPRS/EGPRS RLC/MAC block (TS 44.060 10.3–10.4, 11.2.0): MAC payload type in bits 8–7 of octet 1; control blocks
     *  carry the 6-bit message type in octet 2. Only seen in recordings with packet access (Channel Request 11 bit / TBF). */
    private static String rlcMac(byte[] r, int d, int n, boolean ul) {
        if (n < 2) return "RLC/MAC";
        int pt = (r[d] & 255) >> 6;
        if (pt == 0) return ul ? "RLC data (вверх)" : "RLC data (вниз)";
        if (pt != 1) return "RLC/MAC управл.";
        int t = (r[d + 1] & 255) >> 2;
        String[] names = ul ? RLC_UL : RLC_DL;
        if (t < names.length && names[t] != null) return names[t];
        return String.format(Locale.ROOT, "RLC/MAC 0x%02x", t);
    }

    private static final String[] RLC_DL = {null, "Packet Cell Change Order", "Packet Downlink Assignment", "Packet Measurement Order",
        "Packet Polling Request", "Packet Power Control/Timing Advance", "Packet Queueing Notification", "Packet Timeslot Reconfigure",
        "Packet TBF Release", "Packet Uplink Ack/Nack", "Packet Uplink Assignment", "Packet Cell Change Continue", "Packet Neighbour Cell Data",
        "Packet Serving Cell Data", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
        "Packet Access Reject", "Packet Paging Request", "Packet PDCH Release", "Packet PRACH Parameters", "Packet Downlink Dummy Control Block"};
    private static final String[] RLC_UL = {"Packet Cell Change Failure", "Packet Control Acknowledgement", "Packet Downlink Ack/Nack",
        "Packet Uplink Dummy Control Block", "Packet Measurement Report", "Packet Resource Request", "Packet Mobile TBF Status",
        "Packet PSI Status", "EGPRS Packet Downlink Ack/Nack", "Packet Pause", "Packet Enhanced Measurement Report",
        "Additional MS Radio Access Capabilities", "Packet Cell Change Notification", "Packet SI Status"};

    private static String hex(byte[] r, int o, int n) {
        StringBuilder s = new StringBuilder(2 * n);
        for (int i = 0; i < n; i++) s.append(String.format(Locale.ROOT, "%02x", r[o + i] & 255));
        return s.toString();
    }

    private static int u16(byte[] r, int o) { return (r[o] & 255) | (r[o + 1] & 255) << 8; }
    private static int u32(byte[] r, int o) { return u16(r, o) | u16(r, o + 2) << 16; }

    /** Most-significant-bit-first reader for unaligned PER. */
    static final class Bits {
        private final byte[] r;
        private final int end;
        private int bit;
        Bits(byte[] r, int o, int n) { this.r = r; this.bit = 8 * o; this.end = 8 * (o + n); }
        private Bits(byte[] r, int bit, int end, boolean bits) { this.r = r; this.bit = bit; this.end = end; }
        void skip(int n) { if (bit + n > end) throw new IndexOutOfBoundsException(); bit += n; }
        boolean flag() { return read(1) == 1; }
        int left() { return end - bit; }
        /** Unconstrained PER length determinant (unaligned). */
        int length() {
            if (read(1) == 0) return read(7);
            if (read(1) == 0) return read(14);
            throw new IndexOutOfBoundsException();
        }
        /** Reader over the next {@code bits} bits; this reader moves past them. */
        Bits sub(int bits) { Bits s = new Bits(r, bit, bit + bits, true); skip(bits); return s; }
        /** Extension additions after the root of a SEQUENCE whose extension bit was set: one reader per present addition (null if absent). */
        Bits[] extensions() {
            if (read(1) != 0) throw new IndexOutOfBoundsException();
            int n = read(6) + 1;
            boolean[] present = new boolean[n];
            for (int i = 0; i < n; i++) present[i] = flag();
            Bits[] out = new Bits[n];
            for (int i = 0; i < n; i++) if (present[i]) out[i] = sub(8 * length());
            return out;
        }
        int read(int n) {
            int v = 0;
            for (int i = 0; i < n; i++, bit++) {
                if (bit >= end) throw new IndexOutOfBoundsException();
                v = v << 1 | ((r[bit >> 3] >> (7 - (bit & 7))) & 1);
            }
            return v;
        }
    }
}
