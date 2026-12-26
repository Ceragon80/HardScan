package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * WCDMA frames of the modem's engineering mode (EM), offsets from the layout of the phone's own firmware, checked on the
 * recording of 24.12.2026 against NSG. SIM2 is the source module of SIM1 + 1, as in every other pair of modules; the
 * recording had 3G on SIM1 only.
 * 16571 cells on a dedicated channel (1 s), 16564 serving cell in the other states, 16562 RRC state, 16633 antennas.
 * 16653 and 16654, counters of HSUPA and HSDPA (1 s), come only when asked: EmAsked. The rate of 16654 is that of Android
 * in the same second on the recording of 25.12.2026.
 */
final class EmUmtsScan {
    private static final int DCH=16571,SERVING=16564,STATE=16562,ANTENNA=16633,UPLINK=16653,DOWNLINK=16654,NONE=RadioState.NONE;
    private static final int[][] FRAMES={{DCH,2752},{SERVING,192},{STATE,72},{ANTENNA,96},{UPLINK,1308},{DOWNLINK,168}};
    static final long FRESH_MS=10000;
    private final byte[] frame=new byte[2752];
    private int pos,length;
    private final StringBuilder pending=new StringBuilder();

    static final class Near { int uarfcn,psc;double rscp,ecno;boolean active; }
    static final class Cell {
        long at;
        /** On a dedicated channel, with the cells around it. */
        boolean dch;
        int uarfcn,uarfcnUl=NONE,psc,band=NONE,rssi=NONE,lac=NONE,rac=NONE,mcc=NONE,mnc=NONE,txDbm=NONE;
        /** 28 bits: RNC and cell. */
        long cid=-1;
        double rscp,ecno;
        final List<Near> cells=new ArrayList<>();
    }
    /** What the broadcast of the serving cell says; read outside the dedicated state and kept for the cell. */
    static final class Broadcast { int uarfcn,psc,qualMin,rxLevMin,ura=NONE,cpichDbm=NONE,interference=NONE;double srxlev,squal; }
    /** Two receive antennas, the transmit antenna first. */
    static final class Antennas { long at;int dpcch,headroom,band=NONE,best=NONE,ecno=NONE,carrier=NONE;final int[] rscp=new int[2],rssi=new int[2]; }

    /** Counters of the last second; a rate is of the MAC layer, bit/s. */
    static final class Hspa implements Cloneable {
        long dlAt,ulAt;int dl=-1,sent,fresh,ul=-1,blocks,ack,nack;
        boolean down(long now) { return dlAt>0&&now>=dlAt&&now-dlAt<=3000; }
        boolean up(long now) { return ulAt>0&&now>=ulAt&&now-ulAt<=3000; }
        Hspa copy() { try { return (Hspa)clone(); } catch(CloneNotSupportedException e) { throw new AssertionError(e); } }
        /** Share of the transmissions that were not a new block, %; -1 when too few to speak of it. */
        int again() { return sent<20||fresh>sent?-1:Math.round(100f*(sent-fresh)/sent); }
    }
    private final Hspa[] hspa={new Hspa(),new Hspa()};
    Hspa hspa(int slot) { return hspa[slot].copy(); }

    final Cell[] cell=new Cell[2];
    private final Broadcast[] broadcast=new Broadcast[2];
    private final Antennas[] antennas=new Antennas[2];
    private final int[] state={-1,-1};
    private final long[] cellRow=new long[2],antennaRow=new long[2];

    Cell serving(int slot,long now) { Cell c=cell[slot];return c!=null&&now>=c.at&&now-c.at<=FRESH_MS?c:null; }
    /** The frames of the cell may be missing while those of the antennas come: the best antenna gives the level of the channel the phone is on. */
    Cell heard(int slot,int uarfcn,int psc,boolean dch,long now) {
        Antennas a=antennas[slot];
        if(a==null||a.best==NONE||now<a.at||now-a.at>FRESH_MS)return null;
        Cell c=new Cell();
        c.at=a.at;c.dch=dch;c.uarfcn=uarfcn;c.psc=psc;c.band=a.band;c.rscp=a.best;c.ecno=a.ecno;c.rssi=a.carrier;
        Near q=new Near();q.uarfcn=uarfcn;q.psc=psc;q.rscp=c.rscp;q.ecno=c.ecno;q.active=true;c.cells.add(q);
        return c;
    }
    Broadcast broadcast(int slot) { Cell c=cell[slot];Broadcast b=broadcast[slot];return c!=null&&b!=null&&b.uarfcn==c.uarfcn&&b.psc==c.psc?b:null; }
    Antennas antennas(int slot,long now) { Antennas a=antennas[slot];return a!=null&&now>=a.at&&now-a.at<=3000?a:null; }
    /** Codes 0, 1 and 4 agree with the RRC messages; the two paging states have not been seen and get no name. */
    String state(int slot) { return state[slot]==0?"IDLE":state[slot]==1?"CELL_FACH":state[slot]==4?"CELL_DCH":null; }

