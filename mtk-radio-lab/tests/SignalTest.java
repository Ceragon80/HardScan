package dev.hardscan.radio;

import java.io.*;
import java.util.*;

/** All the elements of NAS messages and the count of procedures. Invented messages, made by hand from TS 24.301 and TS 24.008. */
public final class SignalTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void has(String t,String... parts) { for(String p:parts)check(t!=null&&t.contains(p),p+" in "+t); }
    private static byte[] hex(String s) {
        s=s.replace(" ","");
        byte[] b=new byte[s.length()/2];
        for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return b;
    }
    private static final String BEARER="52 05 c1 01 09 09 04 74657374 03 6c6162 05 01 0a000001 5e 02 fe fe 27 0f 80 000d 04 0a000035 000c 04 0a000036";
    private static final String ATTACH_ACCEPT="07 42 02 49 06 20 00f120 0064 "+"002a "+BEARER+" 50 0b f6 00f120 8001 01 11223344 53 12 64 02 01 40 f2 77 01 05";

    public static void main(String[] args) throws Exception {
        nas();causes();flow();trace();
        System.out.println("SignalTest OK");
    }

    private static void nas() throws Exception {
        NasTree t=NasTree.shared=new NasTree(new FileInputStream("assets/nas.txt"));
        String x=t.text(false,hex(ATTACH_ACCEPT));
        has(x,"EPS Attach Result: combined EPS/IMSI (2)","T3412: 54 мин","TAI List: 001-02 TAC 100","ESM Message Container: 42 байт","Activate Default EPS Bearer Request","  EPS QoS: QCI 9","  APN: test.lab","  PDN Address: IPv4 10.0.0.1",
            "DNS IPv4: 10.0.0.53","P-CSCF IPv4: 10.0.0.54","GUTI: GUTI 001-02 · MME 32769/1 · M-TMSI 11223344","EMM Cause: #18","IMS VoPS да","SMS only (2)","IEI 0x77: 05");
        check(!x.contains("не разобрано"),x);
        // Capabilities, identity and the PDN request of the phone.
        x=t.text(true,hex("07 41 72 08 09 10 10 32 54 76 98 10 04 e0e0 c040 0005 02 01 d0 31 d1 5d 01 03 c1"));
        has(x,"NAS KSI: нет ключа","EPS Attach Type: combined","IMSI 001012345678901","EEA0/1/2","EIA0/1/2","PDN Type: IPv4v6","Request Type: initial request","IMS PS voice preferred","voice centric");
        x=t.text(true,hex("07 53 08 0102030405060708"));has(x,"RES: 8 байт");check(!x.contains("01 02 03"),"the answer of authentication");
        has(t.text(true,hex("c7 45 1234")),"KSI: 2","Sequence Number (short): 5");
        has(t.text(false,hex("27 01020304 07 07 61 47 62217141658021")),"Security Header: integrity protected and ciphered","Sequence Number: 7","2026-12-17 14:56:08 UTC, пояс +3.00 ч");
        has(t.text(false,hex("27 01020304 07 99 61 47")),"зашифровано");
        has(t.text(true,hex("07 56 08 13 32547698103254")),"IMEI (скрыт)");
        x=t.text(true,hex("0a 41 05 03 0c 000000000000000000000000 02 0121 28 09 04 74657374 03 6c6162 27 08 80 c023 04 01020304"));
        has(x,"NSAPI: 5","PDP Address: IPv4 назначит сеть","APN: test.lab","PAP: логин и пароль скрыты");
        // Dedicated bearer for voice with one filter: UDP, remote port.
        x=t.text(false,hex("62 00 c5 05 05 01 40 40 40 40 0e 21 31 01 0a 10 0a000002 ffffffff 30 11"));
        has(x,"Linked EPS Bearer Id: 5","QCI 1 (голос VoLTE)","create new TFT (1) · фильтров 1","Фильтр 1: DL+UL · приоритет 1 · remote 10.0.0.2/32 · UDP");
        has(t.text(true,hex("05 08 70 00f120 000c 33 05 f4 11223344")),"LAI: 001-02 LAC 12","TMSI 11223344");
        check(t.text(false,hex("06 3f 00"))==null&&t.text(false,new byte[1])==null,"not NAS");
        // Cut messages neither throw nor pass for whole ones.
        byte[] all=hex(ATTACH_ACCEPT);
        for(int n=0;n<all.length;n++) { String c=t.text(false,Arrays.copyOf(all,n));if(n>5&&n<55)has(c,"дальше не разобрано"); }
        Random r=new Random(5);
        for(int i=0;i<20000;i++) { byte[] b=new byte[r.nextInt(60)];r.nextBytes(b);if(b.length>1)b[0]=new byte[]{7,2,8,5,10,0x27}[i%6];t.text(i%2==0,b); }
        LteSignal m=new LteSignal("Attach Accept","00:00:00",false,LteSignal.NAS,-1,-1,"коротко",all);
        has(m.details(null),"OTA_LTE_NAS","APN: test.lab");
        NasTree.shared=null;has(m.details(null),"коротко");NasTree.shared=t;
    }

    private static void causes() {
        has(NasTree.sessionCause(27),"#27 APN неизвестен");has(NasTree.sessionCause(33),"не подключена");has(NasTree.sessionCause(200),"#200");
        has(Causes.mobility(9,true),"#9 ");has(Causes.mobility(23,true),"возможности защиты");has(Causes.mobility(23,false),"GSM");has(Causes.mobility(50,false),"в другой соте");
        check(Causes.sms(hex("09 04"),0,2)[0].equals("SMS CP-ACK"),"CP");
        String[] e=Causes.sms(hex("89 01 04 05 07 01 a6"),0,7);check(e[0].equals("SMS RP-ERROR")&&e[1].startsWith("#38 "),"RP-ERROR");
        check(Causes.sms(hex("09 01"),0,2)==null&&Causes.sms(hex("05 01 01 00"),0,4)==null,"cut or not an SMS");
        // Whose side it is on: one code means different things in different messages.
        has(Causes.explain("TAU_Reject","#15 нет подходящих сот в зоне"),"Запрет сети");has(Causes.explain("PDN_Connectivity_Reject","#27 APN"),"APN");
        has(Causes.explain("NR_Registration_Reject","#27 N1 mode not allowed"),"SA");has(Causes.explain("GSM_Channel_Release","#4 no activity"),"по радио");
        has(Causes.explain("VoLTE_Call_Failure","580 Precondition Failure"),"QCI 1");has(Causes.explain("LTE_Radio_Link_Failure","Max RLC retransmissions"),"не подтверждались");
        has(Causes.explain("LTE_Radio_Link_Failure","Handover failure"),"T304");has(Causes.explain("NR_SCG_Failure_Information","t310-Expiry"),"не слышит".replace("не слышит","перестал слышать"));
        check(Causes.explain("Attach_Reject","")==null&&Causes.explain("TAU_Reject","#200")==null&&Causes.explain("LTE_Radio_Link_Failure","Other")==null,"nothing is made up");
    }

    private static SignalFlow.Row row(SignalFlow f,int slot,String name) { for(SignalFlow.Row r:f.view(slot).rows)if((r.net+" "+r.name).equals(name))return r;return null; }
    private static void flow() {
        SignalFlow f=new SignalFlow();
        f.message(0,"4G","RRC Connection Setup",10,null,10);check(f.view(0).rows.isEmpty(),"an answer without a request");
        f.message(0,"4G","RRC Connection Request",1000,null,1000);f.message(0,"4G","RRC Connection Request",1050,null,1050);f.message(1,"4G","RRC Connection Setup",1060,null,1060);
        f.message(0,"4G","RRC Connection Setup",1100,null,1100);
        f.message(0,"4G","RRC Connection Request",2000,null,2000);f.message(0,"4G","RRC Connection Reject",2060,"5 с",2060);
        f.message(0,"4G","RRC Connection Request",3000,null,3000);f.message(0,"4G","RRC Connection Request",4000,null,4000);f.message(0,"4G","RRC Connection Setup",4300,null,4300);
        SignalFlow.Row r=row(f,0,"4G RRC Connection");
        check(r.ok==2&&r.fail==1&&r.silent==1&&r.all()==4&&r.average==200&&r.longest==300&&r.last==300&&r.cause.equals("5 с"),"RRC "+r.ok+" "+r.fail+" "+r.silent+" "+r.average);
        check(f.view(1).rows.isEmpty(),"the other SIM");
        // One message may end two procedures and begin a third.
        f.message(0,"4G","RRC Connection Reconfiguration",5000,null,5000);f.message(0,"4G","Handover",5000,null,5000);f.message(0,"4G","RRC Connection Reestablishment Request",5400,null,5400);
        f.message(0,"4G","RRC Connection Reestablishment Complete",5500,null,5500);
        check(row(f,0,"4G Handover (RRC)").fail==1&&row(f,0,"4G RRC Reestablishment").ok==1,"a failed handover");
        // Too late, the clock back, the same name in another network.
        f.message(0,"EPS","TAU Request",6000,null,6000);f.message(0,"EPS","TAU Accept",90000,null,90000);check(row(f,0,"EPS TAU").silent==1&&row(f,0,"EPS TAU").ok==0,"late");
        f.message(0,"EPS","TAU Request",91000,null,91000);f.message(0,"EPS","TAU Accept",50,null,50);check(row(f,0,"EPS TAU").all()==1,"clock");
        f.message(0,"3G","RRC Connection Request",100000,null,1);f.message(0,"4G","RRC Connection Setup",100100,null,1);check(row(f,0,"3G RRC Connection")==null,"another network");
        SignalFlow g=new SignalFlow();
        for(int t:new int[]{0,20,1200})g.message(0,"2G","Channel Request",10000+t,null,1);
        g.message(0,"2G","Dedicated Channel",11600,null,1);
        g.message(0,"2G","Packet Channel Request",20000,null,1);g.message(0,"2G","Packet Channel Request",21200,null,1);
        g.message(0,"4G","RRC Connection Setup",27000,null,1);
        check(row(g,0,"2G Channel Access").all()==1&&row(g,0,"2G Channel Access").last==1600,"repeats are one access");
        check(row(g,0,"2G Packet Access").silent==1&&row(g,0,"2G Packet Access").all()==1,"any message ends the waiting");
        g.message(1,"2G","Packet Channel Request",10000,null,1);g.message(1,"2G","Packet Channel Request",15700,null,1);g.message(1,"2G","Packet Assignment",15850,null,1);
        check(row(g,1,"2G Packet Access").silent==1&&row(g,1,"2G Packet Access").last==150,"a request after a pause is a new access");
        g.message(0,"MM","GPRS Attach Request",30000,null,1);g.message(0,"4G","RRC Connection Request",31000,null,1);g.message(0,"4G","RRC Connection Setup",31050,null,1);g.message(0,"4G","x",47000,null,1);
        check(g.view(0).last.get(0).name.equals("RRC Connection"),"by the time of the request");
        StringBuilder order=new StringBuilder();SignalFlow.draw(painter(order,390),g.view(0),"2G",390,1,0);
        String page=order.toString();check(page.indexOf("Сейчас · 2G")<page.indexOf("2G · Channel")&&page.indexOf("MM · GPRS")<page.indexOf("Другие сети")&&page.indexOf("Другие сети")<page.indexOf("4G · RRC"),"the network of now is first "+page);
        String j=f.journal();has(j,"\"name\":\"TAU\",\"result\":\"silent\"","\"cause\":\"5 с\"","\"ms\":100");check(f.journal().isEmpty(),"written once");
        check(!j.contains("RRC Reconfiguration\",\"result\":\"ok"),"frequent");
        for(int i=0;i<100;i++) { f.message(1,"EPS","Service Request",1000*i,null,i);f.message(1,"EPS","Radio Bearers",1000*i+90,null,i); }
        check(f.view(1).last.size()==30&&row(f,1,"EPS Service Request").ok==100,"the last ones");
        for(int s=0;s<2;s++)for(float w:new float[]{320,390,600}) { StringBuilder t=new StringBuilder();SignalFlow.draw(painter(t,w),f.view(s),w,1,0);if(s==0)has(t.toString(),"4G · RRC Connection","2 / 4 · 50 %","отказов 1 · без ответа 1 · 5 с","Последние процедуры"); }
        SignalFlow.draw(painter(new StringBuilder(),320),null,320,1,0);
    }
    private static GraphPainter painter(StringBuilder all,float w) {
        return new GraphPainter() {
            public void rect(float l,float t,float r,float b,float radius,int color) { check(l>=0&&r<=w,"bar"); }
            public void line(float x,float y,float x1,float y1,float width,int color) {}
            public void polyline(float[] xy,int n,float width,int c) {}
            public void polygon(float[] xy,int n,int c) {}
            public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
            public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
                float n=measure(s,size,bold),left=align==CENTER?x-n/2:align==RIGHT?x-n:x;
                check(left>=0&&left+n<=w+1,"overflow: "+s);all.append(s).append('|');return n;
            }
            public void observation(String key,String value,float y) {}
        };
    }

    private static byte[] record(int type,int module,byte[] m) {
        byte[] r=new byte[36+m.length];
        r[14]=(byte)module;r[15]=(byte)(module>>8);
        int[] mark={0x8f,0x9a,0x9a,0x8d,4,0,type&255,type>>8,0,0,m.length&255,m.length>>8};
        for(int i=0;i<12;i++)r[24+i]=(byte)mark[i];
        System.arraycopy(m,0,r,36,m.length);
        return r;
    }
    /** From the trace to the page: the clock of the modem, causes of a session, direction of a detach. */
    private static void trace() throws Exception {
        L1CellScan c=new L1CellScan();
        Object[][] in={{0x131,"02 05 d0 31",1000},{0x131,"02 05 d1 1b",1200},{0x14f,"07 45 09 0b f6 00f120 8001 01 11223344",2000},{0x14f,"07 45 02 53 0a",3000}};
        for(Object[] x:in) { c.ota.tick=Math.round((Integer)x[2]*15.625);byte[] r=record(0x321,(Integer)x[0],hex((String)x[1]));c.ota.record(r,r.length,(Integer)x[2]+7); }
        SignalFlow.Row p=row(c.ota.flow,0,"EPS PDN Connectivity");
        check(p!=null&&p.fail==1&&p.cause.startsWith("#27 APN"),"PDN reject: "+(p==null?null:p.cause));
        List<LteSignal> l=ExpertLteEvents.capture(c,4000).signaling(0);
        List<LteEvents.Event> v=c.events.lte.of(0);
        check(v.get(0).name.equals("Detach_Request")&&v.get(0).detail.startsWith("#10 ")&&v.get(1).detail.isEmpty(),"cause of a detach by the network "+v.get(0).detail);
        check(!l.get(0).uplink&&l.get(1).uplink,"direction of a detach");
        // An SMS that failed, inside a NAS transport; a call on hold refused; a channel refused; an authentication out of step.
        Object[][] more={{0x321,0x14f,"07 63 07 09 01 04 00 01 00 00",4000},{0x321,0x14f,"07 62 08 89 01 05 05 01 02 a6 00",4500},{0x321,0x14f,"07 5c 15 30 01 00",5000},
            {0x321,0x131,"52 07 cb 1a",5200},{0x1f7,0x111,"4d 06 3a 00 7f0000 05 7f0000 05 7f0000 05 7f0000 08",5400}};
        for(Object[] x:more) { c.ota.tick=Math.round((Integer)x[3]*15.625);byte[] r=record((Integer)x[0],(Integer)x[1],hex((String)x[2]));c.ota.record(r,r.length,(Integer)x[3]+7); }
        p=row(c.ota.flow,0,"EPS SMS");check(p!=null&&p.fail==1&&p.cause.startsWith("#38 "),"SMS "+(p==null?null:p.cause));
        StringBuilder names=new StringBuilder();for(LteEvents.Event e:c.events.lte.of(0))names.append(e.name).append(' ').append(e.detail).append('|');
        has(names.toString(),"SMS_Failure #38 ","Authentication_Failure #21 ","Bearer_Modification_Reject #26 ");
        StringWriter w=new StringWriter();c.ota.flush(w,"x");has(w.toString(),"\"waitS\":[5, 8]");
        has(w.toString(),"x.signal_procedure","\"ms\":200");check(!w.toString().contains("11223344"),"identity in the journal");
    }
}
