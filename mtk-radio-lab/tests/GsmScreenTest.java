package dev.hardscan.radio;

import java.io.StringWriter;

/** 2G pages: engineering frames, switching of the screen, drawing. All numbers and names are invented. */
public final class GsmScreenTest {
    private static void check(boolean good,String why) { if(!good)throw new AssertionError(why); }
    private static void put(byte[] f,int o,int v,int n) { for(int i=0;i<n;i++)f[o+i]=(byte)(v>>8*i); }
    private static byte[] frame(int id,int module,int em,int size) {
        byte[] f=new byte[size];
        f[0]=0x13;put(f,1,size,2);put(f,6,em,2);put(f,8,module,2);put(f,16,101,4);put(f,20,id,4);put(f,24,size-52,4);put(f,56,em,4);
        return f;
    }
    private static void feed(EmGsmScan s,byte[] f,long now) { for(int c:new int[]{0x13,f[1],f[2],0,0x13})s.accept(c&255,now);for(byte b:f)s.accept(b&255,now); } // False heads right before the true one.
    private static byte[] measured(int module,int state) {
        byte[] f=frame(16479,module,6,944);
        f[60]=(byte)state;put(f,62,77,2);f[64]=21;f[65]=1;
        put(f,68,-245,2);put(f,72,-250,2);put(f,764,-290,2);put(f,78,-1,2);put(f,80,-1,2);
        f[84]=3;
        int[] arfcn={77,81,90},dbm={-250,-280,-330},bsic={21,33,255};
        for(int i=0;i<3;i++) { put(f,86+2*i,arfcn[i],2);put(f,150+2*i,dbm[i],2);f[278+i]=(byte)bsic[i];put(f,568+2*i,120-4*i,2);put(f,632+2*i,136-4*i,2); }
        f[761]=2;put(f,762,10,2);put(f,770,23,2);f[767]=0;f[768]=5;
        return f;
    }

    private static byte[] l1(int msg,int size) { byte[] r=new byte[32+size];put(r,8,0x19,2);put(r,10,0x111,2);put(r,14,msg,2);return r; }
    /** The BA list goes on in a call; without measurement reports in the trace the L1 report has to keep the call open. */
    private static void longCall() {
        GsmIdleScan g=new L1CellScan().gsmIdle;
        g.dedicated=true;g.mrCount=1;
        byte[] ba=l1(0x1520,136),own=l1(0x1524,32);ba[32+5]=1;put(ba,32+8,77,2);put(ba,32+72,-300,2);own[32+21]=1;own[32+24]=20;
        for(int i=0;i<8;i++) { g.record(ba,ba.length,1000+500*i);g.record(own,own.length,1100+500*i); }
        check(g.inCall(),"the dedicated channel is alive without measurement reports");
        for(int i=0;i<4;i++)g.record(ba,ba.length,6000+500*i);
        check(!g.inCall(),"a release missing from the log");
    }
    private static void domains() {
        check("2G".equals(RadioState.otherNetwork(true,1,4096))&&"2G".equals(RadioState.otherNetwork(false,0,2))&&"3G".equals(RadioState.otherNetwork(false,-1,96))
            &&RadioState.otherNetwork(false,1,4096)==null&&RadioState.otherNetwork(false,-1,-1)==null,"IP traffic alone is not LTE");
        check(MipcScan.gsm(1)&&MipcScan.gsm(2)&&!MipcScan.gsm(4)&&MipcScan.umts(4)&&MipcScan.umts(96)&&!MipcScan.umts(4096)&&!MipcScan.umts(-1),"4 is UMTS");
        MipcScan.CallState c=new MipcScan.CallState();c.mode=0;
        check("CS".equals(MipcScan.domain(c)),"network unknown");
        c.net=3;check("CS 3G".equals(MipcScan.domain(c)),"a call made in 3G is no fallback");
        c.net=2;c.lte=true;check("CSFB → 2G".equals(MipcScan.domain(c)),"from LTE to 2G");
        c.net=3;check("CSFB → 3G".equals(MipcScan.domain(c)),"from LTE to 3G");
        c.mode=20;check("VoLTE".equals(MipcScan.domain(c)),"VoLTE");
    }

