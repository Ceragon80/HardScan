package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Everything the 2G pages show of one SIM, taken together at one moment. Unknown numbers are NONE, −1 or NaN. */
final class GsmView {
    /** A 2G call or signalling on a dedicated channel is going on. */
    boolean call;
    int arfcn=-1,bcch=-1,bsic=-1,band=-1,mcc=-1,mnc=-1,lac=-1,cid=-1,ta=-1,txDbm=RadioState.NONE;
    double rxlev=Double.NaN,ci=Double.NaN,full=Double.NaN,sub=Double.NaN;
    Boolean dtx;
    int qFull=-1,qSub=-1,rlt=-1,rltMax=-1;
    List<EmGsmScan.Cell> cells=Collections.emptyList();
    EmGsmScan.Burst burst;
    /** Level at both antennas, dBm; null when the modem is silent about them. */
    int[] antennas;
    /** How much the phone lowered its own power, dB: several timeslots of GPRS up, or a limit. */
    int txCut=RadioState.NONE;
    EmGsmScan.Speech speech;
    EmGsmScan.Pdp pdp;
    EmGsmScan.Select select;
    int[] mobility,located,routed;
    GsmRrScan.Quality last;
    /** Idle mode: quality 1 … 31 and the counter of the read paging blocks with its most; −1 unknown. */
    int quality=-1,paging=-1,pagingMax=-1;
    /** {not read, all} blocks of the last minute: SACCH on a dedicated channel, paging in idle; null while not known. */
    int[] lost;
    /** Changes of the serving cell in the last minute, and its cells that share one channel. */
    int moves;
    List<GsmWatch.Cell> pair=Collections.emptyList();
    GsmIdleScan.Cell cell;
    String t3168,t3192,qSearch,qOffset,mode;
    GsmAccess.Shown access=new GsmAccess.Shown();
    // The dedicated channel
    String channel;
    int tn=-1,tsc=-1,hsn=-1,maio=-1;
    Boolean hopping;
    String tch;
    List<LteSignal> signals=Collections.emptyList();

