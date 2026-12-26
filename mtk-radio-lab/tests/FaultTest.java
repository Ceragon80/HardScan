package dev.hardscan.radio;

import java.io.*;
import java.util.*;

/** Cards of failures and their marks on the map. Invented cells and places. */
public final class FaultTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void has(String t,String... parts) { for(String p:parts)check(t!=null&&t.contains(p),p+" in "+t); }

    private static final class Bench {
        final L1CellScan c=new L1CellScan();final FaultLog log=new FaultLog();long now;String tech="LTE";
        int rsrp=-90,sinr=10,phr=20,near=-100,pci=5;List<List<FaultLog.Fault>> l;
        void step() {
            RadioState.Snap s=new RadioState.Snap();s.nowMs=now;s.expertEvents=ExpertLteEvents.capture(c,now);
            RadioState.Sim m=s.sims[0];m.tech=tech;m.earfcn=1300;m.pci=pci;m.eci=100*256+1;m.rsrp=rsrp;m.rsrq=-11;m.sinr=sinr;m.phr=phr;
            RadioState.Neighbour n=new RadioState.Neighbour();n.label="1300/7";n.level=near;m.neighbours.add(n);
            l=log.update(s);now+=1000;
        }
        void run(int seconds) { for(int i=0;i<seconds;i++)step(); }
        void event(String name,String detail) { c.events.lte.add(now-500,0,name,detail); }
        FaultLog.Fault newest() { return l.get(0).get(0); }
    }

    public static void main(String[] args) throws Exception {
        kinds();moves();cards();map();
        System.out.println("FaultTest OK");
    }

    private static void kinds() {
        Object[][] a={{"LTE_Radio_Link_Failure","RACH failure",FaultLog.DROP},{"LTE_Radio_Link_Failure","Handover failure",FaultLog.HANDOVER},{"LTE_Handover_Failure","",FaultLog.HANDOVER},
            {"GSM_Handover_Failure","",FaultLog.HANDOVER},{"UMTS_Handover_From_UTRAN_Failure","",FaultLog.HANDOVER},{"TAU_Reject","#15",FaultLog.REJECT},{"UMTS_Radio_Bearer_Setup_Failure","",FaultLog.REJECT},
            {"GSM_Assignment_Failure","",FaultLog.REJECT},{"NR_SCG_Failure_Information","t310-Expiry",FaultLog.DROP},{"UMTS_Cell_Update","radiolinkFailure",FaultLog.DROP},{"UMTS_Cell_Update","cellReselection",-1},
            {"GSM_Channel_Release","#0 normal event",-1},{"GSM_Channel_Release","#1 abnormal release, unspecified",FaultLog.DROP},{"GSM_Channel_Release","#10 frequency not implemented",FaultLog.DROP},{"GSM_Channel_Release","",-1},
            {"VoLTE_Call_Failure","486 Busy Here",-1},{"VoLTE_Call_Failure","487 Request Terminated",-1},{"VoLTE_Call_Failure","503 Service Unavailable",FaultLog.CALL},{"IMS_Registration_Failure","code: 403",FaultLog.CALL},
            {"LTE_RACH_Attempt_Failed","",-1},{"TAU_Accept","",-1},{"LTE_Handover_Complete","",-1}};
        for(Object[] x:a)check(FaultLog.kind((String)x[0],(String)x[1])==(Integer)x[2],x[0]+" "+x[1]+" "+FaultLog.kind((String)x[0],(String)x[1]));
        byte[] r={0,0,6,0x0d,3};
        check(GsmDed.decode("Channel Release",r,2,3,0x1f4)[1].equals("#3 abnormal release, timer expired"),"RR cause");
        GsmDed.decode("Channel Release",new byte[]{6,0x0d},0,2,0x1f4); // a cut one does not throw
    }

    /** Where the phone came back tells what is wrong with the handover. */
    private static void moves() {
        String[][] in={ // last handover before the drop, the cell after it, what the card says
            {null,"9","поздний хэндовер: телефон сам ушёл из 1300, 5 в 1300, 9"},{null,"5","вернулся в ту же соту"},
            {"1300, 7 -> 1300, 5","7","слишком ранний хэндовер: телефон вернулся в 1300, 7"},{"1300, 7 -> 1300, 5","9","не в ту соту"},{"1300, 7 -> 1300, 5","5",null}};
        for(String[] x:in) {
            Bench b=new Bench();b.run(12);
            if(x[0]!=null)b.event("LTE_Handover_Attempt",x[0]);
            b.run(2);b.event("LTE_Radio_Link_Failure","RACH failure");b.step();b.event("LTE_RRC_Reestablishment_Success",null);b.pci=Integer.parseInt(x[1]);b.step();b.step();b.step();
            b.pci=11;b.run(2); // Only the first cell counts.
            String t=b.newest().text;has(t,"Что значит: Сота не ответила на случайный доступ");
            if(x[2]==null)check(!t.contains("\nХэндовер: "),t);else has(t,"\nХэндовер: ",x[2]);
        }
        Bench b=new Bench();b.run(12);b.event("Detach_Request",null);b.event("Authentication_Failure","#21 SQN");b.step();check(b.l.get(0).isEmpty(),"usual course");
        b.event("Detach_Request","#10 неявно отключён");b.step();has(b.newest().text,"Сеть отключила телефон · #10","Что значит: Сеть потеряла","ответ сети");
    }

    private static void cards() {
        // Weak signal, a stronger neighbour, the transmitter at its limit; then a chain of failures and a new connection.
        Bench b=new Bench();b.run(12);check(b.l.get(0).isEmpty(),"nothing yet");
        b.rsrp=-118;b.sinr=-3;b.phr=-6;b.near=-108;b.run(6);
        b.event("LTE_Handover_Failure","1300, 7 · RACH");b.event("LTE_Radio_Link_Failure","Handover failure");b.step();
        FaultLog.Fault f=b.newest();
        check(b.l.get(0).size()==1&&f.kind==FaultLog.HANDOVER,"one card for a chain");
        has(f.text,"Хэндовер не удался · 1300, 7 · RACH\n→ Обрыв радиолинии (RLF) · Handover failure","SIM 1","LTE · 1300 / 5 · 100-1","слабое покрытие, RSRP -118","SINR -3","сосед 1300/7 сильнее на 10 дБ","не хватает 6 дБ","за 10 с не видно","PHR -6");
        b.event("LTE_RRC_Connection_Attempt",null);b.step();
        has(b.newest().text,"Восстановление: новое подключение 4G через 1.0 с","LTE_Handover_Failure");
        check(b.newest().key().equals(f.key())&&b.newest()!=f,"the card has grown");
        b.run(15);FaultLog.Fault closed=b.newest();b.run(3);check(b.newest()==closed,"closed");
        // The next one is another card, newest first; the network refuses while the radio is good.
        b.rsrp=-85;b.sinr=15;b.phr=20;b.near=-100;b.run(6);b.event("TAU_Reject","#15 no suitable cells");b.step();
        check(b.l.get(0).size()==2&&b.newest().kind==FaultLog.REJECT&&b.newest().verdict.equals("ответ сети, не радио"),"a refusal: "+b.newest().verdict);
        has(b.newest().title,"Отказ сети: TAU · #15");check(!b.newest().text.contains("Восстановление"),"no recovery of a refusal");
        b.run(12);b.event("LTE_Radio_Link_Failure","Other");b.step();has(b.newest().verdict,"были в норме");
        // Interference, a fall of the level, silence before the failure.
        b.run(12);b.sinr=-4;b.run(6);b.event("LTE_Radio_Link_Failure","Other");b.step();has(b.newest().verdict,"помехи: уровень достаточный, а SINR -4");
        b.sinr=15;b.run(12);b.rsrp=-105;b.run(2);b.event("LTE_Radio_Link_Failure","Other");b.step();has(b.newest().verdict,"уровень упал на 20 дБ");
        b.rsrp=-118;b.run(20);b.rsrp=RadioState.NONE;b.run(7);b.event("LTE_Radio_Link_Failure","Other");b.step();has(b.newest().verdict,"по измерениям за","слабое покрытие");
        // Refusals without end make cards of a limited length, and no more than fifty are kept.
        b.rsrp=-90;int n=b.l.get(0).size();
        for(int i=0;i<70;i++) { b.event("Attach_Reject","#17");b.step(); }
        check(b.l.get(0).size()>=n+2&&b.l.get(0).size()<=n+4,"a long chain "+(b.l.get(0).size()-n));
        for(int i=0;i<60;i++) { b.event("Attach_Reject","#17");b.run(12); }
        check(b.l.get(0).size()==50&&b.l.get(1).isEmpty(),"the limit");
        // A new recording starts its clock anew.
        b.now=0;b.run(3);b.event("LTE_Radio_Link_Failure","Other");b.step();check(b.newest().title.endsWith("Other"),"after a new start");
        for(float w:new float[]{320,390,600}) {
            StringBuilder t=new StringBuilder();float[] rows={0};
            float y=FaultLog.draw(painter(t,w,rows),Arrays.asList(closed,b.newest()),w,1,0);
            has(t.toString(),"Хэндовер не удался","Оценка: слабое","100-1");check(rows[0]==2&&y>110,"rows "+rows[0]);
        }
        FaultLog.draw(painter(new StringBuilder(),320,new float[1]),null,320,1,0);
    }
    private static GraphPainter painter(StringBuilder all,float w,float[] rows) {
        return new GraphPainter() {
            public void rect(float l,float t,float r,float b,float radius,int color) {}
            public void line(float x,float y,float x1,float y1,float width,int color) {}
            public void polyline(float[] xy,int n,float width,int c) {}
            public void polygon(float[] xy,int n,int c) {}
            public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
            public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
                float n=measure(s,size,bold),left=align==CENTER?x-n/2:align==RIGHT?x-n:x;
                check(left>=0&&left+n<=w+1||size<=8.01f,"overflow: "+s);all.append(s).append('|');return n;
            }
            public void observation(String key,String value,float y) {}
            public void touch(Object item,float top,float bottom) { check(item instanceof FaultLog.Fault&&bottom>top,"touch");rows[0]++; }
        };
    }

    private static DriveLog.Point point(int slot,long ms,double lat) { DriveLog.Point p=new DriveLog.Point();p.slot=slot;p.timeMs=ms;p.lat=lat;p.lon=20;p.tech="LTE";return p; }
    private static void map() throws Exception {
        FaultLog.Fault f=new FaultLog.Fault(100000,0,FaultLog.DROP,"Обрыв\t<1>","10:00:00.000","","","","Обрыв\n→ путь C:\\new\nконец");
        List<DriveLog.Point> track=Arrays.asList(point(0,95000,10),point(0,99000,10.001),point(1,100000,50),point(0,104000,10.002));
        check(FaultLog.place(f,track)&&f.lat==10.001&&f.lon==20,"the nearest in time of the same SIM");
        FaultLog.Fault far=new FaultLog.Fault(200000,0,0,"","","","","","");check(!FaultLog.place(far,track)&&Double.isNaN(far.lat),"no place");
        File x=File.createTempFile("faults",".txt");
        FaultLog.Fault other=new FaultLog.Fault(100000,1,FaultLog.CALL,"b","","","","","b");other.lat=other.lon=1;
        FaultLog.append(x,Arrays.asList(f,other));
        FaultLog.Fault grown=new FaultLog.Fault(100000,0,FaultLog.DROP,"больше","","","","","больше");grown.lat=f.lat;grown.lon=f.lon;
        FaultLog.append(x,Arrays.asList(grown));
        try(Writer w=new FileWriter(x,true)) { w.write("\n100001\t1\t0\t1.0\t1.0\tcut\tcu"); }
        Map<String,FaultLog.Fault> m=FaultLog.load(x);
        check(m.size()==2&&m.get("100000/0").text.equals("больше")&&m.get("100000/1").kind==FaultLog.CALL,"file "+m.keySet());
        check(FaultLog.parse(FaultLog.line(f)+"\t").text.equals(f.text),"line breaks and backslashes");
        check(x.delete()&&FaultLog.load(x).isEmpty(),"no file");
        MapDraw d=new MapDraw();d.d=1;d.w=400;d.h=600;d.zoom=15;d.centre(10.001,20);d.faults=Arrays.asList(f,grown,other);
        check(d.faultsAt(205,300).size()==2&&d.faultsAt(205,300).get(0)==grown&&d.faultsAt(260,300).isEmpty(),"under the finger");
        d.mode=1;check(d.faultsAt(200,300).isEmpty(),"another SIM");d.mode=0;
        StringBuilder t=new StringBuilder();
        GraphPainter p=painter(t,1e6f,new float[1]);d.draw(p);has(t.toString(),"×|×|");
        d.showFaults=false;t.setLength(0);d.draw(p);check(!t.toString().contains("×")&&d.faultsAt(200,300).isEmpty(),"hidden");
        StringWriter w=new StringWriter();DriveLog.kml(w,track,Collections.emptyList(),Arrays.asList(f,other),DriveLog.LEVEL,0);
        has(w.toString(),"<name>Сбои</name>","&lt;1&gt;","20.000000,10.001000","#f3");
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(w.toString().getBytes("UTF-8")));
    }
}