    private static void link(EmGsmScan s,int max,int current,long now) { byte[] f=frame(16478,273,1,72);put(f,60,max,2);put(f,62,current,2);feed(s,f,now); }
    /** The steps of the counter tell how many blocks were not read. */
    private static void lost() {
        EmGsmScan s=new EmGsmScan();
        link(s,45,45,1000);for(int[] x:new int[][]{{41,20000},{42,20500},{34,21500}})link(s,45,x[0],x[1]);
        int[] n=s.loss[0].of(-1,470.77,48077);
        check(!s.loss[0].dedicated&&n[0]==3&&n[1]==100,"paging "+n[0]+" of "+n[1]);
        check(s.loss[0].of(47000,470.77,48077)==null,"too soon on this cell");
        for(int m=4;m<=64;m+=4)check(EmGsmScan.pagingPeriod(m)==0,"limit of a channel "+m);
        check(EmGsmScan.pagingPeriod(45)==2&&EmGsmScan.pagingPeriod(23)==4&&EmGsmScan.pagingPeriod(10)==9,"period by the counter");
        n=s.loss[0].of(-1,470.77,81000);check(n[0]==2&&n[1]==127,"a minute "+n[0]+" of "+n[1]);
        byte[] f=frame(16557,373+1,1,180);f[60]=1;put(f,82,-98,2);put(f,84,-91,2);put(f,68,320,4);put(f,114,33,2);put(f,130,29,2);put(f,148,4,4);feed(s,f,85000);
        check(s.path[0].snr==5&&s.path[0].txDbm==29&&s.path[0].cut==4,"path of a transfer");
        put(f,68,11904,4);put(f,130,43,2);feed(s,f,85600);check(s.path[0].snr==40&&s.path[0].txDbm==RadioState.NONE,"clean signal, no power");
        link(s,16,16,90000);for(int i=1;i<=7;i++)link(s,16,16-i,90000+480*i);
        n=s.loss[0].of(-1,480,93360);check(s.loss[0].dedicated&&n[0]==7&&n[1]==7,"SACCH "+n[0]+" of "+n[1]);
        check(s.loss[0].emptied<0,"not at zero");link(s,16,0,94000);
        GsmWatch w=new GsmWatch();LteEvents e=new LteEvents();w.emptied(e,0,s.loss[0],94500);w.emptied(e,0,s.loss[0],95000);
        check(e.of(0).size()==1&&e.of(0).get(0).name.equals("GSM_Radio_Link_Timeout")&&FaultLog.kind("GSM_Radio_Link_Timeout","")==FaultLog.DROP,"once");
        link(s,45,4,95500);link(s,45,0,96000);w.serving(700,9,-90,96000);w.emptied(e,0,s.loss[0],96100);
        check(e.of(0).get(0).name.equals("GSM_Downlink_Signalling_Failure")&&FaultLog.kind("GSM_Downlink_Signalling_Failure","")==FaultLog.DROP,"the cell is given up");
    }

