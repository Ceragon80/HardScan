package dev.hardscan.radio;

import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** IMS frames, the event list, charts and the pages of 2.39. All numbers and names are invented. */
public final class VolteEventsTest {
    private static void check(boolean good,String why) { if(!good)throw new AssertionError(why); }
    private static void put(byte[] f,int o,int v,int n) { for(int i=0;i<n;i++)f[o+i]=(byte)(v>>8*i); }
    private static byte[] frame(int id,int module,int size) {
        byte[] f=new byte[size];
        f[0]=0x13;put(f,1,size,2);put(f,6,501,2);put(f,8,module,2);put(f,16,101,4);put(f,20,id,4);put(f,24,size-52,4);put(f,56,501,4);
        return f;
    }
    private static void feed(EmVolteScan s,byte[] f,long now,int call) { s.accept(0x13,now,call);for(byte b:f)s.accept(b&255,now,call); }
    private static byte[] sip(int module,boolean response,int method,int status) {
        byte[] f=frame(16817,module,96);
        f[62]=1;f[63]=(byte)(response?1:0);f[64]=1;f[65]=(byte)(response?1:0);f[66]=1;put(f,68,method,2);
        if(response) { f[70]=1;put(f,72,status,4); }
        return f;
    }
    private static String names(RadioEvents e,int slot) {
        StringBuilder t=new StringBuilder();
        for(LteEvents.Event x:e.lte.of(slot))t.insert(0,x.name+(x.detail.isEmpty()?"":"("+x.detail+")")+" ");
        return t.toString().trim();
    }

    private static void ims() throws Exception {
        RadioEvents e=new RadioEvents();EmVolteScan s=new EmVolteScan(e);
        for(int c:new int[]{0x13,0x13,0x60,0x00,0x01})s.accept(c,1,-1); // Noise.
        s.breakFrame();
        feed(s,frame(16826,900,68),900,-1);
        check(s.voice(0).last()==0&&s.voice(1).last()==0,"a stream without a SIM is nobody's");
        feed(s,sip(748,false,0,0),1000,-1);
        feed(s,sip(748,true,0,401),1500,-1);
        check("REGISTER".equals(s.voice(1).request)&&"401".equals(s.voice(1).response)&&s.voice(0).request==null&&s.slot==1,"SIM of the event");
        feed(s,sip(748,true,0,200),2000,-1);
        feed(s,sip(748,true,0,9999),2100,-1);feed(s,sip(748,true,44,200),2200,-1);
        check("200".equals(s.voice(1).response)&&s.voice(1).sipAt==2000,"impossible status or method");
        check(names(e,1).equals("IMS_Registration_Attempt IMS_Registration_OK")&&names(e,0).isEmpty(),"registration "+names(e,1));

        byte[] b=frame(16810,747,560);b[84]=1;put(b,86,3,2);b[90]=1;
        String id="invented-call-1";for(int i=0;i<id.length();i++)b[91+i]=(byte)id.charAt(i);
        String number="5550100";b[124]=1;for(int i=0;i<number.length();i++)b[125+i]=(byte)number.charAt(i);
        feed(s,b,3000,0);
        check(id.equals(s.voice(0).callId),"call id for the screen");
        b=frame(16833,901,148);put(b,60,0x1234abcd,4);put(b,64,2000,4);put(b,68,97,4);put(b,72,3,4);put(b,76,3000,4);feed(s,b,4000,0);
        check(s.voice(0).kbps[0]==12&&s.voice(0).loss==3&&"1234abcd".equals(s.voice(0).ssrc[0]),"first report: mean rate and loss");
        put(b,64,3000,4);put(b,76,5000,4);feed(s,b,5000,0);
        check(s.voice(0).kbps[0]==16,"rate between two reports");
        b=frame(16837,901,72);put(b,64,7,4);put(b,68,38,4);feed(s,b,5000,0);
        check(s.voice(0).latency==38&&s.voice(0).jitter==7&&s.voice(1).latency==RadioState.NONE,"report of this SIM");
        put(b,68,-5,4);b[24]++;feed(s,b,6000,0);
        check(s.voice(0).latencyAt==5000,"a frame of another length");
        StringWriter w=new StringWriter();s.flush(w,"mtk.live");
        String log=w.toString();
        check(log.contains("ims_em_sip")&&log.contains("\"roundTrip\":38"),"numbers are journaled");
        check(!log.contains(id)&&!log.contains(number)&&!log.contains("1234abcd")&&!log.contains(""+0x1234abcd),"no identities in the journal");
    }

