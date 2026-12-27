package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

/** P34 EM MAC and PHY status. The common EM module 101 is not a SIM identifier; the source module at offset 8 is. */
final class EmLteScan {
    static final int SIZE=3764, ID=16715, MODULE=101, PAYLOAD=3712;
    static final int PHY_SIZE=2128, PHY_ID=16735;
    static final int CELL_SIZE=136, CELL_ID=16680;
    static final int RAC_SIZE=100, RAC_ID=16794;
    private final byte[] frame=new byte[SIZE];
    private int pos, length;
    private final Phy[] phy=new Phy[2];
    private final Sample[] assigned=new Sample[2];
    private final long[] assignedEpoch=new long[2], stoppedEpoch={-1,-1};
    private Sample unassigned;
    private final StringBuilder pending=new StringBuilder();

    static final class Sample {
        final long at;
        final int ta, earfcn, pci;
        Sample(long at,int ta,int earfcn,int pci) {
            this.at=at; this.ta=ta; this.earfcn=earfcn; this.pci=pci;
        }
    }

    static final class Phy {
        final int earfcn,pci,dlRb,ulRb,pmi0;
        final long epoch,dlAt,ulAt,pmiAt;
        Phy(int earfcn,int pci,long epoch,int dlRb,int ulRb,int pmi0,long dlAt,long ulAt,long pmiAt) {
            this.earfcn=earfcn;this.pci=pci;this.epoch=epoch;
            this.dlRb=dlRb;this.ulRb=ulRb;this.pmi0=pmi0;
            this.dlAt=dlAt;this.ulAt=ulAt;this.pmiAt=pmiAt;
        }
        /** Last DL block per codeword and the UL of the same report as dlRb / ulRb; NONE when not reported. */
        int mod0=RadioState.NONE,mod1=RadioState.NONE;
        int ulMcs=RadioState.NONE,ulMod=RadioState.NONE,ulBlocks=RadioState.NONE,ulRetx=RadioState.NONE;
        int ports=RadioState.NONE;
        /** What each carrier of the aggregation gave in this measurement; empty without one. */
        java.util.List<CaShare.Part> share=java.util.Collections.emptyList();
        long portsAt;
        /** Every configured carrier of the last report by modem index; null where the report has none. */
        final Cc[] cc=new Cc[CARRIERS];
        /** The frame itself named the SIM, so the other SIM on the same cell does not make it ambiguous. */
        boolean named;
        long at;
    }

    /**
     * One carrier of 16735. Layout (steps 32, 192 and 244 bytes) was checked on 75 two-carrier frames of a P34:
     * all 132 non-zero codeword rates equal lte_pdsch_stats of the same cellIndex and codeword to the bit, and all
     * 82 uplink rates equal lte_ul_stats. The frame names EARFCN and PCI, so it also names the frequency of cellIndex.
     */
    static final class Cc {
        int index,earfcn,pci,ulEarfcn=RadioState.NONE,ports=RadioState.NONE;
        double bwMHz,ulBwMHz;
        long at,dlAt,ulAt,rsrqAt;
        boolean ul;
        int tm=RadioState.NONE,cqi0=RadioState.NONE,cqi1=RadioState.NONE,ri=RadioState.NONE;
        /** Rates of this report, zero included; the values below them are of the last report with blocks. */
        final long[] bps=new long[2];
        long ulBps;
        final int[] mcs={RadioState.NONE,RadioState.NONE},mod={RadioState.NONE,RadioState.NONE},cwBler=new int[2];
        int dlRb=RadioState.NONE,bler=RadioState.NONE,blocks,dlBlocks;
        int ulMcs=RadioState.NONE,ulMod=RadioState.NONE,ulRb=RadioState.NONE,ulBlocks=RadioState.NONE,ulRetx=RadioState.NONE;
        /**
         * PUSCH frequency hopping, 0 off, 1 on: hop_en at 1236 in the modem's own md1_mdmlayout. It was 0 in 627 of 627
         * blocks with traffic of eight captures, and NSG shows Off. "On" was never captured.
         */
        int ulHop=RadioState.NONE;
        /**
         * Percent of downlink grants that carried two codewords: dl_sm_ratio, equal to (blocks - grants) / grants of the
         * same report. Unlike the RI reports this is what the base station really sent.
         */
        int twoCw=RadioState.NONE;
        /** PDCCH aggregation: DCIs found on 1, 2, 4 and 8 CCEs (pdcch_agg_lv); null when there were none. */
        int[] cce;
        long cceAt;
        /** dB; the modem's own, once it knows the reference signal power of the cell. */
        int pathLoss=RadioState.NONE;
        long pathLossAt;
        final int[] rsrq={RadioState.NONE,RadioState.NONE};
        /** Transmit power, dBm, of the last report that had this channel; PUCCH and headroom exist on the PCell only. */
        final Power pusch=new Power(),pucch=new Power(),srs=new Power(),phr=new Power();

        /** Two antenna ports carry one layer per codeword (TS 36.211 6.3.3); with four ports it would be a guess. */
        int rank() { return ports!=1&&ports!=2||dlBlocks<=0?RadioState.NONE:ports==2&&mcs[1]!=RadioState.NONE?2:1; }
    }
    static final int CARRIERS=5, UL_CARRIERS=2;

    /**
     * Four i16 at the head of an uplink block: PRACH, PUCCH, PUSCH, SRS in dBm, -50 when the channel was silent.
     * On two captures PUSCH equals DSP 0x16cd within 1 dB in 272 of 272 pairs and PUCCH in 257 of 274; PRACH is there
     * after every RRC Connection Request; SRS only while RRC has SRS configured. At +10 is the headroom of the PHR.
     */
    static final class Power {
        int dbm=RadioState.NONE;
        long at;
        void set(int v,long now) { dbm=v;at=now; }
        void set(Power old) { dbm=old.dbm;at=old.at; }
    }
    private static boolean sent(int dbm) { return dbm>-50&&dbm<=33; }
    /** 1192 is the uplink transmission mode, 1 or 2; an empty block has 0 there and must not read as 0 dBm. */
    private boolean powers(int u) { int tm=u16(1192+u);return tm==1||tm==2; }

