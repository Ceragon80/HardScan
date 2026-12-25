package dev.hardscan.radio;

import java.util.Arrays;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Scheduling, delays, sleep, antennas and timers of the 5G leg from the native records of the modem; docs/nr-detail-281.md.
 * Offsets are bits after the version byte. Numbers of one second unless said otherwise.
 */
final class NrDetail {
    private static final int NONE=RadioState.NONE;
    private static final long FRESH=NrNative.FRESH;
    static final class Ant { int index,rsrp;int power=NONE; }
    static final class Beam { int pci,index,rsrp,sinr;long at;final int[] rx=new int[4]; }

    /** Slots between the grant and the data, and between the data and its answer: medians of the last second. */
    int k0=NONE,k1=NONE,k2=NONE,symDl=NONE,symUl=NONE;long schedAt;
    /** Uplink: grants, those that repeat a block, bytes given and used, requests, repeated requests, buffer in bytes (the most). */
    int grants=NONE,again=NONE,requests=NONE,requestsAgain=NONE;long given,used,buffer;long upAt;
    private int gr,ag,sr,sa;private long gb,ub,bf,from=-1;
    /** Waiting of a packet in the PDCP of the phone, ms: mean and most of the last second, most since the start; packets thrown away. */
    int waitMean=NONE,waitMost=NONE,waitTop;long waitAt,sent,thrown;
    /** Packets sent since the start through LTE, 5G and both. */
    final long[] legs=new long[3];
    private long bearers;
    /** Sleep. Times in ms, −1 not set. */
    boolean drxKnown,drx;int onMs=-1,on32=-1,inactivity=-1,cycle=-1,shortCycle=-1;
    Ant[] antennas=new Ant[0];long antAt;
    int temperature=NONE;long tempAt;
    int mpr=NONE,ampr=NONE;long mprAt;
    /** Limits of the radio link failure. */
    int n310=NONE,n311=NONE,t310=NONE;
    /** The last addition of the leg, ms from the command to its end; the last timer that ran out. */
    int addMs=NONE;String expired;
    /** Receive paths Rx0 … Rx3: RSRP and SNR on the reference signal, 0x9033; RSSI, 0x9021. NONE = path is off. */
    final int[][] paths={{NONE,NONE,NONE,NONE},{NONE,NONE,NONE,NONE},{NONE,NONE,NONE,NONE}};
    private final long[] pathsAt=new long[2];
    private int t304=NONE;
    private final TreeMap<Integer,Beam> beams=new TreeMap<>();

    private static final String[] TIMERS={"T300","T301","T302","T304","T311","T319","T320","T321","T325","T380","T390","T304 SCG"};