    private static void events() {
        RadioEvents e=new RadioEvents();LteEvents l=e.lte;
        l.reconfiguration(1000,0,1425,102,3250,101,LteEvents.added(",\"scells\":\"−SCell2 +SCell1 350/103 10 МГц +SCell2 1425/104 15 МГц\""),"gp0, 40 ms, offset: 12");
        l.handoverStart(1010,0,1425,-1,3250,101);
        l.message(1100,0,"RRC Connection Reconfiguration Complete",null);
        l.handoverDone(1200,0,3250,101);
        l.message(1300,0,"RRC Connection Reconfiguration Complete",null);
        check(names(e,0).equals("LTE_Handover_Attempt(1425, 102 -> 3250, 101) LTE_CA_Init(350, 103 + 1425, 104) LTE_MeasGap_Setup(gp0, 40 ms, offset: 12) "
            +"LTE_Handover_Complete(EARFCN: 3250, PCI: 101) LTE_CA_Success(350, 103 + 1425, 104)"),"one handover from two sources: "+names(e,0));
        check(LteEvents.added(",\"scells\":\"−SCell2 +SCell1 (изменение)\"")==null,"a changed SCell is not a new one");
        l.handoverStart(9000,0,1425,102,3250,101);
        check(l.of(0).get(0).at==9000&&l.of(0).get(0).name.equals("LTE_Handover_Attempt"),"the next handover to the same cell");
        String report=",\"measId\":6,\"event\":\"A1\",\"object\":\"LTE 1425\",\"pcellRsrp\":-98,\"pcellRsrq\":-12.5,\"neighbourRat\":\"LTE\"";
        l.report(2000,1,report);l.report(2500,1,report);
        java.util.Map<Integer,String> set=new java.util.HashMap<>();set.put(6,"A1|rsrp: -101, t: 80 ms");set.put(7,"A5|rsrq1: -9.5, rsrq2: -14, t: 80 ms");
        l.conditions(1,set);l.report(3100,1,report);
        l.report(3200,1,",\"measId\":7,\"pcellRsrp\":-98,\"pcellRsrq\":-12");
        l.report(3300,1,",\"measId\":7,\"event\":\"A2\",\"pcellRsrp\":-98,\"pcellRsrq\":-12");
        l.report(3400,1,",\"measId\":9,\"event\":\"период.\",\"pcellRsrp\":-98,\"pcellRsrq\":-12");
        check(names(e,1).equals("ERRC_Meas_Event_A1(rsrp: -98, rsrq: -12.5, Id: 6) ERRC_Meas_Event_A1(rsrp: -101, t: 80 ms, Id: 6) "
            +"ERRC_Meas_Event_A5(rsrq1: -9.5, rsrq2: -14, t: 80 ms, Id: 7) ERRC_Meas_Event_A2(rsrp: -98, rsrq: -12, Id: 7)"),"reports "+names(e,1));
        l.message(13000,1,"TAU Request",null);l.message(13100,1,"TAU Reject","#9");l.message(13200,1,"SIB1",null);
        check(names(e,1).endsWith("TAU_Attempt TAU_Reject(#9)"),"NAS "+names(e,1));
        for(int i=0;i<500;i++)l.add(20000+i,1,"X",null);
        check(l.of(1).size()==LteEvents.KEEP,"bounded list");
        l.add(1,-1,"X",null);l.add(1,2,"X",null);
    }

