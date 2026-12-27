package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

/**
 * Numbers for the graphic screen (RadioGraphView), refreshed with the NSG pages during a live capture:
 * per SIM the serving cell, signal, carriers, throughput and neighbours, plus a short history for the charts.
 * The decoders fill a Sim through their fill(...) methods; nothing here is written to the journal.
 */
final class RadioState {
    static final int NONE = Integer.MIN_VALUE;
    /** Points kept: all of the last ten minutes, before them evenly thinned ones, so that the charts have the whole record. */
    static final int HISTORY = 3600, HISTORY_OLD = 1500;
    private static final long HISTORY_FULL_MS = 600000;
    static void trim(List<Point> h) {
        if (h.size() <= HISTORY) return;
        long first = h.get(0).ms, full = h.get(h.size() - 1).ms - HISTORY_FULL_MS, step = Math.max(1, (full - first) / HISTORY_OLD);
        List<Point> kept = new ArrayList<>();
        for (Point p : h) if (p.ms > full || kept.isEmpty() || p.ms / step != kept.get(kept.size() - 1).ms / step) kept.add(p);
        // The clock may have stood still: never more than allowed.
        if (kept.size() > HISTORY) kept.subList(0, kept.size() - HISTORY).clear();
        h.clear(); h.addAll(kept);
    }
    /** Two measurements of a chart are joined when no longer apart: the modem skips some around a cell change. */
    static final long JOIN_MS = 5000;

    static final class DlRow {
        final long at, bps, bler, ibler, tb;
        final boolean bound;
        DlRow(long at, long bps, long bler, long ibler, long tb, boolean bound) {
            this.at=at; this.bps=bps; this.bler=bler; this.ibler=ibler; this.tb=tb; this.bound=bound;
        }
    }

    static final class Carrier {
        final DlRow[] dl = new DlRow[2], errors = new DlRow[2];
        int index=-1,channel=NONE,pci=NONE;
        long observed,ulReportedAt;
        int reportedUl = NONE;
        final String[] lastRx=new String[3];
        final long[] rxTime=new long[3];
        /** Antennas 2 and 3 were measured last at this time, together with this many antennas. */
        long wideAt;
        int wideCount;
        final int[] shown=new int[7];
        final long[] time=new long[7];
        void remember(Carrier old) {
            if (ulReportedAt == 0 && old != null) {
                ulReportedAt = old.ulReportedAt;
                reportedUl = old.reportedUl;
            }
            String[] rx={rxPower,rxSinr,rxRssi};
            int antennas=ExpertLte.antennaCount(rxPower);
            if(antennas>2) { wideAt=observed;wideCount=antennas; }
            else if(old!=null) { wideAt=old.wideAt;wideCount=old.wideCount; }
            for(int i=0;i<3;i++) {
                if(rx[i]!=null) { lastRx[i]=rx[i]; rxTime[i]=observed; }
                else if(old!=null) { lastRx[i]=old.lastRx[i]; rxTime[i]=old.rxTime[i]; }
            }
            int[] values={rsrp,rsrq,sinr,cqi0,cqi1,ri,tm};
            for(int i=0;i<values.length;i++){
                int v=values[i];
                if(measuredUntil>0 && v!=NONE && v!=255 && v!=-255){
                    shown[i]=v; time[i]=observed;
                } else if(old!=null){
                    shown[i]=old.shown[i];time[i]=old.time[i];
                }
            }
        }
        String label, rxPower, rxSinr, rxRssi;
        boolean primary;
        int cqi0 = NONE, cqi1 = NONE, ri = NONE, tm = NONE;
        long measuredUntil;
        int rsrp = NONE, rsrq = NONE, sinr = NONE;
        double bwMHz;
        boolean active, androidOnly, configured;
        long configUntil, rxUntil;
        /** The secondary carrier is switched on (1) or off (0) by the network; -1 not reported. */
        int on = -1;
    }

    static final class Neighbour {
        String label;
        int level = NONE, quality = NONE;
        /** RS-SINR in dB; NaN = not told. */
        double sinr = Double.NaN;
    }

    /** 5G cell of a SIM as Android has it: the serving one in SA, the added one in NSA. */
    static final class NrCell {
        boolean sa;
        int arfcn = NONE, pci = NONE, band = NONE, tac = NONE;
        long nci = -1;
        String networkCode;
        /** RSRP, RSRQ, SINR of the synchronization signal and of CSI-RS. */
        final int[] ss = {NONE, NONE, NONE}, csi = {NONE, NONE, NONE};
        final List<NrScan.Measured> neighbours = new ArrayList<>();
        boolean known() { return arfcn != NONE || pci != NONE || ss[0] != NONE || nci >= 0; }
        /** The cell the modem measures; its identity in the network from Android when that means the same cell. Null when no 5G cell serves. */
        static NrCell of(NrNative.View v, NrCell phone) {
            NrNative.Cc a = v.active ? v.primary() : null;
            if (a == null) return null;
            NrCell c = new NrCell();
            c.sa = !v.nsa; c.arfcn = a.arfcn; c.pci = a.pci;
            if (v.config != null) c.band = v.config.band;
            c.ss[0] = a.rsrp[0]; c.ss[1] = a.rsrq; c.ss[2] = a.sinr[0];
            c.csi[0] = a.csiRsrp; c.csi[2] = a.csiSinr;
            c.neighbours.addAll(v.neighbours);
            if (phone != null && phone.pci == c.pci && (phone.arfcn == c.arfcn || phone.arfcn == NONE)) {
                c.tac = phone.tac; c.nci = phone.nci; c.networkCode = phone.networkCode;
                if (c.band == NONE) c.band = phone.band;
            }
            return c;
        }
    }