    static boolean reads(int code) {
        switch(code) { case 0x9028:case 0x9085:case 0x9590:case 0x90d7:case 0x90d9:case 0x9588:case 0x9013:case 0x9025:case 0x9037:case 0x9616:case 0x9606:case 0x9022:case 0x9033:case 0x9021:return true;default:return false; }
    }
    void read(int code,int v,int bits,NrNative x,int slot,RadioEvents events,long now) {
        switch(code) {
            case 0x9028:if(v==3&&bits>=184) {
                boolean up=x.n(24,13)+x.n(37,13)>0,down=x.n(56,13)+x.n(69,13)>0;
                k2=up?x.n(50,6):NONE;symUl=up?x.n(138,4):NONE;k0=down?x.n(82,6):NONE;k1=down?x.n(88,6):NONE;symDl=down?x.n(142,4):NONE;schedAt=now;
            } break;
            case 0x9085:if(v==4&&bits>=344) {
                roll(now);
                int all=x.n(1,12);gr+=all;ag+=(int)Math.max(0,all-x.u(216,32));gb+=x.u(152,32);ub+=x.u(184,32);bf=Math.max(bf,x.u(312,32));
            } break;
            case 0x9590:if(v==2&&bits>=24) { roll(now);sr++;if(x.n(16,8)>1)sa++; } break;
            case 0x90d7:if(v==4) {
                int count=x.n(0,8);
                if(count<1||count>37||(bits-56)/count<1056)break;
                int size=(bits-56)/count,most=0,mean=0;
                for(int i=0;i<count;i++) {
                    int o=56+i*size;if(x.u(o,32)<36)bearers|=1L<<x.n(o,32);long a=x.u(o+928,32),b=x.u(o+960,32);
                    sent+=x.u(o+224,32);thrown+=x.u(o+320,32);
                    if(a<=b&&b<600000&&b>=most) { most=(int)b;mean=(int)a; }
                }
                waitMean=mean;waitMost=most;waitTop=Math.max(waitTop,most);waitAt=now;
            } break;
            case 0x90d9:if(v==1) {
                int count=x.n(0,8);
                // Only the uplink is written here. Under load some records are a stale buffer: 130 entries where 20 are the most,
                // or a tail that was never filled. An entry counts only for a bearer the PDCP has just named.
                if(count<=20&&24+96*count<=bits)for(int i=0;i<count;i++) {
                    int o=24+96*i,bearer=x.n(o+1,8),leg=x.n(o+9,2);
                    if(x.n(o+11,21)!=0||x.n(o+80,16)!=0||bearer>35)break;
                    if(x.n(o,1)==0&&leg<3&&(bearers>>bearer&1)!=0)legs[leg]+=x.n(o+64,16);
                }
            } break;
            case 0x9588:if(v==5&&bits>=248) {
                drxKnown=true;drx=x.n(56,8)==1;
                boolean ms=x.n(88,8)==1;int on=x.n(104,16);
                onMs=drx&&ms?on:-1;on32=drx&&!ms?on:-1;inactivity=drx?x.n(152,16):-1;cycle=drx?x.n(200,16):-1;
                shortCycle=drx&&x.n(120,8)==1?x.n(136,16):-1;
            } break;
            case 0x9013:if(v==5&&bits>=408&&x.n(24,2)>0&&x.n(27,4)==0) {
                java.util.List<Ant> l=new java.util.ArrayList<>();
                for(int i=0;i<5;i++) {
                    int o=88+64*i,level=x.s(o+32,16);
                    if(x.n(o+16,1)==0||level< -160||level> -20)continue;
                    Ant a=new Ant();a.index=x.n(o+25,7);a.rsrp=level;int p=x.s(o,8);a.power=p==-128?NONE:p;l.add(a);
                }
                l.sort((a,b)->a.index-b.index);antennas=l.toArray(new Ant[0]);antAt=now;
            } break;
            case 0x9025:if(v==6&&bits>=200) { int t=x.s(184,16);if(t>-50&&t<150) { temperature=t;tempAt=now; } } break;
            case 0x9037:if(v==4&&bits>=152&&x.n(42,3)==0) { int a=x.s(120,16),b=x.s(136,16);if(a>=0&&a<40&&b>=0&&b<40) { mpr=a;ampr=b;mprAt=now; } } break;
            case 0x9616:if(v==1&&bits>=56) { n310=x.n(8,8);n311=x.n(16,8);t310=x.n(24,32); } break;
            case 0x9606:if(v==4&&bits>=56) {
                int name=x.n(0,8),state=x.n(8,8);long left=x.u(24,32);
                if(name==11&&state==3)t304=(int)Math.min(left,60000);
                else if(name==11&&state==1&&t304!=NONE&&left<=t304) { addMs=t304-(int)left;t304=NONE; }
                if(state==2) {
                    expired=name<TIMERS.length?TIMERS[name]:"таймер "+name;
                    if(name<=5||name==11)if(events!=null)events.lte.add(now,slot,"NR "+expired+" Expired Failure","");
                }
            } break;
            case 0x9022:if(v==4) {
                int count=x.n(10,5),pci=x.n(0,10);
                if(pci>1007||count>20||24+192*count>bits||x.n(16,4)!=0)break;
                for(int i=0;i<count;i++) {
                    int o=24+192*i,level=x.s(o+144,16),q=x.s(o+64,16),index=x.n(o+160,8);
                    if(level< -160||level> -20||q< -30||q>50||index>63)continue;
                    Beam b=new Beam();b.pci=pci;b.index=index;b.rsrp=level;b.sinr=q;b.at=now;
                    for(int k=0;k<4;k++)b.rx[k]=x.s(o+80+16*k,16);
                    beams.put(pci*64+index,b);
                }
                if(beams.size()>64)beams.values().removeIf(b->now-b.at>FRESH);
            } break;
            case 0x9033:if(v==3) {
                int count=x.n(10,5);
                if(count<1||count>20||56+160*count>bits||x.n(16,4)!=0||x.n(0,10)>1007)break;
                int o=56+160*(count-1);
                for(int i=0;i<4;i++) {
                    int level=x.s(o+80+16*i,16),q=x.s(o+16*i,16);
                    boolean on=level>=-150&&level<=-20;
                    paths[0][i]=on?level:NONE;paths[1][i]=on&&q>=-30&&q<=60?q:NONE;
                }
                pathsAt[0]=now;
            } break;
            case 0x9021:if(v==6&&bits>=104&&x.n(1,4)==0) {
                for(int i=0;i<4;i++) { int level=x.s(40+16*i,16);paths[2][i]=level>=-150&&level<=-10?level:NONE; }
                pathsAt[1]=now;
            } break;
            default:
        }
    }
    /** Counters of a full second, so that one record does not look like a second. */
    private void roll(long now) {
        if(from<0||now<from||now-from>FRESH) { from=now;clear(); }
        else if(now-from>=1000) { grants=gr;again=ag;requests=sr;requestsAgain=sa;given=gb;used=ub;buffer=bf;upAt=now;from=now;clear(); }
    }
    private void clear() { gr=ag=sr=sa=0;gb=ub=bf=0; }