    private static byte[] mac(int index,int label,int sfn,int dl,int dlBytes,int ul,int ulBytes,int lost) {
        byte[] f=new byte[3764];put(f,1836,index==0?255:index-2,4);put(f,3688,sfn,2);
        int u=1880+68*index,d=2560+68*index;f[u]=f[d]=(byte)label;
        put(f,d+4,dlBytes,4);put(f,d+44,dl,4);put(f,d+24,lost,4);put(f,u+4,ulBytes,4);put(f,u+28,ul,4);
        return f;
    }
    private static void bearer() throws Exception {
        check(LteVoice.frame("AMR/12.20",false)==32&&LteVoice.frame("AMR/12.20",true)==33&&LteVoice.frame("AMR-WB/12.65",false)==33&&LteVoice.frame("EVS",false)==-1,"RFC 4867");
        LteVoice v=new LteVoice();
        v.accept(1,mac(0,0,900,0,0,0,0,0),350,101,500);
        check(v.voice(1,500)==null,"no call, no bearer");
        // 45-byte RTP packets as 36 bytes of PDCP: 2 of the 40 header bytes are left.
        v.accept(1,mac(4,3,1000,100,9000,100,9000,0),350,101,1000);
        v.accept(1,mac(4,3,26,125,9900,125,9900,0),350,101,1500); // The frame number wraps.
        LteVoice.Voice a=v.voice(1,1500);
        check(a!=null&&a.rb==3&&a.windowMs==500&&a.packets[0]==25,"half a second");
        check(Math.abs(LteVoice.kbps(a,0,33)-18)<1e-6&&LteVoice.rohc(a,0,33,40)==5&&LteVoice.rohc(a,1,33,0)!=5,"18 Kbps and 5 %");
        v.accept(1,mac(4,3,76,149,10764,128,9939,1),350,101,2000);
        a=v.voice(1,2000);
        check(a.lost==1&&a.received==49&&LteVoice.rohc(a,1,33,40)==5,"loss; a pause of speech does not change the header");
        double up=LteVoice.kbps(a,1,33);
        check(up>9.5&&up<9.9,"pause lowers the rate "+up);
        v.accept(1,mac(4,3,500,10,360,10,360,0),1425,102,2500);
        check(v.voice(1,2500).windowMs==1000&&v.voice(1,9000)==null&&v.voice(0,2500)==null,"another cell keeps the last rate for one report, old data is not shown");
        StringWriter w=new StringWriter();v.flush(w,"mtk.live");
        check(w.toString().contains("\"dlPackets\":25,\"dlBytes\":900"),"journal");
        EmVolteScan s=new EmVolteScan(new RadioEvents());
        for(char c:"x[[IWLAN][INFO] Quality update, CID: 1, RAN: 1, PLR: 0, JIT: 6, PCSCF: (0,0)\0".toCharArray())s.text(c,3000,1);
        check(s.voice(1).jitter==6&&s.voice(1).loss==0&&s.voice(0).jitter==RadioState.NONE,"quality text");
        for(char c:"[IWLAN][INFO] Quality update, CID: 1, RAN: 1, PLR: 4, JIT: 8, PCSCF: (0,0)\0[IWLAN][INFO] Quality update, CID: 1, RAN: 2, PLR: 0, JIT: 9, \0".toCharArray())s.text(c,4000,1);
        check(s.voice(1).jitter==8&&s.voice(1).lossAt==3000,"PLR of an unknown unit; the Wi-Fi leg");
    }