    /** Last random access of the SIM and the cell it was on. */
    static final class Prach { int dbm,earfcn,pci;long at; }
    private final Prach[] prach=new Prach[2];
    /** On the cell this SIM is on by its last report, or null. */
    Prach prach(int slot,long since) {
        Prach p=prach[slot];
        return p==null||p.at<since||seenCell[slot]!=p.earfcn*1000L+p.pci?null:p;
    }

    /** Source module of 16735 at offset 8: 774 = SIM1, 775 = SIM2 in all 335 frames of four P34 captures. */
    private static final int EL1_SIM1=774;
    /** The same of 16715: 713 = SIM1, 714 = SIM2; 1111 of 1111 frames agree with the PHY frame of that cell. */
    private static final int MAC_SIM1=713;

    /**
     * Last random access of a SIM, from 3328..3460 of 16715. The modem gives the access delay itself: in 80 of 80
     * finished accesses of six captures it is 2-4 ms more than the stamp of Msg4, or of the RAR without contention.
     */
    static final class Access {
        /** preamble: ra-PreambleIndex of the last Msg1; in 11 of 11 handovers it is the one the network assigned. */
        int earfcn,pci,reason,delay,cRnti,preamble=RadioState.NONE,raRnti=RadioState.NONE;
        boolean contention;
        /** ms from the start: first and last Msg1, RAR, Msg4 (NONE without contention). */
        int first,last,rar,msg4=RadioState.NONE;
        long at;
    }
    private final Access[] access=new Access[2];
    private final long[] accessStart={-1,-1};
    /** ra_rnti is there only while the access runs, zero in the final report: kept with the start stamp it belongs to. */
    private final int[] rntiStart=new int[2], raRnti=new int[2];
    /** Causes as in the frame; 6 was seen three times and stays unnamed. */
    static String accessReason(int code) { return code==0?"Connection Request":code==1?"RLF":code==2?"UL Data":code==5?"Handover":null; }

    private void access(int slot,int earfcn,int pci,long now,IcdScan icd) {
        int start=u32(3356),kind=frame[3328]&255,delay=u32(3364);
        if(start!=0&&u32(3416)>=1&&u32(3416)<=10) { rntiStart[slot]=start;raRnti[slot]=u32(3416); }
        // Without a stamp, unfinished, failed, or already taken.
        if(start==0||kind>1||(frame[3329]&255)!=0)return;
        int first=u32(3372)-start,last=u32(3388)-start,rar=u32(3396)-start,msg4=u32(3404)-start,end=kind==1?msg4:rar;
        // A stamp of a stage not reached yet is still that of the access before.
        if(first<0||last<first||rar<last||end<rar||delay<end||delay>end+10||delay>60000)return;
        boolean known=accessStart[slot]>=0;
        if(accessStart[slot]==(start&0xffffffffL))return;
        accessStart[slot]=start&0xffffffffL;
        Access a=new Access();
        a.earfcn=earfcn;a.pci=pci;a.reason=frame[3413]&255;a.delay=delay;a.contention=kind==1;
        a.first=first;a.last=last;a.rar=rar;if(kind==1)a.msg4=msg4;
        a.cRnti=u16(3420);a.at=now;
        if((u32(3352)&~63)==0)a.preamble=u32(3352);
        if(rntiStart[slot]==start&&raRnti[slot]!=0)a.raRnti=raRnti[slot];
        access[slot]=a;
        // The first frame of a recording tells of an access from before it.
        if(known) { icd.emAccess(slot,a.reason,now);icd.events.lte.access(now,slot,a); }
        pending.append("{\"source\":\"%SRC%.lte_em_rach\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci).append(",\"accessDelayMs\":").append(delay)
            .append(",\"contentionBased\":").append(a.contention).append(",\"reasonCode\":").append(a.reason)
            .append(",\"beforeRecording\":").append(!known)
            .append(",\"msg1Ms\":").append(first).append(",\"msg1LastMs\":").append(last).append(",\"rarMs\":").append(rar);
        field("msg4Ms",a.msg4);field("preambleIndex",a.preamble);field("raRnti",a.raRnti);
        pending.append("}\n");
    }
    /** On this cell, or null: C-RNTI and the rest belong to one cell. */
    Access access(int slot,long since) {
        Access a=access[slot];
        return a==null||a.at<since||seenCell[slot]>=0&&seenCell[slot]!=a.earfcn*1000L+a.pci?null:a;
    }
    private final long[] seenCell={-1,-1}, seenAt=new long[2];

    /**
     * The MAC frame does not name its SIM. Besides the evidence from both PCells, accept a cell that one SIM's own
     * PHY frames show now while neither the PHY frames nor the last PCell of the other SIM are on it.
     */
    private int macSlot(int earfcn,int pci,long now,IcdScan icd) {
        int slot=icd.emTaSlot(earfcn,pci,now);
        if(slot>=0)return slot;
        long cell=earfcn*1000L+pci;
        for(int i=0;i<2;i++) {
            int o=1-i;
            if(seenCell[i]==cell && now>=seenAt[i] && now-seenAt[i]<=4000 && seenAt[i]>=icd.emTaEpoch(i)
                    && icd.emPcellNow(i,earfcn,pci,now) && seenCell[o]!=cell && !icd.emPcellIs(o,earfcn,pci)) return i;
        }
        return -1;
    }

