package dev.hardscan.radio;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import org.json.JSONObject;

public final class EmLteScanTest {
    private static void cc(L1CellScan c,int slot,int earfcn,int pci,long at) {
        cc(c,slot,earfcn,pci,at,-98);
    }

    private static void cc(L1CellScan c,int slot,int earfcn,int pci,long at,int rsrp) {
        byte[] bytes=CaCardTest.frame(0x415f,slot).putShort(76,(short)pci)
            .putInt(80,earfcn).putShort(244,(short)rsrp).array();
        c.icd.record(bytes,bytes.length,at);
    }

    private static ByteBuffer report(int earfcn,int pci,int ta,int running) {
        return ByteBuffer.allocate(EmLteScan.SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0,(EmLteScan.SIZE<<8)|0x13).putInt(16,101).putInt(20,16715).putInt(24,3712)
            .putInt(56,245).put(3272,(byte)running).putInt(3276,ta).putShort(3292,(short)earfcn).putInt(3296,pci);
    }

    private static byte[] transport(byte[] b,int at,int n) {
        return ByteBuffer.allocate(n+16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x10efcaac).putInt(n).putInt(0x10).putInt(0x10efcaac^0x10^n).put(b,at,n).array();
    }

    private static void send(L1CellScan c,ByteBuffer r,long now) throws IOException {
        byte[] b=r.array();
        // Entire diagnostic record can cross an outer DMF block and read boundary.
        for(int at=0;at<b.length;at+=347)
            for(byte x:transport(b,at,Math.min(347,b.length-at))) c.accept(x&255,now,null);
    }

    private static void check(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }

    private static void ca(L1CellScan c,int channel,int pci,long at) {
        byte[] bytes=CaCardTest.frame(IcdScan.CA_CONFIG,0).put(59,(byte)1)
            .putInt(60,channel).putShort(64,(short)pci)
            .putInt(76,3250).putShort(80,(short)351).putInt(96,1).array();
        c.icd.record(bytes,bytes.length,at);
    }