    static final class Sim {
        /** null without 5G. */
        NrCell nr;
        /** Answer of NrCheck: does the 5G of the icon work. */
        int five = NrCheck.UNKNOWN;
        /** Why there is no 5G, a cause of NrCheck. */
        int noFive = NrCheck.UNKNOWN;
        /** Blocks of the last second that needed more power than allowed, %, and what they lacked, dB; see PowerNeed. Set with link. */
        int cut = NONE, lack = NONE;
        /** What the commands of the base station added to the power of the phone, dB. */
        int loop = NONE;
        /** The modem keeps silent about the 3G cell: its level is that of Android. */
        boolean phoneLevel;
        /** Answer of LinkCheck. */
        int link = LinkCheck.UNKNOWN;
        int slot;
        boolean data, android;
        /** Measured RSRP and RSRQ with quarters of a dB, by EARFCN * 1000 + PCI; null without the modem. */
        java.util.Map<Long, double[]> levels;
        final DlRow[] unassignedDl = new DlRow[16]; // cellIndex * 2 + codeword
        String tech, rrc, networkCode, plmn, cell, extra, icon, rlcUl;
        /** Android: service state other than in service, roaming and home/network comparison. */
        String service, roam, homeNetwork, registration;
        int eci = NONE, tac = NONE;
        int reportedUl = NONE;
        long ulReportedAt;
        boolean freshUl(long now) {
            return ulReportedAt > 0 && now >= ulReportedAt && now - ulReportedAt <= STREAM_TIMEOUT
                    && reportedUl != NONE && reportedUl == expectedUl(earfcn);
        }
        long pcellMs, identitySince, registrationUntil;
        int lastEci = NONE, lastTac = NONE;
        /** Registered network of this very cell (MIPC). */
        String servingCode;
        /** Addresses of the mobile data connection as Android has them now; for the screen only. */
        String dataIp;
        long lastIdentityAt;
        List<String> broadcast;
        long broadcastUntil;
        int band = NONE, earfcn = NONE, pci = NONE;
        double bwMHz, ulBwMHz;
        // LTE
        int rsrp = NONE, rsrq = NONE, sinr = NONE, rssi = NONE, cqi = NONE, ri = NONE, blerDl = NONE, blerUl = NONE, iblerUl = NONE;
        /** Of the SIM: with a 5G leg the modem counts both ways here (0x5c241, 0x5c245). */
        double dlMbps = -1, ulMbps = -1;
        /** Through LTE alone, down and up; −1 unknown. The same as above without a 5G leg. */
        final double[] lteMbps = {-1, -1};
        // GSM (in a call or idle)
        int rxlev = NONE, rxqual = NONE, ci = NONE, c1 = NONE;
        /** The 2G pages; null while the SIM is not in 2G or the source is Android. */
        GsmView gsm;
        /** The 3G pages; null while the SIM is not in 3G or the source is Android. */
        UmtsView umts;
        String codec, ta, lastTa, accessTa, taDiagnostic;
        long taAt, lastTaAt, accessTaAt, emMacTaAt;
        int emMacTa = NONE;
        String rlcRetx;
        long rlcRetxAt;
        EmLteScan.Phy emPhy;
        L1CellScan.RxRsrq rxRsrq;
        String emMacTaReason = "no_confirmed_report";
        // LTE, computed (1.58): path loss = SIB2 referenceSignalPower − RSRP; Tx ≈ Pcmax − PHR; DL modulation by MCS.
        int pathLoss = NONE, txDbm = NONE, mcsDl = NONE;
        long mcsUntil;
        boolean mcsMissing;
        String modDl;
        int caConfiguredCount = NONE;
        Carrier primaryCard;
        Carrier lastCard;
        long displaySince;
        LteL1Stream.Tx tx;
        IcdScan.Bsr bsr;
        LteModulation.Shares modulation;
        /** Downlink cyclic prefix: 0 normal, 1 extended. */
        int dlPrefix = NONE;
        IcdScan.UlGrant ulGrant;
        /** Per-second PHY values of the native ICD records by carrier index, and the RLC/PDCP downlink; null without them. */
        IcdNative.Cc[] icd;
        IcdNative.Bearer icdBearer;
        /** T300, T301, T310, N310, T311, N311 of the serving cell; null until the modem names them. */
        int[] timers;
        IcdNative.Radio icdRadio;
        java.util.TreeMap<Integer, int[]> rohc;
        java.util.TreeMap<Integer, String> features;
        java.util.TreeMap<Integer, int[]> mobility;
        EmNetScan.Net net;
        /** Power headroom of the SIM's last report, dB. */
        int phr = NONE;
        final List<Carrier> carriers = new ArrayList<>();
        final List<Neighbour> neighbours = new ArrayList<>();
        int handovers, releases;

        boolean lte() { return "LTE".equals(tech); }
        boolean gsm() { return "2G".equals(tech); }
        boolean umts() { return "3G".equals(tech); }
        /** Standalone 5G: with an LTE anchor the SIM stays in LTE. */
        boolean nr() { return "NR".equals(tech); }
        /** LTE, NR and 3G share the RSRP/RSRQ/SINR fields (RSCP and Ec/No in 3G). */
        boolean rsrpLike() { return "LTE".equals(tech) || "NR".equals(tech) || "3G".equals(tech); }
        boolean empty() { return tech == null; }
    }