    /** Voice bearer of a VoLTE call, from the same frame. */
    final LteVoice voice=new LteVoice();

    void breakFrame() { pos=0; }

    /** Independent reader; an EM frame never changes where legacy ICD searches for its next record. */
    void accept(int c,long now,IcdScan icd) {
        if(pos==0 && c!=0x13)return;
        if(pos==1) {
            if(c==(SIZE&255))length=SIZE;
            else if(c==(PHY_SIZE&255))length=PHY_SIZE;
            else if(c==CELL_SIZE)length=CELL_SIZE;
            else if(c==RAC_SIZE)length=RAC_SIZE;
            else { frame[pos++]=(byte)c;resync(now,icd);return; }
        }
        if((pos==2 && c!=(length>>8)) || (pos==3 && c!=0)) { frame[pos++]=(byte)c;resync(now,icd);return; }
        frame[pos++]=(byte)c;
        boolean isPhy=length==PHY_SIZE,isCell=length==CELL_SIZE,isRac=length==RAC_SIZE;
        if(pos==32 && (u32(16)!=MODULE || u32(20)!=(isPhy?PHY_ID:isCell?CELL_ID:isRac?RAC_ID:ID)
                || u32(24)!=length-52 || u32(28)!=0)) { resync(now,icd);return; }
        if(pos==60 && u32(56)!=(isPhy?249:isCell?334:isRac?251:245)) { resync(now,icd);return; }
        if(pos!=length)return;
        pos=0;
        if(isPhy) { acceptPhy(now,icd);return; }
        if(isCell) { acceptCell(now);return; }
        if(isRac) { acceptRac(now);return; }
        int running=frame[3272]&255, ta=u32(3276), earfcn=u16(3292), pci=u32(3296);
        if(earfcn==0xffff || pci<0 || pci>503 || running>1) return;
        int macSim=u32(8)-MAC_SIM1;
        if(macSim!=0&&macSim!=1)macSim=-1;
        if(macSim>=0) { access(macSim,earfcn,pci,now,icd);mac(macSim,earfcn,pci,now,icd.events.lte);voice.accept(macSim,frame,earfcn,pci,now); }
        if(running==0) {
            for(int i=0;i<2;i++) if((macSim<0||macSim==i)&&sameCell(assigned[i],earfcn,pci)) {
                stoppedEpoch[i]=assignedEpoch[i];
                assigned[i]=null;
            }
            if(sameCell(unassigned,earfcn,pci)) unassigned=null;
            return;
        }
        if(ta<0 || ta>1282) return;
        Sample sample=new Sample(now,ta,earfcn,pci);
        int slot=macSim>=0?macSim:macSlot(earfcn,pci,now,icd);
        if(slot>=0) {
            assigned[slot]=sample;
            assignedEpoch[slot]=icd.emTaEpoch(slot);
            if(sameCell(unassigned,earfcn,pci)) unassigned=null;
        } else unassigned=sample;
        pending.append("{\"source\":\"%SRC%.lte_em_mac_ta\",\"elapsedMs\":").append(now)
            .append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci)
            .append(",\"ta\":").append(ta);
        if(slot>=0) pending.append(",\"sim\":").append(slot+1);
        pending.append("}\n");
    }

    /** The true head may begin inside a false one: the bytes after it are read again. */
    private void resync(long now,IcdScan icd) {
        byte[] rest=java.util.Arrays.copyOfRange(frame,1,pos);
        pos=0;
        for(byte b:rest)accept(b&255,now,icd);
    }

    /** Serving cell by RRC, EM_ERRC_SERVING_INFO_IND 16680: sent when a cell is entered, not periodically. */
    static final class Serving {
        int earfcn,pci,eci,tac;
        /** Null when the cell lists several networks: which of them serves this SIM is not in the frame. */
        String mcc,mnc;
        double bwMHz,ulBwMHz;
        long at;
    }
    private final Serving[] serving=new Serving[2];
    /** Source module of 16680: 722 = SIM1, 723 = SIM2 (listed in SIM2_INFO of the modem's layout). */
    private static final int RRC_SIM1=722;
    /** Of this very cell, or null. */
    Serving serving(int slot,int earfcn,int pci,long since) {
        Serving v=serving[slot];
        return v==null||v.at<since||v.earfcn!=earfcn||v.pci!=pci?null:v;
    }
    private void acceptCell(long now) {
        int slot=u32(8)-RRC_SIM1;
        if(slot!=0&&slot!=1)return;
        serving[slot]=null;
        int eci=u32(76),tac=u16(80),earfcn=u32(64),pci=u16(72);
        if(frame[60]!=1||earfcn<0||earfcn>=65535||pci>503||eci<=0||eci>=0x10000000||tac<=0||tac>=0xffff)return;
        Serving v=new Serving();
        v.earfcn=earfcn;v.pci=pci;v.eci=eci;v.tac=tac;v.at=now;
        v.bwMHz=width(u16(82));v.ulBwMHz=width(u16(84));
        if(frame[96]==1) {
            v.mcc=digits(97,3);
            v.mnc=digits(100,frame[102]==15?2:3);
        }
        serving[slot]=v;
        pending.append("{\"source\":\"%SRC%.lte_em_serving\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"earfcn\":").append(earfcn).append(",\"pci\":").append(pci).append(",\"eci\":").append(eci)
            .append(",\"tac\":").append(tac).append("}\n");
    }
    /** Registration, EM_RAC_INFO_IND 16794: often, also in idle, but without EARFCN and PCI. */
    static final class Rac { int eci,tac;String mcc,mnc;long at; }
    private final Rac[] rac=new Rac[2];
    private final long[] knownCell={-1,-1};
    private final int[] knownEci=new int[2];
    /** Right after a cell change the modem still repeats the cell before: 10 of 250 field frames, all within 44 ms. */
    static final long RAC_LAG=1000;
    /** The identity of a cell named by a source that carries its EARFCN and PCI. */
    void known(int slot,int earfcn,int pci,int eci) { knownCell[slot]=earfcn*1000L+pci;knownEci[slot]=eci; }
    /** Of the PCell that has been the same since the given moment, or null. */
    Rac rac(int slot,int earfcn,int pci,long since) {
        Rac v=rac[slot];
        return v==null||earfcn<0||pci<0||v.at<since+RAC_LAG
            ||v.eci==knownEci[slot]&&knownCell[slot]!=earfcn*1000L+pci?null:v;
    }
    private void acceptRac(long now) {
        int slot=u32(8)-243;
        if(slot!=0&&slot!=1)return;
        rac[slot]=null;
        int eci=u32(84),tac=(frame[80]&255)<<8|frame[81]&255; // big endian, unlike 16680
        if(frame[92]!=4||u32(88)!=0||eci<=0||eci>=0x10000000||tac<=0||tac>=0xffff)return;
        Rac v=new Rac();
        v.eci=eci;v.tac=tac;v.at=now;
        int[] d=new int[6];
        for(int i=0;i<6;i++)d[i]=frame[71+i]&255;
        if(d[1]<10&&d[0]<10&&d[3]<10&&d[5]<10&&d[4]<10&&(d[2]<10||d[2]==15)) {
            v.mcc=""+d[1]+d[0]+d[3];v.mnc=""+d[5]+d[4]+(d[2]==15?"":d[2]);
        }
        rac[slot]=v;
        pending.append("{\"source\":\"%SRC%.lte_em_registration\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"eci\":").append(eci).append(",\"tac\":").append(tac).append("}\n");
    }
    private String digits(int at,int n) {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<n;i++) { int v=frame[at+i]&255;if(v>9)return null;b.append(v); }
        return b.toString();
    }

    /**
     * Counters and stamps of 16715 that tell something only by their change; a new object with every frame.
     * phich: NACK and ACK of the PCell, then of the uplink SCell, over the last 5 s on this cell;
     * sr: scheduling requests raised, sent on PUCCH, answered and given up, over the same time.
     */
    static final class Mac {
        int earfcn,pci;
        final int[] phich=new int[4],sr=new int[4];
        long phichAt;
        /** Period of the SR resource, ms; 0 without one. Requests given up since the start. */
        int srPeriod,srFailed;
        /** Handover command to its random access done, by the modem's clock. */
        int handover=RadioState.NONE;
        long handoverAt;
        /** SCell: configured to first activated; how long it last stayed active; activations since the start. */
        int scellDelay=RadioState.NONE,scellActive=RadioState.NONE,scellCount;
        /** Random accesses since the start: begun, successful, preambles sent, answers got. */
        int[] accesses;
        /** Time in the uplink buffer, mean and greatest, ms. */
        int wait=RadioState.NONE,waitMax;long waitAt;
        long scellDelayAt,scellActiveAt;
        /** Uplink packets the phone threw away since the start, unsent within the PDCP discard timer; the timer of the last ones, ms, 0 when none had it. */
        int thrown,thrownTimer;
        /** The bearers have a discard timer now. */
        boolean timed;
        /** Blocks the MAC received since the start and those with a wrong CRC: PCell, then SCells. */
        int[] blocks=new int[4];
    }
    private final int[][] thrownWas=new int[2][],blocksWas=new int[2][];
    /** The counters go on through a handover and begin with nought in a new connection. */
    private void thrown(int slot,Mac a,Mac old,long now,LteEvents list) {
        if(old!=null) { a.thrown=old.thrown;a.thrownTimer=old.thrownTimer;a.blocks=old.blocks.clone(); }
        int[] was=thrownWas[slot];boolean first=was==null;
        if(first)was=thrownWas[slot]=new int[10];
        int more=0;
        for(int i=0;i<10;i++) {
            int timer=u32(1840+4*i),n=u32(1740+4*i);
            // Without a timer the place holds a leftover. The same number stands in the counters of the bearer.
            if(timer<=0||timer>65535||n<0||n!=u32(1920+68*i))continue;
            if(timer<65535)a.timed=true;
            int add=n>=was[i]?n-was[i]:n;
            was[i]=n;
            if(first||add<=0||add>100000)continue;
            more+=add;a.thrownTimer=timer;
        }
        a.thrown+=more;
        if(more>0)event(slot,now,"pdcpThrown",more);
        if(more>=THROWN_EVENT)list.add(now,slot,"LTE_PDCP_UL_Discard",more+" пакетов, таймер "+(a.thrownTimer==65535?"∞":a.thrownTimer+" мс"));
        int[] c={u32(3620),u32(3640),u32(3624)+u32(3628)+u32(3632)+u32(3636),u32(3644)+u32(3648)+u32(3652)+u32(3656)},w=blocksWas[slot];
        blocksWas[slot]=c;
        if(w==null)return;
        for(int k=0;k<4;k+=2) {
            int all=c[k]-w[k],bad=c[k+1]-w[k+1];
            if(all>=0&&all<1<<20&&bad>=0&&bad<=all) { a.blocks[k]+=all;a.blocks[k+1]+=bad; }
        }
    }
    private static final int THROWN_EVENT=10;
    private final int[][] accessBase=new int[2][];
    private final Mac[] mac=new Mac[2];
    private final java.util.List<java.util.ArrayDeque<int[]>> phich=java.util.Arrays.asList(new java.util.ArrayDeque<>(),new java.util.ArrayDeque<>());
    private final long[] hoStart={-1,-1}, scellSum={-1,-1}, scellOn={-1,-1};
    private final int[] scellCnt=new int[2];
    Mac mac(int slot) { return mac[slot]; }

    private void mac(int slot,int earfcn,int pci,long now,LteEvents list) {
        Mac a=new Mac(),old=mac[slot];
        a.earfcn=earfcn;a.pci=pci;
        boolean known=old!=null;
        if(known) {
            a.handover=old.handover;a.handoverAt=old.handoverAt;a.scellDelay=old.scellDelay;a.scellDelayAt=old.scellDelayAt;
            a.scellActive=old.scellActive;a.scellActiveAt=old.scellActiveAt;a.scellCount=old.scellCount;a.srFailed=old.srFailed;
            a.wait=old.wait;a.waitMax=old.waitMax;a.waitAt=old.waitAt;
        }
        java.util.ArrayDeque<int[]> q=phich.get(slot);
        int[] c={u32(3508),u32(3512),u32(3548),u32(3552),u32(3572),u32(3576),u32(3580),u32(3584),(int)now},last=q.peekLast();
        if(!known||old.earfcn!=earfcn||old.pci!=pci||last==null||now-last[8]>5000)q.clear();
        else for(int k=0;k<8;k++)if(c[k]-last[k]<0) { q.clear();break; }
        q.add(c);
        while(q.size()>2&&now-q.peekFirst()[8]>5000)q.removeFirst();
        int[] first=q.peekFirst();
        for(int k=0;k<4;k++) { a.phich[k]=c[k]-first[k];a.sr[k]=c[k+4]-first[k+4]; }
        int[] ra={u32(3300),u32(3324),u32(3304),u32(3308)},base=accessBase[slot];
        if(base==null||ra[0]<base[0]||ra[1]<base[1]||ra[2]<base[2]||ra[3]<base[3])base=accessBase[slot]=ra;
        a.accesses=new int[4];
        for(int k=0;k<4;k++)a.accesses[k]=ra[k]-base[k];
        int mean=u32(3240),max=u32(3244);
        if(u32(3252)>0&&mean>=0&&max>=mean&&max<=60000) { a.wait=mean;a.waitMax=max;a.waitAt=now; }
        a.srPeriod=frame[3263]&255;
        if(last!=null&&c[7]-last[7]>0&&c[7]-last[7]<1000)a.srFailed+=c[7]-last[7];
        if(q.size()>1)a.phichAt=now;

        // The end stamp is still that of the handover before while a new one runs.
        long start=u32(3596)&0xffffffffL,ms=(u32(3604)&0xffffffffL)-start;
        if(ms>=0) {
            boolean fresh=known&&hoStart[slot]!=start&&start!=0&&ms<=10000;
            hoStart[slot]=start;
            if(fresh) { a.handover=(int)ms;a.handoverAt=now;event(slot,now,"handoverMs",(int)ms); }
        }
        int count=u32(3732),more=count-scellCnt[slot];
        long sum=u32(3724)&0xffffffffL,on=u32(3748)&0xffffffffL,at=u32(3740)&0xffffffffL;
        if(known&&more>0) {
            a.scellCount+=more;
            if(more<=100)list.add(now,slot,"LTE_CA_Activation",more>1?"SCell: "+more:null);
            // An activation without a new configuration adds the clock itself to the sum: no delay is known then.
            long delay=sum-scellSum[slot];
            if(more==1&&delay>=0&&delay!=at&&delay<=600000) { a.scellDelay=(int)delay;a.scellDelayAt=now;event(slot,now,"scellActivationMs",(int)delay); }
        }
        if(known&&scellOn[slot]>=0&&on>scellOn[slot]&&on-scellOn[slot]<=3600000) {
            a.scellActive=(int)(on-scellOn[slot]);a.scellActiveAt=now;event(slot,now,"scellActiveMs",a.scellActive);
            list.add(now,slot,"LTE_CA_Deactivation","active: "+a.scellActive+" ms");
        }
        scellCnt[slot]=count;scellSum[slot]=sum;scellOn[slot]=on;
        thrown(slot,a,old,now,list);
        mac[slot]=a;
        if(known&&last!=null&&(c[0]!=last[0]||c[1]!=last[1]||c[2]!=last[2]||c[3]!=last[3]))
            pending.append("{\"source\":\"%SRC%.lte_em_phich\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
                .append(",\"nack\":").append(c[0]).append(",\"ack\":").append(c[1]).append(",\"nackScell\":").append(c[2])
                .append(",\"ackScell\":").append(c[3]).append("}\n");
        if(known&&last!=null&&(c[4]!=last[4]||c[5]!=last[5]||c[6]!=last[6]||c[7]!=last[7]))srJournal(slot,now,c);
    }
    private void srJournal(int slot,long now,int[] c) {
        pending.append("{\"source\":\"%SRC%.lte_em_sr\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"requests\":").append(c[4]).append(",\"sent\":").append(c[5]).append(",\"success\":").append(c[6])
            .append(",\"failed\":").append(c[7]).append(",\"periodMs\":").append(frame[3263]&255).append("}\n");
    }
    private void event(int slot,long now,String name,int value) {
        pending.append("{\"source\":\"%SRC%.lte_em_mac_event\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"").append(name).append("\":").append(value).append("}\n");
    }

    private final CaShare[] share={new CaShare(),new CaShare()};
    private void acceptPhy(long now,IcdScan icd) {
        // Five DL slots fill the space before the first UL block exactly; more UL carriers than two were never seen.
        int carriers=frame[60]&255,ulCarriers=frame[61]&255;
        if(carriers<1 || carriers>CARRIERS || ulCarriers>UL_CARRIERS)return;
        for(int i=0;i<carriers;i++) {
            if(i==0) { if((frame[298]&255)!=0)return;continue; }
            // Another layout, not merely an SCell that is not filled in yet.
            if((frame[298+192*i]&255)!=i && cell(i))return;
            if(filled(i) && u32(256+192*i)!=u32(260+192*i)+u32(264+192*i))return;
        }
        int earfcn=u32(76),pci=u16(72);
        if(earfcn<0 || earfcn>65535 || pci>503)return;
        int source=u32(8)-EL1_SIM1;
        boolean named=source==0||source==1;
        if(named) {
            seenCell[source]=earfcn*1000L+pci;seenAt[source]=now;
            // No 16680 comes with a handover; a PHY report made just before the new cell may still arrive after it.
            Serving v=serving[source];
            if(v!=null&&now-v.at>1500&&(v.earfcn!=earfcn||v.pci!=pci))serving[source]=null;
        }
        boolean prachNews=named&&ulCarriers>=1&&(frame[71]&255)==0&&powers(0)&&sent(s16(1184));
        if(prachNews) {
            Prach p=new Prach();
            p.dbm=s16(1184);p.earfcn=earfcn;p.pci=pci;p.at=now;
            prach[source]=p;
        }
        int slot=!named?icd.emTaSlot(earfcn,pci,now):icd.emPcellNow(source,earfcn,pci,now)||icd.caNamesPcell(source,earfcn,pci,now)?source:-1;
        // The frame names SIM and cell; blocks on the cell that ICD last named need no fresh measurement of it.
        if(slot<0 && named && u16(272)>0 && icd.emPcellKept(source,earfcn,pci))slot=source;
        if(slot<0)return;
        long epoch=icd.emTaEpoch(slot);
        Phy old=phy[slot];
        if(old!=null && (old.earfcn!=earfcn || old.pci!=pci || old.epoch!=epoch))old=null;
        int dl=u16(270),ul=u16(1206),pmi=frame[301]&255;
        boolean trafficDl=u16(272)>0;
        boolean goodDl=trafficDl&&dl>0&&dl<=100;
        boolean goodUl=ulCarriers>=1&&(frame[71]&255)==0&&u16(1208)>0&&ul>0&&ul<=100;
        boolean goodPmi=trafficDl&&pmi<=3; // 0 is valid; 255 and unvalidated codes are not.
        int ports=frame[65]&255;
        boolean goodPorts=ports==1||ports==2||ports==4;
        boolean portsNews=goodPorts&&(old==null||old.ports!=ports);
        if(!goodDl&&!goodUl&&!goodPmi&&!goodPorts&&carriers==1)return;
        Phy next=new Phy(earfcn,pci,epoch,goodDl?dl:old==null?RadioState.NONE:old.dlRb,
                goodUl?ul:old==null?RadioState.NONE:old.ulRb,goodPmi?pmi:old==null?RadioState.NONE:old.pmi0,
                goodDl?now:old==null?0:old.dlAt,goodUl?now:old==null?0:old.ulAt,goodPmi?now:old==null?0:old.pmiAt);
        next.named=named;
        if(goodDl) { next.mod0=code(frame[276]&255);next.mod1=code(frame[277]&255); }
        else if(old!=null) { next.mod0=old.mod0;next.mod1=old.mod1; }
        if(goodUl) {
            int mcs=u16(1204),blocks=u16(1208),retx=u16(1298),percent=u16(1212);
            if(mcs<=31)next.ulMcs=mcs;
            next.ulMod=code(frame[1216]&255);
            // The report carries both the counters and their ratio; a mismatch means another layout.
            if(retx<=blocks&&Math.abs(100.0*retx/blocks-percent)<=1) { next.ulBlocks=blocks;next.ulRetx=retx; }
        } else if(old!=null) {
            next.ulMcs=old.ulMcs;next.ulMod=old.ulMod;next.ulBlocks=old.ulBlocks;next.ulRetx=old.ulRetx;
        }
        next.ports=goodPorts?ports:old==null?RadioState.NONE:old.ports;
        next.portsAt=goodPorts?now:old==null?0:old.portsAt;
        for(int i=0;i<carriers;i++)if(i==0||filled(i))next.cc[i]=carrier(i,ulCarriers,now,old==null?null:old.cc[i]);
        next.at=now;
        share[slot].add(now,next.cc,icd.caSwitches(slot));next.share=share[slot].shown();
        phy[slot]=next;
        if(!goodDl&&!goodUl&&!goodPmi&&!portsNews&&!prachNews&&carriers==1)return;
        pending.append("{\"source\":\"%SRC%.lte_em_phy\",\"sim\":").append(slot+1)
            .append(",\"elapsedMs\":").append(now).append(",\"earfcn\":").append(earfcn)
            .append(",\"pci\":").append(pci);
        if(goodDl)pending.append(",\"dlRb\":").append(dl);
        if(goodUl)pending.append(",\"ulRb\":").append(ul);
        if(goodPmi)pending.append(",\"pmi0\":").append(pmi);
        if(goodDl) {
            field("modCw0Code",next.mod0);field("modCw1Code",next.mod1);
        }
        if(goodUl) {
            field("ulMcs",next.ulMcs);field("ulModCode",next.ulMod);
            field("ulBlocks",next.ulBlocks);field("ulRetxBlocks",next.ulRetx);
        }
        if(goodPorts)field("enbTxPorts",ports);
        if(prachNews)field("prachDbm",s16(1184));
        if(carriers==1&&next.cc[0]!=null)powerJournal(next.cc[0]);
        if(carriers>1) {
            pending.append(",\"carriers\":[");
            for(int i=0;i<carriers;i++)if(next.cc[i]!=null)journal(next.cc[i],i);
            pending.append(']');
        }
        pending.append("}\n");
    }

    /** An SCell just being added is reported first with EARFCN 0, PCI 65535 and DL index 0: not a carrier yet. */
    private boolean filled(int i) { return (frame[298+192*i]&255)==i && cell(i); }
    private boolean cell(int i) { int channel=u32(76+32*i);return channel>0 && channel<65535 && u16(72+32*i)<=503; }

    /** Byte 71 of a cell is the number of its UL block, 255 when the cell has no uplink. */
    private Cc carrier(int i,int ulCarriers,long now,Cc old) {
        int ulIndex=frame[71+32*i]&255;
        boolean ul=ulIndex<ulCarriers;
        int a=32*i,b=192*i,u=244*ulIndex;
        Cc c=new Cc();
        c.index=i;c.at=now;c.earfcn=u32(76+a);c.pci=u16(72+a);
        if(old!=null&&(old.earfcn!=c.earfcn||old.pci!=c.pci))old=null;
        int ports=frame[65+a]&255,tm=u16(248+b),ri=u16(254+b);
        if(ports==1||ports==2||ports==4)c.ports=ports;
        c.bwMHz=width(frame[66+a]&255);
        if(tm>=1&&tm<=10)c.tm=tm;
        if(u16(250+b)<=15) { c.cqi0=u16(250+b);if(ri>=1&&ri<=4)c.ri=ri; }
        if(u16(252+b)<=15)c.cqi1=u16(252+b);
        if(s16(228+b)>-140&&s16(230+b)>-140&&s16(232+b)<0&&s16(234+b)<0) {
            c.rsrq[0]=s16(232+b);c.rsrq[1]=s16(234+b);c.rsrqAt=now;
        } else if(old!=null) { c.rsrq[0]=old.rsrq[0];c.rsrq[1]=old.rsrq[1];c.rsrqAt=old.rsrqAt; }
        c.blocks=u16(272+b);
        int[] cce=new int[4];
        int dci=0;
        for(int k=0;k<4;k++)dci+=cce[k]=u16(304+2*k+b);
        if(dci>0) { c.cce=cce;c.cceAt=now; } else if(old!=null) { c.cce=old.cce;c.cceAt=old.cceAt; }
        // Before the modem has read the power of the reference signal it writes RSRP with the sign changed; an idle SIM
        // takes 37 dBm for it whatever SIB2 says. −140 is no measurement.
        int loss=frame[412+b]&255,rsrp=s16(240+b);
        if(loss>=40&&loss<=180&&rsrp<-20&&rsrp>-140&&loss!=-rsrp&&loss+rsrp<=30) { c.pathLoss=loss;c.pathLossAt=now; }
        else if(old!=null) { c.pathLoss=old.pathLoss;c.pathLossAt=old.pathLossAt; }
        c.bps[0]=8L*u32(260+b);c.bps[1]=8L*u32(264+b);
        int rb=u16(270+b);
        if(c.blocks>0&&rb<=100&&u16(274+b)<=100) {
            c.dlAt=now;c.dlRb=rb;c.bler=u16(274+b);c.dlBlocks=c.blocks;
            if(u16(296+b)>0&&u16(330+b)<=100)c.twoCw=u16(330+b);
            for(int w=0;w<2;w++) {
                int mcs=frame[299+w+b]&255;
                if(mcs<=31)c.mcs[w]=mcs;
                c.mod[w]=code(frame[276+w+b]&255);
                c.cwBler[w]=u16(324+2*w+b);
            }
        } else if(old!=null) {
            c.dlAt=old.dlAt;c.dlRb=old.dlRb;c.bler=old.bler;c.dlBlocks=old.dlBlocks;c.twoCw=old.twoCw;
            for(int w=0;w<2;w++) { c.mcs[w]=old.mcs[w];c.mod[w]=old.mod[w];c.cwBler[w]=old.cwBler[w]; }
        }
        if(!ul)return c;
        c.ul=true;
        c.ulBwMHz=width(frame[67+a]&255);
        int channel=u32(80+a);
        if(channel>0&&channel<65535)c.ulEarfcn=channel;
        c.ulBps=8L*u32(1200+u);
        int blocks=u16(1208+u),ulRb=u16(1206+u),retx=u16(1298+u);
        boolean power=powers(u);
        // An SCell without blocks still names a PUSCH power: it is a calculation, nothing was sent.
        if(power&&sent(s16(1188+u))&&(ulIndex==0||blocks>0))c.pusch.set(s16(1188+u),now);
        else if(old!=null)c.pusch.set(old.pusch);
        if(power&&ulIndex==0&&sent(s16(1186)))c.pucch.set(s16(1186),now);
        else if(old!=null)c.pucch.set(old.pucch);
        if(power&&sent(s16(1190+u)))c.srs.set(s16(1190+u),now);
        else if(old!=null)c.srs.set(old.srs);
        if(power&&ulIndex==0&&sent(s16(1188))&&s16(1194)>=-23&&s16(1194)<=40)c.phr.set(s16(1194),now);
        else if(old!=null)c.phr.set(old.phr);
        if(blocks>0&&ulRb>0&&ulRb<=100) {
            c.ulAt=now;c.ulRb=ulRb;
            if(u16(1204+u)<=31)c.ulMcs=u16(1204+u);
            c.ulMod=code(frame[1216+u]&255);
            if((frame[1236+u]&254)==0)c.ulHop=frame[1236+u];
            if(retx<=blocks&&Math.abs(100.0*retx/blocks-u16(1212+u))<=1) { c.ulBlocks=blocks;c.ulRetx=retx; }
        } else if(old!=null) {
            c.ulAt=old.ulAt;c.ulRb=old.ulRb;c.ulMcs=old.ulMcs;c.ulMod=old.ulMod;c.ulBlocks=old.ulBlocks;c.ulRetx=old.ulRetx;c.ulHop=old.ulHop;
        }
        return c;
    }

    private void powerJournal(Cc c) {
        if(c.pusch.at==c.at)field("puschDbm",c.pusch.dbm);
        if(c.pucch.at==c.at)field("pucchDbm",c.pucch.dbm);
        if(c.srs.at==c.at)field("srsDbm",c.srs.dbm);
        if(c.phr.at==c.at)field("phrDb",c.phr.dbm);
        if(c.ul&&c.ulAt==c.at)field("ulHopping",c.ulHop);
    }

    private void journal(Cc c,int i) {
        pending.append(i==0?"":",").append("{\"cellIndex\":").append(i).append(",\"earfcn\":").append(c.earfcn)
            .append(",\"pci\":").append(c.pci).append(",\"dlBps\":[").append(c.bps[0]).append(',').append(c.bps[1])
            .append("],\"blocks\":").append(c.blocks);
        field("tm",c.tm);field("cqi0",c.cqi0);field("cqi1",c.cqi1);field("ri",c.ri);
        if(c.dlAt==c.at) {
            field("dlRb",c.dlRb);field("blerPct",c.bler);field("mcsCw0",c.mcs[0]);field("mcsCw1",c.mcs[1]);
            field("modCw0Code",c.mod[0]);field("modCw1Code",c.mod[1]);field("twoCodewordPct",c.twoCw);
        }
        if(c.pathLossAt==c.at)field("pathLossDb",c.pathLoss);
        if(c.cce!=null&&c.cceAt==c.at)pending.append(",\"cce\":").append(java.util.Arrays.toString(c.cce).replace(" ",""));
        if(c.ul) {
            field("ulEarfcn",c.ulEarfcn);
            pending.append(",\"ulBps\":").append(c.ulBps);
            powerJournal(c);
            if(c.ulAt==c.at) {
                field("ulRb",c.ulRb);field("ulMcs",c.ulMcs);field("ulModCode",c.ulMod);
                field("ulBlocks",c.ulBlocks);field("ulRetxBlocks",c.ulRetx);
            }
        }
        pending.append('}');
    }

    private int s16(int at) { return (short)u16(at); }
    /** Tenths of MHz as in 0x5c401: 200 = 20 MHz. */
    private static double width(int v) { return v==14||v==30||v==50||v==100||v==150||v==200?v/10.0:0; }

    private void field(String name,int value) {
        if(value!=RadioState.NONE)pending.append(",\"").append(name).append("\":").append(value);
    }
    private static int code(int v) { return v>=1&&v<=5?v:RadioState.NONE; }
    /**
     * Code 4 came with MCS 20, 23 and 26 of the 256QAM table (TS 36.213 table 7.1.7.1-1A) on a cell where NSG
     * shows 256QAM. Code 5 was never seen: journalled, not named.
     */
    static String modulation(int code) { return code==1?"QPSK":code==2?"16QAM":code==3?"64QAM":code==4?"256QAM":null; }

    private static boolean sameCell(Sample sample,int earfcn,int pci) {
        return sample!=null && sample.earfcn==earfcn && sample.pci==pci;
    }

    /** Never reassign from a later snapshot or carry a numeric value across epochs. */
    void fill(RadioState.Snap snap,IcdScan icd) {
        for(int slot=0;slot<2;slot++) {
            RadioState.Sim sim=snap.sims[slot];
            Phy status=phy[slot];
            if(status!=null && sim.lte() && status.earfcn==sim.earfcn && status.pci==sim.pci
                    && status.epoch==icd.emTaEpoch(slot) && (icd.showAssignedPcell(slot,status.earfcn,status.pci,snap.nowMs,status.named)
                    || status.named && status.dlAt==status.at && snap.nowMs>=status.at && snap.nowMs-status.at<=4000
                        && icd.emPcellKept(slot,status.earfcn,status.pci)))
            {
                sim.emPhy=status;
                Cc p=status.cc[0];
                if(p!=null&&sim.bwMHz<=0)sim.bwMHz=p.bwMHz;
                if(p!=null&&p.ul&&sim.ulBwMHz<=0)sim.ulBwMHz=p.ulBwMHz;
            }
            Sample sample=assigned[slot];
            long epoch=icd.emTaEpoch(slot);
            if(sample==null) {
                if(stoppedEpoch[slot]==epoch) sim.emMacTaReason="ta_stopped";
                else if(sameCell(unassigned,sim.earfcn,sim.pci) && unassigned.at>=icd.screenSince
                        && snap.nowMs>=unassigned.at && snap.nowMs-unassigned.at<=RadioState.STREAM_TIMEOUT)
                    sim.emMacTaReason="sim_unconfirmed";
                continue;
            }
            if(!sim.lte() || !sameCell(sample,sim.earfcn,sim.pci) || assignedEpoch[slot]!=epoch) {
                sim.emMacTaReason="connection_changed";
                continue;
            }
            boolean measured=sim.pcellMs>0 && snap.nowMs>=sim.pcellMs
                    && snap.nowMs-sim.pcellMs<=RadioState.STREAM_TIMEOUT;
            if(sample.at>snap.nowMs || !measured && !icd.emPcellForDisplay(slot,sample.earfcn,sample.pci,snap.nowMs)) {
                sim.emMacTaReason="pcell_unconfirmed";
                continue;
            }
            sim.emMacTa=sample.ta;
            sim.emMacTaAt=sample.at;
        }
        if(unassigned!=null && unassigned.at>=icd.screenSince && unassigned.at<=snap.nowMs
                && snap.nowMs-unassigned.at<=RadioState.STREAM_TIMEOUT) snap.unassignedEmTa=unassigned;
    }

    void flush(Writer out,String source) throws IOException {
        if(pending.length()==0) return;
        out.write(pending.toString().replace("%SRC%",source));
        pending.setLength(0);
    }

    private int u16(int at) { return (frame[at]&255) | ((frame[at+1]&255)<<8); }
    private int u32(int at) { return u16(at) | u16(at+2)<<16; }
}
