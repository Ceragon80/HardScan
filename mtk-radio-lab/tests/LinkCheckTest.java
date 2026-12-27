package dev.hardscan.radio;

import java.util.*;

/** What holds the connection back, in each network; the bands since the start; the same on the way of a drive. */
public final class LinkCheckTest {
    private static final int NONE=RadioState.NONE;
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static RadioState.Sim lte(int rsrp,int sinr,int phr) {
        RadioState.Sim m=new RadioState.Sim();m.tech="LTE";m.earfcn=1300;m.pci=301;m.band=3;m.bwMHz=20;m.rsrp=rsrp;m.rsrq=-10;m.sinr=sinr;m.phr=phr;m.dlMbps=m.lteMbps[0]=30;m.ulMbps=m.lteMbps[1]=2;return m;
    }
    private static RadioState.Snap snap(RadioState.Sim m,long now) { RadioState.Snap s=new RadioState.Snap();s.nowMs=now;s.fromModem=true;s.sims[0]=m;s.sims[1]=new RadioState.Sim();return s; }
    private static int code(RadioState.Sim m) { return LinkCheck.of(snap(m,1000),0).code; }
    private static String text(LinkCheck.View v) { StringBuilder b=new StringBuilder();for(Object o:v.rows)if(o instanceof LinkCheck.Row) { LinkCheck.Row r=(LinkCheck.Row)o;b.append(r.name).append('=').append(r.value).append(';'); }return b.toString(); }
    private static RadioState.Neighbour near(String label,int level) { RadioState.Neighbour n=new RadioState.Neighbour();n.label=label;n.level=level;return n; }

