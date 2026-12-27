package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Is the 5G on the icon a working one? The answer is a rule with fixed thresholds: does a 5G cell serve now, and which part of
 * the bits of the last ten seconds went through it. Bits are the throughput of LTE
 * and the RLC of 5G, both told by the modem.
 */
final class NrCheck {
    static final int UNKNOWN=-1,NO=0,ICON=1,ICON_IDLE=2,IDLE=3,VIA_LTE=4,PART=5,MOST=6,SA=7,CODES=8;
    static final String[] TEXT={"5G нет","Только значок 5G: данные идут по LTE","Значок 5G без соты 5G, нагрузки нет","5G подключена, нагрузки нет","5G подключена, но данные идут по LTE",
        "5G работает: несёт часть данных","5G работает: несёт основные данные","Самостоятельная сеть 5G (SA)"};
    static final String[] SHORT={"5G нет","Только значок","Значок, без нагрузки","5G без нагрузки","5G есть, данные по LTE","5G: часть данных","5G: основные данные","5G SA"};
    static final int[] COLORS={0xff8a8a8a,0xfff03030,0xffff9020,0xff29b6f6,0xffab47bc,0xff9be01e,0xff18c418,0xff00c8a0};
    /** Why there is no cell of 5G: the network never asked to measure it, it is not heard, it is below the level the network asks for, the network did not add it; no connection. */
    static final int NOT_ASKED=0,NOT_HEARD=1,BELOW=2,NOT_GIVEN=3,REST=4,CAUSES=5;
    static final String[] CAUSE={"сеть не просит искать 5G","сеть просит искать, 5G не слышно","5G слышно, но слабее порога сети","телефон нашёл 5G, сеть не дала","нет передачи, соединения нет"};
    static final String[] CAUSE_SHORT={"Сеть не просит","5G не слышно","5G слабее порога","Сеть не дала","Нет соединения"};
    static final int[] CAUSE_COLORS={0xffab47bc,0xff29b6f6,0xffffc020,0xfff03030,0xff607d8b};
    /** Seconds of the window, and the mean load below which the shares say nothing. */
    private static final int WINDOW=10;
    private static final double LOAD=.1,FEW=.05,HALF=.5;
    /** The leg comes back within half a second at a handover of the anchor. */
    private static final long LEG_MS=2000,STEADY_MS=5000,ICON_MS=10000;
    /** After a connection begins the list of events is still the old one; from the report of a 5G cell to its addition goes under a second. */
    private static final long SETTLE_MS=3000,HEARD_MS=10000;

    static final class View {
        int code=UNKNOWN;
        boolean icon;
        /** Share of 5G in the bits of the window and of the whole recording, 0…1; NaN without a load. */
        double shareDl=Double.NaN,shareUl=Double.NaN,shareAll=Double.NaN,mbps;
        /** Seconds with 5G and all. */
        long with,all;
        int mhz=RadioState.NONE,band=RadioState.NONE;
        /** −1 not known, 0 no, 1 yes. */
        int dss=-1,promised=-1;
        String path;
        /** Why there is no cell of 5G, null = not known; what level the network asks of it. */
        String why,threshold;int cause=UNKNOWN;
        /** Times 5G was joined, the last and the longest, ms; −1 = began before the recording. */
        int legs;
        long legLast=-1,legBest=-1;
        /** Packets sent since the start through 5G and all. */
        long upFive,upAll;
        /** Part of the 5G band given to the phone, %. */
        int bandDl=RadioState.NONE,bandUl=RadioState.NONE;
        boolean works() { return code>=PART; }
    }

    private static final class State {
        final double[][] ring=new double[WINDOW][4];
        int at,filled;
        boolean leg;
        double lte,five;
        long with,all,legAt=-1,since,last=-1,idleAt=-1,heardAt=-1;
        int due=UNKNOWN,told=UNKNOWN;
        String cell="";
        int promised=-1;
        boolean idle;
    }
    private final State[] sims={new State(),new State()};
    private final StringBuilder pending=new StringBuilder();
    private final RadioEvents events;
    NrCheck(RadioEvents events) { this.events=events; }

