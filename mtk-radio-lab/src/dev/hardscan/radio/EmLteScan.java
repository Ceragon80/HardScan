package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

/** P34 EM MAC and PHY status. The common EM module is not a SIM identifier. */
final class EmLteScan {
    static final int SIZE=3764, ID=16715, MODULE=101, PAYLOAD=3712;
    static final int PHY_SIZE=2128, PHY_ID=16735;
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
        long portsAt;
        /** The frame itself named the SIM, so the other SIM on the same cell does not make it ambiguous. */
        boolean named;
    }

    /** Source module of 16735 at offset 8: 774 = SIM1, 775 = SIM2 in all 335 frames of four P34 captures. */
    private static final int EL1_SIM1=774;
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

    void breakFrame() { pos=0; }

    /** Independent reader; an EM frame never changes where legacy ICD searches for its next record. */
    void accept(int c,long now,IcdScan icd) {
        if(pos==0 && c!=0x13)return;
        if(pos==1) {
            if(c==(SIZE&255))length=SIZE;
            else if(c==(PHY_SIZE&255))length=PHY_SIZE;
            else { restart(c);return; }
        }
        if((pos==2 && c!=(length>>8)) || (pos==3 && c!=0)) { restart(c);return; }
        frame[pos++]=(byte)c;
        boolean isPhy=length==PHY_SIZE;
        if(pos==32 && (u32(16)!=MODULE || u32(20)!=(isPhy?PHY_ID:ID)
                || u32(24)!=(isPhy?2076:PAYLOAD) || u32(28)!=0)) { restart(c);return; }
        if(pos==60 && u32(56)!=(isPhy?249:245)) { pos=0;return; }
        if(pos!=length)return;
        pos=0;
        if(isPhy) { acceptPhy(now,icd);return; }
        int running=frame[3272]&255, ta=u32(3276), earfcn=u16(3292), pci=u32(3296);
        if(earfcn==0xffff || pci<0 || pci>503 || running>1) return;
        if(running==0) {
            for(int i=0;i<2;i++) if(sameCell(assigned[i],earfcn,pci)) {
                stoppedEpoch[i]=assignedEpoch[i];
                assigned[i]=null;
            }
            if(sameCell(unassigned,earfcn,pci)) unassigned=null;
            return;
        }
        if(ta<0 || ta>1282) return;
        Sample sample=new Sample(now,ta,earfcn,pci);
        int slot=macSlot(earfcn,pci,now,icd);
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

    private void restart(int c) {
        pos=0;
        if(c==0x13)frame[pos++]=(byte)c;
    }

    private void acceptPhy(long now,IcdScan icd) {
        // The P34 samples confirmed one DL PCell and at most one UL carrier.
        if((frame[60]&255)!=1 || (frame[61]&255)>1 || (frame[298]&255)!=0)return;
        int earfcn=u32(76),pci=u16(72);
        if(earfcn<0 || earfcn>65535 || pci>503)return;
        int source=u32(8)-EL1_SIM1;
        boolean named=source==0||source==1;
        if(named) { seenCell[source]=earfcn*1000L+pci;seenAt[source]=now; }
        int slot=!named?icd.emTaSlot(earfcn,pci,now):icd.emPcellNow(source,earfcn,pci,now)?source:-1;
        if(slot<0)return;
        long epoch=icd.emTaEpoch(slot);
        Phy old=phy[slot];
        if(old!=null && (old.earfcn!=earfcn || old.pci!=pci || old.epoch!=epoch))old=null;
        int dl=u16(270),ul=u16(1206),pmi=frame[301]&255;
        boolean trafficDl=u16(272)>0;
        boolean goodDl=trafficDl&&dl>0&&dl<=100;
        boolean goodUl=(frame[61]&255)==1&&(frame[71]&255)==0&&u16(1208)>0&&ul>0&&ul<=100;
        boolean goodPmi=trafficDl&&pmi<=3; // 0 is valid; 255 and unvalidated codes are not.
        int ports=frame[65]&255;
        boolean goodPorts=ports==1||ports==2||ports==4;
        boolean portsNews=goodPorts&&(old==null||old.ports!=ports);
        if(!goodDl&&!goodUl&&!goodPmi&&!goodPorts)return;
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
        phy[slot]=next;
        if(!goodDl&&!goodUl&&!goodPmi&&!portsNews)return;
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
        pending.append("}\n");
    }

    private void field(String name,int value) {
        if(value!=RadioState.NONE)pending.append(",\"").append(name).append("\":").append(value);
    }
    private static int code(int v) { return v>=1&&v<=5?v:RadioState.NONE; }
    /** Codes 4 and 5 are not confirmed for P34: journalled, never named. */
    static String modulation(int code) { return code==1?"QPSK":code==2?"16QAM":code==3?"64QAM":null; }

    private static boolean sameCell(Sample sample,int earfcn,int pci) {
        return sample!=null && sample.earfcn==earfcn && sample.pci==pci;
    }

    /** Never reassign from a later snapshot or carry a numeric value across epochs. */
    void fill(RadioState.Snap snap,IcdScan icd) {
        for(int slot=0;slot<2;slot++) {
            RadioState.Sim sim=snap.sims[slot];
            Phy status=phy[slot];
            if(status!=null && sim.lte() && status.earfcn==sim.earfcn && status.pci==sim.pci
                    && status.epoch==icd.emTaEpoch(slot) && icd.showAssignedPcell(slot,status.earfcn,status.pci,snap.nowMs,status.named))
                sim.emPhy=status;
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
