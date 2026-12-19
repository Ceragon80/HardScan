package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

/** P34 EM_EL2_OV_STATUS_IND. The common EM module is not a SIM identifier. */
final class EmLteScan {
    static final int SIZE=3764, ID=16715, MODULE=101, PAYLOAD=3712;
    private static final int[] PREFIX={0x13,SIZE&255,SIZE>>8,0};
    private final byte[] frame=new byte[SIZE];
    private int pos;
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

    void breakFrame() { pos=0; }

    /** Independent reader; an EM frame never changes where legacy ICD searches for its next record. */
    void accept(int c,long now,IcdScan icd) {
        if (pos<PREFIX.length && c!=PREFIX[pos]) {
            if(c==PREFIX[0]) { frame[0]=(byte)c; pos=1; }
            else pos=0;
            return;
        }
        frame[pos++]=(byte)c;
        if(pos==32 && (u32(16)!=MODULE || u32(20)!=ID || u32(24)!=PAYLOAD || u32(28)!=0)) {
            pos=0;
            if(c==PREFIX[0]) { frame[0]=(byte)c; pos=1; }
            return;
        }
        if(pos==60 && u32(56)!=245) { pos=0; return; }
        if(pos!=SIZE) return;
        pos=0;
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
        int slot=icd.emTaSlot(earfcn,pci,now);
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

    private static boolean sameCell(Sample sample,int earfcn,int pci) {
        return sample!=null && sample.earfcn==earfcn && sample.pci==pci;
    }

    /** Never reassign from a later snapshot or carry a numeric value across epochs. */
    void fill(RadioState.Snap snap,IcdScan icd) {
        for(int slot=0;slot<2;slot++) {
            RadioState.Sim sim=snap.sims[slot];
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
