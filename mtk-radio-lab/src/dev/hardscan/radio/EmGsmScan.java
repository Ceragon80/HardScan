package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * GSM frames of the modem's engineering mode (EM), offsets from the layout of the phone's own firmware. Module
 * "101" at 16 is common; the source module at 8 tells the stack: RR 273/274, GSM L1 374/375.
 * 16479 measurements and cell table (2 s), 16557 antennas (1 s), 16558 level and C/I of the bursts (24 ms),
 * 16478 radio link counter, 16473 cell selection, 16847 speech codec, 16546 PDP context of NSAPI 5,
 * 16515 packet mobility of 2G and 3G: its timers equal those of the Routing Area Update Accept.
 */
final class EmGsmScan {
    private static final int MEAS=16479, ANTENNA=16557, BURST=16558, LINK=16478, SELECT=16473, SPEECH=16847, PDP=16546, MOBILITY=16515, LU=16517, RAU=16518;
    /** RR state of a call or of signalling on a dedicated channel. */
    static final int DEDICATED=6;
    static final long FRESH_MS=10000;
    private static final int[][] FRAMES={{MEAS,944},{ANTENNA,180},{BURST,84},{LINK,72},{SELECT,68},{SPEECH,64},{PDP,504},{MOBILITY,120},{LU,72},{RAU,72}};
    private final byte[] frame=new byte[944];
    private int pos,length;
    private final StringBuilder pending=new StringBuilder();

    /** shift: of the cell's frames against the serving cell, in eighths of a bit, 10000 a frame; −1 until the BSIC is read. */
    static final class Cell { int arfcn,bsic=-1,ci=-1;long shift=-1;int c1=RadioState.NONE,c2=RadioState.NONE;double dbm; }
    static final class Meas {
        long at;
        int state,arfcn,bsic,band,ta=-1,txLevel=-1,txDbm=RadioState.NONE,qFull=-1,qSub=-1;
        /** The network paused the downlink in silence; only on a dedicated channel. */
        Boolean dtx;
        /** NaN until measured. */
        double full=Double.NaN,sub=Double.NaN,bcch=Double.NaN;
        int c1=RadioState.NONE,c2=RadioState.NONE;
        final List<Cell> cells=new ArrayList<>();
        boolean dedicated() { return state==DEDICATED; }
    }
    /** Two receive paths of the same bursts; NSG calls them time slots 0 and 1. */
    static final class Burst { long at;int arfcn;final int[] rx=new int[2];final double[] ci=new double[2]; }
    static final class Link { long at;int max,current; }
    /** BS_PA_MFRMS 2 … 9 of the highest value 90 / BS_PA_MFRMS; 0 when the value is not one of these. */
    static int pagingPeriod(int max) { for(int n=2;n<=9;n++)if(max==(90+n/2)/n)return n;return 0; }
    /**
     * Blocks the phone did not read, from the steps of the counter: 4 down for a paging block, 1 down for a SACCH block
     * (TS 45.008 5.2, 6.5). At its highest value the counter stands still and every block is good.
     */
    static final class Loss {
        static final long WINDOW=60000;
        long since;boolean dedicated;long emptied=-1;final java.util.ArrayDeque<Long> at=new java.util.ArrayDeque<>();
        void step(int from,int to,long now) {
            for(int i=dedicated?from-to:(from-to+3)/4;i>0;i--)at.addLast(now);
            if(to==0&&from>0)emptied=now;
        }
        /** {lost, all} of the last minute after the given time, block of the given length in ms; null while there are too few. */
        int[] of(long from,double block,long now) {
            long begin=Math.max(Math.max(since,from),now-WINDOW);
            while(!at.isEmpty()&&now-at.peekFirst()>WINDOW)at.removeFirst();
            int all=(int)Math.round((now-begin)/block),lost=0;
            for(long x:at)if(x>=begin)lost++;
            return all<5?null:new int[]{Math.min(lost,all),all};
        }
    }
    static final class Select { long at;int crh,txLevel,accessMin;boolean neci; }
    static final class Speech { long at;int ul,dl; }
    static final class Pdp { String apn,ip;final int[] qos=new int[10]; }