    private static void frames() throws Exception {
        EmGsmScan s=new EmGsmScan();
        for(int c:new int[]{0x13,0x13,0x05,0xb0,0x03})s.accept(c,1); // Noise before a frame.
        s.breakFrame();
        feed(s,measured(274,6),5000);
        EmGsmScan.Meas m=s.meas[1];
        check(s.meas[0]==null&&m!=null&&m.dedicated()&&m.arfcn==77&&m.bsic==21,"SIM by the source module");
        check(m.sub==-61.25&&m.full==-72.5&&m.bcch==-62.5&&m.qSub==0&&m.qFull==5,"levels in quarter dBm");
        check(m.ta==2&&m.txDbm==23&&m.txLevel==10&&m.cells.size()==3&&m.cells.get(2).bsic==-1,"power, advance, cells");
        check(m.c1==RadioState.NONE&&m.cells.get(1).c1==RadioState.NONE,"no C1 in a call");
        check(m.dtx==null&&m.cells.get(1).ci==-1&&m.cells.get(1).shift==-1,"nothing claimed without the marks");
        byte[] x=measured(274,6);
        x[247]=7;put(x,316,4,4);put(x,444,9998,4);put(x,846,1234,2);x[772]=1;x[780]=1;
        x[248]=7;put(x,320,9,4);put(x,848,77,2);
        feed(s,x,5001);m=s.meas[1];
        check(m.dtx&&m.cells.get(1).ci==1234&&"+5 к., −0.3 бит".equals(EmGsmScan.shift(m.cells.get(1).shift)),"neighbour "+EmGsmScan.shift(m.cells.get(1).shift));
        check(m.cells.get(2).ci==-1&&m.cells.get(2).shift==-1,"no identity without the BSIC");
        check("+0 к., −1.0 бит".equals(EmGsmScan.shift(EmGsmScan.HYPERFRAME*10000L-8))
            &&"−5 к., +0.0 бит".equals(EmGsmScan.shift(EmGsmScan.HYPERFRAME*10000L-50000)),"a neighbour ahead of the serving cell");
        feed(s,measured(273,3),5000);
        check(s.meas[0].c2==RadioState.NONE&&s.meas[0].cells.get(1).c1==29&&s.meas[0].cells.get(1).c2==33&&s.meas[0].cells.get(2).c1==RadioState.NONE,"C1 and C2 while idle");
        byte[] b=measured(273,6);put(b,68,-1000,2);feed(s,b,5100);
        check(Double.isNaN(s.meas[0].sub)&&Double.isNaN(s.meas[0].full),"-250 is not a level");
        feed(s,frame(16479,274,6,944),6000);
        check(s.meas[1]==null,"zero frame: the SIM left GSM");

        b=frame(16558,374,951,84);b[60]=1;put(b,62,81,2);put(b,66,-57,2);put(b,68,-72,2);put(b,72,1466,4);put(b,76,102,4);
        feed(s,b,7000);
        check(s.burst[0].arfcn==81&&s.burst[0].rx[1]==-72&&Math.round(s.burst[0].ci[0]*10)==229&&Math.round(s.burst[0].ci[1]*10)==16,"burst levels and C/I");
        b[20]++;feed(s,b,8000);check(s.burst[0].at==7000,"another message of the same size");
        b[20]--;b[56]++;feed(s,b,8000);check(s.burst[0].at==7000,"em_info has to agree");
        b=frame(16478,273,5,72);put(b,60,16,2);put(b,62,12,2);feed(s,b,7000);
        check(s.link[0].current==12&&s.link[0].max==16,"radio link counter");
        b=frame(16473,273,0,68);b[60]=6;b[61]=5;b[62]=5;b[64]=1;feed(s,b,7000);
        check(s.select[0].crh==6&&s.select[0].accessMin==5&&s.select[0].neci,"cell selection");
        b=frame(16515,354,56,120);b[60]=30;b[62]=36;b[102]=3;feed(s,b,7000);
        check(s.mobility[0]==null&&EmGsmScan.timer(s.mobility[1],0).equals("30 s")&&EmGsmScan.timer(s.mobility[1],1).equals("36 min")&&EmGsmScan.timer(null,0).equals("-"),"packet mobility timers");
        b=frame(16517,353,360,72);b[60]=9;b[62]=4;b[64]=5;feed(s,b,7000);
        b=frame(16518,354,361,72);b[60]=2;b[62]=4;feed(s,b,7000);
        check(java.util.Arrays.equals(s.located[0],new int[]{9,4,5})&&s.routed[1]==null,"registrations; more good than all is no counter");
        b=frame(16847,1147,630,64);b[60]=0x21;b[61]=0x22;feed(s,b,7000);
        check("AMR-WB/8.85 kbps".equals(EmGsmScan.codec(s.speech.ul))&&"AMR-WB/12.65 kbps".equals(EmGsmScan.codec(s.speech.dl)),"codec");
        check(ExpertLte.NA.equals(EmGsmScan.codec(2))&&"AMR/5.90 kbps".equals(EmGsmScan.codec(8)),"an unproven code has no name");
        check("AMR/12.20 kbps".equals(EmGsmScan.codec(3))&&"AMR/7.40 kbps".equals(EmGsmScan.codec(6))&&"AMR/4.75 kbps".equals(EmGsmScan.codec(10)),"AMR from the fastest mode down");
        b=frame(16546,307,58,504);b[60]=1;b[70]=0x21;b[71]=10;b[72]=1;b[73]=2;b[74]=3;
        String apn="\u0004test\u0003lab";for(int i=0;i<apn.length();i++)b[94+i]=(byte)apn.charAt(i);
        b[396]=4;b[397]=3;b[398]=9;b[399]=2;b[400]=31;b[401]=3;b[402]=2;b[409]=16;
        feed(s,b,7000);
        check("test.lab".equals(s.pdp[0].apn)&&"10.1.2.3".equals(s.pdp[0].ip),"PDP context");
        StringWriter w=new StringWriter();s.flush(w,"mtk.live");
        String j=w.toString();
        check(j.contains("mtk.live.gsm_em_meas")&&j.contains("gsm_em_bursts")&&!j.contains("10.1.2.3")&&!j.contains("test.lab"),"no address in the journal");
        for(String l:j.trim().split("\n"))new org.json.JSONObject(l);
        b[60]=0;feed(s,b,8000);check(s.pdp[0]==null,"closed context");
    }