    /** One second of the charts. */
    static final class Point {
        long ms;
        /** Timeline: the network and 5G beside it, the serving cell. */
        byte net;
        int channel = NONE, pci = NONE;
        int rsrp = NONE, sinr = NONE, rxlev = NONE;
        double dl = -1, ul = -1;
        boolean lte;
        /** 2G chart: RxLev, C/I, RxQual, transmit power; NaN when not measured. */
        final double[] gsm = {Double.NaN,Double.NaN,Double.NaN,Double.NaN};
        /** 3G chart: RSSI, RSCP, RSCP of two neighbours, transmit power. */
        final double[] umts = {Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN};
        /** 5G chart: SS-RSRP, SS-RSRQ, SS-SINR. */
        final double[] nr = {Double.NaN,Double.NaN,Double.NaN};
        /** 5G of the modem: CSI-RSRP, CSI-SINR, PUSCH power; 64QAM and 256QAM DL, 64QAM and 256QAM UL in %; Mbit/s: with LTE DL, UL, 5G alone DL, UL. */
        final double[] leg = {Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN};
        /** Null when no 5G cell serves. */
        static Point of(NrNative.View v,Sim lte,long now) {
            NrNative.Cc c=v.active?v.primary():null;
            if(c==null)return null;
            Point p=new Point();
            p.ms=now;
            p.nr[0]=known(c.rsrp[0]);p.nr[1]=known(c.rsrq);p.nr[2]=known(c.sinr[0]);
            p.leg[0]=known(c.csiRsrp);p.leg[1]=known(c.csiSinr);p.leg[2]=known(c.pusch);
            for(int i=0;i<2;i++) { p.leg[3+i]=NrNative.share(c.dlShare,2+i);p.leg[5+i]=NrNative.share(c.ulShare,2+i); }
            if(v.dl[1]>=0) { p.leg[9]=v.dl[1]/1e6;p.leg[7]=p.leg[9]+Math.max(0,lte.lteMbps[0]); }
            if(v.ul[1]>=0) { p.leg[10]=v.ul[1]/1e6;p.leg[8]=p.leg[10]+Math.max(0,lte.lteMbps[1]); }
            return p;
        }
        private static double known(int v) { return v==NONE?Double.NaN:v; }
        final int[] rf = {NONE,NONE,NONE,NONE,NONE,NONE,NONE,NONE,NONE}; // RSRP/S1, RSSI/S1, SINR/S1, PUSCH, RSRP Rx1−Rx0/S1
        /** Aggregation only, else null: RSRP and SINR of S2, S3, S4; Mbit/s of each DL carrier, the PCell first, -1 when it is not there. */
        short[] more;
        float[] each;
        private void carriers(Sim m,long now) {
            for(Carrier c:m.carriers)if(c.index>=2&&c.index<=4&&c.active&&(c.measuredUntil<=0||now<=c.measuredUntil)) {
                int a=validRf(c.rsrp),b=validRf(c.sinr);
                if(a==NONE&&b==NONE)continue;
                if(more==null) { more=new short[6];java.util.Arrays.fill(more,Short.MIN_VALUE); }
                if(a!=NONE)more[2*c.index-4]=(short)a;
                if(b!=NONE)more[2*c.index-3]=(short)b;
            }
            EmLteScan.Phy e=m.emPhy;
            if(e==null)return;
            int n=0;for(int i=0;i<e.cc.length;i++)if(e.cc[i]!=null&&now>=e.cc[i].at&&now-e.cc[i].at<=3000)n=i+1;
            if(n<2)return;
            each=new float[n];
            for(int i=0;i<n;i++) { EmLteScan.Cc c=e.cc[i];each[i]=c==null||now-c.at>3000?-1:(c.bps[0]+c.bps[1])/1e6f; }
        }
        /** Shares in %, NaN without data: 64QAM and 256QAM DL, 64QAM and 256QAM UL; [4] RB of the PCell. */
        final double[] load = {Double.NaN,Double.NaN,Double.NaN,Double.NaN,Double.NaN};
        /** RI 1-4 in %. */
        final double[] rank = {Double.NaN,Double.NaN,Double.NaN,Double.NaN};
        /** Shares of the last two seconds: the records of the running second may still be few. */
        private void shares(Sim m,DmfRank.Usage u,long now) {
            if(m.modulation!=null)for(int i=0;i<4;i++)
                load[i]=m.modulation.percent(-1,i>1,LteTbs.QPSK+(i%2==0?2:3),LteModulation.SECONDS-2,LteModulation.SECONDS-1);
            EmLteScan.Phy a=m.emPhy;
            if(a!=null&&a.dlRb>=0&&a.dlAt>=m.displaySince&&now>=a.dlAt&&now-a.dlAt<=3000)load[4]=a.dlRb;
            int[][] sec=u!=null&&u.total()>0||m.modulation==null?u==null?null:u.seconds:m.modulation.rankSeconds(0);
            if(sec==null)return;
            int[] sum=new int[4];int all=0;
            for(int t=sec.length-2;t<sec.length;t++)for(int i=0;i<4;i++) { sum[i]+=sec[t][i];all+=sec[t][i]; }
            if(all>0)for(int i=0;i<4;i++)rank[i]=100.0*sum[i]/all;
        }
        void expert(Sim m,long now) { expert(m,null,now); }
        void expert(Sim m,DmfRank.Usage u,long now) {
            lte=m.lte();
            if(lte)shares(m,u,now);
            if(m.gsm()) {
                GsmView g=m.gsm;
                gsm[0]=g!=null&&!Double.isNaN(g.rxlev)?g.rxlev:m.rxlev==NONE?Double.NaN:m.rxlev;
                gsm[1]=g!=null&&!Double.isNaN(g.ci)?g.ci:m.ci==NONE?Double.NaN:m.ci;
                gsm[2]=g!=null&&g.qSub>=0?g.qSub:m.rxqual==NONE?Double.NaN:m.rxqual;
                gsm[3]=g==null||g.txDbm==NONE?Double.NaN:g.txDbm;
            }
            if(m.umts()) {
                umts[0]=m.rssi==NONE?Double.NaN:m.rssi;
                EmUmtsScan.Cell c=m.umts==null?null:m.umts.cell;
                umts[1]=c!=null?c.rscp:m.rsrp==NONE?Double.NaN:m.rsrp;
                if(c!=null) {
                    int k=0;
                    for(EmUmtsScan.Near q:c.cells)if((q.psc!=c.psc||q.uarfcn!=c.uarfcn)&&k<2)umts[2+k++]=q.rscp;
                    if(c.txDbm!=NONE)umts[4]=c.txDbm;
                }
            }
            if(!lte)return;
            carriers(m,now);
            rf[0]=validRf(m.rsrp); rf[2]=validRf(m.rssi); rf[4]=validRf(m.sinr);
            if(rf[0]!=NONE&&rf[0]<=-140)rf[0]=rf[4]=NONE; // The floor of the scale: the cell was not measured.
            for(Carrier c:m.carriers)if(c.index==1&&c.active&&c.measuredUntil>0&&now<=c.measuredUntil) {
                rf[1]=validRf(c.rsrp);rf[5]=validRf(c.sinr);
                int a=rxValue(c.rxRssi,0),b=rxValue(c.rxRssi,1);
                rf[3]=a==NONE?b:b==NONE?a:Math.max(a,b);
                rf[8]=rxDifference(c.rxPower);
                break;
            }
            for(Carrier c:m.carriers)if(c.primary&&c.measuredUntil>0&&now<=c.measuredUntil)rf[7]=rxDifference(c.rxPower);
            if(m.tx!=null&&m.tx.puschAt>0&&m.tx.puschAt>=m.displaySince&&now>=m.tx.puschAt&&now-m.tx.puschAt<=3000)
                rf[6]=m.tx.pusch;
            else if(m.emPhy!=null&&m.emPhy.cc[0]!=null&&m.emPhy.cc[0].ul) {
                EmLteScan.Power q=m.emPhy.cc[0].pusch;
                if(q.at>0&&q.at>=m.displaySince&&now>=q.at&&now-q.at<=3000)rf[6]=q.dbm;
            }
        }
        private static int rxValue(String values,int rx) {
            String[] a=values==null?new String[0]:values.split(" / ");
            try { return rx<a.length?Integer.parseInt(a[rx].trim()):NONE; } catch(NumberFormatException e) { return NONE; }
        }
        private static int rxDifference(String values) {
            int a=rxValue(values,0),b=rxValue(values,1);
            return a==NONE||b==NONE?NONE:b-a;
        }
        private static int validRf(int v) { return v==-255||v==255?NONE:v; }
    }