    static GsmView capture(L1CellScan cells,RadioState.Sim m,int slot,long now) {
        GsmView v=new GsmView();
        EmGsmScan em=cells.emGsm;
        v.call=cells.gsmIdle.inCall()&&cells.gsm.slot==slot;
        // On a dedicated channel both SIMs use the address of the first one: the frame belongs to the SIM of the call.
        int from=v.call&&cells.gsm.lockedSlot>=0&&(em.meas[slot]==null||!em.meas[slot].dedicated())?1-slot:slot;
        EmGsmScan.Meas q=em.meas[from];
        if(q!=null&&(!EmGsmScan.fresh(q.at,now)||q.dedicated()&&!v.call&&cells.gsmIdle.inCall()))q=null;
        if(v.call&&q!=null&&!q.dedicated())q=null;
        boolean own=from==slot||q!=null;
        long[] two=em.antennas[from];
        if(own&&two!=null&&now>=two[0]&&now-two[0]<=3000)v.antennas=new int[]{(int)two[1],(int)two[2]};
        if(m.rxlev!=RadioState.NONE)v.rxlev=m.rxlev;
        EmGsmScan.Path way=own&&em.path[from]!=null&&now>=em.path[from].at&&now-em.path[from].at<=3000?em.path[from]:null;
        if(way!=null) { v.txCut=way.cut;if(!v.call)v.ci=way.snr; }
        if(m.ci!=RadioState.NONE)v.ci=m.ci;
        if(m.rxqual!=RadioState.NONE)v.qSub=m.rxqual;
        v.arfcn=v.bcch=cells.gsmIdle.servingArfcn(slot);
        if(v.call&&cells.gsm.servingArfcn()>=0) { v.arfcn=v.bcch=cells.gsm.servingArfcn();v.bsic=cells.gsm.servingBsic(); }
        int[] id=cells.gsmIdle.servingIdentity(slot,now);
        // A report older than the change of the cell speaks of the previous one.
        if(q!=null&&!q.dedicated()&&(id==null||id[4]!=q.arfcn||id[5]<64&&id[5]!=q.bsic)) {
            int[] read=cells.gsmIdle.readIdentity(slot,q.arfcn,q.bsic,em.watch[slot].since(q.arfcn,q.bsic));
            if(read!=null)id=read;
        }
        if(v.call&&cells.gsm.identity()!=null)id=cells.gsm.identity();
        if(id!=null) {
            v.cid=id[0];v.lac=id[1];v.mcc=id[2];v.mnc=id[3];
            if(id.length>5)em.watch[slot].identity(id[4],id[5],id[0],id[1]);
            if(id.length>4) { v.arfcn=v.bcch=id[4];if(id[5]<64)v.bsic=id[5]; }
        }
        if(q!=null) {
            v.arfcn=v.bcch=q.arfcn;v.bsic=q.bsic;v.band=q.band;v.ta=q.ta;v.txDbm=q.txDbm;
            v.full=q.full;v.sub=q.sub;v.qFull=q.qFull;v.qSub=q.qSub;v.dtx=q.dtx;
            if(!Double.isNaN(q.sub))v.rxlev=q.sub;
            v.cells=new ArrayList<>();
            EmGsmScan.Cell s=new EmGsmScan.Cell();
            s.arfcn=q.arfcn;s.bsic=q.bsic;s.c1=q.c1;s.c2=q.c2;s.dbm=Double.isNaN(q.bcch)?q.sub:q.bcch;
            if(!Double.isNaN(s.dbm))v.cells.add(s);
            for(EmGsmScan.Cell c:q.cells)if(c.arfcn!=q.arfcn||c.bsic!=q.bsic)v.cells.add(c);
        } else {
            v.cells=cells.gsmIdle.screenCells(slot,now);
        }
        if(own&&em.burst[from]!=null&&now>=em.burst[from].at&&now-em.burst[from].at<=3000) {
            EmGsmScan.Burst b=v.burst=em.burst[from];
            v.arfcn=b.arfcn;
            if(b.rx[0]!=RadioState.NONE)v.rxlev=b.rx[0];
            if(!Double.isNaN(b.ci[0]))v.ci=b.ci[0];
        }
        if(way!=null&&!v.call&&v.txDbm==RadioState.NONE)v.txDbm=way.txDbm;
        if(v.call) {
            if(em.link[from]!=null&&em.link[from].at>=cells.gsm.sessionMs) { v.rlt=em.link[from].current;v.rltMax=em.link[from].max;if(em.loss[from].dedicated)v.lost=em.loss[from].of(cells.gsm.sessionMs,480,now); }
            else v.rltMax=cells.gsm.rltSacch;
            if(em.speech!=null&&now-em.speech.at<=EmGsmScan.FRESH_MS)v.speech=em.speech;
            v.mode=cells.gsm.codec();
        }
        v.pdp=em.pdp[slot];v.mobility=em.mobility[slot];v.located=em.located[slot];v.routed=em.routed[slot];
        if(cells.gsm.last!=null&&cells.gsm.last.slot==slot)v.last=cells.gsm.last;
        v.cell=cells.gsmIdle.servingCell(slot,v.cid,v.lac);
        if(v.cell==null&&v.cid>0)v.cell=cells.gsmIdle.knownCell(v.mcc,v.mnc,v.lac,v.cid);
        if(!v.call) {
            v.quality=cells.gsmIdle.idleQuality(slot,now);
            // TS 45.008 6.5: the counter begins at 90 / BS_PA_MFRMS, loses 4 with every paging block that was not read, gains 1 with a good one.
            EmGsmScan.Link k=em.link[slot];
            int period=k==null?0:EmGsmScan.pagingPeriod(k.max);
            // The highest value tells the period itself: SI3 is often not read yet on a new, weak cell.
            if(period>0&&(v.cell==null||v.cell.bsPaMfrms<=0||v.cell.bsPaMfrms==period)) {
                v.paging=k.current;v.pagingMax=k.max;
                if(!em.loss[slot].dedicated)v.lost=em.loss[slot].of(em.watch[slot].since(v.bcch,v.bsic),period*51*60/13.,now);
            }
        }
        if(v.cell==null&&em.select[slot]!=null&&EmGsmScan.fresh(em.select[slot].at,now))v.select=em.select[slot];
        String packet=cells.gsmIdle.gprs(slot,v.bcch,v.cell);
        v.t3168=number(packet,"t3168Ms");v.t3192=number(packet,"t3192Ms");
        String[] search=cells.gsmIdle.search(slot,v.bcch);
        v.qSearch=search[0];v.qOffset=search[1];
        v.access=cells.ota.gsmAccess.shown(slot,now);
        if(v.ta<0)v.ta=v.access.ta;
        v.moves=em.watch[slot].moves(now);v.pair=em.watch[slot].pair(now);
        em.watch[slot].events(cells.events.lte,slot,v.access.unanswered,v.bcch,now);
        em.watch[slot].emptied(cells.events.lte,slot,em.loss[slot],now);
        GsmRrScan.Chan c=v.call?cells.gsm.chan:null;
        String first=v.call&&!v.access.released?v.access.assignment:null;
        if(c!=null) {
            v.channel=c.type;v.tn=c.tn;v.tsc=c.tsc;v.hopping=c.hopping;
            if(c.hopping) { v.hsn=c.hsn;v.maio=c.maio; } else v.tch=""+c.arfcn;
        } else if(first!=null) {
            Matcher k=Pattern.compile("\"channel\":\"([^\"]+)\"").matcher(first);
            if(k.find())v.channel=k.group(1);
            v.tn=integer(first,"tn");v.tsc=integer(first,"tsc");
            v.hopping=first.contains("\"hopping\":true");
            v.hsn=integer(first,"hsn");v.maio=integer(first,"maio");
            if(!v.hopping)v.tch=number(first,"arfcn");
        }
        if(v.tch==null&&v.burst!=null&&v.hopping!=null&&v.hopping)v.tch=v.burst.arfcn+" (hop)";
        v.signals=cells.ota.expertGsm(slot);
        return v;
    }
    static String number(String json,String key) {
        if(json==null)return null;
        Matcher m=Pattern.compile("\""+key+"\":(\\d+)").matcher(json);
        return m.find()?m.group(1):null;
    }
    private static int integer(String json,String key) { String v=number(json,key);return v==null?-1:Integer.parseInt(v); }
}