    private static RadioState.Snap snap(String a,boolean callA,String b,boolean callB) {
        RadioState.Snap s=new RadioState.Snap();
        String[] t={a,b};boolean[] c={callA,callB};
        for(int i=0;i<2;i++) { s.sims[i].tech=t[i];if("2G".equals(t[i])) { s.sims[i].gsm=new GsmView();s.sims[i].gsm.call=c[i]; } }
        return s;
    }
    private static void switching() {
        GsmSwitch w=new GsmSwitch();w.slot=1;
        check(!w.update(snap("LTE",false,"LTE",false))&&w.set==GsmSwitch.LTE,"LTE stays");
        check(w.update(snap("2G",true,"LTE",false))&&w.set==GsmSwitch.GSM&&w.slot==0,"the SIM of the 2G call comes to the screen");
        check(!w.update(snap("2G",true,null,false)),"nothing more during the call");
        check(!w.update(snap(null,false,null,false))&&w.set==GsmSwitch.GSM,"a pause in the data changes nothing");
        check(!w.update(snap("2G",false,"LTE",false))&&w.set==GsmSwitch.GSM,"the call is over, still in 2G");
        check(w.update(snap("LTE",false,"LTE",false))&&w.set==GsmSwitch.LTE&&w.slot==1,"back to LTE and to the SIM before");
        w.update(snap("2G",true,"LTE",false));
        w.choose(1);check(w.set==GsmSwitch.LTE&&w.slot==1,"SIM picked by hand");
        check(!w.update(snap("2G",true,"LTE",false))&&w.slot==1,"and kept during the call");
        w.update(snap("LTE",false,"LTE",false));check(w.slot==1,"no second return");
        check(!w.update(snap("2G",false,"LTE",false))&&w.slot==1,"idle 2G of the other SIM does not take the screen");
        check(w.update(snap("LTE",false,"2G",false))&&w.set==GsmSwitch.GSM,"the shown SIM moves to 2G without a call");
        w.pages(GsmSwitch.LTE);check(!w.update(snap("LTE",false,"2G",false))&&w.set==GsmSwitch.GSM&&!w.offers(GsmSwitch.LTE)&&!w.offers(GsmSwitch.UMTS),"no LTE pages in 2G");
        w.update(snap("LTE",false,"LTE",false));
        check(w.update(snap("LTE",false,"2G",false))&&w.set==GsmSwitch.GSM,"next time by itself again");
        w.pages(GsmSwitch.GSM);check(w.update(snap("LTE",false,"LTE",false))&&w.set==GsmSwitch.LTE,"leaves 2G");
    }

