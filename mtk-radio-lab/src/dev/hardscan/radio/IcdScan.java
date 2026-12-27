package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ICD records that the modem carries in internal message 0xd673 (MSG_ID_MT_SAF_ICD_INFO_IND, stream 0x00).
 * Local structure, 40 bytes: … | u32 ICD code @12 | …; the peer buffer is the ICD record itself.
 * The destination module tells the SIM: 0x3b0 = SIM1, 0x3b1 = SIM2.
 *
 * Code 0x415f, 2084 bytes: LTE component carriers with their measurements, about once a second per SIM.
 *  - @16 u8 number of carriers; carrier configs of 32 bytes from @28:
 *    u16 PCI (0xffff = none) | u16 | u32 DL EARFCN | u32 UL EARFCN | …  (index 0 = PCell)
 *  - measurement blocks of 192 bytes from @166, one per carrier, s16 in whole dB:
 *    +14 RSSI rx0, rx1 | +18 RSRP rx0, rx1 | +22 RSRQ rx0, rx1 | +26 SINR rx0, rx1 | +30 RSRP | +32 RSRQ | +34 SINR
 *    +168 RSSI rx0..rx3 | +176 RSRP rx0..rx3 | +184 SINR rx0..rx3 (-255 = no such antenna).
 *    RSRP -140 = carrier not measured (configured but not active).
 * Checked against the EL1 cell trace: RSRP/RSSI per antenna within 1 dB for PCell and SCell.
 */
final class IcdScan {
    static final int MSG = 0xd673, CA_MEAS = 0x415f;
    private static final int CFG = 28, BLOCK = 166, BLOCK_SIZE = 192, MAX_CC = 4;
    private static final long FRESH_MS = 10000;

    long messages, decoded;
    // Import evidence: count validated LTE rows after suppression, not probes or control messages.
    long lteRows;
    final RadioEvents events;

    IcdScan() { this(new RadioEvents()); }

    IcdScan(RadioEvents events) { this.events = events; }

    long handovers() { return hoCount[0] + hoCount[1]; }

    long releases() { return releaseCount[0] + releaseCount[1]; }

    long rrcSetups() { return setups[0] + setups[1]; }

    long rrcFailures() { return setupFails[0] + setupFails[1]; }
    long rrcFailureSeries() { return failSeries[0] + failSeries[1]; }
    long pingPongs() { return pingPong[0] + pingPong[1]; }

    static final class Cc {
        int index, earfcn, ulEarfcn, pci, rsrp, rsrq, sinr;
        int[] rssi2 = new int[2], rsrp2 = new int[2], rssi4 = new int[4], rsrp4 = new int[4], sinr4 = new int[4], raw = new int[4];
        boolean measured;
    }

    @SuppressWarnings("unchecked")
    private final List<Cc>[] carriers = new List[]{new ArrayList<Cc>(), new ArrayList<Cc>()};
    private final long[] ms = new long[2];
    // Last measured values of each carrier: 0x415f alternates measured and empty rows for an SCell (1797361066029).
    private final Cc[][] goodCc = new Cc[2][8];
    private final long[][] goodMs = new long[2][8];
    private final String[] lastRow = new String[2];
    private final StringBuilder pending = new StringBuilder();
    private static final int BSR = 0x1d64d; // P34: (0x7593 << 2) | 1, plus SIM slot.
    private final Bsr[] bsr = new Bsr[2];

    static final class Bsr {
        final long at;
        final int type, triggerMask, lcg, ce;
        final boolean extended;

        Bsr(long at, int type, int triggerMask, boolean extended, int ce) {
            this.at = at; this.type = type; this.triggerMask = triggerMask; this.extended = extended; this.ce = ce;
            lcg = type == 0 ? -1 : (ce >> 22) & 3;
        }

        int index(int group) { return type == 0 ? (ce >> (18 - 6 * group)) & 63 : (ce >> 16) & 63; }

        String label() { return type == 0 ? "длинный" : type == 1 ? "короткий" : "усечённый"; }
    }

    Bsr bsr(int slot) { return bsr[slot]; }

    private void bsr(byte[] r, int b, int n, int slot, long nowMs) {
        if (n != 8 || (r[b] & 255) != 1) return;
        int header = u16(r, b + 1), type = header >>> 14;
        if (type == 3 || ((header >>> 10) & 15) > 9) return;
        int flags = r[b + 3] & 255;
        int ce = ((r[b + 4] & 255) << 16) | ((r[b + 5] & 255) << 8) | (r[b + 6] & 255);
        Bsr v = new Bsr(nowMs, type, flags & 15, (flags & 16) != 0, ce);
        bsr[slot] = v;
        decoded++;
        pending.append("{\"source\":\"%SRC%.lte_bsr\",\"sim\":").append(slot + 1)
            .append(",\"elapsedMs\":").append(nowMs).append(",\"bsrType\":").append(type)
            .append(",\"triggerMask\":").append(v.triggerMask).append(",\"extended\":").append(v.extended ? 1 : 0);
        for (int group = 0; group < 4; group++)
            if (type == 0 || group == v.lcg) pending.append(",\"lcg").append(group).append("Index\":").append(v.index(group));
        pending.append("}\n");
    }

    void record(byte[] r, int len, long nowMs) {
        if (len < 72 || (r[5] & 255) != 0 || u16(r, 14) != MSG) return;
        long ll = u32(r, 16), pl = u32(r, 20);
        if (ll < 16 || 32 + ll + pl > len) return;
        messages++;
        int dst = u16(r, 10), slot = dst - 0x3b0;
        if (slot < 0 || slot > 1) return;
        long code = u32(r, 32 + 12);
        int p = (int) (32 + ll), body = p + 8, n = (int) pl - 8;
        if (code == CA_MEAS) {
            if (pl >= BLOCK + BLOCK_SIZE * MAX_CC) carriers(r, p, slot, nowMs);
            return;
        }
        // Codes of the other families come in pairs: the SIM1 code and the SIM2 code = SIM1 code + 1.
        long base = code - slot;
        if (n <= 0) return;
        if (base == CELL && n >= 34) cell(r, body, slot, nowMs);
        else if (base == CA_CONFIG && n >= 20) caConfig(r, body, n, slot, nowMs);
        else if (base == DL_RATE && n >= 16) rate(slot, true, u32(r, body + 8) | (long) u32(r, body + 12) << 32, nowMs);
        else if (base == UL_RATE && n >= 8) rate(slot, false, u32(r, body + 4), nowMs);
        else if (base == PDN && n >= 16) apn(r, body, n, slot, nowMs);
        else if (base == UL_HARQ && n >= 12 + 132) ulHarq(r, body, n, slot, nowMs);
        else if (base == UL_SCHED) ulSched(r, body, n, slot, nowMs);
        else if (base == UL_PDCP && n >= 8) ulPdcp(r, body, n, slot, nowMs);
        else if (base == MEAS_REPORT && n >= 308) measReport(r, body, n, slot, nowMs);
        else if (base == MEAS_CONFIG && n >= 4) measConfig(r, body, n, slot, nowMs);
        else if (base == HANDOVER && n >= 24) { lastHandover[slot] = nowMs; invalidate(slot, nowMs); handover(r, body, slot, nowMs); }
        else if (base == BEARERS && n >= 8) bearers(r, body, n, slot, nowMs);
        else if (base == RLF && n == 4) rlf(r, body, slot, nowMs);
        else if (base == RRC_STATE && n >= 3) rrcState(r, body, slot, nowMs);
        else if (base == PHR && n >= 4) phr(r, body, slot, nowMs);
        else if (base == BSR) bsr(r, body, n, slot, nowMs);
        else if ((base == PDSCH0 || base == PDSCH1) && n >= 12) pdsch(r, body, base == PDSCH0 ? 0 : 1, slot, nowMs);
        else if (base == UL_TPUT && n >= 12) ulTput(r, body, slot, nowMs);
        else if (base == TA_EVENT || base == RACH_INFO || base == RACH_ATTEMPT) {
            taReportAt[slot] = nowMs;
            if (base == TA_EVENT && n >= 5) taEvent(r, body, slot, nowMs);
            else if (base == RACH_INFO && n >= 32) rachInfo(r, body, n, slot, nowMs);
            else if (base == RACH_ATTEMPT && n == 32 && (r[body] & 255) == 1) rachAttempt(r, body, slot, nowMs);
        }
    }

    /** Records of IcdNative with a reader here. The others also come as 0xd673 and must not be counted twice; the cell is
     *  taken only until 0xd673 has named it, so that TAC and ECellID need not wait for the next change. */
    void nativeRecord(int code, int slot, byte[] r, int body, int n, long nowMs) {
        if (code == 0x7100) {
            if (n >= 34 && !cellIds[slot].containsKey(r[body + 1] & 255) && u32(r, body + 4) <= 70000) cell(r, body, slot, nowMs);
            return;
        }
        if (code == 0x7606) { rrcTimer(r[body + 1] & 255, r[body + 2] & 255, u32(r, body + 4), slot, nowMs); return; }
        if (code == 0x7582) {
            int why = (int) bits(r, body, 28, 3);
            if (n == 16 && (r[body] & 255) == 1 && why < RACH_REASON.length) { rachReason[slot] = why; rachReasonAt[slot] = nowMs; }
            return;
        }
        taReportAt[slot] = nowMs;
        if (code == 0x7588 && n >= 5) taEvent(r, body, slot, nowMs);
        else if (code == 0x7006 && n >= 32) rachInfo(r, body, n, slot, nowMs);
        else if (code == 0x7581 && n == 32 && (r[body] & 255) == 1) rachAttempt(r, body, slot, nowMs);
    }

    /** EL2_MAC_RACH_Attempt_Reason_Event: why the MAC began the access. */
    static final String[] RACH_REASON = {"Connection Request", "RLF", "UL Data Arrival", "PDCCH Order", "Handover"};
    private final int[] rachReason = new int[2];
    private final long[] rachReasonAt = new long[2];
    private final long[] searchFrom = new long[2], answerFrom = new long[2];
    /** What the timers add to a failure: T311 is the search for a cell after it, T301 the wait for the answer of that cell. */
    private void rrcTimer(int name, int state, long left, int slot, long nowMs) {
        if (name == 1 || name == 7) {
            long[] from = name == 1 ? answerFrom : searchFrom;
            if (state == 0) { from[slot] = left; return; }
            String t = name == 1 ? "T301" : "T311", what = name == 1 ? "ответ на переустановление" : "сота найдена";
            if (state == 1 && from[slot] >= left && from[slot] > 0) events.lte.add(nowMs, slot, "LTE_RRC_Timer", t + " · " + what + " через " + (from[slot] - left) + " мс");
            else if (state == 2) events.lte.add(nowMs, slot, "LTE_RRC_Timer", t + " истёк: " + (name == 1 ? "нет ответа соты" : "сота не найдена"));
            from[slot] = 0;
        } else if (state == 2 && name == 0) events.lte.add(nowMs, slot, "LTE_RRC_Timer", "T300 истёк: нет ответа на запрос RRC");
        else if (state == 2 && name == 4) events.lte.add(nowMs, slot, "LTE_RRC_Timer", "T304 истёк: хэндовер не завершён");
    }

    /** ICD records from the MDDB ICD document (stream code = (0x10000 + document code) << 2 | 1, SIM2 = +1):
     *  0x5c01d / 0x5c021 = EL1_MIMO_PDSCH_Throughput0 / 1 (0x7007 / 0x7008), 0x5c00d = EL1_UL_Throughput (0x7003).
     *  Once per second per serving cell index: bits/s, BLER and iBLER %, TB count (DL). Bit fields LSB first after
     *  the u8 version (v3 seen): SFN 10, SF 4, cell index 3, total CC 4, reserved 3, throughput 32, BLER 7, iBLER 7,
     *  TB number 10 (DL). Checked on 1796910299934: DL sum 56.4 Mbit/s against 54.7 Mbit/s of the IP rate. */
    static final int PDSCH0 = 0x5c01d, PDSCH1 = 0x5c021, UL_TPUT = 0x5c00d;
    /** ICD only with ICD+: EL2_MAC_Timing_Advance_Event 0x7588 and EL1_RACH_Information 0x7006 (MDDB layouts). */
    static final int TA_EVENT = 0x1d621, RACH_INFO = 0x5c019, RACH_ATTEMPT = 0x1d605;
    private final long[] taReportAt = new long[2];
    private final AccessTa[] accessTa = new AccessTa[2];

    private static final class AccessTa {
        final long at;
        final int value, earfcn, pci;
        AccessTa(long at, int value, int earfcn, int pci) {
            this.at = at; this.value = value; this.earfcn = earfcn; this.pci = pci;
        }
    }

    private final RachOutcome[] rachOutcome=new RachOutcome[2];
    private static final String[] RACH_RESULT={"Success","Failure at MSG2","CR timer expired","CR failure","Aborted"};

    private static final class RachOutcome {
        final long at,epoch;
        final int earfcn,pci,tries,result;
        final boolean contention;
        RachOutcome(long at,long epoch,int earfcn,int pci,int tries,int result,boolean contention) {
            this.at=at;this.epoch=epoch;this.earfcn=earfcn;this.pci=pci;
            this.tries=tries;this.result=result;this.contention=contention;
        }
    }