    static final class Snap {
        final Sim[] metadata = new Sim[2];
        final Sim[] androidReference = new Sim[2];
        final NrCell[] nr = new NrCell[2];
        final NrScan.View[] nrModem = new NrScan.View[2];
        /** Levels, grants and rates of 5G from the modem; null without a modem. */
        final NrNative.View[] nrNative = new NrNative.View[2];
        final NrCheck.View[] nrCheck = new NrCheck.View[2];
        final CaCheck.View[] ca = new CaCheck.View[2];
        final MoveCheck.View[] move = new MoveCheck.View[2];
        /** What holds the SIM back: its own network and the 5G cell; the bands since the start. Only in the shown state. */
        final LinkCheck.View[] link = new LinkCheck.View[2], linkFive = new LinkCheck.View[2];
        @SuppressWarnings("unchecked")
        final List<LinkCheck.Band>[] bands = new List[2];
        @SuppressWarnings("unchecked")
        final List<Point>[] nrHistory = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
        EmLteScan.Sample unassignedEmTa;
        long nowMs;
        boolean fromModem;
        /** The modem is not connected at all: the pages show only what Android gives, without empty fields. */
        boolean androidOnly;
        int dataSlot = -1;
        final Sim[] sims = {new Sim(), new Sim()};
        List<String> events = new ArrayList<>();
        /** Names the cells of the tables by the imported sites; null when not wanted or there are none. */
        Nearby near;
        /** GPS line of the screen (Android location), or null. */
        String gps;
        ExpertLteEvents expertEvents;
        /** Temperatures of the phone, or null. */
        Heat.View heat;
        /** Cards of failures of each SIM, newest first. */
        List<List<FaultLog.Fault>> faults = java.util.Arrays.asList(java.util.Collections.emptyList(), java.util.Collections.emptyList());
        @SuppressWarnings("unchecked")
        final List<Point>[] history = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
        /** The networks under a chart of other points; null when they are in the points themselves. */
        List<Point> line;
    }

    static volatile Snap latest;
    @SuppressWarnings("unchecked")
    private static final List<Point>[] hist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    /** What of the speed went through LTE: its own MAC, or the whole less 5G where that is silent. */
    static void split(L1CellScan cells, Sim m, NrNative.View v, int slot, long nowMs) {
        double[] all = {m.dlMbps, m.ulMbps};
        for (int way = 0; way < 2; way++) {
            m.lteMbps[way] = all[way];
            if (v == null || !v.active || !v.nsa) continue;
            long own = cells.icdNative.net(slot, way, nowMs), five = way == 0 ? v.dl[1] : v.ul[1];
            if (own >= 0) m.lteMbps[way] = own / 1e6;
            else if (all[way] >= 0) m.lteMbps[way] = Math.max(0, all[way] - Math.max(0, five) / 1e6);
        }
    }
    private static long lastPointMs = -1;
    private static final NrCheck.View[] lastCheck = new NrCheck.View[2];
    private static final CaCheck.View[] lastCa = new CaCheck.View[2];
    private static final MoveCheck.View[] lastMove = new MoveCheck.View[2];

    private RadioState() {}

    static synchronized void reset() {
        latest = null;
        LinkCheck.reset();
        clearUi();
        hist[0].clear();
        hist[1].clear();
        nrModemHist[0].clear();
        lastCheck[0] = lastCheck[1] = null;
        lastCa[0] = lastCa[1] = null; lastMove[0] = lastMove[1] = null;
        nrModemHist[1].clear();
        lastPointMs = -1;
    }

