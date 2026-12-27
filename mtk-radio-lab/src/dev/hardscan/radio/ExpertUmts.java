package dev.hardscan.radio;

import java.util.Locale;

/** Pages of a SIM in 3G, laid out as the WCDMA pages of NSG. A dash stands for what the modem did not tell. */
final class ExpertUmts {
    private static final String NA=ExpertLte.NA;
    static final String[] TITLES={"WCDMA Cell Graphing","UTRA Sessions","WCDMA RACH Analysis","WCDMA Data Metrics","HSPA Data",
        "WCDMA Cell Table","WCDMA Cell Configurations","WCDMA Dedicated Mode","Signaling","Events","Signaling Analysis","Failure Analysis",LinkCheck.TITLE,Heat.TITLE};
    static final String[] KEYS={"graph","sessions","rach","data","hspa","cells","config","dedicated","signaling","events","flow","faults",LinkCheck.KEY,Heat.KEY};
    /** The pages Android has something for. */
    static final int[] ANDROID={0,5,12,13};
    private static final int DIM=ExpertLte.DIM,TEXT=ExpertLte.TEXT,GRID=ExpertLte.GRID,NONE=RadioState.NONE;
    private static final int[] LINES={0xffab6cd0,0xffffbc41,0xffff7f27,0xff9a9a9a,0xffe34d51};
    private final GraphPainter p;
    private final float w,d,screen;
    private final RadioState.Snap snap;
    private final RadioState.Sim s,phone;
    private final UmtsView u;
    private final EmUmtsScan.Cell c;
    private final EmUmtsScan.Broadcast b;
    private final UmtsRrc.State m;
    private final int slot;
    private float y;

    static float draw(GraphPainter p,RadioState.Snap snap,int slot,int page,float width,float density,float screen) {
        return new ExpertUmts(p,snap,slot,width,density,screen).draw(page);
    }
    private ExpertUmts(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen) {
        this.p=p;this.snap=snap;this.slot=slot;this.w=w;this.d=d;this.screen=screen;
        RadioState.Sim x=snap==null?null:snap.sims[slot];
        s=x!=null&&x.umts()?x:new RadioState.Sim();
        phone=snap==null?null:snap.metadata[slot];
        u=s.umts==null?new UmtsView():s.umts;c=u.cell;b=u.broadcast;m=u.messages;
    }