    /** P34 0x7581 v1, 32 bytes. Failure can occur without RAR or Timing Advance. */
    private void rachAttempt(byte[] r, int b, int slot, long nowMs) {
        int pci=u16(r,b+10),earfcn=u16(r,b+12);
        if (pci>503 || earfcn==0xffff) return;
        int tries=r[b+1]&255,result=(int)bits(r,b,16,3);
        boolean contention=bits(r,b,19,1)!=0,rar=bits(r,b,63,1)!=0;
        boolean outcomeValid=result<RACH_RESULT.length;
        if (outcomeValid) {
            decoded++;
            rachOutcome[slot]=new RachOutcome(nowMs,emTaEpoch(slot),earfcn,pci,tries,result,contention);
            pending.append("{\"source\":\"%SRC%.lte_rach_outcome\",\"sim\":").append(slot+1)
                .append(",\"elapsedMs\":").append(nowMs).append(",\"earfcn\":").append(earfcn)
                .append(",\"pci\":").append(pci).append(",\"preambleTxCount\":").append(tries)
                .append(",\"resultCode\":").append(result).append(",\"contentionBased\":").append(contention)
                .append(",\"rarReceived\":").append(rar).append("}\n");
        }
        if(!rar)return; // Do not interpret the TA slot in a failed RAR.
        int value=(int)bits(r,b,52,11);
        if(value>1282)return;
        accessTa[slot] = new AccessTa(nowMs,value,earfcn,pci);
        if(!outcomeValid)decoded++;
        pending.append("{\"source\":\"%SRC%.lte_rar_ta\",\"sim\":").append(slot+1)
            .append(",\"elapsedMs\":").append(nowMs).append(",\"ta\":").append(value)
            .append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci)
            .append(",\"taMeters\":").append(Math.round(value*78.12)).append("}\n");
    }
    /** [slot] N_TA in 16·Ts units from the RAR, then corrected by the MAC CE commands (cmd − 31); −1 unknown. */
    private final int[] taAbs = {-1, -1}, taCmds = new int[2], taLastCmd = {-1, -1}, taTimer = new int[2];
    private final long[] anchor = new long[2], taMs = new long[2], taBoundary = new long[2];
    private String[] rachText = new String[2];
    private final long[] rachMs = new long[2];
    private final String[][] expertRach = new String[2][];
    private final long[] expertRachEpoch = new long[2];

    private final DmfRach dmfRach = new DmfRach();
    /** The EM frame names the SIM of a finished access; the DMF text often leaves both possible. */
    void emAccess(int slot, int reason, long nowMs) {
        int dmf = reason == 0 || reason == 1 || reason == 2 ? reason : reason == 5 ? 4 : -1;
        if (dmf >= 0) dmfRach.resolve(slot, dmf, nowMs);
    }
    /** Last attempt the DMF text gives to this SIM, or null. */
    DmfRach.Shown rachAttempt(int slot) { return dmfRach.shown(slot, screenSince); }
    private final java.util.List<java.util.TreeMap<Integer,long[]>> dmfBearers =
        java.util.Arrays.asList(new java.util.TreeMap<>(), new java.util.TreeMap<>());
    private int pairQci=-1, pairPs;
    private long pairOffset;

    /**
     * QCI of a bearer from the text: "qci", then its "eps_bearer_id" under the same SIM mark. A lone "qci" often carries
     * the mark of the other SIM; the pairs agreed with NAS and with each other in 110 of 110 cases.
     */
    synchronized void dmfBearer(String field, int value, int ps, long offset, long now) {
        if (field.equals("qci")) { pairQci=value; pairPs=ps; pairOffset=offset; return; }
        int qci=pairQci; pairQci=-1;
        if (ps!=pairPs || ps<0 || ps>1 || offset<=pairOffset || offset-pairOffset>200 || qci<1 || qci>9 || value<5 || value>15) return;
        dmfBearers.get(ps).put(value,new long[]{qci,now});
    }
    /** Bearer number to QCI, without those the network closed later (OtaScan.expertClosed; key 0 is all of them). */
    synchronized java.util.Map<Integer,Integer> textBearers(int slot, java.util.Map<Integer,Long> closed) {
        java.util.Map<Integer,Integer> live=new java.util.TreeMap<>();
        for (java.util.Map.Entry<Integer,long[]> b : dmfBearers.get(slot).entrySet()) {
            long at=b.getValue()[1];
            if (at>=screenSince && at>closed.getOrDefault(0,Long.MIN_VALUE) && at>closed.getOrDefault(b.getKey(),Long.MIN_VALUE))
                live.put(b.getKey(),(int)b.getValue()[0]);
        }
        return live;
    }

    void dmfRach(String field, int value, int ps, long nowMs) {
        DmfRach.Shown[] old = {dmfRach.shown(0, 0), dmfRach.shown(1, 0)};
        dmfRach.accept(field, value, ps, nowMs, rrc, pending);
        for (int slot = 0; slot < 2; slot++) {
            DmfRach.Shown a = dmfRach.shown(slot, 0);
            if (a != old[slot] && a != null && a.result != 0)
                events.lte.add(nowMs, slot, "LTE_RACH_Attempt_Failed", DmfRach.RESULT[a.result] + ", try: " + a.tries);
        }
    }

    private final DmfRank dmfRank = new DmfRank();
    void dmfRank(String field, int value, long nowMs) {
        int band = dmfRank.accept(field, value);
        if (band >= 0) dmfRank.add(rankSlot(band, nowMs), nowMs);
    }

    DmfRank.Usage rankUsage(int slot, long now) { return dmfRank.usage(slot, now, emTaEpoch(slot), screenSince); }

    /** RI is reported only while connected: the one connected SIM whose measured PCell is on this band. */
    private int rankSlot(int band, long now) {
        int match = -1;
        for (int slot = 0; slot < 2; slot++) {
            Cc pc = emPcell(slot);
            boolean near = pc != null && now >= ms[slot] && now - ms[slot] <= 4000;
            double[] own = near ? RadioState.lteBand(pc.earfcn) : null;
            boolean connected = rrc[slot] == 4;
            // A recording can start inside a connection: until an RRC state is seen, a CQI in a fresh measurement
            // means the SIM is connected, and no CQI that it is not.
            boolean unknown = rrc[slot] < 0 && near && pc.raw[1] >= 0;
            if (!connected && !unknown) continue;
            if (own == null) return -1;
            if ((int) own[0] != band) continue;
            if (match >= 0) return -1;
            match = slot;
        }
        return match;
    }

    /** The access that ended just before this time succeeded with its first preamble. */
    boolean singlePreamble(int slot,long at) {
        DmfRach.Shown a=dmfRach.shown(slot,Math.max(screenSince,at-1600));
        return a!=null && a.at<=at+150 && a.tries==1 && a.result==0;
    }

    String[] expertRach(int slot,long now,OtaScan ota) {
        String[] out = new String[22];
        if (rlfText[slot]!=null && rlfMs[slot]>=screenSince) out[18]=rlfText[slot];
        if (rrcKnown(slot,now) && rrc[slot]!=1) {
            out[0] = RRC_NAMES[rrc[slot]];
            if (rrc[slot]==3 || (rrc[slot]==4 && rrcCause[slot]==0x20)) out[1] = "Connection Request";
            else if (rrc[slot]==4 && reestablishment(rrcCause[slot])!=null) out[1] = "RRC Reestablishment";
        }
        if (out[1]==null && rachReasonAt[slot]>=screenSince && rachReasonAt[slot]>0 && fresh(rachReasonAt[slot],now)) out[1] = RACH_REASON[rachReason[slot]];
        if (expertRach[slot]!=null && expertRachEpoch[slot]==emTaEpoch(slot) && fresh(rachMs[slot],now)) {
            // A MSG1 report does not establish that it was the first attempt.
            out[5] = expertRach[slot][0]; out[10] = expertRach[slot][1]; out[11] = expertRach[slot][2];
        }
        Cc pc=emPcell(slot);
        RachOutcome a=rachOutcome[slot];
        out[16]=a==null||a.at<screenSince?"No MAC report":
            a.epoch!=emTaEpoch(slot)?"Connection changed":
            !fresh(a.at,now)?"Report stale":
            pc==null||!fresh(ms[slot],now)?"PCell unconfirmed":
            a.earfcn!=pc.earfcn||a.pci!=pc.pci?"Different PCell":"Shown";
        if (pc!=null && fresh(ms[slot],now)) {
            if("Shown".equals(out[16])) {
                if(a.tries>0)out[8]=Integer.toString(a.tries);
                out[10]=a.contention?"Contention Based":"Contention Free";out[11]=RACH_RESULT[a.result];
            }
            int[] cfg=ota.expertRachConfig(slot,pc.earfcn,pc.pci,screenSince);
            String old="";
            if (cfg!=null) out[17]=ota.expertRachFromHandover(slot)?"команда хэндовера":"эта запись";
            else {
                // The phone does not read SIB2 again on a cell it knows: show the stored one of this very cell, marked.
                OtaScan.CellSi si=ota.cellInfo(slot,pc.earfcn,pc.pci);
                if (si!=null && si.rach!=null) {
                    cfg=si.rach; old=" ↺";
                    out[17]="сохранён "+new java.text.SimpleDateFormat("dd.MM HH:mm",Locale.ROOT).format(new java.util.Date(si.rachWallMs));
                }
            }
            if (cfg!=null) {
                if(cfg[0]>0) out[6] = cfg[0]+old;
                out[7] = cfg[1] + " дБ"+old; out[12] = cfg[2] + " мс"+old;
                if(cfg.length>=5) { out[13]=cfg[3]+" мс"+old;out[14]=(cfg[4]!=0?"Extended CP":"Normal CP")+old; }
                String ra=cfg.length>=6?LteSib.raRnti(cfg[5],pc.earfcn):null;
                if(ra!=null)out[3]=ra+old;
                if(cfg.length>=6&&cfg[5]>=0)out[21]=cfg[5]+old;
            }
        }
        DmfRach.Shown last=dmfRach.shown(slot,screenSince);
        if(last!=null && !"Shown".equals(out[16])) {
            out[1]=DmfRach.REASON[last.reason];
            out[8]=Integer.toString(last.tries);out[11]=DmfRach.RESULT[last.result];
            out[16]="Последняя попытка · "+last.clock;
        }
        OtaScan.RachUe ue=ota.expertRachUe(slot,now,screenSince);
        if(ue!=null)out[15]=ue.preambles+" · "+(ue.contention?"коллизия была":"без коллизии")+" · "+(now-ue.at)/1000+" с назад";
        return out;
    }

    /** 0x7588 v1: timer 14 (subframes, 0 = infinity) | TA command 6 | SF 4 | SFN 10. */
    private void taEvent(byte[] r, int b, int slot, long nowMs) {
        if ((r[b] & 0xff) != 1) return;
        int timer = (int) bits(r, b, 8, 14), cmd = (int) bits(r, b, 22, 6);
        decoded++;
        boolean anchored = hasTaAnchor(slot, nowMs);
        taCmds[slot]++; taLastCmd[slot] = cmd; taTimer[slot] = timer; taMs[slot] = nowMs;
        if (anchored) taAbs[slot] = Math.max(0, Math.min(1282, taAbs[slot] + cmd - 31));
        pending.append("{\"source\":\"%SRC%.lte_ta_command\",\"sim\":").append(slot + 1).append(",\"taCommand\":").append(cmd)
            .append(",\"adjust\":").append(cmd - 31).append(",\"timerSf\":").append(timer)
            .append(anchored ? ",\"taEstimate\":" + taAbs[slot] : "").append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x7006 v1/v2: SFN 10 | SF 4 | res 10 | MSG1 (64/96) | MSG2 64 | MSG3 64 | MSG4 32; bit offsets after the u8 version. */
    private void rachInfo(byte[] r, int b, int n, int slot, long nowMs) {
        int ver = r[b] & 0xff;
        if (ver != 1 && ver != 2) return;
        int m1 = 8 + 24, m2 = m1 + (ver == 2 ? 96 : 64), m3 = m2 + 64, m4 = m3 + 64;
        if ((m4 + 32) / 8 > n) return;
        decoded++;
        boolean v1 = bits(r, b, m1, 1) != 0, v2 = bits(r, b, m2, 1) != 0, v3 = bits(r, b, m3, 1) != 0, v4 = bits(r, b, m4, 1) != 0;
        int power = (short) bits(r, b, m1 + 32, 16), prachCfg = (int) bits(r, b, m1 + 48, 6), format = (int) bits(r, b, m1 + 54, 3);
        boolean contentionFree = bits(r, b, m2 + 1, 1) != 0, taValid = bits(r, b, m2 + 19, 1) != 0;
        int ta = (int) bits(r, b, m2 + 20, 11);
        taValid &= ta <= 1282;
        int mcs = (int) bits(r, b, m3 + 1, 5), nrb = (int) bits(r, b, m3 + 15, 7);
        int tpc = (byte) bits(r, b, m3 + 56, 8);
        boolean cr = bits(r, b, m4 + 1, 1) != 0;
        StringBuilder j = new StringBuilder("{\"source\":\"%SRC%.lte_rach\",\"sim\":").append(slot + 1).append(",\"version\":").append(ver);
        StringBuilder t = new StringBuilder();
        if (v1) { j.append(",\"prachPowerDbm\":").append(power).append(",\"prachConfig\":").append(prachCfg).append(",\"preambleFormat\":").append(format);
            t.append("MSG1 ").append(power).append(" дБм (PRACH cfg ").append(prachCfg).append(')'); }
        if (v2) { j.append(",\"contentionFree\":").append(contentionFree);
            t.append(" · RAR").append(contentionFree ? " (бесконфликтный)" : "");
            if (taValid) { j.append(",\"ta\":").append(ta).append(",\"taMeters\":").append(Math.round(ta * 78.12));
                t.append(String.format(Locale.ROOT, " TA %d (≈ %.2f км)", ta, ta * 0.07812));
                anchor[slot] = nowMs; taAbs[slot] = ta; taCmds[slot] = 0; taMs[slot] = nowMs; } }
        else if (v1) t.append(" · RAR нет");
        if (v3) { j.append(",\"msg3Mcs\":").append(mcs).append(",\"msg3Rb\":").append(nrb).append(",\"msg3Tpc\":").append(tpc);
            t.append(" · MSG3 MCS ").append(mcs).append(", ").append(nrb).append(" RB"); }
        if (v4) { j.append(",\"contention\":\"").append(cr ? "success" : "fail").append('"'); t.append(" · MSG4 ").append(cr ? "успех" : "неудача"); }
        // A packet with no accepted display fields cannot clear retained readings.
        if (v1 || v2 || v3 || v4) rachText[slot] = t.toString();
        if ((v1 && power>=-70 && power<=50) || v2 || v4) {
            rachMs[slot] = nowMs;
            expertRachEpoch[slot] = emTaEpoch(slot);
            expertRach[slot] = new String[]{v1 && power>=-70 && power<=50 ? power+" дБм":null,
                v2?(contentionFree?"Contention Free":"Contention Based"):null,
                v4?(cr?"Success":"Failure"):null};
        }
        pending.append(j).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (v2 && taValid) events.add(nowMs, slot, "RACH: " + t);
    }

    /** TA and RACH lines (ICD+ only); false when the modem sent none. */
    boolean taText(StringBuilder t, int slot, long nowMs) {
        int len = t.length();
        if (taMs[slot] != 0) {
            t.append("  TA");
            if (hasTaAnchor(slot, nowMs)) t.append(String.format(Locale.ROOT, " ≈ %d (%.2f км; RAR + %d команд MAC)", taAbs[slot], taAbs[slot] * 0.07812, taCmds[slot]));
            else t.append(": команд MAC ").append(taCmds[slot]).append(", нет RAR для текущего подключения");
            if (taLastCmd[slot] >= 0) t.append(" · последняя команда ").append(taLastCmd[slot] - 31 >= 0 ? "+" : "").append(taLastCmd[slot] - 31)
                .append(" · таймер ").append(taTimer[slot] == 0 ? "∞" : taTimer[slot] + " мс");
            t.append('\n');
        }
        if (rachText[slot] != null) t.append("  RACH: ").append(rachText[slot]).append('\n');
        return t.length() > len;
    }
    // Each row has its own clock. Replace the row, never mutate a published snapshot.
    private final RadioState.DlRow[][][] dlStat = new RadioState.DlRow[2][8][2];
    private final long[][] ulStat = new long[2][];
    private final long[] ulStatMs = new long[2];

    private static long bits(byte[] r, int b, int off, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) {
            int bit = off + i;
            if ((r[b + (bit >> 3)] >> (bit & 7) & 1) != 0) v |= 1L << i;
        }
        return v;
    }

    // Keep the card independent of the per-codeword BLER cache.
    private final long[][] reception = new long[2][8];
    private final long[] binding = new long[2];

    // Offline only. NSG nowMs is a buffer offset. Only modem ticks can order the evidence.
    static final class ImportDl {
        long clock = -1, total;
        final long[] config = {-1,-1};
        final long[][] identity = new long[2][8];
        final java.util.Map<String,long[]> known = new java.util.TreeMap<>(), unknown = new java.util.TreeMap<>();

        void reset(int slot) {
            config[slot] = -1;
            java.util.Arrays.fill(identity[slot], -1);
        }

        void tick(long t) {
            if (t < clock || t < 0) { reset(0); reset(1); }
            clock = t;
        }

        void add(int slot, int index, CellId id, boolean positive) {
            String key = "SIM " + (slot + 1) + " · " + (index == 0 ? "PCell" : "SCell " + index);
            long start = config[slot], pc = identity[slot][0], cc = identity[slot][index];
            boolean bound = id != null && start >= 0 && pc > start && cc > start
                && clock > pc && clock > cc && clock - start <= 60000 * TICKS_PER_MS;
            String full = bound ? key + " · " + id.earfcn + "/" + id.pci : key;
            if (bound && known.size() >= 128 && !known.containsKey(full)) bound = false;
            (bound ? known : unknown).computeIfAbsent(bound ? full : key, k -> new long[2])[positive ? 0 : 1]++;
            total++;
        }

        String summary() {
            if (total == 0) return "LTE PDSCH · нет записей";
            StringBuilder b = new StringBuilder("LTE PDSCH · строк: ").append(total);
            append(b, "Привязаны · EARFCN/PCI", known);
            append(b, "Без привязки к соте · только индекс", unknown);
            return b.append("\n0/0 — оба поля равны нулю в строке. Длительность неизвестна.").toString();
        }

        private void append(StringBuilder b, String title, java.util.Map<String,long[]> rows) {
            if (rows.isEmpty()) return;
            b.append("\n").append(title);
            rows.forEach((label,n) -> {
                b.append("\n").append(label);
                if (n[0] > 0) b.append(" · приём: ").append(n[0]);
                if (n[1] > 0) b.append(" · 0/0: ").append(n[1]);
            });
        }
    }
    ImportDl imported;

    private final String[] ulScreen = new String[2];
    private final long[] lastHandover = new long[2];
    private final long[] servingSince = new long[2];
    private final boolean[] rxCurrent = new boolean[2];

    // Display only. Never feed these values back into measurement or export paths.
    private final RadioState.Carrier[][] previous = new RadioState.Carrier[2][8];
    private final RadioState.DlRow[][][] boundDl = new RadioState.DlRow[2][8][2];
    private final RadioState.DlRow[][][] boundBler = new RadioState.DlRow[2][8][2];
    // Nearby measured CC0 is evidence for PCell BLER only, never CA or throughput.
    private final long[] nearTick = {-1, -1}, nearAt = new long[2], nearScreen = new long[2];
    private final int[] nearChannel = {-1,-1}, nearPci = {-1,-1};
    private final RadioState.DlRow[][] nearBler = new RadioState.DlRow[2][2];

    private void clearNear(int slot) {
        nearTick[slot] = -1;
        nearChannel[slot] = nearPci[slot] = -1;
        java.util.Arrays.fill(nearBler[slot], null);
    }

    private void rememberNear(int slot, List<Cc> list, long now) {
        Cc pc = null;
        for (Cc c : list) if (c.index == 0) { pc = c; break; }
        if (pc == null) { nearTick[slot] = -1; return; }
        if (nearChannel[slot] != pc.earfcn || nearPci[slot] != pc.pci || nearScreen[slot] != screenSince)
            clearNear(slot);
        nearChannel[slot] = pc.earfcn;
        nearPci[slot] = pc.pci;
        nearScreen[slot] = screenSince;
        nearAt[slot] = now;
        nearTick[slot] = pc.measured && pc.pci <= 503 && RadioState.lteBand(pc.earfcn) != null ? tick : -1;
    }

    final long[] displayReset = new long[2];

    private void resetDisplay(int slot, long at) {
        displayReset[slot] = at;
        clearNear(slot);
        bsr[slot] = null;
        ulGrants[slot] = null;
        clearUlBatch(slot);
        bufShown[slot] = -1;
        java.util.Arrays.fill(previous[slot], null);
        for (int i=0;i<8;i++) {
            java.util.Arrays.fill(boundDl[slot][i], null);
            java.util.Arrays.fill(boundBler[slot][i], null);
        }
    }

    private void invalidate(int slot, long nowMs) {
        resetDisplay(slot, nowMs);
        rxCurrent[slot] = false;
        ulScreen[slot] = null;
        if (imported != null) imported.reset(slot);
        binding[slot] = 0;
        java.util.Arrays.fill(caOn[slot], -1);
        java.util.Arrays.fill(reception[slot], 0);
        for (RadioState.DlRow[] pair : dlStat[slot]) java.util.Arrays.fill(pair, null);
        java.util.Arrays.fill(goodCc[slot], null);
    }

    /** One secondary carrier became another one: only its own values go, the rest of the screen stays. */
    private final long[][] carrierSince = new long[2][8];
    private void resetCarrier(int slot, int index, long nowMs) {
        if (index < 1 || index >= 8) return;
        carrierSince[slot][index] = nowMs;
        previous[slot][index] = null;
        goodCc[slot][index] = null;
        reception[slot][index] = 0;
        java.util.Arrays.fill(boundDl[slot][index], null);
        java.util.Arrays.fill(boundBler[slot][index], null);
        java.util.Arrays.fill(dlStat[slot][index], null);
    }

    /** The carrier set stands until the modem names another one, leaves the connected state or hands over (each clears binding). */
    private boolean configHolds(int slot, long now) {
        return binding[slot] > 0 && now >= binding[slot] && (rrc[slot] == 4 || now - caMs[slot] <= 60000);
    }

    /** 0x5c415, byte 9 of a secondary carrier: 1 switched on, 0 switched off, -1 not reported. */
    private final int[][] caOn = {{-1,-1,-1,-1,-1,-1,-1,-1},{-1,-1,-1,-1,-1,-1,-1,-1}};
    int[] caSwitches(int slot) { return caOn[slot]; }

    private boolean matches(int slot, int index, int channel, int pci) {
        if (index == 0) return caPcell[slot][0] == channel && caPcell[slot][1] == pci;
        for (int[] sc : caCells[slot])
            if (sc[0] == index) return sc[1] == channel && sc[2] == pci;
        return false;
    }

    private boolean current(int slot, int index, long now) {
        if (!configHolds(slot, now) || index < 0 || index >= 8) return false;
        CellId pc = cellIds[slot].get(0), ci = cellIds[slot].get(index);
        return pc != null && ci != null && matches(slot, 0, pc.earfcn, pc.pci)
                && matches(slot, index, ci.earfcn, ci.pci);
    }

    private void mark(RadioState.Carrier k, int slot, int index, int channel, int pci, long now) {
        k.index=index; k.channel=channel; k.pci=pci;
        if (index<0 || index>=8 || binding[slot]==0 || binding[slot]<screenSince || !matches(slot,index,channel,pci)) return;
        for(int cw=0;cw<2;cw++){
            k.dl[cw]=boundDl[slot][index][cw];
            k.errors[cw]=boundBler[slot][index][cw];
        }
        if (!current(slot,index,now)) return;
        k.configUntil = (rrc[slot] == 4 ? now : caMs[slot]) + 60000;
        long seen = reception[slot][index];
        if (seen > 0 && seen <= now) k.rxUntil = Math.min(k.configUntil, seen + 3000);
    }

    private void pdsch(byte[] r, int b, int cw, int slot, long nowMs) {
        int o = 8, cell = (int) bits(r, b, o + 14, 3);
        long bps = bits(r, b, o + 24, 32), bler = bits(r, b, o + 56, 7), ibler = bits(r, b, o + 63, 7), tb = bits(r, b, o + 70, 10);
        if (bler > 100 || ibler > 100 || bps == 0xffffffffL || tb == 1023) return;
        decoded++;
        if (cell == 0 && bps == 0 && tb == 0) return;
        boolean bound = current(slot, cell, nowMs) && nowMs > Math.max(binding[slot], carrierSince[slot][cell]);
        if (bound) {
            CellId pc = cellIds[slot].get(0), ci = cellIds[slot].get(cell);
            bound = nowMs>displayReset[slot] && r[b] == 3 && binding[slot] >= screenSince && !pc.superseded && !ci.superseded
                && pc.seen >= binding[slot] && ci.seen >= binding[slot] && nowMs > Math.max(pc.seen, ci.seen);
        }
        boolean near = !bound && cell == 0 && tb > 0 && r[b] == 3
                && nearTick[slot] >= 0 && tick > nearTick[slot] && tick - nearTick[slot] <= 8
                && nearScreen[slot] == screenSince && nearAt[slot] >= Math.max(screenSince,
                   Math.max(displayReset[slot], unassignedSince[slot])) && nowMs >= nearAt[slot];
        if (near) nearBler[slot][cw] = new RadioState.DlRow(nowMs, bps, bler, ibler, tb, true);
        dlStat[slot][cell][cw] = new RadioState.DlRow(nowMs, bps, bler, ibler, tb, bound);
        if (bound) {
            boundDl[slot][cell][cw]=dlStat[slot][cell][cw];
            if (tb>0) boundBler[slot][cell][cw]=dlStat[slot][cell][cw];
        }
        // An explicit secondary zero updates the row, never the last positive reception.
        if ((bps > 0 || tb > 0) && current(slot, cell, nowMs) && nowMs > Math.max(binding[slot], carrierSince[slot][cell]))
            reception[slot][cell] = nowMs;
        if (imported != null) imported.add(slot, cell, cellIds[slot].get(cell), bps > 0 || tb > 0);
        lteRows++;
        pending.append("{\"source\":\"%SRC%.lte_pdsch_stats\",\"sim\":").append(slot + 1).append(",\"cellIndex\":").append(cell)
            .append(",\"codeword\":").append(cw).append(",\"bps\":").append(bps).append(",\"blerPct\":").append(bler)
            .append(",\"iblerPct\":").append(ibler).append(",\"tb\":").append(tb).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void ulTput(byte[] r, int b, int slot, long nowMs) {
        int o = 8;
        long bps = bits(r, b, o + 24, 32), bler = bits(r, b, o + 56, 7), ibler = bits(r, b, o + 63, 7);
        if (bler > 100 || ibler > 100) return;
        decoded++;
        if (bps == 0) return;
        ulStat[slot] = new long[]{bps, bler, ibler};
        ulStatMs[slot] = nowMs;
        pending.append("{\"source\":\"%SRC%.lte_ul_stats\",\"sim\":").append(slot + 1).append(",\"bps\":").append(bps)
            .append(",\"blerPct\":").append(bler).append(",\"iblerPct\":").append(ibler).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** BLER/iBLER by serving cell and codeword for the last second (ICD), or false when none is fresh. */
    boolean blerText(StringBuilder t, int slot, long nowMs) {
        int len = t.length();
        for (int c = 0; c < 8; c++) {
            boolean printed = false;
            for (int cw = 0; cw < 2; cw++) {
                RadioState.DlRow v = dlStat[slot][c][cw];
                if (v == null || !fresh(v.at, nowMs) || v.tb == 0 && v.bps == 0) continue;
                if (!printed) t.append(c == 0 ? "  PCell" : "  SCell" + c).append(" DL:");
                printed = true;
                t.append(String.format(Locale.ROOT, " CW%d BLER %d %% (iBLER %d %%, %d TB/с, %.1f Мбит/с)", cw, v.bler, v.ibler, v.tb, v.bps / 1e6));
            }
            if (printed) t.append('\n');
        }
        if (ulStat[slot] != null && nowMs - ulStatMs[slot] <= FRESH_MS)
            t.append(String.format(Locale.ROOT, "  UL: BLER %d %% (iBLER %d %%), %.2f Мбит/с%n", ulStat[slot][1], ulStat[slot][2], ulStat[slot][0] / 1e6));
        return t.length() > len;
    }

    /** 0x7600 ERRC_RLF_Event v1: u8 1 | u8 count | u8 cause | u8 other. Cause 7 with other 0 is a counter reset, not a
     *  failure. Field check (1797795888509): cause 1 right after a handover with status 2, cause 2 before state 4/0x16. */
    static final int RLF = 0x1d801;
    static final String[] RLF_CAUSE = {"Configuration failure","Handover failure","RACH failure","Max RLC retransmissions",
        "IP check failure","SIB reading failure","MIB change","Other"};
    private final String[] rlfText = new String[2];
    private final long[] rlfMs = new long[2];

    private void rlf(byte[] r, int b, int slot, long nowMs) {
        int count = r[b + 1] & 255, cause = r[b + 2] & 255, other = r[b + 3] & 255;
        if ((r[b] & 255) != 1 || cause > 7 || cause == 7 && other > 2) return;
        decoded++;
        if (cause == 7 && other == 0) return;
        String name = cause == 7 && other == 2 ? "Mobility from LTE failure" : RLF_CAUSE[cause];
        rlfText[slot] = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date()) + " · " + name;
        rlfMs[slot] = nowMs;
        events.add(nowMs, slot, "RLF: " + name);
        events.lte.add(nowMs, slot, "LTE_Radio_Link_Failure", name);
        pending.append("{\"source\":\"%SRC%.lte_rlf\",\"sim\":").append(slot + 1).append(",\"elapsedMs\":").append(nowMs)
            .append(",\"count\":").append(count).append(",\"causeCode\":").append(cause);
        if (cause == 7) pending.append(",\"otherCode\":").append(other);
        pending.append("}\n");
    }

    /** State 4 causes that start an RRC re-establishment (0x7602 dictionary), or null. */
    private static String reestablishment(int cause) {
        switch (cause) {
            case 0x11: return "ошибка реконфигурации";
            case 0x12: return "неудачный хэндовер";
            case 0x13: return "другая причина";
            case 0x16: return "ошибка RACH";
            case 0x17: return "предел повторов RLC";
            default: return null;
        }
    }

    static final int RRC_STATE = 0x1d809, PHR = 0x1d401;
    private static final String[] RRC_RU = {"неактивно", "?", "ожидание", "подключение", "соединение", "освобождение"};
    private static final String[] RRC_NAMES = {"INACTIVE", "?1", "IDLE", "CONNECTING", "CONNECTED", "RELEASING"};
    private final int[] rrc = {-1, -1}, rrcCause = new int[2];
    private final long[] identityRrcBoundary = new long[2];
    private final long[] rrcTick = {-1, -1}, setupTick = {-1, -1}, lossTick = {-1, -1};
    private final long[] failTick = {-1, -1}, failSeries = new long[2];
    private final int[] seriesLen = new int[2];
    private final long[] setups = new long[2], setupFails = new long[2], reest = new long[2], setupSumMs = new long[2];
    private final String[] lastSetup = new String[2], lastReest = new String[2];

    /** 0x1d809: RRC state. u8 1 | u8 state | u8 cause. States (from the order seen in six recordings):
     *  0 inactive, 2 idle, 3 connecting (cause 0x0c..0x0e), 4 connected (0x20 after setup, 0xff after handover,
     *  0x16 = link lost, 0x21 = re-established), 5 releasing (0x1c, 0x1a, 0xff). 3 -> 2 = setup failed
     *  (retried after 500 ms in the recordings). 2/0xff from idle or no service = camped on a new cell (reselection;
     *  0x5c401 gives the new cell a few ms before). 2/0x08 also seen in idle without a cell change. Times use the modem clock. */
    private void rrcState(byte[] r, int b, int slot, long nowMs) {
        int state = r[b + 1] & 255, cause = r[b + 2] & 255;
        if (state > 5) return;
        decoded++;
        double sincePrev = rrcTick[slot] >= 0 && tick >= rrcTick[slot] ? (tick - rrcTick[slot]) / TICKS_PER_MS : -1;
        String extra = "";
        if (state == 2 && cause == 0xff) {
            CellId pc = cellIds[slot].get(0);
            long key = pc == null ? -1 : (long) pc.earfcn << 16 | pc.pci;
            // A reselection only when the camped cell differs from the one of the previous idle report.
            if (rrc[slot] == 0 && key >= 0) { events.add(nowMs, slot, "LTE: выбрана сота " + pc.earfcn + "/" + pc.pci); lteActivity[slot]++; }
            if ((rrc[slot] == 2 || rrc[slot] == 0) && key >= 0 && key != idleCell[slot]) {
                reselections[slot]++;
                if (rrc[slot] == 2) {
                    events.add(nowMs, slot, "перевыбор соты → " + pc.earfcn + "/" + pc.pci);
                    events.lte.add(nowMs, slot, "LTE_Cell_Reselection", "EARFCN: " + pc.earfcn + ", PCI: " + pc.pci);
                }
                extra = ",\"reselection\":true,\"earfcn\":" + pc.earfcn + ",\"pci\":" + pc.pci;
            }
            if (key >= 0) idleCell[slot] = key;
        }
        if (state == 3) {
            setupTick[slot] = tick;
            if (cause == 0x0c) pagingTick[slot] = tick;
            setupCause[slot] = cause;
            extra = ",\"purpose\":\"" + purpose(cause) + "\"";
        }
        else if (state == 4 && cause == 0x20 && setupTick[slot] >= 0 && tick >= setupTick[slot]) {
            long ms = Math.round((tick - setupTick[slot]) / TICKS_PER_MS);
            setups[slot]++;
            setupSumMs[slot] += ms;
            lastSetup[slot] = ms + " мс";
            int before = failTick[slot] >= 0 && tick - failTick[slot] < 2000 * TICKS_PER_MS ? seriesLen[slot] : 0;
            extra = ",\"setupMs\":" + ms + ",\"purpose\":\"" + purpose(setupCause[slot]) + "\"" + (before > 0 ? ",\"afterFailures\":" + before : "");
            events.add(nowMs, slot, "RRC установлено (" + purpose(setupCause[slot]) + ") за " + ms + " мс" + (before > 0 ? " после " + before + " неудач" : ""));
            setupTick[slot] = -1;
        } else if (state == 2 && rrc[slot] == 3) {
            setupFails[slot]++;
            // Attempts closer than 2 s form one series: 20 in 1.5 s at RSRP -106 / SINR -7 in 1796842165133.
            boolean same = failTick[slot] >= 0 && tick >= failTick[slot] && tick - failTick[slot] < 2000 * TICKS_PER_MS;
            failTick[slot] = tick;
            if (same) seriesLen[slot]++;
            else { failSeries[slot]++; seriesLen[slot] = 1; events.add(nowMs, slot, "RRC: неудачные попытки установления"); }
            extra = ",\"setupFailed\":true,\"series\":" + failSeries[slot] + ",\"attempt\":" + seriesLen[slot];
            setupTick[slot] = -1;
        } else if (state == 4 && reestablishment(cause) != null) {
            lossTick[slot] = tick;
            events.add(nowMs, slot, "потеря связи: " + reestablishment(cause));
        }
        else if (state == 4 && cause == 0x21) {
            reest[slot]++;
            if (lossTick[slot] >= 0 && tick >= lossTick[slot]) {
                long ms = Math.round((tick - lossTick[slot]) / TICKS_PER_MS);
                lastReest[slot] = ms + " мс";
                extra = ",\"reestablishMs\":" + ms;
                events.add(nowMs, slot, "соединение восстановлено через " + ms + " мс");
            }
            lossTick[slot] = -1;
        }
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_rrc_state\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x1d809\",\"state\":\"").append(RRC_NAMES[state]).append("\",\"cause\":\"0x")
            .append(String.format(Locale.ROOT, "%02x", cause)).append('"');
        if (rrc[slot] >= 0) row.append(",\"from\":\"").append(RRC_NAMES[rrc[slot]]).append('"');
        if (sincePrev >= 0 && sincePrev < 3600000) row.append(",\"sincePrevMs\":").append(Math.round(sincePrev));
        row.append(extra);
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (state == 4 && (reestablishment(cause) != null || cause == 0x21 || cause == 0xff))
            identityRrcBoundary[slot] = nowMs;
        if (state != 4) invalidate(slot, nowMs);
        else if (reestablishment(cause) != null || cause == 0x21 || cause == 0xff) clearNear(slot);
        if (state == 0 || state == 2 || state == 3 || state == 5 || identityRrcBoundary[slot] == nowMs)
            taBoundary[slot] = nowMs;
        if (state == 4 && rrc[slot] != 4) unassignedSince[slot] = nowMs;
        rrc[slot] = state;
        rrcCause[slot] = cause;
        rrcTick[slot] = tick;
        rrcMs[slot] = nowMs;
    }
    private final String[] harqPer = new String[2];
    private final int[] setupCause = new int[2];
    private final long[] pagingTick = {-1, -1};

    /** Modem time of the last RRC setup for paging (cause 0x0c), −1 = none. */
    long pagingTick(int slot) { return pagingTick[slot]; }

    /** Camps on an LTE cell from "no LTE" (RRC INACTIVE → IDLE) of this SIM: proof that the SIM is on LTE. */
    final int[] lteActivity = new int[2];

    /** EARFCN and PCI of this SIM's PCell from 0x5c401, null while unknown. */
    int[] cellId(int slot) {
        CellId c = cellIds[slot].get(0);
        return c == null ? null : new int[]{c.earfcn, c.pci};
    }

    /** PLMN of this SIM's LTE PCell as "25099" from 0x5c401, "" while unknown. */
    String cellPlmn(int slot) {
        CellId c = cellIds[slot].get(0);
        if (c == null || c.mcc <= 0) return "";
        return String.format(java.util.Locale.ROOT, c.mncDigits == 3 ? "%03d%03d" : "%03d%02d", c.mcc, c.mnc);
    }

    /** First measured carrier (the PCell) of this SIM, null while none. */
    /** Last 1-s PHR summary of the SIM (0x1d401), or null when not fresh. */
    /** Last PHR of the SIM (dB) while fresh, else RadioState.NONE. */
    int phrDb(int slot, long nowMs) { return phMs[slot] != 0 && nowMs - phMs[slot] <= FRESH_MS ? phLast[slot] : RadioState.NONE; }

    String phr(int slot, long nowMs) { return phText[slot] != null && nowMs - phMs[slot] <= FRESH_MS ? phText[slot] : null; }

    Cc pcell(int slot) {
        for (Cc c : carriers[slot]) if (c.measured) return c;
        return null;
    }

    /** Cause byte of the RRC "connecting" state. 0x10 only when a VoLTE call was set up (mo-VoiceCall?);
     *  0x0d before data; 0x0e before a CSFB call but also after calls and in a data recording, so probably
     *  signalling (mo-Signalling: extended service request, TAU); 0x0c right before an incoming VoLTE call and before
     *  an incoming CSFB call (1796834235003, 1796834078903): mt-Access, the answer to paging. */
    static String purpose(int cause) {
        switch (cause) {
            case 0x0c: return "ответ на вызов из сети";
            case 0x0d: return "сигнализация";          // mo-Signalling: TAU Request follows in field journals
            case 0x0e: return "данные";                // mo-Data: Service Request follows
            case 0x10: return "голос";
            default: return String.format(Locale.ROOT, "0x%02x", cause);
        }
    }
    private final long[] rrcMs = new long[2], reselections = new long[2], idleCell = {-1, -1};

    private final int[] phMin = {99, 99}, phMax = {-99, -99}, phLast = new int[2], phN = new int[2];
    private final long[] phSum = new long[2], phTick = {-1, -1}, phMs = new long[2];
    private String phText[] = new String[2];

    /** 0x1d401: power headroom report. u8 1 | s8 PH dB (−23 = the lowest value of the 3GPP range: power limited) |
     *  u8 SFN (low 8 bits) | u8. Against the serving RSRP of 0x5c405 in six recordings: r = 0.80, about +1 dB of PH
     *  per dB of RSRP. Summed for a second of modem time. */
    private void phr(byte[] r, int b, int slot, long nowMs) {
        int ph = r[b + 1];
        if (ph < -23 || ph > 40) return;
        decoded++;
        phMin[slot] = Math.min(phMin[slot], ph);
        phMax[slot] = Math.max(phMax[slot], ph);
        phSum[slot] += ph;
        phN[slot]++;
        phLast[slot] = ph;
        phMs[slot] = nowMs;
        if (phTick[slot] < 0) phTick[slot] = tick;
        if (tick >= 0 && tick - phTick[slot] < 15625) return;
        double mean = (double) phSum[slot] / phN[slot];
        pending.append("{\"source\":\"%SRC%.lte_power_headroom\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x1d401\",\"reports\":").append(phN[slot]).append(",\"phDb\":").append(ph)
            .append(",\"minDb\":").append(phMin[slot]).append(",\"maxDb\":").append(phMax[slot])
            .append(",\"meanDb\":").append(String.format(Locale.ROOT, "%.1f", mean)).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        phText[slot] = String.format(Locale.ROOT, "%d дБ (за 1 с: %d…%d)%s", ph, phMin[slot], phMax[slot], phMin[slot] <= -23 ? " · упор в мощность" : "");
        phMin[slot] = 99; phMax[slot] = -99; phSum[slot] = 0; phN[slot] = 0; phTick[slot] = tick;
    }

    /** "RB Cfg Idx" of the EL2 records (MDDB ICD): 0..31 DRB1..DRB32, 32 SRB0, 33 SRB1, 34 SRB2. Until 1.41 the
     *  index was shown as the DRB id, one too low (DRB3 for the DRB4 of the RRC configuration). */
    static String rbName(int cfg) {
        return cfg == 32 ? "SRB0" : cfg == 33 ? "SRB1" : cfg == 34 ? "SRB2" : cfg < 32 ? "DRB" + (cfg + 1) : "RB" + cfg;
    }

    private static final String[] CIPHER = {"EEA0", "EEA1", "EEA2", "EEA3"};

    static final int BEARERS = 0x1d631;
    private final String[] lastBearers = new String[2];
    @SuppressWarnings("unchecked")
    private final java.util.Map<String, String>[] bearerSet = new java.util.Map[]{new java.util.TreeMap<String, String>(), new java.util.TreeMap<String, String>()};

    /** 0x1d631 = EL2_PDCP_Configuration_Event (MDDB ICD): u32 version | u32 count | entries of 32 bytes: u8 RB cfg
     *  index | u8 PDCP re-establishment | u8 UL SN bits | u8 DL SN bits | u8 cipher (0 EEA0 … 3 EEA3) | u8 integrity
     *  (0 EIA0 … 3 EIA3) | u16 discardTimer ms (0xffff infinity) | u8 ROHC (0 off) | …. Each record lists only the
     *  bearers set up or changed (RRC setup, reconfiguration, handover); the full set is kept here until the RRC
     *  release. Checked: DRB4/DRB5 of the RRC configuration, SN 15/5 bits for DRB/SRB, EEA2, discard 300 ms. */
    private void bearers(byte[] r, int b, int n, int slot, long nowMs) {
        long count = u32(r, b + 4);
        if (count == 0 || count > 16 || 8 + 32 * count > n) return;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_radio_bearers\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x1d631\",\"bearers\":[");
        for (int k = 0; k < count; k++) {
            int o = b + 8 + 32 * k, id = r[o] & 255;
            String name = rbName(id);
            if (k > 0) row.append(',');
            int ulSn = r[o + 2] & 255, dlSn = r[o + 3] & 255, ci = r[o + 4] & 255, in = r[o + 5] & 255, discard = (r[o + 6] & 255) | (r[o + 7] & 255) << 8, rohc = r[o + 8] & 255;
            String sec = (ci < 4 ? CIPHER[ci] : "EEA?" + ci) + "/EIA" + in;
            String desc = "SN " + (ulSn == dlSn ? "" + ulSn : ulSn + "/" + dlSn) + " бит · " + sec
                + (id < 32 ? " · discard " + (discard == 0xffff ? "∞" : discard + " мс") : "") + (rohc != 0 ? " · ROHC" : "");
            row.append("{\"rb\":\"").append(name).append("\",\"reestablish\":").append(r[o + 1] & 255).append(",\"ulSnBits\":").append(ulSn)
                .append(",\"dlSnBits\":").append(dlSn).append(",\"cipher\":\"").append(ci < 4 ? CIPHER[ci] : "" + ci).append("\",\"integrity\":\"EIA").append(in)
                .append("\",\"discardMs\":").append(discard).append(",\"rohc\":").append(rohc).append('}');
            bearerSet[slot].put(name, desc);
            if (dlSn == ulSn) snBits.get(slot).put(name, dlSn);
        }
        row.append("],\"all\":\"").append(String.join(" ", bearerSet[slot].keySet())).append('"');
        String s = row.toString();
        if (s.equals(lastBearers[slot])) return;
        lastBearers[slot] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** PDCP sequence number length by bearer, bits. */
    final List<java.util.Map<String,Integer>> snBits = java.util.Arrays.asList(new java.util.concurrent.ConcurrentHashMap<>(), new java.util.concurrent.ConcurrentHashMap<>());

    static final int HANDOVER = 0x1d81d;
    private static final String[] HO_FAIL = {"причина не указана", "другая причина", "неверная конфигурация", "физический уровень", "ошибка RACH", "ошибка RACH, была конфигурация измерений"};
    /** Modem time: 16-byte records of type 5 in stream 0x00, 15 | u32 16 | 05 f8 fd | 01 01 | u32 ticks.
     *  15625 ticks per second (64 µs): checked against the once-a-second 0x5c229 in two recordings. */
    static final double TICKS_PER_MS = 15.625;
    private long tick = -1;
    private final long[] hoStartTick = {-1, -1};

    void tick(long t) { if (t < tick || t < 0) { clearNear(0); clearNear(1); } tick = t; if (imported != null) imported.tick(t); }

    private final long[] hoStartMs = new long[2], hoCount = new long[2], releaseCount = new long[2], pingPong = new long[2];
    private final long[][] leftCell = new long[2][4], leftTick = {{-1, -1, -1, -1}, {-1, -1, -1, -1}};
    private final int[] hoSrcEarfcn = new int[2], hoSrcPci = {-1, -1};
    private final String[] hoText = new String[2];

    /** 0x1d81d, 24 bytes, sent twice per handover (u8 @2: 0 = start, 1 = done, 2 = failed with the cause @3):
     *  u8 1 | u8 ? | u8 phase | u8 | u32 source EARFCN | u32 source ECI | u32 target EARFCN | s32 ? (quarter dB?) | u32 target PCI.
     *  Checked on intra-frequency (350/5 -> 350/446) and inter-frequency (3623/328 -> 525/487) handovers. */
    private void handover(byte[] r, int b, int slot, long nowMs) {
        int phase = r[b + 2] & 255;
        long src = u32(r, b + 4), dst = u32(r, b + 12), pci = u32(r, b + 20);
        if (phase > 2 || src > 70000 || dst > 70000 || pci > 1007) return;
        decoded++;
        CellId pc = cellIds[slot].get(0);
        if (phase == 0) {
            hoStartMs[slot] = nowMs;
            hoStartTick[slot] = tick;
            hoSrcEarfcn[slot] = (int) src;
            hoSrcPci[slot] = pc != null && pc.earfcn == src ? pc.pci : -1;
            List<MeasCell> rep = reports[slot].get(0);
            if (hoSrcPci[slot] < 0 && rep != null)
                for (MeasCell m : rep) if (m.kind.equals("serving") && m.earfcn == src) hoSrcPci[slot] = m.pci;
            events.lte.handoverStart(nowMs, slot, (int) src, hoSrcPci[slot], (int) dst, (int) pci);
            return;
        }
        if (phase == 2) {                                 // failed: neither a completed handover nor a left cell
            int why = r[b + 3] & 255;
            events.add(nowMs, slot, "хэндовер не удался → " + dst + "/" + pci + " · " + (why < HO_FAIL.length ? HO_FAIL[why] : "код " + why));
            events.lte.add(nowMs, slot, "LTE_Handover_Failure", dst + ", " + pci + " · " + (why < HO_FAIL.length ? HO_FAIL[why] : "code " + why));
            pending.append("{\"source\":\"%SRC%.lte_handover_failure\",\"sim\":").append(slot + 1).append(",\"elapsedMs\":").append(nowMs)
                .append(",\"fromEarfcn\":").append(src).append(",\"toEarfcn\":").append(dst).append(",\"toPci\":").append(pci)
                .append(",\"causeCode\":").append(why).append("}\n");
            hoStartMs[slot] = 0;
            hoStartTick[slot] = -1;
            return;
        }
        hoCount[slot]++;
        int sp = hoSrcPci[slot];
        // Ping-pong: back to a cell that a handover of the last 10 s left (1425/356 -> 38100/249 -> 1425/352 ->
        // 38100/249 -> 1425/356 within 8 s in 1796842165133). Handovers inside one cell do not count.
        boolean pp = false;
        long target = dst * 2000 + pci, limit = (long) (10000 * TICKS_PER_MS);
        if (!(src == dst && sp == pci))
            for (int i = 0; i < 4; i++)
                if (leftTick[slot][i] >= 0 && tick >= leftTick[slot][i] && tick - leftTick[slot][i] < limit && leftCell[slot][i] == target) pp = true;
        if (pp) pingPong[slot]++;
        if (sp >= 0 && !(src == dst && sp == pci)) {
            int i = (int) (hoCount[slot] % 4);
            leftCell[slot][i] = src * 2000 + sp;
            leftTick[slot][i] = tick;
        }
        long dur = hoStartMs[slot] != 0 && hoSrcEarfcn[slot] == src ? nowMs - hoStartMs[slot] : -1;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_handover\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x1d81d\",\"type\":\"").append(src != dst ? "inter" : sp == pci ? "intra_cell" : "intra")
            .append("\",\"fromEarfcn\":").append(src);
        if (sp >= 0) row.append(",\"fromPci\":").append(sp);
        long eci = u32(r, b + 8);
        if (eci != 0 && eci != 0xffffffffL) row.append(",\"fromEci\":").append(eci).append(",\"fromEnb\":").append(eci >> 8).append(",\"fromCellId\":").append(eci & 255);
        row.append(",\"toEarfcn\":").append(dst).append(",\"toPci\":").append(pci);
        double modemMs = hoStartTick[slot] >= 0 && tick >= hoStartTick[slot] && hoSrcEarfcn[slot] == src
            ? (tick - hoStartTick[slot]) / TICKS_PER_MS : -1;
        if (modemMs >= 0 && modemMs < 10000) row.append(",\"durationMs\":").append(String.format(Locale.ROOT, "%.1f", modemMs));
        if (dur >= 0) row.append(",\"hostGapMs\":").append(dur);
        if (pp) row.append(",\"pingPong\":true");
        row.append(",\"raw\":[").append(r[b + 1] & 255).append(',').append((int) u32(r, b + 16)).append(']');
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        hoText[slot] = String.format(Locale.ROOT, "%s %d/%s -> %d/%d", src != dst ? "межчастотный" : sp == pci ? "в той же соте" : "внутричастотный",
            src, sp >= 0 ? String.valueOf(sp) : "?", dst, pci) + (modemMs >= 0 && modemMs < 10000 ? String.format(Locale.ROOT, ", %.0f мс", modemMs) : "");
        events.lte.handoverDone(nowMs, slot, (int) dst, (int) pci);
        events.add(nowMs, slot, "хэндовер " + hoText[slot] + (pp ? " · пинг-понг" : ""));
        hoStartMs[slot] = 0;
        hoStartTick[slot] = -1;
    }

    static final int UL_HARQ = 0x5c229, UL_SCHED = 0x5c215, MEAS_REPORT = 0x5c405, MEAS_CONFIG = 0x1d859;

    // P34 EL2_MAC_UL_TX_Statistics (0x7085): per SIM and nominal 100 ms window; bytes, not PRB.
    static final class UlGrant {
        final long at, granted, used, pending, paddingBsr, normalBsr, periodicBsr, cancelledBsr;
        final int version, grants;

        UlGrant(byte[] r, int b, int version, long at) {
            this.version = version; this.at = at;
            grants = u16(r,b+1) & 0xfff;
            paddingBsr = u32(r,b+4); normalBsr = u32(r,b+8);
            periodicBsr = u32(r,b+12); cancelledBsr = u32(r,b+16);
            granted = u32(r,b+20); used = u32(r,b+24);
            pending = version == 2 ? u32(r,b+28) : -1;
        }
    }

    private final UlGrant[] ulGrants = new UlGrant[2];
    UlGrant ulGrant(int slot) { return ulGrants[slot]; }

    private final long[] schedTb = new long[2], schedGrant = new long[2], schedSent = new long[2], schedBufMax = {-1,-1};
    private final long[] bufShown = {-1,-1};
    private final int[] schedN = new int[2];

    private void ulSched(byte[] r, int b, int n, int slot, long nowMs) {
        if (n <= 0) return;
        int v = r[b] & 255;
        if (!(v == 1 && n == 28 || v == 2 && n == 32)) return;
        UlGrant value = new UlGrant(r,b,v,nowMs);
        if (value.granted == 0xffffffffL || value.used > value.granted || value.pending == 0xffffffffL
                || value.paddingBsr == 0xffffffffL || value.normalBsr == 0xffffffffL
                || value.periodicBsr == 0xffffffffL || value.cancelledBsr == 0xffffffffL) return;
        decoded++;
        ulGrants[slot] = value;
        schedN[slot]++;
        schedTb[slot] += value.grants;
        schedGrant[slot] += value.granted;
        schedSent[slot] += value.used;
        schedBufMax[slot] = Math.max(schedBufMax[slot],value.pending);
        pending.append("{\"source\":\"%SRC%.lte_mac_ul_grant\",\"sim\":").append(slot+1)
            .append(",\"elapsedMs\":").append(nowMs).append(",\"version\":").append(v).append(",\"periodMs\":100")
            .append(",\"grants\":").append(value.grants).append(",\"grantBytes\":").append(value.granted)
            .append(",\"sentBytes\":").append(value.used)
            .append(",\"paddingBsr\":").append(value.paddingBsr).append(",\"normalBsr\":").append(value.normalBsr)
            .append(",\"periodicBsr\":").append(value.periodicBsr).append(",\"cancelledBsr\":").append(value.cancelledBsr);
        if (value.pending >= 0) pending.append(",\"pendingBytes\":").append(value.pending);
        pending.append("}\n");
    }

    static final class MeasCell {
        long seen;
        int earfcn, pci, rsrp, rsrq, q3;
        String kind;
    }

    @SuppressWarnings("unchecked")
    private final java.util.Map<Integer, List<MeasCell>>[] reports = new java.util.Map[]{new java.util.TreeMap<Integer, List<MeasCell>>(), new java.util.TreeMap<Integer, List<MeasCell>>()};
    private final long[] reportMs = new long[2];
    private final String[] lastReport = new String[16];

    /** 0x5c405: measurement report of one carrier (u8 version | u8 carrier index | u16 PCI | u32 EARFCN |
     *  u8 RSRP | u8 RSRQ | u8 q3 | u8 | u8 | u8 intra cells | …; u32 frequencies @80, blocks of 56 bytes from @84:
     *  u32 cells | u32 EARFCN | cells of 8 bytes (up to 6); intra cells of 8 bytes from @308).
     *  Cell: u16 PCI | u8 RSRP | u8 RSRQ | u8 q3 | 3 bytes. RSRP = v − 140 dBm, RSRQ = v / 2 − 20 dB (3GPP ranges);
     *  matched the EL1 trace exactly (median 0 dB) for serving, intra and inter cells.
     *  q3 = RS-SINR report value (36.133: −23 dB + 0.5 dB steps), written as v / 2 − 23.5 dB;
     *  against 0x415f PCell SINR r = 0.94–0.96, slope 0.5, three recordings. */
    private void measReport(byte[] r, int b, int n, int slot, long nowMs) {
        int cc = r[b + 1] & 255;
        if (cc > 7) return;
        List<MeasCell> list = new ArrayList<>();
        long earfcn = u32(r, b + 4);
        if (earfcn == 0 || earfcn > 70000) return;
        addCell(list, "serving", (int) earfcn, u16(r, b + 2), r, b + 8);
        int intra = r[b + 13] & 255;
        for (int k = 0; k < intra && 308 + 8 * k + 8 <= n; k++) addCell(list, "intra", (int) earfcn, u16(r, b + 308 + 8 * k), r, b + 308 + 8 * k + 2);
        long freqs = u32(r, b + 80);
        for (int f = 0; f < Math.min(freqs, 4); f++) {
            int o = b + 84 + 56 * f;
            long cells = u32(r, o), fe = u32(r, o + 4);
            if (fe == 0 || fe > 70000) continue;
            for (int k = 0; k < Math.min(cells, 6); k++) addCell(list, "inter", (int) fe, u16(r, o + 8 + 8 * k), r, o + 8 + 8 * k + 2);
        }
        decoded++;
        for (MeasCell item : list) item.seen = nowMs;
        reports[slot].put(cc, list);
        reportMs[slot] = nowMs;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_meas_report\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c405\",\"cc\":").append(cc).append(",\"cells\":[");
        for (int i = 0; i < list.size(); i++) {
            MeasCell c = list.get(i);
            if (i > 0) row.append(',');
            row.append("{\"type\":\"").append(c.kind).append("\",\"earfcn\":").append(c.earfcn).append(",\"pci\":").append(c.pci)
                .append(",\"rsrp\":").append(c.rsrp).append(",\"rsrq\":").append(q2(c.rsrq)).append(",\"q3\":").append(c.q3);
            if (c.q3 > 0 && c.q3 <= 127) row.append(",\"sinr\":").append(q2(c.q3 - 47));
            row.append('}');
        }
        row.append(']');
        String s = row.toString();
        int key = slot * 8 + cc;
        if (s.equals(lastReport[key])) return;
        lastReport[key] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static void addCell(List<MeasCell> list, String kind, int earfcn, int pci, byte[] r, int o) {
        int rsrp = r[o] & 255, rsrq = r[o + 1] & 255;
        if (pci > 1007 || rsrp == 0 || rsrp > 97) return;
        MeasCell c = new MeasCell();
        c.kind = kind;
        c.earfcn = earfcn;
        c.pci = pci;
        c.rsrp = rsrp - 140;
        c.rsrq = rsrq - 40;   // half dB
        c.q3 = r[o + 2] & 255;
        list.add(c);
    }

    private static String q2(int halfDb) {
        return halfDb % 2 == 0 ? Integer.toString(halfDb / 2) : String.format(Locale.ROOT, "%.1f", halfDb / 2.0);
    }

    /** The modem has said that this SIM is without a connection. */
    boolean idle(int slot) { return rrc[slot] == 2; }

    private final String[] measConfigText = new String[2], lastConfig = new String[2];

    /** 0x1d859: RRC measurement configuration. u8 version | u8 items | u16, then items of 28 bytes:
     *  u8 measId | u8 | u8 | u8 event (1..6 = A1..A6) | u8 | u8 | u16 time to trigger ms | u32 EARFCN | u32 |
     *  u8 | u8 quantity (1 RSRP, 2 RSRQ) | u16 threshold 1 | u8 | u8 quantity | u16 threshold 2 | s32 offset (0.5 dB). */
    private void measConfig(byte[] r, int b, int n, int slot, long nowMs) {
        int items = r[b + 1] & 255;
        if (items == 0 || 4 + 28 * items > n) return;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_meas_config\",\"sim\":").append(slot + 1).append(",\"icd\":\"0x1d859\",\"events\":[");
        StringBuilder text = new StringBuilder();
        java.util.Map<Integer,String> conditions = new java.util.HashMap<>();
        for (int k = 0; k < items; k++) {
            int o = b + 4 + 28 * k;
            int event = r[o + 3] & 255, ttt = u16(r, o + 6), rat = r[o + 4] & 255;
            long earfcn = u32(r, o + 8);
            String thr1 = threshold(r, o + 16), thr2 = rat == 3 ? threshold(r, o + 20) : interRat(r, o + 20, rat);
            if (event == 8 && thr1 != null && (r[o + 17] & 255) == 1) b2Rsrp[slot] = (u16(r, o + 18)) - 140;
            int offset = (int) u32(r, o + 24);
            if (k > 0) row.append(',');
            String ev = event >= 1 && event <= 6 ? "A" + event : event == 7 ? "B1" : event == 8 ? "B2" : "E" + event;
            String ratName = rat == 3 ? "LTE" : rat == 0 ? "GERAN" : rat == 1 ? "UTRA" : rat == 4 ? "NR" : "rat" + rat;
            row.append("{\"measId\":").append(r[o] & 255).append(",\"event\":\"").append(ev).append('"');
            if (event >= 1 && event <= 8) conditions.put(r[o] & 255, ev + "|" + (thr1 == null ? "" : ((r[o + 17] & 255) == 1 ? "rsrp" : "rsrq") + (thr2 == null ? "" : "1") + ": " + thr1.replaceFirst(" .*", "") + ", ")
                + (thr2 == null ? "" : rat == 3 ? ((r[o + 21] & 255) == 1 ? "rsrp2: " : "rsrq2: ") + thr2.replaceFirst(" .*", "") + ", " : thr2.replace("дБм", "dBm") + ", ")
                + (event == 3 || event == 6 ? "offset: " + q2(offset) + ", " : "") + "t: " + ttt + " ms");
            if (rat != 3) row.append(",\"rat\":\"").append(ratName).append('"');
            row.append(rat == 0 ? ",\"arfcn\":" : rat == 1 ? ",\"uarfcn\":" : ",\"earfcn\":").append(earfcn).append(",\"tttMs\":").append(ttt);
            if (thr1 != null) row.append(",\"threshold1\":\"").append(thr1).append('"');
            if (thr2 != null) row.append(",\"threshold2\":\"").append(thr2).append('"');
            if (event == 3 || event == 6) row.append(",\"offsetDb\":").append(q2(offset));
            row.append('}');
            text.append("  ").append(ev).append(' ').append(rat == 3 ? "" : ratName + " ").append(earfcn);
            if (thr1 != null) text.append(' ').append(thr1);
            if (thr2 != null) text.append(" / ").append(thr2);
            if (event == 3 || event == 6) text.append(" смещ. ").append(q2(offset)).append(" дБ");
            text.append(" TTT ").append(ttt).append('\n');
        }
        row.append(']');
        measConfigText[slot] = text.toString();
        events.lte.conditions(slot, conditions);
        String s = row.toString();
        if (s.equals(lastConfig[slot])) return;
        lastConfig[slot] = s;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** Second threshold of B1/B2: GERAN RSSI 0..63 → v − 110 dBm (TS 36.331 ThresholdGERAN); UTRA kept raw (RSCP or
     *  Ec/N0 is not told apart, flag 1 seen). */
    private static String interRat(byte[] r, int o, int rat) {
        int v = u16(r, o + 2);
        if ((r[o + 1] & 255) == 0) return null;
        if (rat == 0) return "RSSI " + (v - 110) + " дБм";
        return "UTRA " + ((r[o] & 255) == 1 ? "f1" : "f" + (r[o] & 255)) + ":" + v;
    }

    /** Serving-RSRP threshold of the last B2 (LTE → 2G/3G) in this SIM's measurement config; MIN_VALUE none. */
    final int[] b2Rsrp = {Integer.MIN_VALUE, Integer.MIN_VALUE};

    private static String threshold(byte[] r, int o) {
        int q = r[o + 1] & 255, v = u16(r, o + 2);
        if ((r[o] & 255) == 0 || q == 0) return null;
        if (q == 1) return (v - ((r[o] & 255) == 4 ? 156 : 140)) + " дБм";   // NR has its own scale, TS 38.133
        if (q == 2) return q2(v - ((r[o] & 255) == 4 ? 87 : 40)) + " дБ";
        return "q" + q + ":" + v;
    }
    static final int CELL = 0x5c401, CA_CONFIG = 0x5c415, DL_RATE = 0x5c241, UL_RATE = 0x5c245, PDN = 0x1da01;

    static final class CellId {
        boolean superseded;
        long since;
        long seen;
        int cc, band, earfcn, ulEarfcn, pci, mcc, mnc, mncDigits, tac, dlBw, ulBw;
        long eci;
    }

    @SuppressWarnings("unchecked")
    private final java.util.Map<Integer, CellId>[] cellIds = new java.util.Map[]{new java.util.TreeMap<Integer, CellId>(), new java.util.TreeMap<Integer, CellId>()};
    private final long[] cellMs = new long[2], dlBps = {-1, -1}, ulBps = {-1, -1}, dlMs = new long[2], ulMs = new long[2];
    long screenSince;

    /** The modem reports the RRC state only when it changes: it holds while the serving cell is still being measured. */
    private boolean rrcKnown(int slot, long now) {
        return rrc[slot] >= 0 && (fresh(rrcMs[slot], now) || rrcMs[slot] > 0 && rrcMs[slot] >= screenSince && now >= rrcMs[slot] && fresh(ms[slot], now));
    }

    private boolean fresh(long at, long now) {
        return at > 0 && at >= screenSince && now >= at && now - at <= FRESH_MS;
    }

    private boolean hasTaAnchor(int slot, long now) {
        return taAbs[slot] >= 0 && anchor[slot] > Math.max(lastHandover[slot], taBoundary[slot])
                && anchor[slot] >= screenSince && now >= taMs[slot] && now >= anchor[slot];
    }

    String timingAdvance(int slot, long now) {
        return hasTaAnchor(slot, now) && fresh(taMs[slot], now) ? "≈ " + taAbs[slot] : null;
    }

    /** UI history only: a relative MAC command may update an absolute TA only after this connection's RAR. */
    void fillTimingAdvance(RadioState.Sim sim, int slot, long now) {
        long boundary = Math.max(lastHandover[slot], taBoundary[slot]);
        sim.taDiagnostic = taReportAt[slot] > 0 && taReportAt[slot] >= screenSince
            ? "Отчёт ICD получен, нет TA для текущей соты"
            : "Нет отчётов TA по ICD/RAR";
        AccessTa a=accessTa[slot];
        if (a!=null && a.at>boundary && a.at>=screenSince && a.at<=now && sim.pcellMs>boundary
                && fresh(sim.pcellMs,now) && sim.earfcn==a.earfcn && sim.pci==a.pci) {
            sim.accessTa=a.value+" (≈ "+Math.round(a.value*78.12)+" м)";
            sim.accessTaAt=a.at;
        }
        if (!hasTaAnchor(slot, now)
                || sim.earfcn == RadioState.NONE || sim.pci < 0 || sim.pci > 503) return;
        String value = String.format(Locale.ROOT, "≈ %d (≈ %d м)", taAbs[slot], Math.round(taAbs[slot] * 78.12));
        if (fresh(taMs[slot], now)) {
            sim.ta = value;
            sim.taAt = taMs[slot];
        } else if (rrc[slot] == 4 && rrcMs[slot] >= screenSince && sim.pcellMs > boundary
                && fresh(sim.pcellMs, now)) {
            sim.lastTa = value;
            sim.lastTaAt = taMs[slot];
        }
    }

    private final long[] emCaBoundary = new long[2];

    long emTaEpoch(int slot) {
        return Math.max(screenSince,Math.max(servingSince[slot],
                Math.max(emCaBoundary[slot],Math.max(lastHandover[slot],taBoundary[slot]))+1));
    }

    private Cc emPcell(int slot) {
        Cc found=null;
        for(Cc c:carriers[slot]) if(c.index==0) {
            if(found!=null || c.pci<0 || c.pci>503) return null;
            found=c;
        }
        return found;
    }

    /** A partial report can confirm continuity, not replace the timestamp of the last signal measurement. */
    private boolean emPcellFresh(int slot,Cc pc,long now,long after,long maxAge) {
        if(pc==null || !rxCurrent[slot] || ms[slot]<after || now<ms[slot]) return false;
        if(pc.measured) return now-ms[slot]<=maxAge;
        Cc good=goodCc[slot][0];
        long at=goodMs[slot][0];
        return good!=null && good.earfcn==pc.earfcn && good.pci==pc.pci
                && at>=after && now>=at && now-at<=maxAge;
    }

    boolean emPcellForDisplay(int slot,int earfcn,int pci,long now) {
        Cc pc=emPcell(slot);
        return pc!=null && pc.earfcn==earfcn && pc.pci==pci
                && emPcellFresh(slot,pc,now,emTaEpoch(slot),RadioState.STREAM_TIMEOUT);
    }

    /** Already attributed samples need serving-cell continuity, not fresh measurements from the other SIM. */
    boolean showAssignedPcell(int slot,int earfcn,int pci,long now) { return showAssignedPcell(slot,earfcn,pci,now,false); }

    boolean showAssignedPcell(int slot,int earfcn,int pci,long now,boolean named) {
        if(named) return emPcellForDisplay(slot,earfcn,pci,now) || caNamesPcell(slot,earfcn,pci,now);
        Cc other=emPcell(1-slot);
        return (other==null || other.earfcn!=earfcn || other.pci!=pci)
                && emPcellForDisplay(slot,earfcn,pci,now);
    }

    /**
     * 0x5c415 names the SIM and its PCell itself. It also clears the measurements, and the first report with the new
     * carriers comes before the next measurement: without this proof every short aggregation is lost.
     */
    boolean caNamesPcell(int slot,int earfcn,int pci,long now) {
        return caPcell[slot][0]==earfcn && caPcell[slot][1]==pci && lastCa[slot]!=null
                && now>=caMs[slot] && now-caMs[slot]<=4000 && caMs[slot]>=screenSince && caMs[slot]+1>=emTaEpoch(slot);
    }

    /** The PCell of this SIM is measured now and is the given one; says nothing about the other SIM. */
    boolean emPcellNow(int slot,int earfcn,int pci,long now) {
        Cc pc=emPcell(slot);
        return pc!=null && pc.earfcn==earfcn && pc.pci==pci
                && emPcellFresh(slot,pc,now,Math.max(emTaEpoch(slot),displayReset[slot]+1),4000);
    }

    boolean emPcellIs(int slot,int earfcn,int pci) {
        Cc pc=emPcell(slot);
        return pc!=null && pc.earfcn==earfcn && pc.pci==pci;
    }

    /** The last PCell ICD named for this SIM, however old; a later carrier configuration of another cell cancels it. */
    boolean emPcellKept(int slot,int earfcn,int pci) {
        return emPcellIs(slot,earfcn,pci)
                && (lastCa[slot]==null || caPcell[slot][0]==earfcn && caPcell[slot][1]==pci);
    }

    /** Source module 101 is generic: this requires fresh, distinct PCell evidence from both SIMs. */
    int emTaSlot(int earfcn,int pci,long now) {
        int match=-1;
        for(int slot=0;slot<2;slot++) {
            Cc pc=emPcell(slot);
            if(!emPcellFresh(slot,pc,now,Math.max(emTaEpoch(slot),displayReset[slot]+1),4000)) return -1;
            if(pc.earfcn==earfcn && pc.pci==pci) {
                if(match>=0) return -1;
                match=slot;
            }
        }
        return match;
    }

    private String speed(long bps, long at, long now) {
        return fresh(at, now) ? String.format(Locale.ROOT, "%.2f", bps / 1e6) : "—";
    }
    private final String[] apn = new String[2], lastCell = new String[8], lastCa = new String[2];
    private final StringBuilder[] caText = {new StringBuilder(), new StringBuilder()};
    private final long[] caMs = new long[2];
    /** SCells of the last 0x5c415 per SIM: {index, EARFCN, PCI, band}. */
    @SuppressWarnings("unchecked")
    private final int[][] caPcell = new int[2][2];
    private final java.util.List<int[]>[] caCells = new java.util.List[]{new java.util.ArrayList<int[]>(), new java.util.ArrayList<int[]>()};

    /** 0x5c401: one carrier's identity. u8 version | u8 carrier index | u16 band | u32 EARFCN | u16 MCC | u16 MNC |
     *  u8 MNC digits | u8 DL bandwidth (100 kHz) | u8 UL bandwidth | u8 | u16 | u16 TAC | u32 EARFCN | u32 UL EARFCN |
     *  u32 ECI | u16 PCI | …; 0xffff… = not known (SCells carry no PLMN, TAC or ECI). */
    private void cell(byte[] r, int b, int slot, long nowMs) {
        CellId c = new CellId();
        c.cc = r[b + 1] & 255;
        c.band = u16(r, b + 2);
        c.earfcn = (int) u32(r, b + 4);
        c.mcc = u16(r, b + 8);
        c.mnc = u16(r, b + 10);
        c.mncDigits = r[b + 12] & 255;
        c.dlBw = r[b + 13] & 255;
        c.ulBw = r[b + 14] & 255;
        c.tac = u16(r, b + 18);
        c.ulEarfcn = (int) u32(r, b + 24);
        c.eci = u32(r, b + 28);
        c.pci = u16(r, b + 32);
        CellId prior = cellIds[slot].get(c.cc);
        if (prior != null && (prior.pci!=c.pci || prior.earfcn!=c.earfcn || prior.eci!=c.eci ||
                prior.tac!=c.tac || prior.mcc!=c.mcc || prior.mnc!=c.mnc || prior.mncDigits!=c.mncDigits)) {
            if (c.cc > 0) resetCarrier(slot, c.cc, nowMs);
            else {
                resetDisplay(slot, nowMs);
                java.util.Arrays.fill(reception[slot],0);
                java.util.Arrays.fill(goodCc[slot],null);
            }
        }
        if (c.cc == 0 && (prior == null || prior.pci != c.pci || prior.earfcn != c.earfcn || prior.eci != c.eci
                || prior.tac != c.tac || prior.mcc != c.mcc || prior.mnc != c.mnc)) {
            if (prior != null) taBoundary[slot] = nowMs;
            ulScreen[slot] = null;
            if (prior != null) bsr[slot] = null;
            rxCurrent[slot] = false;
        }
        if (binding[slot] != 0 && c.cc == 0 && (!matches(slot, c.cc, c.earfcn, c.pci)
                || (prior != null && prior.eci != c.eci))) invalidate(slot, nowMs);
        if (c.cc == 0 && c.earfcn == -1 && c.pci == 0xffff) {
            // Invalidate the measurement even when release and CC share the same buffer clock.
            resetDisplay(slot,nowMs);
            servingSince[slot] = 0;
            taBoundary[slot] = nowMs;
            CellId old = cellIds[slot].remove(0);
            bearerSet[slot].clear();
            voiceStreak[slot].clear();
            voiceRb[slot] = null;
            voiceConfirmed[slot] = false;
            if (old != null) {
                releaseCount[slot]++;
                events.add(nowMs, slot, "соединение освобождено (" + old.earfcn + "/" + old.pci + ")");
                lastCell[slot * 4] = null;
                pending.append("{\"source\":\"%SRC%.lte_cell_release\",\"sim\":").append(slot + 1)
                    .append(",\"icd\":\"0x5c401\",\"earfcn\":").append(old.earfcn).append(",\"pci\":").append(old.pci)
                    .append(",\"elapsedMs\":").append(nowMs).append("}\n");
            }
            return;
        }
        if (c.cc > 7 || c.earfcn <= 0 || c.earfcn > 70000 || c.pci > 1007) return;
        decoded++;
        cellIds[slot].put(c.cc, c);
        if (imported != null && imported.config[slot] >= 0) {
            if (!matches(slot, c.cc, c.earfcn, c.pci)) imported.reset(slot);
            else imported.identity[slot][c.cc] = imported.clock;
        }
        c.since = prior != null && !prior.superseded && prior.since >= screenSince
            && prior.since > lastHandover[slot] && nowMs - prior.seen <= 60000
            && prior.earfcn == c.earfcn && prior.pci == c.pci && prior.tac == c.tac && prior.eci == c.eci
            && prior.mcc == c.mcc && prior.mnc == c.mnc && prior.mncDigits == c.mncDigits ? prior.since : nowMs;
        c.seen = nowMs;
        if (c.cc == 0) cellMs[slot] = nowMs;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_cell_identity\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c401\",\"cc\":").append(c.cc).append(",\"band\":").append(c.band)
            .append(",\"earfcn\":").append(c.earfcn).append(",\"pci\":").append(c.pci)
            .append(",\"dlBwKHz\":").append(c.dlBw * 100).append(",\"ulBwKHz\":").append(c.ulBw == 255 ? 0 : c.ulBw * 100);
        if (c.ulEarfcn != -1 && c.ulEarfcn != 0xffffffffL) row.append(",\"ulEarfcn\":").append(c.ulEarfcn & 0xffffffffL);
        if (c.mcc != 0xffff) row.append(",\"mcc\":").append(c.mcc).append(",\"mnc\":\"").append(mnc(c)).append('"');
        if (c.tac != 0xffff) row.append(",\"tac\":").append(c.tac);
        if (c.eci != 0xffffffffL) row.append(",\"eci\":").append(c.eci).append(",\"enb\":").append(c.eci >> 8).append(",\"cellId\":").append(c.eci & 255);
        String s = row.toString();
        int key = slot * 4 + Math.min(c.cc, 3);
        if (s.equals(lastCell[key])) return;
        lastCell[key] = s;
        if (c.pci <= 503) lteRows++;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static String mnc(CellId c) {
        return c.mncDigits == 3 ? String.format(Locale.ROOT, "%03d", c.mnc) : String.format(Locale.ROOT, "%02d", c.mnc);
    }

    /** 0x5c415: carrier aggregation. u8 version | u8 | u8 | u8 SCells | u32 PCell EARFCN | u16 PCI | u16 band |
     *  4 bytes | u32 UL EARFCN, then SCells of 24 bytes: u32 EARFCN | u16 PCI | u16 band | u8 | u8 flag | … | u32 SCell index @20. */
    private void caConfig(byte[] r, int b, int n, int slot, long nowMs) {
        int count = r[b + 3] & 255;
        if (count > 7 || 20 + 24 * count > n) return;
        long channel=u32(r,b+4);
        int pci=u16(r,b+8);
        if(channel<=65534 && pci<=503) {
            for(Cc c:carriers[slot]) if(c.index==0 && (c.earfcn!=channel || c.pci!=pci)) {
                emCaBoundary[slot]=nowMs;
                break;
            }
        }
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_ca_config\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c415\",\"pcell\":{\"earfcn\":").append(u32(r, b + 4)).append(",\"pci\":").append(u16(r, b + 8))
            .append(",\"band\":").append(u16(r, b + 10)).append("},\"scells\":[");
        StringBuilder text = new StringBuilder();
        for (int k = 0; k < count; k++) {
            int o = b + 20 + 24 * k;
            if (k > 0) row.append(',');
            row.append("{\"index\":").append(u32(r, o + 20)).append(",\"earfcn\":").append(u32(r, o)).append(",\"pci\":").append(u16(r, o + 4))
                .append(",\"band\":").append(u16(r, o + 6)).append(",\"flag\":").append(r[o + 9] & 255).append('}');
            text.append(" + B").append(u16(r, o + 6)).append(' ').append(u32(r, o)).append('/').append(u16(r, o + 4));
        }
        row.append(']');
        String s = row.toString();
        // A periodic repeat is not a carrier-set change; do not invalidate measured or bound data.
        if (binding[slot]>0 && s.equals(lastCa[slot])) { caMs[slot]=nowMs; return; }
        java.util.List<int[]> cfg = new java.util.ArrayList<>();
        for (int k = 0; k < count; k++) {
            int o = b + 20 + 24 * k;
            cfg.add(new int[]{(int) u32(r, o + 20), (int) u32(r, o), u16(r, o + 4), u16(r, o + 6)});
        }
        // Switching a secondary carrier on or off, or replacing one of them, is not a new serving cell: the screen stays.
        boolean kept = binding[slot] > 0 && count > 0 && caPcell[slot][0] == channel && caPcell[slot][1] == pci;
        if (kept) {
            for (int[] old : caCells[slot]) {
                boolean same = false;
                for (int[] next : cfg) same |= next[0] == old[0] && next[1] == old[1] && next[2] == old[2];
                if (!same) resetCarrier(slot, old[0], nowMs);
            }
        } else invalidate(slot, nowMs);
        java.util.Arrays.fill(caOn[slot], -1);
        for (int k = 0; k < count; k++) {
            int o = b + 20 + 24 * k; long index = u32(r, o + 20);
            if (index >= 1 && index < 8 && (r[o + 9] & 255) <= 1) caOn[slot][(int) index] = r[o + 9];
        }
        caCells[slot] = cfg;
        caPcell[slot][0] = (int) u32(r, b + 4);
        caPcell[slot][1] = u16(r, b + 8);
        caText[slot].setLength(0);
        caText[slot].append("B").append(u16(r, b + 10)).append(' ').append(u32(r, b + 4)).append('/').append(u16(r, b + 8)).append(text);
        caMs[slot] = nowMs;
        boolean valid = count > 0 && caPcell[slot][0] > 0 && caPcell[slot][1] <= 503;
        boolean[] used = new boolean[8];
        for (int[] sc : cfg) {
            if (sc[0] < 1 || sc[0] >= 8 || used[sc[0]] || sc[1] <= 0 || sc[2] > 503) valid = false;
            else used[sc[0]] = true;
        }
        if (!valid) { if (kept) invalidate(slot, nowMs); }
        else if (!kept) binding[slot] = nowMs;
        if (valid && imported != null) imported.config[slot] = imported.clock;
        lastCa[slot] = s;
        if (valid) lteRows++;
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x5c241 (DL, u64 @8) and 0x5c245 (UL, u32 @4): modem throughput in bit/s, about once a second. */
    private void rate(int slot, boolean dl, long bps, long nowMs) {
        if (bps < 0 || bps > 10_000_000_000L) return;
        decoded++;
        if (dl) dlBps[slot] = bps;
        else ulBps[slot] = bps;
        (dl ? dlMs : ulMs)[slot] = nowMs;
        pending.append("{\"source\":\"%SRC%.lte_throughput\",\"sim\":").append(slot + 1).append(",\"icd\":\"")
            .append(dl ? "0x5c241\",\"dlBps\":" : "0x5c245\",\"ulBps\":").append(bps).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private final long[] harqMs = new long[2], rlcRetxAt = new long[2];
    private final String[] rlcRetx = new String[2];
    private final int[] harqTb = new int[2], harqNack = new int[2];

    /** 0x5c229 = EL2_RLC_UL_Stats, version 3 (MDDB ICD), once a second: u8 version | u24 unrecoverable errors (AM PDUs
     *  dropped after maxRetxThreshold, since attach) | u32 RBs | u32 period ms, then per RB 132 bytes: u8 cfg index |
     *  u8 mode (0 AM, 1 UM) | u8 RB id | u8 EBI | u8 LCID | u8 re-establishments | u16 | u32 PDUs | u32 new data PDUs |
     *  u32 their bytes | u32 SDUs | u32 SDU bytes | u32 STATUS PDUs sent (our ACK/NACK of the DL) | u32 their bytes |
     *  u32 retransmitted PDUs | u32 their bytes | u32 STATUS received | u32 NACK PDUs | u32 NACK segments | u32 invalid |
     *  u32 polls | u32 t-PollRetransmit expiries, then totals since the RLC re-establishment. PDUs = new + STATUS +
     *  retransmissions in every record. Until 1.41 these were shown as UL HARQ (ACK/NACK/DTX). */
    private void ulHarq(byte[] r, int b, int n, int slot, long nowMs) {
        long blocks = u32(r, b + 4), period = u32(r, b + 8);
        if (blocks < 1 || blocks > 8 || 12 + 132 * blocks > n || period == 0 || period > 60000) return;
        decoded++;
        long unrec = u32(r, b) >>> 8;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_rlc_ul\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c229\",\"periodMs\":").append(period).append(",\"unrecoverable\":").append(unrec).append(",\"rbs\":[");
        long newBytes = 0, repeatBytes = 0;
        boolean validCounts = true;
        long pdus = 0, retx = 0, nacks = 0, status = 0, expiries = 0;
        StringBuilder per = new StringBuilder();
        for (int k = 0; k < blocks; k++) {
            int o = b + 12 + 132 * k;
            int cfg = r[o] & 255, mode = r[o + 1] & 255;
            long t = u32(r, o + 8), fresh = u32(r, o + 12), bytes = u32(r, o + 16), st = u32(r, o + 28), rt = u32(r, o + 36),
                rtBytes = u32(r, o + 40), stRx = u32(r, o + 44), nk = u32(r, o + 48) + u32(r, o + 52), tpoll = u32(r, o + 64);
            String rb = rbName(cfg);
            if (t > 0) per.append(per.length() == 0 ? "" : ", ").append(rb).append(' ').append(fresh).append(" PDU ").append(bytes).append(" Б")
                .append(rt > 0 ? " повт. " + rt : "").append(nk > 0 ? " NACK " + nk : "").append(st > 0 ? " STATUS↓ " + st : "");
            validCounts &= t == fresh + st + rt && t != 0xffffffffL && bytes != 0xffffffffL && rtBytes != 0xffffffffL
                && (fresh > 0 || bytes == 0) && (rt > 0 || rtBytes == 0);
            newBytes += bytes;
            repeatBytes += rtBytes;
            pdus += t;
            retx += rt;
            nacks += nk;
            status += st;
            expiries += tpoll;
            // The VoLTE voice bearer is RLC UM (DRB6 UM in the RRC of both VoLTE recordings); data bearers are AM.
            // Before 1.45 a data DRB at low traffic could be taken for voice (download test 1797013145215).
            if (t > 0 && cfg < 32 && mode == 1) voiceCheck(slot, rb, fresh, bytes, st + rt, nowMs);
            if (rb.equals(voiceRb[slot])) { voiceTb[slot] += fresh; voiceBytes[slot] += bytes; voicePeriodTb[slot] = fresh * 1000 / period; voicePeriodBytes[slot] = bytes * 1000 / period; }
            if (k > 0) row.append(',');
            row.append("{\"rb\":\"").append(rb).append("\",\"mode\":\"").append(mode == 0 ? "AM" : "UM").append("\",\"ebi\":").append(r[o + 3] & 255)
                .append(",\"lcid\":").append(r[o + 4] & 255).append(",\"pdus\":").append(t).append(",\"newPdus\":").append(fresh)
                .append(",\"newBytes\":").append(bytes).append(",\"sdus\":").append(u32(r, o + 20)).append(",\"statusSent\":").append(st)
                .append(",\"retx\":").append(rt).append(",\"retxBytes\":").append(rtBytes).append(",\"statusRx\":").append(stRx)
                .append(",\"nackRx\":").append(nk).append(",\"polls\":").append(u32(r, o + 60)).append(",\"pollRetxExpiry\":").append(tpoll).append('}');
        }
        row.append(']');
        if (voiceRb[slot] != null) row.append(",\"voiceRb\":\"").append(voiceRb[slot]).append('"');
        long data = pdus - status;
        ulScreen[slot] = validCounts ? "Новые " + newBytes + " Б · повторно " + repeatBytes + " Б\n"
            + "За " + period + " мс · повторы PDU "
            + (data > 0 ? String.format(Locale.ROOT, "%.1f%%", 100.0 * retx / data) : "—") : null;
        if (validCounts && data > 0) {
            String pct=String.format(Locale.ROOT, "%.1f", 100.0 * retx / data);
            row.append(",\"retxPct\":").append(pct);
            rlcRetx[slot]=pct+" %";
            rlcRetxAt[slot]=nowMs;
        }
        harqTb[slot] = (int) Math.min(Integer.MAX_VALUE, data * 1000 / period);
        harqNack[slot] = (int) retx;
        harqData[slot] = data;
        rlcNack[slot] = nacks;
        rlcStatus[slot] = status * 1000 / period;
        rlcUnrec[slot] = unrec;
        harqPer[slot] = per.toString();
        if (schedN[slot] > 0) {
            row.append(",\"grants\":").append(schedTb[slot]).append(",\"grantBytes\":").append(schedGrant[slot])
                .append(",\"sentBytes\":").append(schedSent[slot]);
            if (schedBufMax[slot] >= 0) row.append(",\"bufferMaxBytes\":").append(schedBufMax[slot]);
            bufShown[slot] = schedBufMax[slot];
            clearUlBatch(slot);
        }
        harqMs[slot] = nowMs;
        lteRows++;
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void clearUlBatch(int slot) {
        schedN[slot] = 0;
        schedTb[slot] = schedGrant[slot] = schedSent[slot] = 0;
        schedBufMax[slot] = -1;
    }

    private final long[] harqData = new long[2], rlcNack = new long[2], rlcStatus = new long[2], rlcUnrec = new long[2];

    /** "RLC UL 412 PDU/с · повторы 3.9 % · NACK от сети 8 · STATUS↓ 12/с" for the pages. */
    private String rlcLine(int slot) {
        StringBuilder t = new StringBuilder(String.format(Locale.ROOT, "RLC UL %d PDU/с · повторы %.1f %%", harqTb[slot],
            harqData[slot] > 0 ? 100.0 * harqNack[slot] / harqData[slot] : 0.0));
        if (rlcNack[slot] > 0) t.append(" · NACK от сети ").append(rlcNack[slot]);
        if (rlcStatus[slot] > 0) t.append(" · STATUS↓ ").append(rlcStatus[slot]).append("/с");
        if (rlcUnrec[slot] > 0) t.append(" · потеряно AM всего ").append(rlcUnrec[slot]);
        return t.toString();
    }

    @SuppressWarnings("unchecked")
    private final java.util.Map<String, Integer>[] voiceStreak = new java.util.Map[]{new java.util.HashMap<String, Integer>(), new java.util.HashMap<String, Integer>()};
    private final String[] voiceRb = new String[2];
    private final long[] voiceTb = new long[2], voiceBytes = new long[2], voicePeriodTb = new long[2], voicePeriodBytes = new long[2];
    private final boolean[] volte = new boolean[2], voiceConfirmed = new boolean[2];

    /** Set from MIPC: a VoLTE call of this SIM is being set up or in progress. */
    void volteCall(int slot, boolean on) {
        volte[slot] = on;
        if (on && voiceRb[slot] != null) voiceConfirmed[slot] = true;
    }

    /** The VoLTE voice bearer by its uplink traffic: in both VoLTE recordings it is a DRB set up for the call with
     *  at most 50 TBs a second (one voice frame per 20 ms), 10–70 bytes per TB (AMR-WB frames, 6-byte SID frames
     *  in silence) and no NACK at all, while the data DRBs carry NACKs and larger TBs. Three such periods in a row. */
    private void voiceCheck(int slot, String rb, long t, long bytes, long nk, long nowMs) {
        boolean like = nk == 0 && t <= 100 && bytes >= 8 * t && bytes <= 80 * t;
        Integer n = voiceStreak[slot].get(rb);
        int v = like ? (n == null ? 1 : n + 1) : 0;
        voiceStreak[slot].put(rb, v);
        if (v >= 3 && !rb.equals(voiceRb[slot]) && (volte[slot] || voiceRb[slot] == null)) {
            voiceRb[slot] = rb;
            voiceTb[slot] = voiceBytes[slot] = 0;
            pending.append("{\"source\":\"%SRC%.lte_voice_bearer\",\"sim\":").append(slot + 1).append(",\"rb\":\"").append(rb)
                .append("\",\"volteCall\":").append(volte[slot]).append(",\"elapsedMs\":").append(nowMs).append("}\n");
            events.add(nowMs, slot, "голосовой канал " + rb + (volte[slot] ? " (VoLTE)" : " (по трафику)"));
        }
    }

    static final int UL_PDCP = 0x5c239;
    private final String[] pdcpText = new String[2];
    private final long[] pdcpMs = new long[2], voicePackets = {-1, -1};
    private final boolean[] pdcpZero = new boolean[2];

    /** 0x5c239, about once a second: uplink packets per radio bearer. u32 version | u32 blocks, then blocks of
     *  112 bytes: u32 bearer id (as in 0x1d631) | u32 bytes | … | u32 packets @28 | …. Checked: in the speed test the
     *  bytes follow the UL rate (r = 0.98) and the packets the DL rate (TCP ACKs, about 85 bytes each); in the VoLTE
     *  recordings one block per DRB, SRB1 and SRB2. Layer (PDCP or RLC) not known. */
    private void ulPdcp(byte[] r, int b, int n, int slot, long nowMs) {
        long blocks = u32(r, b + 4);
        if (blocks < 1 || blocks > 12 || 8 + 112 * blocks > n) return;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_ul_packets\",\"sim\":").append(slot + 1)
            .append(",\"icd\":\"0x5c239\",\"bearers\":[");
        StringBuilder text = new StringBuilder();
        voicePackets[slot] = -1;
        for (int k = 0; k < blocks; k++) {
            int o = b + 8 + 112 * k, id = (int) u32(r, o);
            long bytes = u32(r, o + 4), packets = u32(r, o + 28);
            String rb = rbName(id);
            if (k > 0) row.append(',');
            row.append("{\"rb\":\"").append(rb).append("\",\"bytes\":").append(bytes).append(",\"packets\":").append(packets).append('}');
            if (packets > 0) text.append(text.length() == 0 ? "" : ", ").append(rb).append(' ').append(packets).append(" пак. по ").append(bytes / packets).append(" Б");
            if (rb.equals(voiceRb[slot])) voicePackets[slot] = packets;
        }
        row.append(']');
        pdcpText[slot] = text.toString();
        pdcpMs[slot] = nowMs;
        if (text.length() == 0 && pdcpZero[slot]) return;   // idle: one row of zeros, not one a second
        pdcpZero[slot] = text.length() == 0;
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** 0x1da01: PDN context; the APN is stored as a length-prefixed DNS name (labels). */
    private void apn(byte[] r, int b, int n, int slot, long nowMs) {
        for (int i = 0; i < n; i++) {
            int total = r[b + i] & 255;
            if (total < 3 || total > 100 || i + 1 + total > n) continue;
            StringBuilder name = new StringBuilder();
            int j = i + 1, labels = 0;
            boolean ok = true;
            while (j < i + 1 + total) {
                int l = r[b + j] & 255;
                if (l == 0 || j + 1 + l > i + 1 + total) { ok = false; break; }
                for (int k = 0; k < l; k++) {
                    int ch = r[b + j + 1 + k] & 255;
                    if (ch <= 32 || ch >= 127) { ok = false; break; }
                }
                if (!ok) break;
                if (labels++ > 0) name.append('.');
                name.append(new String(r, b + j + 1, l, java.nio.charset.StandardCharsets.US_ASCII));
                j += 1 + l;
            }
            if (!ok || j != i + 1 + total || labels < 2) continue;
            decoded++;
            String a = name.toString();
            if (!a.equals(apn[slot])) {
                apn[slot] = a;
                pending.append("{\"source\":\"%SRC%.lte_pdn\",\"sim\":").append(slot + 1).append(",\"icd\":\"0x1da01\",\"apn\":\"")
                    .append(a).append("\",\"elapsedMs\":").append(nowMs).append("}\n");
            }
            return;
        }
    }

    private void carriers(byte[] r, int p, int slot, long nowMs) {
        List<Cc> list = new ArrayList<>();
        for (int k = 0; k < MAX_CC; k++) {
            int c = p + CFG + 32 * k;
            int pci = u16(r, c);
            long earfcn = u32(r, c + 4);
            if (pci == 0xffff || pci > 1007 || earfcn == 0 || earfcn > 70000) continue;
            Cc cc = new Cc();
            if (binding[slot] != 0 && !matches(slot, k, (int) earfcn, pci)) { if (k == 0) invalidate(slot, nowMs); }
            cc.index = k;
            cc.pci = pci;
            cc.earfcn = (int) earfcn;
            cc.ulEarfcn = (int) u32(r, c + 8);
            int b = p + BLOCK + BLOCK_SIZE * k;
            cc.rssi2[0] = s16(r, b + 14);
            cc.rssi2[1] = s16(r, b + 16);
            cc.rsrp2[0] = s16(r, b + 18);
            cc.rsrp2[1] = s16(r, b + 20);
            cc.rsrp = s16(r, b + 30);
            cc.rsrq = s16(r, b + 32);
            cc.sinr = s16(r, b + 34);
            for (int i = 0; i < 4; i++) {
                cc.rssi4[i] = s16(r, b + 168 + 2 * i);
                cc.rsrp4[i] = s16(r, b + 176 + 2 * i);
                cc.sinr4[i] = s16(r, b + 184 + 2 * i);
                cc.raw[i] = s16(r, b + 38 + 2 * i);
                // -140 and -145 fill antennas without a measurement, even while the carrier itself has one of -112 dBm.
                if (cc.rsrp4[i] <= -140) cc.rsrp4[i] = cc.rssi4[i] = cc.sinr4[i] = -255;
            }
            boolean noSinr = true;
            for (int v : cc.sinr4) noSinr &= v == -20 || v == -255;
            if (noSinr) java.util.Arrays.fill(cc.sinr4, -255);        // the same for SINR, next to a carrier SINR of 4 dB
            if (cc.sinr4[2] == -20 && cc.sinr4[3] == -20) cc.sinr4[2] = cc.sinr4[3] = -255; // the second pair is off
            if (k < 8) {
                if (!still[slot][k][0].live(cc.rsrp4, nowMs)) for (int[] v : new int[][]{cc.rsrp4, cc.rssi4, cc.sinr4}) java.util.Arrays.fill(v, -255);
                if (!still[slot][k][1].live(cc.sinr4, nowMs)) java.util.Arrays.fill(cc.sinr4, -255);
            }
            cc.measured = cc.rsrp > -140 && cc.rsrp < 0;
            if (k < 8 && goodCc[slot][k] != null && (goodCc[slot][k].earfcn != cc.earfcn || goodCc[slot][k].pci != cc.pci))
                goodCc[slot][k] = null;
            if (cc.measured && k < 8) { goodCc[slot][k] = cc; goodMs[slot][k] = nowMs; }
            list.add(cc);
        }
        if (list.isEmpty()) { nearTick[slot] = -1; return; }
        for (Cc old : carriers[slot]) for (Cc next : list)
            if (old.index == next.index && (old.pci != next.pci || old.earfcn != next.earfcn)) {
                ulScreen[slot] = null;
                if (old.index == 0) taBoundary[slot] = nowMs;
            }
        rxCurrent[slot] = true;
        CellId serving = cellIds[slot].get(0);
        if (serving != null) for (Cc c : list)
            if (c.index == 0 && (c.earfcn != serving.earfcn || c.pci != serving.pci)) serving.superseded = true;
        boolean same = false;
        if (servingSince[slot] > 0 && fresh(ms[slot], nowMs) && ms[slot] > lastHandover[slot])
            for (Cc old : carriers[slot]) for (Cc next : list)
                if (old.index == 0 && next.index == 0 && old.earfcn == next.earfcn && old.pci == next.pci) same = true;
        if (!same) {
            if (servingSince[slot]!=0) resetDisplay(slot,nowMs);
            servingSince[slot] = nowMs;
        }
        for(Cc c:list) if(c.index<8) {
            RadioState.Carrier old=previous[slot][c.index];
            if(old!=null && (old.channel!=c.earfcn || old.pci!=c.pci)) previous[slot][c.index]=null;
        }
        rememberNear(slot, list, nowMs);
        carriers[slot] = list;
        ms[slot] = nowMs;
        decoded++;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.lte_cc_meas\",\"sim\":").append(slot + 1).append(",\"icd\":\"0x415f\",\"carriers\":[");
        for (int i = 0; i < list.size(); i++) {
            Cc c = list.get(i);
            if (i > 0) row.append(',');
            row.append("{\"cc\":").append(c.index).append(",\"earfcn\":").append(c.earfcn).append(",\"ulEarfcn\":").append(c.ulEarfcn)
                .append(",\"pci\":").append(c.pci).append(",\"measured\":").append(c.measured);
            if (c.measured) {
                row.append(",\"rsrp\":").append(c.rsrp).append(",\"rsrq\":").append(c.rsrq).append(",\"sinr\":").append(c.sinr)
                    .append(",\"rssiRx\":").append(arr(c.rssi4)).append(",\"rsrpRx\":").append(arr(c.rsrp4))
                    .append(",\"sinrRx\":").append(arr(c.sinr4)).append(",\"tm\":").append(c.raw[0]).append(",\"cqi\":[").append(c.raw[1]).append(',').append(c.raw[2]).append("],\"rank\":").append(c.raw[3]);
            }
            row.append('}');
        }
        row.append(']');
        String s = row.toString();
        if (s.equals(lastRow[slot])) return;
        lastRow[slot] = s;
        for (Cc c : list) if (c.measured && c.pci <= 503) { lteRows++; break; }
        pending.append(s).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private static String arr(int[] v) {
        StringBuilder t = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) t.append(',');
            t.append(v[i] == -255 ? "null" : Integer.toString(v[i]));
        }
        return t.append(']').toString();
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    /** NSG «LTE cells» table for one SIM: serving, SCells and neighbours from the measurement report; false when nothing is fresh. */
    boolean cellPage(StringBuilder t, int slot, long nowMs) {
        boolean meas = ms[slot] != 0 && nowMs - ms[slot] <= FRESH_MS;
        boolean rep = reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS;
        if (!meas && !rep) return false;
        t.append("Тип    B   EARFCN  PCI   RSRP   RSRQ   SINR   RSSI\n");
        if (meas) for (Cc c : carriers[slot]) {
            CellId ci = cellIds[slot].get(c.index);
            int rssi = -255;
            for (int v : c.rssi4) rssi = Math.max(rssi, v);
            String band = ci != null && ci.earfcn == c.earfcn ? "" + ci.band : "";
            if (c.measured) t.append(String.format(Locale.ROOT, "%-6s %-3s %6d  %3d   %4d   %4d   %4d   %s\n", c.index == 0 ? "PCell" : "SCell" + c.index,
                band, c.earfcn, c.pci, c.rsrp, c.rsrq, c.sinr, rssi > -255 ? "" + rssi : "—"));
            else t.append(String.format(Locale.ROOT, "%-6s %-3s %6d  %3d   не измеряется\n", "SCell" + c.index, band, c.earfcn, c.pci));
        }
        if (rep) {
            List<MeasCell> all = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (List<MeasCell> l : reports[slot].values()) for (MeasCell c : l)
                if (!c.kind.equals("serving") && seen.add(c.earfcn + "/" + c.pci)) all.add(c);
            java.util.Collections.sort(all, (x, y) -> x.kind.equals(y.kind) ? y.rsrp - x.rsrp : x.kind.equals("intra") ? -1 : 1);
            for (int i = 0; i < Math.min(16, all.size()); i++) {
                MeasCell c = all.get(i);
                t.append(String.format(Locale.ROOT, "%-6s %-3s %6d  %3d   %4d  %5s  %5s\n", c.kind.equals("intra") ? "Intra" : "Inter", "",
                    c.earfcn, c.pci, c.rsrp, q2(c.rsrq), c.q3 > 0 && c.q3 <= 127 ? q2(c.q3 - 47) : "—"));
            }
            if (all.size() > 16) t.append("… ещё ").append(all.size() - 16).append('\n');
        }
        return true;
    }

    /** NSG «MIMO / CA» page for one SIM: per carrier CQI, RI, TM and per-antenna RSRP/RSSI/SINR, then CA, rates, HARQ, PHR. */
    boolean mimoPage(StringBuilder t, int slot, long nowMs) {
        boolean meas = ms[slot] != 0 && nowMs - ms[slot] <= FRESH_MS;
        if (!meas) return false;
        for (Cc c : carriers[slot]) {
            t.append(c.index == 0 ? "PCell " : "SCell" + c.index + " ").append(c.earfcn).append('/').append(c.pci);
            if (!c.measured) { t.append(" · не измеряется\n"); continue; }
            t.append(String.format(Locale.ROOT, " · RSRP %d RSRQ %d SINR %d\n", c.rsrp, c.rsrq, c.sinr));
            if (c.raw[1] >= 0) t.append("  TM").append(c.raw[0]).append("  RI ").append(c.raw[3]).append("  CQI ").append(c.raw[1]).append(c.raw[2] >= 0 ? " / " + c.raw[2] : "").append('\n');
            t.append("  Ant   RSRP   RSSI   SINR\n");
            for (int a = 0; a < 4; a++) {
                if (c.rsrp4[a] <= -255 && c.rssi4[a] <= -255) continue;
                t.append(String.format(Locale.ROOT, "  Rx%d  %5s  %5s  %5s\n", a, c.rsrp4[a] > -255 ? "" + c.rsrp4[a] : "—", c.rssi4[a] > -255 ? "" + c.rssi4[a] : "—", c.sinr4[a] > -255 ? "" + c.sinr4[a] : "—"));
            }
        }
        if (caMs[slot] != 0 && nowMs - caMs[slot] <= FRESH_MS * 6 && caText[slot].length() > 0) t.append("CA: ").append(caText[slot]).append('\n');
        if (fresh(dlMs[slot], nowMs) || fresh(ulMs[slot], nowMs))
            t.append(String.format(Locale.ROOT, "DL %s  UL %s Мбит/с\n", speed(dlBps[slot], dlMs[slot], nowMs), speed(ulBps[slot], ulMs[slot], nowMs)));
        if (harqMs[slot] != 0 && nowMs - harqMs[slot] <= FRESH_MS && harqTb[slot] > 0)
            t.append(rlcLine(slot)).append(bufShown[slot] >= 0 ? String.format(Locale.ROOT, " · буфер до %d КБ\n", bufShown[slot] / 1024) : "\n");
        if (phText[slot] != null && nowMs - phMs[slot] <= FRESH_MS) t.append("PHR ").append(phText[slot]).append('\n');
        return true;
    }

    /** RRC counters for the RRC page. */
    void rrcStats(StringBuilder t, int slot) {
        if (rrc[slot] < 0 && setups[slot] == 0) return;
        t.append("RRC ").append(rrc[slot] >= 0 ? RRC_NAMES[rrc[slot]] : "?");
        if (setups[slot] > 0) t.append(String.format(Locale.ROOT, " · установлений %d, среднее %d мс", setups[slot], setupSumMs[slot] / setups[slot]));
        if (setupFails[slot] > 0) t.append(" · неудач ").append(setupFails[slot]).append(" в ").append(failSeries[slot]).append(" сер.");
        t.append("\nHO ").append(hoCount[slot]).append(pingPong[slot] > 0 ? " (пинг-понг " + pingPong[slot] + ")" : "").append(" · освобождений ").append(releaseCount[slot])
            .append(" · перевыборов ").append(reselections[slot]).append(reest[slot] > 0 ? " · восстановлений " + reest[slot] : "").append('\n');
    }

    /** Compact NSG-style lines for one SIM; false when the SIM has nothing fresh. */
    /** Serving LTE cell of the SIM for the graphic screen (same freshness rules as overview). */
    private final Still[][][] still = new Still[2][8][2];
    { for (Still[][] a : still) for (Still[] c : a) for (int i = 0; i < 2; i++) c[i] = new Still(); }
    private static String rxValues(Cc c, int[] samples) {
        StringBuilder values = new StringBuilder();
        boolean any = false;
        for (int a = 0; a < 4; a++) {
            if (a > 0) values.append(" / ");
            int v = samples[a];
            if ((samples != c.rssi4 || v < 0) && c.rsrp4[a] < 0 && c.rsrp4[a] > -255 && v > -255 && v < 255) {
                values.append(v);
                any = true;
            } else values.append("—");
        }
        return any ? values.toString() : null;
    }

    void broadcast(RadioState.Sim m, int slot, long now, OtaScan.Sib1 s) {
        CellId pc = cellIds[slot].get(0);
        if (s == null || !s.validCodes || !fresh(s.seen, now) || pc == null || pc.superseded
                || pc.seen <= lastHandover[slot] || pc.seen < screenSince || pc.since >= s.seen || now - pc.seen > 60000
                || pc.earfcn != s.earfcn || pc.pci != s.pci || m.earfcn != s.earfcn || m.pci != s.pci
                || pc.eci != s.cellIdentity || pc.tac != s.tac || pc.tac == 0xffff) return;
        m.broadcast = s.plmns;
        m.broadcastUntil = s.seen + FRESH_MS;
    }

    private static boolean validBw(int bw) {
        return bw==14 || bw==30 || bw==50 || bw==100 || bw==150 || bw==200;
    }

    private final long[] unassignedSince = new long[2];

    /** IP throughput; the record is the same in every network. */
    void rates(RadioState.Sim m, int slot, long nowMs) {
        if (fresh(dlMs[slot], nowMs)) m.dlMbps = dlBps[slot] / 1e6;
        if (fresh(ulMs[slot], nowMs)) m.ulMbps = ulBps[slot] / 1e6;
    }

    void fill(RadioState.Sim m, int slot, long nowMs) {
        long after = Math.max(screenSince, Math.max(displayReset[slot], unassignedSince[slot]));
        for (int index = 0; index < dlStat[slot].length; index++) {
            for (int cw = 0; cw < 2; cw++) {
                RadioState.DlRow row = dlStat[slot][index][cw];
                if (row != null && !row.bound && row.at > after && row.at <= nowMs)
                    m.unassignedDl[index * 2 + cw] = row;
            }
        }
        boolean meas = fresh(ms[slot], nowMs);
        boolean id = cellMs[slot] >= screenSince && cellMs[slot] != 0 && nowMs - cellMs[slot] <= FRESH_MS * 6;
        if (!meas && !id && !(fresh(dlMs[slot], nowMs) && dlBps[slot] > 0)
                && !(fresh(ulMs[slot], nowMs) && ulBps[slot] > 0)) return;
        m.tech = "LTE";
        if (fresh(harqMs[slot], nowMs)) m.rlcUl = ulScreen[slot];
        if (rlcRetxAt[slot]>0 && rlcRetxAt[slot]>=screenSince && rlcRetxAt[slot]>displayReset[slot] && nowMs>=rlcRetxAt[slot]) {
            m.rlcRetx=rlcRetx[slot];
            m.rlcRetxAt=rlcRetxAt[slot];
        }
        if (rrcKnown(slot, nowMs)) m.rrc = RRC_RU[rrc[slot]];
        CellId pc = id ? cellIds[slot].get(0) : null;
        if (pc != null && (pc.superseded || pc.seen <= lastHandover[slot])) pc = null;
        if (pc != null) {
            if (pc.band > 0 && pc.band <= 88) m.band = pc.band;
            m.earfcn = pc.earfcn;
            m.pci = pc.pci;
            if (validBw(pc.dlBw)) m.bwMHz = pc.dlBw / 10.0;
            if (validBw(pc.ulBw)) m.ulBwMHz = pc.ulBw / 10.0;
            if ((pc.mncDigits == 2 && pc.mnc < 100) || pc.mncDigits == 3)
                RadioState.network(m, String.format(Locale.ROOT, "%03d", pc.mcc), mnc(pc));
            m.identitySince = pc.since;
            if (fresh(pc.seen, nowMs) && pc.seen >= displayReset[slot]
                    && pc.ulEarfcn >= 0 && pc.ulEarfcn == RadioState.expectedUl(pc.earfcn)) {
                m.reportedUl = pc.ulEarfcn;
                m.ulReportedAt = pc.seen;
            }
            if (pc.eci > 0 && pc.eci < 0x10000000L) m.eci = (int)pc.eci;
            if (pc.tac > 0 && pc.tac < 0xffff) m.tac = pc.tac;
        }
        CellId older = cellIds[slot].get(0);
        // Identity is historical only while the matching measured PCell spans the same uninterrupted epoch.
        if (!id && meas && rrc[slot] == 4 && rrcMs[slot] >= screenSince && older != null && !older.superseded
                && older.seen >= screenSince && older.seen > lastHandover[slot]
                && older.seen > displayReset[slot] && older.seen > identityRrcBoundary[slot]
                && servingSince[slot] > 0 && servingSince[slot] <= older.seen
                && nowMs >= older.seen) {
            for (Cc c : carriers[slot]) if (c.index == 0 && c.measured
                    && c.earfcn == older.earfcn && c.pci == older.pci) {
                if (older.eci > 0 && older.eci < 0x10000000L) m.lastEci = (int)older.eci;
                if (older.tac > 0 && older.tac < 0xffff) m.lastTac = older.tac;
                m.lastIdentityAt = older.seen;
                break;
            }
        }
        RadioState.Carrier last=previous[slot][0];
        if(!meas && pc!=null && last!=null && last.observed>=screenSince && last.channel==pc.earfcn && last.pci==pc.pci) {
            RadioState.Carrier fallback=new RadioState.Carrier();
            fallback.label=last.label; fallback.primary=true;
            fallback.bwMHz=m.bwMHz>0 ? m.bwMHz : last.bwMHz;
            fallback.remember(last);
            mark(fallback,slot,0,pc.earfcn,pc.pci,nowMs);
            m.lastCard=fallback;
            m.primaryCard=fallback;
        }
        boolean caHolds = binding[slot]>0 && caMs[slot] >= screenSince && caMs[slot] != 0 && (nowMs - caMs[slot] <= FRESH_MS * 6
            || rrc[slot] == 4 && pc != null && pc.earfcn == caPcell[slot][0] && pc.pci == caPcell[slot][1]);
        if (caHolds && caMs[slot]>=displayReset[slot] && caMs[slot]<=nowMs) m.caConfiguredCount=caCells[slot].size();
        if (meas) for (Cc c : carriers[slot]) {
            CellId ci = cellIds[slot].get(c.index);
            if (ci != null && (ci.superseded || ci.earfcn!=c.earfcn && ci.seen<ms[slot])) ci = null;
            if (ci != null && ci.seen >= ms[slot] && (ci.earfcn != c.earfcn || ci.pci != c.pci)) continue;
            if (ci != null && (ci.seen < screenSince || nowMs - ci.seen > FRESH_MS * 6 || ci.pci != c.pci)) ci = null;
            RadioState.Carrier k = new RadioState.Carrier();
            k.label = (c.index == 0 ? "PCell" : "SCell" + c.index) + (ci != null && ci.earfcn == c.earfcn ? " B" + ci.band : "") + " " + c.earfcn + "/" + c.pci;
            mark(k, slot, c.index, c.earfcn, c.pci, nowMs);
            k.primary = c.index == 0 && (pc == null || pc.earfcn == c.earfcn && pc.pci == c.pci);
            if (k.primary && nearScreen[slot] == screenSince && c.earfcn == nearChannel[slot] && c.pci == nearPci[slot])
                for (int cw=0;cw<2;cw++) {
                    RadioState.DlRow row=nearBler[slot][cw];
                    if (row!=null && row.at<=nowMs && (k.errors[cw]==null || row.at>k.errors[cw].at))
                        k.errors[cw]=row;
                }
            k.active = c.measured;
            k.configured=caHolds && matches(slot,c.index,c.earfcn,c.pci);
            if (k.configured && c.index>0 && c.index<8) k.on=caOn[slot][c.index];
            if (ci != null && ci.earfcn == c.earfcn && validBw(ci.dlBw)) k.bwMHz = ci.dlBw / 10.0;
            if (c.measured && rxCurrent[slot]) {
                k.measuredUntil = ms[slot] + FRESH_MS;
                if (k.primary && ms[slot] >= displayReset[slot] && c.ulEarfcn >= 0
                        && c.ulEarfcn == RadioState.expectedUl(c.earfcn) && ms[slot] >= m.ulReportedAt) {
                    m.reportedUl = c.ulEarfcn;
                    m.ulReportedAt = ms[slot];
                }
                if (c.raw[0] >= 1 && c.raw[0] <= 10) k.tm = c.raw[0];
                if (c.raw[3] >= 1 && c.raw[3] <= 8) k.ri = c.raw[3];
                if (c.raw[1] >= 0 && c.raw[1] <= 15) k.cqi0 = c.raw[1];
                if (k.ri >= 2 && c.raw[2] >= 0 && c.raw[2] <= 15) k.cqi1 = c.raw[2];
                k.rxPower = rxValues(c, c.rsrp4);
                k.rxRssi = rxValues(c, c.rssi4);
                k.rxSinr = rxValues(c, c.sinr4);
            }
            if (c.index == 0 && rxCurrent[slot]) {
                // The carrier the modem reported with this very PCell; never taken from the DL width.
                CellId own = cellIds[slot].get(0);
                if (own != null && !own.superseded && own.seen >= screenSince && own.seen >= displayReset[slot]
                        && own.seen > lastHandover[slot] && own.earfcn == c.earfcn && own.pci == c.pci && validBw(own.ulBw)) m.ulBwMHz = own.ulBw / 10.0;
            }
            if (k.primary && m.reportedUl != RadioState.NONE) {
                k.reportedUl = m.reportedUl;
                k.ulReportedAt = m.ulReportedAt;
            }
            if (c.measured) { k.rsrp = c.rsrp; k.rsrq = c.rsrq; if (c.sinr != -20 || c.sinr4[0] != -255) k.sinr = c.sinr; } // -20 without one antenna: not measured
            else if (c.index > 0 && c.index < 8) {
                // An SCell row without values between two measured ones: keep the last values for FRESH_MS.
                Cc g = goodCc[slot][c.index];
                if (g != null && g.earfcn == c.earfcn && g.pci == c.pci && fresh(goodMs[slot][c.index], nowMs)) {
                    k.active = true; k.rsrp = g.rsrp; k.rsrq = g.rsrq; k.sinr = g.sinr;
                }
            }
            if (c.index<8 && rxCurrent[slot] && c.pci<=503 && ms[slot]>=displayReset[slot]) {
                k.channel=c.earfcn; k.pci=c.pci;
                RadioState.Carrier old=previous[slot][c.index];
                if(old!=null && (old.channel!=c.earfcn || old.pci!=c.pci || old.observed<screenSince))old=null;
                k.observed=ms[slot];
                k.remember(old);
                if (k.primary && k.ulReportedAt > m.ulReportedAt && fresh(k.ulReportedAt, nowMs)) {
                    m.reportedUl = k.reportedUl;
                    m.ulReportedAt = k.ulReportedAt;
                }
                if(k.bwMHz<=0 && old!=null) k.bwMHz=old.bwMHz;
                if(k.bwMHz<=0 && c.index==0 && ci==null){
                    CellId known=cellIds[slot].get(0);
                    if(known!=null && !known.superseded && known.seen>=screenSince && known.seen>=displayReset[slot]
                            && known.seen>=servingSince[slot] && known.earfcn==c.earfcn && known.pci==c.pci
                            && validBw(known.dlBw)) k.bwMHz=known.dlBw/10.0;
                }
                if(k.primary && m.bwMHz<=0)m.bwMHz=k.bwMHz;
                if(ci==null || ci.band<=0 || ci.band>88){
                    double[] band=RadioState.lteBand(c.earfcn);
                    if(band!=null)k.label=(c.index==0?"PCell":"SCell"+c.index)+" B"+(int)band[0]+"* "+c.earfcn+"/"+c.pci;
                }
                previous[slot][c.index]=k;
                if(k.primary) {
                    m.primaryCard=k;
                }
            }
            m.carriers.add(k);
            if (c.index == 0 && c.pci >= 0 && c.pci <= 503 && m.earfcn == RadioState.NONE) {
                m.earfcn = c.earfcn; m.pci = c.pci;
            }
            if (c.index != 0 || !c.measured) continue;
            if (servingSince[slot] > 0 && ms[slot] >= servingSince[slot] && ms[slot] > lastHandover[slot] && c.pci <= 503) { m.pcellMs = ms[slot]; m.identitySince = Math.max(m.identitySince, servingSince[slot]); }
            m.rsrp = c.rsrp;
            if (c.rsrq != -255 && c.rsrq != 255) m.rsrq = c.rsrq;
            if (c.sinr != -255 && c.sinr != 255) m.sinr = c.sinr;
            int rssi = -255;
            for (int v : c.rssi4) rssi = Math.max(rssi, v);
            if (rssi > -255) m.rssi = rssi;
            m.cqi = k.cqi0; m.ri = k.ri;
            long tb = 0, bad = 0;
            for (int k2 = 0; k2 < 8; k2++) {
                for (int cw = 0; cw < 2; cw++) {
                    RadioState.DlRow v = dlStat[slot][k2][cw];
                    if (v == null || !fresh(v.at, nowMs)) continue;
                    tb += v.tb;
                    bad += v.tb * v.bler;
                }
            }
            if (tb > 0) m.blerDl = (int) Math.round((double) bad / tb);
            if (ulStat[slot] != null && nowMs - ulStatMs[slot] <= FRESH_MS) { m.blerUl = (int) ulStat[slot][1]; m.iblerUl = (int) ulStat[slot][2]; }
        }
        // SCells configured by 0x5c415 but missing from the measurements (not activated) still belong to the CA set.
        // The modem sends 0x5c415 when the set changes: it holds while connected on the same PCell.
        if (caHolds && !caCells[slot].isEmpty()) {
            if (m.carriers.isEmpty() && pc != null) {
                RadioState.Carrier k = new RadioState.Carrier();
                mark(k, slot, 0, pc.earfcn, pc.pci, nowMs);
                k.primary = true; k.configured=true;
                if(m.lastCard!=null)k.remember(m.lastCard);
                k.label = "PCell B" + pc.band + " " + pc.earfcn + "/" + pc.pci;
                if (pc.dlBw > 0 && pc.dlBw < 255) k.bwMHz = pc.dlBw / 10.0;
                m.carriers.add(k);
            }
            for (int[] c : caCells[slot]) {
                boolean have = false;
                if (meas) for (Cc x : carriers[slot]) if (x.earfcn == c[1] && x.pci == c[2]) have = true;
                if (have) continue;
                RadioState.Carrier k = new RadioState.Carrier();
                mark(k, slot, c[0], c[1], c[2], nowMs);
                k.configured=true;
                k.label = "SCell" + c[0] + " B" + c[3] + " " + c[1] + "/" + c[2];
                RadioState.Carrier priorCard=c[0]>0 && c[0]<8 ? previous[slot][c[0]] : null;
                if(priorCard!=null && priorCard.observed>=screenSince && priorCard.channel==c[1] && priorCard.pci==c[2]){
                    k.remember(priorCard); k.bwMHz=priorCard.bwMHz;
                }
                CellId sc = cellIds[slot].get(c[0]);
                if (sc != null && sc.seen >= screenSince && nowMs - sc.seen <= FRESH_MS * 6 && sc.pci == c[2] && sc.earfcn == c[1] && sc.dlBw > 0 && sc.dlBw < 255) k.bwMHz = sc.dlBw / 10.0;
                Cc g = c[0] > 0 && c[0] < 8 ? goodCc[slot][c[0]] : null;
                if (g != null && g.earfcn == c[1] && g.pci == c[2] && fresh(goodMs[slot][c[0]], nowMs)) {
                    k.active = true; k.rsrp = g.rsrp; k.rsrq = g.rsrq; k.sinr = g.sinr;
                }
                m.carriers.add(k);
            }
        }
        if (m.earfcn == RadioState.NONE && reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS) {
            List<MeasCell> rep0 = reports[slot].get(0);
            if (rep0 != null) for (MeasCell c : rep0) if (fresh(c.seen, nowMs) && c.kind.equals("serving")) { m.earfcn = c.earfcn; m.pci = c.pci; break; }
        }
        rates(m, slot, nowMs);
        if (reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS) {
            List<MeasCell> best = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (List<MeasCell> l : reports[slot].values()) for (MeasCell c : l)
                if (fresh(c.seen, nowMs) && !c.kind.equals("serving") && seen.add(c.earfcn + "/" + c.pci)) best.add(c);
            java.util.Collections.sort(best, (x, y) -> y.rsrp - x.rsrp);
            best = settled(slot, m.earfcn * 1000L + m.pci, best, seen, nowMs);
            for (int i = 0, shown = 0; i < best.size() && shown < 8; i++) {
                MeasCell c = best.get(i);
                if (c.earfcn == m.earfcn && c.pci == m.pci) continue;
                boolean own = false;   // a secondary carrier has its own line
                for (RadioState.Carrier k : m.carriers) own |= k.channel == c.earfcn && k.pci == c.pci;
                if (own) continue;
                shown++;
                RadioState.Neighbour n = new RadioState.Neighbour();
                n.label = c.earfcn + "/" + c.pci;
                n.level = c.rsrp;
                n.quality = (int) Math.round(c.rsrq / 2.0);
                // Neighbours on the other carriers mostly come with exactly 47, 0.0 dB: nobody has measured it there.
                if (c.q3 > 0 && c.q3 <= 127 && (c.q3 != 47 || c.earfcn == m.earfcn)) n.sinr = (c.q3 - 47) / 2.0;
                m.neighbours.add(n);
            }
        }
        m.handovers = (int) hoCount[slot];
        m.releases = (int) releaseCount[slot];
    }

    /** A neighbour missing in some reports stays this long; the modem measures the weak ones in turn. */
    static final long NEAR_MS = 30000;
    private final List<List<MeasCell>> near = java.util.Arrays.asList(new ArrayList<>(), new ArrayList<>());
    private final long[] nearOwn = {-1, -1};

    /** The list without jumps: a cell stays for a while after its last report, and two cells change places only when they differ by 2 dB. */
    private List<MeasCell> settled(int slot, long own, List<MeasCell> now, java.util.Set<String> names, long nowMs) {
        List<MeasCell> old = near.get(slot), all = new ArrayList<>();
        if (nearOwn[slot] != own) { old.clear(); nearOwn[slot] = own; }
        java.util.Map<Long, MeasCell> fresh = new java.util.LinkedHashMap<>();
        for (MeasCell c : now) fresh.put(c.earfcn * 1000L + c.pci, c);
        for (MeasCell c : old) {
            MeasCell next = fresh.remove(c.earfcn * 1000L + c.pci);
            if (next != null) all.add(next);
            else if (nowMs >= c.seen && nowMs - c.seen <= NEAR_MS) all.add(c);
        }
        all.addAll(fresh.values());
        for (int i = 1; i < all.size(); i++) for (int k = i; k > 0 && all.get(k).rsrp - all.get(k - 1).rsrp >= 2; k--) java.util.Collections.swap(all, k, k - 1);
        near.set(slot, new ArrayList<>(all));
        return all;
    }

    boolean overview(StringBuilder t, int slot, long nowMs) {
        boolean meas = ms[slot] != 0 && nowMs - ms[slot] <= FRESH_MS;
        boolean id = cellMs[slot] != 0 && nowMs - cellMs[slot] <= FRESH_MS * 6;
        boolean rate = fresh(dlMs[slot], nowMs) || fresh(ulMs[slot], nowMs);
        boolean rrcKnown = rrc[slot] >= 0;
        if (!meas && !id && !rate && !rrcKnown) return false;
        CellId pc = cellIds[slot].get(0);
        if (rrcKnown) t.append("  RRC ").append(RRC_NAMES[rrc[slot]]).append('\n');
        List<MeasCell> rep0 = reports[slot].get(0);
        if (!(id && pc != null) && rep0 != null && reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS)
            for (MeasCell m : rep0) if (m.kind.equals("serving")) { t.append("  LTE ").append(m.earfcn).append('/').append(m.pci).append(" (по отчёту измерений)\n"); break; }
        if (id && pc != null) {
            t.append("  LTE B").append(pc.band).append(' ').append(pc.earfcn).append('/').append(pc.pci);
            if (pc.dlBw > 0 && pc.dlBw < 255) t.append(' ').append(pc.dlBw % 10 == 0 ? String.valueOf(pc.dlBw / 10) : String.format(Locale.ROOT, "%.1f", pc.dlBw / 10.0)).append(" МГц");
            if (pc.eci != 0xffffffffL) t.append(String.format(Locale.ROOT, " · %d-%s eNB %d-%d TAC %d", pc.mcc, mnc(pc), pc.eci >> 8, pc.eci & 255, pc.tac));
            t.append('\n');
        }
        if (meas) for (Cc c : carriers[slot]) {
            CellId ci = cellIds[slot].get(c.index);
            String band = ci != null && ci.earfcn == c.earfcn ? "B" + ci.band + " " : "";
            if (c.index == 0) {
                if (!c.measured) continue;
                int rssi = -255;
                for (int v : c.rssi4) rssi = Math.max(rssi, v);
                t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SINR %d%s\n", c.rsrp, c.rsrq, c.sinr, rssi > -255 ? "  RSSI " + rssi : ""));
                StringBuilder q = new StringBuilder();
                if (c.raw[1] >= 0) q.append("CQI ").append(c.raw[1]).append(c.raw[2] >= 0 ? "/" + c.raw[2] : "").append("  RI ").append(c.raw[3]).append("  TM").append(c.raw[0]);
                if (phText[slot] != null && nowMs - phMs[slot] <= FRESH_MS) q.append(q.length() > 0 ? "  " : "").append("PHR ").append(phLast[slot]).append(" дБ").append(phLast[slot] <= -23 ? " (предел)" : "");
                if (q.length() > 0) t.append("  ").append(q).append('\n');
                StringBuilder bl = new StringBuilder();
                long tb = 0, bad = 0;
                for (int k = 0; k < 8; k++) {
                    for (int cw = 0; cw < 2; cw++) {
                        RadioState.DlRow v = dlStat[slot][k][cw];
                        if (v == null || !fresh(v.at, nowMs)) continue;
                        tb += v.tb;
                        bad += v.tb * v.bler;
                    }
                }
                if (tb > 0) bl.append(String.format(Locale.ROOT, "BLER DL %.0f %%", (double) bad / tb));
                if (ulStat[slot] != null && nowMs - ulStatMs[slot] <= FRESH_MS) bl.append(bl.length() > 0 ? " · " : "").append("BLER UL ").append(ulStat[slot][1]).append(" %");
                if (bl.length() > 0) t.append("  ").append(bl).append('\n');
            } else {
                t.append("  SCell").append(c.index).append(' ').append(band).append(c.earfcn).append('/').append(c.pci);
                if (c.measured) t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SINR %d", c.rsrp, c.rsrq, c.sinr));
                else t.append("  не активна");
                t.append('\n');
            }
        }
        if (rate && (dlBps[slot] > 0 || ulBps[slot] > 0 || rrc[slot] == 4)) {
            t.append(String.format(Locale.ROOT, "  DL %s  UL %s Мбит/с", speed(dlBps[slot], dlMs[slot], nowMs), speed(ulBps[slot], ulMs[slot], nowMs)));
            if (harqMs[slot] != 0 && nowMs - harqMs[slot] <= FRESH_MS && harqTb[slot] >= 20)
                t.append(String.format(Locale.ROOT, " · повторы RLC UL %.0f %%", 100.0 * harqNack[slot] / Math.max(1, harqData[slot])));
            t.append('\n');
        }
        if (volte[slot] && voiceRb[slot] != null) voiceConfirmed[slot] = true;
        if (voiceRb[slot] != null) t.append("  Голос ").append(voiceRb[slot]).append(voiceConfirmed[slot] ? " · VoLTE" : " · по трафику")
            .append(voicePackets[slot] >= 0 && nowMs - pdcpMs[slot] <= FRESH_MS ? " · UL " + voicePackets[slot] + " пакетов/с" : String.format(Locale.ROOT, " · UL %d TB/с", voicePeriodTb[slot]))
            .append(String.format(Locale.ROOT, ", %.1f кбит/с", voicePeriodBytes[slot] * 8 / 1000.0)).append('\n');
        if (reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS) {
            List<MeasCell> best = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (List<MeasCell> l : reports[slot].values()) for (MeasCell c : l)
                if (!c.kind.equals("serving") && seen.add(c.earfcn + "/" + c.pci)) best.add(c);
            java.util.Collections.sort(best, (x, y) -> y.rsrp - x.rsrp);
            if (!best.isEmpty()) {
                t.append("  Соседи (").append(best.size()).append("):");
                for (int i = 0; i < Math.min(3, best.size()); i++) {
                    MeasCell c = best.get(i);
                    t.append(i == 0 ? " " : " | ").append(c.earfcn).append('/').append(c.pci).append(' ').append(c.rsrp).append('/').append(q2(c.rsrq));
                }
                t.append('\n');
            }
        }
        if (hoCount[slot] > 0 || releaseCount[slot] > 0 || setups[slot] > 0)
            t.append("  HO ").append(hoCount[slot]).append(pingPong[slot] > 0 ? " (пинг-понг " + pingPong[slot] + ")" : "").append(" · RRC уст. ").append(setups[slot]).append(setupFails[slot] > 0 ? " (неудач " + setupFails[slot] + " в " + failSeries[slot] + " сер.)" : "")
                .append(" · освобождений ").append(releaseCount[slot]).append(reselections[slot] > 0 ? " · перевыборов " + reselections[slot] : "").append('\n');
        return true;
    }

    String summary(long nowMs, int dataSlot) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            boolean meas = ms[slot] != 0 && nowMs - ms[slot] <= FRESH_MS;
            boolean id = cellMs[slot] != 0 && nowMs - cellMs[slot] <= FRESH_MS * 6;
            boolean rate = fresh(dlMs[slot], nowMs) || fresh(ulMs[slot], nowMs);
            if (!meas && !id && !rate) continue;
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append('\n');
            CellId pc = cellIds[slot].get(0);
            if (id && pc != null && pc.eci != 0xffffffffL)
                t.append(String.format(Locale.ROOT, "  %d-%s TAC %d eNB %d сота %d (ECI %d)\n", pc.mcc, mnc(pc), pc.tac, pc.eci >> 8, pc.eci & 255, pc.eci));
            if (caMs[slot] != 0 && nowMs - caMs[slot] <= FRESH_MS * 6 && caText[slot].length() > 0) t.append("  CA: ").append(caText[slot]).append('\n');
            if (rate) t.append(String.format(Locale.ROOT, "  DL %s Мбит/с  UL %s Мбит/с\n", speed(dlBps[slot], dlMs[slot], nowMs), speed(ulBps[slot], ulMs[slot], nowMs)));
            if (harqMs[slot] != 0 && nowMs - harqMs[slot] <= FRESH_MS && harqTb[slot] > 0)
                t.append("  ").append(rlcLine(slot)).append(bufShown[slot] >= 0 ? String.format(Locale.ROOT, " · буфер до %d КБ\n", bufShown[slot] / 1024) : "\n");
            if (harqMs[slot] != 0 && nowMs - harqMs[slot] <= FRESH_MS && harqPer[slot] != null && !harqPer[slot].isEmpty())
                t.append("    по каналам: ").append(harqPer[slot]).append('\n');
            if (pdcpMs[slot] != 0 && nowMs - pdcpMs[slot] <= FRESH_MS && pdcpText[slot] != null && !pdcpText[slot].isEmpty())
                t.append("  UL пакеты: ").append(pdcpText[slot]).append('\n');
            if (reportMs[slot] != 0 && nowMs - reportMs[slot] <= FRESH_MS) {
                int intra = 0, inter = 0;
                java.util.Set<Integer> freqs = new java.util.TreeSet<>();
                for (List<MeasCell> l : reports[slot].values()) for (MeasCell c : l) {
                    if (c.kind.equals("intra")) intra++;
                    else if (c.kind.equals("inter")) { inter++; freqs.add(c.earfcn); }
                }
                t.append("  Отчёт измерений: соседей ").append(intra).append(" на своей частоте, ").append(inter)
                    .append(" на других ").append(freqs).append('\n');
                List<MeasCell> best = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (List<MeasCell> l : reports[slot].values()) for (MeasCell c : l)
                    if (!c.kind.equals("serving") && seen.add(c.earfcn + "/" + c.pci)) best.add(c);
                java.util.Collections.sort(best, (x, y) -> y.rsrp - x.rsrp);
                for (int i = 0; i < Math.min(4, best.size()); i++) {
                    MeasCell c = best.get(i);
                    t.append(String.format(Locale.ROOT, "    %s %d/%d  RSRP %d  RSRQ %s%s\n", c.kind.equals("intra") ? "своя" : "друг.",
                        c.earfcn, c.pci, c.rsrp, q2(c.rsrq), c.q3 > 0 && c.q3 <= 127 ? "  SINR " + q2(c.q3 - 47) : ""));
                }
            }
            if (rrc[slot] >= 0) {
                t.append("  RRC ").append(RRC_NAMES[rrc[slot]]);
                if (setups[slot] > 0) t.append(String.format(Locale.ROOT, " · установлений %d, среднее %d мс", setups[slot], setupSumMs[slot] / setups[slot]));
                if (setupFails[slot] > 0) t.append(", неудачных попыток ").append(setupFails[slot]).append(" (серий ").append(failSeries[slot]).append(')');
                if (reselections[slot] > 0) t.append(", перевыборов соты ").append(reselections[slot]);
                if (reest[slot] > 0) t.append(", восстановлений ").append(reest[slot]).append(lastReest[slot] != null ? " (" + lastReest[slot] + ")" : "");
                t.append('\n');
            }
            if (phText[slot] != null && nowMs - phMs[slot] <= FRESH_MS) t.append("  Запас мощности PHR ").append(phText[slot]).append('\n');
            if (!bearerSet[slot].isEmpty()) {
                t.append("  Радиоканалы: ").append(String.join(" ", bearerSet[slot].keySet()))
                    .append(voiceRb[slot] != null ? " · голос " + voiceRb[slot] : "").append('\n');
                for (java.util.Map.Entry<String, String> e : bearerSet[slot].entrySet())
                    if (e.getValue() != null && !e.getValue().isEmpty()) t.append("    ").append(e.getKey()).append(": PDCP ").append(e.getValue()).append('\n');
            }
            if (hoCount[slot] > 0 || releaseCount[slot] > 0) {
                t.append("  Хэндоверов ").append(hoCount[slot]).append(pingPong[slot] > 0 ? " (пинг-понг " + pingPong[slot] + ")" : "").append(", освобождений соединения ").append(releaseCount[slot]).append('\n');
                if (hoText[slot] != null) t.append("  Последний хэндовер: ").append(hoText[slot]).append('\n');
            }
            if (measConfigText[slot] != null) t.append("  События измерений:\n").append(measConfigText[slot]);
            if (apn[slot] != null) t.append("  APN ").append(apn[slot]).append('\n');
            if (!meas) continue;
            for (Cc c : carriers[slot]) {
                t.append(c.index == 0 ? "  PCell " : "  SCell" + c.index + " ").append(c.earfcn).append('/').append(c.pci);
                if (!c.measured) {
                    t.append("  не измеряется\n");
                    continue;
                }
                t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SINR %d\n", c.rsrp, c.rsrq, c.sinr));
                StringBuilder rx = new StringBuilder();
                for (int i = 0; i < 4; i++) if (c.rsrp4[i] != -255) rx.append(rx.length() == 0 ? "" : " / ").append(c.rsrp4[i]);
                if (rx.length() > 0) t.append("    RSRP по антеннам ").append(rx).append('\n');
                if (c.raw[1] >= 0) t.append(String.format(Locale.ROOT, "    CQI %d%s  RI %d  TM%d\n", c.raw[1],
                    c.raw[2] >= 0 ? "/" + c.raw[2] : "", c.raw[3], c.raw[0]));
            }
        }
        if (t.length() == 0) return "";
        return "\nICD модема · соты, несущие, скорость (по SIM)\n" + t;
    }

    private static int u16(byte[] r, int o) {
        return (r[o] & 255) | (r[o + 1] & 255) << 8;
    }

    private static int s16(byte[] r, int o) {
        return (short) u16(r, o);
    }

    private static long u32(byte[] r, int o) {
        return (u16(r, o) | (long) u16(r, o + 2) << 16) & 0xffffffffL;
    }
}
