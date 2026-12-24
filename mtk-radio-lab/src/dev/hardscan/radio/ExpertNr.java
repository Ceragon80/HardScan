package dev.hardscan.radio;

import java.util.Locale;

/**
 * 5G pages in the look of the other ones. Levels, the serving cell and its neighbours come from Android, the settings of
 * the cell, sessions and signalling from the messages of the modem. A dash stands for what nobody told.
 */
final class ExpertNr {
    private static final String NA=ExpertLte.NA;
    static final String[] TITLES={"NR Cell Graphing","NR Cell Table","NR Cell Configurations","NR Sessions","NR Signaling","Events","Signaling Analysis","Failure Analysis"};
    static final String[] KEYS={"graph","cells","config","sessions","signaling","events","flow","faults"};
    /** The pages Android has something for. */
    static final int[] ANDROID={0,1,2};
    private static final int DIM=ExpertLte.DIM,TEXT=ExpertLte.TEXT,GRID=ExpertLte.GRID,NONE=RadioState.NONE;
    private static final int[] LINES={0xff249dcc,0xffab6cd0,0xffffbc41};
    private static final RadioState.NrCell NO_CELL=new RadioState.NrCell();
    private final GraphPainter p;
    private final float w,d,screen;
    private final RadioState.Snap snap;
    private final RadioState.NrCell c;
    private final NrScan.View m;
    private final int slot;
    private float y;

    static float draw(GraphPainter p,RadioState.Snap snap,int slot,int page,float width,float density,float screen) {
        return new ExpertNr(p,snap,slot,width,density,screen).draw(page);
    }
    private ExpertNr(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen) {
        this.p=p;this.snap=snap;this.slot=slot;this.w=w;this.d=d;this.screen=screen;
        c=snap==null||snap.nr[slot]==null?NO_CELL:snap.nr[slot];
        m=snap==null||snap.nrModem[slot]==null?new NrScan.View():snap.nrModem[slot];
    }

    /** Settings of the serving cell: of the 5G leg in NSA; in SA the SIB1 only while it is of the cell Android names. */
    private NrScan.Cell settings() {
        if(c.known()&&!c.sa)return m.scg!=null&&(m.scg.pci==NONE||c.pci==NONE||m.scg.pci==c.pci)?m.scg:null;
        if(m.sib!=null&&(c.nci<0||c.nci==m.sib.nci))return m.sib;
        return c.known()?null:m.scg;
    }