    private static byte[] pcc(int rat,int slot,int earfcn,int pci) {
        ByteBuffer b=ByteBuffer.allocate(105).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(16,8).putInt(20,65).position(32);b.put("ttyCMIPC".getBytes());
        b.putInt(48,0x24541984).put(56,(byte)(slot==0?1:2)).putShort(58,(short)0x4419).putShort(62,(short)41).putShort(64,(short)0x7fe0).putShort(66,(short)37);
        b.putInt(68,rat).put(72,(byte)1).putInt(73,15000).putInt(77,15000).putInt(81,earfcn).putInt(85,earfcn+18000).putInt(93,pci).putInt(97,3);
        return b.array();
    }
    private static byte[] connected(int slot) {
        ByteBuffer b=ByteBuffer.allocate(132).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(8,(short)(0x309+slot)).putShort(14,(short)0x59ff).putInt(16,95).putShort(34,(short)95);
        b.putShort(56,(short)-359).putShort(66,(short)-47).putShort(82,(short)20).putShort(92,(short)-311);
        return b.array();
    }
    private static void serving() {
        MipcScan mipc=new MipcScan();
        mipc.record(pcc(0x2000,1,2850,105),105,1000);
        int one=mipc.lteServing(0)!=null?0:1;
        check(mipc.lteServing(one)!=null&&mipc.lteServing(one)[0]==2850,"LTE with aggregation has a serving cell");
        NeighborScan n=new NeighborScan(mipc);
        n.dataServing(1-one,3250,101);
        n.dataServing(1-one,2850,105); // The data SIM has just changed: the cell is still the other one's.
        n.record(connected(1-one),132,2000);
        NeighborScan.Cell c=n.servingCell(1-one,2000);
        check(c!=null&&c.earfcn==3250&&c.pci==101,"one SIM never takes the PCell of the other");
        check(n.levels(1-one,2000).get(3250101L)[0]==-89.75&&n.levels(1-one,8000).isEmpty(),"quarters of a dB");
        // The first moment on a new cell: −140 dBm, −19.5 and −25 dB are no measurement, the cell itself is right.
        ByteBuffer b=ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(8,(short)(0x2d8+1-one)).putShort(14,(short)0x5bed).putInt(16,32).putInt(40,1800).putShort(44,(short)222).putShort(50,(short)-560).putShort(52,(short)-78).putShort(54,(short)-100);
        n.record(b.array(),64,3000);c=n.servingCell(1-one,3000);
        check(c!=null&&c.earfcn==1800&&c.pci==222&&c.rsrpQ==0&&!n.levels(1-one,3000).containsKey(1800222L),"a level not measured yet");
        b.putShort(50,(short)-440);n.record(b.array(),64,3500);
        check(n.servingCell(1-one,3500).rsrpQ==-440,"the level came");
        byte[] none=connected(1-one);ByteBuffer.wrap(none).order(ByteOrder.LITTLE_ENDIAN).putShort(56,(short)-560);
        n.record(none,132,4000);check(n.servingCell(1-one,4000).rsrpQ==-440,"and is not wiped by a filler");
    }