    static synchronized Snap update(L1CellScan cells, AndroidGsmCell gsm, int dataSlot, long nowMs) {
        Snap s = new Snap();
        s.nowMs = nowMs;
        s.dataSlot = dataSlot;
        for (int slot = 0; slot < 2; slot++) {
            Sim m = s.sims[slot];
            m.slot = slot;
            m.data = slot == dataSlot;
            cells.icd.fill(m, slot, nowMs);
            // IP traffic is counted alike in every network: without any LTE cell it does not make the SIM an LTE one.
            boolean callHere = cells.gsmIdle.inCall() && cells.gsm.slot == slot;
            if (m.lte() && m.pcellMs == 0 && m.earfcn == NONE && m.rsrp == NONE) {
                String other = otherNetwork(callHere, cells.rat.rat(slot), cells.mipc.registeredAct(slot));
                if (other != null) {
                    m = s.sims[slot] = new Sim();
                    m.slot = slot;
                    m.data = slot == dataSlot;
                    if (!other.equals("3G")) m.tech = other;   // the 3G page is built from its own frames below
                    cells.icd.rates(m, slot, nowMs);
                }
            }
            if (m.rsrp == NONE && (m.tech == null || m.lte())) {
                // 0x415f comes about once a second while connected; the serving cell of 0x59ff/0x5bed fills the gaps.
                NeighborScan.Cell sc = cells.meas.servingCell(slot, nowMs);
                if (sc != null && sc.ms >= cells.icd.screenSince && (m.earfcn == NONE || sc.earfcn <= 0 ||
                        (sc.earfcn == m.earfcn && sc.pci == m.pci))) {
                    m.tech = "LTE";
                    if (m.earfcn == NONE && sc.earfcn > 0) { m.earfcn = sc.earfcn; m.pci = sc.pci; } // 0x59ff v95 may lack the identity
                    if (sc.rsrpQ < 0) {
                        m.rsrp = Math.round(sc.rsrpQ / 4f);
                        m.rsrq = Math.round(sc.rsrqQ / 4f);
                        m.sinr = Math.round(sc.sinrQ / 4f);
                    }
                }
            }
            pcellBw(m);
            if (m.lte()) m.levels = cells.meas.levels(slot, nowMs);
            if (m.lte()) lteExtras(m, cells, slot, nowMs);
            else if (m.gsm()) m.icdRadio = cells.icdNative.radio(slot);
            // The PCell row of a configured CA set without 0x415f: it carries the serving cell's level.
            if (m.rsrp != NONE) for (Carrier k : m.carriers)
                if (k.label.startsWith("PCell") && !k.active) { k.active = true; k.rsrp = m.rsrp; k.rsrq = m.rsrq; k.sinr = m.sinr; }
            // The LTE reports live on for seconds after the SIM has moved to 2G; one taken since the move is LTE again.
            if (m.lte() && cells.rat.rat(slot) == 0 && m.pcellMs <= cells.rat.since(slot) && cells.rat.since(slot) > 0) {
                m = s.sims[slot] = new Sim();
                m.slot = slot;
                m.data = slot == dataSlot;
                m.tech = "2G";
            }
            if (!callHere && cells.gsmIdle.active(slot, nowMs) && cells.gsmIdle.lastMs(slot) >= cells.gsm.lastMs()) cells.gsmIdle.fill(m, slot, nowMs);
            else {
                cells.gsm.fill(m, slot, nowMs);
                if ("2G".equals(m.tech) && m.ci == NONE) m.ci = cells.gsmIdle.dedicatedCi(slot, nowMs);
                // Hopping channel and no handover: the call stays on the cell it was set up on (camped before the call).
                if ("2G".equals(m.tech) && m.earfcn == NONE && cells.gsmIdle.campArfcn(slot) > 0) m.earfcn = cells.gsmIdle.campArfcn(slot);
            }
            EmGsmScan.Meas two = cells.emGsm.meas[slot];
            if (m.empty() && two != null && EmGsmScan.fresh(two.at, nowMs)) m.tech = "2G";
            m = umts(s, m, cells, slot, nowMs, callHere);
            if (m.gsm()) gsm(m, cells, slot, nowMs);
            if (m.lte()) {
                m.rxRsrq=cells.pcellRsrq(m,slot,nowMs);
                cells.icd.fillTimingAdvance(m, slot, nowMs);
                cells.icd.broadcast(m, slot, nowMs, cells.ota.broadcast[slot]);
                if (m.pcellMs > 0 && (m.eci == NONE || m.tac == NONE)) {
                    long[] own = cells.mipc.pcellIdentity(slot, m.earfcn, m.pci, nowMs);
                    if (own != null && (m.eci == NONE || m.eci == own[1]) && (m.tac == NONE || m.tac == own[0])) { m.tac = (int) own[0]; m.eci = (int) own[1]; }
                }
                EmLteScan.Serving rrc = cells.em.serving(slot, m.earfcn, m.pci, cells.icd.screenSince);
                if (rrc != null && (m.eci == NONE || m.eci == rrc.eci) && (m.tac == NONE || m.tac == rrc.tac)) {
                    m.eci = rrc.eci; m.tac = rrc.tac;
                    if (m.networkCode == null) network(m, rrc.mcc, rrc.mnc);
                    if (m.bwMHz <= 0) m.bwMHz = rrc.bwMHz;
                    if (m.ulBwMHz <= 0) m.ulBwMHz = rrc.ulBwMHz;
                }
                if (m.eci != NONE) cells.em.known(slot, m.earfcn, m.pci, m.eci);
                EmLteScan.Rac rac = cells.em.rac(slot, m.earfcn, m.pci, cells.icd.emTaEpoch(slot));
                if (rac != null && (m.eci == NONE || m.eci == rac.eci) && (m.tac == NONE || m.tac == rac.tac)) {
                    m.eci = rac.eci; m.tac = rac.tac;
                    if (m.networkCode == null) network(m, rac.mcc, rac.mnc);
                } else rac = null;
                m.servingCode = cells.mipc.servingCode(slot, m.eci, m.tac);
                if (m.servingCode == null && rac != null && rac.mcc != null && !rac.mcc.startsWith("000")) m.servingCode = rac.mcc + " " + rac.mnc;
                m.registration = cells.mipc.registrationCode(slot, m, nowMs);
                m.registrationUntil = cells.mipc.registrationUntil(slot);
            }
            if (cells.sip.codec != null && cells.sip.slot == slot) m.codec = cells.sip.codec;
        }
        cells.em.fill(s,cells.icd);
        s.events = cells.events.recent(8);
        s.expertEvents = ExpertLteEvents.capture(cells,nowMs);
        for (int slot = 0; slot < 2; slot++) { s.nrModem[slot] = cells.ota.nr.view(slot); s.nrNative[slot] = cells.icdNative.nr.view(slot, nowMs); }
        boolean second = lastPointMs < 0 || nowMs - lastPointMs >= 1000 || nowMs < lastPointMs;
        for (int slot = 0; slot < 2; slot++) {
            List<Point> h = hist[slot];
            Sim m = s.sims[slot];
            Point fresh = null;
            if (second && !m.empty()) {
                Point p = new Point();
                p.ms = nowMs;
                p.rsrp = m.rsrp;
                p.sinr = m.sinr;
                p.rxlev = m.rxlev;
                p.dl = m.dlMbps;
                p.ul = m.ulMbps;
                p.expert(m,s.expertEvents.rank(slot),nowMs);
                fresh = p;
                h.add(p);
                trim(h);
            }
            s.history[slot].addAll(h);
            List<Point> five = nrModemHist[slot];
            split(cells, m, s.nrNative[slot], slot, nowMs);
            if (s.nrNative[slot] != null && s.nrNative[slot].detail != null) Heat.radio(1, s.nrNative[slot].detail.temperature, nowMs);
            Point q = second ? Point.of(s.nrNative[slot], m, nowMs) : null;
            if (q != null) { five.add(q); trim(five); }
            s.nrHistory[slot].addAll(five);
            cells.nrCheck.idle(slot, cells.icd.idle(slot));
            if (second || lastCheck[slot] == null) lastCheck[slot] = cells.nrCheck.second(slot, m, s.nrNative[slot], s.nrModem[slot], nowMs);
            if (second || lastCa[slot] == null) lastCa[slot] = cells.caCheck.second(slot, m, s.expertEvents == null ? null : s.expertEvents.caps(slot), cells.icd.idle(slot), s.dataSlot, nowMs);
            if (second || lastMove[slot] == null) lastMove[slot] = cells.ota.move.second(slot, m, m.earfcn != NONE && m.pci != NONE ? cells.ota.cellInfo(slot, m.earfcn, m.pci) : null, cells.ota.meas[slot], cells.icd.idle(slot), nowMs);
            s.move[slot] = lastMove[slot];
            s.ca[slot] = lastCa[slot];
            s.nrCheck[slot] = lastCheck[slot]; m.five = lastCheck[slot].code; m.noFive = lastCheck[slot].cause;
            if (fresh != null) Timeline.stamp(fresh, m);
        }
        if (second) {
            lastPointMs = nowMs;
            for (int slot = 0; slot < 2; slot++) cells.linkCheck.second(slot, s.sims[slot], LinkCheck.of(s, slot), nowMs);
        }
        s.faults = cells.faults.update(s);
        cells.report.collect(s, cells.ota.flow);
        latest = s;
        return s;
    }

