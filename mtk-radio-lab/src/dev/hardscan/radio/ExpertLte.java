package dev.hardscan.radio;

import java.util.List;
import java.util.Locale;

/** Fixed expert pages. All readings come from the selected slot; unsupported counters are not guessed. */
final class ExpertLte {
    static final String NA="n/a";
    static final String[] TITLES={"LTE Cell Graphing","LTE RACH Analysis","EUTRA Sessions","LTE MIMO",
        "LTE CA Matrix UL","LTE MIMO Spatial","LTE CA Matrix DL","LTE Cell Table",
        "LTE Cell Configurations","LTE Data Metrics","LTE Dedicated Mode","Signaling"};
    static final String[] KEYS={"graph","rach","sessions","mimo","ca_ul","spatial","ca_dl","cells","config","data","dedicated","signaling"};
    private static final int BG=0xff131313, CARD=0xff414141, DIM=0xff9a9a9a, TEXT=0xffe1e1e1, GRID=0xff343434;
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
    private float y;

    static float draw(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,int page,float width,float density) {
        return new ExpertLte(p,snap,history,slot,width,density).draw(page);
    }
    private ExpertLte(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,float w,float d) {
        this.p=p; this.snap=snap; this.w=w; this.d=d; this.slot=slot; now=snap==null?0:snap.nowMs;
        RadioState.Sim m=snap==null?null:snap.sims[slot];
        s=m!=null&&m.lte()?m:new RadioState.Sim();
        meta=snap==null?null:snap.metadata[slot];
        last=history==null?null:history.cell(slot);
        RadioState.Carrier a=s.primaryCard,b=null;
        for(RadioState.Carrier c:s.carriers) {
            if(c.primary) { if(a==null) a=c; }
            else if(b==null || c.index<=1 && b.index>1) b=c;
        }
        pc=a; sc=b;
        ca[0]=pc;
        for(RadioState.Carrier c:s.carriers)
            if(c.index>0 && c.index<ca.length && !c.primary && validCarrier(c)) ca[c.index]=c;
    }
    private float draw(int page) {
        p.rect(0,0,w,720*d,0,BG);
        y=3*d;
        p.rect(3*d,y,w-3*d,y+82*d,4*d,CARD);
        String rsrp=held("RSRP",s.rsrp," dBm"), sinr=held("SINR",s.sinr," dB");
        grid(new String[]{"EARFCN","PCI","RSRP","SINR"},new String[]{positive(s.earfcn),pci(s.pci),
            rsrp,sinr},new int[]{0,0,AMBER,AMBER},40);
        p.observation("rsrp",rsrp,y-9*d);p.observation("sinr",sinr,y-9*d);
        grid(new String[]{"PLMN","Band","TAC","ECellID"},new String[]{plmn(),band(),positive(tac()),positive(eci())},null,40);
        y+=10*d;
        title(TITLES[page]);
        switch(page) {
            case 0: chart("Сигнал и мощность",new String[]{"RSRP","RSRP S1","RSSI","RSSI S1","SINR","SINR S1","PUSCH TxPower"},
                new String[]{"dBm","dBm","dBm","dBm","dB","dB","dBm"},
                new int[]{BLUE,0xff59bdd7,RED,0xffbc2929,AMBER,0xffff8f20,VIOLET},false); break;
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
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }
    private void title(String name) {
        y+=24*d; text(name,w/2,y,21,true,TEXT,GraphPainter.CENTER,w-12*d); y+=13*d;
    }
    private void text(String t,float x,float yy,float size,boolean bold,int color,int align,float available) {
        if(t==null||t.isEmpty())t=NA;
        float q=size*d;
        while(q>8*d && p.measure(t,q,bold)>available)q-=d/2;
        p.text(t,x,yy,q,bold,color,align);
    }
    private void grid(String[] keys,String[] vals,int[] colors,int height) {
        float c=w/keys.length;
        for(int i=0;i<keys.length;i++) {
            float mid=(i+.5f)*c;
            text(keys[i],mid,y+13*d,12,false,DIM,GraphPainter.CENTER,c-8*d);
            int col=colors==null?0:colors[i];
            if(col!=0) {
                float f=meter(keys[i],vals[i]);
                if(f>=0)bar(i*c+4*d,y+17*d,c-8*d,18*d,f,col);
            }
            text(vals[i],mid,y+31*d,14,false,TEXT,GraphPainter.CENTER,c-10*d);
        }
        y+=height*d;
    }
    private void pair(String a,String av,String b,String bv) {
        grid(new String[]{a,b},new String[]{av,bv},null,42);
    }
    private static int muted(int col) { return 0xff000000|((col&0x00fefefe)>>>1); }
    private void row(String label,String... vals) {
        float left=.41f*w, col=(w-left)/vals.length;
        text(label,8*d,y+17*d,13,false,DIM,GraphPainter.LEFT,left-12*d);
        for(int i=0;i<vals.length;i++) {
            float f=meter(label,vals[i]);
            if(f>=0)bar(left+i*col+3*d,y+3*d,col-6*d,19*d,f,
                label.contains("TxPower")?RED:label.contains("Error")||label.contains("BLER")?(f<.2f?GREEN:AMBER):
                label.equals("SINR")?AMBER:BLUE);
            text(vals[i],left+(i+.5f)*col,y+17*d,14,false,TEXT,GraphPainter.CENTER,col-6*d);
        }
        y+=25*d;
    }
    private void bar(float x,float y,float width,float height,float f,int color) {
        p.rect(x,y,x+width,y+height,2*d,0xff1a1a1a);
        p.rect(x,y,x+Math.max(2*d,width*f),y+height,2*d,muted(color));
    }
    private static float meter(String label,String v) {
        if(v==null||NA.equals(v)||v.contains(" / "))return -1;
        float min,max;
        if(label.equals("RSRP")){ min=-140;max=-75; }
        else if(label.equals("SINR")){ min=-10;max=30; }
        else if(label.contains("TxPower")){ min=-30;max=26; }
        else if(label.contains("Error")||label.contains("BLER")){ min=0;max=100; }
        else if(label.equals("MCS")){ min=0;max=31; }
        else return -1;
        try { return Math.max(0,Math.min(1,(Float.parseFloat(v.split(" ",2)[0])-min)/(max-min))); }
        catch(NumberFormatException ignored) { return -1; }
    }
    private void heads(String... names) { row("",names); }
    private void legend(String caption) { text(caption,9*d,y+13*d,11,false,DIM,GraphPainter.LEFT,w-18*d); y+=21*d; }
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
    private String plmn() { return val(s.networkCode!=null?s.networkCode:meta==null?null:meta.networkCode); }
    private int bandNumber() {
        if(s.band>0)return s.band;
        double[] b=RadioState.lteBand(s.earfcn);
        return b==null?RadioState.NONE:(int)b[0];
    }
    private String band() { int b=bandNumber();return b>0?String.format(Locale.ROOT,"B%02d",b):NA; }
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
    private String cw(RadioState.Carrier c,int cw,boolean bler) {
        if(c==null)return NA;
        RadioState.DlRow row=bler?c.errors[cw]:c.dl[cw];
        if(row==null||!row.bound||row.at>now||row.at<=0||now-row.at>RadioState.STREAM_TIMEOUT||bler&&row.tb<=0)return NA;
        return timed(bler?row.bler+" %":rate(row.bps/1e6),row.at);
    }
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
    private static String[] splitRx(String r) {
        String[] a={NA,NA};
        if(r==null)return a;
        String[] words=r.split(" / ");
        for(int i=0;i<2&&i<words.length;i++)a[i]=val(words[i]);
        return a;
    }
    private String[] rx(RadioState.Carrier c,int i) {
        if(c==null)return splitRx(null);
        String[] r={c.rxPower,c.rxSinr,c.rxRssi};
        String[] v=splitRx(r[i]==null?c.lastRx[i]:r[i]);
        if(r[i]==null) for(int j=0;j<2;j++)v[j]=timed(v[j],c.rxTime[i]);
        return v;
    }
    private void rx(String label,int i) {
        String[] a=rx(pc,i),b=rx(sc,i);
        row(label,a[0],a[1],b[0],b[1]);
    }
    private void mimo() {
        heads("PCC Rx0","PCC Rx1","SCC Rx0","SCC Rx1");
        row("eNB Tx / Dev. Rx",enbTx(),NA,NA,NA);
        rx("RSSI, dBm",2); rx("SINR, dB",1); rx("RSRP, dBm",0);
        L1CellScan.RxRsrq rq=s.rxRsrq;
        String q0=rq==null?NA:timed(metric(rq.rx0,""),rq.at), q1=rq==null?NA:timed(metric(rq.rx1,""),rq.at);
        row("RSRQ, dB",q0,q1,NA,NA);
        p.observation("rsrq_rx0",q0,y-8*d);p.observation("rsrq_rx1",q1,y-8*d);
        title("eNB TX Antenna Differences");
        heads("Frame Timing Rx1/Rx2","Difference");
        row(positive(s.earfcn),NA,NA);
        row(sc==null?NA:positive(sc.channel),NA,NA);
        emptyChart("Carrier 1 · Carrier 2","dB");
    }
    private void spatial() {
        pair("Spatial Rank",NA,"Band",band());
        String pmi=phy(2);
        pair("TM Mode DL",cField(pc,6,""),"PMI0 · EM",pmi);
        p.observation("pmi0",pmi,y-11*d);
        row("RI (reported)",cField(pc,5,""));
        String[] use=new String[4];
        for(int i=0;i<4;i++)use[i]=rankUse(i);
        grid(new String[]{"Rank 1 Usage","Rank 2 Usage","Rank 3 Usage","Rank 4 Usage"},use,null,41);
        for(int i=0;i<4;i++)p.observation("rank"+(i+1)+"_use",use[i],y-10*d);
        rankChart();
    }

    /** Share of the RI reports of the last ten seconds on this cell. */
    private String rankUse(int i) {
        DmfRank.Usage u=events().rank(slot);
        int n=u.total();
        if(n==0)return NA;
        double v=100.0*u.counts[i]/n;
        return timed((v>0&&v<1?"<1":Long.toString(Math.round(v)))+" %",u.at);
    }

    private void rankChart() {
        legend("Доли отчётов RI телефона: цифры за 10 с, график 60 с · %");
        int[] colors={BLUE,GREEN,AMBER,RED};
        for(int i=0;i<4;i++) {
            float x=w/4*i+12*d;
            p.rect(x,y+4*d,x+8*d,y+11*d,1*d,colors[i]);
            text("RI "+(i+1),x+12*d,y+11*d,11,false,TEXT,GraphPainter.LEFT,w/4-28*d);
        }
        y+=16*d;
        float top=y+7*d,height=198*d;plotGrid(top,height);
        int[][] sec=events().rank(slot).seconds;
        float step=(w-30*d)/sec.length;
        boolean any=false;
        for(int t=0;t<sec.length;t++) {
            int n=sec[t][0]+sec[t][1]+sec[t][2]+sec[t][3];
            if(n==0)continue;
            any=true;
            float base=top+height,x=20*d+step*t;
            for(int i=0;i<4;i++) if(sec[t][i]>0) {
                float up=base-height*sec[t][i]/n;
                p.rect(x,up,x+step,base,0,colors[i]);base=up;
            }
        }
        if(!any)text(NA,w/2,top+height/2,17,false,DIM,GraphPainter.CENTER,w-10*d);
        y=top+height+17*d;
    }
    private void matrix(boolean ul) {
        caSummary();
        if(ul) row("UL_CA",NA);
        heads("Downlink","Uplink");
        row("Throughput · SIM",heldRate("DL",s.dlMbps),heldRate("UL",s.ulMbps));
        String dlRb=phy(0),ulRb=phy(1);
        row("RB PCell · EM",dlRb,ulRb);
        p.observation("rb_dl",dlRb,y-8*d);p.observation("rb_ul",ulRb,y-8*d);
        String mcs=dlMcs(mcsText(s.mcsDl)),mod=dlMcs(val(s.modDl));
        String ulMcs=emUl(0),ulMod=emUl(1),ulRetx=emUl(2);
        row("MCS · DL макс. / UL EM",mcs,ulMcs);
        p.observation("mcs_dl",mcs,y-8*d);
        row("Modulation · DL оценка / UL EM",mod,ulMod);
        p.observation("mcs_ul",ulMcs,y-8*d);p.observation("mod_ul",ulMod,y-8*d);
        p.observation("mod_dl",mod,y-8*d);
        row("Rx/Tx Error · BLER SIM",held("BLER DL",s.blerDl," %"),held("BLER UL",s.blerUl," %"));
        carrierRoster();
        if(ul) {
            heads("PCell");
            row("EARFCN",s.freshUl(now)?positive(s.reportedUl):NA);
            String ulWidth=band()+" / "+bw(s.ulBwMHz);
            row("Band/Width",ulWidth);
            p.observation("cc0_ul_bandwidth",ulWidth,y-8*d);
            String pusch=tx(false),pucch=tx(true);
            row("TxPower · PUSCH SIM",pusch);
            p.observation("pusch",pusch,y-8*d);
            row("TxPower · PUCCH SIM",pucch);
            p.observation("pucch",pucch,y-8*d);
            row("ReTx Rate · EM",ulRetx);
            p.observation("ul_retx",ulRetx,y-8*d);
            String rlc=timed(val(s.rlcRetx),s.rlcRetxAt);
            row("Повторы PDU · RLC UL · SIM",rlc);
            p.observation("rlc_retx",rlc,y-8*d);
            row("RB · EM",ulRb);
            row("Modulation · EM",ulMod);
            row("MCS · EM",ulMcs);
            for(String key:new String[]{"Antennas","Hopping","CQI","16Q Usage","64Q Usage","256Q Usage","Throughput"})row(key,NA);
        } else {
            dlCarrierDetails(0,pc,dlRb);
            for(int i=1;i<ca.length;i++)
                if(sawPdsch(ca[i]))dlCarrierDetails(i,ca[i],NA);
            unboundPrimary();
        }
    }

    private void dlCarrierDetails(int index,RadioState.Carrier c,String rb) {
        boolean primary=index==0;
        heads(primary?"PCell":"SCell "+index);
        row("EARFCN/PCI",primary?(s.earfcn>=0&&s.pci>=0?s.earfcn+" / "+s.pci:NA):channel(c));
        row("Band/Width",primary?combine(band(),bw()):combine(band(c.channel),bw(c.bwMHz)));
        carrierMetric(index,"sinr","SINR",primary?held("SINR",s.sinr," dB"):cField(c,2," dB"));
        String ports=primary?enbTx():NA;
        row("Ant. eNB Tx/Dev. Rx",ports);
        if(primary)p.observation("enb_tx",ports,y-8*d);
        carrierMetric(index,"tm","Trans. Mode",cField(c,6,""));
        row("BLER CW0 / CW1",combine(cw(c,0,true),cw(c,1,true)));
        row("Rank",NA);
        carrierMetric(index,"ri","RI (reported)",cField(c,5,""));
        row("Thpt Cwd0",cw(c,0,false));
        row("Thpt Cwd1",cw(c,1,false));
        row("RB · EM",rb);
        String q0=cField(c,3,""),q1=cField(c,4,"");
        row("CQI Cwd0/1",combine(q0,q1));
        p.observation("cc"+index+"_cqi0",q0,y-8*d);
        p.observation("cc"+index+"_cqi1",q1,y-8*d);
        String m0=primary?emMod(0):NA,m1=primary?emMod(1):NA;
        row("Mod. 0/1 · последний блок",combine(m0,m1));
        if(primary) { p.observation("mod_cw0",m0,y-8*d);p.observation("mod_cw1",m1,y-8*d); }
        row("Thpt",sumCw(c));
        for(int i=2;i<4;i++) {
            String use=primary?rankUse(i):NA;
            row("Rank"+(i+1)+" Usage · отчёты RI",use);
            if(primary)p.observation("rank"+(i+1)+"_use",use,y-8*d);
        }
    }

    private void carrierMetric(int index,String key,String label,String value) {
        row(label,value);
        p.observation("cc"+index+"_"+key,value,y-8*d);
    }

    private void caSummary() {
        int receiving=0;
        for(int i=1;i<ca.length;i++) if(sawPdsch(ca[i]))receiving++;
        boolean known=validCarrier(pc)||(s.earfcn>=0&&s.earfcn<65535&&s.pci>=0&&s.pci<=503);
        String available=s.caConfiguredCount>=0?Integer.toString(s.caConfiguredCount):NA;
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
            if(i>0 && !sawPdsch(c))continue;
            boolean valid=validCarrier(c);
            int channel=valid?c.channel:i==0?s.earfcn:RadioState.NONE;
            int phys=valid?c.pci:i==0?s.pci:RadioState.NONE;
            double f=RadioState.dlMHz("LTE",channel);
            String freq=Double.isNaN(f)?NA:RadioState.mhz(f)+" MHz";
            String identity=channel>=0&&phys>=0?channel+" / "+phys:NA;
            String tail=combine(i==0?band():band(channel),i==0?bw():c==null?NA:bw(c.bwMHz));
            row(i==0?"PCell":"SCell "+i,identity,freq,tail);
            p.observation("cc"+i+"_channel",identity,y-8*d);
            p.observation("cc"+i+"_dl_freq",freq,y-8*d);
            p.observation("cc"+i+"_bandwidth",tail,y-8*d);
            if(i==0)bwSource();
            String configured=c!=null&&c.configured?"Настроена":NA;
            String measured=c!=null&&c.active && c.measuredUntil>0 && now<=c.measuredUntil?"Измерена":NA;
            String received=sawPdsch(c)?"Приём PDSCH":NA;
            row("Статус",configured,measured,received);
            p.observation("cc"+i+"_ca_config",configured,y-8*d);
            p.observation("cc"+i+"_ca_meas",measured,y-8*d);
            p.observation("cc"+i+"_ca_rx",received,y-8*d);
            String r0=cw(c,0,false),r1=cw(c,1,false);
            row("DL · CW0 / CW1",r0,r1);
            p.observation("cc"+i+"_cw0_bps",r0,y-8*d);
            p.observation("cc"+i+"_cw1_bps",r1,y-8*d);
            String e0=cw(c,0,true),e1=cw(c,1,true);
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
    private static String combine(String a,String b) { return NA.equals(a)&&NA.equals(b)?NA:a+" / "+b; }
    private static String band(int f) {
        double[] b=RadioState.lteBand(f);return b==null?NA:"B"+(int)b[0];
    }
    private void cells() {
        row("LTE Band",band());row("Antenna eNB Tx/Dev. Rx",enbTx());
        row("EARFCN/Freq DL",dlFreq());row("Bandwidth",bw());bwSource();row("Carrier RSSI",held("RSSI",s.rssi," dBm"));
        row("PUSCH/PUCCH TxPower",tx(false),tx(true));row("PDSCH BLER · SIM",held("BLER DL",s.blerDl," %"));
        String ta=timed(positive(s.emMacTa),s.emMacTaAt);
        row("Timing Advance · EM MAC",ta);
        p.observation("ta_em",ta,y-8*d);
        row("Timing Advance · RAR",timed(val(s.accessTa),s.accessTaAt));
        RadioState.Sim a=snap==null?null:snap.androidReference[slot];
        String android=a!=null&&a.lte()&&a.earfcn>=0&&a.earfcn==s.earfcn&&a.pci>=0&&a.pci==s.pci?
            timed(val(a.ta!=null?a.ta:a.lastTa),a.ta!=null?a.taAt:a.lastTaAt):NA;
        row("Timing Advance · Android",android);
        title("Serving & Neighbour Cells");
        cellRow("","Band","EARFCN","PCI","RSRP","RSRQ",true);
        cellRow("P",band(),positive(s.earfcn),pci(s.pci),held("RSRP",s.rsrp,""),held("RSRQ",s.rsrq,""),false);
        for(int i=0;i<8;i++) {
            RadioState.Neighbour n=i<s.neighbours.size()?s.neighbours.get(i):null;
            String[] ids=n==null||n.label==null?new String[0]:n.label.split("/");
            int fc=ids.length>=2?number(ids[0]):RadioState.NONE, id=ids.length>=2?number(ids[1]):RadioState.NONE;
            cellRow("N",band(fc),positive(fc),pci(id),n==null?NA:metric(n.level,""),n==null?NA:metric(n.quality,""),false);
        }
    }
    private static int number(String s) { try{return Integer.parseInt(s.trim());}catch(NumberFormatException e){return RadioState.NONE;} }
    private void cellRow(String t,String b,String f,String pci,String l,String q,boolean head) {
        String[] cells={t,b,f,pci,l,q};float[] x={.035f,.145f,.315f,.515f,.715f,.90f};
        for(int i=0;i<cells.length;i++)if(!cells[i].isEmpty())text(cells[i],x[i]*w,y+17*d,head?11:13,false,head?DIM:TEXT,GraphPainter.CENTER,w*.16f);
        p.line(6*d,y+22*d,w-6*d,y+22*d,0.6f*d,GRID);
        y+=24*d;
    }
    private void config() {
        double[] b=RadioState.lteBand(s.earfcn);
        String duplex=b==null?NA:b[4]==0?"TDD":b[4]>0?"FDD":"SDL";
        pair("Duplex Mode",duplex,"3GPP Band Number",band());
        grid(new String[]{"MME Group","MME Code","TMSI"},new String[]{NA,NA,NA},null,43);
        grid(new String[]{"Phy Cell ID","PhyCellID Group","PhyID"},
            new String[]{positive(s.pci),s.pci>=0?positive(s.pci/3):NA,s.pci>=0?positive(s.pci%3):NA},null,43);
        pair("EARFCN / Frequency DL",dlFreq(),"Bandwidth DL",bw());
        bwSource();
        pair("Cell ID",positive(eci()),"eNB/Cell",eci()>0?(eci()>>8)+" / "+(eci()&255):NA);
        pair("Frame Timing Rx1",NA,"Frame Timing Rx2",NA);
        pair("S1 Frame Timing Rx1",NA,"S1 Frame Timing Rx2",NA);
        pair("APN",NA,"AMBR DL/UL",NA);
        row("P-CSCF #1",NA);row("P-CSCF #2",NA);row("Bands",NA);
    }
    private void data() {
        caSummary();
        pair("Thput DL",heldRate("DL",s.dlMbps),"Thput UL",heldRate("UL",s.ulMbps));
        heads("EARFCN","B/W","Thput","BLER");
        row("D · SIM",positive(s.earfcn),combine(band(),bw()),heldRate("DL",s.dlMbps),held("BLER DL",s.blerDl," %"));
        row("U · SIM",s.freshUl(now)?positive(s.reportedUl):NA,
            NA,heldRate("UL",s.ulMbps),held("BLER UL",s.blerUl," %"));
        carrierRoster();
        chart("Скорость",new String[]{"Thput DL","Thput UL"},new String[]{"Mbps","Mbps"},new int[]{RED,BLUE},true);
        unboundPrimary();
    }

    private void unboundPrimary() {
        String[] rates={NA,NA}, bler={NA,NA};
        for(int i=0;i<2;i++) {
            RadioState.DlRow r=s.unassignedDl[i]; // Only the modem's CC0 index, not a frequency assignment.
            if(r==null||r.bound||r.at<=s.displaySince||r.at>now||now-r.at>RadioState.STREAM_TIMEOUT)continue;
            if((r.tb>0||r.bps>0)&&NA.equals(cw(pc,i,false))) rates[i]=timed(rate(r.bps/1e6),r.at);
            if(r.tb>0&&NA.equals(cw(pc,i,true))) bler[i]=timed(r.bler+" %",r.at);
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
        grid(new String[]{"Norm DL CP","Ext DL CP","UL CP · SIB2"},new String[]{NA,NA,at(events().rach(slot),14)},null,42);
        grid(new String[]{"RS SINR","PUSCH TxPower","PUCCH TxPower"},new String[]{held("SINR",s.sinr," dB"),tx(false),tx(true)},null,42);
        grid(new String[]{"QPSK DL","16QAM DL","64QAM DL","QPSK UL","16QAM UL","64QAM UL"},
            new String[]{NA,NA,NA,NA,NA,NA},null,42);
        grid(new String[]{"256QAM DL","1024QAM DL","256QAM UL"},new String[]{NA,NA,NA},null,42);
        emptyChart("64QAM / 256QAM / 1024QAM DL", "%");
        legend("64QAM / 256QAM UL · %");
        String dl=phy(0),ul=phy(1);
        heads("Downlink","Uplink");
        row("RB PCell · EM",dl,ul);
        p.observation("rb_dl",dl,y-8*d);p.observation("rb_ul",ul,y-8*d);
    }
    private void emptyChart(String names,String unit) {
        legend(names+" · "+unit);
        float top=y+6*d,height=198*d;plotGrid(top,height);
        text(NA,w/2,top+height/2,17,false,DIM,GraphPainter.CENTER,w-10*d);y=top+height+17*d;
    }
    private void plotGrid(float top,float height) {
        for(int i=0;i<=6;i++) {
            float x=20*d+(w-30*d)*i/6;
            p.line(x,top,x,top+height,0.8f*d,GRID);
            text(i==6?"0":"−"+(60-i*10),x,top+height+13*d,9,false,DIM,GraphPainter.CENTER,29*d);
        }
        for(int i=0;i<=4;i++)p.line(20*d,top+height*i/4,w-10*d,top+height*i/4,0.8f*d,GRID);
    }
    private void chart(String caption,String[] labels,String[] units,int[] colors,boolean speed) {
        legend(caption+" · 60 с");
        List<RadioState.Point> points=snap==null?java.util.Collections.emptyList():snap.history[slot];
        boolean[] known=new boolean[labels.length];
        double max=1;
        for(RadioState.Point q:points) if(q.ms>=now-60000&&q.ms<=now) {
            if(speed&&q.lte) {
                known[0]|=q.dl>=0;known[1]|=q.ul>=0;
                max=Math.max(max,Math.ceil(Math.max(q.dl,q.ul)));
            } else if(!speed)for(int k=0;k<known.length;k++)known[k]|=q.rf[k]!=RadioState.NONE;
        }
        for(int i=0;i<labels.length;i+=2) {
            for(int j=i;j<Math.min(labels.length,i+2);j++) {
                float x=w/2*(j%2)+12*d;
                p.rect(x,y+4*d,x+8*d,y+11*d,1*d,colors[j]);
                text(labels[j]+" · "+(known[j]?units[j]:NA),x+12*d,y+11*d,11,false,TEXT,GraphPainter.LEFT,w/2-28*d);
            }
            y+=16*d;
        }
        float top=y+7*d,height=250*d; plotGrid(top,height);
        boolean any=false;
        for(int k=0;k<labels.length;k++) {
            float lastX=0,lastY=0;long lastT=-1;
            double min=speed?0:k==4||k==5?-20:k==6?-30:-140;
            double hi=speed?max:k==4||k==5?35:k==6?26:-40;
            for(RadioState.Point q:points) {
                if(q.ms<now-60000||q.ms>now)continue;
                double value=speed?(!q.lte?-1:k==0?q.dl:q.ul):q.rf[k];
                if(value==RadioState.NONE||speed&&value<0){lastT=-1;continue;}
                float x=(float)(20*d+(w-30*d)*(q.ms-(now-60000))/60000);
                float yy=(float)(top+height*(1-(Math.max(min,Math.min(hi,value))-min)/(hi-min)));
                if(lastT>=0&&q.ms-lastT<=2200) {
                    p.line(lastX,lastY,x,lastY,1.3f*d,colors[k]);p.line(x,lastY,x,yy,1.3f*d,colors[k]);
                } else p.rect(x-d,yy-d,x+d,yy+d,d,colors[k]);
                lastX=x;lastY=yy;lastT=q.ms;any=true;
            }
        }
        if(speed)for(int i=0;i<=4;i++)text(RadioState.mhz(max*(4-i)/4),21*d,top+height*i/4-2*d,9,false,DIM,GraphPainter.LEFT,44*d);
        else legendAt("RSRP/RSSI −140…−40 dBm · SINR −20…35 dB · Tx −30…26 dBm",top+height+31*d);
        if(!any)text(NA,w/2,top+height/2,17,false,DIM,GraphPainter.CENTER,w-10*d);
        y=top+height+(speed?20:38)*d;
    }
    private void legendAt(String text,float at) { text(text,8*d,at,10,false,DIM,GraphPainter.LEFT,w-16*d); }
    private ExpertLteEvents events() { return snap==null||snap.expertEvents==null?ExpertLteEvents.EMPTY:snap.expertEvents; }
    private void rach() {
        String[] a=events().rach(slot);
        grid(new String[]{"RRC State"},new String[]{!NA.equals(at(a,0))?at(a,0):val(s.rrc)},null,44);
        grid(new String[]{"Reason"},new String[]{at(a,1)},null,44);
        p.observation("rach_reason",at(a,1),y-13*d);
        grid(new String[]{"Последний RLF · эта SIM"},new String[]{at(a,18)},null,44);
        p.observation("rach_last_rlf",at(a,18),y-13*d);
        pair("C-RNTI",at(a,2),"RA-RNTI",at(a,3));
        pair("Initial Tx Power",at(a,4),"Current Tx Power",at(a,5));
        p.observation("rach_initial_power",at(a,4),y-11*d); p.observation("rach_current_power",at(a,5),y-11*d);
        pair("Max Preambles",at(a,6),"Preamble Step",at(a,7));
        p.observation("rach_max_preambles",at(a,6),y-11*d); p.observation("rach_power_step",at(a,7),y-11*d);
        pair("Preamble TX Count · MAC",at(a,8),"Access Delay",at(a,9));
        p.observation("rach_preambles",at(a,8),y-11*d); p.observation("rach_access_delay",at(a,9),y-11*d);
        grid(new String[]{"Type"},new String[]{at(a,10)},null,44);
        p.observation("rach_type",at(a,10),y-11*d);
        grid(new String[]{"Result"},new String[]{at(a,11)},null,44);
        p.observation("rach_result",at(a,11),y-13*d);
        grid(new String[]{"Статус отчёта MAC"},new String[]{at(a,16)},null,44);
        p.observation("rach_mac_status",at(a,16),y-13*d);
        pair("Contention Resolution Timer",at(a,12),"RAR Window",at(a,13));
        p.observation("rach_cr_timer",at(a,12),y-11*d); p.observation("rach_rar_window",at(a,13),y-11*d);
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
    }
    private void report(String key,String[] v) {
        reportRow(v,TEXT);
        p.observation(key,NA.equals(v[0])?NA:String.join(" · ",v),y-8*d);
    }
    private void reportRow(String[] v,int color) {
        float c=w/v.length;
        for(int i=0;i<v.length;i++)text(v[i],(i+.5f)*c,y+16*d,color==DIM?12:14,false,color,GraphPainter.CENTER,c-6*d);
        y+=23*d;
    }
    private void sessions() {
        row("GUTI",NA); String[][] a=events().sessions(slot);
        for(int i=0;i<3;i++) {
            title("Session #"+(i+1));String[] b=i<a.length?a[i]:new String[0];
            grid(new String[]{"Context","QCI","BearerID","State"},new String[]{at(b,0),at(b,1),at(b,2),at(b,3)},null,42);
            pair("APN",at(b,4),"AMBR DL/UL",at(b,5));row("PDN IP",at(b,6));
        }
    }
    private static String at(String[] a,int i) { return i<a.length?val(a[i]):NA; }
    private void signaling() {
        List<String> a=events().signaling(slot);
        for(int i=0;i<14;i++) {
            String[] parts=i<a.size()?a.get(i).split("\n",2):new String[0];
            p.rect(7*d,y+4*d,40*d,y+33*d,2*d,i<a.size()?0xff526c79:0xff222222);
            text("LTE",23*d,y+23*d,11,false,TEXT,GraphPainter.CENTER,30*d);
            text(at(parts,0),48*d,y+16*d,14,false,TEXT,GraphPainter.LEFT,w-56*d);
            if(parts.length>1)text(parts[1],48*d,y+31*d,11,false,DIM,GraphPainter.LEFT,w-56*d);
            p.line(6*d,y+37*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }
}