    private static void lte() {
        check(code(lte(-85,20,20))==LinkCheck.GOOD&&code(lte(-105,20,20))==LinkCheck.FAIR,"good and fair");
        check(code(lte(-119,-4,-3))==LinkCheck.LEVEL,"the level comes before its consequences");
        check(code(lte(-85,1,20))==LinkCheck.NOISE&&code(lte(-85,20,-2))==LinkCheck.POWER,"noise, power");
        check(code(lte(-85,255,NONE))==LinkCheck.GOOD&&code(lte(-140,255,NONE))==LinkCheck.UNKNOWN,"no value is no answer");
        RadioState.Sim m=lte(-85,14,20);m.blerDl=40;check(code(m)==LinkCheck.ERRORS,"repeats");
        m=lte(-90,14,20);m.neighbours.add(near("1300/302",-88));m.neighbours.add(near("3250/303",-70));
        LinkCheck.View v=LinkCheck.of(snap(m,1000),0);
        check(v.code==LinkCheck.OVERLAP&&text(v).contains("Отрыв от соседа=-2 дБ;"),"only the same frequency disturbs "+text(v));
        m=lte(-90,14,20);m.icd=new IcdNative.Cc[]{new IcdNative.Cc()};IcdNative.Cc c=m.icd[0];
        c.pci=301;c.dlAt=c.dlRateAt=c.cfiAt=900;c.dlGrants=500;c.dlRb=50;c.dlRate=20000000;c.cfi[0]=500;c.cfi[2]=500;
        String t=text(LinkCheck.of(snap(m,1000),0));
        check(t.contains("Ресурс PCell нам=25 %")&&t.contains("При всей полосе PCell=около 80 Мбит/с")&&t.contains("=2.0 из 3 символов"),t);
        check(!text(LinkCheck.of(snap(m,9000),0)).contains("Ресурс PCell"),"an old second is not now");
        c.pci=5;check(!text(LinkCheck.of(snap(m,1000),0)).contains("Ресурс PCell"),"of another cell");
    }
    private static RadioState.Carrier second(int channel,int on,int rsrp) { RadioState.Carrier q=new RadioState.Carrier();q.index=1;q.channel=channel;q.pci=9;q.configured=true;q.on=on;q.rsrp=rsrp;return q; }
    /** Six seconds of the same state, a second apart. */
    private static CaCheck.View ca(CaCheck c,RadioState.Sim m,UeCapability can,boolean idle,int data,long from) { CaCheck.View v=null;for(int i=0;i<=6;i++)v=c.second(0,m,can,idle,data,from+1000*i);return v; }
    private static void aggregation() throws Exception {
        UeCapability can=new UeCapability();can.combos.add("3Au 7A");can.combos.add("1A 3C");can.combos.add("20A 7A");
        check(can.partners(3).toString().equals("[1, 3, 7]")&&can.partners(20).toString().equals("[7]")&&can.partners(38).isEmpty(),"partners "+can.partners(3));
        CaCheck c=new CaCheck();RadioState.Sim m=lte(-90,14,20);
        check(ca(c,m,can,false,0,1000).code==CaCheck.ALONE,"nothing else heard");
        m.neighbours.add(near("3100/5",-120));check(ca(c,m,can,false,0,10000).code==CaCheck.WEAK,"weak");
        m.neighbours.add(near("3100/6",-95));check(ca(c,m,can,false,0,20000).code==CaCheck.NOT_GIVEN,"heard, not given");
        m.neighbours.clear();m.neighbours.add(near("6300/5",-80));check(ca(c,m,can,false,0,30000).code==CaCheck.ALONE,"B20 does not go with B3");
        check(ca(c,m,can,false,1,40000).code==CaCheck.OTHER_SIM&&ca(c,m,can,true,1,50000).code==CaCheck.REST,"other SIM, idle");
        m.band=38;m.earfcn=38000;check(ca(c,m,can,false,0,60000).code==CaCheck.PHONE,"no combination");
        check(ca(c,m,null,false,0,70000).code==CaCheck.NOT_GIVEN,"without the list the phone is not blamed");
        m=lte(-90,14,20);CaCheck.lock(0,"B3");check(ca(c,m,can,false,0,80000).code==CaCheck.LOCK,"lock");CaCheck.lock(0,"");
        m.carriers.add(second(3100,0,-95));check(ca(c,m,can,false,0,90000).code==CaCheck.OFF,"loaded and off");
        m.lteMbps[0]=.1;check(ca(c,m,can,false,0,100000).code==CaCheck.FEW_DATA,"no load");
        m.carriers.set(0,second(3100,0,-121));check(ca(c,m,can,false,0,110000).code==CaCheck.WEAK_SECOND,"second is weak");
        m.carriers.set(0,second(3100,-1,NONE));check(ca(c,m,can,false,0,120000).code==CaCheck.SET,"not told");
        m.carriers.set(0,second(3100,1,-95));CaCheck.View v=ca(c,m,can,false,0,130000);check(v.code==CaCheck.WORKS&&v.rows.get(0).value.equals("B3 + B7 3100 вкл."),"works");
        m.carriers.set(0,second(3100,0,-95));check(c.second(0,m,can,false,0,138000).code==CaCheck.WORKS&&c.second(0,m,can,false,0,143000).code==CaCheck.FEW_DATA,"the switch is not followed each second");
        m.carriers.clear();check(ca(c,m,can,false,0,150000).code==CaCheck.TAKEN,"was here");
        RadioState.Sim g=new RadioState.Sim();g.tech="2G";check(ca(c,g,can,false,0,160000).code==CaCheck.UNKNOWN,"4G only");
        java.io.StringWriter w=new java.io.StringWriter();c.flush(w,"t");check(w.toString().contains("t.ca_check")&&!w.toString().contains("301"),"journal without cells");
        for(int i=0;i<CaCheck.CODES;i++)check(CaCheck.TEXT[i]!=null,"text");
    }
    private static MoveCheck.View move(MoveCheck c,RadioState.Sim m,OtaScan.CellSi si,LteMeas meas,boolean idle,long from) { MoveCheck.View v=null;for(int i=0;i<=6;i++)v=c.second(0,m,si,meas,idle,from+1000*i);return v; }
    private static IcdNative.Event event(int id,int type,int channel,double offset,String first,String second) {
        IcdNative.Event e=new IcdNative.Event();e.id=id;e.type=type;e.rat=3;e.channel=channel;e.offset=offset;e.hysteresis=1;e.ttt=320;e.first=first;e.second=second;return e;
    }
    private static void moves() throws Exception {
        MoveCheck c=new MoveCheck();LteMeas q=new LteMeas();RadioState.Sim m=lte(-100,5,20);m.icdRadio=new IcdNative.Radio();int f=m.earfcn;
        check(move(c,m,null,q,false,1000).code==MoveCheck.BEST,"alone");
        m.neighbours.add(near(f+"/8",-98));check(move(c,m,null,q,false,10000).code==MoveCheck.BEST,"two dB are not stronger");
        m.neighbours.get(0).level=-96;check(move(c,m,null,q,false,20000).code==MoveCheck.NO_RULES,"no events yet");
        m.icdRadio.events=new IcdNative.Event[]{event(1,3,f,5,null,null),event(2,2,f,0,"-110 дБм",null)};
        MoveCheck.View v=move(c,m,null,q,false,30000);check(v.code==MoveCheck.SMALL,"4 of 6 dB "+v.code);
        q.objects.put(1,"LTE "+f+" · CIO 7 8(+3)");check(c.second(0,m,null,q,false,40000).code==MoveCheck.HOLD,"the correction of the network helps");
        check(move(c,m,null,q,false,41000).code==MoveCheck.UNSEEN,"met and no report");
        c.report(0,",\"measId\":1,\"event\":\"A3\",\"neighbourRat\":\"LTE\",\"neighbours\":\"9 -97/-12 | 8 -96/-11\"",50000);
        check(c.second(0,m,null,q,false,51000).code==MoveCheck.REPORTED&&c.second(0,m,null,q,false,61000).code!=MoveCheck.REPORTED,"told, for ten seconds");
        CaCheck.lock(0,"B3");check(c.second(0,m,null,q,false,62000).code==MoveCheck.LOCK,"lock");CaCheck.lock(0,"");
        m.icdRadio.handover=2;m.icdRadio.handoverAt=62000;check(c.second(0,m,null,q,false,63000).code==MoveCheck.FAILED,"failed");m.icdRadio.handover=0;
        m.neighbours.clear();m.neighbours.add(near("3100/5",-90));check(move(c,m,null,q,false,70000).code==MoveCheck.NOT_ASKED,"other frequency");
        m.icdRadio.events=new IcdNative.Event[]{event(1,5,3100,0,"-105 дБм","-95 дБм")};check(move(c,m,null,q,false,80000).code==MoveCheck.OWN_GOOD,"A5, own");
        m.icdRadio.events[0].first="-90 дБм";m.icdRadio.events[0].second="-85 дБм";check(move(c,m,null,q,false,90000).code==MoveCheck.WEAK_THERE,"A5, neighbour");

        OtaScan.CellSi si=new OtaScan.CellSi();check(move(c,m,si,q,true,100000).code==MoveCheck.NO_RULES,"no SIB");
        si.qRxLevMin=-128;si.config=new String[7];
        si.config[1]="{\"qHystDb\":4,\"threshServingLowDb\":20,\"cellReselectionPriority\":5,\"qRxLevMinDbm\":-128,\"tReselectionEutraS\":1,\"sIntraSearchDb\":40}";
        si.config[2]="{\"neighbours\":[{\"pci\":8,\"qOffsetCellDb\":3}],\"blackList\":\"40+8 99\"}";
        si.config[3]="[{\"earfcn\":3100,\"priority\":4,\"threshXHighDb\":10,\"threshXLowDb\":30,\"qRxLevMinDbm\":-126,\"tReselectionS\":1,\"qOffsetFreqDb\":0}]";
        check(move(c,m,si,q,true,110000).code==MoveCheck.OWN_GOOD,"lower priority while ours is above -108");
        m.rsrp=-110;check(move(c,m,si,q,true,120000).code==MoveCheck.UNSEEN,"ours is low, theirs is above -96");
        m.neighbours.get(0).level=-97;check(move(c,m,si,q,true,130000).code==MoveCheck.WEAK_THERE,"below -96");
        m.neighbours.get(0).label="500/5";check(move(c,m,si,q,true,140000).code==MoveCheck.NOT_LISTED,"not in SIB5");
        m.neighbours.get(0).label=f+"/8";m.neighbours.get(0).level=-104;check(move(c,m,si,q,true,150000).code==MoveCheck.SMALL,"6 of 7 dB");
        m.neighbours.get(0).label=f+"/47";check(move(c,m,si,q,true,160000).code==MoveCheck.BLACK,"black list");
        m.neighbours.get(0).label=f+"/48";check(move(c,m,si,q,true,170000).code==MoveCheck.UNSEEN,"after the black list");
        m.rsrp=-80;m.neighbours.get(0).level=-70;check(move(c,m,si,q,true,180000).code==MoveCheck.NOT_SEARCHED,"strong enough not to look");
        java.io.StringWriter w=new java.io.StringWriter();c.flush(w,"t");check(w.toString().contains("t.move_check")&&!w.toString().contains("/48")&&!w.toString().contains("3100"),"journal without cells");
        for(int i=0;i<MoveCheck.CODES;i++)check(MoveCheck.TEXT[i]!=null,"text");
    }
    private static void others() {
        RadioState.Sim mute=new RadioState.Sim();mute.tech="2G";mute.earfcn=77;mute.gsm=new GsmView();mute.gsm.rxlev=-90;mute.gsm.txDbm=33;mute.gsm.access.unanswered=3;
        check(code(mute)==LinkCheck.SILENCE&&LinkCheck.of(snap(mute,1000),0).why.startsWith("Доступ без ответа 3"),"the network does not answer");
        mute.gsm.access.unanswered=1;check(code(mute)==LinkCheck.POWER,"once is bad luck");
        mute.gsm.access.unanswered=0;mute.gsm.txDbm=RadioState.NONE;mute.gsm.rxlev=-80;mute.gsm.paging=23;mute.gsm.pagingMax=45;check(code(mute)==LinkCheck.NOISE,"half of the paging is lost");
        RadioState.Sim g=new RadioState.Sim();g.tech="2G";g.earfcn=77;GsmView q=g.gsm=new GsmView();q.rxlev=-90;q.ci=20;q.bcch=77;q.txDbm=33;
        LinkCheck.View v=LinkCheck.of(snap(g,1000),0);
        check(v.code==LinkCheck.POWER&&text(v).contains("33 дБм из 33"),"2G at its most "+text(v));
        q.rxlev=-70;q.txDbm=33;check(code(g)==LinkCheck.GOOD,"at its most near the station");q.ci=6;check(code(g)==LinkCheck.NOISE,"2G noise");q.ci=20;q.qSub=6;q.qFull=1;check(code(g)==LinkCheck.GOOD,"Full without a pause");q.dtx=true;check(code(g)==LinkCheck.NOISE,"Sub in a pause");
        q.qSub=0;q.rxlev=-90;q.cells=new ArrayList<>();EmGsmScan.Cell n=new EmGsmScan.Cell();n.arfcn=80;n.dbm=-75;q.cells.add(n);check(code(g)==LinkCheck.OVERLAP,"a late change of the cell");

        RadioState.Sim u=new RadioState.Sim();u.tech="3G";u.earfcn=10700;u.pci=12;UmtsView w=u.umts=new UmtsView();EmUmtsScan.Cell c=w.cell=new EmUmtsScan.Cell();
        c.uarfcn=10700;c.psc=12;c.rscp=-80;c.ecno=-5;c.dch=true;
        EmUmtsScan.Near a=new EmUmtsScan.Near();a.uarfcn=10700;a.psc=12;a.rscp=-80;a.active=true;c.cells.add(a);
        EmUmtsScan.Near b=new EmUmtsScan.Near();b.uarfcn=10700;b.psc=13;b.rscp=-79;b.active=true;c.cells.add(b);
        check(code(u)==LinkCheck.GOOD&&text(LinkCheck.of(snap(u,1000),0)).contains("2 · мягкий хэндовер"),"cells of the set help");
        b.active=false;check(code(u)==LinkCheck.OVERLAP,"outside of the set it disturbs");
        c.ecno=-16;check(code(u)==LinkCheck.NOISE,"3G noise");c.rscp=-110;check(code(u)==LinkCheck.LEVEL,"3G level");

        RadioState.Snap s=snap(lte(-85,20,20),1000);NrNative.View r=s.nrNative[0]=new NrNative.View();r.active=r.nsa=r.known=true;r.cc[0]=new NrNative.Cc();
        r.cc[0].arfcn=640000;r.cc[0].rsrp[0]=-84;r.cc[0].sinr[0]=0;r.cc[0].dl[3]=50;r.dl[1]=100000000;
        v=LinkCheck.five(s,0);check(v.code==LinkCheck.NOISE&&text(v).contains("При всей полосе соты=около 200 Мбит/с"),"5G by itself "+text(v));
        check(LinkCheck.of(s,0).code==LinkCheck.GOOD,"its anchor apart");
    }
    private static void bands() {
        LinkCheck.reset();RadioState.Snap s=null;
        for(int i=0;i<10;i++) {
            RadioState.Sim m=lte(i<5?-80:-120,20,20);
            RadioState.Carrier c=new RadioState.Carrier();c.active=true;c.index=1;c.channel=3250;c.pci=7;c.rsrp=-95;c.sinr=9;m.carriers.add(c);
            s=snap(m,1000+1000*i);LinkCheck.collect(s);LinkCheck.collect(s);
        }
        List<LinkCheck.Band> l=s.bands[0];
        check(l.size()==2&&l.get(0).name.equals("B3")&&l.get(0).seconds==10&&l.get(0).meanLevel()==-100&&l.get(0).codes[LinkCheck.LEVEL]==5&&l.get(0).dlMost==30,"the main band, once a second");
        check(l.get(1).name.equals("B7")&&l.get(1).added==10&&l.get(1).seconds==0&&l.get(1).meanLevel()==-95&&l.get(1).busy==0,"the added one");
        StringBuilder b=new StringBuilder();
        GraphPainter p=new GraphPainter() {
            public void rect(float x,float t,float r,float o,float q,int c) {}
            public void line(float a,float o,float c,float e,float w,int k) {}
            public void polyline(float[] xy,int n,float w,int c) {}
            public void polygon(float[] xy,int n,int c) {}
            public float text(String t,float x,float y,float size,boolean bold,int color,int align) {
                float n=measure(t,size,bold),left=align==CENTER?x-n/2:align==RIGHT?x-n:x;check(left>=0&&left+n<=361,"overflow "+t);b.append(t).append('|');return n; }
            public float measure(String t,float size,boolean bold) { return t.length()*size*.55f; }
        };
        ExpertLte.draw(p,s,null,0,ExpertLte.KEYS.length-2,360,1,700);
        check(b.toString().contains("Слабый уровень")&&b.toString().contains("4G B3|0:10|-100|20|30 / 30|50 %|4G B7|0:10|-95|9|—|—|"),b.toString());
        b.setLength(0);ExpertLte.draw(p,s,null,0,0,360,1,700);check(b.toString().contains("Слабый уровень · RSRP -120"),"over the chart "+b);
        LinkCheck.reset();
    }
    private static void steady() throws Exception {
        LinkCheck x=new LinkCheck(null);RadioState.Sim m=lte(-85,20,20);LinkCheck.View good=LinkCheck.of(snap(m,1),0),bad=LinkCheck.of(snap(lte(-85,0,20),1),0);
        for(int i=0;i<30;i++)x.second(0,m,i<10||i==14?good:bad,1000*i);
        java.io.StringWriter w=new java.io.StringWriter();x.flush(w,"nsg");
        check(w.toString().split("\n").length==1&&w.toString().contains("\"code\":3,\"elapsedMs\":20000"),"one event for a lasting change "+w);
    }
    private static void drive() {
        List<DriveLog.Point> l=new ArrayList<>();
        for(int i=0;i<120;i++) { RadioState.Sim m=lte(-85,i<60?20:0,20);m.link=code(m);l.add(DriveLog.of(m,0,1000L*i,55+i*1e-4,37)); }
        DriveLog.Point q=DriveLog.parse(DriveLog.line(l.get(100)));
        check(q.link==LinkCheck.NOISE&&DriveLog.text(q,DriveLog.LIMIT_BY).equals("Помехи")&&DriveLog.describe(q).contains("Что мешает: помехи"),"in the file");
        String old=DriveLog.line(l.get(100));for(int i=0;i<7;i++)old=old.substring(0,old.lastIndexOf(','));check(DriveLog.parse(old).link==LinkCheck.UNKNOWN,"an older track");
        DriveStats s=new DriveStats(l,new ArrayList<>(),new ArrayList<>(),null);
        List<Object[]> r=s.bandRows();
        check(r.size()==2&&r.get(1)[2].equals("B3")&&r.get(1)[13].equals("Помехи 50 %"),"bands of the drive "+Arrays.toString(r.get(r.size()-1)));
        String n="";for(DriveStats.Note x:s.notes)n+=x.text+"\n";
        check(n.contains("мешали: помехи — 50 %"),n);
    }
    /** The second carrier and 5G of NSA in the track and in the report. */
    private static void legs() throws Exception {
        List<DriveLog.Point> l=new ArrayList<>();
        for(int i=0;i<200;i++) {
            RadioState.Sim m=lte(-85,20,20);m.dlMbps=100;m.lteMbps[0]=40;
            RadioState.Snap s=snap(m,1000+1000*i);
            if(i<150) {
                RadioState.Carrier c=new RadioState.Carrier();c.active=true;c.index=1;c.channel=3250;c.pci=7;c.rsrp=-95;c.sinr=9;m.carriers.add(c);
                m.icd=new IcdNative.Cc[]{null,new IcdNative.Cc()};m.icd[1].pci=7;m.icd[1].dlRateAt=s.nowMs;m.icd[1].dlRate=15000000;
            }
            if(i<100) {
                NrNative.View r=s.nrNative[0]=new NrNative.View();r.active=r.nsa=r.known=true;r.cc[0]=new NrNative.Cc();r.cc[0].arfcn=640000;r.cc[0].pci=11;r.cc[0].rsrp[0]=i<50?-90:-120;r.cc[0].sinr[0]=15;r.dl[1]=60000000;
                s.nr[0]=RadioState.NrCell.of(r,null);s.nr[0].band=78;s.linkFive[0]=LinkCheck.five(s,0);
            }
            DriveLog.Point p=DriveLog.of(m,0,1000L*i,55+i*1e-4,37);p.legs=DriveLog.legs(s,0);
            DriveLog.Point q=DriveLog.parse(DriveLog.line(p));check(DriveLog.line(q).equals(DriveLog.line(p))&&q.legs.size()==(i<100?2:i<150?1:0),"kept in the file "+DriveLog.line(p));l.add(q);
        }
        check(DriveLog.line(l.get(0)).endsWith(",LTE:B7:3250:7:-95.0:9.0:15.0::;NR:n78:640000:11:-90.0:15.0:60.0::0,,,,,"),DriveLog.line(l.get(0)));
        check(DriveLog.value(l.get(0),DriveLog.FIVE_LEVEL)==-90&&DriveLog.value(l.get(0),DriveLog.SECOND_LEVEL)==-95&&Double.isNaN(DriveLog.value(l.get(120),DriveLog.FIVE_LEVEL)),"for the map");
        DriveExport e=new DriveExport(l,new ArrayList<>(),new ArrayList<>(),new SiteBase());
        String b="";for(Object[] r:e.stats.bandRows())b+=Arrays.toString(r)+"\n";
        check(b.contains("[1, 4G, B3, 200, 100.0,")&&b.contains("[1, 4G, B7, 150, 75.0,")&&b.contains(", вторая несущая]")&&b.contains("[1, 5G, n78, 100, 50.0,")&&b.contains(", Слабый уровень 50 %, 5G NSA]"),b);
        // 100 of the SIM: 60 by 5G and 15 by the second carrier leave 25, later 85 and all of it.
        check(e.stats.sims[0].byBand.get("LTEB3").dl.part(0)==25&&e.stats.sims[0].byBand.get("LTEB3").dl.most()==100,"the rate of the main carrier alone");
        check(e.stats.addedRows().size()==3&&e.stats.addedRows().get(1)[5].equals(7),"cells of the carriers");
        String n="";for(DriveStats.Note x:e.stats.notes)n+=x.text+"\n";check(n.contains("вторая несущая 4G работала 75 % времени, сота 5G добавлена 50 % времени; средняя DL при передаче: 4G B7 — 15.0 Мбит/с, 5G n78 — 60.0 Мбит/с"),n);
        check(e.report.text().contains("Вторая несущая и 5G · соты")&&e.report.text().contains("5G n78 NSA"),e.report.text());
        java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream();e.report.xlsx(o);int sheets=0;
        try(java.util.zip.ZipInputStream z=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(o.toByteArray()))) { for(java.util.zip.ZipEntry q;(q=z.getNextEntry())!=null;)if(q.getName().contains("worksheets/sheet"))sheets++; }
        check(sheets==6,"sheets "+sheets);
    }
    public static void main(String[] args) throws Exception { lte();aggregation();moves();others();bands();steady();drive();legs();System.out.println("LinkCheckTest OK"); }
}
