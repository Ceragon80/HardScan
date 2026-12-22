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
        check(a.ulMod==4&&EmLteScan.modulation(4)==null&&EmLteScan.modulation(3).equals("64QAM"),"unconfirmed code is not named");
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
        check(RadioState.update(c,null,1,1027).sims[1].emMacTa==RadioState.NONE,"MAC frame without a named PHY frame stays unassigned");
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
        check(RadioState.update(c,null,1,1115).sims[1].emMacTa==9,"MAC frame is ambiguous while both SIMs share the cell");
        cc(c,1,200,48,1120);
        check(RadioState.update(c,null,1,1130).sims[1].emPhy==null,"cell change still clears");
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
        phyDetails();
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