    private static void secondaryCarrierRefresh() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000); cc(c,1,3048,340,1000);
        send(c,report(525,54,7,1),1010);
        check(RadioState.update(c,null,0,1100).sims[0].emMacTa==7,"before CA update");
        ca(c,525,54,1500);
        RadioState.Sim retained=RadioState.update(c,null,0,4200).sims[0];
        check(retained.emMacTa==7 && retained.emMacTaAt==1010,"SCell reconfiguration must not erase or refresh TA for the unchanged PCell");
        send(c,report(525,54,9,1),4201);
        RadioState.Snap notReassigned=RadioState.update(c,null,0,4202);
        check(notReassigned.sims[0].emMacTa==7 && notReassigned.unassignedEmTa!=null &&
              notReassigned.unassignedEmTa.ta==9,"retaining confirmed history must not loosen attribution for new TA");
        ca(c,525,55,4300);
        check(RadioState.update(c,null,0,4301).sims[0].emMacTa==RadioState.NONE,"CA with a different PCell must invalidate the old TA");
    }

    private static void incompleteCarrierReport() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000); cc(c,1,1575,56,1000);
        send(c,report(1575,56,11,1),1010);
        cc(c,1,1575,56,2000,-255);
        RadioState.Sim held=RadioState.update(c,null,0,2100).sims[1];
        check(held.emMacTa==11 && held.emMacTaAt==1010,"same PCell without RSRP preserves previously verified TA");
        send(c,report(1575,56,10,1),2200);
        RadioState.Sim refreshed=RadioState.update(c,null,0,2300).sims[1];
        check(refreshed.emMacTa==10 && refreshed.emMacTaAt==2200,"fresh matching PCell evidence can still bind direct TA");
        cc(c,1,1575,56,5100,-255); cc(c,0,525,54,5200);
        send(c,report(1575,56,9,1),5250);
        RadioState.Snap stale=RadioState.update(c,null,0,5300);
        check(stale.sims[1].emMacTaAt==2200 && stale.unassignedEmTa.ta==9,"old signal evidence cannot bind a new TA");
        cc(c,1,1575,57,5400,-255);
        check(RadioState.update(c,null,0,5500).sims[1].emMacTa==RadioState.NONE,"unmeasured changed PCell must not retain old TA");
        cc(c,1,1575,56,5600,-255);
        send(c,report(1575,56,11,1),5700);
        check(RadioState.update(c,null,0,5800).sims[1].emMacTa==RadioState.NONE,"return to a reused PCI needs new confirmation");
    }

    private static ByteBuffer phy(int earfcn,int pci,int dl,int ul,int pmi,boolean active) {
        return ByteBuffer.allocate(2128).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0,(2128<<8)|0x13).putInt(16,101).putInt(20,16735).putInt(24,2076).putInt(56,249)
            .put(60,(byte)1).put(61,(byte)1).putShort(72,(short)pci).putInt(76,earfcn)
            .putShort(270,(short)dl).putShort(272,(short)(active?1:0)).put(301,(byte)pmi)
            .putShort(1206,(short)ul).putShort(1208,(short)(active?1:0));
    }
    /** Values of real frames: UL MCS 15, 16QAM, 41 repeats of 91; a two-codeword DL block; two ports without traffic. */
    private static void phyDetails() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);cc(c,1,1575,56,1020);
        send(c,phy(525,54,0,0,255,false).put(61,(byte)0).put(65,(byte)2),1030);
        EmLteScan.Phy a=RadioState.update(c,null,0,1040).sims[0].emPhy;
        check(a.ports==2&&a.dlRb==RadioState.NONE&&a.ulMcs==RadioState.NONE&&a.ulRetx==RadioState.NONE,"ports without traffic");
        send(c,phy(525,54,6,3,0,true).put(65,(byte)2).put(276,(byte)1).put(277,(byte)3)
            .putShort(1204,(short)15).putShort(1208,(short)91).putShort(1212,(short)45).putShort(1298,(short)41).put(1216,(byte)2),1050);
        a=RadioState.update(c,null,0,1060).sims[0].emPhy;
        check(a.mod0==1&&a.mod1==3&&a.ulMcs==15&&a.ulMod==2&&a.ulBlocks==91&&a.ulRetx==41,"DL modulation and UL block report");
        send(c,phy(525,54,0,0,255,false).put(65,(byte)0),1070);
        a=RadioState.update(c,null,0,1080).sims[0].emPhy;
        check(a.ulMcs==15&&a.ulAt==1050&&a.ports==2&&a.portsAt==1050,"idle report must not refresh or erase");
        send(c,phy(525,54,6,3,0,true).put(276,(byte)255).put(277,(byte)255)
            .putShort(1204,(short)-1).putShort(1208,(short)10).putShort(1212,(short)90).putShort(1298,(short)1).put(1216,(byte)4),1090);
        a=RadioState.update(c,null,0,1095).sims[0].emPhy;
        check(a.mod0==RadioState.NONE&&a.ulMcs==RadioState.NONE&&a.ulRetx==RadioState.NONE,"sentinels and a ratio that disagrees");
        check(a.ulMod==4&&EmLteScan.modulation(5)==null&&EmLteScan.modulation(4).equals("256QAM")&&EmLteScan.modulation(3).equals("64QAM"),"unconfirmed code is not named");
        check(RadioState.update(c,null,0,1095).sims[1].emPhy==null,"other SIM untouched");
        for(String[] v:new String[][]{{"mcs_ul","15 ↺12с"},{"mod_ul","16QAM"},{"ul_retx","45.1 %"},{"enb_tx","2"},{"mod_cw1","64QAM"}})
            check(UiScreenTrace.accepts(v[0],v[1]),v[0]);
    }

    /** Offset 8 names the SIM: data must appear while the other SIM is in 2G, and never on the other SIM. */
    private static void namedSim() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,200,46,1000);                                   // SIM1 has no LTE at all
        send(c,phy(200,46,7,3,0,true).putShort(1204,(short)10),1010);
        check(RadioState.update(c,null,1,1020).sims[1].emPhy==null,"without a name both SIMs are still required");
        send(c,phy(200,46,7,3,0,true).putInt(8,7),1021);
        check(RadioState.update(c,null,1,1025).sims[1].emPhy==null,"an unknown module is not a SIM");
        send(c,report(200,46,8,1).putInt(8,714),1026);
        check(RadioState.update(c,null,1,1027).sims[1].emMacTa==8,"the MAC frame names its SIM itself");
        c=new L1CellScan();
        cc(c,1,200,46,1000);
        send(c,phy(200,46,7,3,0,true).putInt(8,774),1030);
        RadioState.Snap s=RadioState.update(c,null,1,1040);
        check(s.sims[0].emPhy==null&&s.sims[1].emPhy==null,"SIM1 frame cannot be shown on SIM2");
        c=new L1CellScan();
        cc(c,1,200,46,1000);
        send(c,phy(200,46,7,3,0,true).putInt(8,775).putShort(1204,(short)10),1050);
        send(c,report(200,46,9,1).putInt(8,714),1051);
        s=RadioState.update(c,null,1,1060);
        check(s.sims[1].emPhy.dlRb==7&&s.sims[1].emPhy.ulMcs==10&&s.sims[1].emMacTa==9&&s.sims[0].emPhy==null,"named SIM2");
        send(c,phy(200,47,50,50,0,true).putInt(8,775),1070);
        check(RadioState.update(c,null,1,1080).sims[1].emPhy.dlRb==7,"another cell of the same SIM is not mixed in");
        cc(c,0,200,46,1090);
        send(c,phy(200,46,20,4,0,true).putInt(8,774),1100);
        s=RadioState.update(c,null,1,1110);
        check(s.sims[0].emPhy.dlRb==20&&s.sims[1].emPhy.dlRb==7,"both SIMs on one cell are told apart");
        send(c,report(200,46,11,1).putInt(8,714),1112);
        check(RadioState.update(c,null,1,1115).sims[1].emMacTa==11,"MAC frame of SIM2 while both SIMs share the cell");
        cc(c,1,200,48,1120);
        check(RadioState.update(c,null,1,1130).sims[1].emPhy==null,"cell change still clears");
    }

    /** Second DL and UL carrier at the steps of the real frame; numbers of a field frame of 22.12.2026. */
    private static ByteBuffer aggregated(boolean traffic) {
        ByteBuffer b=phy(3048,432,69,5,0,true).putInt(8,775).put(60,(byte)2).put(61,(byte)2)
            .put(65,(byte)2).put(66,(byte)200).put(67,(byte)200).putInt(80,21048)
            .put(97,(byte)2).put(98,(byte)200).put(99,(byte)200).put(103,(byte)1)
            .putShort(104,(short)432).putInt(108,2850).putInt(112,20850)
            .putInt(256,4746694).putInt(260,2253281).putInt(264,2493413).putShort(272,(short)1255).putShort(274,(short)8)
            .put(276,(byte)3).put(277,(byte)3).put(299,(byte)15).put(300,(byte)15).putShort(324,(short)8).putShort(326,(short)9)
            .put(490,(byte)1).putShort(440,(short)4).putShort(442,(short)12).putShort(444,(short)11).putShort(446,(short)2)
            .put(491,(byte)255).put(492,(byte)255).put(468,(byte)255).put(469,(byte)255)
            .putInt(1200,14070).putShort(1204,(short)9).putShort(1208,(short)120).putShort(1212,(short)18).putShort(1298,(short)22).put(1216,(byte)1);
        if(traffic) b.putInt(448,4988643).putInt(452,2703435).putInt(456,2285208).putShort(462,(short)52).putShort(464,(short)1786)
            .putShort(466,(short)9).put(468,(byte)3).put(469,(byte)4).put(491,(byte)25).put(492,(byte)23)
            .putShort(516,(short)8).putShort(518,(short)9)
            .putInt(1444,49994).putShort(1448,(short)7).putShort(1450,(short)19).putShort(1452,(short)157).putShort(1456,(short)5)
            .put(1460,(byte)1).putShort(1542,(short)9);
        return b;
    }
    private static void aggregatedConfig(L1CellScan c,int pcell,long at) {
        byte[] bytes=CaCardTest.frame(IcdScan.CA_CONFIG,1).put(59,(byte)1).putInt(60,pcell).putShort(64,(short)432)
            .putInt(76,2850).putShort(80,(short)432).putInt(96,1).array();
        c.icd.record(bytes,bytes.length,at);
    }
    private static int rows(RadioState.Snap s,String mark) {
        int[] n={0};
        GraphPainter p=(GraphPainter)java.lang.reflect.Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{ if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text")&&mark.equals(args[0]))n[0]++;return m.getReturnType()==float.class?0f:null; });
        ExpertLte.draw(p,s,null,1,9,320,1);
        return n[0];
    }
    private static ByteBuffer power(ByteBuffer b,int k,int prach,int pucch,int pusch,int srs,int phr) {
        int u=1184+244*k;
        return b.putShort(u,(short)prach).putShort(u+2,(short)pucch).putShort(u+4,(short)pusch).putShort(u+6,(short)srs)
            .putShort(u+8,(short)1).putShort(u+10,(short)phr);
    }
    /** Heads of the uplink blocks as in field frames of 22 and 23.12.2026. */
    private static void powers() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true),1010);
        EmLteScan.Cc[] cc=RadioState.update(c,null,1,1020).sims[1].emPhy.cc;
        check(cc[0].pusch.dbm==RadioState.NONE&&cc[0].phr.dbm==RadioState.NONE&&c.em.prach(1,0)==null,"an unfilled head is not 0 dBm");
        send(c,power(power(aggregated(true),0,-50,9,22,23,4),1,-50,-50,23,21,0),1100);
        RadioState.Snap s=RadioState.update(c,null,1,1110);
        cc=s.sims[1].emPhy.cc;
        check(cc[0].pusch.dbm==22&&cc[0].pucch.dbm==9&&cc[0].srs.dbm==23&&cc[0].phr.dbm==4,"PCell power");
        check(cc[1].pusch.dbm==23&&cc[1].srs.dbm==21&&cc[1].pucch.dbm==RadioState.NONE&&cc[1].phr.dbm==RadioState.NONE,"SCell power");
        check(c.em.prach(1,0)==null,"-50 is silence, not a preamble");
        ExpertLteTest.Painter p=ExpertLteTest.paint(s,1,4);
        for(String[] v:new String[][]{{"cc0_ul_pusch","22 dBm"},{"cc1_ul_pusch","23 dBm"},{"pucch","9 dBm"},{"cc1_ul_srs","21 dBm"},{"cc0_ul_phr","4 dB"},{"cc1_ul_phr","n/a"}}) {
            check(v[1].equals(p.samples.get(v[0])),v[0]+" "+p.samples.get(v[0]));
            check(UiScreenTrace.accepts(v[0],v[1]),"journal "+v[0]);
        }
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        check(out.toString().contains("\"puschDbm\":23,\"srsDbm\":21"),"journal "+out);
        // The SCell sent no block: its PUSCH number is only calculated, the last real one keeps its age.
        send(c,power(power(aggregated(false),0,-50,9,-50,-50,0),1,-50,-50,17,-50,0),5200);
        cc=RadioState.update(c,null,1,5210).sims[1].emPhy.cc;
        check(cc[1].pusch.dbm==23&&cc[1].pusch.at==1100&&cc[0].pusch.dbm==22&&cc[0].pusch.at==1100&&cc[0].phr.at==1100,"silence keeps the old value and its time");
        // PRACH: last preamble of this SIM on this cell.
        c=new L1CellScan();
        cc(c,0,525,54,1000);
        send(c,power(phy(525,54,6,3,0,true).putInt(8,774),0,16,5,23,-50,-3),1010);
        check(c.em.prach(0,0).dbm==16&&c.em.prach(1,0)==null&&c.em.prach(0,1011)==null,"PRACH power");
        String[] r=RadioState.update(c,null,0,1020).expertEvents.rach(0);
        check(r[5].equals("16 dBm")&&r[4].equals("n/a"),"several preambles or unknown: current only "+r[4]+r[5]);
        send(c,power(phy(525,55,6,3,0,true).putInt(8,774),0,-50,5,23,-50,-3),1100);
        check(c.em.prach(0,0)==null,"another cell");
    }
    private static void hopping() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true),1010);
        ExpertLteTest.Painter p=ExpertLteTest.paint(RadioState.update(c,null,1,1020),1,4);
        check("Off".equals(p.samples.get("cc0_ul_hopping"))&&"Off".equals(p.samples.get("cc1_ul_hopping")),"hopping off "+p.samples);
        send(c,aggregated(true).put(1236,(byte)1).put(1480,(byte)23),1100);
        p=ExpertLteTest.paint(RadioState.update(c,null,1,1110),1,4);
        check("On".equals(p.samples.get("cc0_ul_hopping"))&&"n/a".equals(p.samples.get("cc1_ul_hopping")),"on, and a value that is not a flag");
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        check(out.toString().contains("\"ulHopping\":1"),"journal "+out);
        for(int k=0;k<2;k++)for(String v:new String[]{"Off","On","Off ↺12с","n/a"})check(UiScreenTrace.accepts("cc"+k+"_ul_hopping",v),"journal "+v);
        // Without uplink blocks the byte says nothing.
        c=new L1CellScan();
        cc(c,0,525,54,1000);
        send(c,phy(525,54,6,0,0,false).putInt(8,774).put(65,(byte)2),1010);
        check(RadioState.update(c,null,0,1020).sims[0].emPhy.cc[0].ulHop==RadioState.NONE,"no transmission");
    }
    /** Fields named by the modem's own layout; numbers of a field frame with two carriers. */
    private static void namedFields() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        ByteBuffer b=aggregated(true).putShort(240,(short)-95).put(412,(byte)109).putShort(296,(short)773).putShort(330,(short)99)
            .putShort(304,(short)55).putShort(306,(short)587).putShort(308,(short)362).putShort(310,(short)554)
            .putShort(432,(short)-114).put(604,(byte)131).putShort(488,(short)821).putShort(522,(short)100);
        send(c,power(b,0,-50,9,22,23,4).putShort(1192,(short)2),1010);
        RadioState.Snap s=RadioState.update(c,null,1,1020);
        check(s.sims[1].emPhy.cc[0].pusch.dbm==22,"uplink TM2 has power too");
        ExpertLteTest.Painter p=ExpertLteTest.paint(s,1,6);
        for(String[] v:new String[][]{{"cc0_two_cw","99 %"},{"cc1_two_cw","100 %"},{"cc0_pdcch_cce","4/38/23/36"},{"cc1_pdcch_cce","n/a"},{"cc0_path_loss","109 dB"},{"cc1_path_loss","131 dB"}}) {
            check(v[1].equals(p.samples.get(v[0])),v[0]+" "+p.samples.get(v[0]));
            check(UiScreenTrace.accepts(v[0],v[1]),"journal "+v[0]);
        }
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        check(out.toString().contains("\"twoCodewordPct\":99")&&out.toString().contains("\"cce\":[55,587,362,554]")&&out.toString().contains("\"pathLossDb\":131"),"journal "+out);
        // An idle SIM: 37 dBm in place of the power of SIB2. A floor of -140 is no level.
        for(int[] v:new int[][]{{-95,132},{-140,152}}) {
            c=new L1CellScan();cc(c,1,3048,432,1000);b=aggregated(true).putShort(240,(short)v[0]).put(412,(byte)v[1]);send(c,b,1010);
            check(RadioState.update(c,null,1,1020).sims[1].emPhy.cc[0].pathLoss==RadioState.NONE,"not a loss "+v[1]);
        }
        // Reference power not read yet: RSRP with the sign changed is not a loss.
        c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true).putShort(240,(short)-95).put(412,(byte)95),1010);
        check(RadioState.update(c,null,1,1020).sims[1].emPhy.cc[0].pathLoss==RadioState.NONE,"no reference power");
        // RA-RNTI is reported only while the access runs.
        c=new L1CellScan();
        cc(c,0,525,54,1000);
        send(c,access(525,54,713,41000000,1,2,2,0,17,17,21,30).putInt(3416,7),1010);
        send(c,access(525,54,713,41000000,1,0,2,33,17,17,21,30),1500);
        check("7".equals(RadioState.update(c,null,0,1510).expertEvents.rach(0)[3]),"RA-RNTI of this access");
        send(c,access(525,54,713,42000000,1,0,2,33,17,17,21,30),2500);
        check(!"7".equals(RadioState.update(c,null,0,2510).expertEvents.rach(0)[3]),"not carried to the next one");
    }
    /** 16680; the identity is made up. */
    private static ByteBuffer cell(int module,int valid,int earfcn,int pci,int eci,int tac,int networks) {
        return ByteBuffer.allocate(136).order(ByteOrder.LITTLE_ENDIAN).putInt(0,(136<<8)|0x13).putInt(8,module).putInt(16,101).putInt(20,16680)
            .putInt(24,84).putInt(56,334).put(60,(byte)valid).putInt(64,earfcn).putInt(68,earfcn+18000).putShort(72,(short)pci).putInt(76,eci)
            .putShort(80,(short)tac).putShort(82,(short)150).putShort(84,(short)150).put(96,(byte)networks)
            .put(97,(byte)0).put(98,(byte)0).put(99,(byte)1).put(100,(byte)0).put(101,(byte)1).put(102,(byte)15);
    }
    private static void servingCell() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);cc(c,1,1575,56,1000);
        send(c,cell(723,1,1575,56,0x123456,0x4321,1),1010);
        RadioState.Sim[] s=RadioState.update(c,null,1,1020).sims;
        check(s[1].eci==0x123456&&s[1].tac==0x4321&&"001 01".equals(s[1].networkCode)&&s[1].bwMHz==15&&s[1].ulBwMHz==15,"SIM2 by its module "+s[1].eci+" "+s[1].tac+" "+s[1].networkCode+" "+s[1].bwMHz);
        check(s[0].eci==RadioState.NONE&&s[0].tac==RadioState.NONE,"SIM1 untouched");
        send(c,cell(722,1,525,55,0x123457,0x4321,2),1030);
        check(RadioState.update(c,null,0,1040).sims[0].eci==RadioState.NONE,"another cell than the measured one");
        send(c,cell(722,1,525,54,0x123457,0x4321,2),1050);
        s=RadioState.update(c,null,0,1060).sims;
        check(s[0].eci==0x123457&&s[0].networkCode==null,"several networks: not guessed");
        // Handover without 16680, and back: the old identity must not return.
        send(c,phy(700,9,6,3,0,true).putInt(8,774),1070);
        check(RadioState.update(c,null,0,1080).sims[0].eci==0x123457,"a late report of the cell before");
        send(c,phy(700,9,6,3,0,true).putInt(8,774),3000);
        cc(c,0,525,54,3010);
        check(RadioState.update(c,null,0,3020).sims[0].eci==RadioState.NONE,"left the cell");
        send(c,cell(723,0,0,0,0,0,0),3030);
        check(c.em.serving(1,1575,56,0)==null,"no serving cell any more");
        send(c,cell(723,1,1575,56,0,0x4321,1),3040);
        check(c.em.serving(1,1575,56,0)==null,"no identity");
    }
    /** 16794: TAC is big endian, the digits are swapped in pairs; the identity is made up. */
    private static ByteBuffer rac(int module,int rat,int eci,int tac) {
        return ByteBuffer.allocate(100).order(ByteOrder.LITTLE_ENDIAN).putInt(0,(100<<8)|0x13).putInt(8,module).putInt(16,101).putInt(20,16794)
            .putInt(24,48).putInt(56,251).put(71,(byte)0).put(72,(byte)0).put(73,(byte)15).put(74,(byte)1).put(75,(byte)2).put(76,(byte)0)
            .put(80,(byte)(tac>>8)).put(81,(byte)tac).putLong(84,eci).put(92,(byte)rat);
    }
    private static void registration() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);cc(c,1,1575,56,1000);
        send(c,rac(243,4,0x123456,0x4321),1040);
        check(RadioState.update(c,null,0,1100).sims[0].eci==RadioState.NONE,"right after a cell change it may be the cell before");
        cc(c,0,525,54,2500);cc(c,1,1575,56,2500);
        send(c,rac(243,4,0x123456,0x4321),2510);
        RadioState.Sim[] s=RadioState.update(c,null,0,2520).sims;
        check(s[0].eci==0x123456&&s[0].tac==0x4321&&"001 02".equals(s[0].servingCode),"registration "+s[0].eci+" "+s[0].tac+" "+s[0].servingCode);
        check(s[1].eci==RadioState.NONE,"SIM2 untouched");
        send(c,cell(722,1,525,54,0x123457,0x4321,2),2530);
        s=RadioState.update(c,null,0,2540).sims;
        check(s[0].eci==0x123457&&s[0].servingCode==null,"the source that names the cell wins");
        send(c,rac(243,2,0x123457,0x4321),2550);
        check(c.em.rac(0,525,54,0)==null,"not LTE");
        send(c,rac(243,4,0x123457,0x4321),2560);
        cc(c,0,525,55,2600);
        check(RadioState.update(c,null,0,2610).sims[0].eci==RadioState.NONE,"a new cell drops the old identity");
        cc(c,0,525,55,4000);
        send(c,rac(243,4,0x123457,0x4321),4010);
        check(RadioState.update(c,null,0,4020).sims[0].eci==RadioState.NONE,"identity known for another cell");
    }
    private static ByteBuffer requests(int raised,int sent,int ok,int failed) {
        return report(3048,432,9,1).putInt(8,714).put(3262,(byte)1).put(3263,(byte)20)
            .putInt(3572,raised).putInt(3576,sent).putInt(3580,ok).putInt(3584,failed);
    }
    private static void schedulingRequests() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,requests(8655,11584,8363,270),1010);
        send(c,requests(8659,11650,8366,271),1500);
        ExpertLteTest.Painter p=ExpertLteTest.paint(RadioState.update(c,null,1,1510),1,4);
        check("4 / 3 / 1".equals(p.samples.get("sr_counts"))&&"16.5".equals(p.samples.get("sr_tx"))
            &&"20 мс".equals(p.samples.get("sr_period"))&&"1".equals(p.samples.get("sr_failed")),"SR "+p.samples);
        for(String[] v:new String[][]{{"sr_counts","4 / 3 / 1"},{"sr_tx","16.5"},{"sr_period","20 мс"},{"sr_failed","1"}})
            check(UiScreenTrace.accepts(v[0],v[1]),"journal "+v[0]);
        send(c,requests(2,2,2,0),2000);
        check(c.em.mac(1).srFailed==1&&c.em.mac(1).sr[0]==0,"counters started anew");
        cc(c,1,3048,433,2100);
        p=ExpertLteTest.paint(RadioState.update(c,null,1,2110),1,4);
        check("n/a".equals(p.samples.get("sr_counts")),"another cell");
    }
    private static ByteBuffer accesses(int begun,int ok,int preambles,int answers,int sum,int mean,int max) {
        return requests(1,1,1,0).putInt(3300,begun).putInt(3324,ok).putInt(3304,preambles).putInt(3308,answers)
            .putInt(3252,sum).putInt(3240,mean).putInt(3244,max);
    }
    private static void counters() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,accesses(500,400,900,600,0,0,0),1010);
        check(c.em.mac(1).accesses[0]==0&&c.em.mac(1).wait==RadioState.NONE,"the past is not counted");
        send(c,accesses(503,402,907,604,90,30,45),1500);
        EmLteScan.Mac m=c.em.mac(1);
        check(java.util.Arrays.equals(m.accesses,new int[]{3,2,7,4})&&m.wait==30&&m.waitMax==45,"accesses and buffer");
        ExpertLteTest.Painter p=ExpertLteTest.paint(RadioState.update(c,null,1,1510),1,9);
        check("30 / 45 мс".equals(p.samples.get("pdcp_ul_wait")),"buffer on the screen "+p.samples.get("pdcp_ul_wait"));
        send(c,accesses(503,402,907,604,90,60,45),1600);
        check(c.em.mac(1).wait==30,"a mean above the greatest is not taken");
        send(c,accesses(1,1,1,1,0,0,0),2000);
        check(c.em.mac(1).accesses[0]==0,"counters started anew");
    }
    /** Packets thrown away by the discard timer: over a new connection, without the past and without a leftover. */
    private static void thrown() throws IOException {
        L1CellScan c=new L1CellScan();cc(c,1,3048,432,1000);
        int[][] steps={{300,88,1000,2,0},{300,152,2000,4,64},{300,0,2300,4,64},{300,12,2400,4,76},{0,1,2400,4,76},{300,14,2401,5,78}};
        long t=1010;
        for(int[] x:steps) {
            send(c,accesses(500,400,900,600,0,0,0).putInt(1848,x[0]).putInt(1748,x[1]).putInt(2056,x[1]).putInt(3620,x[2]).putInt(3640,x[3]),t+=500);
            check(c.em.mac(1).thrown==x[4],"thrown "+x[1]+": "+c.em.mac(1).thrown);
        }
        EmLteScan.Mac m=c.em.mac(1);check(m.thrownTimer==300&&m.timed&&m.blocks[0]==1401&&m.blocks[1]==3,"timer and blocks "+m.blocks[0]+" "+m.blocks[1]);
        ExpertLteTest.Painter p=ExpertLteTest.paint(RadioState.update(c,null,1,(int)t+10),1,9);
        check(p.labels.toString().contains("78 пак. · не ушли за 300 мс")&&p.labels.toString().contains("3 из 1401"),"on the screen "+p.labels.keySet());
        send(c,accesses(500,400,900,600,0,0,0).putInt(1848,300).putInt(1748,90).putInt(2056,91),t+500);check(c.em.mac(1).thrown==78,"two counters disagree");
    }
    /** The screen is closed for 19 s while the reader goes on; power comes from the EM frame. */
    private static void chartHistory() throws IOException {
        RadioState.reset();
        L1CellScan c=new L1CellScan();
        RadioState.Snap last=null;
        for(int t=1000;t<=31000;t+=1000) {
            cc(c,0,700,9,t);
            send(c,phy(700,9,6,3,0,true).putInt(8,774).putShort(1188,(short)11).putShort(1192,(short)1),t+10);
            last=RadioState.update(c,null,0,t+20);
            if(t<9000||t>28000)RadioState.merge(last,null,0,t+30);
        }
        java.util.List<RadioState.Point> h=RadioState.merge(last,null,0,31040).history[0];
        check(h.size()==31,"points "+h.size());
        for(int i=1;i<h.size();i++)check(h.get(i).ms-h.get(i-1).ms==1000&&h.get(i).rf[0]!=RadioState.NONE,"no gap");
        check(h.get(30).rf[6]==11,"PUSCH power "+h.get(30).rf[6]);
        RadioState.reset();
    }
    private static ByteBuffer counters(int module,int nack,int ack,int hoStart,int hoEnd,int sum,int count,int on,int active) {
        return report(3048,432,9,1).putInt(8,module).putInt(3508,nack).putInt(3512,ack).putInt(3552,ack/2).putInt(3596,hoStart).putInt(3604,hoEnd)
            .putInt(3724,sum).putInt(3732,count).putInt(3740,on).putInt(3748,active);
    }
    /** Stamps and sums as in field frames of 22.12.2026. */
    private static void macCounters() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true),1010);
        send(c,counters(714,100,1000,12722114,12722133,76024736,22,12713994,50322),1020);
        ExpertLteTest.Painter p=ExpertLteTest.paint(RadioState.update(c,null,1,1030),1,1);
        check("n/a".equals(p.samples.get("handover_ms")),"the first frame tells of the past");
        send(c,counters(714,110,1040,12722623,12722133,76024736,22,12713994,50322),1500);
        check(c.em.mac(1).handover==RadioState.NONE,"still running");
        send(c,counters(714,120,1080,12722623,12722640,76031438,23,12729409,50322),2000);
        send(c,aggregated(true),2010);
        RadioState.Snap s=RadioState.update(c,null,1,2020);
        p=ExpertLteTest.paint(s,1,1);
        check("17 мс".equals(p.samples.get("handover_ms")),"handover "+p.samples.get("handover_ms"));
        p=ExpertLteTest.paint(s,1,4);
        check("20.0 %".equals(p.samples.get("cc0_phich_nack"))&&"80 / 20".equals(p.samples.get("cc0_phich_counts"))&&"40 / 0".equals(p.samples.get("cc1_phich_counts")),"PHICH "+p.samples);
        p=ExpertLteTest.paint(s,1,6);
        check("6702 мс".equals(p.samples.get("scell_activation"))&&"1".equals(p.samples.get("scell_count"))&&"n/a".equals(p.samples.get("scell_active")),"SCell activation "+p.samples.get("scell_activation"));
        for(String[] v:new String[][]{{"handover_ms","17 мс"},{"handover_ms","17 мс ↺12с"},{"cc0_phich_nack","20.0 %"},{"cc1_phich_counts","40 / 0"},{"scell_activation","6702 мс"},{"scell_active","14.5 с"},{"scell_count","1"}})
            check(UiScreenTrace.accepts(v[0],v[1]),"journal "+v[0]+" "+v[1]);
        // Active again without a new configuration: the sum grows by the clock itself.
        send(c,counters(714,120,1080,12722623,12722640,76031438+12746555,24,12746555,64802),2500);
        check(c.em.mac(1).scellDelay==6702&&c.em.mac(1).scellCount==2&&c.em.mac(1).scellActive==14480,"reactivation");
        send(c,counters(714,5,3,12722623,12722640,76031438,24,12746555,64802),2600);
        check(c.em.mac(1).phich[0]==0&&c.em.mac(1).phich[1]==0&&c.em.mac(0)==null,"counters started anew; other SIM untouched");
    }
    private static void image(java.io.ByteArrayOutputStream to,String name,byte[] data,boolean extended) throws IOException {
        ByteBuffer h=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).putInt(0,0x58881688).putInt(4,data.length);
        for(int i=0;i<name.length();i++)h.put(8+i,(byte)name.charAt(i));
        if(extended)h.putInt(48,0x58891689).putInt(52,512).putInt(68,64);
        to.write(h.array());to.write(data);
        int align=extended?64:16;
        to.write(new byte[(align-data.length%align)%align]);
    }
    /** The table of EM fields is taken from the modem partition by the name of its image. */
    private static void layout() throws IOException {
        java.io.ByteArrayOutputStream part=new java.io.ByteArrayOutputStream(),out=new java.io.ByteArrayOutputStream();
        StringBuilder seen=new StringBuilder();
        image(part,"md1rom",new byte[1001],true);
        // Unknown padding and a stray magic number between images.
        part.write(new byte[]{1,2,3,(byte)0x88,0x16,(byte)0x88,0x58,0,0,0,0,0,9});
        image(part,"cert1",new byte[33],false);part.write(new byte[5000]);
        byte[] text=new byte[70000];
        for(int i=0;i<text.length;i++)text[i]=(byte)(i*7);
        image(part,ModemLayout.NAME,text,true);
        byte[] all=part.toByteArray();
        check(ModemLayout.extract(new java.io.ByteArrayInputStream(all),ModemLayout.NAME,out,seen)&&java.util.Arrays.equals(text,out.toByteArray()),"image by name "+seen);
        check(seen.toString().startsWith("0 md1rom 1001\n")&&seen.toString().contains(" cert1 33\n"),"images seen "+seen);
        out.reset();
        check(!ModemLayout.extract(new java.io.ByteArrayInputStream(all),"md1_other",out,seen)&&out.size()==0,"no such image");
        check(seen.toString().endsWith("прочитано байт: "+all.length+"\n"),"all of it was read "+seen+all.length);
        check(!ModemLayout.extract(new java.io.ByteArrayInputStream(new byte[0]),ModemLayout.NAME,out,seen),"no root: empty stream");
        boolean cut=false;
        try { ModemLayout.extract(new java.io.ByteArrayInputStream(all,0,all.length-9000),ModemLayout.NAME,out,seen); } catch(IOException e) { cut=true; }
        check(cut,"a cut image is an error, not a file");
        // The dictionary copy: the newest of two, behind a link, next to the debug file that is not it.
        java.nio.file.Path dir=java.nio.file.Files.createTempDirectory("mddb"),real=java.nio.file.Files.createDirectory(dir.resolve("real")),to=dir.resolve("out.gz");
        java.nio.file.Files.createSymbolicLink(dir.resolve("mdlog"),real);
        String[] names={"MDDB_OLD.EDB","MDDB_PHONE_x.EDB","DbgInfo_MDDB_x.EDB.xz"};
        for(int i=0;i<3;i++) { java.nio.file.Path f=real.resolve(names[i]);java.nio.file.Files.write(f,new byte[]{(byte)i});f.toFile().setLastModified(1000000L*(i+1)); }
        check(shell(ModemLayout.dictionary(dir.resolve("absent")+" "+dir.resolve("mdlog"),to.toString())).contains("saved 0"),"dictionary saved");
        try(java.io.InputStream in=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(to))) { check(in.read()==1&&in.read()<0,"the newest dictionary"); }
        check(shell(ModemLayout.dictionary(dir.resolve("absent").toString(),to.toString())).trim().equals("none"),"no dictionary");
    }
    private static String shell(String command) throws IOException {
        Process p=new ProcessBuilder("sh","-c",command).redirectErrorStream(true).start();
        java.io.ByteArrayOutputStream b=new java.io.ByteArrayOutputStream();
        try(java.io.InputStream in=p.getInputStream()) { for(int c;(c=in.read())>=0;)b.write(c); }
        return b.toString();
    }
    /** Stages as in a field frame of 23.12.2026: first Msg1 17, last 57, RAR 61, Msg4 79, delay 82; the RNTI is made up. */
    private static ByteBuffer access(int earfcn,int pci,int module,int start,int kind,int result,int reason,int delay,int first,int last,int rar,int msg4) {
        return report(earfcn,pci,9,1).putInt(8,module).put(3328,(byte)kind).put(3329,(byte)result).putInt(3356,start).putInt(3364,delay)
            .putInt(3372,start+first).putInt(3388,start+last).putInt(3396,start+rar).putInt(3404,start+msg4)
            .putInt(3352,53).put(3412,(byte)1).put(3413,(byte)reason).putShort(3420,(short)0x1234);
    }
    private static void delays() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);cc(c,1,1575,56,1000);
        send(c,access(525,54,713,40000000,1,0,0,82,17,57,61,79),1010);
        RadioState.Snap s=RadioState.update(c,null,0,1020);
        String[] r=s.expertEvents.rach(0);
        check(r[9].equals("82 мс")&&r[10].equals("Contention Based")&&r[1].equals("Connection Request")&&r[2].equals("4660 (0x1234)")
            &&r[19].equals("Msg1 17…57 · RAR 61 · Msg4 79 мс"),"access of SIM1 "+java.util.Arrays.toString(r));
        check(r[20].equals("53")&&UiScreenTrace.accepts("rach_preamble_index",r[20])&&UiScreenTrace.accepts("rach_preamble_index","53 · выделенная"),"preamble");
        check(s.expertEvents.rach(1)[9].equals("n/a"),"not of SIM2");
        check(UiScreenTrace.accepts("rach_access_delay",r[9])&&"82 мс".equals(ExpertLteTest.paint(s,0,1).samples.get("rach_access_delay")),"screen and journal");
        // Handover without contention: Msg4 stamp is of the access before.
        send(c,access(1575,56,714,40001000,0,0,5,22,12,12,19,-1580),1100);
        r=RadioState.update(c,null,0,1110).expertEvents.rach(1);
        check(r[9].equals("22 мс")&&r[10].equals("Contention Free")&&r[1].equals("Handover")&&r[19].equals("Msg1 12 · RAR 19 мс"),"handover "+java.util.Arrays.toString(r));
        // Not finished, failed, or a delay that does not follow from the stages: the last good one stays.
        send(c,access(525,54,713,40005000,1,0,0,82,13,13,-4926,-4908),1200);
        send(c,access(525,54,713,40006000,1,3,2,90,13,13,60,87),1210);
        send(c,access(525,54,713,40007000,1,0,2,400,13,13,60,87),1220);
        send(c,access(525,54,999,40008000,1,0,2,90,13,13,60,87),1230);
        check(RadioState.update(c,null,0,1240).expertEvents.rach(0)[9].equals("82 мс"),"unfinished access");
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        check(out.toString().contains("\"accessDelayMs\":82")&&!out.toString().contains("4660")&&!out.toString().toLowerCase().contains("1234"),"no RNTI in the journal");
        // A newer attempt whose frame has not come yet: the delay before it is not shown as its own.
        IcdScan icd=c.icd;
        try { java.lang.reflect.Field f=IcdScan.class.getDeclaredField("rrc");f.setAccessible(true);((int[])f.get(icd))[0]=4; }
        catch(ReflectiveOperationException e) { throw new AssertionError(e); }
        icd.dmfRach("rach_reason_temp_lte",2,0,2000);icd.dmfRach("rach_result",0,0,2000);icd.dmfRach("rach_attempt_counter",1,0,2000);
        cc(c,0,525,54,2005);
        r=RadioState.update(c,null,0,2010).expertEvents.rach(0);
        check(r[8].equals("1")&&r[9].equals("n/a")&&r[19].equals("n/a"),"attempt newer than the frame "+java.util.Arrays.toString(r));
        send(c,access(525,54,713,40010000,1,0,2,34,5,5,10,31),2300);
        r=RadioState.update(c,null,0,2310).expertEvents.rach(0);
        check(r[8].equals("1")&&r[9].equals("34 мс")&&r[1].equals("UL Data"),"its own frame "+java.util.Arrays.toString(r));
        cc(c,0,525,54,6000);
        send(c,access(525,54,713,40020000,1,0,0,40,5,5,10,37),6010);
        r=RadioState.update(c,null,0,6020).expertEvents.rach(0);
        check(UiScreenTrace.accepts("rach_mac_status",r[16])&&r[8].equals("n/a")&&r[9].equals("40 мс")&&r[1].equals("Connection Request"),"frame without a text attempt "+java.util.Arrays.toString(r));
        cc(c,0,525,55,7000);
        send(c,phy(525,55,6,3,0,true).putInt(8,774),7010);
        check(RadioState.update(c,null,0,7020).expertEvents.rach(0)[9].equals("n/a"),"another cell");
        // DMF text without a clear SIM, both connected: the EM frame decides.
        DmfRach d=new DmfRach();StringBuilder j=new StringBuilder();int[] both={4,4};
        d.accept("rach_reason_temp_lte",4,0,5000,both,j);d.accept("rach_result",0,1,5000,both,j);d.accept("rach_attempt_counter",1,0,5000,both,j);
        check(d.shown(0,0)==null&&d.shown(1,0)==null,"both SIMs possible");
        d.resolve(1,2,5100);check(d.shown(1,0)==null,"another reason");
        d.resolve(1,4,5600);check(d.shown(1,0)!=null&&d.shown(1,0).tries==1&&d.shown(0,0)==null,"SIM named by the EM frame");
        // RI shares per carrier.
        LteModulation m=new LteModulation(1,new StringBuilder());
        for(int i=0;i<4;i++)m.rank(1,i==0?1:2,7000+i);
        m.rank(1,0,7010);m.rank(9,1,7010);
        LteModulation.Shares q=m.shares(0,7500);
        check(q.rank(1,0,7500)==25&&q.rank(1,1,7500)==75&&Double.isNaN(q.rank(0,0,7500)),"RI shares");
        m.clear();check(Double.isNaN(m.shares(0,7500).rank(1,0,7500)),"cleared with the cell");
    }
    private static void aggregation() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true),1010);
        RadioState.Snap s=RadioState.update(c,null,1,1020);
        check(s.sims[0].emPhy==null,"the other SIM has no carriers");
        EmLteScan.Phy a=s.sims[1].emPhy;
        check(a.dlRb==69&&a.ulRb==5&&a.cc[0].earfcn==3048&&a.cc[1].earfcn==2850&&a.cc[1].pci==432&&a.cc[2]==null,"both carriers named by the frame");
        check(a.cc[1].bps[0]==21627480L&&a.cc[1].bps[1]==18281664L&&a.cc[1].dlRb==52&&a.cc[1].bler==9&&a.cc[1].mcs[0]==25&&a.cc[1].rank()==2,"SCell downlink");
        check(a.cc[1].ulBps==399952&&a.cc[1].ulRb==19&&a.cc[1].ulRetx==9&&a.cc[1].ulEarfcn==20850&&a.cc[0].ulBps==112560,"SCell uplink");
        for(String[] v:new String[][]{{"rb_dl","61"},{"ca_receiving_count","1"},{"ca_configured_count","1"},{"cc1_channel","2850 / 432"},{"cc1_dl_freq","2630 MHz"},
                {"cc0_cw1_bps","19.95 Mbps"},{"cc1_cw0_bps","21.63 Mbps"},{"cc1_cw1_bler","9 %"},{"cc1_bandwidth","B7 / 20 MHz"},{"cc1_tm","4"},{"cc1_cqi0","12"},{"cc1_ri","2"}})
            check(v[1].equals(ExpertLteTest.paint(s,1,6).samples.get(v[0])),v[0]+" "+ExpertLteTest.paint(s,1,6).samples.get(v[0]));
        for(String v:new String[]{"2 carrier(s)","2850 / 432","7 / 20 MHz","TM4-CL SM","Rank 2","39.91 Mbps","64QAM / 256QAM","2 x -"})
            check(ExpertLteTest.paint(s,1,6).labels.containsKey(v),"matrix "+v);
        for(String v:new String[]{"3048","2850","21048","20850","7/20 MHz","0.40 Mbps","5.7 %"})
            check(ExpertLteTest.paint(s,1,9).labels.containsKey(v),"data "+v);
        for(String v:new String[]{"UL_CA: 2","20850","5.7 %"})check(ExpertLteTest.paint(s,1,4).labels.containsKey(v),"uplink "+v);
        check(!ExpertLteTest.paint(s,0,9).labels.containsKey("2850"),"no carriers on the other SIM");
        send(c,aggregated(false),1500);
        a=RadioState.update(c,null,1,1510).sims[1].emPhy;
        check(a.cc[1].bps[0]==0&&a.cc[1].at==1500&&a.cc[1].dlRb==52&&a.cc[1].dlAt==1010,"idle SCell: rate zero now, last RB keeps its own time");
        send(c,aggregated(true).put(490,(byte)2),1600);
        send(c,aggregated(true).putInt(452,1),1601);
        send(c,aggregated(true).put(60,(byte)6),1602);
        check(RadioState.update(c,null,1,1610).sims[1].emPhy.cc[1].at==1500,"another layout is refused as a whole");
        cc(c,1,3048,432,1690);
        send(c,phy(3048,432,10,3,0,true).putInt(8,775),1700);
        check(RadioState.update(c,null,1,1710).sims[1].emPhy.cc[1]==null,"released SCell disappears");
        check(rows(s,"D")==2&&rows(s,"U")==2&&rows(RadioState.update(c,null,1,1712),"D")==1
            &&rows(RadioState.update(c,null,1,1712),"U")==1,"carrier rows exist only with aggregation");
        // The carrier list changes, and the report with both carriers precedes the next measurement.
        aggregatedConfig(c,3048,1800);
        send(c,aggregated(true),1810);
        a=RadioState.update(c,null,1,1811).sims[1].emPhy;
        check(a!=null&&a.cc[1]!=null&&a.cc[1].dlRb==52,"carrier configuration names the PCell of the SIM");
        aggregatedConfig(c,3250,1900);
        send(c,aggregated(true),1910);
        a=RadioState.update(c,null,1,1911).sims[1].emPhy;
        check(a==null,"another PCell in the configuration refuses the report");
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        check(out.toString().contains("\"cellIndex\":1,\"earfcn\":2850,\"pci\":432,\"dlBps\":[21627480,18281664]"),"journal");
        for(String line:out.toString().trim().split("\n"))
            try { new JSONObject(line); } catch(org.json.JSONException e) { throw new AssertionError(line); }
        EmLteScan.Cc four=new EmLteScan.Cc();four.ports=4;four.dlBlocks=1;
        check(four.rank()==RadioState.NONE,"four ports: layers are not guessed");
    }

    /** Seen on 23.12.2026: an SCell without uplink, an SCell not filled in yet, a PCell without a fresh measurement. */
    private static void partialAggregation() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,1,3048,432,1000);
        send(c,aggregated(true).put(61,(byte)1).put(103,(byte)255).put(99,(byte)0).putInt(112,0),1010);
        RadioState.Snap s=RadioState.update(c,null,1,1020);
        EmLteScan.Phy a=s.sims[1].emPhy;
        check(a!=null&&a.dlRb==69&&a.cc[1].dlRb==52&&!a.cc[1].ul&&a.cc[1].ulBps==0&&a.cc[0].ul,"SCell without uplink");
        check(ExpertLteTest.paint(s,1,6).labels.containsKey("2 carrier(s)")&&ExpertLteTest.paint(s,1,4).labels.containsKey("UL_CA: 1")
            &&!ExpertLteTest.paint(s,1,4).labels.containsKey("SCell"),"one uplink column");
        check(rows(s,"D")==2&&rows(s,"U")==1,"two downlinks and one uplink");
        // Three carriers, the second uplink block belongs to the third one.
        ByteBuffer three=aggregated(true).put(60,(byte)3).put(103,(byte)255).put(129,(byte)2).put(130,(byte)200).put(131,(byte)200)
            .put(135,(byte)1).putShort(136,(short)107).putInt(140,1425).putInt(144,19425).put(682,(byte)2);
        send(c,three,1100);
        a=RadioState.update(c,null,1,1110).sims[1].emPhy;
        check(!a.cc[1].ul&&a.cc[2].ul&&a.cc[2].earfcn==1425&&a.cc[2].ulRb==19&&a.cc[2].ulBps==399952,"uplink block by its number");
        send(c,aggregated(true).putInt(108,0).putShort(104,(short)65535).put(490,(byte)0).put(103,(byte)255),1200);
        a=RadioState.update(c,null,1,1210).sims[1].emPhy;
        check(a.dlAt==1200&&a.cc[1]==null,"empty SCell does not take the PCell away");
        StringWriter out=new StringWriter();c.em.flush(out,"t");
        for(String line:out.toString().trim().split("\n"))
            try { new JSONObject(line); } catch(org.json.JSONException e) { throw new AssertionError(line); }
        s=RadioState.update(c,null,1,1210);
        for(int page:new int[]{3,4,6})for(String v:new String[]{"SCell","SCC","Carrier 2 · -"})
            check(!ExpertLteTest.paint(s,1,page).labels.containsKey(v),"no second column without aggregation: "+page+" "+v);
        send(c,phy(3048,432,10,3,0,false).putInt(8,775),9000);
        a=RadioState.update(c,null,1,9001).sims[1].emPhy;
        check(a==null||a.dlAt==1200,"idle report needs a fresh measurement");
        send(c,phy(3048,432,10,3,0,true).putInt(8,775),9100);
        a=RadioState.update(c,null,1,9101).sims[1].emPhy;
        check(a!=null&&a.dlRb==10,"traffic on the known PCell of the named SIM");
        send(c,phy(3048,433,10,3,0,true).putInt(8,775),9200);
        check(RadioState.update(c,null,1,9201).sims[1].emPhy.pci==432,"another cell is still refused");
    }

    /** Sizes from captures of 23.12.2026: the size names the MCS table; nothing is guessed without it. */
    private static void modulation() {
        check(LteTbs.fits(true,false,18,1064,3)&&!LteTbs.fits(true,true,18,1064,3),"UL 64QAM table");
        check(LteTbs.fits(true,true,1,72,2)&&!LteTbs.fits(true,false,1,72,2),"UL 256QAM table");
        check(LteTbs.fits(false,true,13,39232,0)&&!LteTbs.fits(false,false,13,39232,0)&&LteTbs.fits(false,false,20,39232,0),"DL tables");
        check(LteTbs.named(true,false,18)==LteTbs.QAM16&&LteTbs.named(true,true,6)==LteTbs.QAM16&&LteTbs.named(false,true,20)==LteTbs.QAM256
            &&LteTbs.named(false,false,28)==LteTbs.QAM64&&LteTbs.named(false,false,29)==LteTbs.RETX,"names");
        // The same grant as the FDD record and as the longer TDD one; a TDD id with the FDD length is not a grant.
        for(int[] g:new int[][]{{0xf8,10,100},{0xf7,11,100},{0xf7,10,0}}) {
            LteL1Stream l1=new LteL1Stream();
            int[] r={g[0],0x19,1,0,10,133,0,18,0,3,4};
            for(int c:new int[]{1,g[1]})l1.accept(c,10000);
            for(int k=0;k<g[1];k++)l1.accept(r[k],10000);
            double q=l1.modulation[0].shares(0,10500).percent(0,true,LteTbs.QAM16,59,59);
            check(g[2]==0?Double.isNaN(q):q==g[2],"grant record "+g[0]+"/"+g[1]);
        }
        // Receiver set-up: freq u32, band, cp, frame. Not known yet (3) and a frame structure of another band are left out.
        LteL1Stream rx=new LteL1Stream();
        for(int[] g:new int[][]{{18125,3,0,0},{26050,38,1,1},{26050,38,3,1},{21300,1,3,0},{21450,1,0,1}}) {
            byte[] r=new byte[57];r[0]=(byte)0x9d;r[1]=0x1e;r[3]=(byte)g[0];r[4]=(byte)(g[0]>>8);r[7]=(byte)g[1];r[8]=(byte)g[2];r[9]=(byte)g[3];
            rx.accept(1,10000);rx.accept(57,10000);for(byte b:r)rx.accept(b&255,10000);
        }
        check(rx.prefix(1812.5)==0&&rx.prefix(2605)==1&&rx.prefix(2130)==RadioState.NONE&&rx.prefix(2145)==RadioState.NONE&&rx.prefix(Double.NaN)==RadioState.NONE,"DL cyclic prefix");
        StringBuilder out=new StringBuilder();
        LteModulation m=new LteModulation(2,out);
        for(int i=0;i<3;i++)m.add(true,0,18,1064,3,10000);
        m.add(true,1,5,2*8*9,2,10010);     // 144 bits do fit MCS 5 and 2 RB
        m.add(true,0,18,999,3,10020);      // no such size
        m.add(true,0,30,0,3,10030);        // repetition
        m.add(false,0,13,39232,0,10040);
        LteModulation.Shares s=m.shares(0,10500);
        check(s.percent(0,true,LteTbs.QAM16,59,59)==100&&s.percent(-1,true,LteTbs.QPSK,59,59)==25&&s.recent(-1,false,LteTbs.QAM64,10500)==100,"shares");
        check(Double.isNaN(s.recent(1,false,LteTbs.QPSK,10500)),"no blocks, no share");
        m.add(true,0,18,1064,3,11000);
        check(out.toString().contains("\"cellIndex\":0,\"dlBlocks\":[0, 0, 0, 1, 0],\"ulBlocks\":[1, 0, 3, 0, 0]"),"journal "+out);
        check(Double.isNaN(m.shares(0,99000).percent(-1,true,LteTbs.QAM16,0,59)),"old seconds leave");
        m.clear();check(m.shares(0,11001).at(-1,true)==0,"another cell starts anew");
    }

    private static void rx(L1CellScan c,int v0,int v1,long at) throws IOException {
        byte[] bytes=ByteBuffer.allocate(35).order(ByteOrder.LITTLE_ENDIAN)
            .put(0,(byte)0x15).putInt(1,35).put(5,(byte)1).put(6,(byte)0xf8).put(7,(byte)0xf9)
            .putInt(8,0x3090004b).put(16,(byte)1).putShort(17,(short)21625).putShort(21,(short)54)
            .putShort(23,(short)-111).putShort(25,(short)-114).putShort(31,(short)v0).putShort(33,(short)v1).array();
        for(byte x:transport(bytes,0,bytes.length))c.accept(x&255,at,cell->{});
    }
    private static void phyAndRx() throws IOException {
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);
        send(c,phy(525,54,10,3,0,true),1010);
        rx(c,-11,-12,1011);
        cc(c,1,1575,56,1020);
        RadioState.Snap s=RadioState.update(c,null,0,1021);
        check(s.sims[0].emPhy==null&&s.sims[0].rxRsrq==null,"do not bind early samples retroactively");
        send(c,phy(525,54,10,3,0,true),1030);
        send(c,phy(1575,56,6,9,1,true),1031);
        rx(c,-11,-12,1032);
        s=RadioState.update(c,null,0,1040);
        check(s.sims[0].emPhy.dlRb==10&&s.sims[0].emPhy.ulRb==3&&s.sims[0].emPhy.pmi0==0,"active PHY and measured zero PMI");
        check(s.sims[1].emPhy.dlRb==6&&s.sims[1].emPhy.ulRb==9&&s.sims[1].emPhy.pmi0==1,"second SIM independently");
        check(s.sims[0].rxRsrq.rx0==-11&&s.sims[0].rxRsrq.rx1==-12&&s.sims[1].rxRsrq==null,"distinct Rx readings");
        send(c,phy(525,54,0,0,255,false),1042);
        send(c,phy(525,54,99,99,1,true).putInt(56,248),1043);
        s=RadioState.update(c,null,0,1044);
        check(s.sims[0].emPhy.dlAt==1030&&s.sims[0].emPhy.pmi0==0,"idle and wrong layout must not refresh");
        cc(c,1,525,54,1050);
        s=RadioState.update(c,null,0,1051);
        check(s.sims[0].emPhy==null&&s.sims[0].rxRsrq==null,"two SIMs on one cell invalidate screen binding");
        cc(c,0,525,55,1060);cc(c,0,525,54,1070);cc(c,1,1575,56,1071);
        s=RadioState.update(c,null,0,1072);
        check(s.sims[0].emPhy==null&&s.sims[0].rxRsrq==null,"new epoch with reused PCI cannot show old readings");
        c=new L1CellScan();
        cc(c,0,525,54,1000);cc(c,1,1575,56,1020);
        send(c,phy(525,54,12,4,2,true),1075);
        rx(c,-12,-13,1076);
        cc(c,0,525,54,5300);
        send(c,phy(525,54,77,15,3,true),5301);
        rx(c,-19,-20,5302);
        s=RadioState.update(c,null,0,5303);
        check(s.sims[0].emPhy!=null&&s.sims[0].rxRsrq!=null&&s.sims[0].emPhy.dlRb==12&&s.sims[0].emPhy.dlAt==1075
            &&s.sims[0].rxRsrq.rx0==-12&&s.sims[0].rxRsrq.at==1076,"keep previously bound data while other SIM is stale, never bind new samples");
        cc(c,1,525,54,5310);
        s=RadioState.update(c,null,0,5311);
        check(s.sims[0].emPhy==null&&s.sims[0].rxRsrq==null,"new same-cell ambiguity hides cached data");
    }

    public static void main(String[] args) throws Exception {
        phyAndRx();
        aggregation();powers();hopping();layout();namedFields();servingCell();registration();macCounters();schedulingRequests();counters();thrown();chartHistory();delays();
        partialAggregation();phyDetails();
        namedSim();
        secondaryCarrierRefresh();
        incompleteCarrierReport();
        L1CellScan c=new L1CellScan();
        cc(c,0,525,54,1000);
        send(c,report(525,54,7,1),1010);
        cc(c,1,3048,340,1020);
        RadioState.Snap s=RadioState.update(c,null,0,1020);
        check(s.unassignedEmTa!=null && s.unassignedEmTa.ta==7 && s.sims[0].emMacTa==RadioState.NONE,
            "do not reassign the first observation retroactively");
        send(c,report(525,54,7,1),1030);
        send(c,report(3048,340,0,1),1031);
        s=RadioState.update(c,null,0,1040);
        check(s.unassignedEmTa==null && s.sims[0].emMacTa==7 && s.sims[1].emMacTa==0,"unique PCell and measured zero");
        send(c,report(525,54,8,1).putInt(24,9),1041);
        send(c,report(525,54,2047,1),1042);
        send(c,report(525,54,9,1).putInt(56,246),1042);
        byte[] wrong=transport(report(525,54,9,1).array(),0,EmLteScan.SIZE);
        wrong[12]^=1;
        for(byte v:wrong) c.accept(v&255,1042,null);
        check(RadioState.update(c,null,0,1043).sims[0].emMacTa==7,"wrong layout or sentinel cannot update");
        send(c,report(3048,340,99,0),1044);
        check(RadioState.update(c,null,0,1045).sims[1].emMacTa==RadioState.NONE,"alignment stopped");
        cc(c,0,525,55,1050);
        cc(c,0,525,54,1060);
        check(RadioState.update(c,null,0,1070).sims[0].emMacTa==RadioState.NONE,"reused PCI never restores old TA");
        cc(c,1,525,54,1080);
        send(c,report(525,54,10,1),1081);
        s=RadioState.update(c,null,0,1090);
        check(s.unassignedEmTa!=null && s.unassignedEmTa.ta==10 && s.sims[0].emMacTa==RadioState.NONE
            && s.sims[1].emMacTa==RadioState.NONE,"same PCell on both SIMs is ambiguous");
        c.icd.screenSince=1091;
        s=RadioState.update(c,null,0,1092);
        check(s.unassignedEmTa==null && s.sims[0].emMacTa==RadioState.NONE,"stream reset");
        StringWriter w=new StringWriter();
        c.em.flush(w,"mtk.live");
        java.nio.file.Path dir=Files.createTempDirectory("em-p34");
        File raw=dir.resolve("full.jsonl").toFile(), clean=dir.resolve("lte.jsonl").toFile();
        Files.write(raw.toPath(),(w+"{\"source\":\"mtk.session\",\"timeMs\":1,\"result\":\"\"}\n").getBytes("UTF-8"));
        LteReport.write(raw,clean);
        int matched=0, unknown=0;
        for(String row:Files.readAllLines(clean.toPath())) {
            JSONObject r=new JSONObject(row);
            if(r.has("sim")) matched++; else unknown++;
        }
        check(matched==2 && unknown==2,"clean export keeps attribution only when proved");
        Files.delete(clean.toPath()); Files.delete(raw.toPath()); Files.delete(dir);
        System.out.println("PASS framed EM MAC TA, cell attribution, validity, aging and exports");
    }
}
