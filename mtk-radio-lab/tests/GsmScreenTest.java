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
    private static void feed(EmGsmScan s,byte[] f,long now) { for(byte b:f)s.accept(b&255,now); }
    private static byte[] measured(int module,int state) {
        byte[] f=frame(16479,module,6,944);
        f[60]=(byte)state;put(f,62,77,2);f[64]=21;f[65]=1;
        put(f,68,-245,2);put(f,72,-250,2);put(f,764,-290,2);put(f,78,-1,2);put(f,80,-1,2);
        f[84]=3;
        int[] arfcn={77,81,90},dbm={-250,-280,-330},bsic={21,33,255};
        for(int i=0;i<3;i++) { put(f,86+2*i,arfcn[i],2);put(f,150+2*i,dbm[i],2);f[278+i]=(byte)bsic[i];put(f,568+2*i,30-i,2);put(f,632+2*i,34-i,2); }
        f[761]=2;put(f,762,10,2);put(f,770,23,2);f[767]=0;f[768]=5;
        return f;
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
        feed(s,measured(273,3),5000);
        check(s.meas[0].c2==-1&&s.meas[0].cells.get(1).c1==29&&s.meas[0].cells.get(1).c2==33&&s.meas[0].cells.get(2).c1==RadioState.NONE,"C1 and C2 while idle");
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
        b=frame(16847,1147,630,64);b[60]=0x21;b[61]=0x22;feed(s,b,7000);
        check("AMR-WB/8.85 kbps".equals(EmGsmScan.codec(s.speech.ul))&&"AMR-WB/12.65 kbps".equals(EmGsmScan.codec(s.speech.dl)),"codec");
        check(ExpertLte.NA.equals(EmGsmScan.codec(5)),"an unproven code has no name");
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
        check(!w.update(snap("LTE",false,"LTE",false))&&!w.gsm,"LTE stays");
        check(w.update(snap("2G",true,"LTE",false))&&w.gsm&&w.slot==0,"the SIM of the 2G call comes to the screen");
        check(!w.update(snap("2G",true,null,false)),"nothing more during the call");
        check(!w.update(snap(null,false,null,false))&&w.gsm,"a pause in the data changes nothing");
        check(!w.update(snap("2G",false,"LTE",false))&&w.gsm,"the call is over, still in 2G");
        check(w.update(snap("LTE",false,"LTE",false))&&!w.gsm&&w.slot==1,"back to LTE and to the SIM before");
        w.update(snap("2G",true,"LTE",false));
        w.choose(1);check(!w.gsm&&w.slot==1,"SIM picked by hand");
        check(!w.update(snap("2G",true,"LTE",false))&&w.slot==1,"and kept during the call");
        w.update(snap("LTE",false,"LTE",false));check(w.slot==1,"no second return");
        check(!w.update(snap("2G",false,"LTE",false))&&w.slot==1,"idle 2G of the other SIM does not take the screen");
        check(w.update(snap("LTE",false,"2G",false))&&w.gsm,"the shown SIM moves to 2G without a call");
        w.pages(false);check(!w.update(snap("LTE",false,"2G",false))&&!w.gsm,"LTE page picked by hand");
        w.update(snap("LTE",false,"LTE",false));
        check(w.update(snap("LTE",false,"2G",false))&&w.gsm,"next time by itself again");
        w.pages(true);check(w.update(snap("LTE",false,"LTE",false))&&!w.gsm,"leaves 2G");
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
        g.arfcn=81;g.bcch=77;g.bsic=21;g.mcc=1;g.mnc=2;g.lac=3;g.cid=4;g.rxlev=-57;g.ci=22.9;g.full=m.full;g.sub=m.sub;g.qFull=5;g.qSub=0;g.ta=2;g.txDbm=17;g.rlt=12;g.rltMax=16;g.cells=m.cells;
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
        check(p.all.toString().contains("77|25|-62|-|-|")&&"5".equals(p.seen.get("rxqual_full"))&&"1.6".equals(p.seen.get("rx1_ci"))&&"17 dBm".equals(p.seen.get("tx_dbm")),"cell table "+p.all);
        check(paint(s,3).all.toString().contains("Originating Speech call|"),"cause");
        check(paint(s,6).all.toString().contains("Ciphering|A5/3|"),"cipher");
        check(paint(s,7).all.toString().contains("CC|")&&g.signals.get(0).details(null).contains("06 15"),"signalling");
        check("DCS".equals(ExpertGsm.band(600))&&"GSM".equals(ExpertGsm.band(1000))&&ExpertLte.NA.equals(ExpertGsm.band(300))&&"77".equals(ExpertGsm.bsic(63)),"band and BSIC");
        org.json.JSONObject row=new org.json.JSONObject().put("source","mtk.live.ui_state").put("elapsedMs",1).put("screen",new org.json.JSONObject().put("sim",1).put("pane","gsm_cells").put("source","modem"));
        check(UiScreenTrace.export(row)!=null,"pane in the journal");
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

    public static void main(String[] args) throws Exception { frames();switching();pages();broadcast();System.out.println("OK"); }
}