    /** "2G" or "3G" when the modem says the SIM is there, null when nothing contradicts LTE. */
    static String otherNetwork(boolean gsmCall, int rat, int act) {
        return gsmCall || MipcScan.gsm(act) ? "2G" : MipcScan.umts(act) ? "3G" : rat == 0 ? "2G" : null;
    }

    /** The SIM in 3G, when its engineering frames are the newest of all networks; else the same SIM as before. */
    private static Sim umts(Snap s, Sim m, L1CellScan cells, int slot, long nowMs, boolean gsmCall) {
        EmUmtsScan.Cell c = UmtsView.cell(cells, slot, nowMs);
        int act = cells.mipc.registeredAct(slot);
        if (c == null) { if (!m.empty() || !MipcScan.umts(act)) return m; }
        else if (m.lte()) {
            NeighborScan.Cell sc = cells.meas.servingCell(slot, nowMs);
            if (Math.max(m.pcellMs, sc == null ? 0 : sc.ms) >= c.at) return m;
        } else if (m.gsm()) {
            EmGsmScan.Meas two = cells.emGsm.meas[slot];
            if (gsmCall || Math.max(cells.gsmIdle.lastMs(slot), two == null ? 0 : two.at) >= c.at) return m;
        }
        m = s.sims[slot] = new Sim();
        m.slot = slot;
        m.data = slot == s.dataSlot;
        m.tech = "3G";
        cells.icd.rates(m, slot, nowMs);
        UmtsView v = m.umts = UmtsView.capture(cells, slot, nowMs);
        m.rrc = v.rrc;
        // The modem's own counters of HSPA: the general rate is silent about 3G on some recordings.
        if (v.hspa.down(nowMs)) m.dlMbps = Math.max(m.dlMbps, v.hspa.dl / 1e6);
        if (v.hspa.up(nowMs)) m.ulMbps = Math.max(m.ulMbps, v.hspa.ul / 1e6);
        if (c == null) {
            int[] at = cells.mipc.umtsServing(slot, nowMs);
            if (at != null) { m.earfcn = at[0]; m.pci = at[1]; m.band = UmtsView.band(at[0]); }
            return m;
        }
        m.earfcn = c.uarfcn; m.pci = c.psc;
        m.rsrp = (int) Math.round(c.rscp); m.rsrq = (int) Math.round(c.ecno);
        m.rssi = c.rssi; m.txDbm = c.txDbm;
        m.band = c.band != NONE ? c.band : UmtsView.band(c.uarfcn);
        if (c.cid >= 0 && c.lac != NONE) m.cell = "LAC " + c.lac + " · CID " + c.cid;
        if (c.mcc != NONE) { m.networkCode = String.format(java.util.Locale.ROOT, "%03d %02d", c.mcc, c.mnc); m.plmn = operator(c.mcc, c.mnc); }
        return m;
    }

    private static void gsm(Sim m, L1CellScan cells, int slot, long nowMs) {
        GsmView g = m.gsm = GsmView.capture(cells, m, slot, nowMs);
        if (m.earfcn == NONE && g.bcch >= 0) m.earfcn = g.bcch;
        if (m.pci == NONE && g.bsic >= 0) m.pci = g.bsic;
        if (m.rxlev == NONE && !Double.isNaN(g.rxlev)) m.rxlev = (int) Math.round(g.rxlev);
        if (m.cell == null && g.cid >= 0) m.cell = "LAC " + g.lac + " · CID " + g.cid;
        if (m.plmn == null && g.mcc >= 0) m.plmn = operator(g.mcc, g.mnc);
    }

    /** Path loss, estimated PUSCH power and DL modulation of an LTE SIM from data already decoded. */
    static void lteExtras(Sim m, L1CellScan cells, int slot, long nowMs) {
        OtaScan.CellSi si = m.earfcn != NONE && m.pci != NONE ? cells.ota.cellInfo(slot, m.earfcn, m.pci) : null;
        if (si != null && si.rsPower != Integer.MIN_VALUE && m.rsrp != NONE && m.rsrp > -140) {
            int pl = si.rsPower - m.rsrp;
            if (pl > 40 && pl < 180) m.pathLoss = pl;
        }
        if (si != null && si.ulRb > 0 && !(m.ulBwMHz > 0)) m.ulBwMHz = si.ulRb == 1 ? m.bwMHz : si.ulRb == 6 ? 1.4 : si.ulRb / 5.0;
        int ph = cells.icd.phrDb(slot, nowMs);
        m.phr = ph;
        if (ph != NONE) {
            int pcmax = si != null && si.pMax != Integer.MIN_VALUE ? Math.min(23, si.pMax) : 23;
            m.txDbm = Math.min(pcmax, pcmax - ph);   // PHR = Pcmax − P_PUSCH; negative PHR: power-limited at Pcmax
        }
        LteL1Stream.Tx tx = cells.dsp.tx[slot];
        m.displaySince=Math.max(cells.icd.screenSince,cells.icd.displayReset[slot]+1);
        if (tx != null && tx.at >= m.displaySince) m.tx = tx;
        long cell = m.lte() ? m.earfcn * 1000L + m.pci : -1;
        if (cell >= 0) {
            if (cells.modulationCell[slot] != cell) { cells.modulationCell[slot] = cell; cells.dsp.modulation[slot].clear(); }
            else m.modulation = cells.dsp.modulation[slot].shares(cells.icd.screenSince, nowMs);
        }
        if (m.lte()) {
            m.dlPrefix = cells.dsp.prefix(dlMHz("LTE", m.earfcn));
            if (m.dlPrefix == NONE) m.dlPrefix = cells.icdNative.prefix(slot, m.earfcn, m.pci);
            m.icd = cells.icdNative.view(slot);
            m.icdBearer = cells.icdNative.bearers(slot);
            m.timers = cells.icdNative.timers(slot, m.earfcn, m.pci);
            m.icdRadio = cells.icdNative.radio(slot);
            if (m.icdRadio.temperature != NONE) Heat.radio(0, m.icdRadio.temperature, m.icdRadio.temperatureAt);
            m.rohc = cells.icdNative.rohc(slot);
            m.features = cells.icdNative.features(slot, m.earfcn, m.pci, nowMs);
            m.mobility = cells.icdNative.mobility(slot);
            m.net = cells.emNet.net(slot);
        }
        IcdScan.Bsr bsr = cells.icd.bsr(slot);
        if (bsr != null && bsr.at >= m.displaySince) m.bsr = bsr;
        IcdScan.UlGrant grant = cells.icd.ulGrant(slot);
        if (grant != null && grant.at >= m.displaySince) m.ulGrant = grant;
        LteL1Stream.Carrier report = cells.dsp.lastMcs(slot, 0);
        if (report != null && report.displayMs >= m.displaySince) {
            m.mcsDl = report.displayMcs;
            m.mcsUntil = report.displayMs + 5000;
            m.mcsMissing = report.mcs<0;
            m.modDl = modulation(report.displayMcs, cells.ota.meas[slot].qam256);
        }
    }