    // The icon is known to Android only: the screen tells it to the decoder.
    private static final boolean[] icon=new boolean[2];
    private static final long[] iconAt={-1,-1};
    static void icon(int slot,String shown) { synchronized(icon) { icon[slot]=five(shown);iconAt[slot]=System.nanoTime()/1000000; } }
    static boolean five(String shown) { return shown!=null&&shown.startsWith("5G"); }
    private static boolean icon(int slot) { synchronized(icon) { return icon[slot]&&System.nanoTime()/1000000-iconAt[slot]<=ICON_MS; } }

    /** SIB2 of the anchor: does it tell the phone that 5G may be added here (upperLayerIndication, TS 36.331)? */
    synchronized void promise(int slot,int earfcn,int pci,String sib2) {
        if(sib2==null)return;
        State s=sims[slot];
        s.cell=earfcn+"/"+pci;
        s.promised=sib2.contains("upperLayerIndication")?1:sib2.contains("дальше не разобрано")?-1:0;
    }

    synchronized void idle(int slot,boolean idle) { sims[slot].idle=idle; }
    /**
     * The network adds 5G after it has asked the phone to measure it: event B1 or B2 with a frequency of NR (0x7616),
     * so it was before each addition of the recordings and never at an icon alone.
     */
    private static void reason(View o,State s,IcdNative.Radio r,long now) {
        if(s.idle) { s.idleAt=now;s.heardAt=-1;because(o,REST);return; }
        // What was heard before the leg is not heard after it.
        boolean heard=r!=null&&r.near5g!=null&&r.near5g.length>0&&now-r.near5gAt<=HEARD_MS&&r.near5gAt>s.legAt;
        if(!heard)s.heardAt=-1;else if(s.heardAt<0)s.heardAt=r.near5gAt;
        if(r==null||r.events==null||s.idleAt>=0&&now-s.idleAt<SETTLE_MS)return;
        for(IcdNative.Event e:r.events)if(e.rat==4&&(e.type==7||e.type==8)) { o.threshold=e.type==7?e.first:e.second;break; }
        if(o.threshold==null)because(o,NOT_ASKED);
        else if(!heard)because(o,NOT_HEARD);
        else if(below(r.near5g,o.threshold))because(o,BELOW);
        else if(now-s.heardAt>=SETTLE_MS)because(o,NOT_GIVEN);
    }
    private static void because(View o,int cause) { o.cause=cause;o.why=CAUSE[cause]; }
    /** Only against a level of RSRP; cells hold it in quarters of dBm. */
    private static boolean below(int[][] near,String threshold) {
        if(!threshold.endsWith(" дБм"))return false;
        double need;try { need=Double.parseDouble(threshold.substring(0,threshold.length()-4)); } catch(NumberFormatException e) { return false; }
        for(int[] c:near)if(c[2]/4.>=need)return false;
        return true;
    }
    /** Once a second. Rates in Mbit/s, negative when not told. */
    synchronized View second(int slot,RadioState.Sim lte,NrNative.View v,NrScan.View told,long now) { return second(slot,lte,v,told,icon(slot),now); }
    synchronized View second(int slot,RadioState.Sim lte,NrNative.View v,NrScan.View told,boolean icon,long now) {
        State s=sims[slot];
        View o=new View();
        o.icon=icon;
        if(v==null||lte==null||!v.known&&!lte.lte()) { o.code=UNKNOWN;return o; }
        if(now<s.last) { s.filled=0;s.legAt=s.idleAt=s.heardAt=-1;s.last=-1;s.due=UNKNOWN; }
        boolean alone=v.active&&!v.nsa;
        if(v.active)s.legAt=now;
        boolean leg=v.active||s.legAt>=0&&now-s.legAt<=LEG_MS;
        // What went before the leg came or left does not speak of it.
        if(leg!=s.leg) { s.leg=leg;s.filled=0; }
        double[] x=s.ring[s.at];
        x[0]=Math.max(0,lte.lteMbps[0]);x[1]=Math.max(0,lte.lteMbps[1]);
        // RLC, not MAC: three quarters of the MAC bits of an idle 5G leg were padding.
        x[2]=Math.max(0,v.dl[1])/1e6;x[3]=Math.max(0,v.ul[1])/1e6;
        s.at=(s.at+1)%WINDOW;s.filled=Math.min(WINDOW,s.filled+1);
        s.lte+=x[0]+x[1];s.five+=x[2]+x[3];s.all++;if(leg)s.with++;
        double[] sum=new double[4];
        for(int i=0;i<s.filled;i++)for(int k=0;k<4;k++)sum[k]+=s.ring[(s.at-1-i+2*WINDOW)%WINDOW][k];
        double all=sum[0]+sum[1]+sum[2]+sum[3],five=sum[2]+sum[3];
        o.mbps=all/s.filled;
        boolean load=o.mbps>=LOAD;
        if(load) { o.shareDl=share(sum[2],sum[0]);o.shareUl=share(sum[3],sum[1]); }
        if((s.lte+s.five)>=LOAD*WINDOW)o.shareAll=s.five/(s.lte+s.five);
        o.with=s.with;o.all=s.all;
        o.code=alone?SA:leg?!load?IDLE:five<FEW*all?VIA_LTE:five<HALF*all?PART:MOST:!icon?NO:load?ICON:ICON_IDLE;
        long[] legs=v.detail.legs;o.upFive=legs[1]+legs[2];o.upAll=legs[0]+o.upFive;
        if(v.primary()!=null) { o.bandDl=v.primary().dl[3];o.bandUl=v.primary().ul[3]; }
        if(v.config!=null) { o.mhz=v.config.dlMhz;o.band=v.config.band; }
        if(leg&&told!=null) {
            NrScan.Cell c=told.scg;
            if(c!=null) { o.dss=c.crs;if(o.band==RadioState.NONE)o.band=c.band;if(o.mhz==RadioState.NONE&&!Double.isNaN(c.mhz()))o.mhz=(int)c.mhz(); }
            o.path=told.path;
        }
        o.legs=v.legs;o.legLast=v.legLast;o.legBest=v.legBest;
        if(!leg)reason(o,s,lte.icdRadio,now);
        if(s.cell.equals(lte.earfcn+"/"+lte.pci))o.promised=s.promised;
        if(o.code!=s.due) { s.due=o.code;s.since=now; }
        if(o.code!=s.told&&now-s.since>=STEADY_MS) {
            boolean first=s.told==UNKNOWN&&o.code==NO;
            s.told=o.code;
            if(!first) {
                if(events!=null)events.lte.add(now,slot,"5G Check: "+SHORT[o.code],detail(o));
                pending.append("{\"source\":\"%SRC%.nr_check\",\"sim\":").append(slot+1).append(",\"code\":").append(o.code).append(",\"icon\":").append(icon).append(o.cause<0?"":",\"no5g\":"+o.cause)
                    .append(",\"mbps\":").append(String.format(Locale.ROOT,"%.2f",o.mbps)).append(Double.isNaN(o.shareDl)?"":String.format(Locale.ROOT,",\"shareDl\":%.2f",o.shareDl))
                    .append(Double.isNaN(o.shareUl)?"":String.format(Locale.ROOT,",\"shareUl\":%.2f",o.shareUl)).append(",\"elapsedMs\":").append(now).append("}\n");
            }
        }
        s.last=now;
        return o;
    }
    private static double share(double five,double lte) { return five+lte<=0?Double.NaN:five/(five+lte); }
    synchronized void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }

    /** Without the modem only Android's word is there: enough for SA, not for the way of the data. */
    static View phone(RadioState.Sim m) {
        View o=new View();
        if(m==null||m.empty())return o;
        o.icon=five(m.icon);
        if(m.nr())o.code=SA;
        return o;
    }

    static String percent(double v) { return Double.isNaN(v)?"—":v>0&&v<.01?"<1 %":Math.round(100*v)+" %"; }
    private static String width(View v) { return (v.band==RadioState.NONE?"":"n"+v.band+" ")+(v.mhz==RadioState.NONE?"":v.mhz+" МГц"); }

    /** For the events: what the answer rests on. */
    static String detail(View v) {
        if(v.code==NO||v.code==UNKNOWN)return "";
        String w=v.code>=IDLE?width(v).trim():"";
        String share=Double.isNaN(v.shareDl)&&Double.isNaN(v.shareUl)?"нагрузка меньше 0.1 Мбит/с":"доля 5G: DL "+percent(v.shareDl)+", UL "+percent(v.shareUl);
        return (w.isEmpty()?share:w+" · "+share)+(v.why==null?"":" · "+v.why);
    }

    /** Block on top of the analysis of the signalling; returns the new y. Nothing where there is neither 5G nor its icon. */
    static float draw(GraphPainter p,View v,float w,float d,float y) {
        if(v==null||v.code==UNKNOWN&&!v.icon||v.code==NO&&v.promised!=1&&v.with==0&&v.legs==0&&v.threshold==null)return y;
        int color=v.code==UNKNOWN?ExpertLte.DIM:v.code==NO?ExpertLte.DIM:v.code==ICON?ExpertLte.BAD:v.code>=PART?ExpertLte.GOOD:ExpertLte.WEAK;
        y=p.place("card","Проверка 5G",y);y+=6*d;
        Relief.card(p,d,4*d,y,w-4*d,y+30*d,6*d,0xff2a2e34);p.rect(4*d,y,8*d,y+30*d,1*d,color);
        ExpertLte.text(p,d,"Проверка 5G",14*d,y+12*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-24*d);
        ExpertLte.text(p,d,v.code==UNKNOWN?"Значок 5G есть; без модема не проверить":TEXT[v.code],14*d,y+26*d,14,false,color==ExpertLte.DIM?ExpertLte.TEXT:color,GraphPainter.LEFT,w-24*d);
        y+=34*d;
        if(v.code==UNKNOWN)return y;
        boolean leg=v.code>=IDLE;
        y=line(p,w,d,y,"Сота 5G",leg?width(v).isEmpty()?"есть":width(v).trim():"нет",leg?ExpertLte.GOOD:ExpertLte.BAD);
        if(!leg&&v.why!=null)y=line(p,w,d,y,"Почему нет 5G",v.why,ExpertLte.WEAK);
        if(!leg&&v.threshold!=null)y=line(p,w,d,y,"Нужный уровень 5G","от "+v.threshold,ExpertLte.DIM);
        if(v.legs>0)y=line(p,w,d,y,"Подключений 5G за замер",v.legs+(v.legLast<0?"":" · последнее "+NrNative.time(v.legLast)+(v.legBest>v.legLast?", дольше всех "+NrNative.time(v.legBest):"")),
            v.legBest>=0&&v.legBest<10000&&!leg?ExpertLte.WEAK:ExpertLte.DIM);
        boolean known=!Double.isNaN(v.shareDl)||!Double.isNaN(v.shareUl);
        y=line(p,w,d,y,"Доля 5G в данных, 10 с",known?"DL "+percent(v.shareDl)+" · UL "+percent(v.shareUl)+String.format(Locale.ROOT," из %.1f Мбит/с",v.mbps):"нагрузка меньше 0.1 Мбит/с",
            !known?ExpertLte.DIM:v.works()?ExpertLte.GOOD:ExpertLte.WEAK);
        y=line(p,w,d,y,"Доля 5G за замер",percent(v.shareAll)+(v.all==0?"":" · с сотой 5G "+Math.round(100.*v.with/v.all)+" % времени"),ExpertLte.DIM);
        if(v.upAll>0)y=line(p,w,d,y,"Пакеты вверх по 5G",v.upFive+" из "+v.upAll+" ("+percent((double)v.upFive/v.upAll)+")",v.upFive*2>=v.upAll?ExpertLte.GOOD:ExpertLte.WEAK);
        if(leg) {
            if(v.mhz!=RadioState.NONE)y=line(p,w,d,y,"Полоса 5G",v.mhz<=20?v.mhz+" МГц: скорость как у несущей LTE":v.mhz+" МГц: шире одной несущей LTE",v.mhz<=20?ExpertLte.WEAK:ExpertLte.GOOD);
            if(v.bandDl!=RadioState.NONE&&v.bandUl!=RadioState.NONE)y=line(p,w,d,y,"Занято полосы 5G","DL "+v.bandDl+" % · UL "+v.bandUl+" %",ExpertLte.DIM);
            y=line(p,w,d,y,"Частота общая с LTE (DSS)",v.dss==1?"да, ресурс делится с LTE":v.dss==0?"признака в настройках соты нет":"настройки соты ещё не приняты",v.dss==1?ExpertLte.WEAK:v.dss==0?ExpertLte.GOOD:ExpertLte.DIM);
            y=line(p,w,d,y,"Управление",v.code==SA?"своё ядро 5G (SA)":"через LTE (NSA, EN-DC)",ExpertLte.DIM);
            if(v.path!=null)y=line(p,w,d,y,"Путь данных UL",v.path,ExpertLte.DIM);
        }
        y=line(p,w,d,y,"Значок 5G на телефоне",v.icon?"есть":"нет",ExpertLte.DIM);
        if(v.code!=SA)y=line(p,w,d,y,"Сота LTE обещает 5G (SIB2)",v.promised==1?"да":v.promised==0?"нет":"SIB2 ещё не принят",ExpertLte.DIM);
        return y+4*d;
    }
    static float line(GraphPainter p,float w,float d,float y,String name,String value,int mark) { y=p.place("line",name,y);
        p.rect(8*d,y+7*d,12*d,y+11*d,2*d,mark);
        ExpertLte.text(p,d,name,17*d,y+13*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,.42f*w-19*d);
        ExpertLte.text(p,d,value,.43f*w,y+13*d,12,false,ExpertLte.TEXT,GraphPainter.LEFT,.57f*w-6*d);
        return y+18*d;
    }

    /** For the notes of a drive: seconds by the answer. Null when there was neither 5G nor its icon. */
    static String conclusion(double[] t) {
        double all=0;for(double x:t)all+=x;
        if(all<=0||t[NO]>=all)return null;
        double works=t[PART]+t[MOST]+t[SA],loaded=works+t[VIA_LTE]+t[ICON];
        StringBuilder b=new StringBuilder(String.format(Locale.ROOT,"сота 5G была %.0f %% времени",100*(works+t[VIA_LTE]+t[IDLE])/all));
        if(t[SA]>0)b.append(String.format(Locale.ROOT,", из них SA %.0f %%",100*t[SA]/(works+t[VIA_LTE]+t[IDLE])));
        if(loaded>=10)b.append(String.format(Locale.ROOT,"; под нагрузкой 5G действительно несла данные %.0f %% времени",100*works/loaded));
        else b.append("; нагрузки почти не было, работу 5G не оценить — нужна закачка");
        if(t[ICON]>0)b.append(String.format(Locale.ROOT,"; только значок при передаче по LTE — %.0f %%",100*t[ICON]/all));
        return b.append('.').toString();
    }
    /** For the notes of a drive: seconds by the cause, with a connection. Null when too little was seen. */
    static String causes(double[] t) {
        double all=connected(t);if(all<10)return null;
        StringBuilder b=new StringBuilder("без 5G при соединении ").append(DriveStats.span(all)).append(": ");boolean next=false;
        Integer[] o={0,1,2,3};java.util.Arrays.sort(o,(x,y)->Double.compare(t[y],t[x]));
        for(int i:o)if(t[i]>=.005*all) { b.append(next?", ":"").append(CAUSE[i]).append(String.format(Locale.ROOT," — %.0f %%",100*t[i]/all));next=true; }
        return b.append('.').toString();
    }
    static double connected(double[] t) { return t[NOT_ASKED]+t[NOT_HEARD]+t[BELOW]+t[NOT_GIVEN]; }
    static int most(double[] t) { int k=0;for(int i=1;i<REST;i++)if(t[i]>t[k])k=i;return k; }
    static int weight(double[] t) {
        double works=t[PART]+t[MOST]+t[SA],loaded=works+t[VIA_LTE]+t[ICON];
        return loaded<10?1:works>=.8*loaded?0:works>=.4*loaded?1:2;
    }
}