    /** The leg is gone: what was measured on it is no longer true, the sums stay. */
    void drop() {
        k0=k1=k2=symDl=symUl=grants=again=requests=requestsAgain=waitMean=waitMost=temperature=mpr=ampr=n310=n311=t310=NONE;
        for(int[] a:paths)java.util.Arrays.fill(a,NONE);
        drxKnown=drx=false;antennas=new Ant[0];beams.clear();from=-1;
    }
    NrDetail copy(long now) {
        NrDetail o=new NrDetail();
        if(now-schedAt<=FRESH) { o.k0=k0;o.k1=k1;o.k2=k2;o.symDl=symDl;o.symUl=symUl; }
        if(now-upAt<=FRESH) { o.grants=grants;o.again=again;o.requests=requests;o.requestsAgain=requestsAgain;o.given=given;o.used=used;o.buffer=buffer; }
        if(now-waitAt<=FRESH) { o.waitMean=waitMean;o.waitMost=waitMost; }
        o.waitTop=waitTop;o.sent=sent;o.thrown=thrown;System.arraycopy(legs,0,o.legs,0,3);
        o.drxKnown=drxKnown;o.drx=drx;o.onMs=onMs;o.on32=on32;o.inactivity=inactivity;o.cycle=cycle;o.shortCycle=shortCycle;
        if(now-antAt<=FRESH)o.antennas=antennas;
        for(int k=0;k<3;k++)if(now-pathsAt[k/2]<=FRESH)System.arraycopy(paths[k],0,o.paths[k],0,4);
        if(now-tempAt<=FRESH)o.temperature=temperature;
        if(now-mprAt<=FRESH) { o.mpr=mpr;o.ampr=ampr; }
        o.n310=n310;o.n311=n311;o.t310=t310;o.addMs=addMs;o.expired=expired;
        for(java.util.Map.Entry<Integer,Beam> e:beams.entrySet())if(now-e.getValue().at<=FRESH)o.beams.put(e.getKey(),e.getValue());
        return o;
    }
    /** Of this cell, the strongest first. */
    java.util.List<Beam> beams(int pci) {
        java.util.List<Beam> l=new java.util.ArrayList<>();
        for(Beam b:beams.values())if(b.pci==pci)l.add(b);
        l.sort((a,b)->b.rsrp-a.rsrp);return l;
    }
    String json() {
        StringBuilder b=new StringBuilder();
        Object[] all={"k0",k0,"k1",k1,"k2",k2,"ulGrants",grants,"ulRetx",again,"sr",requests,"srRepeat",requestsAgain,"waitMs",waitMean,"waitMaxMs",waitMost,"tempC",temperature,"mpr",mpr,"ampr",ampr,"addMs",addMs};
        for(int i=0;i<all.length;i+=2)if((Integer)all[i+1]!=NONE)b.append(",\"").append(all[i]).append("\":").append(all[i+1]);
        if(grants!=NONE)b.append(",\"givenBytes\":").append(given).append(",\"usedBytes\":").append(used).append(",\"bufferBytes\":").append(buffer);
        if(legs[0]+legs[1]+legs[2]>0)b.append(",\"ulPacketsLteNrBoth\":").append(Arrays.toString(legs).replace(" ",""));
        if(drxKnown)b.append(",\"drxCycleMs\":").append(cycle);
        if(antennas.length>0) {
            b.append(",\"antennas\":[");
            for(int i=0;i<antennas.length;i++)b.append(i==0?"":",").append("[").append(antennas[i].index).append(',').append(antennas[i].rsrp).append(',').append(antennas[i].power==NONE?"null":""+antennas[i].power).append(']');
            b.append(']');
        }
        return b.toString();
    }
    String on() { return onMs>=0?onMs+" ms":on32>=0?String.format(Locale.ROOT,"%.1f ms",on32/32.):"-"; }
}