    void breakFrame() { pos=0; }

    void accept(int c,long now) {
        if(pos==0&&c!=0x13)return;
        if(pos==2) {
            length=(frame[1]&255)|c<<8;
            boolean known=false;
            for(int[] f:FRAMES)known|=f[1]==length;
            if(!known) { frame[pos++]=(byte)c;resync(now);return; }
        }
        if(pos==3&&c!=0) { frame[pos++]=(byte)c;resync(now);return; }
        frame[pos++]=(byte)c;
        if(pos==32) {
            boolean known=false;
            for(int[] f:FRAMES)known|=f[0]==i32(20)&&f[1]==length;
            if(!known||i32(16)!=101||i32(24)!=length-52||i32(28)!=0) { resync(now);return; }
        }
        if(pos==60&&i32(56)!=u16(6)) { resync(now);return; }
        if(pos<32||pos!=length)return;
        pos=0;
        int module=u16(8),id=i32(20),slot=module-(id==DCH?163:id==SERVING?167:id==STATE?173:id==ANTENNA?370:186);
        if(slot!=0&&slot!=1)return; // 16562 of module 167 carries no RRC state.
        if(id==DCH)dedicated(slot,now);
        else if(id==SERVING)serving(slot);
        else if(id==STATE) { if(u8(60)==4)state[slot]=u8(61); }
        else if(id==ANTENNA)received(slot,now);
        else counters(id,hspa[slot],now);
        if(id==SERVING&&cell[slot]!=null&&cell[slot].at==0) { cell[slot].at=now;row(slot,now); }
    }
    /** The true head may begin inside a false one: the bytes after it are read again. */
    private void resync(long now) {
        byte[] rest=java.util.Arrays.copyOfRange(frame,1,pos);
        pos=0;
        for(byte b:rest)accept(b&255,now);
    }

    private static boolean level(double rscp,double ecno) { return rscp<=-20&&rscp>=-140&&ecno<=0&&ecno>=-40; }

    private void dedicated(int slot,long now) {
        Cell c=null;
        List<Near> all=new ArrayList<>();
        for(int i=0,n=Math.min(32,u8(62));i<n;i++) {
            int o=64+84*i;
            Near q=new Near();
            q.uarfcn=u16(o);q.psc=u16(o+2);q.rscp=i32(o+4);q.ecno=i32(o+8);q.active=u8(o+12)==0;
            if(q.uarfcn==0||q.uarfcn>16383||q.psc>511||!level(q.rscp,q.ecno))continue;
            all.add(q);
            if(c!=null||!q.active)continue;
            c=new Cell();
            c.dch=true;c.uarfcn=q.uarfcn;c.psc=q.psc;c.rscp=q.rscp;c.ecno=q.ecno;c.band=band(u8(o+13));
            int rssi=i32(o+16);if(rssi<-20&&rssi>-130)c.rssi=rssi;
            identity(c,i32(o+20),u16(o+26),u16(o+28),u16(o+50),u8(o+52));
            uplink(c,u16(o+78));
        }
        if(c==null)return;
        c.cells.addAll(all);
        if(u8(61)==1&&frame[60]>=-60&&frame[60]<=33)c.txDbm=frame[60];
        c.at=now;cell[slot]=c;row(slot,now);
    }
    private void serving(int slot) {
        Cell c=new Cell();
        c.uarfcn=u16(62);c.psc=u16(64);c.rscp=i32(80)/4096.;c.ecno=i32(84)/4096.;
        if(c.uarfcn==0||c.uarfcn>16383||c.psc>511||!level(c.rscp,c.ecno))return;
        c.band=band(u8(91));
        int rssi=i32(92);if(rssi<-20&&rssi>-130)c.rssi=rssi;
        int mcc=100*u8(110)+10*u8(111)+u8(112),mnc=u8(115)>9?10*u8(113)+u8(114):100*u8(113)+10*u8(114)+u8(115);
        identity(c,i32(96),u8(109)>0&&u8(110)<10?mcc:0,mnc,u8(146)==1?u16(148):NONE,u8(150)==1?u8(151):NONE);
        uplink(c,u16(186));
        Near q=new Near();q.uarfcn=c.uarfcn;q.psc=c.psc;q.rscp=c.rscp;q.ecno=c.ecno;q.active=true;c.cells.add(q);
        cell[slot]=c;
        Broadcast b=new Broadcast();
        b.uarfcn=c.uarfcn;b.psc=c.psc;b.qualMin=frame[67];b.rxLevMin=frame[68];b.srxlev=i32(72)/4096.;b.squal=i32(76)/4096.;
        if(frame[182]>=-10&&frame[182]<=50)b.cpichDbm=frame[182];
        if(frame[183]>=-110&&frame[183]<=-70)b.interference=frame[183];
        if(u8(152)==1&&u8(154)==16)b.ura=u8(155)<<8|u8(156);
        broadcast[slot]=b;
    }
    private static int band(int v) { return v>=1&&v<=26?v:NONE; }
    private static void uplink(Cell c,int v) { if(v>0&&v<=16383)c.uarfcnUl=v; }
    private static void identity(Cell c,int cid,int mcc,int mnc,int lac,int rac) {
        if(cid>0&&cid<1<<28)c.cid=cid;
        if(mcc>=200&&mcc<=799&&mnc<=999) { c.mcc=mcc;c.mnc=mnc; }
        if(lac!=NONE&&lac>0&&lac<0xfffe)c.lac=lac;
        c.rac=rac;
    }
    private void counters(int id,Hspa h,long now) {
        if(i32(60)!=1)return;
        if(id==DOWNLINK) {
            int bits=i32(64),sent=i32(84),fresh=i32(92);
            if(bits<0||bits>84000000||sent<0||sent>4000||fresh<0||fresh>4000)return;
            h.dlAt=now;h.dl=bits;h.sent=sent;h.fresh=fresh;
        } else {
            int bits=i32(76),blocks=i32(96),ack=i32(172),nack=i32(176);
            if(bits<0||bits>23000000||blocks<0||blocks>4000||ack<0||ack>4000||nack<0||nack>4000)return;
            h.ulAt=now;h.ul=bits;h.blocks=blocks;h.ack=ack;h.nack=nack;
        }
    }
    private void received(int slot,long now) {
        if(u8(60)!=1)return;
        Antennas a=new Antennas();
        a.at=now;a.dpcch=i16(70);a.headroom=i16(82);
        for(int i=0;i<2;i++) { a.rscp[i]=i16(86+2*i);a.rssi[i]=i16(90+2*i); }
        if(a.rscp[0]>-20||a.rscp[0]<-140)return;
        if(a.rscp[1]>-20||a.rscp[1]<-140)a.rscp[1]=NONE;
        if(a.dpcch<-60||a.dpcch>33||a.headroom<-60||a.headroom>90)a.dpcch=a.headroom=NONE;
        if(level(i16(64),i16(66))) { a.best=i16(64);a.ecno=i16(66);a.band=band(i16(62));int r=i16(68);if(r<-20&&r>-130)a.carrier=r; }
        antennas[slot]=a;
        if(now-antennaRow[slot]<1000&&now>=antennaRow[slot])return;
        antennaRow[slot]=now;
        begin("umts_em_antennas",slot,now).append(",\"rscp\":[").append(a.rscp[0]).append(',').append(a.rscp[1]==NONE?"null":a.rscp[1]).append(']');
        if(a.dpcch!=NONE)pending.append(",\"dpcchDbm\":").append(a.dpcch).append(",\"headroomDb\":").append(a.headroom);
        pending.append("}\n");
    }