    private static final class Lines extends Base { }
    private static class Base implements GraphPainter {
        final java.util.Set<String> labels=new java.util.LinkedHashSet<>();
        final java.util.List<float[]> fills=new java.util.ArrayList<>();
        final java.util.List<float[]> steps=new java.util.ArrayList<>();
        public void rect(float l,float t,float r,float b,float radius,int color) {}
        public void line(float x,float y,float x1,float y1,float width,int color) {}
        public void polyline(float[] xy,int n,float w,int c) { steps.add(java.util.Arrays.copyOf(xy,2*n)); }
        public void polygon(float[] xy,int n,int c) { fills.add(java.util.Arrays.copyOf(xy,2*n)); }
        public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
        public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
            float width=measure(s,size,bold),left=align==CENTER?x-width/2:align==RIGHT?x-width:x;
            check(left>=0&&left+width<=321,"overflow: "+s);labels.add(s);return width;
        }
    }
    private static Base paint(RadioState.Snap s,int page) { Base p=new Lines();ExpertLte.draw(p,s,null,0,page,320,1,900);return p; }

    private static float most(float[] xy) { float m=0;for(int i=0;i<xy.length;i+=2)m=Math.max(m,xy[i]);return m; }
    private static void pages() {
        check(ExpertLte.speedScale(0)[1]>.1&&ExpertLte.speedScale(81)[1]==ExpertLte.speedScale(199)[1]&&ExpertLte.speedScale(201)[1]>=201,"the speed scale changes seldom");
        RadioState.Snap s=new RadioState.Snap();s.nowMs=100000;s.fromModem=true;
        RadioState.Sim a=s.sims[0];a.tech="LTE";a.earfcn=3250;a.pci=101;a.rsrp=-97;a.rsrq=-10;
        a.levels=new java.util.HashMap<>();a.levels.put(3250101L,new double[]{-97.25,-10.5});
        for(int i=0;i<30;i++) { RadioState.Point q=new RadioState.Point();q.ms=71000+1000*i;q.lte=true;q.rank[1]=i%2==0?100:50;q.load[0]=i;s.history[0].add(q); }
        Base p=paint(s,5);
        check(p.labels.contains("−20 с")&&p.labels.contains("сейчас")&&p.labels.contains("Rank2 Usage · 50 % · ср. 75 %"),"seconds and legend "+p.labels);
        // The chart and the history beside it, each with the one measured part.
        check(p.fills.size()==1&&p.steps.isEmpty(),"only the measured part is drawn "+p.fills.size());
        float wide=304,cut=8+.3f*304;
        // 30 seconds are still right of the slider and touch it nowhere: one field alone is filled.
        float[] xy=p.fills.get(0);
        check(Math.abs(xy[0]-(312-29*wide/60))<1&&most(xy)==312,"the present is on the right "+xy[0]+" "+most(xy));
        s.nowMs=110000;p=paint(s,5);float[] later=p.fills.get(0);
        check(Math.abs(xy[0]-later[0]-10*wide/60)<.1,"ten seconds are always as wide");
        check(most(later)<312,"no reading, nothing up to the present");
        s.nowMs=200000;p=paint(s,5);check(p.fills.size()==1&&most(p.fills.get(0))<=cut+.1f&&Math.abs(p.fills.get(0)[0]-8)<1.5f,"older than the slider: pressed on its left "+p.fills.size());
        s.nowMs=100000;
        check(paint(s,7).labels.contains("-97.3")||paint(s,7).labels.contains("-97.2"),"tenths in the cell table");
        check(paint(s,5).labels.contains("B07 | 2600"),"band name");
        a.emPhy=new EmLteScan.Phy(3250,101,1,10,3,0,99900,99900,99900);
        int[] f={3250,350,1425},c={101,103,104};
        for(int i=0;i<3;i++) { EmLteScan.Cc x=new EmLteScan.Cc();x.index=i;x.earfcn=f[i];x.pci=c[i];x.at=99900;x.bwMHz=10;a.emPhy.cc[i]=x; }
        p=paint(s,6);
        check(p.labels.contains("3 carrier(s)")&&p.labels.contains("SCell 1/2")&&p.labels.contains("350 / 103")&&p.labels.contains("1425 / 104"),"both SCells in one column");
        a.emPhy.cc[2]=null;p=paint(s,6);
        check(p.labels.contains("SCell")&&!p.labels.contains("SCell 1/2"),"one SCell keeps its own column");
        a.emPhy=null;
        check(!paint(s,6).labels.contains("SCell"),"no column without aggregation");

        L1CellScan cells=new L1CellScan();
        cells.events.lte.add(1000,0,"TAU_Attempt",null);cells.events.lte.add(1100,0,"LTE_RRC_Connection_Reject","#1");
        feed(cells.emVolte,sip(747,true,0,200),99000,-1);
        byte[] b=frame(16837,747,72);put(b,64,2,4);put(b,68,38,4);feed(cells.emVolte,b,99500,-1);
        s.expertEvents=ExpertLteEvents.capture(cells,100000);
        p=paint(s,12);check(p.labels.contains("Events")&&p.labels.contains("TAU_Attempt")&&p.labels.contains("LTE_RRC_Connection_Reject"),"events page");
        p=paint(s,13);check(p.labels.contains("200 OK")&&p.labels.contains("38 ms")&&p.labels.contains("2 ms")&&p.labels.contains("VoLTE"),"VoLTE page");
        s.expertEvents=ExpertLteEvents.capture(cells,120000);
        check(ExpertLte.NA.equals(s.expertEvents.volte(0)[3])&&s.expertEvents.volte(0)[5].contains("↺"),"after the call the values carry their age");
        LteSignal m=new LteSignal("X","",true,LteSignal.NAS,-1,-1,null,new byte[0]);
        check("EMM".equals(m.tag()),"mobility");m.esm=true;check("ESM".equals(m.tag()),"session");
        check("LTE".equals(new LteSignal("X","",true,0x2bf,-1,-1,null,new byte[0]).tag()),"RRC");
    }

    /** Lines the way the modem prints them: the ps_id line before a block is of the other SIM. */
    private static void counters() throws Exception {
        String[] lines={" ps_id = 0, slot_id = 0","[PS 1] Receive m_errc_intrarat_handover_info"," lte handover_success = 54"," lte handover_failure = 13",
            " ps_id = 0, slot_id = 0"," lte handover_success = 99",
            "[SLOT 0] Receive m_emm_ota_event"," lte_attach_total_counter = 11"," lte_attach_success = 10"," lte_tau_total_counter = 50"," lte_tau_success = 49",
            "[PS 0] Receive m_errc_state_change_info_reg"," lte_attach_success = 7","[PS 0] Receive m_xiaomi_user_protrait_network_info"," lte_oos_counter = 6",
            "[SLOT 1] Receive m_ims_rtp_call_state_event_info"," mo_call_rtp_loss = 3"," mt_call_rtp_loss = 0"," call_duration = 10120",
            "[PS 7] Receive m_emm_ota_event"," lte_attach_success = 1"};
        java.io.ByteArrayOutputStream raw=new java.io.ByteArrayOutputStream();
        for(String l:lines) { raw.write(("[CODE DMF]"+l).getBytes("US-ASCII"));raw.write(0); }
        java.io.StringWriter out=new java.io.StringWriter();
        DmfTrace t=new DmfTrace(out);t.dataPs=0;
        t.live(new java.io.ByteArrayInputStream(raw.toByteArray()),()->99000L,(x,f,l,c,ca,av,cm,ul,q,cf,id,sec)->{});
        ModemCounters.Sim a=t.cells.counters.sim(0),b=t.cells.counters.sim(1);
        check(b.value[ModemCounters.HO_OK]==54&&b.value[ModemCounters.HO_FAIL]==13&&a.value[ModemCounters.HO_OK]==RadioState.NONE,"the head names the SIM");
        check(a.value[ModemCounters.ATTACH_OK]==10&&a.value[ModemCounters.TAU]==50&&a.value[ModemCounters.LTE_LOST]==6,"fields of their own block only");
        check(b.value[ModemCounters.CALL_MS]==10120&&b.value[ModemCounters.MO_LOSS]==3&&b.callAt==99000,"call result");
        check(out.toString().contains("{\"source\":\"mtk.live.counter\",\"sim\":2,\"field\":\"handover_success\",\"value\":54,"),"journal");
        RadioState.Snap s=new RadioState.Snap();s.nowMs=100000;s.fromModem=true;s.expertEvents=ExpertLteEvents.capture(t.cells,100000);
        Base p=paint(s,1);check(p.labels.contains("50 / 49")&&p.labels.contains("11 / 10")&&p.labels.contains("6"),"counters of the first SIM");
        check(ExpertLteTest.paint(s,1,1).labels.containsKey("54 / 13")&&ExpertLteTest.paint(s,1,13).labels.containsKey("10.1 с")
            &&ExpertLteTest.paint(s,1,13).labels.containsKey("3 / 0"),"handovers and the call of the second SIM");
    }
    public static void main(String[] args) throws Exception {
        LteEvents turn=new LteEvents();
        for(int i=0;i<7;i++)turn.reconfiguration(1000*i,0,1300,1,-1,-1,"38000, "+(11+i%3),null);
        check(turn.turns(0,7000)==null,"seven are few");
        for(int i=7;i<20;i++)turn.reconfiguration(1000*i,0,1300,1,-1,-1,"38000, "+(11+i%3),null);
        check("38000: 20 за 30 с · PCI 11, 12, 13".equals(turn.turns(0,20000)),"cycling "+turn.turns(0,20000));
        int told=0;for(LteEvents.Event x:turn.of(0))if(x.name.equals("LTE_CA_Cycling"))told++;
        check(told==1&&turn.turns(0,60000)==null&&turn.turns(1,20000)==null,"told once, over later");
        counters();bearer();ims();events();serving();pages();
        System.out.println("VoLTE and events OK");
    }
}