    /** Downlink carrier frequency in MHz of an LTE EARFCN or GSM ARFCN (common bands), NaN when unknown. */
    static double dlMHz(String tech, int ch) {
        if (ch == NONE || ch < 0) return Double.NaN;
        if ("2G".equals(tech)) {
            if (ch <= 124) return 935 + 0.2 * ch;
            if (ch >= 975 && ch <= 1023) return 935 + 0.2 * (ch - 1024);
            if (ch >= 512 && ch <= 885) return 1805.2 + 0.2 * (ch - 512);
            return Double.NaN;
        }
        if ("3G".equals(tech)) return ExpertUmts.dl(ch);
        if (!"LTE".equals(tech)) return Double.NaN;
        double[] b = lteBand(ch);
        return b == null ? Double.NaN : b[3] + 0.1 * (ch - b[1]);
    }

    // TS 36.101 table 5.7.3-1: band, DL range, DL low, paired UL low (0 TDD, -1 SDL).
    private static final double[][] BANDS = {
        {1,0,599,2110,1920}, {3,1200,1949,1805,1710}, {7,2750,3449,2620,2500},
        {8,3450,3799,925,880}, {20,6150,6449,791,832}, {28,9210,9659,758,703},
        {31,9870,9919,462.5,452.5}, {32,9920,10359,1452,-1}, {38,37750,38249,2570,0},
        {40,38650,39649,2300,0}, {41,39650,41589,2496,0}, {42,41590,43589,3400,0}
    };

    static double[] lteBand(int ch) {
        for (double[] b : BANDS) if (ch >= b[1] && ch <= b[2]) return b;
        return null;
    }

    static int expectedUl(int dl) {
        double[] band = lteBand(dl);
        if (band == null || band[4] < 0) return NONE;
        return band[4] == 0 ? dl : dl + 18000;
    }

    static String frequencies(int ch) { return frequencies(ch, false); }

    static String frequencies(int ch, boolean modem) {
        double[] b = lteBand(ch);
        if (b == null) return null;
        double offset = (ch - b[1]) * 0.1;
        String dl = String.format(java.util.Locale.ROOT, "DL %.1f МГц", b[3] + offset);
        if (b[4] < 0) return dl + " · SDL";
        if (b[4] == 0) return dl + String.format(java.util.Locale.ROOT,
                " · UL %.1f МГц (TDD · %s)", b[3] + offset, modem ? "модем" : "расчёт");
        return dl + String.format(java.util.Locale.ROOT, " · UL %.1f МГц (%s)", b[4] + offset, modem ? "модем" : "расчёт FDD");
    }

    static void network(Sim m, String mcc, String mnc) {
        if (mcc == null || mnc == null || !mcc.matches("[0-9]{3}") || "000".equals(mcc)
                || !mnc.matches("[0-9]{2,3}")) return;
        m.networkCode = mcc + " " + mnc;
        if ("250".equals(mcc) && mnc.length() == 2) {
            String name = operator(250, Integer.parseInt(mnc));
            if (!name.startsWith("250-")) m.plmn = name;
        }
    }

    static String progress(long bytes, long fields) {
        return "Получено байт: " + bytes + (fields > 0 ? " · полей DMF: " + fields : "");
    }

    /** DL modulation of an MCS index (3GPP TS 36.213 tables 7.1.7.1-1 and -1A for 256QAM). */
    static String modulation(int mcs, Boolean qam256) {
        if (qam256 == null || mcs < 0 || mcs >= 29) return null;   // retransmission indices carry no modulation
        if (qam256) return mcs <= 4 ? "QPSK" : mcs <= 10 ? "16QAM" : mcs <= 19 ? "64QAM" : mcs <= 27 ? "256QAM" : null;
        return mcs <= 9 ? "QPSK" : mcs <= 16 ? "16QAM" : "64QAM";
    }

    /** The PCell row takes the cell's bandwidth when its own is unknown, so the CA total can be shown. */
    private static void pcellBw(Sim r) {
        if (!(r.bwMHz > 0)) return;
        for (Carrier k : r.carriers) if (k.label.startsWith("PCell") && !(k.bwMHz > 0)) k.bwMHz = r.bwMHz;
    }

    @SuppressWarnings("unchecked")
    private static final List<Point>[] uiHist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    private static long uiLastMs = -1;

    static final long STREAM_TIMEOUT = 10000;
    private static boolean wasModem;
    private static void clearUi() {
        uiLastMs = -1;
        for (List<Point> points : uiHist) points.clear();
    }

    /** A SIM in 3G whose cell frames do not come: the cell and its level are those of Android, and the page says so. */
    private static void phoneUmts(Sim r, Sim seen, List<Point> history, long nowMs) {
        if (!r.umts() || !seen.umts() || r.rsrp != NONE && !r.phoneLevel || r.umts != null && r.umts.cell != null) return;
        if (r.earfcn == NONE && r.pci == NONE) { r.earfcn = seen.earfcn; r.pci = seen.pci; r.band = UmtsView.band(seen.earfcn); }
        if (seen.rsrp == NONE || r.earfcn != seen.earfcn || r.pci != seen.pci) return;
        r.rsrp = seen.rsrp; r.rsrq = seen.rsrq; r.phoneLevel = true;
        if (history.isEmpty()) return;
        Point p = history.get(history.size() - 1);
        if (p.ms <= nowMs && nowMs - p.ms <= 2000 && Double.isNaN(p.umts[1])) p.umts[1] = seen.rsrp;
    }