    private void row(int slot,long now) {
        if(now-cellRow[slot]<1000&&now>=cellRow[slot])return;
        cellRow[slot]=now;
        Cell c=cell[slot];
        begin("umts_em_cell",slot,now).append(",\"dch\":").append(c.dch).append(",\"uarfcn\":").append(c.uarfcn).append(",\"psc\":").append(c.psc)
            .append(",\"rscpDbm\":").append(tenth(c.rscp)).append(",\"ecnoDb\":").append(tenth(c.ecno));
        if(c.rssi!=NONE)pending.append(",\"rssiDbm\":").append(c.rssi);
        if(c.txDbm!=NONE)pending.append(",\"txDbm\":").append(c.txDbm);
        if(state(slot)!=null)pending.append(",\"rrc\":\"").append(state(slot)).append('"');
        Broadcast b=broadcast(slot);
        if(!c.dch&&b!=null) {
            pending.append(",\"qQualMin\":").append(b.qualMin).append(",\"qRxLevMin\":").append(b.rxLevMin);
            if(b.interference!=NONE)pending.append(",\"ulInterferenceDbm\":").append(b.interference);
        }
        if(c.cells.size()>1) {
            pending.append(",\"cells\":[");
            for(int i=0;i<c.cells.size();i++) {
                Near q=c.cells.get(i);
                pending.append(i==0?"":",").append("{\"uarfcn\":").append(q.uarfcn).append(",\"psc\":").append(q.psc).append(",\"rscp\":").append(tenth(q.rscp))
                    .append(",\"ecno\":").append(tenth(q.ecno)).append(",\"active\":").append(q.active).append('}');
            }
            pending.append(']');
        }
        pending.append("}\n");
    }
    private static double tenth(double v) { return Math.round(v*10)/10.; }
    private StringBuilder begin(String name,int slot,long now) {
        return pending.append("{\"source\":\"%SRC%.").append(name).append("\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now);
    }
    void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));
        pending.setLength(0);
    }

    private int u8(int o) { return frame[o]&255; }
    private int u16(int o) { return u8(o)|u8(o+1)<<8; }
    private int i16(int o) { return (short)u16(o); }
    private int i32(int o) { return u16(o)|u16(o+2)<<16; }
}
