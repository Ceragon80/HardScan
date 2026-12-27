package dev.hardscan.radio;

import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

public final class ExpertLteTest {
    static final class Painter implements GraphPainter {
        final Map<String, Float> labels = new LinkedHashMap<>();
        final Map<String,String> samples = new HashMap<>();
        public void rect(float l,float t,float r,float b,float radius,int color) {}
        public void line(float x,float y,float x1,float y1,float width,int color) {}
        public void polyline(float[] xy,int n,float w,int c) {}
        public void polygon(float[] xy,int n,int c) {}
        public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
        public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
            float width=measure(s,size,bold);
            float left=align==CENTER?x-width/2:align==RIGHT?x-width:x;
            check(left>=0 && left+width<=321,"overflow: "+s);
            labels.putIfAbsent(s,y);
            return width;
        }
        public void observation(String key,String value,float y) { samples.put(key,value); }
    }
    private static void check(boolean good,String why) { if(!good)throw new AssertionError(why); }
    static Painter paint(RadioState.Snap snap,int slot,int page) {
        Painter p=new Painter();
        ExpertLte.draw(p,snap,null,slot,page,320,1);
        return p;
    }
    /** Android reports carriers without an index; no page may fail on them, nor on any other index. */
    private static void carriers() {
        int[] indexes={-1,0,1,2,7,8,99,Integer.MIN_VALUE,Integer.MAX_VALUE,RadioState.NONE};
        for(int a:indexes)for(int b:indexes)for(int kind=0;kind<4;kind++) {
            RadioState.Snap snap=new RadioState.Snap();snap.nowMs=6000;snap.fromModem=(kind&1)==0;
            RadioState.Sim s=snap.sims[0];s.tech="LTE";s.earfcn=525;s.pci=54;
            for(int index:new int[]{a,b}) {
                RadioState.Carrier c=new RadioState.Carrier();c.index=index;
                if((kind&2)==0) { c.channel=1575;c.pci=56;c.rxPower="-87 / -88 / -90 / -91"; }
                s.carriers.add(c);
            }
            for(int page=0;page<ExpertLte.TITLES.length;page++)
                try { ExpertLte.draw(new Painter(),snap,null,0,page,320,1,900); }
                catch(RuntimeException e) { throw new AssertionError("page "+page+" indexes "+a+" "+b+" kind "+kind,e); }
        }
    }
    private static void cellParams() {
        check(CellParams.roots(12)==10&&CellParams.roots(0)==64&&CellParams.roots(1)==1,"root sequences");
        check(Math.abs(CellParams.radius(12,3)-14.5)<.1&&Math.abs(CellParams.radius(8,3)-5.7)<.1&&CellParams.radius(1,64)<0,"radius "+CellParams.radius(8,3));
        String two=",\"sib2\":{\"preambles\":52,\"powerRampingStepDb\":4,\"preambleInitialTargetDbm\":-110,\"preambleTransMax\":10,\"raResponseWindowSf\":10,\"macContentionResolutionSf\":64,"
            +"\"modificationPeriodCoeff\":8,\"defaultPagingCycleRf\":64,\"nB\":\"T\",\"rootSequenceIndex\":830,\"prachConfigIndex\":6,\"highSpeedFlag\":false,\"zeroCorrelationZone\":12,"
            +"\"prachFreqOffset\":3,\"referenceSignalPowerDbm\":15,\"pB\":1,\"enable64QAM\":true,\"groupHopping\":true,\"sequenceHopping\":false,\"nRbCqi\":2,\"n1PucchAn\":8,\"srs\":\"выкл\","
            +"\"p0NominalPuschDbm\":-96,\"alpha\":\"0.8\",\"p0NominalPucchDbm\":-115}";
        String three=",\"sib3\":{\"qHystDb\":4,\"threshServingLowDb\":10,\"cellReselectionPriority\":5,\"qRxLevMinDbm\":-122,\"tReselectionEutraS\":1,\"sNonIntraSearchDb\":20}";
        String five=",\"sib5\":[{\"earfcn\":300,\"priority\":6,\"threshXHighDb\":14,\"threshXLowDb\":8,\"qRxLevMinDbm\":-124},{\"earfcn\":2900,\"priority\":4,\"threshXHighDb\":14,\"threshXLowDb\":8,\"qRxLevMinDbm\":-124},"
            +"{\"earfcn\":6200,\"priority\":5,\"threshXHighDb\":14,\"threshXLowDb\":8,\"qRxLevMinDbm\":-124,\"qOffsetFreqDb\":2},{\"earfcn\":6300,\"priority\":-1}]";
        String[] si=CellParams.over(CellParams.split(three+five,false),CellParams.split(two,false));
        si=CellParams.over(CellParams.split(",\"barred\":false,\"qRxLevMinDbm\":-124",true),si);
        java.util.Map<String,String> m=new java.util.HashMap<>();
        for(Object o:CellParams.of(si,1300,20))if(o instanceof String[])m.put(((String[])o)[0],((String[])o)[1]);
        String t=m.toString();
        check("≈ 42.8…45.8 дБм · 19…38 Вт".equals(m.get("Мощность порта"))&&"830 … 1 · занято 10".equals(m.get("RSI"))&&"6 · формат 0 · подкадр 1, 6".equals(m.get("PRACH Config")),t);
        check("всегда".equals(m.get("Искать на своей"))&&"RSRP ≤ -104".equals(m.get("Искать на других"))&&"ниже -114 дБм".equals(m.get("Уход на низкий P")),t);
        check("P6 · сосед > -110".equals(m.get("Частота B1 300"))&&"P4 · наша < -114, сосед > -116".equals(m.get("Частота B7 2900"))&&"P5 · сосед лучше на 6 дБ".equals(m.get("Частота B20 6200"))
            &&m.get("Частота B20 6300").contains("не уйдёт")&&"5.12 с".equals(m.get("Обновление SIB")),t);
        check(CellParams.of(null,1300,20).isEmpty()&&CellParams.of(new String[7],1300,20).isEmpty(),"nothing read");
        try { Help.load(new java.io.FileInputStream("assets/help.txt")); } catch(java.io.IOException e) { throw new AssertionError(e); }
        for(String k:m.keySet())check(Help.find("4G",k)!=null,"no explanation: "+k);
    }
    public static void main(String[] args) throws Exception {
        carriers();
        cellParams();
        RadioState.Snap snap=new RadioState.Snap();
        snap.nowMs=6000;
        snap.fromModem=true;
        RadioState.Sim a=snap.sims[0],b=snap.sims[1];
        a.tech=b.tech="LTE";a.earfcn=525;b.earfcn=1575;a.pci=54;b.pci=56;
        a.emMacTa=0;a.emMacTaAt=2000;b.emMacTa=11;b.emMacTaAt=5999;
        a.rsrp=-111;b.rsrp=-105;
        a.dlMbps=0;a.ulMbps=-1;
        a.emPhy=new EmLteScan.Phy(525,54,1,10,3,0,5999,5999,5999);
        a.rxRsrq=new L1CellScan.RxRsrq(-11,-12,525,54,5999,1);
        for(int page:new int[]{0,3}) {
            float usual=ExpertLte.draw(new Painter(),snap,null,0,page,320,1),filled=ExpertLte.draw(new Painter(),snap,null,0,page,320,1,900);
            check(usual<900&&filled<=900&&filled>=898,"the chart fills the screen "+page+" "+usual+" "+filled);
            check(ExpertLte.draw(new Painter(),snap,null,0,page,320,1,300)==usual,"a low screen scrolls "+page);
        }
        check(ExpertLte.draw(new Painter(),snap,null,0,4,320,1,2000)==ExpertLte.draw(new Painter(),snap,null,0,4,320,1),"other pages keep their height");
        check("10".equals(paint(snap,0,6).samples.get("rb_dl")),"RB DL reaches expert page");
        check("3".equals(paint(snap,0,4).samples.get("rb_ul")),"RB UL reaches expert page");
        check("0".equals(paint(snap,0,5).samples.get("pmi0")),"PMI zero reaches expert page");
        check("-11".equals(paint(snap,0,3).samples.get("rsrq_rx0"))&&"-12".equals(paint(snap,0,3).samples.get("rsrq_rx1")),"both distinct RSRQ reach chart");
        check("n/a".equals(paint(snap,1,4).samples.get("rb_ul"))&&"n/a".equals(paint(snap,1,3).samples.get("rsrq_rx0")),"no cross-slot rendering");
        check("10".equals(paint(snap,0,10).samples.get("rb_dl"))
            &&"3".equals(paint(snap,0,10).samples.get("rb_ul"))
            &&"n/a".equals(paint(snap,1,10).samples.get("rb_ul")),"Dedicated Mode shows measured PCell RB by SIM");
        RadioState.Sim android=new RadioState.Sim();
        android.tech="LTE";android.slot=0;android.earfcn=525;android.pci=54;android.bwMHz=10;android.pcellMs=5980;
        snap.metadata[0]=android;
        check("B01 / 10 MHz".equals(paint(snap,0,9).samples.get("cc0_bandwidth"))
            &&"Android".equals(paint(snap,0,9).samples.get("cc0_bandwidth_source"))
            &&UiScreenTrace.accepts("cc0_bandwidth_source","Android"),"authenticated width and source reach display audit");
        check("n/a".equals(paint(snap,1,9).samples.get("cc0_bandwidth_source")),"no cross-SIM bandwidth");
        a.bwMHz=15;
        check("B01 / 15 MHz".equals(paint(snap,0,9).samples.get("cc0_bandwidth")),"modem width wins");
        a.bwMHz=0; a.displaySince=5981;
        check("B01 / n/a".equals(paint(snap,0,9).samples.get("cc0_bandwidth")),"old cell epoch width withheld");
        a.displaySince=0;android.pci=55;
        check("B01 / n/a".equals(paint(snap,0,9).samples.get("cc0_bandwidth")),"other cell width withheld");
        snap.metadata[0]=null;
        for(int page=0;page<ExpertLte.TITLES.length;page++){
            Painter empty=paint(null,0,page),filled=paint(snap,0,page);
            check(empty.labels.containsKey(ExpertLte.TITLES[page]),"missing expert panel "+page);
            check(empty.labels.containsKey("-")&&!empty.labels.containsKey("n/a")&&filled.labels.containsKey("-111 dBm"),"fixed fields "+page);
            check(empty.labels.get("RSRP").equals(filled.labels.get("RSRP")), "layout jumps with input "+page);
            Painter two=paint(snap,1,page);
            check(two.labels.containsKey("-105 dBm")&&!two.labels.containsKey("-111 dBm"),"wrong SIM "+page);
        }
        a.mcsDl=11;a.mcsUntil=6500;a.modDl="16QAM";a.mcsMissing=true;
        check("11 ↺4с".equals(paint(snap,0,6).samples.get("mcs_dl"))&&"16QAM ↺4с".equals(paint(snap,0,4).samples.get("mod_dl")),"missing report preserves last MCS and estimated modulation");
        a.mcsMissing=false;a.mcsUntil=5900;
        check("11 ↺5с".equals(paint(snap,0,6).samples.get("mcs_dl")),"expired MCS is marked historical");
        a.mcsDl=30;
        check("30 повтор ↺5с".equals(paint(snap,0,6).samples.get("mcs_dl")),"MCS 30 is a retransmission, not a good channel");
        check(UiScreenTrace.accepts("mcs_dl","30 повтор ↺5с")&&!UiScreenTrace.accepts("mcs_dl","повтор X"),"retransmission mark in the journal");
        a.mcsDl=11;
        a.displaySince=1550;
        check("n/a".equals(paint(snap,0,6).samples.get("mcs_dl")),"no MCS from earlier cell");
        a.tx=new LteL1Stream.Tx(20,-7,5999,null);
        check("20 dBm".equals(paint(snap,0,4).samples.get("pusch"))&&"-7 dBm".equals(paint(snap,0,4).samples.get("pucch")),"both independently validated UL power readings reach matrix and audit");
        check("n/a".equals(paint(snap,1,4).samples.get("pucch")),"no cross-SIM PUCCH");
        Painter unknownCa=paint(snap,0,9);
        check("n/a".equals(unknownCa.samples.get("ca_configured_count"))
            &&"0".equals(unknownCa.samples.get("ca_receiving_count")),"serving cell without CA config does not prove configured zero");
        a.caConfiguredCount=3;
        int[] channels={0,3250,6338,3623};
        for(int i=0;i<4;i++){
            RadioState.Carrier cc=new RadioState.Carrier();
            cc.index=i;cc.primary=i==0;cc.channel=channels[i];cc.pci=i;cc.configured=true;
            if(i==1) { cc.active=true;cc.measuredUntil=8000; }
            if(i==2) cc.dl[1]=new RadioState.DlRow(5990,0,0,0,3,true);
            if(i==3) cc.dl[0]=new RadioState.DlRow(5990,900,0,0,1,false);
            if(i==0)a.primaryCard=cc;
            a.carriers.add(cc);
        }
        for(int page:new int[]{4,6,9}) {
            Painter matrix=paint(snap,0,page);
            check("0 / 0".equals(matrix.samples.get("cc0_channel")),"valid zero channel and PCI");
            check(matrix.labels.containsKey("DL SCell: настроено 3 · в работе: 1"),"separate configured and receiving counts");
            check(!matrix.samples.containsKey("cc1_channel")&&!matrix.labels.containsKey("SCell 1"),"measured-only SCell hidden");
            check("Настроена".equals(matrix.samples.get("cc2_ca_config"))&&"Приём PDSCH".equals(matrix.samples.get("cc2_ca_rx"))&&"0.00 Mbps".equals(matrix.samples.get("cc2_cw1_bps")),"zero rate with transport blocks");
            check(!matrix.samples.containsKey("cc3_channel")&&!matrix.labels.containsKey("SCell 3"),"unbound SCell hidden");
            check(!paint(snap,1,page).samples.containsKey("cc2_channel"),"no cross-SIM carrier");
        }
        a.carriers.get(1).dl[0]=new RadioState.DlRow(5990,10000,0,0,1,true);
        a.carriers.get(3).errors[0]=new RadioState.DlRow(5990,0,37,0,1,true);
        a.carriers.get(2).errors[1]=new RadioState.DlRow(5990,0,0,0,1,true);
        for(int page:new int[]{4,6,9}) {
            Painter matrix=paint(snap,0,page);
            check(matrix.labels.containsKey("DL SCell: настроено 3 · в работе: 3"),"three receiving SCells");
            check("2670 MHz".equals(matrix.samples.get("cc1_dl_freq"))&&matrix.samples.containsKey("cc3_channel"),"all receiving frequencies shown");
            check("37 %".equals(matrix.samples.get("cc3_cw0_bler")) && "0 %".equals(matrix.samples.get("cc2_cw1_bler"))
                && "n/a".equals(matrix.samples.get("cc1_cw0_bler")),"each CC and CW carries its own BLER, including measured zero");
        }
        for(int i=1;i<=3;i++){
            RadioState.Carrier cc=a.carriers.get(i);
            cc.measuredUntil=6500; cc.observed=5990;
            cc.sinr=10+i; cc.tm=3+i; cc.ri=2; cc.cqi0=5+i; cc.cqi1=8+i;
        }
        Painter dlMatrix=paint(snap,0,6);
        for(int i=1;i<=3;i++) {
            String cc="cc"+i+"_";
            check((10+i+" dB").equals(dlMatrix.samples.get(cc+"sinr"))
                &&Integer.toString(3+i).equals(dlMatrix.samples.get(cc+"tm"))
                &&Integer.toString(5+i).equals(dlMatrix.samples.get(cc+"cqi0"))
                &&Integer.toString(8+i).equals(dlMatrix.samples.get(cc+"cqi1"))
                &&"2".equals(dlMatrix.samples.get(cc+"ri")),"separate detailed metrics for "+cc);
            check(dlMatrix.labels.containsKey(10+i+" dB"),"detailed SINR drawn for "+cc);
        }
        check(!paint(snap,1,6).samples.containsKey("cc3_sinr"),"no detailed SCell on other SIM");
        a.displaySince=5991;
        check(!paint(snap,0,6).samples.containsKey("cc3_sinr"),"no detailed SCell from earlier epoch");
        a.displaySince=1550;
        snap.nowMs=8991;
        for(int page:new int[]{4,6,9}) {
            Painter matrix=paint(snap,0,page);
            check(matrix.labels.containsKey("DL SCell: настроено 3 · в работе: 0")
                &&!matrix.samples.containsKey("cc1_channel")&&!matrix.samples.containsKey("cc2_channel")
                &&!matrix.samples.containsKey("cc3_channel")&&!matrix.samples.containsKey("cc3_sinr"),"expired reception hides only SCell rows");
        }
        snap.nowMs=6000;
        check(UiScreenTrace.accepts("cc3_ca_rx","Приём PDSCH")&&!UiScreenTrace.accepts("cc3_ca_rx","PRIVATE"),"CA diagnostics allowlist");
        b.unassignedDl[0]=new RadioState.DlRow(5550,27352,0,0,14,false);
        b.unassignedDl[1]=new RadioState.DlRow(5550,21448,0,0,3,false);
        b.unassignedDl[2]=new RadioState.DlRow(5550,20000,7,0,2,false);
        for(int page:new int[]{6,9}) {
            Painter recent=paint(snap,1,page);
            check(recent.labels.containsKey("PDSCH · CC0, частота не подтверждена")
                &&"0 %".equals(recent.samples.get("unbound_cc0_cw0_bler"))
                &&"0 %".equals(recent.samples.get("unbound_cc0_cw1_bler"))
                &&"0.03 Mbps".equals(recent.samples.get("unbound_cc0_cw0_bps"))
                &&"0.02 Mbps".equals(recent.samples.get("unbound_cc0_cw1_bps")),"field counts shown without frequency");
            check("n/a".equals(recent.samples.get("cc0_cw0_bler"))
                &&!recent.samples.containsKey("cc1_channel")
                &&!paint(snap,0,page).samples.containsKey("unbound_cc0_cw0_bler"),"no frequency, SCell or SIM reassignment");
        }
        b.unassignedDl[0]=new RadioState.DlRow(5550,27352,0,0,0,false);
        check("n/a".equals(paint(snap,1,9).samples.get("unbound_cc0_cw0_bler")),"no TB cannot display zero BLER");
        b.displaySince=5551;
        check(!paint(snap,1,9).samples.containsKey("unbound_cc0_cw0_bler"),"no fallback from earlier context");
        check(UiScreenTrace.accepts("unbound_cc0_cw0_bler","0 %"),"audit retains unbound zero");
        Painter one=paint(snap,0,7),two=paint(snap,1,7);
        check("0 ↺4с".equals(one.samples.get("ta_em"))&&"11".equals(two.samples.get("ta_em")),"TA age/zero/SIM");
        check("n/a".equals(paint(null,0,7).samples.get("ta_em")),"TA missing not zero");
        check(paint(snap,0,9).labels.containsKey("0.00 Mbps"),"measured zero throughput");
        RadioState.Carrier c=new RadioState.Carrier();
        c.measuredUntil=6500;c.ri=2;c.tm=4;a.primaryCard=c;
        Painter spatial=paint(snap,0,5);
        check(spatial.labels.containsKey("RI (reported)")&&spatial.labels.containsKey("2")&&!spatial.labels.containsKey("Rank 2"),"RI is not actual Rank");
        L1CellScan cells=new L1CellScan();
        java.nio.ByteBuffer f=CaCardTest.frame(IcdScan.CA_MEAS,0).putShort(76,(short)46).putInt(80,200).putShort(244,(short)-105);
        cells.icd.record(f.array(),f.capacity(),5000);
        f=CaCardTest.frame(IcdScan.RRC_STATE,0).put(56,(byte)1).put(57,(byte)4).put(58,(byte)0x20);
        cells.icd.record(f.array(),f.capacity(),5010);
        int[] n=new int[36];
        for(int k=0;k<5;k++) {
            if(k>0)n[k==1?0:1]++;
            cells.icd.dmfRank("lte_dl_frequency_band",1,5100+k*100);cells.icd.dmfRank("rank_indicator",k==1?0:1,5100+k*100);
            for(int i=0;i<36;i++)cells.icd.dmfRank("rank_indicator_cnt_"+i%4,n[i],5100+k*100);
        }
        ExpertLteEvents was=snap.expertEvents;
        snap.expertEvents=ExpertLteEvents.capture(cells,6000);
        for(int page:new int[]{5,6}) {
            Painter use=paint(snap,0,page);
            check("0 %".equals(use.samples.get("rank3_use"))&&"0 %".equals(use.samples.get("rank4_use")),"measured zero share "+page);
            check("n/a".equals(paint(snap,1,page).samples.get("rank3_use")),"no shares from the other SIM");
        }
        Painter use=paint(snap,0,5);
        check("25 %".equals(use.samples.get("rank1_use"))&&"75 %".equals(use.samples.get("rank2_use")),"RI shares");
        check(UiScreenTrace.accepts("rank1_use","25 % ↺4с")&&UiScreenTrace.accepts("rank1_use","<1 %"),"RI shares in the journal");
        snap.expertEvents=was;
        check("n/a".equals(paint(snap,0,5).samples.get("rank1_use")),"no reports is not zero");
        JSONObject event=new JSONObject("{\"source\":\"mtk.live.ui_state\",\"elapsedMs\":1,\"screen\":{\"sim\":1,\"source\":\"modem\",\"pane\":\"lte_cells\",\"values\":{\"ta_em\":{\"shown\":\"n/a\",\"visible\":true},\"private\":{\"shown\":\"123\"}}}}");
        JSONObject values=UiScreenTrace.export(event).getJSONObject("screen").getJSONObject("values");
        check(values.length()==1&&"missing".equals(values.getJSONObject("ta_em").getString("state")),"typed export and n/a");
        System.out.println("PASS 12 LTE panels, 320 dp bounds, two SIMs, TA age and zero, RI separation, audited n/a");
    }
}