    // A live stream selects the source for both slots, including missing values.
    static synchronized Snap merge(Snap modem, Sim[] android, int androidData, long nowMs) {
        Snap s = new Snap();
        s.nowMs = nowMs;
        s.fromModem = modem != null && modem.nowMs > 0 && nowMs >= modem.nowMs
                && nowMs - modem.nowMs <= STREAM_TIMEOUT;
        if (wasModem != s.fromModem) clearUi();
        wasModem = s.fromModem;
        s.dataSlot = androidData >= 0 ? androidData : s.fromModem ? modem.dataSlot : -1;
        if (s.fromModem) { s.events = modem.events; s.unassignedEmTa = modem.unassignedEmTa; s.expertEvents = modem.expertEvents; s.faults = modem.faults; }
        for (int slot = 0; slot < 2; slot++) {
            Sim r = s.fromModem ? modem.sims[slot] : android == null ? null : android[slot];
            // The modem frames of a 5G cell are not decoded: a SIM in SA without a measured LTE cell is shown from Android.
            if (s.fromModem && android != null && android[slot] != null && android[slot].nr() && (r.empty() || r.lte() && r.rsrp == NONE)) r = android[slot];
            Sim seen = android == null ? null : android[slot];
            if (seen != null) NrCheck.icon(slot, seen.icon);
            if (s.fromModem) { s.ca[slot] = modem.ca[slot]; s.move[slot] = modem.move[slot]; }
            s.nrCheck[slot] = s.fromModem ? modem.nrCheck[slot] : NrCheck.phone(seen);
            if (s.fromModem) { s.nrModem[slot] = modem.nrModem[slot]; s.nrNative[slot] = modem.nrNative[slot]; }
            NrCell phone = android == null || android[slot] == null ? null : android[slot].nr;
            NrNative.View five = s.nrNative[slot];
            if (five != null && five.known && (five.active || phone == null || !phone.sa)) {
                s.nr[slot] = NrCell.of(five, phone);
                for (Point p : modem.nrHistory[slot]) if (p.ms <= nowMs) s.nrHistory[slot].add(p);
            } else nr(s, slot, phone);
            if (r == null) r = new Sim();
            r.android = !s.fromModem;
            r.slot = slot;
            if (s.fromModem && seen != null) phoneUmts(r, seen, modem.history[slot], nowMs);
            // Who the cell is, when the modem did not say it: Android, of the same channel and code only.
            if (s.fromModem && r.umts() && seen != null && seen.umts() && r.pci != NONE && r.earfcn == seen.earfcn && r.pci == seen.pci) {
                if (r.cell == null) r.cell = seen.cell;
                if (r.networkCode == null) r.networkCode = seen.networkCode;
                if (r.plmn == null) r.plmn = seen.plmn;
            }
            r.five = s.nrCheck[slot] == null ? NrCheck.UNKNOWN : s.nrCheck[slot].code;
            r.noFive = s.nrCheck[slot] == null ? NrCheck.UNKNOWN : s.nrCheck[slot].cause;
            r.data = slot == s.dataSlot;
            s.sims[slot] = r;
            if (android != null) s.androidReference[slot] = android[slot];
            if (s.fromModem && android != null && r.lte() && r.pcellMs > 0 && nowMs - r.pcellMs <= 10000 && nowMs - r.identitySince >= 0) {
                Sim a = android[slot], other = android[1-slot];
                if (a != null && a.slot == slot && a.lte() && a.networkCode != null && a.eci > 0 && a.tac > 0
                        && a.pcellMs > r.identitySince && a.pcellMs > 0 && nowMs - a.pcellMs <= 10000 && a.pcellMs <= nowMs && a.earfcn == r.earfcn && a.pci == r.pci
                        && (r.eci == NONE || r.eci == a.eci) && (r.tac == NONE || r.tac == a.tac)
                        && (r.networkCode == null || r.networkCode.equals(a.networkCode))
                        && (r.registration == null || r.registration.equals(a.networkCode))
                        && (other == null || !other.lte() || other.earfcn != r.earfcn || other.pci != r.pci))
                    s.metadata[slot] = a;
            }
        }
        // The reader keeps the points of the modem also while the screen is closed or another app is open.
        if (s.fromModem) for (int slot = 0; slot < 2; slot++) for (Point p : modem.history[slot]) if (p.ms <= nowMs) s.history[slot].add(p);
        LinkCheck.collect(s);
        if (s.fromModem) return s;
        boolean second = uiLastMs < 0 || nowMs - uiLastMs >= 900 || nowMs < uiLastMs;
        for (int slot = 0; slot < 2; slot++) {
            List<Point> h = uiHist[slot];
            Sim m = s.sims[slot];
            if (second && !m.empty()) {
                Point p = new Point();
                p.ms = nowMs;
                p.rsrp = m.rsrp;
                p.sinr = m.sinr;
                p.rxlev = m.rxlev;
                p.dl = m.dlMbps;
                p.ul = m.ulMbps;
                p.expert(m,nowMs);
                Timeline.stamp(p, m);
                h.add(p);
                trim(h);
            }
            s.history[slot].addAll(h);
        }
        if (second) uiLastMs = nowMs;
        return s;
    }

    @SuppressWarnings("unchecked")
    private static final List<Point>[] nrHist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};
    private static final int NR_GAP_MS = 900;
    @SuppressWarnings("unchecked")
    private static final List<Point>[] nrModemHist = new List[]{new ArrayList<Point>(), new ArrayList<Point>()};

    /** The 5G levels come from Android whatever the source of the other pages is, so their chart is kept apart. */
    private static void nr(Snap s, int slot, NrCell c) {
        s.nr[slot] = c;
        List<Point> h = nrHist[slot];
        if (!h.isEmpty() && s.nowMs < h.get(h.size() - 1).ms) h.clear();
        if (c != null && c.known() && (h.isEmpty() || s.nowMs - h.get(h.size() - 1).ms >= NR_GAP_MS)) {
            Point p = new Point();
            p.ms = s.nowMs;
            for (int i = 0; i < 3; i++) if (c.ss[i] != NONE) p.nr[i] = c.ss[i];
            h.add(p);
            trim(h);
        }
        s.nrHistory[slot].addAll(h);
    }

    static String mhz(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    /** Russian operator names for the PLMNs seen in the recordings; others stay as MCC-MNC. */
    static String operator(int mcc, int mnc) {
        if (mcc == 250) switch (mnc) {
            case 1: return "МТС";
            case 2: return "МегаФон";
            case 11: return "Yota";
            case 20: return "Т2";
            case 99: return "Билайн";
            default: break;
        }
        return mcc + "-" + (mnc < 10 ? "0" : "") + mnc;
    }
}
