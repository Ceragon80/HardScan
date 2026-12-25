package dev.hardscan.radio;

import java.util.Collections;
import java.util.List;

/** Everything the 3G pages show of one SIM, taken together at one moment. */
final class UmtsView {
    EmUmtsScan.Cell cell;
    EmUmtsScan.Broadcast broadcast;
    EmUmtsScan.Antennas antennas;
    String rrc;
    /** H+, H or 3G; null when the modem has not told lately. */
    String mode;
    /** The voice codec at work; its frame names no SIM, so a call of the other SIM hides it. */
    EmGsmScan.Speech speech;
    int[] mobility;
    UmtsRrc.State messages=new UmtsRrc.State();
    List<UmtsRrc.Session> sessions=Collections.emptyList();
    List<LteSignal> signals=Collections.emptyList();

    EmUmtsScan.Hspa hspa=new EmUmtsScan.Hspa();
    /** The cell by its own frames; without them by the carrier report and the antennas, then without neighbours and identity. */
    static EmUmtsScan.Cell cell(L1CellScan cells,int slot,long now) {
        EmUmtsScan.Cell c=cells.emUmts.serving(slot,now);
        int[] at=c!=null||!MipcScan.umts(cells.mipc.registeredAct(slot))?null:cells.mipc.umtsServing(slot,now);
        if(at==null)return c;
        c=cells.emUmts.heard(slot,at[0],at[1],"CELL_DCH".equals(cells.ota.umts.state(slot).rrc),now);
        if(c!=null&&at[2]>0&&at[2]<=16383)c.uarfcnUl=at[2];
        return c;
    }

    static UmtsView capture(L1CellScan cells,int slot,long now) {
        UmtsView v=new UmtsView();
        v.cell=cell(cells,slot,now);
        v.hspa=cells.emUmts.hspa(slot);
        v.broadcast=cells.emUmts.broadcast(slot);
        if(v.cell!=null&&v.cell.dch)v.antennas=cells.emUmts.antennas(slot,now);
        EmGsmScan.Speech codec=cells.emGsm.speech;
        if(v.cell!=null&&v.cell.dch&&codec!=null&&now-codec.at<=EmGsmScan.FRESH_MS&&!cells.mipc.calling(1-slot))v.speech=codec;
        v.messages=cells.ota.umts.state(slot);
        v.rrc=cells.emUmts.state(slot);
        v.mode=cells.mipc.mode(slot,now);
        if(v.rrc==null&&v.cell!=null&&v.cell.dch)v.rrc="CELL_DCH"; // The code comes on a change only.
        if(v.rrc==null)v.rrc=v.messages.rrc; // A paging state is named by the message that ordered it.
        v.sessions=cells.ota.umts.sessions(slot);
        v.mobility=cells.emGsm.mobility[slot];
        EmGsmScan.Pdp p=cells.emGsm.pdp[slot];
        if(v.sessions.isEmpty()&&p!=null) {
            UmtsRrc.Session s=new UmtsRrc.Session();
            s.nsapi=5;s.apn=p.apn;s.ip=p.ip;s.state="Active";
            v.sessions=Collections.singletonList(s);
        }
        v.signals=cells.ota.umts.signals(slot);
        return v;
    }
    /** Band of a downlink channel, TS 25.101; the numbers of the bands do not overlap here. */
    static int band(int uarfcn) { return uarfcn>=10562&&uarfcn<=10838?1:uarfcn>=2937&&uarfcn<=3088?8:uarfcn>=1162&&uarfcn<=1513?3:RadioState.NONE; }
}
