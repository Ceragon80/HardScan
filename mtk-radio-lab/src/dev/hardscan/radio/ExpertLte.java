package dev.hardscan.radio;

import java.util.List;
import java.util.Locale;

/** Fixed expert pages. All readings come from the selected slot; unsupported counters are not guessed. */
final class ExpertLte {
    static final String NA="n/a";
    static final String[] TITLES={"LTE Cell Graphing","LTE RACH Analysis","EUTRA Sessions","LTE MIMO",
        "LTE CA Matrix UL","LTE MIMO Spatial","LTE CA Matrix DL","LTE Cell Table",
        "LTE Cell Configurations","LTE Data Metrics","LTE Dedicated Mode","Signaling","Events","VxLTE Analysis","Signaling Analysis","Failure Analysis",CellParams.TITLE,LinkCheck.TITLE,Heat.TITLE};
    static final String[] KEYS={"graph","rach","sessions","mimo","ca_ul","spatial","ca_dl","cells","config","data","dedicated","signaling","events","volte","flow","faults",CellParams.KEY,LinkCheck.KEY,Heat.KEY};
    static final int BG=0xff131313, CARD=0xff414141, DIM=0xff9a9a9a, TEXT=0xffe1e1e1, GRID=0xff343434;
    private static final int BLUE=0xff249dcc, RED=0xffe34d51, AMBER=0xffffbc41, VIOLET=0xffab6cd0, GREEN=0xff88b324;
    private final GraphPainter p;
    private final float w,d;
    private final RadioState.Snap snap;
    private final RadioState.Sim s,meta;
    private final RadioState.Carrier pc,sc;
    private final RadioState.Carrier[] ca=new RadioState.Carrier[8];
    private final OverviewHistory.Cell last;
    private final int slot;
    private final long now;
    /** Without the modem: a field that Android does not give takes no place. */
    private final boolean bare;
    private float y;
    /** The pages Android has something for. */
    static final int[] ANDROID={0,7,8,9,17,18};