    final Meas[] meas=new Meas[2];
    final Burst[] burst=new Burst[2];
    final Loss[] loss=new Loss[2];
    final Link[] link=new Link[2];
    /** Time and level at both receive antennas, dBm. */
    final long[][] antennas=new long[2][];
    /** Signal to noise and power of the serving channel, also in a transfer of data, where 16558 does not come. */
    static final class Path { long at;double snr=Double.NaN;int txDbm=RadioState.NONE,cut=RadioState.NONE; }
    final Path[] path=new Path[2];
    final Select[] select=new Select[2];
    final Pdp[] pdp=new Pdp[2];
    /**
     * READY timer, s; periodic update, min; of the last registration in 2G or 3G. The network operation mode of
     * the frame says 3 where the system information says II, so it is not taken.
     */
    final int[][] mobility=new int[2][];
    /** Registrations of 2G and 3G counted by the modem since it started: attempts, good, failed. */
    final int[][] located=new int[2][],routed=new int[2][];
    final GsmWatch[] watch={new GsmWatch(),new GsmWatch()};
    Speech speech;
    private final long[] burstRow=new long[2];
    private String lastSpeech="";

    static boolean fresh(long at,long now) { return at>0&&now>=at&&now-at<=FRESH_MS; }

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
            for(int[] f:FRAMES)known|=f[0]==u32(20)&&f[1]==length;
            if(!known||u32(16)!=101||u32(24)!=length-52||u32(28)!=0) { resync(now);return; }
        }
        if(pos==60&&u32(56)!=u16(6)) { resync(now);return; }
        if(pos<32||pos!=length)return;
        pos=0;
        int module=u16(8);
        switch(u32(20)) {
            case MEAS: { int s=module-273;if(s==0||s==1)measured(s,now);break; }
            case LINK: { int s=module-273;if(s==0||s==1)link(s,now);break; }
            case SELECT: { int s=module-273;if(s==0||s==1)select(s,now);break; }
            case ANTENNA: { int s=module-374;if(s==0||s==1)antennas(s,now);break; }
            case BURST: { int s=module-374;if(s==0||s==1)burst(s,now);break; }
            case PDP: { int s=module-307;if(s==0||s==1)pdp[s]=context();break; }
            case MOBILITY: { int s=module-353;if(s==0||s==1)mobility[s]=new int[]{u16(60),u16(62),u8(116)};break; }
            case LU: { int s=module-353;if(s==0||s==1)located[s]=counted("gsm_em_lu",s,located[s],now);break; }
            case RAU: { int s=module-353;if(s==0||s==1)routed[s]=counted("gsm_em_rau",s,routed[s],now);break; }
            default: speech(now);
        }
    }
    static String timer(int[] m,int i) { return m==null||m[i]==0||m[i]==65535?"-":m[i]+(i==0?" s":" min"); }
    private int[] counted(String name,int s,int[] old,long now) {
        int[] n={u16(60),u16(62),u16(64)};
        if(n[1]+n[2]>n[0])return old;
        if(!java.util.Arrays.equals(n,old))row(name,s,now).append(",\"attempts\":").append(n[0]).append(",\"ok\":").append(n[1]).append(",\"failed\":").append(n[2])
            .append(",\"type\":").append(u8(66)).append(",\"status\":").append(u8(67)).append(",\"cause\":").append(u8(68)).append("}\n");
        return n;
    }
    /** The true head may begin inside a false one: the bytes after it are read again. */
    private void resync(long now) {
        byte[] rest=java.util.Arrays.copyOfRange(frame,1,pos);
        pos=0;
        for(byte b:rest)accept(b&255,now);
    }

    private void measured(int s,long now) {
        Meas m=new Meas();
        m.at=now;m.state=u8(60);m.arfcn=u16(62);m.bsic=u8(64);m.band=u8(65);
        if(m.arfcn>1023||m.bsic>63||m.arfcn==0&&m.bsic==0&&m.band==0) { meas[s]=null;return; } // All zero while the SIM is not in GSM.
        m.sub=level(68);m.bcch=level(72);m.full=level(764);
        if(Double.isNaN(m.sub))m.full=Double.NaN;
        if(u8(761)<=63)m.ta=u8(761);
        if(u16(762)<=31)m.txLevel=u16(762);
        if(u16(770)<=39)m.txDbm=u16(770);
        if(u8(767)<=7)m.qSub=u8(767);
        if(u8(768)<=7)m.qFull=u8(768);
        if(m.dedicated()&&u8(772)==1&&u8(780)<=1)m.dtx=u8(780)==1;
        boolean idle=!m.dedicated(); // In a dedicated state C1 and C2 are not calculated: −1 and zeros in the frame.
        if(idle&&!Double.isNaN(m.sub)) { m.c1=criterion(78);m.c2=criterion(80); }
        int n=Math.min(32,u8(84));
        for(int i=0;i<n;i++) {
            double v=level(150+2*i);
            if(Double.isNaN(v)||u16(86+2*i)>1023)continue;
            Cell c=new Cell();
            c.arfcn=u16(86+2*i);c.dbm=v;
            if(u8(278+i)<=63)c.bsic=u8(278+i);
            if(c.bsic>=0) {
                long frames=u32(312+4*i),bits=u32(440+4*i);
                if(u8(246+i)!=0&&frames>=0&&frames<HYPERFRAME&&bits>=0&&bits<FRAME)c.shift=frames*FRAME+bits;
                int ci=u16(844+2*i);
                if(ci>0&&ci<65535)c.ci=ci;
            }
            if(idle&&c.bsic>=0) { c.c1=criterion(568+2*i);c.c2=criterion(632+2*i); }
            m.cells.add(c);
        }
        meas[s]=m;
        if(idle)watch[s].serving(m.arfcn,m.bsic,m.sub,now);
        StringBuilder b=row("gsm_em_meas",s,now).append(",\"state\":").append(m.state).append(",\"arfcn\":").append(m.arfcn).append(",\"bsic\":").append(m.bsic);
        if(!Double.isNaN(m.sub))b.append(",\"rxlevFullDbm\":").append(m.full).append(",\"rxlevSubDbm\":").append(m.sub);
        if(m.qSub>=0)b.append(",\"rxqualFull\":").append(m.qFull).append(",\"rxqualSub\":").append(m.qSub);
        if(m.txDbm!=RadioState.NONE)b.append(",\"txDbm\":").append(m.txDbm).append(",\"txLevel\":").append(m.txLevel);
        if(m.ta>=0)b.append(",\"ta\":").append(m.ta);
        if(m.c1!=RadioState.NONE)b.append(",\"c1\":").append(m.c1).append(",\"c2\":").append(m.c2);
        b.append(",\"cells\":[");
        for(int i=0;i<m.cells.size();i++) {
            Cell c=m.cells.get(i);
            b.append(i==0?"":",").append("{\"arfcn\":").append(c.arfcn).append(",\"dbm\":").append(c.dbm);
            if(c.bsic>=0)b.append(",\"bsic\":").append(c.bsic);
            if(c.ci>=0)b.append(",\"cid\":").append(c.ci);
            if(c.shift>=0)b.append(",\"shiftEighthBits\":").append(c.shift);
            if(c.c1!=RadioState.NONE)b.append(",\"c1\":").append(c.c1).append(",\"c2\":").append(c.c2);
            b.append('}');
        }
        b.append("]}\n");
    }
    /** A TDMA frame is 1250 bits; the frame number runs 26·51·2048. */
    static final int FRAME=10000,HYPERFRAME=2715648;
    /** "+5 к., −0.2 бит": whole frames nearest to the shift and the rest. */
    static String shift(long v) {
        if(v>FRAME*(long)HYPERFRAME/2)v-=FRAME*(long)HYPERFRAME;
        long frames=Math.floorDiv(v+FRAME/2,(long)FRAME);double bits=(v-frames*FRAME)/8.0;
        return (frames<0?"−":"+")+Math.abs(frames)+" к., "+(bits<0?"−":"+")+String.format(java.util.Locale.ROOT,"%.1f",Math.abs(bits))+" бит";
    }
    /** C1 and C2 in quarter dB: the serving cell at −65 dBm gives 160, NSG shows 40; all ones = not calculated. */
    private int criterion(int o) { int v=s16(o);return v==-1?RadioState.NONE:(int)Math.round(v/4.0); }
    /** Quarter dBm; −250, zero and a quarter stand for "not measured". */
    private double level(int o) { double v=s16(o)/4.0;return v<-120||v>-10?Double.NaN:v; }

    private void burst(int s,long now) {
        if(u8(60)!=1||u16(62)>1023)return;
        Burst b=new Burst();
        b.at=now;b.arfcn=u16(62);
        for(int i=0;i<2;i++) {
            int rx=s16(66+2*i),ci=u32(72+4*i);
            b.rx[i]=rx<-10&&rx>=-120?rx:RadioState.NONE;
            b.ci[i]=b.rx[i]==RadioState.NONE||ci<-64*30||ci>64*60?Double.NaN:ci/64.0;
        }
        burst[s]=b;
        if(now-burstRow[s]<450&&now>=burstRow[s])return;
        burstRow[s]=now;
        StringBuilder t=row("gsm_em_bursts",s,now).append(",\"arfcn\":").append(b.arfcn);
        for(int i=0;i<2;i++)if(b.rx[i]!=RadioState.NONE) {
            t.append(",\"rx").append(i).append("Dbm\":").append(b.rx[i]);
            if(!Double.isNaN(b.ci[i]))t.append(",\"ci").append(i).append("Db\":").append(Math.round(b.ci[i]*10)/10.0);
        }
        t.append("}\n");
    }
    /** For the journal only. The SNR is in 1/64 dB and agrees with C/I of the bursts in a call; on a packet channel it jumps up to 58 dB, so it is not shown as C/I. */
    private void antennas(int s,long now) {
        if(u8(60)!=1)return;
        if(s16(82)>=-120&&s16(82)<=-20&&s16(84)>=-120&&s16(84)<=-20)antennas[s]=new long[]{now,s16(82),s16(84)};
        Path p=path[s]=new Path();p.at=now;
        // 1/64 dB. On a strong signal the noise of the estimate goes to zero and values up to 186 dB come: 40 stands for «clean».
        int snr=(int)u32(68);
        if(snr!=0&&snr>-64*30)p.snr=Math.min(40,snr/64.);
        // The first of eight is the antenna in use; 43 and −1 stand for no power.
        int full=s16(114),power=s16(130),cut=(int)u32(148);
        if(full>0&&full<=39&&cut>=0&&cut<=20&&power==full-cut) { p.txDbm=power;p.cut=cut; }
        row("gsm_em_antennas",s,now).append(",\"active\":").append(u8(72)).append(",\"rx0Dbm\":").append(s16(82)).append(",\"rx1Dbm\":").append(s16(84))
            .append(",\"snrRaw\":").append(s16(98)).append(",\"txDbm\":").append(s16(130)).append(",\"txCutDb\":").append(cut).append("}\n");
    }
    private void link(int s,long now) {
        int max=u16(60),current=u16(62);
        if(max<4||max>64||current>max)return;
        Link l=link[s],k=new Link();
        k.at=now;k.max=max;k.current=current;link[s]=k;
        // The limit of a channel is a multiple of 4 (RADIO-LINK-TIMEOUT 4 … 64), 90 / BS_PA_MFRMS never is.
        if(l==null||l.max!=max||now<l.at) { Loss n=loss[s]=new Loss();n.since=now;n.dedicated=pagingPeriod(max)==0; }
        else loss[s].step(l.current,current,now);
        if(l==null||l.max!=max||l.current!=current)row("gsm_em_link",s,now).append(",\"max\":").append(max).append(",\"current\":").append(current).append("}\n");
    }
    private void select(int s,long now) {
        if(u8(60)>14||u8(61)>31||u8(62)>63)return;
        Select v=new Select();
        v.at=now;v.crh=u8(60);v.txLevel=u8(61);v.accessMin=u8(62);v.neci=u8(64)==1;
        select[s]=v;
    }
    private void speech(long now) {
        Speech v=new Speech();
        v.at=now;v.ul=u8(60);v.dl=u8(61);
        speech=v.ul==255&&v.dl==255?null:v;
        String t=v.ul+"/"+v.dl;
        if(t.equals(lastSpeech))return;
        lastSpeech=t;
        pending.append("{\"source\":\"%SRC%.em_speech\",\"elapsedMs\":").append(now).append(",\"ul\":").append(v.ul).append(",\"dl\":").append(v.dl).append("}\n");
    }
    static final String[] WB={"6.60","8.85","12.65","14.25","15.85","18.25","19.85","23.05","23.85"};
    /** Codes 3…10, the AMR modes from the fastest: 3 came with "br=12.20" of the modem itself. */
    static final String[] NB={"12.20","10.20","7.95","7.40","6.70","5.90","5.15","4.75"};
    /** Codes 0x20… are the AMR-WB modes in the order of TS 26.201: checked in a call whose assignment allowed three of them.
     *  The AMR order is the other way round: with 12.2, 7.40, 5.90 and 4.75 assigned (1798171785089) exactly 3, 6, 8 and 10
     *  came, always one step of that list at a time, and the DSP names them modes 7, 4, 2 and 0 of TS 26.101. */
    static String codec(int code) {
        if(code>=3&&code<3+NB.length)return "AMR/"+NB[code-3]+" kbps";
        return code>=0x20&&code<0x20+WB.length?"AMR-WB/"+WB[code-0x20]+" kbps":ExpertLte.NA;
    }

    /** APN and address are for the screen only and never get into the journal. */
    private Pdp context() {
        if(u8(60)==0)return null;
        Pdp v=new Pdp();
        StringBuilder a=new StringBuilder();
        for(int o=94,end=194;o<end;) {
            int n=u8(o++);
            if(n==0||n>63||o+n>end)break;
            if(a.length()>0)a.append('.');
            for(int i=0;i<n;i++) { int ch=u8(o++);if(ch<33||ch>126)return null;a.append((char)ch); }
        }
        v.apn=a.length()==0?null:a.toString();
        int any=0;for(int i=0;i<4;i++)any|=u8(71+i);
        if(any!=0&&u8(70)!=0x57)v.ip=u8(71)+"."+u8(72)+"."+u8(73)+"."+u8(74);
        // delay, reliability, peak, precedence, mean, traffic, order of the negotiated QoS; transfer delay after them
        for(int i=0;i<7;i++)v.qos[i]=u8(396+i);
        v.qos[7]=u8(409);
        return v;
    }

    private StringBuilder row(String name,int s,long now) {
        return pending.append("{\"source\":\"%SRC%.").append(name).append("\",\"sim\":").append(s+1).append(",\"elapsedMs\":").append(now);
    }
    void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));
        pending.setLength(0);
    }
    private int u8(int o) { return frame[o]&255; }
    private int u16(int o) { return u8(o)|u8(o+1)<<8; }
    private int s16(int o) { return (short)u16(o); }
    private int u32(int o) { return u16(o)|u16(o+2)<<16; }
}