    private float draw(int page) {
        p.rect(0,0,w,Math.max(screen,720*d),0,ExpertLte.BG);
        y=3*d;
        Relief.card(p,d,3*d,y,w-3*d,y+82*d,8*d,ExpertLte.CARD);
        double rscp=c!=null?c.rscp:s.rsrp==NONE?Double.NaN:s.rsrp,ecno=c!=null?c.ecno:s.rsrq==NONE?Double.NaN:s.rsrq;
        float q=w/4;
        if(!Double.isNaN(rscp))bar(2*q+4*d,y+17*d,q-8*d,18*d,power(rscp),powerColor(rscp));
        if(!Double.isNaN(ecno))bar(3*q+4*d,y+17*d,q-8*d,18*d,quality(ecno),qualityColor(ecno));
        grid(38,"UARFCN",number(s.earfcn),"PSC",number(s.pci),"RSCP",one(rscp," dBm"),"Ec/N0",one(ecno," dB"));
        ExpertLte.trends(p,snap==null?null:snap.history[slot],snap==null?0:snap.nowMs,w,d,y-38*d,(z,k)->k==0?z.umts[1]:Double.NaN);
        p.observation("rscp",one(rscp," dBm"),y-9*d);p.observation("ecno",one(ecno," dB"),y-9*d);
        String lac=NA,cell=NA;
        java.util.regex.Matcher id=java.util.regex.Pattern.compile("LAC (\\d+) · CID (\\d+)").matcher(s.cell==null?"":s.cell);
        if(id.find()) { long v=Long.parseLong(id.group(2));lac=id.group(1);cell=v>65535?(v>>16)+" / "+(v&65535):""+v; }
        String network=s.networkCode==null?snap!=null&&snap.androidOnly&&s.plmn!=null?s.plmn:NA:s.networkCode.replace(" "," / ");
        grid(40,"PLMN",network,"Band",band()==NONE?NA:String.format(Locale.ROOT,"B%02d",band()),"LAC",lac,"RNC / CellID",cell);
        if(s.phoneLevel)note("Уровень — от Android: модем не прислал кадры соты 3G");
        else if(c==null&&s.umts()&&snap!=null&&!snap.androidOnly)note("Модем не прислал кадры соты 3G, Android её тоже не назвал");
        y+=10*d;
        if(page!=5)title(TITLES[page]);
        switch(page) {
            case 0: chart();break;
            case 1: sessions();break;
            case 2: rach();break;
            case 3: data();break;
            case 4: hspa();break;
            case 5: cells(rscp,ecno);break;
            case 6: config(rscp);break;
            case 7: dedicated();break;
            case 8: signaling();break;
            case 9: y=ExpertLte.events(p,snap,slot,w,d,screen,y);break;
            case 10: y=ExpertLte.flow(p,snap,slot,w,d,y);break;
            case 11: y=ExpertLte.faults(p,snap,slot,w,d,y);break;
            case 12: y=LinkCheck.draw(p,snap,slot,w,d,y);break;
            case 13: y=Heat.draw(p,snap,slot,w,d,screen,y);break;
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }
    private int band() { return c!=null&&c.band!=NONE?c.band:UmtsView.band(s.earfcn); }

    private void chart() {
        y=LinkCheck.strip(p,snap,slot,false,w,d,y);
        // The power grows downwards, as in NSG: it is drawn with the opposite sign.
        double[] level={-120,0};
        y=ExpertLte.plot(p,snap,slot,w,d,screen,y,new String[]{"RSSI","RSCP","RSCP Nb0","RSCP Nb1","TxPower"},LINES,
            new double[][]{level,level,level,level,{-50,40}},new double[]{-20,-40,-60,-80,-100},(q,k)->k==4?-q.umts[4]:q.umts[k]);
    }

    private void sessions() {
        for(int i=0;i<Math.max(3,u.sessions.size());i++) {
            UmtsRrc.Session x=i<u.sessions.size()?u.sessions.get(i):new UmtsRrc.Session();
            String ip=x.ip,state=x.state;
            if(i==0&&ip==null&&phone!=null&&phone.dataIp!=null) { ip=phone.dataIp;if(state==null)state="Active"; }
            y+=16*d;text("Session #"+(i+1),w/2,y,14,0xffab6cd0,GraphPainter.CENTER,w-12*d);y+=5*d;
            grid(42,"NSAPI",number(x.nsapi),"APN",text(x.apn),"State",text(state));
            grid(42,"MBR DL/UL",text(x.mbr),"GBR DL/UL",text(x.gbr));
            line("PDN IP",ip);
        }
        if(u.sessions.isEmpty())note("APN и MBR видны, если сессия открылась во время замера");
    }

    private void rach() {
        grid(44,"Establish Cause",words(m.cause));
        grid(44,"Cell Update Cause",words(m.cellUpdate),"Release Cause",words(m.release));
        grid(44,"Ec/N0 при доступе",one(m.accessEcno," dB"));
        grid(44,"Preamble Count",NA,"Max Preamble",NA);
        grid(44,"Preamble Offset",NA,"TxPower",NA);
        grid(44,"Message Length",NA,"Max TxPower",NA);
        grid(44,"AICH Status",NA);
    }

    private void data() {
        row("","Downlink","Uplink");
        row("IP Thpt",rate(s.dlMbps),rate(s.ulMbps));
        row("RLC PDU Thpt",NA,NA);
        row("RLC SDU Thpt",NA,NA);
        long now=snap==null?0:snap.nowMs;
        row("HS-MAC Thpt",u.hspa.down(now)?rate(u.hspa.dl/1e6):NA,u.hspa.up(now)?rate(u.hspa.ul/1e6):NA);
        y+=8*d;
        double max=.1;
        if(snap!=null)for(RadioState.Point q:snap.history[slot])if(q.ms<=snap.nowMs&&q.ms>snap.nowMs-ExpertLte.KEPT*1000L)max=Math.max(max,Math.max(q.dl,q.ul));
        double[] fit=ExpertLte.speedScale(max),scale={0,fit[1]};
        y=ExpertLte.plot(p,snap,slot,w,d,screen,y,new String[]{"IP DL, Mbps","IP UL, Mbps"},new int[]{0xff249dcc,0xffe34d51},
            new double[][]{scale,scale},new double[]{fit[0],2*fit[0],3*fit[0],4*fit[0]},(q,k)->{double v=k==0?q.dl:q.ul;return v<0?Double.NaN:v;});
    }

    private void hspa() {
        boolean dch="CELL_DCH".equals(u.rrc);
        grid(44,"Режим данных",text(u.mode),"RRC State",text(u.rrc));
        section("HSDPA Info.");
        grid(44,"Configured",dch?m.hsdpa?"Yes":"No":NA,"HARQ Processes",text(m.harq),"64QAM",m.hsdpa?m.qam64?"On":"Off":NA);
        grid(44,"MAC",text(m.mac),"CQI",NA,"Codes Used",NA);
        grid(44,"Act. Block Size",NA,"Req. Block Size",NA,"Blocks Fail/Success",NA);
        long now=snap==null?0:snap.nowMs;EmUmtsScan.Hspa h=u.hspa;boolean down=h.down(now),up=h.up(now);
        grid(44,"HS-MAC Thpt",down?rate(h.dl/1e6):NA,"Tx / New Blocks",down?h.sent+" / "+h.fresh:NA,"Blocks Retx",down&&h.again()>=0?h.again()+" %":NA);
        grid(44,"CQI Feedback Cycle",text(m.cqiCycle),"CQI Power Offset",text(m.cqiPower));
        grid(44,"HS-SCCH",text(m.scch),"ΔACK / ΔNACK / ΔCQI",text(m.deltas));
        section("HSUPA Info.");
        grid(44,"Configured",dch?m.hsupa?"Yes":"No":NA,"TTI",text(m.tti),"Max Codes",text(m.codes));
        grid(44,"Initial Grant Index",text(m.grant),"Avg. Grant Index",NA,"Happy Rate",NA);
        grid(44,"E-DCH MAC Thpt",up?rate(h.ul/1e6):NA,"E-DCH Blocks",up?""+h.blocks:NA,"ACK / NACK",up?h.ack+" / "+h.nack:NA);
        grid(44,"Happy Bit Delay",text(m.happy),"E-TFCI Table",text(m.etfci),"16QAM UL",m.qam16Ul?"On":m.etfci!=null?"Off":NA);
        note(dch?h.dlAt>0||h.ulAt>0?"Настройки — из сообщений RRC, счётчики — раз в секунду":"Счётчики блоков — с запросом скрытых данных":"HSPA работает в CELL_DCH");
    }

    private void cells(double rscp,double ecno) {
        double f=c==null?dl(s.earfcn):dl(c.uarfcn);
        int up=c==null?NONE:c.uarfcnUl;
        line("3GPP Band",band()==NONE?null:"B"+band()+(band()==1?" · 2100":band()==8?" · 900":""));
        line("RRC State",u.rrc);
        line("UARFCN DL/UL",s.earfcn==NONE?null:s.earfcn+(up==NONE?"":" / "+up));
        line("Carrier Freq DL",Double.isNaN(f)?null:RadioState.mhz(f)+" MHz");
        line("Carrier RSSI",s.rssi==NONE?null:s.rssi+" dBm");
        line("UE TxPower",s.txDbm==NONE?null:s.txDbm+" dBm");
        line("UL Interference",b==null||b.interference==NONE?null:b.interference+" dBm");
        title(TITLES[5]);
        cell(DIM,"","UARFCN","PSC","Ec/N0","RSCP",Double.NaN,Double.NaN);
        if(c==null) { if(s.earfcn!=NONE)cell(TEXT,"A",number(s.earfcn),number(s.pci),one(ecno,""),one(rscp,""),rscp,ecno);return; }
        for(int pass=0;pass<2;pass++)for(EmUmtsScan.Near x:c.cells)if(x.active==(pass==0)) {
            cell(TEXT,x.active?"A":"N",""+x.uarfcn,""+x.psc,one(x.ecno,""),one(x.rscp,""),x.rscp,x.ecno);
            if(x.uarfcn!=s.earfcn||x.psc!=s.pci)y+=Nearby.line(p,snap,"3G",x.uarfcn,x.psc,-1,w,d,y);
        }
        if(m.report!=null) {
            title("Measurement Report");
            grid(44,"Event / Cell",m.report,"Ec/N0",one(m.reportEcno," dB"),"RSCP",one(m.reportRscp," dBm"));
        }
    }

    private void config(double rscp) {
        double f=dl(s.earfcn);
        grid(44,"Band Class",band()==NONE?NA:"B"+band(),"Carrier Freq DL",Double.isNaN(f)?NA:RadioState.mhz(f)+" MHz","UARFCN UL",c==null?NA:number(c.uarfcnUl));
        grid(44,"CPICH TxPower",b==null?NA:metric(b.cpichDbm," dBm"),"Path Loss",b==null||b.cpichDbm==NONE||Double.isNaN(rscp)?NA:one(b.cpichDbm-rscp," dB"),"UL Interference",b==null?NA:metric(b.interference," dBm"));
        grid(44,"q-QualMin",b==null?NA:b.qualMin+" dB","q-RxLevMin",b==null?NA:b.rxLevMin+" dBm");
        boolean idle=c!=null&&!c.dch&&b!=null;
        grid(44,"Squal",idle?one(b.squal," dB"):NA,"Srxlev",idle?one(b.srxlev," dB"):NA);
        grid(44,"RAC",c==null?NA:number(c.rac),"URA",b==null?NA:number(b.ura),"Neighbours",m.meas.same.whole?""+m.meas.same.list.size():m.meas.sib.whole?""+m.meas.sib.list.size():NA);
        grid(44,"RNC / CellID",c==null||c.cid<0?NA:(c.cid>>16)+" / "+(c.cid&65535),"UTRAN Cell ID",c==null||c.cid<0?NA:""+c.cid);
        grid(44,"READY Timer",EmGsmScan.timer(u.mobility,0),"RAU Timer",EmGsmScan.timer(u.mobility,1));
        if(b==null)note("Пороги и CPICH модем сообщает вне CELL_DCH");
        measurements();
    }

    /** Orders of the network to measure and report: they decide on the active set and on leaving 3G. */
    private void measurements() {
        UmtsMeas x=m.meas;
        if(!x.rules.isEmpty()) {
            section("События измерений");
            for(UmtsMeas.Rule r:x.rules.values()) {
                y+=4*d;
                wide(UmtsMeas.kind(r),r.every==null?"":"каждые "+r.every+" с",DIM);
                for(java.util.Map.Entry<String,String> e:r.events.entrySet())wide(e.getKey()+" · "+UmtsMeas.words(e.getKey()),e.getValue(),TEXT);
            }
        } else if(snap!=null&&!snap.androidOnly)note(c!=null&&c.dch?"События измерений сеть задала до начала записи":"События измерений сеть задаёт в CELL_DCH");
        UmtsMeas.Cells own=x.same.list.isEmpty()?x.sib:x.same;
        neighbours("Соседи 3G, своя частота · PSC",own,own.list.values());
        java.util.TreeMap<String,java.util.List<String>> by=new java.util.TreeMap<>();
        for(String v:x.other.list.values()) { String[] a=v.split(" ");by.computeIfAbsent(a[0],k->new java.util.ArrayList<>()).add(a[1]); }
        for(java.util.Map.Entry<String,java.util.List<String>> e:by.entrySet())neighbours("Соседи 3G, UARFCN "+e.getKey()+" · PSC",x.other,e.getValue());
        neighbours("Соседи 2G · ARFCN / BSIC",x.gsm,x.gsm.list.values());
    }
    private void wide(String name,String v,int color) { y=p.place("line",name,y);
        text(name,8*d,y+15*d,13,DIM,GraphPainter.LEFT,.42f*w);
        if(p.measure(v,13*d,false)>.54f*w) { y+=18*d;text(v,20*d,y+15*d,13,color,GraphPainter.LEFT,w-28*d); } // On a line of its own.
        else text(v,.45f*w,y+15*d,13,color,GraphPainter.LEFT,.54f*w);
        y+=20*d;
    }
    private void neighbours(String name,UmtsMeas.Cells c,java.util.Collection<String> all) {
        if(all.isEmpty())return;
        section(name+" ("+(c.whole?"":"не все, ")+all.size()+")");
        StringBuilder b=new StringBuilder();int n=0,per=name.contains("BSIC")?5:9;
        for(String v:all) {
            b.append(b.length()==0?"":", ").append(v);
            if(++n%per==0||n==all.size()) { text(b.toString(),8*d,y+14*d,13,TEXT,GraphPainter.LEFT,w-16*d);y+=18*d;b.setLength(0); }
        }
    }

    private void dedicated() {
        EmUmtsScan.Antennas a=u.antennas;
        boolean dch=c!=null&&c.dch;
        grid(44,"RRC State",text(u.rrc),"Режим данных",text(u.mode));
        grid(44,"SIR",NA,"UE TxPower",dch?metric(c.txDbm," dBm"):NA);
        grid(44,"DPCCH TxPower",a==null?NA:metric(a.dpcch," dBm"),"Power Headroom",a==null?NA:metric(a.headroom," dB"));
        grid(44,"Power Ctrl Alg.",text(m.algorithm),"TPC Step Size",text(m.step));
        grid(44,"SF UL",text(m.sfUl),"SF DL",text(m.sfDl),"HSPA",m.hsdpa?m.hsupa?"HSDPA + HSUPA":"HSDPA":m.hsupa?"HSUPA":NA);
        grid(44,"RSCP Tx-ант. / 2-я",a==null?NA:a.rscp[0]+" / "+(a.rscp[1]==NONE?"-":a.rscp[1])+" dBm","RSSI Tx-ант. / 2-я",a==null?NA:a.rssi[0]+" / "+a.rssi[1]+" dBm");
        EmGsmScan.Speech s=u.speech;
        grid(44,"Speech Codec DL",s==null?NA:EmGsmScan.codec(s.dl),"Speech Codec UL",s==null?NA:EmGsmScan.codec(s.ul));
        grid(44,"TrCH BLER DL",NA,"BLER Target",text(m.bler),"Max TxPower",metric(m.maxTx," dBm"));
        if(m.meas.gapsText()!=null)line("Compressed Mode",m.meas.gapsText());
        if(!dch)note("Сейчас нет выделенного канала 3G");
    }

    private void signaling() {
        note(u.signals.isEmpty()?"Сообщений 3G ещё не было":"Новые сверху · нажмите на сообщение, чтобы увидеть его поля");
        for(LteSignal x:u.signals) {
            String tag=x.tag();
            Relief.plate(p,7*d,y+4*d,42*d,y+33*d,5*d,tag.equals("UMTS")?0xff777777:0xff5a63b8);
            text(tag,24.5f*d,y+23*d,11,0xffffffff,GraphPainter.CENTER,33*d);
            text(x.uplink?"↑":"↓",52*d,y+24*d,18,x.uplink?0xfff28c28:0xff2f8fe4,GraphPainter.CENTER,14*d);
            text(x.name,64*d,y+16*d,14,TEXT,GraphPainter.LEFT,w-84*d);
            String t=x.detail==null?"":x.detail.replace('\n',' ');
            text(x.clock+(t.isEmpty()?"":"  ·  "+(t.length()>38?t.substring(0,37)+"…":t)),64*d,y+31*d,11,DIM,GraphPainter.LEFT,w-84*d);
            text("›",w-12*d,y+24*d,18,DIM,GraphPainter.CENTER,14*d);
            p.touch(x,y,y+37*d);
            Relief.rule(p,6*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }

    private void cell(int color,String mark,String uarfcn,String psc,String ecno,String rscp,double level,double noise) { y=p.place("cell",mark,y);
        float size=color==DIM?12:14;
        text(mark,.05f*w,y+16*d,11,DIM,GraphPainter.CENTER,.08f*w);
        text(uarfcn,.19f*w,y+16*d,size,color,GraphPainter.CENTER,.18f*w);
        text(psc,.37f*w,y+16*d,size,color,GraphPainter.CENTER,.14f*w);
        if(!Double.isNaN(noise))bar(.47f*w,y+2*d,.24f*w,18*d,quality(noise),qualityColor(noise));
        if(!Double.isNaN(level))bar(.73f*w,y+2*d,.25f*w,18*d,power(level),powerColor(level));
        text(ecno,.59f*w,y+16*d,size,color,GraphPainter.CENTER,.22f*w);
        text(rscp,.855f*w,y+16*d,size,color,GraphPainter.CENTER,.23f*w);
        y+=22*d;
    }
    private void row(String name,String a,String z) { y=p.place("table",name.isEmpty()?a:name,y);
        text(name,.34f*w,y+16*d,13,DIM,GraphPainter.RIGHT,.32f*w);
        int color=name.isEmpty()?DIM:TEXT;
        text(a,.52f*w,y+16*d,14,color,GraphPainter.CENTER,.28f*w);
        text(z,.82f*w,y+16*d,14,color,GraphPainter.CENTER,.28f*w);
        y+=22*d;
    }
    private void section(String t) { y=p.place("title",t,y); y+=18*d;text(t,8*d,y,15,DIM,GraphPainter.LEFT,w-16*d);y+=6*d; }
    private void title(String name) { y=p.place("title",name,y); y+=24*d;Relief.title(p,d,name,w,y,19*d);text(name,w/2,y,19,TEXT,GraphPainter.CENTER,w-12*d);y+=13*d; }
    private void note(String t) { y=p.place("note","",y); y+=6*d;text(t,w/2,y+12*d,11,DIM,GraphPainter.CENTER,w-16*d);y+=20*d; }
    private void line(String name,String v) {
        if((v==null||v.isEmpty())&&snap!=null&&snap.androidOnly)return;
        y=p.place("line",name,y);
        text(name,.46f*w,y+16*d,13,DIM,GraphPainter.RIGHT,.44f*w);
        text(text(v),.50f*w,y+16*d,14,TEXT,GraphPainter.LEFT,.48f*w);
        y+=22*d;
    }
    /** Names and values by turns, in equal columns. */
    private void grid(int height,String... cells) {
        if(snap!=null&&snap.androidOnly) {
            java.util.List<String> have=new java.util.ArrayList<>();
            // The card on top keeps its columns: its bars are drawn apart.
            if(y<85*d) { cells=cells.clone();for(int i=0;i+1<cells.length;i+=2)if(NA.equals(cells[i+1]))cells[i]=cells[i+1]="";have=java.util.Arrays.asList(cells); }
            else for(int i=0;i+1<cells.length;i+=2)if(p.keep(cells[i],!NA.equals(cells[i+1])&&!cells[i+1].isEmpty())) { have.add(cells[i]);have.add(cells[i+1]); }
            if(have.isEmpty())return;
            cells=have.toArray(new String[0]);
        }
        y=p.place("grid",cells[0],y);
        int n=cells.length/2;float q=w/n;
        for(int i=0;i<n;i++) {
            text(cells[2*i],(i+.5f)*q,y+13*d,12,DIM,GraphPainter.CENTER,q-8*d);
            text(cells[2*i+1],(i+.5f)*q,y+31*d,14,TEXT,GraphPainter.CENTER,q-10*d);
        }
        y+=height*d;
    }
    private void text(String t,float x,float at,float size,int color,int align,float available) { ExpertLte.text(p,d,t==null||t.isEmpty()?" ":t,x,at,size,false,color,align,available); }
    private void bar(float x,float at,float width,float height,float part,int color) { ExpertLte.bar(p,d,x,at,width,height,part,color); }

    /** Downlink carrier, TS 25.101 5.4.3, for the bands whose offset is zero. */
    static double dl(int uarfcn) { int b=UmtsView.band(uarfcn);return b==1?uarfcn/5.:b==8?340+uarfcn/5.:b==3?1575+uarfcn/5.:Double.NaN; }
    /** originatingSubscribedTrafficCall as NSG writes it. */
    private static String words(String v) { return v==null||v.isEmpty()?NA:Character.toUpperCase(v.charAt(0))+v.substring(1); }
    private static String text(String v) { return v==null||v.isEmpty()?NA:v; }
    private static String number(int v) { return v==NONE||v<0?NA:Integer.toString(v); }
    private static String metric(int v,String unit) { return v==NONE?NA:v+unit; }
    private static String one(double v,String unit) { return Double.isNaN(v)?NA:String.format(Locale.ROOT,"%.1f",v)+unit; }
    private static String rate(double mbps) { return mbps<0?NA:mbps<1?Math.round(mbps*1000)+" kbps":String.format(Locale.ROOT,"%.2f Mbps",mbps); }
    // Lengths and colours as in the NSG recording of 24.12.2026: −109 dBm is 0.3 of the bar, −15 dB is half of it.
    private static float power(double v) { return (float)Math.max(0,Math.min(1,(v+140)/100)); }
    private static int powerColor(double v) { return Quality.color("3G",Quality.LEVEL,v); }
    private static float quality(double v) { return (float)Math.max(0,Math.min(1,(v+30)/30)); }
    private static int qualityColor(double v) { return Quality.color("3G",Quality.RSRQ,v); }
}