    static float draw(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,int page,float width,float density) {
        return draw(p,snap,history,slot,page,width,density,0);
    }
    /** screen: height to fill; the chart of a page that ends with one grows to it. */
    static float draw(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,int page,float width,float density,float screen) {
        ExpertLte e=new ExpertLte(p,snap,history,slot,width,density);
        if(page==0||page==3||page==5||page==9||page==10)e.screen=screen;
        return e.draw(page);
    }
    private float screen;
    private ExpertLte(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d) {
        this.p=p; this.snap=snap; this.w=w; this.d=d; this.slot=slot; now=snap==null?0:snap.nowMs; bare=snap!=null&&snap.androidOnly;
        RadioState.Sim m=snap==null?null:snap.sims[slot];
        s=m!=null&&m.lte()?m:new RadioState.Sim();
        meta=snap==null?null:snap.metadata[slot];
        last=history==null?null:history.cell(slot);
        RadioState.Carrier a=s.primaryCard;
        for(RadioState.Carrier c:s.carriers)if(c.primary&&a==null)a=c;
        pc=a;
        ca[0]=pc;
        for(RadioState.Carrier c:s.carriers)
            if(c.index>0 && c.index<ca.length && !c.primary && validCarrier(c)) ca[c.index]=c;
        // Only a carrier with a known index: Android lists its secondary ones without it (index -1).
        RadioState.Carrier b=null;
        for(int i=ca.length-1;i>0;i--)if(ca[i]!=null)b=ca[i];
        sc=b;
    }
    private float draw(int page) {
        p.rect(0,0,w,(page==16?1600:720)*d,0,BG);
        y=3*d;
        Relief.card(p,d,3*d,y,w-3*d,y+82*d,8*d,CARD);
        String rsrp=held("RSRP",s.rsrp," dBm"), sinr=held("SINR",s.sinr," dB");
        grid(new String[]{"EARFCN","PCI","RSRP","SINR"},new String[]{positive(s.earfcn),pci(s.pci),
            rsrp,sinr},new int[]{0,0,1,1},38);
        trends(p,snap==null?null:snap.history[slot],now,w,d,y-38*d,(z,k)->known(z.rf[k==0?0:4]));
        p.observation("rsrp",rsrp,y-9*d);p.observation("sinr",sinr,y-9*d);
        grid(new String[]{"PLMN","Band","TAC","ECellID"},new String[]{plmn().replace(" "," / "),band(),positive(tac()),cellId()},null,40);
        y+=10*d;
        title(TITLES[page]);
        switch(page) {
            case 0: y=LinkCheck.strip(p,snap,slot,false,w,d,y); signal(); break;
            case 1: rach(); break;
            case 2: sessions(); break;
            case 3: mimo(); break;
            case 4: matrix(true); break;
            case 5: spatial(); break;
            case 6: matrix(false); break;
            case 7: cells(); break;
            case 8: config(); break;
            case 9: data(); break;
            case 10: dedicated(); break;
            case 11: signaling(); break;
            case 12: events(events().events(slot)); break;
            case 13: volte(); break;
            case 14: y=flow(p,snap,slot,w,d,y); break;
            case 15: y=faults(p,snap,slot,w,d,y); break;
            case 16: cellParams(); break;
            case 17: y=LinkCheck.draw(p,snap,slot,w,d,y); break;
            case 18: y=Heat.draw(p,snap,slot,w,d,screen,y); break;
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }
    private static boolean none(String v) { return v==null||v.replace(NA,"").replaceAll("[-—x/ ]","").isEmpty(); }
    private String cellId() { int e=eci();return e>0?(e>>8)+" / "+(e&255):NA; }
    private void title(String name) { y=p.place("title",name,y);
        y+=24*d; Relief.title(p,d,name,w,y,19*d);text(name,w/2,y,19,false,TEXT,GraphPainter.CENTER,w-12*d); y+=13*d;
    }
    private void text(String t,float x,float yy,float size,boolean bold,int color,int align,float available) { text(p,d,t,x,yy,size,bold,color,align,available); }
    static void text(GraphPainter p,float d,String t,float x,float yy,float size,boolean bold,int color,int align,float available) {
        t=t==null||t.isEmpty()?"-":t.replace(NA,"-"); // The journal keeps n/a; the screen shows a dash as NSG does.
        float q=size*d;
        while(q>8*d && p.measure(t,q,bold)>available)q-=d/2;
        p.text(t,x,yy,q,bold,color,align);
    }
    private void grid(String[] keys,String[] vals,int[] colors,int height) {
        if(bare) {
            int n=0;
            String[] k=new String[keys.length],v=new String[keys.length];int[] l=colors==null?null:new int[keys.length];
            for(int i=0;i<keys.length;i++)if(p.keep(keys[i],!none(vals[i]))) { k[n]=keys[i];v[n]=vals[i];if(l!=null)l[n]=colors[i];n++; }
            // The card on top keeps its height.
            if(n==0) { if(y<85*d)y+=height*d;return; }
            keys=java.util.Arrays.copyOf(k,n);vals=java.util.Arrays.copyOf(v,n);colors=l;
        }
        y=p.place("grid",keys[0],y);
        float c=w/keys.length;
        for(int i=0;i<keys.length;i++) {
            float mid=(i+.5f)*c;
            text(keys[i],mid,y+13*d,12,false,DIM,GraphPainter.CENTER,c-8*d);
            int col=colors==null?0:colors[i];
            if(col!=0) {
                float f=meter(keys[i],vals[i]);
                if(f>=0)bar(i*c+4*d,y+17*d,c-8*d,18*d,f,level(keys[i],vals[i]));
            }
            text(vals[i],mid,y+31*d,14,false,TEXT,GraphPainter.CENTER,c-10*d);
        }
        y+=height*d;
    }
    private void pair(String a,String av,String b,String bv) {
        grid(new String[]{a,b},new String[]{av,bv},null,42);
    }
    private void row(String label,String... vals) {
        if(bare) {
            int n=0;String[] v=new String[vals.length];
            for(int i=0;i<vals.length;i++)if(p.keep(label+"|"+i,!none(vals[i])))v[n++]=vals[i];
            if(n==0)return;
            vals=java.util.Arrays.copyOf(v,n);
        }
        y=p.place("row",label.isEmpty()?vals[0]:label,y);
        float left=.41f*w, col=(w-left)/vals.length;
        if(!label.isEmpty())text(label,8*d,y+17*d,13,false,DIM,GraphPainter.LEFT,left-12*d);
        for(int i=0;i<vals.length;i++) {
            float f=meter(label,vals[i]);
            if(f>=0)bar(left+i*col+3*d,y+3*d,col-6*d,19*d,f,
                level(label,vals[i]));
            text(vals[i],left+(i+.5f)*col,y+17*d,14,false,TEXT,GraphPainter.CENTER,col-6*d);
        }
        y+=25*d;
    }
    /** NSG table row: right-aligned grey label, one column per value; secondary carriers are violet. */
    private void table(String label,boolean carriers,String... vals) { y=p.place("table",label,y);
        float left=.30f*w,col=(w-left-3*d)/vals.length;
        boolean bars=BARS.contains(label);
        if(!label.isEmpty())text(label,left-7*d,y+15*d,12,false,DIM,GraphPainter.RIGHT,left-10*d);
        for(int i=0;i<vals.length;i++) {
            float x=left+i*col;
            if(bars)bar(x+2*d,y+1*d,col-4*d,18*d,meter(label,vals[i]),level(label,vals[i]));
            text(vals[i],x+col/2,y+15*d,bars?13:15,false,carriers&&i>0&&!bars?VIOLET:TEXT,GraphPainter.CENTER,col-6*d);
        }
        y+=20*d;
    }
    private void tableHead(String mark,int markColor,String... names) { y=p.place("head",names[0],y);
        float left=.30f*w,col=(w-left-3*d)/names.length;
        if(!mark.isEmpty())text(mark,left-7*d,y+15*d,14,false,markColor,GraphPainter.RIGHT,left-10*d);
        for(int i=0;i<names.length;i++)text(names[i],left+(i+.5f)*col,y+15*d,12,false,DIM,GraphPainter.CENTER,col-6*d);
        y+=20*d;
    }
    private void bar(float x,float y,float width,float height,float f,int color) { bar(p,d,x,y,width,height,f,color); }
    static void bar(GraphPainter p,float d,float x,float y,float width,float height,float f,int color) {
        Relief.bar(p,d,x,y,width,height,f<0?0:Math.max(2.5f*d,width*f),color,shade(color,.45f));
    }
    private static int shade(int c,float k) {
        // On the light page the bar fades to white, or the figure on it would not be read.
        if(Look.light) { k=.35f+.4f*k;return 0xff000000|255-(int)((255-(c>>16&255))*k)<<16|255-(int)((255-(c>>8&255))*k)<<8|255-(int)((255-(c&255))*k); }
        return 0xff000000|(int)((c>>16&255)*k)<<16|(int)((c>>8&255)*k)<<8|(int)((c&255)*k);
    }
    private static final java.util.Set<String> BARS=new java.util.HashSet<>(java.util.Arrays.asList(
        "RB","MCS","Rx/Tx Error","SINR","BLER","TxPower","ReTx Rate","Rank3 Usage","Rank4 Usage","16Q Usage","64Q Usage","256Q Usage",
        "RSSI #0/1","SINR #0/1","RSRP #0/1","RSRQ #0/1","RSSI #2/3","SINR #2/3","RSRP #2/3"));
    static final int GOOD=Quality.GOOD,FAIR=Quality.FAIR,WEAK=Quality.WEAK,BAD=Quality.BAD,COUNT=0xff0f7fe2,CQI=0xfff2b02e;
    /** Number at the start of a shown value, NaN when there is none. */
    private static float leading(String v) {
        if(v==null||NA.equals(v)||v.contains(" / "))return Float.NaN;
        try { return Float.parseFloat(v.split(" ",2)[0]); } catch(NumberFormatException ignored) { return Float.NaN; }
    }
    private static String kind(String label) {
        for(String k:new String[]{"RSRP","RSRQ","SINR","RSSI","TxPower"})if(label.contains(k))return k;
        if(label.contains("Error")||label.contains("BLER")||label.startsWith("ReTx"))return "loss";
        if(label.contains("Usage")||label.startsWith("QPSK ")||label.contains("QAM "))return "share";
        return label.equals("RB")||label.startsWith("RB ")?"RB":label.equals("MCS")||label.startsWith("MCS ")?"MCS":"";
    }
    /** Length of the bar, −1 for no bar. Scales are read off the NSG recording of 22.12.2026. */
    static float meter(String label,String shown) {
        float v=leading(shown),f;
        if(Float.isNaN(v))return -1;
        switch(kind(label)) {
            case "RSRP": f=(v+140)/75;break;
            case "RSSI": f=(v+120)/70;break;
            case "RSRQ": f=(v+25)/25;break;
            case "SINR": f=v/25;break;
            case "TxPower": f=(v+19)/53;break;
            case "loss": f=1.1f*(float)Math.sqrt(Math.max(0,v)/100);break;
            case "share": case "RB": f=v/100;break;
            case "MCS": f=v/32;break;
            default: return -1;
        }
        return Math.max(0,Math.min(1,f));
    }
    /** Colour steps of NSG for the same readings. */
    static int level(String label,String shown) {
        float v=leading(shown);
        switch(kind(label)) {
            case "RSRP": return Quality.color("LTE",Quality.LEVEL,v);
            case "RSSI": return v>=-85?GOOD:v>=-95?FAIR:v>=-105?WEAK:BAD;
            case "RSRQ": return Quality.color("LTE",Quality.RSRQ,v);
            case "SINR": return Quality.color("LTE",Quality.NOISE,v);
            case "TxPower": return v<0?GOOD:v<10?FAIR:v<20?WEAK:BAD;
            case "loss": return v<=10?GOOD:v<30?FAIR:v<50?WEAK:BAD;
            default: return COUNT;
        }
    }
    /** Arrows beside the names of the third and fourth cell of the card on top: up or down by 3 dB and more. */
    static void trends(GraphPainter p,java.util.List<RadioState.Point> points,long now,float w,float d,float y,Sample v) {
        if(points!=null)for(int k=0;k<2;k++)Timeline.arrow(p,Timeline.trend(points,now,v,k,3),(k+3)*w/4-8*d,y+9*d,4*d);
    }
    private void heads(String... names) { row("",names); }
    private void legend(String caption) { y=p.place("legend",caption,y); text(caption,9*d,y+13*d,11,false,DIM,GraphPainter.LEFT,w-18*d); y+=21*d; }
    private static boolean valid(int v) { return v!=RadioState.NONE&&v!=-255&&v!=255; }
    static String metric(int v,String unit) { return valid(v)?v+unit:NA; }
    private static String positive(int v) { return v>=0?Integer.toString(v):NA; }
    private static String pci(int v) { return v>=0&&v<=503?String.format(Locale.ROOT,"%03d / %d",v,v%3):NA; }
    private static String val(String v) { return v==null||v.trim().isEmpty()||v.equals("—")?NA:v; }
    private String timed(String v,long at) { return NA.equals(v)||at<=0||at>now?NA:now-at<=3000?v:v+" ↺"+(now-at)/1000+"с"; }
    private String held(String k,int v,String unit) {
        if(valid(v))return metric(v,unit);
        OverviewHistory.Reading r=last==null?null:last.get(k);
        return r==null?NA:timed(r.value+unit,r.at);
    }
    private String heldRate(String k,double v) {
        if(v>=0)return rate(v);
        OverviewHistory.Reading r=last==null?null:last.get(k);
        return r==null?NA:timed(rate((Double)r.value),r.at);
    }
    private int eci() { return s.eci>0?s.eci:meta!=null&&meta.eci>0?meta.eci:s.lastEci; }
    private int tac() { return s.tac>0?s.tac:meta!=null&&meta.tac>0?meta.tac:s.lastTac; }
    private String plmn() { return val(s.servingCode!=null?s.servingCode:s.networkCode!=null?s.networkCode:meta==null?null:meta.networkCode); }
    private int bandNumber() {
        if(s.band>0)return s.band;
        double[] b=RadioState.lteBand(s.earfcn);
        return b==null?RadioState.NONE:(int)b[0];
    }
    private String band() { int b=bandNumber();return b>0?String.format(Locale.ROOT,"B%02d",b):NA; }
    /** «B07 | 2600»: the usual name of the band next to its number. */
    private String bandName() {
        int[] mhz={1,2100,2,1900,3,1800,4,1700,5,850,7,2600,8,900,12,700,13,700,17,700,18,850,19,850,20,800,25,1900,26,850,28,700,
            32,1500,34,2000,38,2600,39,1900,40,2300,41,2500,42,3500,43,3700,66,1700,71,600};
        for(int i=0;i<mhz.length;i+=2)if(mhz[i]==bandNumber())return band()+" | "+mhz[i+1];
        return band();
    }
    private double directBw() { return s.bwMHz>0?s.bwMHz:pc==null?0:pc.bwMHz; }
    private boolean androidBw() {
        return directBw()<=0 && !s.android && meta!=null && meta.bwMHz>0 && meta.slot==slot
            && meta.earfcn==s.earfcn && meta.pci==s.pci && meta.pcellMs>=s.displaySince
            && meta.pcellMs>0 && meta.pcellMs<=now && now-meta.pcellMs<=RadioState.STREAM_TIMEOUT;
    }
    private String bw() { return bw(androidBw()?meta.bwMHz:directBw()); }
    private void bwSource() {
        String source=androidBw()||s.android&&directBw()>0?"Android":directBw()>0?"модем":NA;
        row("Источник полосы PCell",source);
        p.observation("cc0_bandwidth_source",source,y-8*d);
    }
    private static String bw(double v) { return v>0?RadioState.mhz(v)+" MHz":NA; }
    private static String rate(double v) { return v>=0&&Double.isFinite(v)?v>0&&v<.01?"<0.01 Mbps":String.format(Locale.ROOT,"%.2f Mbps",v):NA; }
    private static String ph(int v) { return valid(v)?v+" %":NA; }
    private String dlFreq() { double f=RadioState.dlMHz("LTE",s.earfcn);return Double.isNaN(f)?NA:s.earfcn+" / "+RadioState.mhz(f)+" MHz"; }
    private static String channel(RadioState.Carrier c) { return c!=null&&c.index>=0?positive(c.channel)+" / "+positive(c.pci):NA; }
    private String cField(RadioState.Carrier c,int i,String unit) {
        if(c==null)return NA;
        int[] current={c.rsrp,c.rsrq,c.sinr,c.cqi0,c.cqi1,c.ri,c.tm};
        if(valid(current[i])&&c.measuredUntil>=now&&c.measuredUntil>0)return metric(current[i],unit);
        return c.time[i]>0 ? timed(metric(c.shown[i],unit),c.time[i]):NA;
    }
    /** Errors of the first transmissions of the PCell, one codeword. */
    private String initial(int cw) {
        RadioState.Carrier c=ca.length==0?null:ca[0];
        return NA.equals(cw(c,cw,true))?NA:timed(c.errors[cw].ibler+" %",c.errors[cw].at);
    }
    private String cw(RadioState.Carrier c,int cw,boolean bler) {
        if(c==null)return NA;
        RadioState.DlRow row=bler?c.errors[cw]:c.dl[cw];
        if(row==null||!row.bound||row.at>now||row.at<=0||now-row.at>RadioState.STREAM_TIMEOUT||bler&&row.tb<=0)return NA;
        return timed(bler?row.bler+" %":rate(row.bps/1e6),row.at);
    }
    /** Carrier i of the last 16735 report; that report itself names EARFCN and PCI. */
    private EmLteScan.Cc em(int i) {
        EmLteScan.Cc c=s.emPhy==null||i>=s.emPhy.cc.length?null:s.emPhy.cc[i];
        return c==null||c.at<=0||c.at>now||now-c.at>RadioState.STREAM_TIMEOUT||c.at<s.displaySince?null:c;
    }
    /** Block values of a carrier: an idle SCell goes back to a dash, as in NSG, instead of ageing for minutes. */
    private String recent(String v,long at) { return at<=0||now-at>RadioState.STREAM_TIMEOUT?NA:timed(v,at); }
    private boolean emReceiving(int i) { EmLteScan.Cc c=em(i);return c!=null&&c.dlBlocks>0&&now-c.dlAt<=3000; }
    /** A secondary carrier is shown while the modem reports it: receiving in PDSCH statistics or listed in 16735. */
    private boolean shownCarrier(int i) { return i==0||p.keep("S"+i,really(i)); }
    private boolean really(int i) { return sawPdsch(ca[i])||em(i)!=null; }
    /** No second carrier now, though its column may still stand. */
    private boolean alone(boolean ul) { for(int i=1;i<(ul?EmLteScan.CARRIERS:ca.length);i++)if(ul?em(i)!=null&&em(i).ul:really(i))return false;return true; }
    private int[] columns() {
        int n=0;int[] all=new int[ca.length];
        for(int i=0;i<ca.length;i++)if(shownCarrier(i))all[n++]=i;
        return java.util.Arrays.copyOf(all,n);
    }
    private String cw(int i,int cw,boolean bler) {
        String v=cw(i==0?pc:ca[i],cw,bler);
        EmLteScan.Cc c=em(i);
        if(!NA.equals(v)||c==null)return v;
        if(!bler)return timed(rate(c.bps[cw]/1e6),c.at);
        return c.dlBlocks<=0||now-c.dlAt>RadioState.STREAM_TIMEOUT||cw==1&&c.mcs[1]==RadioState.NONE?NA:timed(c.cwBler[cw]+" %",c.dlAt);
    }
    private String identity(int i) {
        RadioState.Carrier c=ca[i];EmLteScan.Cc e=em(i);
        if(i==0&&s.earfcn>=0&&s.pci>=0)return s.earfcn+" / "+s.pci;
        return validCarrier(c)?channel(c):e!=null?e.earfcn+" / "+e.pci:NA;
    }
    private int frequency(int i) {
        EmLteScan.Cc e=em(i);
        return i==0&&s.earfcn>=0?s.earfcn:validCarrier(ca[i])?ca[i].channel:e!=null?e.earfcn:RadioState.NONE;
    }
    private String carrierBw(int i) {
        EmLteScan.Cc e=em(i);
        String v=i==0?bw():ca[i]==null?NA:bw(ca[i].bwMHz);
        return NA.equals(v)&&e!=null?bw(e.bwMHz):v;
    }
    /** «7 / 20 MHz» of NSG. */
    private static String bandWidth(int channel,String width,String gap) {
        double[] b=RadioState.lteBand(channel);
        return b==null&&NA.equals(width)?NA:(b==null?"-":Integer.toString((int)b[0]))+gap+width;
    }
    /** Native ICD values of carrier i when they are of the same cell; every use checks the age of its own field. */
    private IcdNative.Cc icd(int i) {
        IcdNative.Cc c=s.icd==null||i>=s.icd.length?null:s.icd[i];
        EmLteScan.Cc e=c==null||i==0?null:em(i);
        int pci=i==0?s.pci:e!=null?e.pci:ca[i]==null?RadioState.NONE:ca[i].pci;
        return c==null||pci<0||c.pci!=pci?null:c;
    }
    /** EM and DSP values come first; the native ICD record fills what they leave open. */
    private String or(String v,String icd,long at) {
        // A value with an age gives way to a present one.
        boolean old=v.indexOf(" ↺")>=0&&icd!=null&&!NA.equals(icd)&&at<=now&&now-at<=3000;
        return !NA.equals(v)&&!old||icd==null||at<s.displaySince?v:recent(icd,at);
    }
    private static final String[] MODULATION={"QPSK","16QAM","64QAM","256QAM"};
    private static String modulation(int code) { return code<0||code>3?NA:MODULATION[code]; }
    private String carrierField(int i,int field,String unit) {
        String v=carrierValue(i,field,unit);
        IcdNative.Cc c=NA.equals(v)&&(field!=4||NA.equals(carrierValue(i,3,unit)))?icd(i):null;
        return c==null||field<3||field>6?v:or(v,metric(field==3?c.cqi0:field==4?c.cqi1:field==5?c.ri:c.tm,unit),field==6?c.dlAt:c.cqiAt);
    }
    private String carrierValue(int i,int field,String unit) {
        String v=cField(i==0?pc:ca[i],field,unit);
        EmLteScan.Cc e=em(i);
        if(!NA.equals(v)||e==null)return v;
        int raw=field==3?e.cqi0:field==4?e.cqi1:field==5?e.ri:field==6?e.tm:RadioState.NONE;
        return timed(metric(raw,unit),e.at);
    }
    private static String modeName(String tm) {
        String[] parts=tm.split(" ",2);
        String name=parts[0].equals("2")?"-TxD":parts[0].equals("3")?"-OL SM":parts[0].equals("4")?"-CL SM":"";
        return NA.equals(tm)?NA:"TM"+parts[0]+name+(parts.length>1?" "+parts[1]:"");
    }
    /** Layers actually used, proven by the codewords of the report; the phone's RI is a different thing. */
    private String emRank(int i) {
        EmLteScan.Cc e=em(i);
        String v=e==null||e.rank()==RadioState.NONE?NA:recent("Rank "+e.rank(),e.dlAt);
        IcdNative.Cc c=icd(i);
        return c==null||c.dlLayers<1||c.dlLayers>4?v:or(v,"Rank "+c.dlLayers,c.dlAt);
    }
    private String carrierRb(int i) {
        EmLteScan.Cc e=em(i);
        String v=i==0?phy(0):e==null?NA:recent(positive(e.dlRb),e.dlAt);
        IcdNative.Cc c=icd(i);
        return c==null?v:or(v,positive(c.dlRb),c.dlAt);
    }
    private String carrierMod(int i,int cw) {
        EmLteScan.Cc e=em(i);
        String m=i==0||e==null?null:EmLteScan.modulation(e.mod[cw]);
        String v=i==0?emMod(cw):m==null?NA:recent(m,e.dlAt);
        // Both codewords come from one source: a dash next to a value of EM means a single codeword.
        IcdNative.Cc c=NA.equals(i==0?emMod(1-cw):e==null||EmLteScan.modulation(e.mod[1-cw])==null?NA:"")?icd(i):null;
        return c==null?v:or(v,modulation(c.mod[cw]),c.dlAt);
    }
    private String carrierBler(int i) {
        String v=knownBler(i);
        IcdNative.Cc c=NA.equals(v)?icd(i):null;
        return c==null||c.dlBlocks<=0?v:or(v,Math.round(100f*c.dlFailed/c.dlBlocks)+" %",c.dlAt);
    }
    private String knownBler(int i) {
        EmLteScan.Cc e=em(i);
        return e!=null&&e.dlBlocks>0&&(i==0||now-e.dlAt<=RadioState.STREAM_TIMEOUT)?timed(e.bler+" %",e.dlAt):combine(cw(i,0,true),cw(i,1,true));
    }
    private String carrierRate(int i) {
        EmLteScan.Cc e=em(i);
        String v=sumCw(i==0?pc:ca[i]);
        if(NA.equals(v)&&e!=null)v=timed(rate((e.bps[0]+e.bps[1])/1e6),e.at);
        IcdNative.Cc c=NA.equals(v)?icd(i):null;
        return c==null||c.dlRate<0?v:or(v,rate(c.dlRate/1e6),c.dlRateAt);
    }
    /** As NSG: the mean over the carriers that received in the report. */
    private String meanRb() {
        int n=0,sum=0;
        for(int i=0;i<ca.length;i++) { EmLteScan.Cc e=em(i);if(e!=null&&e.dlAt==e.at&&e.dlRb>=0) { n++;sum+=e.dlRb; } }
        return n<2?phy(0):timed(Integer.toString(Math.round((float)sum/n)),em(0).at);
    }
    /** The PCell and the SCells with an uplink: an SCell without one is not an uplink column. */
    private int[] uplinkCarriers() {
        int n=1;int[] all=new int[EmLteScan.CARRIERS];
        for(int i=1;i<all.length;i++)if(p.keep("S"+i+" UL",em(i)!=null&&em(i).ul))all[n++]=i;
        return java.util.Arrays.copyOf(all,n);
    }
    private int uplinks() { int n=0;for(int i=0;i<EmLteScan.CARRIERS;i++)if(em(i)!=null&&em(i).ul)n++;return n; }
    /** MCS 29-31 carries no modulation or size of its own: it marks a retransmission (TS 36.213 7.1.7.1, 8.6.1). */
    private static String mcsText(int mcs) { String v=positive(mcs);return mcs>=29&&mcs<=31?v+" повтор":v; }
    private String dlMcs(String value) {
        long at=s.mcsUntil-5000;
        if(NA.equals(value)||s.mcsDl<0||at<=0||at>now||at<s.displaySince)return NA;
        return s.mcsMissing||now>s.mcsUntil?value+" ↺"+(now-at)/1000+"с":value;
    }
    private String tx(boolean pucch) {
        LteL1Stream.Tx t=s.tx;
        if(t==null)return NA;
        long at=pucch?t.pucchAt:t.puschAt;
        return at<s.displaySince?NA:timed(metric(pucch?t.pucch:t.pusch," dBm"),at);
    }
    /** 0 PUSCH, 1 PUCCH, 2 SRS, 3 power headroom of one uplink carrier; on the PCell the newer of DSP and EM. */
    private String txPower(int i,int kind) { String v=knownPower(i,kind);return NA.equals(v)?icdPower(i,kind):v; }
    private String knownPower(int i,int kind) {
        EmLteScan.Cc e=em(i);
        EmLteScan.Power q=e==null||!e.ul?null:kind==0?e.pusch:kind==1?e.pucch:kind==2?e.srs:e.phr;
        String v=q==null?NA:recent(metric(q.dbm,kind==3?" dB":" dBm"),q.at);
        if(i!=0||kind>1)return v;
        LteL1Stream.Tx t=s.tx;
        String dsp=tx(kind==1);
        return NA.equals(dsp)||!NA.equals(v)&&t!=null&&q.at>(kind==1?t.pucchAt:t.puschAt)?v:dsp;
    }
    private String icdPower(int i,int kind) {
        IcdNative.Cc c=icd(i);
        // The headroom report names no carrier: it is the PCell's only where that is the one uplink.
        if(kind==3)return i==0&&alone(true)?metric(s.phr," dB"):NA;
        if(kind==2) {
            int limit=c!=null&&c.pcmax!=RadioState.NONE?c.pcmax:23;
            return c==null||c.srs==RadioState.NONE?NA:or(NA,Math.min(c.srs,limit)+" dBm",c.srsAt);
        }
        return c==null?NA:or(NA,metric(kind==0?c.pusch:c.pucch," dBm"),kind==0?c.ulAt:c.pucchAt);
    }
    private static String[] splitRx(String r) {
        String[] a={NA,NA,NA,NA};
        if(r==null)return a;
        String[] words=r.split(" / ");
        for(int i=0;i<4&&i<words.length;i++)a[i]=val(words[i]);
        return a;
    }
    private String[] rx(RadioState.Carrier c,int i) {
        if(c==null)return splitRx(null);
        String[] r={c.rxPower,c.rxSinr,c.rxRssi};
        String[] v=splitRx(r[i]==null?c.lastRx[i]:r[i]);
        if(r[i]==null) for(int j=0;j<4;j++)v[j]=recent(v[j],c.rxTime[i]);
        return v;
    }
    private static String unit(String v,String unit) {
        if(NA.equals(v))return NA;
        int age=v.indexOf(" ↺");
        return age<0?v+unit:v.substring(0,age)+unit+v.substring(age);
    }
    /** first: 0 for antennas 0 and 1, 2 for antennas 2 and 3. */
    private void rx(String label,int i,String unit,boolean two,int first) {
        String[] a=rx(pc,i),b=rx(sc,i);
        if(!two)table(label,false,unit(a[first],unit),unit(a[first+1],unit));
        else table(label,false,unit(a[first],unit),unit(a[first+1],unit),unit(b[first],unit),unit(b[first+1],unit));
    }
    /** Antennas with a value in "-87 / -88 / — / —". */
    static int antennaCount(String values) {
        int n=0;
        if(values!=null)for(String v:values.split(" / "))if(!v.equals("—"))n++;
        return n;
    }
    /** The modem leaves antennas 2 and 3 out of single reports; the rows stay for five seconds. */
    private boolean wide(RadioState.Carrier c) { return c!=null&&(antennaCount(c.rxPower)>2||c.wideAt>0&&c.wideAt>=s.displaySince&&now-c.wideAt<=5000); }
    private String receivers(int i) {
        RadioState.Carrier c=i>=0&&i<ca.length&&validCarrier(ca[i])?ca[i]:null;
        int n=wide(c)?Math.max(c.wideCount,antennaCount(c.rxPower)):c==null?0:antennaCount(c.rxPower);
        return n==0?"-":Integer.toString(n);
    }
    private String emRsrq(int i,int rx) { EmLteScan.Cc e=em(i);return e==null?NA:timed(metric(e.rsrq[rx],""),e.rsrqAt); }
    /** «2 x 4»: base-station ports and antennas of the phone with a measurement now. */
    private String antennas(int i) {
        EmLteScan.Cc e=em(i);
        String v=i==0?enbTx():e==null?NA:timed(positive(e.ports),e.at);
        String r=receivers(i);
        return NA.equals(v)?"- x "+r:v.contains(" ")?v.replaceFirst(" "," x "+r+" "):v+" x "+r;
    }
    private static String difference(String[] rx) {
        float a=leading(rx[0]),b=leading(rx[1]);
        return Float.isNaN(a)||Float.isNaN(b)||rx[0].contains("↺")!=rx[1].contains("↺")?NA:unit(rx[1].replaceFirst("^-?[0-9]+",Integer.toString((int)(b-a)))," dB");
    }
    private void mimo() {
        int second=sc==null?1:sc.index;
        // The second carrier takes its place only while the modem reports it.
        boolean two=sc!=null&&shownCarrier(second)||em(second)!=null;
        if(two)tableHead("",DIM,"PCC","SCC"); else tableHead("",DIM,"PCC");
        String ports=enbTx();
        if(two)table("eNB Tx/Dev. Rx",false,antennas(0),antennas(second)); else table("eNB Tx/Dev. Rx",false,antennas(0));
        p.observation("enb_tx",ports,y-6*d);
        rx("RSSI #0/1",2," dBm",two,0); rx("SINR #0/1",1," dB",two,0); rx("RSRP #0/1",0," dBm",two,0);
        L1CellScan.RxRsrq rq=s.rxRsrq;
        String q0=rq==null?emRsrq(0,0):timed(metric(rq.rx0,""),rq.at), q1=rq==null?emRsrq(0,1):timed(metric(rq.rx1,""),rq.at);
        if(two)table("RSRQ #0/1",false,unit(q0," dB"),unit(q1," dB"),unit(emRsrq(second,0)," dB"),unit(emRsrq(second,1)," dB"));
        else table("RSRQ #0/1",false,unit(q0," dB"),unit(q1," dB"));
        p.observation("rsrq_rx0",q0,y-6*d);p.observation("rsrq_rx1",q1,y-6*d);
        if(wide(pc)||two&&wide(sc)) { rx("RSSI #2/3",2," dBm",two,2); rx("SINR #2/3",1," dB",two,2); rx("RSRP #2/3",0," dBm",two,2); }
        title("eNB TX Antenna Differences");
        heads("Frame Timing","Difference");
        row(positive(s.earfcn),frame()==null?NA:frame().start()*IcdNative.Frame.TS+" Ts",difference(rx(pc,0)));
        if(two)row(positive(frequency(second)),NA,difference(rx(sc,0)));
        double[] scale={-15,15};
        plot(two?new String[]{"Carrier 1","Carrier 2"}:new String[]{"Carrier 1"},new int[]{VIOLET,RED},new double[][]{scale,scale},
            new double[]{10,0,-10},(q,k)->known(q.rf[7+k]),230,null);
    }
    private void spatial() {
        pair("Spatial Rank",emRank(0),"Band",bandName());
        String pmi=phy(2);
        pair("TM Mode DL",modeName(carrierField(0,6,"")),"PMI0 · EM",pmi);
        p.observation("pmi0",pmi,y-11*d);
        row("RI (reported)",carrierField(0,5,""));
        String[] use=new String[4];
        for(int i=0;i<4;i++)use[i]=rankUse(i);
        grid(new String[]{"Rank 1 Usage","Rank 2 Usage","Rank 3 Usage","Rank 4 Usage"},use,null,41);
        for(int i=0;i<4;i++)p.observation("rank"+(i+1)+"_use",use[i],y-10*d);
        double[] scale={0,100};
        plot(new String[]{"Rank1 Usage(%)","Rank2 Usage(%)","Rank3 Usage(%)","Rank4 Usage(%)"},new int[]{0xff4a86c5,0xff2fb5a0,0xfff0c04a,0xffd96ab0},
            new double[][]{scale,scale,scale,scale},new double[]{80,60,40,20},(q,k)->q.rank[k],230,null,true);
    }

    /** Share of the RI reports of the last ten seconds on this cell. */
    private String rankUse(int i) { return rankUse(0,i); }
    /** The PCell from the modem's own counters, else, like every SCell, from the RI in the DSP reception records. */
    private String rankUse(int carrier,int i) {
        DmfRank.Usage u=events().rank(slot);
        int n=carrier==0?u.total():0;
        if(n>0)return timed(share(100.0*u.counts[i]/n),u.at);
        if(s.modulation==null)return NA;
        double v=s.modulation.rank(carrier,i,now);
        return Double.isNaN(v)?NA:recent(share(v),s.modulation.rankAt[carrier]);
    }
    private static String share(double v) { return (v>0&&v<1?"<1":Long.toString(Math.round(v)))+" %"; }

    private void matrix(boolean ul) {
        int[] cols=columns();
        int count=Math.max(cols.length,1);
        boolean known=validCarrier(pc)||em(0)!=null||s.earfcn>=0&&s.pci>=0;
        tableHead(ul?"UL_CA: "+(em(0)==null?NA:Integer.toString(uplinks())):known?(alone(false)?1:count)+" carrier(s)":"",ul?VIOLET:GREEN,"Downlink","Uplink");
        table("Throughput",false,heldRate("DL",s.dlMbps),heldRate("UL",s.ulMbps));
        String dlRb=meanRb(),ulRb=ulField(0,1);
        if(NA.equals(dlRb))dlRb=carrierRb(0);
        table("RB",false,dlRb,ulRb);
        p.observation("rb_dl",dlRb,y-6*d);p.observation("rb_ul",ulRb,y-6*d);
        String mcs=dlMcs(mcsText(s.mcsDl)),mod=dlMcs(val(s.modDl));
        EmLteScan.Cc first=em(0);
        // MCS and modulation of one report belong together; the last DSP block alone does not name its table.
        if(first!=null&&(NA.equals(mcs)||NA.equals(mod)&&first.dlAt>0&&now-first.dlAt<=3000&&!NA.equals(emMod(0)))) {
            mcs=timed(mcsText(first.mcs[0]),first.dlAt);mod=emMod(0);
        }
        IcdNative.Cc own=icd(0);
        if(own!=null&&NA.equals(mcs)&&NA.equals(mod)&&own.mcs[0]>=0) { mcs=or(NA,mcsText(own.mcs[0]),own.dlAt);mod=or(NA,modulation(own.mod[0]),own.dlAt); }
        String ulMcs=ulField(0,3),ulMod=ulField(0,2);
        table("MCS",false,mcs,ulMcs);
        p.observation("mcs_dl",mcs,y-6*d);p.observation("mcs_ul",ulMcs,y-6*d);
        table("Modulation",false,mod,ulMod);
        p.observation("mod_dl",mod,y-6*d);p.observation("mod_ul",ulMod,y-6*d);
        table("Rx/Tx Error",false,held("BLER DL",s.blerDl," %"),held("BLER UL",s.blerUl," %"));
        String ibler=initial(0),iblerUl=held("iBLER UL",s.iblerUl," %");
        if(!NA.equals(initial(1)))ibler=combine(ibler,initial(1));
        if(!NA.equals(ibler)||!NA.equals(iblerUl)) { table("iBLER",false,ibler,iblerUl);p.observation("ibler_dl",ibler,y-6*d);p.observation("ibler_ul",iblerUl,y-6*d); }
        if(ul)ulCarriers(); else { dlCarriers(cols);carriersChart(); }
        y+=8*d;
        caSummary();
        carrierRoster();
        if(ul) {
            legend("Мощность передачи по несущим");
            int[] up=uplinkCarriers();
            if(up.length>1)tableHead("",DIM,names(up.length));
            carrierRow("PUSCH TxPower",up,null,i->txPower(i,0));
            p.observation("pusch",txPower(0,0),y-6*d);
            carrierRow("PUCCH TxPower",up,null,i->txPower(i,1));
            p.observation("pucch",txPower(0,1),y-6*d);
            pucch();
            carrierRow("SRS TxPower",up,"ul_srs",i->txPower(i,2));
            carrierRow("PHR",up,"ul_phr",i->txPower(i,3));
            // Only the native ICD record has it: no row where the modem does not send one.
            if(!NA.equals(pcmax(0)))carrierRow("Pcmax",up,"ul_pcmax",i->pcmax(i));
            if(!NA.equals(limited(0)))carrierRow("Power Limited",up,null,i->limited(i));
            y+=6*d;
            String rlc=timed(val(s.rlcRetx),s.rlcRetxAt);
            row("Повторы PDU · RLC UL · SIM",rlc);
            p.observation("rlc_retx",rlc,y-8*d);
        } else unboundPrimary();
    }

    private static final String[] PUCCH={"1","1a","1b","2","2a","2b","3","4","5"};
    /** What the PUCCH of the last second carried and how far the cell has moved its power. */
    private void pucch() {
        IcdNative.Radio r=s.icdRadio;
        if(r==null||r.pucch==null||r.pucchAt<s.displaySince)return;
        int all=0;for(int n:r.pucch)all+=n;
        StringBuilder t=new StringBuilder();
        for(int i=0;i<PUCCH.length;i++)if(r.pucch[i]>0)t.append(t.length()==0?"":" · ").append(PUCCH[i]).append(" ").append(Math.max(1,Math.round(100f*r.pucch[i]/all))).append("%");
        String v=recent(t.toString(),r.pucchAt),g=recent((r.pucchG>0?"+":"")+r.pucchG+" dB",r.pucchAt);
        if(NA.equals(v))return;
        row("PUCCH: форматы",v);p.observation("pucch_formats",v,y-8*d);
        row("PUCCH: поправка g(i)",g);p.observation("pucch_g",g,y-8*d);
    }

    /** As NSG: from two SCells on, one column holds them all, a line for each. */
    private static String[] names(int n) {
        if(n>2) {
            StringBuilder t=new StringBuilder("SCell 1");
            for(int i=2;i<n;i++)t.append('/').append(i);
            return new String[]{"PCell",t.toString()};
        }
        String[] out=new String[Math.max(1,n)];
        for(int i=0;i<out.length;i++)out[i]=i==0?"PCell":"SCell";
        return out;
    }

    private interface Value { String of(int carrier); }
    /** One row over PCell and SCells; the SCell columns exist only with aggregation. */
    private void carrierRow(String label,int[] cols,String key,Value v) {
        String[] out=new String[Math.max(1,cols.length)];
        java.util.Arrays.fill(out,NA);
        for(int i=0;i<cols.length;i++)out[i]=v.of(cols[i]);
        if(cols.length>2)stacked(label,out); else table(label,true,out);
        if(key!=null)for(int i=0;i<cols.length;i++)p.observation("cc"+cols[i]+"_"+key,out[i],y-6*d);
    }

    /** PCell in the middle of its half, the SCells under each other in the second one. */
    private void stacked(String label,String[] v) { y=p.place("table",label,y);
        float left=.30f*w,col=(w-left-3*d)/2,line=15*d,height=line*(v.length-1)+4*d,mid=y+height/2-9*d;
        boolean bars=BARS.contains(label);
        text(label,left-7*d,mid+13*d,12,false,DIM,GraphPainter.RIGHT,left-10*d);
        if(bars)bar(left+2*d,mid,col-4*d,18*d,meter(label,v[0]),level(label,v[0]));
        text(v[0],left+col/2,mid+14*d,bars?13:15,false,TEXT,GraphPainter.CENTER,col-6*d);
        for(int i=1;i<v.length;i++) {
            float top=y+2*d+line*(i-1),f=bars?meter(label,v[i]):-1;
            if(f>=0)bar(left+col+2*d,top+1*d,col-4*d,line-2*d,f,level(label,v[i]));
            text(v[i],left+col*1.5f,top+11.5f*d,12,false,f>=0?TEXT:VIOLET,GraphPainter.CENTER,col-6*d);
        }
        y+=height;
    }

    private void dlCarriers(int[] cols) {
        tableHead("",DIM,names(cols.length));
        carrierRow("EARFCN/PCI",cols,null,i->identity(i));
        carrierRow("Band/Width",cols,null,i->bandWidth(frequency(i),carrierBw(i)," / "));
        carrierRow("SINR",cols,"sinr",i->i==0?held("SINR",s.sinr," dB"):carrierField(i,2," dB"));
        carrierRow("Ant. eNB Tx/Dev. Rx",cols,null,i->antennas(i));
        p.observation("enb_tx",enbTx(),y-6*d);
        carrierRow("Trans. Mode",cols,null,i->modeName(carrierField(i,6,"")));
        for(int i:cols)p.observation("cc"+i+"_tm",carrierField(i,6,""),y-6*d);
        carrierRow("BLER",cols,null,i->carrierBler(i));
        carrierRow("Rank",cols,null,i->emRank(i));
        carrierRow("RI (reported)",cols,"ri",i->carrierField(i,5,""));
        carrierRow("Thpt Cwd0",cols,null,i->cw(i,0,false));
        carrierRow("Thpt Cwd1",cols,null,i->cw(i,1,false));
        carrierRow("RB",cols,null,i->carrierRb(i));
        cqiRow(cols);
        subbands(cols);
        carrierRow("Mod. 0/1",cols,null,i->combine(carrierMod(i,0),carrierMod(i,1)));
        p.observation("mod_cw0",emMod(0),y-6*d);p.observation("mod_cw1",emMod(1),y-6*d);
        carrierRow("Thpt",cols,null,i->carrierRate(i));
        for(int k=2;k<4;k++) {
            final int n=k;
            carrierRow("Rank"+(k+1)+" Usage",cols,null,i->rankUse(i,n));
            p.observation("rank"+(k+1)+"_use",rankUse(k),y-6*d);
        }
        carrierRow("2 потока факт.",cols,"two_cw",i->twoCodewords(i));
        carrierRow("CCE 1/2/4/8, %",cols,"pdcch_cce",i->cce(i));
        carrierRow("Path Loss",cols,"path_loss",i->pathLoss(i));
        EmLteScan.Mac m=events().mac(slot);
        if(cols.length<2||m==null)return;
        // Of all SCells of this SIM together: the frame does not tell them apart.
        String delay=m.scellDelay>=0&&events().shown(m.scellDelayAt)?timed(m.scellDelay+" мс",m.scellDelayAt):NA;
        String active=m.scellActive>=0&&events().shown(m.scellActiveAt)?timed(seconds(m.scellActive),m.scellActiveAt):NA;
        row("SCell: настройка → включение",delay);p.observation("scell_activation",delay,y-8*d);
        row("SCell: последнее время работы",active);p.observation("scell_active",active,y-8*d);
        row("SCell: включений за замер",Integer.toString(m.scellCount));p.observation("scell_count",Integer.toString(m.scellCount),y-8*d);
    }
    private static String seconds(int ms) { return ms<1000?ms+" мс":String.format(Locale.ROOT,"%.1f с",ms/1000.0); }
    /** HARQ answers of the base station; a NACK share of zero with repeats means it asks for them by grants. */
    private String phich(int i,boolean share) {
        EmLteScan.Mac m=events().mac(slot);
        EmLteScan.Cc e=em(i);
        if(m==null||!events().shown(m.phichAt)||m.earfcn!=s.earfcn||m.pci!=s.pci||i>0&&(e==null||!e.ul))return NA;
        int nack=m.phich[i==0?0:2],ack=m.phich[i==0?1:3];
        if(nack+ack==0)return NA;
        return recent(share?String.format(Locale.ROOT,"%.1f %%",100.0*nack/(nack+ack)):ack+" / "+nack,m.phichAt);
    }
    private String twoCodewords(int i) {
        EmLteScan.Cc e=em(i);
        return e==null||e.twoCw==RadioState.NONE?NA:recent(e.twoCw+" %",e.dlAt);
    }
    private String cce(int i) {
        EmLteScan.Cc e=em(i);
        if(e==null||e.cce==null)return NA;
        int sum=0;
        for(int v:e.cce)sum+=v;
        StringBuilder out=new StringBuilder();
        for(int v:e.cce)out.append(out.length()==0?"":"/").append(Math.round(100f*v/sum));
        return recent(out.toString(),e.cceAt);
    }
    private String pathLoss(int i) {
        EmLteScan.Cc e=em(i);
        String v=e==null||e.pathLoss==RadioState.NONE?NA:recent(e.pathLoss+" dB",e.pathLossAt);
        IcdNative.Cc c=icd(i);
        if(c!=null)v=or(v,metric(c.pathLoss," dB"),c.ulAt);
        // By SIB2: the power of the reference signal less RSRP.
        return i==0&&NA.equals(v)?metric(s.pathLoss," dB"):v;
    }

    /** CQI across the band of each carrier: a bar for a subband, from the lowest frequency; TS 36.213 7.2.1. */
    private void subbands(int[] cols) {
        boolean any=false;
        for(int i:cols)any|=subband(i)!=null;
        if(!any)return;
        float left=.30f*w,col=(w-left-3*d)/cols.length;
        y=p.place("table","CQI по полосе",y);
        text("CQI по полосе",left-7*d,y+20*d,12,false,DIM,GraphPainter.RIGHT,left-10*d);
        for(int k=0;k<cols.length;k++) {
            IcdNative.Cc c=subband(cols[k]);if(c==null)continue;
            float x=left+k*col+3*d,one=(col-6*d)/c.sub.length;
            for(int i=0;i<c.sub.length;i++) {
                int v=Math.max(0,Math.min(15,c.subWide+c.sub[i]));
                float h=(2+20*v/15f)*d;
                p.rect(x+i*one+.5f*d,y+25*d-h,x+(i+1)*one-.5f*d,y+25*d,0,c.sub[i]<0?RED:c.sub[i]>0?GREEN:CQI);
            }
        }
        y+=29*d;
        int low=0,n=0;IcdNative.Cc c=subband(cols[0]);
        if(c!=null) {
            for(int v:c.sub) { n++;if(v<0)low++; }
            row("PCell: полос хуже / лучше",low+" / "+java.util.Arrays.stream(c.sub).filter(v->v>0).count()+" из "+n);
        }
    }
    private IcdNative.Cc subband(int i) { IcdNative.Cc c=icd(i);return c==null||c.sub==null||now-c.subAt>5000||c.subWide==0?null:c; }
    private void cqiRow(int[] cols) {
        if(cols.length>2) {
            for(int i:cols)for(int c=0;c<2;c++)p.observation("cc"+i+"_cqi"+c,carrierField(i,3+c,""),y+12*d);
            carrierRow("CQI Cwd0/1",cols,null,i->combine(carrierField(i,3,""),carrierField(i,4,"")));
            return;
        }
        y=p.place("table","CQI Cwd0/1",y);
        int n=Math.max(1,cols.length);
        float left=.30f*w,col=(w-left-3*d)/n;
        text("CQI Cwd0/1",left-7*d,y+15*d,12,false,DIM,GraphPainter.RIGHT,left-10*d);
        for(int k=0;k<n;k++)for(int c=0;c<2;c++) {
            String v=k<cols.length?carrierField(cols[k],3+c,""):NA;
            float x=left+k*col+c*col/2,f=leading(v);
            bar(x+2*d,y+1*d,col/2-4*d,18*d,Float.isNaN(f)?-1:Math.min(1,f/15)*.45f,CQI);
            text(v,x+col*.27f,y+15*d,13,false,TEXT,GraphPainter.CENTER,col/2-6*d);
            if(k<cols.length)p.observation("cc"+cols[k]+"_cqi"+c,v,y+12*d);
        }
        y+=20*d;
    }

    private String ulChannel(int i) {
        EmLteScan.Cc e=em(i);
        if(i==0&&s.freshUl(now))return positive(s.reportedUl);
        return e==null||!e.ul?NA:positive(e.ulEarfcn);
    }
    private String ulWidth(int i) {
        EmLteScan.Cc e=em(i);
        String v=i==0?bw(s.ulBwMHz):NA;
        return NA.equals(v)&&e!=null&&e.ul?bw(e.ulBwMHz):v;
    }
    /** 0 retransmissions, 1 RB, 2 modulation, 3 MCS, 4 rate. */
    private String ulField(int i,int metric) {
        String v=ulValue(i,metric);
        IcdNative.Cc c=icd(i);
        if(c==null)return v;
        if(metric==4)return c.ulRate<0?v:or(v,rate(c.ulRate/1e6),c.ulRateAt);
        return or(v,metric==0?c.ulBlocks<=0?NA:String.format(Locale.ROOT,"%.1f %%",IcdNative.repeats(c.ulBlocks,c.ulRetx,c.bundled)):metric==1?positive(c.ulRb):metric==2?modulation(c.ulMod):mcsText(c.ulMcs),
            metric==3?c.mcsAt:c.ulAt);
    }
    private String ulValue(int i,int metric) {
        EmLteScan.Cc e=em(i);
        if(metric==4)return e==null||!e.ul?NA:timed(rate(e.ulBps/1e6),e.at);
        if(i==0)return metric==0?emUl(2):metric==1?phy(1):metric==2?emUl(1):emUl(0);
        if(e==null||!e.ul)return NA;
        if(metric==0)return e.ulBlocks<=0||e.ulRetx<0?NA:recent(String.format(Locale.ROOT,"%.1f %%",100.0*e.ulRetx/e.ulBlocks),e.ulAt);
        if(metric==2) { String m=EmLteScan.modulation(e.ulMod);return m==null?NA:recent(m,e.ulAt); }
        return recent(metric==1?positive(e.ulRb):mcsText(e.ulMcs),e.ulAt);
    }
    private String hopping(int i) {
        EmLteScan.Cc e=em(i);
        String v=e==null||!e.ul||e.ulHop==RadioState.NONE?NA:recent(e.ulHop==0?"Off":"On",e.ulAt);
        IcdNative.Cc c=icd(i);
        return c==null||c.hop==RadioState.NONE?v:or(v,c.hop==0?"Off":"On",c.ulAt);
    }
    private String ulPorts(int i) {
        String ports=events().ulAntennas();
        String v=ports!=null&&(i==0?s.earfcn>=0:em(i)!=null&&em(i).ul)?ports:NA;
        IcdNative.Cc c=icd(i);
        return c==null?v:or(v,positive(c.layers),c.ulAt);
    }
    private String pcmax(int i) {
        IcdNative.Cc c=icd(i);
        return c==null?NA:or(NA,metric(c.pcmax," dBm"),c.pcmaxAt);
    }
    private String limited(int i) {
        IcdNative.Cc c=icd(i);
        return c==null||c.need.limited==RadioState.NONE?NA:or(NA,c.need.text(),c.need.at);
    }
    private void ulCarriers() {
        int[] cols=uplinkCarriers();
        tableHead("",DIM,names(cols.length));
        carrierRow("EARFCN",cols,null,i->ulChannel(i));
        carrierRow("Band/Width",cols,null,i->bandWidth(frequency(i),ulWidth(i)," / "));
        p.observation("cc0_ul_bandwidth",band()+" / "+ulWidth(0),y-6*d);
        carrierRow("TxPower",cols,"ul_pusch",i->txPower(i,0));
        carrierRow("ReTx Rate",cols,null,i->ulField(i,0));
        p.observation("ul_retx",ulField(0,0),y-6*d);
        carrierRow("RB",cols,null,i->ulField(i,1));
        carrierRow("Antennas",cols,"ul_antennas",i->ulPorts(i));
        carrierRow("Hopping",cols,"ul_hopping",i->hopping(i));
        carrierRow("Modulation",cols,null,i->ulField(i,2));
        carrierRow("MCS",cols,null,i->ulField(i,3));
        carrierRow("CQI",cols,null,i->NA);
        String[] names={"16Q Usage","64Q Usage","256Q Usage"};
        for(int m=0;m<3;m++) { final int code=LteTbs.QAM16+m;carrierRow(names[m],cols,null,i->modShare(i,true,code)); }
        carrierRow("Throughput",cols,null,i->ulField(i,4));
        carrierRow("PHICH NACK",cols,"phich_nack",i->phich(i,true));
        carrierRow("ACK / NACK · 5 с",cols,"phich_counts",i->phich(i,false));
        EmLteScan.Mac m=events().mac(slot);
        if(m==null)return;
        boolean here=events().shown(m.phichAt)&&m.earfcn==s.earfcn&&m.pci==s.pci;
        String counts=here?recent(m.sr[0]+" / "+m.sr[2]+" / "+m.sr[3],m.phichAt):NA;
        String each=here&&m.sr[0]>0?recent(String.format(Locale.ROOT,"%.1f",(double)m.sr[1]/m.sr[0]),m.phichAt):NA;
        String period=here&&m.srPeriod>0?m.srPeriod+" мс":NA;
        row("SR: запр./ответ/сбой",counts);p.observation("sr_counts",counts,y-8*d);
        row("SR: передач на запрос",each);p.observation("sr_tx",each,y-8*d);
        row("SR: период",period);p.observation("sr_period",period,y-8*d);
        row("SR: сбоев за замер",Integer.toString(m.srFailed));p.observation("sr_failed",Integer.toString(m.srFailed),y-8*d);
    }

    private void caSummary() {
        int receiving=0;
        for(int i=1;i<ca.length;i++) if(sawPdsch(ca[i])||emReceiving(i))receiving++;
        int listed=0;
        for(int i=1;i<ca.length;i++)if(em(i)!=null)listed++;
        boolean known=validCarrier(pc)||(s.earfcn>=0&&s.earfcn<65535&&s.pci>=0&&s.pci<=503);
        String available=s.caConfiguredCount>=0||listed>0?Integer.toString(Math.max(listed,s.caConfiguredCount)):NA;
        String used=known?Integer.toString(receiving):NA;
        legend("DL SCell: настроено "+available+" · в работе: "+used);
        p.observation("ca_configured_count",available,y-3*d);
        p.observation("ca_receiving_count",used,y-3*d);
    }

    private static boolean validCarrier(RadioState.Carrier c) {
        return c!=null && c.channel>=0 && c.channel<65535 && c.pci>=0 && c.pci<=503;
    }

    private boolean sawPdsch(RadioState.Carrier c) {
        if(c==null)return false;
        for(int i=0;i<2;i++)
            if(positivePdsch(c.dl[i]) || positivePdsch(c.errors[i])) return true;
        return false;
    }

    private boolean positivePdsch(RadioState.DlRow r) {
        return r!=null && r.bound && r.at>0 && r.at>=s.displaySince && r.at<=now && now-r.at<=3000 && (r.tb>0 || r.bps>0);
    }

    private void carrierRoster() {
        legend("Несущие DL · частота по EARFCN");
        heads("EARFCN / PCI","DL МГц","Band / BW");
        for(int i=0;i<ca.length;i++) {
            RadioState.Carrier c=ca[i];
            if(!shownCarrier(i))continue;
            boolean valid=validCarrier(c);
            EmLteScan.Cc e=em(i);
            int channel=valid?c.channel:i==0?s.earfcn:e!=null?e.earfcn:RadioState.NONE;
            int phys=valid?c.pci:i==0?s.pci:e!=null?e.pci:RadioState.NONE;
            double f=RadioState.dlMHz("LTE",channel);
            String freq=Double.isNaN(f)?NA:RadioState.mhz(f)+" MHz";
            String identity=channel>=0&&phys>=0?channel+" / "+phys:NA;
            String tail=combine(i==0?band():band(channel),carrierBw(i));
            row(i==0?"PCell":"SCell "+i,identity,freq,tail);
            p.observation("cc"+i+"_channel",identity,y-8*d);
            p.observation("cc"+i+"_dl_freq",freq,y-8*d);
            p.observation("cc"+i+"_bandwidth",tail,y-8*d);
            if(i==0)bwSource();
            String configured=c!=null&&c.on==0?"Выключена":c!=null&&c.on==1?"Включена":c!=null&&c.configured||i>0&&e!=null?"Настроена":NA;
            String measured=c!=null&&c.active && c.measuredUntil>0 && now<=c.measuredUntil?"Измерена":NA;
            String received=sawPdsch(c)||emReceiving(i)?"Приём PDSCH":i>0&&e!=null?"Нет блоков":NA;
            row("Статус",configured,measured,received);
            p.observation("cc"+i+"_ca_config",configured,y-8*d);
            p.observation("cc"+i+"_ca_meas",measured,y-8*d);
            p.observation("cc"+i+"_ca_rx",received,y-8*d);
            String r0=cw(i,0,false),r1=cw(i,1,false);
            row("DL · CW0 / CW1",r0,r1);
            p.observation("cc"+i+"_cw0_bps",r0,y-8*d);
            p.observation("cc"+i+"_cw1_bps",r1,y-8*d);
            String e0=cw(i,0,true),e1=cw(i,1,true);
            row("BLER · CW0 / CW1",e0,e1);
            p.observation("cc"+i+"_cw0_bler",e0,y-8*d);
            p.observation("cc"+i+"_cw1_bler",e1,y-8*d);
        }
    }
    private String phy(int metric) {
        EmLteScan.Phy a=s.emPhy;
        if(a==null)return NA;
        if(metric==0)return timed(positive(a.dlRb),a.dlAt);
        if(metric==1)return timed(positive(a.ulRb),a.ulAt);
        return timed(positive(a.pmi0),a.pmiAt);
    }

    /** Base-station antenna ports of the PCell; the phone's own receive antennas are not in the report. */
    private String enbTx() {
        EmLteScan.Phy a=s.emPhy;
        return a==null?NA:timed(positive(a.ports),a.portsAt);
    }
    private String emMod(int cw) {
        EmLteScan.Phy a=s.emPhy;
        String m=a==null?null:EmLteScan.modulation(cw==0?a.mod0:a.mod1);
        return m==null?NA:timed(m,a.dlAt);
    }
    private String emUl(int metric) {
        EmLteScan.Phy a=s.emPhy;
        if(a==null)return NA;
        if(metric==0)return timed(mcsText(a.ulMcs),a.ulAt);
        if(metric==1) { String m=EmLteScan.modulation(a.ulMod);return m==null?NA:timed(m,a.ulAt); }
        return a.ulBlocks<=0||a.ulRetx<0?NA:timed(String.format(Locale.ROOT,"%.1f %%",100.0*a.ulRetx/a.ulBlocks),a.ulAt);
    }

    private String sumCw(RadioState.Carrier c) {
        if(c==null||NA.equals(cw(c,0,false))||NA.equals(cw(c,1,false))||c.dl[0].at!=c.dl[1].at)return NA;
        return timed(rate((c.dl[0].bps+c.dl[1].bps)/1e6),c.dl[0].at);
    }
    private static String combine(String a,String b) {
        int age=a.indexOf(" ↺");
        if(age>0&&b.endsWith(a.substring(age)))a=a.substring(0,age); // One shared age is enough.
        return NA.equals(a)&&NA.equals(b)?NA:a+" / "+b;
    }
    private static String band(int f) {
        double[] b=RadioState.lteBand(f);return b==null?NA:"B"+(int)b[0];
    }
    private void cells() {
        row("LTE Band",band());row("Antenna eNB Tx/Dev. Rx",antennas(0));
        row("EARFCN/Freq DL",dlFreq());row("Bandwidth",bw());bwSource();row("RSRQ",unit(tenth(s.earfcn,s.pci,1,held("RSRQ",s.rsrq,""))," dB"));row("Carrier RSSI",held("RSSI",s.rssi," dBm"));
        row("PUSCH/PUCCH TxPower",txPower(0,0),txPower(0,1));row("PDSCH BLER · SIM",held("BLER DL",s.blerDl," %"));
        String ta=timed(positive(s.emMacTa),s.emMacTaAt);
        row("Timing Advance · EM MAC",ta);
        p.observation("ta_em",ta,y-8*d);
        row("Timing Advance · RAR",timed(val(s.accessTa),s.accessTaAt));
        RadioState.Sim a=snap==null?null:snap.androidReference[slot];
        String android=a!=null&&a.lte()&&a.earfcn>=0&&a.earfcn==s.earfcn&&a.pci>=0&&a.pci==s.pci?
            timed(val(a.ta!=null?a.ta:a.lastTa),a.ta!=null?a.taAt:a.lastTaAt):NA;
        row("Timing Advance · Android",android);
        EmLteScan.Sample lost=snap==null?null:snap.unassignedEmTa;
        if(lost!=null)row("EM MAC · SIM не определена",lost.ta+" · "+lost.earfcn+" / "+lost.pci);
        if(valid(s.txDbm))row("Tx по PHR",s.txDbm+" dBm");
        cellTable();
        otherNetworks();
    }
    private void cellTable() {
        title("LTE Cell Table");
        cellRow("","Band","EARFCN","PCI","RSRP","RSRQ","SINR",true);
        cellRow("P",band(),positive(s.earfcn),pci(s.pci),tenth(s.earfcn,s.pci,0,held("RSRP",s.rsrp,"")),tenth(s.earfcn,s.pci,1,held("RSRQ",s.rsrq,"")),held("SINR",s.sinr,""),false);
        for(int i=1;i<ca.length;i++)if(shownCarrier(i))cellRow("S"+i,band(frequency(i)).replaceFirst("^B([0-9])$","B0$1"),positive(frequency(i)),
            pci(validCarrier(ca[i])?ca[i].pci:em(i)==null?RadioState.NONE:em(i).pci),carrierField(i,0,""),carrierField(i,1,""),carrierField(i,2,""),false);
        for(int i=0;i<8;i++) {
            RadioState.Neighbour n=i<s.neighbours.size()?s.neighbours.get(i):null;
            String[] ids=n==null||n.label==null?new String[0]:n.label.split("/");
            int fc=ids.length>=2?number(ids[0]):RadioState.NONE, id=ids.length>=2?number(ids[1]):RadioState.NONE;
            if(bare&&fc<0)continue;
            cellRow("N",band(fc).replaceFirst("^B([0-9])$","B0$1"),positive(fc),pci(id),n==null?NA:tenth(fc,id,0,metric(n.level,"")),n==null?NA:tenth(fc,id,1,metric(n.quality,"")),n==null||Double.isNaN(n.sinr)?NA:String.format(Locale.ROOT,"%.1f",n.sinr),false);
        }
    }
    /** For the pages of a 5G leg: the LTE cells, the matrix and the sessions of its anchor; they return the new y. */
    static float anchorCells(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d,float y) { ExpertLte e=new ExpertLte(p,snap,history,slot,w,d);e.y=y;e.cellTable();return e.y; }
    static float anchorMatrix(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d,float y) { ExpertLte e=new ExpertLte(p,snap,history,slot,w,d);e.y=y;e.matrix(false);return e.y; }
    static float anchorVoice(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d,float screen,float y) { ExpertLte e=new ExpertLte(p,snap,history,slot,w,d);e.screen=screen;e.y=y;e.volte();return e.y; }
    static float anchorSessions(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d,float y) { ExpertLte e=new ExpertLte(p,snap,history,slot,w,d);e.y=y;e.sessions();return e.y; }
    /** The anchor in the words of the matrix. */
    static final class Anchor { String plmn,tac,cellId,band,cell,width,sinr,rsrp,bler,blerUl,mimo,rank,rb,mcs,cqi,mod,phy,mac,macUl,use64,use256,enb;double dl=-1,ul=-1;int layers=RadioState.NONE; }
    static Anchor anchor(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d) {
        ExpertLte e=new ExpertLte(p,snap,history,slot,w,d);
        Anchor a=new Anchor();
        a.plmn=e.plmn().replace(" "," / ");a.tac=positive(e.tac());a.cellId=e.cellId();a.band=e.band();
        a.cell=positive(e.s.earfcn)+" / "+positive(e.s.pci);a.width=e.bandWidth(e.s.earfcn,e.carrierBw(0)," / ");
        a.sinr=e.held("SINR",e.s.sinr," dB");a.rsrp=e.held("RSRP",e.s.rsrp," dBm");a.bler=e.carrierBler(0);a.blerUl=e.held("BLER UL",e.s.blerUl," %");
        a.mimo=e.antennas(0);a.rank=e.emRank(0);a.rb=e.carrierRb(0);
        String mcs=e.dlMcs(mcsText(e.s.mcsDl));
        a.mcs=NA.equals(mcs)&&e.icd(0)!=null&&e.icd(0).mcs[0]>=0?e.or(NA,mcsText(e.icd(0).mcs[0]),e.icd(0).dlAt):mcs;
        IcdNative.Cc c=e.icd(0);
        a.cqi=c==null||c.cqi0==RadioState.NONE?NA:e.recent(Integer.toString(c.cqi0),c.cqiAt);
        a.mod=e.carrierMod(0,0);a.phy=e.carrierRate(0);a.mac=rate(e.s.lteMbps[0]);a.macUl=rate(e.s.lteMbps[1]);
        a.use64=e.modShare(-1,false,LteTbs.QAM16+1);a.use256=e.modShare(-1,false,LteTbs.QAM16+2);
        a.dl=e.s.lteMbps[0];a.ul=e.s.lteMbps[1];
        int eci=e.eci();a.enb=eci>0?(eci>>8)+" / "+(eci&255):NA;
        return a;
    }
    static List<LteSignal> anchorSignals(RadioState.Snap snap,int slot) { return snap==null||snap.expertEvents==null?java.util.Collections.emptyList():snap.expertEvents.signaling(slot); }
    /** The same reading with a tenth when the modem's quarter-dB list has this cell and agrees with it. */
    private String tenth(int channel,int phys,int field,String whole) {
        double[] v=s.levels==null?null:s.levels.get(channel*1000L+phys);
        float shown=leading(whole);
        return v==null||Float.isNaN(shown)||whole.contains("↺")||Math.abs(v[field]-shown)>3?whole:String.format(Locale.ROOT,"%.1f",v[field]);
    }
    private static int number(String s) { try{return Integer.parseInt(s.trim());}catch(NumberFormatException e){return RadioState.NONE;} }
    private void cellRow(String t,String b,String f,String pci,String l,String q,String n,boolean head) { y=p.place("cell",head?"head":t,y);
        String[] cells={t,b,f,pci,l,q,n};
        if(bare)for(int i=0;i<cells.length;i++)if(none(cells[i]))cells[i]="";
        float[] x={.03f,.115f,.25f,.40f,.565f,.74f,.91f};String[] kind={"RSRP","RSRQ","SINR"};
        if(!head)for(int i=4;i<7;i++)if(!cells[i].isEmpty())bar(x[i]*w-.08f*w,y+3*d,.16f*w,18*d,meter(kind[i-4],cells[i]),level(kind[i-4],cells[i]));
        for(int i=0;i<cells.length;i++)if(!cells[i].isEmpty())text(cells[i],x[i]*w,y+17*d,head?11:13,false,head?DIM:TEXT,GraphPainter.CENTER,w*(i>3?.15f:i>1?.14f:.09f));
        // Our own station stands under the page already.
        if(!head&&!t.equals("P"))y+=Nearby.line(p,snap,"LTE",number(f),number(pci.split(" / ")[0]),-1,w,d,y+22*d);
        Relief.rule(p,6*d,w-6*d,y+22*d,0.6f*d,GRID);
        y+=24*d;
    }
    /** Beginning of the frame of the cell on the screen; null when it was measured in another one. */
    private IcdNative.Frame frame() {
        IcdNative.Frame f=s.icdRadio==null?null:s.icdRadio.frame;
        return f==null||f.cell<0||s.earfcn<0||s.pci<0||f.cell!=(s.earfcn<<10|s.pci)||f.start()==RadioState.NONE?null:f;
    }
    private void cellParams() {
        SibCache.Lte cell=s.earfcn>=0&&s.pci>=0?SibCache.get(s.earfcn+"/"+s.pci):null;
        List<Object> rows=CellParams.of(cell==null||cell.si==null?null:cell.si.config,s.earfcn,s.bwMHz,SiteCard.pA(cell==null?null:cell.si));
        if(rows.isEmpty())text("Сота ещё не передала настройки: придут при входе в неё",w/2,y+20*d,13,false,DIM,GraphPainter.CENTER,w-16*d);
        for(Object o:rows)if(o instanceof String) { y=p.place("title",(String)o,y);y+=6*d;text((String)o,8*d,y+17*d,15,true,TEXT,GraphPainter.LEFT,w-16*d);y+=25*d; }
            else row(((String[])o)[0],((String[])o)[1]);
    }
    /** UE Capability Information: what the phone told the network it can do. */
    private void abilities() {
        UeCapability c=events().caps(slot);
        if(c==null)return;
        legend("Возможности телефона, сообщённые сети"+events().capsDate(slot));
        row("Категория DL / UL",c.dl+" / "+(c.ul>0?""+c.ul:NA));
        ability("4×4 MIMO: диапазоны",c.four);ability("256QAM DL: диапазоны",c.dl256);
        ability("64QAM UL: диапазоны",c.ul64);ability("256QAM UL: диапазоны",c.ul256);
        if(c.combos.size()>0)row("Агрегация DL / UL, до",c.most(0)+" / "+c.mostUl()+" нес. · сочетаний "+c.combos.size());
        double[] b=RadioState.lteBand(s.earfcn);int band=b==null?0:(int)b[0],most=band==0?0:c.most(band);
        if(most>0) {
            row("CA с этим Band, до",most+" нес. с B"+band);
            List<String> best=c.best(band);
            for(int i=0;i<best.size()&&i<4;i++)row(i==0?"CA с этим Band":"",best.get(i)+(i==3&&best.size()>4?" и ещё "+(best.size()-4):""));
        }
        ability("5G при LTE (EN-DC)",c.nr);
    }
    private void ability(String label,java.util.Set<Integer> bands) {
        String v=UeCapability.list(bands),every=events().bands(slot);
        if(v!=null)row(label,every!=null&&bands.size()>4&&every.replaceAll(" .*","").equals(v.replace(" ",""))?"все "+bands.size()+" диапазонов":v);
    }
    private void config() {
        double[] b=RadioState.lteBand(s.earfcn);
        String duplex=b==null?NA:b[4]==0?"TDD":b[4]>0?"FDD":"SDL";
        pair("Duplex Mode",duplex,"3GPP Band Number",bandName());
        OtaScan.Ids ids=events().ids(slot);NasIds.Guti g=ids.guti;
        grid(new String[]{"MME Group","MME Code","TMSI"},new String[]{g==null||g.group<0?NA:g.group+ids.gutiDate,g==null?NA:g.code+ids.gutiDate,
            g==null?NA:String.format("H:%08X",g.tmsi)+ids.gutiDate},null,43);
        grid(new String[]{"Phy Cell ID","PhyCellID Group","PhyID"},
            new String[]{positive(s.pci),s.pci>=0?positive(s.pci/3):NA,s.pci>=0?positive(s.pci%3):NA},null,43);
        pair("EARFCN / Frequency DL",dlFreq(),"Bandwidth DL",bw());
        bwSource();
        pair("Cell ID",positive(eci()),"eNB/Cell",eci()>0?(eci()>>8)+" / "+(eci()&255):NA);
        IcdNative.Frame frame=frame();
        int shift=frame==null?RadioState.NONE:frame.after(s.icdRadio.frameBefore);
        pair("Frame Timing",frame==null?NA:frame.start()*IcdNative.Frame.TS+" Ts",
            "Сдвиг к прошлой соте",shift==RadioState.NONE?NA:String.format(Locale.ROOT,"%+.1f мкс",shift/1.92));
        if(shift!=RadioState.NONE)row("Прошлая сота",(s.icdRadio.frameBefore.cell>>10)+" / "+(s.icdRadio.frameBefore.cell&1023));
        String ambr=val(events().ambr(slot)),bands=val(events().bands(slot));
        NasIds.Net data=NasIds.net(slot,false),voice=NasIds.net(slot,true);
        String apn=data==null?NA:val(data.apn);
        for(NasIds.Pdn x:ids.pdns.values())if(NA.equals(apn)&&x.qci!=5)apn=val(x.apn);
        if(NA.equals(apn)&&ids.data!=null&&ids.data.apn!=null)apn=ids.data.apn+NasIds.date(ids.data.wallMs);
        pair("APN",apn,"AMBR DL/UL",ambr);
        p.observation("ambr",ambr,y-11*d);
        boolean present=voice!=null&&!voice.pcscf.isEmpty();
        List<String> csc=present?voice.pcscf:ids.ims==null?java.util.Collections.emptyList():ids.ims.pcscf;
        for(int i=0;i<2;i++)row("P-CSCF #"+(i+1),i<csc.size()?csc.get(i)+(present||ids.pdns.containsValue(ids.ims)?"":NasIds.date(ids.ims.wallMs)):NA);
        grid(new String[]{"Bands"},new String[]{bands},null,43);
        p.observation("ue_bands",bands,y-11*d);
        if(s.timers!=null) {
            grid(new String[]{"T300 / T301","T310 / N310","T311 / N311"},new String[]{s.timers[0]+" / "+s.timers[1]+" мс",
                s.timers[2]+" мс / "+s.timers[3],s.timers[4]+" мс / "+s.timers[5]},null,43);
        }
        networks();
        rrcTimers();
        radioSettings();
        features();
        abilities();
    }
    private static final String[] NB={"4T","2T","T","T/2","T/4","T/8","T/16","T/32"};
    /** What the modem keeps of the networks; a row exists only with its frame. */
    private void networks() {
        EmNetScan.Net n=s.net;
        QosAsked.Told asked=QosAsked.of(slot);
        if(asked!=null&&asked.antenna>0&&now-asked.antennaMs<=150000)
            row("Антенна передачи",asked.antenna+" · B"+asked.antennaBand+(now-asked.antennaMs<=3000?"":" ↺"+(now-asked.antennaMs)/1000+"с"));
        if((n==null||n.voice==null)&&asked!=null&&asked.voice!=null)row("VoLTE в сети",asked.voice?"поддерживается":"нет");
        if((n==null||n.home==null)&&asked!=null&&asked.forbidden!=null)row("Запрещённые сети",asked.forbidden.isEmpty()?"нет":asked.forbidden+" · SIM");
        if(n!=null) {
            if(n.voice!=null)row("VoLTE в сети",n.voice?"поддерживается":"нет");
            if(n.emergency!=null)row("Экстренный вызов по LTE",n.emergency?"поддерживается":"нет");
            if(n.home!=null) {
                if(!n.home.isEmpty())row("Домашняя сеть",n.home);
                row("Эквивалентные сети",n.equivalent.isEmpty()?"нет":n.equivalent);
                row("Запрещённые сети",n.forbidden.isEmpty()?"нет":n.forbidden);
            }
        }
        network();
        for(int i=0;i<2;i++)if(snap!=null&&snap.sims[i].icdRadio!=null) {
            String t=snap.sims[i].icdRadio.outage(now);
            if(t!=null)row("Без сети · SIM "+(i+1),t);
            if(snap.sims[i].icdRadio.lost!=RadioState.NONE)row("Потерь 4G · SIM "+(i+1),Integer.toString(snap.sims[i].icdRadio.lost));
        }
        IcdNative.Radio r=s.icdRadio;
        if(r!=null&&r.tauPeriod>0)row("Период TAU (T3412)",r.tauPeriod%60==0?r.tauPeriod/60+" мин":r.tauPeriod+" с");
        int[] g=r==null?null:r.paging;
        if(g!=null&&s.earfcn>=0&&s.pci>=0&&g[0]==(s.earfcn<<10|s.pci)) {
            row("Цикл пейджинга",g[1]*10+" мс · nB "+NB[g[2]]);
            row("Момент пейджинга","кадр "+g[3]+" из "+g[1]+", подкадр "+g[4]);
        }
    }
    /** Registration, roaming, the networks of SIB1 and the place; a row exists only with its value. */
    private void network() {
        String code=s.android?s.networkCode==null?null:s.networkCode+" (Android)"
            :s.registration!=null&&now<=s.registrationUntil?s.registration+" (MIPC)":meta!=null&&meta.networkCode!=null?meta.networkCode+" (Android)":null;
        if(code!=null)row("Регистрация",code);
        RadioState.Sim phone=meta==null?s:meta;
        if(phone.service!=null)row("Статус сети",phone.service);
        if(phone.roam!=null)row("Роуминг",phone.roam);
        if(phone.homeNetwork!=null)row("Домашняя / текущая сеть",phone.homeNetwork);
        if(s.broadcast!=null&&!s.android&&now<=s.broadcastUntil) {
            StringBuilder b=new StringBuilder();
            for(Object v:s.broadcast)b.append(b.length()>0?", ":"").append(v.toString().replace('-',' '));
            if(b.length()>0)row("PLMN соты · SIB1",b.toString());
        }
        AndroidTold.Told told=snap==null?null:AndroidTold.of(slot);
        if(told!=null)for(String[] r:told.network)row(r[0],r[1]);
        if(s.extra!=null)note(s.extra);
        if(snap!=null&&snap.gps!=null)row("Место",snap.gps);
    }
    /** How long the RRC timers really ran: the answer of the network, the handover, the search for a cell. */
    private void rrcTimers() {
        IcdNative.Radio r=s.icdRadio;
        if(r==null)return;
        int[] show={0,4,7,1};
        String[] what={"ответ на запрос RRC","вход в соту при HO","поиск соты после обрыва","ответ на переустановление"};
        for(int i=0;i<show.length;i++) {
            int[] t=r.rrc[show[i]];
            if(t==null||t[1]==RadioState.NONE&&t[2]==0)continue;
            row(IcdNative.RRC_TIMER[show[i]]+" · "+what[i],(t[1]==RadioState.NONE?"":t[1]+" из "+t[0]+" мс")+(t[2]==0?"":(t[1]==RadioState.NONE?"":" · ")+"истёк: "+t[2]));
        }
        if(r.taken>0)row("Радио занимала другая SIM",r.taken+" раз · всего "+seconds((int)Math.min(Integer.MAX_VALUE,r.takenMs))+" · последний: "+r.takenBy+", "+r.takenLast+" мс");
        if(r.twoSims!=RadioState.NONE)row("Две SIM",r.twoSims==0?"DSDS · один приёмник на двоих":r.twoSims==1?"DR-DSDS · два приёмника":r.twoSims==2?"DSDA":"DR-DSDA");
    }
    /** Cells of the other networks the phone measured on the order of LTE. */
    private void otherNetworks() {
        IcdNative.Radio r=s.icdRadio;
        if(r==null)return;
        if(r.near5g!=null&&now-r.near5gAt<=60000) {
            legend("Соты 5G, измерены из LTE: NR-ARFCN / PCI · RSRP / RSRQ / SINR"+age(r.near5gAt));
            for(int[] c:r.near5g) { row(c[0]+" / "+c[1],String.format(Locale.ROOT,"%.1f дБм / %.1f дБ",c[2]/4.,c[3]/4.)+(c[4]==RadioState.NONE?"":String.format(Locale.ROOT," / %.1f дБ",c[4]/4.)));under("NR",c); }
        }
        if(r.near3g!=null&&r.near3g.length>0&&r.near3gAt>=s.displaySince&&now-r.near3gAt<=60000) {
            legend("Соседи 3G, измерены из LTE: UARFCN / PSC · RSCP / Ec/No"+age(r.near3gAt));
            for(int[] c:r.near3g) { row(c[0]+" / "+c[1],String.format(Locale.ROOT,"%.1f дБм / %.1f дБ",c[2]/4.,c[3]/4.));under("3G",c); }
        }
        if(r.near2g!=null&&r.near2g.length>0&&r.near2gAt>=s.displaySince&&now-r.near2gAt<=60000) {
            legend("Соседи 2G, измерены из LTE: ARFCN / BSIC · RSSI"+age(r.near2gAt));
            for(int[] c:r.near2g) { row(c[0]+" / "+(c[1]<0?"—":ExpertGsm.bsic(c[1])),String.format(Locale.ROOT,"%.1f дБм",c[2]/4.));under("2G",c); }
        }
    }
    private void under(String tech,int[] c) { y+=Nearby.line(p,snap,tech,c[0],c[1],-1,w,d,y-2*d); }
    private String age(long at) { return now-at<=3000?"":" · "+(now-at)/1000+" с назад"; }
    /** Settings from the native ICD records; a row exists only with its record. */
    private void radioSettings() {
        IcdNative.Radio r=s.icdRadio;
        if(r==null||r.cell<0)return;
        if(s.earfcn>=0&&s.pci>=0&&r.cell==(s.earfcn<<10|s.pci)) {
            if(r.maxDl>0&&r.maxUl>0)row("Предел PCell по настройкам DL / UL",String.format(Locale.ROOT,"%.1f / %.1f Мбит/с",r.maxDl/1e6,r.maxUl/1e6));
            if(r.gap!=RadioState.NONE)row("Измерительные паузы",r.gap==0?"нет":"каждые "+r.gap+" мс, сдвиг "+r.gapOffset);
            if(r.srsPeriod!=RadioState.NONE)row("Период SRS",r.srsPeriod==0?"SRS не настроен":r.srsPeriod+" мс");
        }
        if(r.drx!=null) {
            row("DRX",r.drx[0]==0?"выключен":"цикл "+r.drx[0]+" мс, приём "+r.drx[1]+", ожидание "+r.drx[2]);
            if(r.drx[4]>0)row("DRX, короткий цикл",r.drx[4]+" мс, до "+r.drx[5]+" мс");
        }
        if(r.harqUl!=RadioState.NONE) {
            row("Передач HARQ UL, не более",r.harqUl+(r.bundling?" · TTI bundling":""));
            row("Таймеры BSR: период / повтор",timer(r.bsrPeriod)+" / "+timer(r.bsrRetx));
            if(r.srPeriod!=RadioState.NONE)row("Период SR",r.srPeriod==0?"не выделен":r.srPeriod+" мс");
            if(r.taTimer!=RadioState.NONE)row("Таймер TA",r.taTimer==0?"∞":r.taTimer+" мс");
        }
        if(r.events!=null&&r.events.length>0) {
            legend("События измерений: порог или сдвиг · гистерезис, дБ · TTT");
            for(IcdNative.Event e:r.events)row(e.name()+" · "+(e.rat==3?"":e.rat==0?"2G ":e.rat==1?"3G ":e.rat==4?"5G ":"")+e.channel,e.text());
        }
        if(r.service!=null) {
            int[] v=r.service;
            row("Режим телефона",new String[]{"PS mode 2","CS/PS mode 1","CS/PS mode 2","PS mode 1","—"}[v[0]]+(v[2]==0?" · голос важнее":" · данные важнее"));
            row("SMS",v[1]==1?"через IMS":"через сигнализацию (NAS)");
            row("5G в SIB2, по модему",v[4]==1?"сота обещает":"признака нет");
        }
        if(r.ability!=null) {
            int[] v=r.ability;
            row("VoLTE, по модему",v[0]==0?"LTE выключен · "+IcdNative.reason(v[1]):IcdNative.volte(v[2]));
            row("5G SA, по модему",v[3]==1?"разрешён":"выключен"+(v[4]==0?"":" · "+IcdNative.reason(v[4])));
        }
        if(!r.bearers.isEmpty()) {
            legend("Каналы данных LTE: SN · приоритет · сборка · повтор опроса · повторов");
            for(java.util.Map.Entry<Integer,int[]> e:r.bearers.entrySet()) {
                int[] v=e.getValue();boolean am=v[0]==0;
                row("RLC DRB"+e.getKey(),(am?"AM":"UM")+" · "+v[2]+" бит"+(v[7]==RadioState.NONE?"":" · "+v[7])+" · "+v[3]+" мс"+(am?" · "+v[5]+" мс · "+v[6]:""));
            }
        }
        if(r.integrity>0)row("Шифрование / целостность",algorithm("EEA",r.cipher)+" / "+algorithm("EIA",r.integrity));
        if(s.rohc!=null&&r.integrity>0)for(java.util.Map.Entry<Integer,int[]> e:s.rohc.entrySet()) {
            int[] c=e.getValue();
            row("Сжатие RoHC · EPS "+e.getKey(),c[0]==0?"выключено":(c[0]==1?"UL и DL":"только UL")+(c[1]==RadioState.NONE?"":String.format(Locale.ROOT,", профиль 0x%04x",c[1])));
        }
        if(r.txAntenna!=RadioState.NONE&&now-r.txAt<=30000) {
            row("Антенна передачи",recent("№ "+r.txAntenna,r.txAt));
            if(r.txLevels!=null) {
                StringBuilder b=new StringBuilder();
                for(int v:r.txLevels)b.append(b.length()>0?" / ":"").append(v==RadioState.NONE?"—":Integer.toString(v));
                row("RSRP антенн для выбора, dBm",recent(b.toString(),r.txAt));
            }
        }
    }
    private static String timer(int ms) { return ms==65535?"∞":ms==0?NA:ms+" мс"; }
    private static String crc(int[] b,int k) { return b[k+1]+" из "+b[k]; }
    private static String algorithm(String kind,int n) { return kind+n+(n==0?" (без шифра)":n==1?" (SNOW 3G)":n==2?" (AES)":" (ZUC)"); }
    /** With 5G beside LTE the whole of the SIM is not the speed of the PCell. */
    private boolean split() { return s.lteMbps[0]>=0&&s.lteMbps[0]!=s.dlMbps||s.lteMbps[1]>=0&&s.lteMbps[1]!=s.ulMbps; }
    private void data() {
        grid(new String[]{"Thput DL","Thput UL"},new String[]{heldRate("DL",s.dlMbps),heldRate("UL",s.ulMbps)},null,40);
        if(bare) {
            if(!s.carriers.isEmpty())legend("Несущие · Android");
            for(RadioState.Carrier c:s.carriers) {
                int dot=c.label.indexOf(" · ");
                row(dot<0?c.label:c.label.substring(0,dot),bw(c.bwMHz));
            }
            if(s.dlMbps<0&&s.ulMbps<0) { note("Скорость Android отдаёт только для SIM с данными");return; }
            speedChart();
            return;
        }
        dataRow("",DIM,"EARFCN","B/W","Thput","BLER");
        int[] cols=columns();
        for(int i:cols) { // A row per carrier: the second one exists only while the modem reports aggregation.
            String speed=carrierRate(i),loss=carrierBler(i);
            // Without aggregation the SIM total and the PCell are the same thing; the place of an SCell that has gone stays empty.
            if(i==0&&alone(false)&&NA.equals(speed))speed=split()?rate(s.lteMbps[0]):heldRate("DL",s.dlMbps);
            if(i==0&&alone(false)&&NA.equals(loss))loss=held("BLER DL",s.blerDl," %");
            dataRow("D",0xff2f8fc4,positive(frequency(i)),bandWidth(frequency(i),carrierBw(i),"/"),speed,loss);
        }
        y=p.place("gap","D",y);y+=5*d;
        int links=alone(true)?1:2;
        for(int i:uplinkCarriers()) {
            String speed=ulField(i,4),loss=ulField(i,0);
            if(i==0&&links==1&&NA.equals(speed))speed=split()?rate(s.lteMbps[1]):heldRate("UL",s.ulMbps);
            if(i==0&&links==1&&NA.equals(loss))loss=held("BLER UL",s.blerUl," %");
            String channel=ulChannel(i);
            dataRow("U",0xff2cc3e6,channel,NA.equals(channel)?NA:bandWidth(frequency(i),ulWidth(i),"/"),speed,loss);
        }
        IcdNative.Bearer b=s.icdBearer;
        if(b!=null&&b.at>=s.displaySince&&now>=b.at&&now-b.at<=RadioState.STREAM_TIMEOUT) {
            y+=6*d;
            String rlc=timed(b.pdu+" / "+b.retx+" / "+b.nack,b.at),lost=b.pdcp==RadioState.NONE?NA:timed(b.pdcp+" / "+b.pdcpLost,b.at);
            row("RLC DL: PDU / повторы / NACK",rlc);p.observation("rlc_dl",rlc,y-8*d);
            row("PDCP DL: PDU / потеряно",lost);p.observation("pdcp_dl",lost,y-8*d);
            if(b.rlcAt>=s.displaySince) {
                String up=timed(b.rlcPdu+" / "+b.rlcRetx+" / "+b.rlcNack,b.rlcAt);
                row("RLC UL: PDU / повторы / NACK",up);p.observation("rlc_ul",up,y-8*d);
            }
            if(b.ulWait!=RadioState.NONE) {
                String up=timed(b.ulPdu+" / "+b.ulDropped,b.ulAt),wait=recent(b.ulWait+" / "+b.ulWaitMax+" мс",b.ulAt);
                row("PDCP UL: PDU / сброшено",up);p.observation("pdcp_ul",up,y-8*d);
                row("Ожидание в буфере UL: ср. / макс.",wait);p.observation("pdcp_ul_wait",wait,y-8*d);
            }
        }
        // The same of the whole uplink, from EM, when the record of the bearer does not come.
        EmLteScan.Mac wait=events().mac(slot);
        if((b==null||b.ulWait==RadioState.NONE)&&wait!=null&&wait.wait!=RadioState.NONE&&events().shown(wait.waitAt)) {
            String v=recent(wait.wait+" / "+wait.waitMax+" мс",wait.waitAt);
            row("Ожидание в буфере UL: ср. / макс.",v);p.observation("pdcp_ul_wait",v,y-8*d);
        }
        if(wait!=null&&(wait.timed||wait.thrown>0))
            row("Выброшено телефоном UL",wait.thrown+" пак."+(wait.thrown==0?"":" · не ушли за "+timer(wait.thrownTimer)));
        if(wait!=null&&wait.blocks[0]>0)row("Ошибки CRC в MAC DL",crc(wait.blocks,0)+(wait.blocks[2]>0?" · SCell "+crc(wait.blocks,2):""));
        IcdScan.UlGrant grant=s.ulGrant;
        if(grant!=null&&grant.at>=s.displaySince&&now-grant.at<=RadioState.STREAM_TIMEOUT&&grant.granted>0)
            row("Гранты UL: использовано",timed(share(100.0*grant.used/grant.granted)+" из "+grant.granted+" Б",grant.at));
        if(grant!=null&&grant.pending>=0&&grant.at>=s.displaySince&&now-grant.at<=RadioState.STREAM_TIMEOUT)row("Очередь на передачу UL",timed(bytes(grant.pending),grant.at));
        if(grant!=null&&grant.at>=s.displaySince&&now>=grant.at&&now-grant.at<=RadioState.STREAM_TIMEOUT) {
            row("Грантов UL за 100 мс",timed(Integer.toString(grant.grants),grant.at));
            row("BSR доп. / об. / пер. / отм.",timed(grant.paddingBsr+" / "+grant.normalBsr+" / "+grant.periodicBsr+" / "+grant.cancelledBsr,grant.at));
        }
        IcdScan.Bsr report=s.bsr;
        if(report!=null&&report.at>=s.displaySince&&now>=report.at&&now-report.at<=RadioState.STREAM_TIMEOUT) {
            StringBuilder groups=new StringBuilder();
            for(int g=0;g<4;g++)if(report.type==0||report.lcg==g)groups.append(groups.length()>0?" · ":"").append(g).append(": ").append(report.index(g));
            String v=timed(groups+" · "+report.label(),report.at);
            row("Очередь UL (BSR), индекс LCG",v);p.observation("bsr_lcg",v,y-8*d);
        }
        if(s.rlcUl!=null){ String[] l=s.rlcUl.split("\n");for(int i=0;i<l.length;i++)row(i==0?"RLC UL · SIM":"RLC UL · пакеты",l[i]); }
        for(int i:cols) {
            IcdNative.Cc c=icd(i);
            if(c!=null&&c.dlTbs!=RadioState.NONE&&c.dlAt>=s.displaySince)row("Размер блока DL, средний"+(i==0?"":" · SCell "+i),recent(bytes(c.dlTbs),c.dlAt));
        }
        IcdNative.Radio r=s.icdRadio;
        if(r!=null)for(int k=0;k<2;k++)if(r.padding[k]>=0&&r.paddingAt[k]>=s.displaySince)
            row("Заполнение пустыми битами "+(k==0?"DL":"UL"),recent(share(r.padding[k]),r.paddingAt[k]));
        speedChart();
        caSummary();
        carrierRoster();
        unboundPrimary();
    }
    private static String bytes(long v) { return v<10000?v+" Б":String.format(Locale.ROOT,"%.1f КБ",v/1000.); }
    private void note(String t) { y=p.place("note","",y); y+=6*d;text(t,w/2,y+12*d,11,false,DIM,GraphPainter.CENTER,w-16*d);y+=20*d; }
    private static double each(RadioState.Point q,int k) { return q.each==null||k>=q.each.length||q.each[k]<0?Double.NaN:q.each[k]; }
    /** Speed of every carrier, one upon another: their sum is the speed of the SIM. Only while there is or was an aggregation. */
    private void carriersChart() {
        int n=0;double max=.1;
        if(snap!=null)for(RadioState.Point q:snap.history[slot])if(q.each!=null&&q.ms>now-KEPT*1000L) {
            n=Math.max(n,Math.min(5,q.each.length));
            double sum=0;for(int k=0;k<q.each.length;k++)sum+=Math.max(0,q.each[k]);
            max=Math.max(max,sum);
        }
        if(n<2)return;
        y=p.place("title","Скорость по несущим",y);
        y+=8*d;text("Скорость по несущим, Мбит/с",w/2,y+15*d,15,false,TEXT,GraphPainter.CENTER,w-16*d);y+=24*d;
        String[] names=java.util.Arrays.copyOf(new String[]{"PCell","SCell 1","SCell 2","SCell 3","SCell 4"},n);
        double[] fit=speedScale(max),scale={0,fit[1]};double[][] scales=new double[n][];java.util.Arrays.fill(scales,scale);
        plot(names,new int[]{0xff35c4a0,0xffe0a030,0xff2f8fe0,0xffb06ae0,0xffe0607a},scales,new double[]{fit[0],2*fit[0],3*fit[0],4*fit[0]},ExpertLte::each,170,null,true);
        y+=6*d;
    }
    private void speedChart() {
        y+=6*d;
        double max=.1;
        if(snap!=null)for(RadioState.Point q:snap.history[slot])if(q.lte&&q.ms>now-KEPT*1000L)max=Math.max(max,Math.max(q.dl,q.ul));
        double[] fit=speedScale(max),scale={0,fit[1]};double step=fit[0];
        plot(new String[]{"Thput DL","Thput UL"},new int[]{RED,BLUE},new double[][]{scale,scale},new double[]{step,2*step,3*step,4*step},
            (q,k)->!q.lte||(k==0?q.dl:q.ul)<0?Double.NaN:k==0?q.dl:q.ul,220,null);
    }
    private void dataRow(String mark,int color,String channel,String width,String speed,String loss) { y=p.place("data",mark,y);
        boolean head=mark.isEmpty();
        float size=head?12:13;
        if(!head)text(mark,5*d,y+15*d,11,false,color,GraphPainter.LEFT,10*d);
        text(channel,.15f*w,y+15*d,size,false,color,GraphPainter.CENTER,.20f*w);
        text(width,.40f*w,y+15*d,size,false,color,GraphPainter.CENTER,.25f*w);
        text(speed,.65f*w,y+15*d,size,false,color,GraphPainter.CENTER,.25f*w);
        if(!head)bar(.79f*w,y+1*d,.20f*w,18*d,meter("BLER",loss),level("BLER",loss));
        text(loss,.89f*w,y+15*d,size,false,head?DIM:TEXT,GraphPainter.CENTER,.19f*w);
        y+=20*d;
    }

    private void unboundPrimary() {
        String[] rates={NA,NA}, bler={NA,NA};
        for(int i=0;i<2;i++) {
            RadioState.DlRow r=s.unassignedDl[i]; // Only the modem's CC0 index, not a frequency assignment.
            if(r==null||r.bound||r.at<=s.displaySince||r.at>now||now-r.at>RadioState.STREAM_TIMEOUT)continue;
            if((r.tb>0||r.bps>0)&&NA.equals(cw(0,i,false))) rates[i]=timed(rate(r.bps/1e6),r.at);
            if(r.tb>0&&NA.equals(cw(0,i,true))) bler[i]=timed(r.bler+" %",r.at);
        }
        if(NA.equals(rates[0])&&NA.equals(rates[1])&&NA.equals(bler[0])&&NA.equals(bler[1]))return;
        legend("PDSCH · CC0, частота не подтверждена");
        heads("CW0","CW1");
        row("DL",rates);
        for(int i=0;i<2;i++) p.observation("unbound_cc0_cw"+i+"_bps",rates[i],y-8*d);
        row("BLER",bler);
        for(int i=0;i<2;i++) p.observation("unbound_cc0_cw"+i+"_bler",bler[i],y-8*d);
    }
    private void dedicated() {
        // As NSG: the share of each prefix; a cell has one of them, so it is all or nothing.
        grid(new String[]{"Norm DL CP","Ext DL CP","Current UL CP"},new String[]{s.dlPrefix==0?"100 %":s.dlPrefix==1?"0 %":NA,s.dlPrefix==1?"100 %":s.dlPrefix==0?"0 %":NA,at(events().rach(slot),14)},null,42);
        grid(new String[]{"RS SINR","PUSCH TxPower","PUCCH TxPower"},new String[]{held("SINR",s.sinr," dB"),txPower(0,0),txPower(0,1)},null,42);
        modGrid(false);
        modGrid(true);
        String dl=carrierRb(0),ul=ulField(0,1);
        heads("Downlink","Uplink");
        row("RB PCell · EM",dl,ul);
        p.observation("rb_dl",dl,y-8*d);p.observation("rb_ul",ul,y-8*d);
        double[] scale={0,100};
        plot(new String[]{"64QAM DL(%)","256QAM DL(%)","64QAM UL(%)","256QAM UL(%)","Resource Blocks"},new int[]{CYAN,0xfff0857c,YELLOW,0xffef8f2e,LEAF},
            new double[][]{scale,scale,scale,scale,scale},new double[]{80,60,40,20},(q,k)->q.load[k],230,null);
        for(int i:columns()) {
            IcdNative.Cc c=icd(i);
            if(c==null||c.cfiAt<s.displaySince)continue;
            int n=c.cfi[0]+c.cfi[1]+c.cfi[2];
            if(n>0)row("PDCCH 1 / 2 / 3 символа"+(i==0?"":" · SCell "+i),recent(share(100.0*c.cfi[0]/n)+" / "+share(100.0*c.cfi[1]/n)+" / "+share(100.0*c.cfi[2]/n),c.cfiAt));
        }
        IcdNative.Radio r=s.icdRadio;
        if(r==null)return;
        String awake=r.awake==RadioState.NONE?NA:recent(r.awake+" %",r.awakeAt),heat=r.temperature==RadioState.NONE?NA:recent(r.temperature+" °C",r.temperatureAt);
        // Both exist only with the native ICD records.
        if(!NA.equals(awake))row("DRX: приём активен",awake);
        if(!NA.equals(heat))row("Температура RF модема",heat);
    }
    /** Share of the new blocks with this modulation; carrier -1 is all carriers of the SIM. */
    private String modShare(int carrier,boolean ul,int code) {
        String v=dspShare(carrier,ul,code);
        // One SIM-wide share needs every carrier; the native records give it only where the PCell is alone.
        IcdNative.Cc c=NA.equals(v)&&(carrier>=0||alone(ul))?icd(Math.max(0,carrier)):null;
        if(c==null)return v;
        int[] use=ul?c.ulShare:c.dlShare;
        int sum=use[0]+use[1]+use[2]+use[3];
        return sum==0?v:or(v,share(100.0*use[code-LteTbs.QPSK]/sum),ul?c.ulAt:c.dlAt);
    }
    private String dspShare(int carrier,boolean ul,int code) {
        LteModulation.Shares m=s.modulation;
        if(m==null)return NA;
        double v=m.recent(carrier,ul,code,now);
        return Double.isNaN(v)?NA:timed((v>0&&v<1?"<1":Long.toString(Math.round(v)))+" %",m.at(carrier,ul));
    }
    private void modGrid(boolean ul) {
        String way=ul?" UL":" DL";
        String[] keys=new String[4],vals=new String[4];
        for(int i=0;i<4;i++) { keys[i]=(i==0?"QPSK":i==1?"16QAM":i==2?"64QAM":"256QAM")+way;vals[i]=modShare(-1,ul,LteTbs.QPSK+i); }
        grid(keys,vals,new int[]{1,1,1,1},42);
        for(int i=0;i<4;i++)p.observation("mod_share_"+(ul?"ul":"dl")+i,vals[i],y-11*d);
    }
    private static final int CYAN=0xff53bfe3,YELLOW=0xffe6cf3f,LEAF=0xff6fbf3a;
    /** Seconds a chart shows, and the time its speed scale is taken from. */
    /** The lowest chart that still can be read, dp. */
    static final int LEAST=150;
    static final int SPAN=60,KEPT=7*86400;
    private int span=ChartHand.span;
    private boolean zoom=true;
    /** Names of the lines for the read-out when the page draws its own legend. */
    private String[] read;
    interface Sample { double of(RadioState.Point q,int k); }
    private static double known(int v) { return v==RadioState.NONE?Double.NaN:v; }

    private static double level(RadioState.Point q,int k) { return k<7?known(q.rf[k]):q.more==null||q.more[k-7]==Short.MIN_VALUE?Double.NaN:q.more[k-7]; }
    private void signal() {
        y=p.place("chart","",y);
        String[] names={"RSRP","RSRP S1","RSSI","RSSI S1","SINR","SINR S1","PUSCH TxPower","RSRP S2","SINR S2","RSRP S3","SINR S3","RSRP S4","SINR S4"},units={"dBm","dBm","dBm","dBm","dB","dB","dBm","dBm","dB","dBm","dB","dBm","dB"};
        int[] colors={BLUE,0xff59bdd7,RED,0xffbc2929,AMBER,0xffff8f20,VIOLET,0xff35c4a0,0xffc8d050,0xff8fa8ff,0xffe08bd0,0xff9aa0a8,0xffd0a880};
        double[][] scale=new double[names.length][];
        int shown=0;
        for(int k=0;k<names.length;k++) {
            final int line=k;
            scale[k]=k<4||k>6&&k%2==1?new double[]{-140,-40}:k!=6?new double[]{-20,35}:new double[]{-30,26};
            boolean any=false;
            if(snap!=null)for(RadioState.Point q:snap.history[slot])any|=q.ms<=now&&!Double.isNaN(level(q,line));
            // S2 and further only where the network has added them.
            if((bare||k>6)&&!p.keep("line "+names[k],any))continue;
            float x=w/2*(shown%2)+12*d;
            boolean on=swatch(names,k,x,y+4*d,8*d,7*d,colors[k]);
            text(names[k]+" · "+(any?units[k]:NA),x+12*d,y+11*d,11,false,on?TEXT:OFF,GraphPainter.LEFT,w/2-28*d);
            if(++shown%2==0)y+=16*d;
        }
        if(shown%2==1)y+=16*d;
        read=names;
        plot(null,colors,scale,new double[]{-60,-80,-100,-120},(q,k)->level(q,k),250,"RSRP/RSSI −140…−40 dBm · SINR −20…35 dB"+(bare?"":" · Tx −30…26 dBm"));
    }

    /**
     * One chart to the present. Right of the slider a second always has the same width; what goes past the slider is pressed together
     * with all the rest of the record on its left. names: legend with the present values and, for shares, the means of the record;
     * null when the page has its own; scales: {low, high} of each line, digits of the first one.
     */
    private void plot(String[] names,int[] colors,double[][] scales,double[] digits,Sample v,float least,String note) { plot(names,colors,scales,digits,v,least,note,false); }
    private static final int OFF=0xff6a6a6a;
    /** The mark of a line in the legend, an empty one when it is switched off; the half of the row is for the finger. */
    private boolean swatch(String[] names,int k,float x,float top,float wide,float high,int color) {
        String key=ChartHand.key(names,k);
        boolean on=!ChartHand.hidden.contains(key);
        p.rect(x,top,x+wide,top+high,1*d,on?color:OFF);
        if(!on)p.rect(x+d,top+d,x+wide-d,top+high-d,.5f*d,BG);
        p.legend(key,x-4*d,y,x-4*d+w/2,y+16*d);
        return on;
    }
    /** whole: the lines are parts of 100 % and lie one upon another. */
    private void plot(String[] names,int[] colors,double[][] scales,double[] digits,Sample all,float least,String note,boolean whole) {
        if(names!=null)y=p.place("chart","",y);
        String[] keys=names==null?read:names;
        boolean[] off=new boolean[scales.length];int axis=-1;
        for(int k=0;k<off.length;k++) { off[k]=keys!=null&&k<keys.length&&ChartHand.hidden.contains(ChartHand.key(keys,k));if(axis<0&&!off[k])axis=k; }
        Sample v=(q,k)->off[k]?Double.NaN:all.of(q,k);
        java.util.ArrayList<RadioState.Point> points=new java.util.ArrayList<>(),line=new java.util.ArrayList<>();
        long join=zoom?RadioState.JOIN_MS:20000,first=now;
        if(snap!=null)for(RadioState.Point q:snap.history[slot])if(q.ms<=now) { points.add(q);first=Math.min(first,q.ms); }
        if(zoom&&snap!=null)for(RadioState.Point q:snap.line!=null?snap.line:snap.history[slot])if(q.ms<=now) { line.add(q);first=Math.min(first,q.ms); }
        boolean ribbon=Timeline.known(line);
        int lines=names==null?scales.length:Math.min(names.length,scales.length);
        float left=8*d,right=w-8*d;
        ChartHand.Area area=new ChartHand.Area(left,0,right,1,now,span,zoom);
        if(zoom)area.split(ChartHand.split,first);
        long start=area.cut>left?area.from:now-span*1000L;
        ChartPane time=new ChartPane(0,0,1,1,start,now,join);
        boolean any=false;
        boolean[] seen=new boolean[lines];double[] last=new double[lines],mean=new double[lines];
        int most=-1;
        for(int k=0;k<lines;k++) {
            last[k]=Double.NaN;
            for(RadioState.Point q:points)if(q.ms>=start-join) { double x=all.of(q,k);if(!Double.isNaN(x)) { any|=!off[k];seen[k]=true;last[k]=now-q.ms<=join?x:Double.NaN; } }
            mean[k]=time.average(points,all,k);
            if(whole&&!off[k]&&mean[k]>0&&(most<0||mean[k]>mean[most]))most=k;
        }
        if(names!=null) {
            int shown=0;
            for(int k=0;k<lines;k++) {
                if(bare&&!p.keep("line "+names[k],seen[k]))continue; // Only the lines that are there.
                float x=w/2*(shown%2)+12*d;
                boolean on=swatch(names,k,x,y+5*d,9*d,7*d,colors[k]);
                boolean part=names[k].endsWith("(%)");
                text((part?names[k].substring(0,names[k].length()-3):names[k])+" · "+(Double.isNaN(last[k])?NA:shown(names[k],last[k])+(part?" %":""))
                    +(part&&!Double.isNaN(mean[k])?" · ср. "+Math.round(mean[k])+" %":""),x+13*d,y+12*d,11,k==most,on?TEXT:OFF,GraphPainter.LEFT,w/2-27*d);
                if(++shown%2==0)y+=16*d;
            }
            if(shown%2==1)y+=16*d;
        }
        float top=y+8*d,tail=(note==null?20:38)*d,strip=ribbon?16*d:0,height=Math.max(Math.min(least,LEAST)*d,Math.max(least*d,screen-1-top-tail-strip-14*d)-p.give()),bottom=top+height;
        area=new ChartHand.Area(left,top,right,bottom,now,span,zoom);
        if(zoom)area.split(ChartHand.split,first);
        float cut=area.cut,scale=(right-left)/(span*1000f);
        boolean two=cut>left,pressed=two&&area.pressed();
        int parts=span>120?span/60:6,each=zoom&&parts==6?2:1;
        p.shade(left,top,right,bottom,0,Relief.white(0x17),Relief.white(0x03),true);
        for(int i=0;i<=parts;i++) {
            float x=left+(right-left)*i/parts;
            if(pressed&&x<cut)continue;
            p.line(x,top,x,bottom,.8f*d,GRID);
            int back=span/parts*(parts-i);
            if(i==0||(parts-i)%each!=0||pressed&&x-22*d<cut)continue;
            text(back==0?"сейчас":span>SPAN&&back%60==0?"−"+back/60+" мин":"−"+back+" с",i==parts?right:x,bottom+12*d,10,false,DIM,i==parts?GraphPainter.RIGHT:GraphPainter.CENTER,44*d);
        }
        if(pressed)oldTimes(area,bottom);
        p.line(left,top,right,top,.8f*d,GRID);p.line(left,bottom,right,bottom,.8f*d,GRID);
        java.util.List<Timeline.Mark> marks=ribbon?Timeline.marks(line,snap.expertEvents==null?java.util.Collections.emptyList():snap.expertEvents.events(slot)):java.util.Collections.emptyList();
        // Left of the slider the readings may be thinned ones.
        long wide=area.mid-area.from,step=span>120?whole?3000:2000:0,oldStep=pressed?Math.max(step,Math.round(wide*1.5*d/(cut-left))):step;
        if(oldStep<1500)oldStep=0;
        long far=pressed?Math.max(join,3*Math.max(oldStep,(now-first)/RadioState.HISTORY_OLD)):join;
        ChartPane main=new ChartPane(cut,top,right,bottom,two?area.mid:now-span*1000L,now,join),old=two?new ChartPane(left,top,cut,bottom,area.from,area.mid,far):null;
        int drawn=0;for(int k=0;k<lines;k++)if(seen[k]&&!off[k])drawn++;
        main.bare=drawn>3;if(old!=null)old.bare=main.bare;
        if(!whole)marks(marks,area,main,old,pressed,scale);
        if(ribbon) {
            Timeline.ribbon(p,line,now,join,scale,cut,right,bottom+17*d,d);
            if(two)Timeline.ribbon(p,line,area.mid,far,(cut-left)/wide,left,cut,bottom+17*d,d);
        }
        if(whole) {
            if(two)old.stack(p,old.samples(points,v,lines,oldStep),lines,scales[0][1],now,colors);
            main.stack(p,main.samples(points,v,lines,step),lines,scales[0][1],now,colors);
        }
        // The digits are of the first line; when all the lines of that scale are off, of the first one left.
        boolean own=true;
        for(int k=0;k<lines;k++)own&=off[k]||k>0&&!seen[k]||!java.util.Arrays.equals(scales[k],scales[0]);
        if(!own||axis<0||axis>=lines)axis=0; else digits=digits(scales[axis]);
        boolean down=axis>0&&keys!=null&&keys[axis].equals("TxPower");
        double low=scales[axis][0],high=scales[axis][1];
        for(double digit:digits) {
            if(digit<=low||digit>=high)continue;
            float yy=(float)(top+height*(high-digit)/(high-low));
            p.line(left,yy,right,yy,.8f*d,whole?0x30000000:GRID);
            String s=RadioState.mhz(Math.round((down?0-digit:digit)*1000)/1000.);
            if(whole)p.rect(left,yy-11*d,left+p.measure(s,10*d,false)+4*d,yy,2*d,0xb0141414);
            text(s,left+2*d,yy-2*d,10,false,DIM,GraphPainter.LEFT,44*d);
        }
        if(whole)marks(marks,area,main,old,pressed,scale);
        else {
            java.util.List<double[]> samples=main.samples(points,v,lines,step),before=two?old.samples(points,v,lines,oldStep):null;
            for(int k=0;k<lines;k++)if(seen[k]&&!off[k]) {
                if(two)old.curve(p,before,k,scales[k][0],scales[k][1],now,(pressed?1.3f:1.8f)*d,colors[k]);
                main.curve(p,samples,k,scales[k][0],scales[k][1],now,1.8f*d,colors[k]);
            }
        }
        if(!any)text(all(off)?"Все линии выключены":NA,(left+right)/2,top+height/2,all(off)?13:17,false,DIM,GraphPainter.CENTER,w/2);
        if(note!=null)legendAt(note,bottom+strip+29*d);
        // The slider: a plain line.
        if(zoom)p.line(cut,top-4*d,cut,bottom+strip,2.5f*d,TEXT);
        p.chart(area);
        if(any&&zoom&&area.shows(ChartHand.at))readOut(area,points,line,names==null?read:names,lines,colors,v,far);
        y=bottom+strip+tail;
    }
    /** All the marks right of the slider; in the pressed part only the drops, there is no room for more. */
    private void marks(java.util.List<Timeline.Mark> marks,ChartHand.Area a,ChartPane main,ChartPane old,boolean pressed,float scale) {
        if(marks.isEmpty())return;
        Timeline.lines(p,marks,now,scale,main.left,main.right,main.top,main.bottom,d);
        if(old==null)return;
        if(!pressed) { Timeline.lines(p,marks,a.mid,scale,old.left,old.right,old.top,old.bottom,d);return; }
        for(Timeline.Mark m:marks)if(m.kind==Timeline.DROP&&m.at>=old.from&&m.at<old.to)p.line(old.x(m.at),old.top,old.x(m.at),old.bottom,1*d,0xffff3d3d);
    }
    private static boolean all(boolean[] off) { for(boolean o:off)if(!o)return false;return true; }
    /** Round figures for a scale, three to six of them. */
    static double[] digits(double[] scale) {
        double wide=scale[1]-scale[0],step=Math.pow(10,Math.floor(Math.log10(wide/3)));
        for(double m:new double[]{5,2})if(wide/(step*m)>=3) { step*=m;break; }
        java.util.List<Double> l=new java.util.ArrayList<>();
        for(double x=(Math.floor(scale[0]/step)+1)*step;x<scale[1]-step*.05;x+=step)l.add(x);
        double[] out=new double[l.size()];for(int i=0;i<out.length;i++)out[i]=l.get(i);
        return out;
    }
    private static final int[] TIMES={10,20,30,60,120,300,600,900,1800,3600,7200,14400,28800,86400};
    /** The axis of the pressed part: round times ago with room for their names. */
    private void oldTimes(ChartHand.Area a,float at) {
        double second=(a.cut-a.left)*1000./(a.mid-a.from);
        int step=TIMES[TIMES.length-1];
        for(int t:TIMES)if(t*second>=48*d) { step=t;break; }
        boolean named=false;
        for(long back=((now-a.mid)/1000/step+1)*step;back*1000<=now-a.from;back+=step) {
            float x=a.x(now-back*1000);
            p.line(x,a.top,x,a.bottom,.8f*d,GRID);
            if(x-23*d<a.left||x+23*d>a.cut)continue;
            text("−"+ago(back),x,at+12*d,10,false,DIM,GraphPainter.CENTER,46*d);named=true;
        }
        // Too narrow for a round time: how long the record is.
        if(!named&&a.cut-a.left>=30*d)text("−"+ago((now-a.from)/1000/60*60==0?(now-a.from)/1000:(now-a.from)/60000*60),a.left,at+12*d,10,false,DIM,GraphPainter.LEFT,a.cut-a.left-2*d);
    }
    static String ago(long s) {
        return s<60||s<120&&s%60!=0?s+" с":s<3600?s/60+" мин"+(s%60==0?"":" "+s%60+" с"):s/3600+" ч"+(s%3600/60==0?"":" "+s%3600/60+" мин");
    }
    /** The moment under the finger: its time, the network and the readings nearest to it. */
    private void readOut(ChartHand.Area a,java.util.List<RadioState.Point> points,java.util.List<RadioState.Point> line,String[] names,int lines,int[] colors,Sample v,long far) {
        long at=ChartHand.at;
        float x=a.x(at);
        p.line(x,a.top,x,a.bottom,1.5f*d,0xffffffff);
        java.util.List<String> rows=new java.util.ArrayList<>();java.util.List<Integer> ink=new java.util.ArrayList<>();
        rows.add(new java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(new java.util.Date(System.currentTimeMillis()-(now-at)))+" · −"+ago((now-at)/1000));ink.add(TEXT);
        RadioState.Point net=near(line,at,null,0,at<a.mid?far:3000);
        if(net!=null&&net.net!=Timeline.NO) { rows.add(Timeline.SHORT[net.net]+(net.pci==RadioState.NONE?"":" · "+(net.net==Timeline.G2?"BSIC "+Integer.toString(net.pci,8):net.net==Timeline.G3?"PSC "+net.pci:"PCI "+net.pci)));ink.add(DIM); }
        for(int k=0;k<lines&&names!=null&&k<names.length;k++) {
            RadioState.Point q=near(points,at,v,k,at<a.mid?far:3000);
            if(q==null)continue;
            boolean part=names[k].endsWith("(%)");
            rows.add((part?names[k].substring(0,names[k].length()-3):names[k])+": "+shown(names[k],v.of(q,k))+(part?" %":""));ink.add(colors[k]);
        }
        if(rows.size()==1) { rows.add("нет данных");ink.add(DIM); }
        float wide=0;for(String r:rows)wide=Math.max(wide,p.measure(r,11*d,false));
        wide+=12*d;
        float l=x+8*d+wide>a.right?x-8*d-wide:x+8*d,t=a.top+26*d;
        l=Math.max(a.left,l);
        Relief.card(p,d,l,t,l+wide,t+(rows.size()*15+6)*d,7*d,0xff333a44);
        for(int i=0;i<rows.size();i++)p.text(rows.get(i),l+6*d,t+(15*i+14)*d,11*d,false,ink.get(i),GraphPainter.LEFT);
    }
    private static RadioState.Point near(java.util.List<RadioState.Point> points,long at,Sample v,int k,long far) {
        RadioState.Point best=null;
        for(RadioState.Point q:points)if((v==null||!Double.isNaN(v.of(q,k)))&&Math.abs(q.ms-at)<=far&&(best==null||Math.abs(q.ms-at)<Math.abs(best.ms-at)))best=q;
        return best;
    }
    /** The power of 2G and 3G is drawn downwards, with the opposite sign: the figure is the true one. */
    private static String shown(String name,double v) { return figure(name.equals("TxPower")?0-v:v); }
    private static String figure(double v) { return String.format(Locale.ROOT,v==Math.rint(v)||Math.abs(v)>=100?"%.0f":"%.1f",v); }
    /** {step of the grid, top of the scale} for a speed: the top is one of 0.4, 0.8, 2, 4, 8, 20 … and so changes seldom. */
    static double[] speedScale(double max) {
        double step=Math.pow(10,Math.floor(Math.log10(Math.max(.1,max)/4))),unit=Math.max(.1,max)/4/step;
        step*=unit<=1.0001?1:unit<=2?2:unit<=5?5:10;
        return new double[]{step,4.2*step};
    }
    /** The same chart and list for the 2G pages; they return the new y. */
    static float plot(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen,float y,String[] names,int[] colors,double[][] scales,double[] digits,Sample v) {
        return plot(p,snap,slot,w,d,screen,y,SPAN,names,colors,scales,digits,v);
    }
    static float plot(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen,float y,int seconds,String[] names,int[] colors,double[][] scales,double[] digits,Sample v) {
        ExpertLte e=new ExpertLte(p,snap,null,slot,w,d);e.y=y;e.screen=screen;if(seconds!=SPAN) { e.span=seconds;e.zoom=false; }
        e.plot(names,colors,scales,digits,v,300,null);
        return e.y;
    }
    static float events(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen,float y) {
        ExpertLte e=new ExpertLte(p,snap,null,slot,w,d);e.y=y;e.screen=screen;
        e.events(e.events().events(slot));
        return e.y;
    }
    static float faults(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float y) { return FaultLog.draw(p,snap==null?null:snap.faults.get(slot),w,d,y); }
    static float flow(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float y) {
        if(snap!=null)y=NrCheck.draw(p,snap.nrCheck[slot],w,d,y);
        if(snap!=null&&snap.expertEvents!=null)y=CallPath.draw(p,snap.expertEvents.fallback[slot],w,d,y);
        return SignalFlow.draw(p,snap==null||snap.expertEvents==null?null:snap.expertEvents.flow(slot),snap==null?null:snap.sims[slot].tech,w,d,y);
    }
    private void legendAt(String text,float at) { text(text,8*d,at,10,false,DIM,GraphPainter.LEFT,w-16*d); }
    private ExpertLteEvents events() { return snap==null||snap.expertEvents==null?ExpertLteEvents.EMPTY:snap.expertEvents; }
    private void rach() {
        String[] a=events().rach(slot);
        grid(new String[]{"RRC State"},new String[]{!NA.equals(at(a,0))?at(a,0):val(s.rrc)},null,44);
        String emm=s.icdRadio==null?null:IcdNative.emm(s.icdRadio.emm,s.icdRadio.emmSub);
        if(emm!=null) { grid(new String[]{"EMM State"},new String[]{emm},null,44);p.observation("emm_state",emm,y-13*d); }
        grid(new String[]{"Reason"},new String[]{at(a,1)},null,44);
        p.observation("rach_reason",at(a,1),y-13*d);
        grid(new String[]{"Последний RLF · эта SIM"},new String[]{at(a,18)},null,44);
        p.observation("rach_last_rlf",at(a,18),y-13*d);
        EmLteScan.Mac m=events().mac(slot);
        String handover=m!=null&&m.handover>=0&&events().shown(m.handoverAt)?timed(m.handover+" мс",m.handoverAt):NA;
        IcdNative.Radio r=s.icdRadio;
        if(r!=null&&events().shown(r.handoverAt)&&(NA.equals(handover)||r.handover==2&&r.handoverAt>m.handoverAt))
            handover=timed((r.handover==1?"":"не выполнен: "+handoverFailure(r.handoverCause)+" · ")+r.handoverMs+" мс",r.handoverAt);
        grid(new String[]{"Длительность хэндовера · MAC"},new String[]{handover},null,44);
        p.observation("handover_ms",handover,y-13*d);
        pair("C-RNTI",at(a,2),"RA-RNTI",at(a,3));
        p.observation("rach_ra_rnti",at(a,3),y-11*d);
        pair("Initial Tx Power",at(a,4),"Current Tx Power",at(a,5));
        p.observation("rach_initial_power",at(a,4),y-11*d); p.observation("rach_current_power",at(a,5),y-11*d);
        pair("Max Preambles",at(a,6),"Preamble Step",at(a,7));
        p.observation("rach_max_preambles",at(a,6),y-11*d); p.observation("rach_power_step",at(a,7),y-11*d);
        pair("Preamble TX Count · MAC",at(a,8),"Access Delay",at(a,9));
        p.observation("rach_preambles",at(a,8),y-11*d); p.observation("rach_access_delay",at(a,9),y-11*d);
        pair("Preamble Index",at(a,20),"PRACH Config Index",at(a,21));
        p.observation("rach_preamble_index",at(a,20),y-11*d); p.observation("rach_prach_config",at(a,21),y-11*d);
        grid(new String[]{"Этапы доступа от начала"},new String[]{at(a,19)},null,44);
        grid(new String[]{"Type"},new String[]{at(a,10)},null,44);
        p.observation("rach_type",at(a,10),y-11*d);
        grid(new String[]{"Result"},new String[]{at(a,11)},null,44);
        p.observation("rach_result",at(a,11),y-13*d);
        grid(new String[]{"Статус отчёта MAC"},new String[]{at(a,16)},null,44);
        p.observation("rach_mac_status",at(a,16),y-13*d);
        pair("Contention Resolution Timer",at(a,12),"RAR Window",at(a,13));
        p.observation("rach_cr_timer",at(a,12),y-11*d); p.observation("rach_rar_window",at(a,13),y-11*d);
        IcdNative.Access set=events().access(slot);
        if(set!=null) {
            pair("Preamble Target",set.target+" dBm","Msg3 HARQ",Integer.toString(set.msg3));
            pair("Преамбулы группы A / B",set.groupA+" / "+set.groupB,"Msg2 / весь доступ",
                r!=null&&events().shown(r.accessAt)?timed(r.answerMs+" / "+r.accessMs+" мс",r.accessAt):NA);
        }
        grid(new String[]{"Источник настроек RACH · эта PCell"},new String[]{at(a,17)},null,44);
        p.observation("rach_sib2_source",at(a,17),y-13*d);
        grid(new String[]{"Предыдущий успешный доступ · отчёт UE / этой SIM"},new String[]{at(a,15)},null,47);
        p.observation("rach_ue_history",at(a,15),y-16*d);
        legend("История отчётов UE · R9 · новые сверху");
        reportRow(new String[]{"Время отчёта","Преамбул","Конфликт"},DIM);
        for(int i=0;i<ExpertLteEvents.R9_ROWS;i++) report("rach_r9_"+(i+1),events().r9(slot,i));
        legend("Неудачные подключения · отчёт UE R11");
        reportRow(new String[]{"Время отчёта","Преамбул","Конфликт","Макс. Tx","От сбоя"},DIM);
        for(int i=0;i<ExpertLteEvents.R11_ROWS;i++) report("rach_r11_"+(i+1),events().r11(slot,i));
        ModemCounters.Sim c=events().counters(slot);
        legend("Счётчики модема · эта SIM · накоплено");
        grid(new String[]{"HO успех/сбой","TAU всего/ОК","Attach всего/ОК"},new String[]{
            of(c,ModemCounters.HO_OK,ModemCounters.HO_FAIL),of(c,ModemCounters.TAU,ModemCounters.TAU_OK),of(c,ModemCounters.ATTACH,ModemCounters.ATTACH_OK)},null,42);
        grid(new String[]{"Auth всего/ОК","CSFB успех/сбой","Потери LTE"},new String[]{
            of(c,ModemCounters.AUTH,ModemCounters.AUTH_OK),of(c,ModemCounters.CSFB_OK,ModemCounters.CSFB_FAIL),count(c,ModemCounters.LTE_LOST)},null,42);
        EmLteScan.Mac mac=events().mac(slot);
        if(mac!=null&&mac.accesses!=null&&mac.accesses[0]>0) {
            int[] n=mac.accesses;
            legend("Случайный доступ · с начала записи, по счётчикам MAC");
            row("Доступы: успешно / всего",n[1]+" / "+n[0]);
            row("Преамбул отправлено / ответов RAR",n[2]+" / "+n[3]);
        }
        if(r!=null&&r.noAnswer+r.noMsg4+r.backoff+r.unaligned>0) {
            legend("Сбои доступа · с начала записи, по таймерам MAC");
            grid(new String[]{"Без RAR / подряд","Без Msg4","Backoff","Потеря синхр. UL"},new String[]{r.noAnswer+" / "+r.silentMost,Integer.toString(r.noMsg4),
                Integer.toString(r.backoff),Integer.toString(r.unaligned)},null,42);
        }
        if(!s.android&&s.earfcn>=0)row("Хэндоверов / освобождений за запись",s.handovers+" / "+s.releases);
        if(s.mobility==null||s.mobility.isEmpty())return;
        legend("Мобильность · успешно / попыток · накоплено модемом");
        for(java.util.Map.Entry<Integer,int[]> e:s.mobility.entrySet()) {
            int[] n=e.getValue();
            row(mobility(e.getKey()),n[1]+" / "+n[0]+(n[0]>0?" · "+Math.round(100.0*n[1]/n[0])+" %":""));
        }
    }
    private static String handoverFailure(int cause) {
        return cause==2?"неверная конфигурация":cause==3?"сбой физического канала":cause==4||cause==5?"сбой RACH":"другая причина";
    }
    /** Procedures of the ICD record 0x7626; the rest are the same between radio technologies. */
    private static String mobility(int id) {
        switch(id) {
            case 0: return "Перевыбор LTE";
            case 5: return "HO внутри соты";
            case 6: return "HO между сотами";
            case 12: return "HO FDD → TDD";
            case 13: return "HO TDD → FDD";
            case 20: return "Перевыбор FDD → TDD";
            case 21: return "Перевыбор TDD → FDD";
            case 30: return "Redirect FDD → TDD";
            case 31: return "Redirect TDD → FDD";
            case 56: return "CCO 4G → 2G";
            case 57: return "Выбор соты LTE";
            case 58: return "Redirect LTE";
            case 2: case 24: case 25: return "Перевыбор 4G → 2G";
            case 4: case 28: case 29: return "Перевыбор 2G → 4G";
            case 8: case 16: case 17: return "HO 4G → 2G";
            case 10: return "HO 4G → 5G";
            case 11: return "HO 5G → 4G";
            case 38: case 39: case 40: case 41: case 42: case 43: return "Redirect 4G → 2G";
            default: return "Процедура "+id;
        }
    }
    /** What the modem has recognised in the configuration of this cell; no line, no claim that the cell lacks it. */
    private void features() {
        if(s.features==null||s.features.isEmpty())return;
        legend("Функции сети на этой соте · по данным модема");
        for(java.util.Map.Entry<Integer,String> e:s.features.entrySet()) {
            int id=e.getKey();
            if(id==37||id==39)continue; // The mode and the band are above already.
            String v=e.getValue();
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("DL (\\d+) layers? detect for DL CC number (\\d+)").matcher(v);
            row(id==22?"64QAM UL":id==24?"256QAM DL":id==28?"4x4 MIMO PCell":id==29?"4x4 MIMO SCell":id==31?"TM9":id==30?"TM8":id==18?"MDT (координаты)":id==17?"MDT (журнал)":id==38?"Слоёв DL / несущих":"Функция "+id,
                m.find()?m.group(1)+" / "+m.group(2):id==22||id==24||id>=28&&id<=31||id==17||id==18?"Есть":v.replaceFirst("^(4G|IRAT)/",""));
        }
    }
    private String of(ModemCounters.Sim c,int a,int b) {
        return c.value[a]==RadioState.NONE&&c.value[b]==RadioState.NONE?NA:count(c,a)+" / "+count(c,b);
    }
    private String count(ModemCounters.Sim c,int a) { return c.value[a]==RadioState.NONE?NA:Integer.toString(c.value[a]); }
    private void report(String key,String[] v) {
        reportRow(v,TEXT);
        p.observation(key,NA.equals(v[0])?NA:String.join(" · ",v),y-8*d);
    }
    private void reportRow(String[] v,int color) { y=p.place("report",color==DIM?v[0]:"",y);
        float c=w/v.length;
        for(int i=0;i<v.length;i++)text(v[i],(i+.5f)*c,y+16*d,color==DIM?12:14,false,color,GraphPainter.CENTER,c-6*d);
        y+=23*d;
    }
    private void sessions() {
        OtaScan.Ids ids=events().ids(slot);
        row("GUTI",ids.guti==null?NA:ids.guti.text()+ids.gutiDate);
        row("IMSI",val(ids.imsi));
        String[][] a=events().sessions(slot);
        // Android knows the present address of the data connection, also when the recording began after the attach.
        RadioState.Sim phone=snap==null?null:snap.androidReference[slot];
        if(phone!=null&&phone.dataIp!=null)for(String[] row:a)if(!"5".equals(row[1])) { row[6]=phone.dataIp;break; }
        for(int i=0;i<3;i++) {
            title("Session #"+(i+1));String[] b=i<a.length?a[i]:new String[0];
            grid(new String[]{"Context","QCI","BearerID","State"},new String[]{at(b,0),at(b,1),at(b,2),at(b,3)},null,42);
            pair("APN",at(b,4),"AMBR DL/UL",at(b,5));row("PDN IP",at(b,6));
        }
        if(ids.detached)return;
        QosAsked.Told asked=QosAsked.of(slot);
        for(boolean ims:new boolean[]{false,true}) {
            QosAsked.Bearer b=asked==null?null:ims?asked.ims:asked.data;NasIds.Net net=NasIds.net(slot,ims);
            String who=ims?" · IMS":" · данные";
            List<String> dns=b!=null&&!b.dns.isEmpty()?b.dns:net==null?java.util.Collections.<String>emptyList():net.dns;
            int mtu=b!=null&&b.mtu>0?b.mtu:net==null?0:net.mtu;
            for(int i=0;i<dns.size()&&i<4;i++)row("DNS"+who,dns.get(i));
            if(mtu>0)row("MTU"+who,mtu+" байт");
        }
    }
    private static String at(String[] a,int i) { return i<a.length?val(a[i]):NA; }
    private void signaling() {
        List<LteSignal> a=events().signaling(slot);
        legend(a.isEmpty()?"Сообщений ещё не было":"Новые сверху · нажмите на сообщение, чтобы увидеть его поля");
        for(LteSignal m:a) {
            String tag=m.tag();
            tag(tag,tag.equals("LTE")?0xff8d9daa:0xffd9553f);
            text(m.uplink?"↑":"↓",50*d,y+24*d,18,true,m.uplink?0xfff28c28:0xff2f8fe4,GraphPainter.CENTER,14*d);
            text(m.name,62*d,y+16*d,14,false,TEXT,GraphPainter.LEFT,w-82*d);
            text(m.clock+(m.earfcn>=0?"  ·  "+m.earfcn+" / "+m.pci:""),62*d,y+31*d,11,false,DIM,GraphPainter.LEFT,w-82*d);
            text("›",w-12*d,y+24*d,18,false,DIM,GraphPainter.CENTER,14*d);
            p.touch(m,y,y+37*d);
            Relief.rule(p,6*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }
    private void tag(String name,int color) {
        Relief.plate(p,7*d,y+4*d,40*d,y+33*d,5*d,color);
        text(name,23*d,y+23*d,11,false,0xffffffff,GraphPainter.CENTER,30*d);
    }
    /** Procedures under the names of NSG. */
    private void events(List<LteEvents.Event> a) {
        legend(a.isEmpty()?"Событий ещё не было":"Новые сверху");
        for(LteEvents.Event e:a) {
            if(e==a.get(0))p.rect(4*d,y+1*d,w-4*d,y+36*d,2*d,0xff4c4c4c);
            boolean bad=e.name.matches(".*(Fail.*|Reject)$"),good=e.name.matches(".*(_OK|Success|Complete|Connected|Accept)$");
            p.rect(7*d,y+5*d,10*d,y+32*d,1*d,bad?BAD:good?GOOD:0xff8d9daa);
            text(e.name,16*d,y+16*d,14,false,bad?0xffff8a80:TEXT,GraphPainter.LEFT,w-24*d);
            text(e.clock+(e.detail.isEmpty()?"":"    "+e.detail),16*d,y+31*d,11,false,DIM,GraphPainter.LEFT,w-24*d);
            Relief.rule(p,6*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }
    /** Fields and order of NSG; a dash where neither the modem nor the SIP text names the value. */
    private void volte() {
        String[] v=events().volte(slot);
        grid(new String[]{"SIP Call ID"},new String[]{v[0]},null,42);
        pair("SIP Request Code",v[1],"SIP Response Code",v[2]);
        grid(new String[]{"Technology","Call Type","Latency"},new String[]{v[3],v[4],v[5]},null,42);
        grid(new String[]{"Jitter","Payload","Loss Rate"},new String[]{v[6],v[7],v[8]},null,42);
        p.observation("volte_latency",v[5],y-11*d);p.observation("volte_jitter",v[6],y-11*d);p.observation("volte_loss",v[8],y-11*d);
        y+=6*d;
        tableHead("",DIM,"Downlink","Uplink");
        table("SSRC",false,v[9],v[10]);
        table("Codec",false,v[11],v[12]);
        table("Throughput",false,v[13],v[14]);
        table("RoHC Rate",false,v[15],v[16]);
        y+=6*d;
        grid(new String[]{"MOS","Max Delay","Min Delay"},new String[]{NA,NA,NA},null,42);
        grid(new String[]{"Pitch R.","Pitch D.","MOS Ver."},new String[]{NA,NA,NA},null,42);
        if(events().ims[slot]!=null)y=ImsCall.draw(p,events().ims[slot],w,d,y);
        IcdNative.Cc up=icd(0);
        if(up!=null&&up.bundled&&now-up.ulAt<=3000)row("TTI bundling UL","включён: край соты по UL");
        voiceBuffer();
        ModemCounters.Sim c=events().counters(slot);
        boolean ended=events().shown(c.callAt);
        legend("Итог последнего вызова · модем");
        grid(new String[]{"Длительность","RTP loss MO/MT","Тишина MO/MT"},new String[]{
            ended?timed(String.format(java.util.Locale.ROOT,"%.1f с",c.value[ModemCounters.CALL_MS]/1000.0),c.callAt):NA,
            ended?of(c,ModemCounters.MO_LOSS,ModemCounters.MT_LOSS):NA,ended?of(c,ModemCounters.MO_SILENCE,ModemCounters.MT_SILENCE):NA},null,42);
    }
    /** Jitter buffer and lost packets of the native records: only while the modem sends them. */
    private void voiceBuffer() {
        String[] v=events().buffer(slot);
        if(v==null)return;
        legend("Буфер приёма речи · модем");
        pair("Глубина / цель",v[0],"Опоздало / сброшено",v[1]);
        pair("Пустой буфер / отброшено",v[3],"Причина потерь",v[2]);
    }
}