    private static final class Paint implements GraphPainter {
        final java.util.Map<String,String> seen=new java.util.HashMap<>();
        final StringBuilder all=new StringBuilder();
        public void rect(float l,float t,float r,float b,float radius,int color) { check(l>=-1&&r<=321,"bar "+l+" "+r); }
        public void line(float x,float y,float x1,float y1,float width,int color) {}
        public void polyline(float[] xy,int n,float w,int c) {}
        public void polygon(float[] xy,int n,int c) {}
        public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
        public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
            float width=measure(s,size,bold),left=align==CENTER?x-width/2:align==RIGHT?x-width:x;
            check(left>=0&&left+width<=321,"overflow: "+s);
            all.append(s).append('|');
            return width;
        }
        public void observation(String key,String value,float y) { check(UiScreenTrace.accepts(key,value),key+" = "+value);seen.put(key,value); }
    }
    private static Paint paint(RadioState.Snap s,int page) { Paint p=new Paint();ExpertGsm.draw(p,s,0,page,320,1,700);return p; }

    private static void pages() throws Exception {
        for(int page=0;page<ExpertGsm.TITLES.length;page++) {
            paint(null,page);paint(snap("LTE",false,"LTE",false),page);
            RadioState.Snap android=snap("2G",false,"LTE",false);android.sims[0].gsm=null;android.sims[0].rxlev=-80;android.sims[0].earfcn=600;
            check(paint(android,page).all.toString().contains("-80 dBm|"),"Android level "+page);
        }
        RadioState.Snap s=snap("2G",true,"LTE",false);s.nowMs=9000;
        GsmView g=s.sims[0].gsm;
        EmGsmScan e=new EmGsmScan();feed(e,measured(273,6),8900);
        EmGsmScan.Meas m=e.meas[0];
        g.arfcn=81;g.bcch=77;g.bsic=21;g.mcc=1;g.mnc=2;g.lac=3;g.cid=4;g.rxlev=-57;g.ci=22.9;g.full=m.full;g.sub=m.sub;g.qFull=5;g.qSub=0;g.ta=2;g.txDbm=17;g.rlt=12;g.rltMax=16;g.lost=new int[]{4,50};g.cells=m.cells;
        g.burst=new EmGsmScan.Burst();g.burst.arfcn=81;g.burst.rx[0]=-57;g.burst.rx[1]=-72;g.burst.ci[0]=22.9;g.burst.ci[1]=1.6;
        g.access.cause="исходящий голосовой вызов, TCH/H достаточно";g.access.cipher="A5/3 · запрошен IMEISV";
        g.signals=java.util.Arrays.asList(new LteSignal("Measurement Report","12:00:00.000",true,0x1f4,-1,-1,null,new byte[]{6,21}),
            new LteSignal("Setup","12:00:00.000",true,LteSignal.CALL,-1,-1,"Setup · речь AMR",new byte[0]));
        for(int i=0;i<5;i++) { RadioState.Point p=new RadioState.Point();p.ms=4000+1000*i;p.expert(s.sims[0],p.ms);s.history[0].add(p);check(p.gsm[1]==22.9&&p.gsm[3]==17,"chart point"); }
        for(int page=0;page<ExpertGsm.TITLES.length;page++) {
            Paint p=paint(s,page);
            check("-57 dBm".equals(p.seen.get("rxlev"))&&"22.9 dB".equals(p.seen.get("ci")),"header "+page);
        }
        Paint p=paint(s,4);
        check(p.all.toString().contains("77|25|-62|-|-|")&&"5".equals(p.seen.get("rxqual_full"))&&"1.6".equals(p.seen.get("rx1_ci"))&&"17 dBm".equals(p.seen.get("tx_dbm")),"cell table "+p.all);check(p.all.toString().contains("SACCH Lost|4 из 50 · 8 %|"),"lost blocks");
        check(paint(s,3).all.toString().contains("Originating Speech call|"),"cause");
        check(paint(s,6).all.toString().contains("Ciphering|A5/3|"),"cipher");
        check(paint(s,7).all.toString().contains("CC|")&&g.signals.get(0).details(null).contains("06 15"),"signalling");
        check("DCS".equals(ExpertGsm.band(600))&&"GSM".equals(ExpertGsm.band(1000))&&ExpertLte.NA.equals(ExpertGsm.band(300))&&"77".equals(ExpertGsm.bsic(63)),"band and BSIC");
        org.json.JSONObject row=new org.json.JSONObject().put("source","mtk.live.ui_state").put("elapsedMs",1).put("screen",new org.json.JSONObject().put("sim",1).put("pane","gsm_cells").put("source","modem"));
        check(UiScreenTrace.export(row)!=null,"pane in the journal");
    }

    /** Writes the bits of an invented control block. */
    private static final class Out {
        final StringBuilder b=new StringBuilder();
        Out(int type) { bits(1,2);bits(0,6);bits(type,6); }
        Out bits(int v,int n) { for(int i=n-1;i>=0;i--)b.append(v>>>i&1);return this; }
        Out raw(String s) { b.append(s.replace(" ",""));return this; }
        String block(GsmAccess a,boolean up,long now) {
            byte[] r=new byte[Math.max(23,(b.length()+7)/8)];
            for(int i=0;i<b.length();i++)if(b.charAt(i)=='1')r[i/8]|=128>>i%8;
            return a.rlcMac(0,r,0,r.length,up,now);
        }
    }
    /** Packet Uplink Ack/Nack of a flow: bitmap after SSN with its length. */
    private static Out ack(int tfi,int mcs,int ssn,String map) {
        return new Out(9).bits(0,2).bits(0,2).bits(tfi,5).raw("1 00").bits(mcs-1,4).raw("1 000 0 0 0 0 0 0 1").bits(15+map.length(),8).raw("0 1 1").bits(ssn,11).raw("0"+map);
    }
    private static Out downAck(int tfi,int ssn,String map) {
        return new Out(8).bits(tfi,5).raw("0 1 1").bits(28,5).bits(3,3).raw("0").bits(40,6).raw("0 0 0 0 0 1").bits(15+map.length(),8).raw("0 1 1").bits(ssn,11).raw("0"+map);
    }
    /** Timeslot Reconfigure for a downlink flow: new TFIs, windows, slots 1–3 down and 2–3 up. */
    private static Out reconfigure(int to,int dl,int ul) {
        return new Out(7).bits(0,2).raw("0 1").bits(to,5).raw("1 00 0").bits(7,4).raw("0 1").bits(10,5).raw("1").bits(6,5).raw("00 1").bits(4,6).raw("0 0 0 00 1").bits(dl,5).raw("1").bits(ul,5)
            .raw("01110000 0 0 0 0 0 0 0 0 0 0 1 101 1 010 0 0 0 0");
    }
    private static void flows() {
        GsmAccess a=new GsmAccess();
        check(",\"own\":false".equals(ack(9,5,10,"").block(a,false,1000)),"uplink flow of another phone");
        check(a.shown(0,1000).tfi[1]==-1&&a.shown(0,1000).ulCoding==null,"nothing without proof");
        check(reconfigure(3,12,9).block(a,false,1000).contains("false"),"not addressed to a known flow yet");
        check(downAck(12,20,"").block(a,true,1100).contains("\"dlTfi\":12"),"own acknowledgement");
        GsmAccess.Shown v=a.shown(0,1100);
        check(v.tfi[0]==12&&v.tfi[1]==9&&v.window[0]==384&&v.window[1]==256&&"1, 2, 3".equals(v.slots[0])&&"2, 3".equals(v.slots[1])&&v.ta==4,"the assignment behind the acknowledged TFI");
        check(v.gmskBep==28&&v.gmskCv==3,"quality");
        ack(9,9,30,"").block(a,false,1200);
        ack(9,9,45,"1101").block(a,false,1300);              // 30…43 good, 44 and 47 missing, up to 48
        check(ack(8,5,45,"").block(a,false,1300).contains("false"),"another uplink flow stays out");
        v=a.shown(0,1400);
        check("MCS-9".equals(v.ulCoding)&&Math.abs(v.errors[1]-200/19.0)<.01&&Math.abs(v.rlcUlKbps-19*74*8/2000.0)<.01,"errors and rate "+v.errors[1]+" "+v.rlcUlKbps);
        ack(9,9,49,"").block(a,false,1500);
        check(Math.abs(a.shown(0,1500).errors[1]-200/19.0)<.01,"a repaired block is not counted again");
        downAck(12,30,"").block(a,true,1600);
        check(a.shown(0,1600).errors[0]==0,"downlink errors");
        reconfigure(12,5,6).block(a,false,1700);
        v=a.shown(0,1700);
        check(v.tfi[0]==5&&v.tfi[1]==6&&"MCS-8".equals(v.ulCoding),"moved by its own flow");
        a.frame(0,true,0x12345678,250,1700);a.frame(0,false,0x12345678,500,1800);
        v=a.shown(0,1900);
        check(v.llcKbps[1]==1&&v.llcKbps[0]==2,"LLC");
        check(a.shown(0,5000).llcKbps[0]==0&&a.shown(0,30000).tfi[0]==-1&&Double.isNaN(a.shown(0,30000).llcKbps[0]),"old values leave the page");
        check(new Out(8).raw("00 0 1").bits(5,5).raw("0 1 0000").block(a,false,1900).contains("true")&&a.shown(0,1900).tfi[0]==-1&&a.shown(0,1900).tfi[1]==6,"release of the downlink");
        for(int n=2;n<20;n++)a.rlcMac(0,new byte[]{0x40,0x24,0,0,1,2,3,4,5,6,7,8,9,1,2,3,4,5,6,7},0,n,false,2000); // Short blocks never throw.
        downlinkBlocks();
        RadioState.Snap s=snap("2G",false,"LTE",false);s.nowMs=9000;s.sims[0].gsm.access=v;
        Paint p=paint(s,2);
        check(p.all.toString().contains("EDGE Wnd|384|256|")&&p.all.toString().contains("TS Used|1, 2, 3|2, 3|")&&"5".equals(p.seen.get("gprs_tfi_dl"))&&"2.0 Kbps".equals(p.seen.get("gprs_llc_dl")),"data page "+p.all);
        check("RMAC".equals(new LteSignal("x","",true,0xc9,-1,-1,"",new byte[1]).layer()),"tag");
    }

    /** SI3 of the signalling trace has no ARFCN: found by the identity of the cell. */
    private static void broadcast() {
        GsmIdleScan i=new GsmIdleScan(new RadioEvents());
        byte[] r=new byte[20];
        r[0]=0;r[1]=9;r[2]=0;r[3]=(byte)0xf1;r[4]=0x20;r[5]=0;r[6]=7; // CI 9, 001-02, LAC 7
        r[7]=(byte)0xd0;r[8]=1;r[9]=40;r[10]=3;r[11]=0x65;r[12]=0x45;r[13]=0x78;r[16]=0x2b;
        i.si3(0,r,0,20,1000);
        GsmIdleScan.Cell c=i.servingCell(0,9,7);
        check(c!=null&&i.servingCell(0,9,8)==null&&i.servingCell(1,9,7)==null,"by CI and LAC");
        check(c.crh==3&&c.accessMin==5&&c.neci&&c.t3212==40&&c.bsAgBlksRes==2&&c.bsPaMfrms==3&&c.rlt==16&&c.maxRetrans==2&&c.txInteger==32&&!c.barred&&!c.reNotAllowed&&c.cro==0,"SI3 fields");
    }

    private static byte[] ilm(int src,int dst,int msg,int size) {
        byte[] r=new byte[size];
        r[0]=0x15;put(r,8,src);put(r,10,dst);put(r,14,msg);return r;
    }
    private static void put(byte[] r,int o,int v) { r[o]=(byte)v;r[o+1]=(byte)(v>>8); }
    private static void blocks(GsmIdleScan g,int count,long now,int... sizes) {
        byte[] r=ilm(0x113,0x11c,0x182e,46);put(r,34,14);put(r,38,count);put(r,40,17);g.record(r,46,now);
        for(int v:sizes)for(int copy=0x1a;copy<=0x1d;copy++) { byte[] b=ilm(copy,0x11c0,0x11c,16+v);b[5]=2;g.block(b,b.length,now); }
    }
    private static void frame(GsmIdleScan g,int n,int first,long now) {
        byte[] r=ilm(0x11c,0x122,0x1a39,160);put(r,34,8);put(r,40,100);r[60]=0x43;
        int c=0xc000|n<<2|(first==0x2b?1:3);r[61]=(byte)(c>>8);r[62]=(byte)c;r[63]=(byte)first;g.record(r,160,now);
    }
    private static void downlinkBlocks() {
        GsmAccess a=new GsmAccess();GsmIdleScan g=new GsmIdleScan(new RadioEvents());g.llc=a;
        GsmAccess.Shown v=a.shown(0,1000);
        check(v.dlCoding==null&&Double.isNaN(v.rlcDlKbps)&&Double.isNaN(v.llcLost),"nothing received yet");
        blocks(g,10,1000,74,74);blocks(g,4,1200,56,68);
        v=a.shown(0,1300);
        check(Math.abs(v.rlcDlKbps-(740+248)*8/2000.0)<.01&&"MCS-8".equals(v.dlCoding),"blocks by their size "+v.rlcDlKbps+" "+v.dlCoding);
        blocks(g,2,1400,74);check("MCS-6-9".equals(a.shown(0,1400).dlCoding),"one size, two schemes");
        blocks(g,2,1500,60);check(a.shown(0,1500).dlCoding==null,"a size of no EGPRS scheme");
        frame(g,510,0x11,1500);frame(g,511,0x12,1510);frame(g,0,0x2b,1520);frame(g,0,0x13,1530);frame(g,3,0x14,1540);frame(g,200,0x15,1550);
        check(Math.abs(a.shown(0,1600).llcLost-40)<.01,"two of five numbers, dummies and restarts aside "+a.shown(0,1600).llcLost);
        check(Double.isNaN(a.shown(0,20000).rlcDlKbps)&&a.shown(0,20000).dlCoding==null&&Double.isNaN(a.shown(0,20000).llcLost),"old values go");
        byte[] two=ilm(0x114,0x11d,0x182e,46);put(two,34,14);put(two,38,5);put(two,40,17);g.record(two,46,1600);
        byte[] b=ilm(0x1c,0x11c0,0x11c,16+68);b[5]=2;g.block(b,b.length,1600);
        check("MCS-8".equals(a.shown(1,1700).dlCoding)&&Math.abs(a.shown(1,1700).rlcDlKbps-340*8/2000.0)<.01,"the blocks of SIM2 bear the address of SIM1");
        a.tick=1000;a.channelRequest(1,"test",2000);a.tick=1000+3125;a.immediateAssignment(1,"SDCCH",2000,"");
        check(a.shown(1,2100).delayMs==200,"delay by the modem clock "+a.shown(1,2100).delayMs);
        RadioState.Snap s=snap("2G",false,"LTE",false);s.nowMs=9000;s.sims[0].gsm.access=v;
        String page=paint(s,2).all.toString();
        check(page.contains("CS Used|MCS-8|")&&page.contains("RLC Thpt|4.0 Kbps|"),"downlink column "+page);
    }
    private static void silence() {
        GsmAccess a=new GsmAccess();
        for(int i=0;i<3;i++)for(int k=0;k<3;k++)a.channelRequest(0,"обновление местоположения",10000+6000*i+500*k);
        check(a.shown(0,23500).unanswered==2&&a.shown(0,29000).unanswered==3&&a.shown(0,29000).requests==3&&a.shown(0,60000).unanswered==0,"no answers "+a.shown(0,29000).unanswered);
        a.immediateAssignment(0,"SDCCH",29100,"");check(a.shown(0,29200).unanswered==0,"answered");
        a.channelRequest(0,"x",40000);a.cipher(0,"A5/3");a.channelRequest(0,"x",47000);check(a.shown(0,54000).unanswered==1,"a dedicated channel is an answer");
        GsmWatch w=new GsmWatch();LteEvents e=new LteEvents();
        w.serving(70,15,-83,1000);w.identity(70,15,101,5);w.serving(71,8,-87,7000);w.identity(70,43,9,9);w.serving(70,43,Double.NaN,13000);w.identity(70,43,102,6);
        for(int i=0;i<3;i++)w.events(e,0,3,70,13000+i);
        java.util.List<GsmWatch.Cell> l=w.pair(14000);
        check(w.moves(14000)==2&&l.size()==2&&"BSIC 17 · CID 101 · LAC 5".equals(GsmWatch.text(l.get(0)))&&"BSIC 53 · CID 102 · LAC 6".equals(GsmWatch.text(l.get(1))),"two cells of a channel "+l.size());
        check(e.of(0).size()==2&&e.of(0).get(1).detail.equals("ARFCN 70: BSIC 17 / BSIC 53"),"told once");
        check(w.pair(62000).isEmpty()&&w.moves(80000)==0,"a minute later");
        check(FaultLog.kind("GSM_Random_Access_Failure","")==FaultLog.REJECT&&FaultLog.kind("GSM_Two_Cells_One_ARFCN","")<0,"a fault");
    }
    public static void main(String[] args) throws Exception { silence();lost();frames();switching();pages();broadcast();flows();System.out.println("OK"); }
}