    private float draw(int page) {
        p.rect(0,0,w,Math.max(screen,720*d),0,ExpertLte.BG);
        y=3*d;
        p.rect(3*d,y,w-3*d,y+82*d,4*d,ExpertLte.CARD);
        NrScan.Cell s=settings();
        int arfcn=c.arfcn!=NONE?c.arfcn:s!=null?s.ssb:NONE,pci=c.pci!=NONE?c.pci:s!=null?s.pci:NONE,band=band(s);
        float q=w/4;
        if(c.ss[0]!=NONE)bar(2*q+4*d,y+17*d,q-8*d,18*d,power(c.ss[0]),powerColor(c.ss[0]));
        if(c.ss[2]!=NONE)bar(3*q+4*d,y+17*d,q-8*d,18*d,noise(c.ss[2]),noiseColor(c.ss[2]));
        String rsrp=metric(c.ss[0]," dBm"),sinr=metric(c.ss[2]," dB");
        grid(38,"NR-ARFCN",number(arfcn),"PCI",number(pci),"SS-RSRP",rsrp,"SS-SINR",sinr);
        p.observation("ss_rsrp",rsrp,y-9*d);p.observation("ss_sinr",sinr,y-9*d);
        String network=c.networkCode!=null?c.networkCode.replace(" "," / "):s!=null&&s.mcc!=null&&s.mnc!=null?s.mcc+" / "+s.mnc:NA;
        grid(40,"PLMN",network,"Band",band==NONE?NA:"n"+band,"TAC",number(c.tac!=NONE?c.tac:s==null?NONE:s.tac),"NCI",nci(s));
        y+=10*d;
        title(TITLES[page]);
        if(!c.known()&&m.empty()&&page<4)note("Сейчас SIM не в сети 5G");
        switch(page) {
            case 0: chart();break;
            case 1: cells(s,arfcn,band);break;
            case 2: config(s,arfcn,band);break;
            case 3: sessions();break;
            case 4: signaling();break;
            case 5: y=ExpertLte.events(p,snap,slot,w,d,screen,y);break;
            case 6: y=ExpertLte.flow(p,snap,slot,w,d,y);break;
            case 7: y=ExpertLte.faults(p,snap,slot,w,d,y);break;
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }

    private int band(NrScan.Cell s) { return c.band!=NONE?c.band:s==null?NONE:s.band; }
    private String nci(NrScan.Cell s) { long v=c.nci>=0?c.nci:s==null?-1:s.nci;return v<0?NA:Long.toString(v); }

    private void chart() {
        RadioState.Snap own=new RadioState.Snap();
        if(snap!=null) { own.nowMs=snap.nowMs;own.androidOnly=snap.androidOnly;own.history[slot]=snap.nrHistory[slot]; }
        y=ExpertLte.plot(p,own,slot,w,d,screen,y,new String[]{"SS-RSRP","SS-RSRQ","SS-SINR"},LINES,new double[][]{{-140,-40},{-43,20},{-23,40}},
            new double[]{-60,-80,-100,-120},(q,k)->q.nr[k]);
    }

    private void cells(NrScan.Cell s,int arfcn,int band) {
        grid(44,"Mode",!c.known()?NA:c.sa?"SA":"NSA (EN-DC)","RRC State",text(m.rrc),"5GMM",text(m.registration));
        double f=NrScan.mhz(arfcn);
        grid(44,"Frequency",Double.isNaN(f)?NA:String.format(Locale.ROOT,"%.2f MHz",f),"Duplex",text(NrScan.duplex(band)));
        bars("SS-RSRP / CSI",metric(c.ss[0]," dBm"),metric(c.csi[0]," dBm"),power(c.ss[0]),power(c.csi[0]),powerColor(c.ss[0]),powerColor(c.csi[0]));
        String rsrq=metric(c.ss[1]," dB");
        bars("SS-RSRQ / CSI",rsrq,metric(c.csi[1]," dB"),quality(c.ss[1]),quality(c.csi[1]),qualityColor(c.ss[1]),qualityColor(c.csi[1]));
        p.observation("ss_rsrq",rsrq,y-8*d);
        bars("SS-SINR / CSI",metric(c.ss[2]," dB"),metric(c.csi[2]," dB"),noise(c.ss[2]),noise(c.csi[2]),noiseColor(c.ss[2]),noiseColor(c.csi[2]));
        boolean bare=snap!=null&&snap.androidOnly;
        if(bare&&c.neighbours.isEmpty())return;
        title("Neighbours");
        row(DIM,"","NR-ARFCN","PCI","SS-RSRP","SS-RSRQ","SINR",NONE);
        for(int i=0;i<8;i++) {
            NrScan.Measured x=i<c.neighbours.size()?c.neighbours.get(i):null;
            if(x==null&&bare)break;
            if(x==null)row(TEXT,"N",NA,NA,NA,NA,NA,NONE);
            else row(TEXT,"N",number(x.arfcn),number(x.pci),level(x.rsrp),level(x.rsrq),level(x.sinr),Double.isNaN(x.rsrp)?NONE:(int)Math.round(x.rsrp));
        }
        if(bare)return;
        title("Measurement Report");
        if(m.report.isEmpty())note("Телефон ещё не отправлял отчёт об измерениях 5G");
        else {
            long age=snap==null?0:Math.max(0,snap.nowMs-m.reportAt)/1000;
            grid(44,"Event",text(m.reportEvent),"Age",age+" s");
            row(DIM,"","NR-ARFCN","PCI","RSRP","RSRQ","SINR",NONE);
            for(NrScan.Measured x:m.report)row(TEXT,x.serving?"S":"N",number(x.arfcn),number(x.pci),level(x.rsrp),level(x.rsrq),level(x.sinr),Double.isNaN(x.rsrp)?NONE:(int)Math.round(x.rsrp));
        }
    }

    private void config(NrScan.Cell s,int arfcn,int band) {
        if(s==null)s=new NrScan.Cell();
        double f=NrScan.mhz(arfcn);
        grid(44,"Duplex Mode",text(NrScan.duplex(band)),"3GPP Band Number",band==NONE?NA:"n"+band);
        grid(44,"NR-ARFCN / Frequency",number(arfcn)+(Double.isNaN(f)?"":String.format(Locale.ROOT," / %.2f MHz",f)),"Subcarrier Spacing",s.scs==null?NA:s.scs.replace("kHz","")+" kHz");
        grid(44,"Bandwidth DL",width(s.mhz(),s.rb),"Bandwidth UL",width(s.ulMhz(),s.rbUl));
        grid(44,"TDD Pattern",text(s.tdd));
        grid(44,"SSB Period",text(s.ssbPeriod),"SS/PBCH Power",metric(s.power," dBm"),"PRACH Config",number(s.prach));
        grid(44,s.pointA!=NONE||s.offsetA==NONE?"Point A (ARFCN)":"Offset to Point A",number(s.pointA!=NONE?s.pointA:s.offsetA),"q-RxLevMin",metric(s.rxLevMin," dBm"));
        grid(44,"Cell Barred",m.barred==null?NA:m.barred.equals("barred")?"Barred":"Not barred","NCI",nci(s));
        long v=c.nci>=0?c.nci:s.nci;
        grid(44,"gNB / Cell · gNB 24 бита",v<0?NA:(v>>12)+" / "+(v&4095),"NCI (hex)",v<0?NA:String.format(Locale.ROOT,"%09X",v));
        if(snap==null||!snap.androidOnly)note("Параметры — из SIB1 и RRC Reconfiguration модема");
    }
    private static String width(double mhz,int rb) { return rb==NONE?NA:Double.isNaN(mhz)?rb+" RB":RadioState.mhz(mhz)+" MHz / "+rb+" RB"; }

    private void sessions() {
        line("5G-GUTI",m.guti);line("5GMM State",m.registration);line("RRC State",m.rrc);
        int n=Math.max(2,m.sessions.size());
        for(int i=0;i<n;i++) {
            NrScan.Session s=i<m.sessions.size()?m.sessions.get(i):new NrScan.Session();
            title("PDU Session #"+(i+1));
            grid(44,"Session ID",s.id>0?""+s.id:NA,"5QI",number(s.qi),"Type",text(s.type),"State",s.active?"Active":NA);
            grid(44,"DNN",text(s.dnn),"AMBR DL/UL",text(s.ambr));
            grid(44,"IP",text(s.ip),"S-NSSAI",text(s.slice));
        }
    }

    private void signaling() {
        note(m.signals.isEmpty()?"Сообщений 5G ещё не было":"Новые сверху · нажмите на сообщение, чтобы увидеть его поля");
        for(LteSignal x:m.signals) {
            String tag=x.tag();
            p.rect(7*d,y+4*d,40*d,y+33*d,2*d,tag.equals("NR")?0xff3f8f6b:0xffd9553f);
            text(tag,23.5f*d,y+23*d,11,0xffffffff,GraphPainter.CENTER,30*d);
            text(x.uplink?"↑":"↓",50*d,y+24*d,18,x.uplink?0xfff28c28:0xff2f8fe4,GraphPainter.CENTER,14*d);
            text(x.name,62*d,y+16*d,14,TEXT,GraphPainter.LEFT,w-82*d);
            String t=x.detail==null?"":x.detail;
            text(x.clock+(t.isEmpty()?"":"  ·  "+(t.length()>38?t.substring(0,37)+"…":t)),62*d,y+31*d,11,DIM,GraphPainter.LEFT,w-82*d);
            text("›",w-12*d,y+24*d,18,DIM,GraphPainter.CENTER,14*d);
            p.touch(x,y,y+37*d);
            p.line(6*d,y+37*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }

    private static String blank(String v) { return NA.equals(v)?"":v; }
    private void bars(String name,String a,String b,float pa,float pb,int ca,int cb) {
        if(snap!=null&&snap.androidOnly) {
            if(NA.equals(a)&&NA.equals(b))return;
            if(NA.equals(b)) { // One value takes the place of both.
                text(name,.32f*w-6*d,y+15*d,12,DIM,GraphPainter.RIGHT,.32f*w-10*d);
                bar(.32f*w+2*d,y+1*d,.68f*w-8*d,18*d,pa,ca);
                text(a,.66f*w,y+15*d,14,TEXT,GraphPainter.CENTER,.6f*w);
                y+=21*d;
                return;
            }
        }
        float left=.32f*w,col=(w-left-4*d)/2;
        text(name,left-6*d,y+15*d,12,DIM,GraphPainter.RIGHT,left-10*d);
        if(!NA.equals(a))bar(left+2*d,y+1*d,col-4*d,18*d,pa,ca);
        if(!NA.equals(b))bar(left+col+2*d,y+1*d,col-4*d,18*d,pb,cb);
        text(a,left+.5f*col,y+15*d,14,TEXT,GraphPainter.CENTER,col-6*d);
        text(b,left+1.5f*col,y+15*d,14,TEXT,GraphPainter.CENTER,col-6*d);
        y+=21*d;
    }
    private void row(int color,String mark,String arfcn,String pci,String rsrp,String rsrq,String sinr,int dbm) {
        if(snap!=null&&snap.androidOnly) { rsrp=blank(rsrp);rsrq=blank(rsrq);sinr=blank(sinr);arfcn=blank(arfcn); }
        float size=color==DIM?12:14;
        text(mark,.05f*w,y+16*d,11,DIM,GraphPainter.CENTER,.08f*w);
        text(arfcn,.20f*w,y+16*d,size,color,GraphPainter.CENTER,.20f*w);
        text(pci,.38f*w,y+16*d,size,color,GraphPainter.CENTER,.13f*w);
        if(dbm!=NONE)bar(.46f*w,y+2*d,.20f*w,18*d,power(dbm),powerColor(dbm));
        text(rsrp,.56f*w,y+16*d,size,color,GraphPainter.CENTER,.18f*w);
        text(rsrq,.76f*w,y+16*d,size,color,GraphPainter.CENTER,.17f*w);
        text(sinr,.92f*w,y+16*d,size,color,GraphPainter.CENTER,.14f*w);
        y+=22*d;
    }
    private void title(String name) { y+=24*d;text(name,w/2,y,19,TEXT,GraphPainter.CENTER,w-12*d);y+=13*d; }
    private void note(String t) { y+=6*d;text(t,w/2,y+12*d,11,DIM,GraphPainter.CENTER,w-16*d);y+=20*d; }
    private void line(String name,String v) {
        text(name,.30f*w,y+16*d,13,DIM,GraphPainter.RIGHT,.28f*w);
        text(text(v),.33f*w,y+16*d,14,TEXT,GraphPainter.LEFT,.65f*w);
        y+=25*d;
    }
    /** Names and values by turns, in equal columns. */
    private void grid(int height,String... cells) {
        if(snap!=null&&snap.androidOnly) {
            java.util.List<String> have=new java.util.ArrayList<>();
            // The card on top keeps its columns: its bars are drawn apart.
            if(y<85*d) { cells=cells.clone();for(int i=0;i+1<cells.length;i+=2)if(NA.equals(cells[i+1]))cells[i]=cells[i+1]="";have=java.util.Arrays.asList(cells); }
            else for(int i=0;i+1<cells.length;i+=2)if(!NA.equals(cells[i+1])&&!cells[i+1].isEmpty()) { have.add(cells[i]);have.add(cells[i+1]); }
            if(have.isEmpty())return;
            cells=have.toArray(new String[0]);
        }
        int n=cells.length/2;float q=w/n;
        for(int i=0;i<n;i++) {
            text(cells[2*i],(i+.5f)*q,y+13*d,12,DIM,GraphPainter.CENTER,q-8*d);
            text(cells[2*i+1],(i+.5f)*q,y+31*d,14,TEXT,GraphPainter.CENTER,q-10*d);
        }
        y+=height*d;
    }
    private void text(String t,float x,float at,float size,int color,int align,float available) { ExpertLte.text(p,d,t==null||t.isEmpty()?" ":t,x,at,size,false,color,align,available); }
    private void bar(float x,float at,float width,float height,float part,int color) { ExpertLte.bar(p,d,x,at,width,height,part,color); }

    private static String text(String v) { return v==null||v.isEmpty()?NA:v; }
    private static String number(int v) { return v==NONE||v<0?NA:Integer.toString(v); }
    private static String metric(int v,String unit) { return v==NONE?NA:v+unit; }
    private static String level(double v) { return Double.isNaN(v)?NA:RadioState.mhz(v); }
    private static float part(double v,double low,double high) { return (float)Math.max(0,Math.min(1,(v-low)/(high-low))); }
    private static int color(double v,double a,double b,double c) { return v>=a?ExpertLte.GOOD:v>=b?ExpertLte.FAIR:v>=c?ExpertLte.WEAK:ExpertLte.BAD; }
    private static float power(int v) { return part(v,-140,-44); }
    private static int powerColor(int v) { return color(v,-85,-95,-105); }
    private static float quality(int v) { return part(v,-30,0); }
    private static int qualityColor(int v) { return color(v,-10,-13,-17); }
    private static float noise(int v) { return part(v,-20,40); }
    private static int noiseColor(int v) { return color(v,20,10,0); }
}
