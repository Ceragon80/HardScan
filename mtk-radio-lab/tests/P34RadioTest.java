package dev.hardscan.radio;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import org.json.JSONObject;

public final class P34RadioTest {
    private static void send(L1CellScan c, ByteBuffer r, long at) {
        c.icd.record(r.array(),r.capacity(),at);
    }

    private static ByteBuffer packet(int code,int slot,int size,int v) {
        return CaCardTest.frame(code,slot).putInt(20,8+size).put(56,(byte)v);
    }

    private static ByteBuffer cc(int slot,int pci) {
        return CaCardTest.frame(0x415f,slot).putShort(76,(short)pci)
            .putInt(80,1724).putShort(244,(short)-98);
    }

    private static ByteBuffer access(int slot,int pci,int ta,boolean rar) {
        return packet(IcdScan.RACH_ATTEMPT,slot,32,1).putShort(62,(short)((ta<<4)|(rar?1<<15:0)))
            .putShort(66,(short)pci).putShort(68,(short)1724);
    }

    private static void check(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        L1CellScan cells = new L1CellScan();
        send(cells, cc(0,21), 1000); send(cells, cc(1,56), 1000);
        RadioState.Sim s=RadioState.update(cells,null,1,1000).sims[0];
        check(s.taDiagnostic.startsWith("Нет отчётов") && s.accessTa==null && s.ulGrant==null, "no data distinct from zero");
        send(cells,packet(IcdScan.UL_SCHED,0,32,2).putShort(57,(short)0xc12c)
            .putInt(60,2).putInt(76,12409).putInt(80,12193).putInt(84,44023),1100);
        send(cells,packet(IcdScan.UL_SCHED,1,28,1),1105);
        send(cells,packet(IcdScan.UL_SCHED,1,32,3),1106);
        send(cells,packet(IcdScan.UL_SCHED,1,32,2).putInt(80,1),1107);
        send(cells,access(0,21,0,false),1110);
        check(RadioState.update(cells,null,1,1111).sims[0].accessTa==null,"RAR not valid");
        send(cells,access(0,21,0,true),1115);
        send(cells,access(1,57,9,true),1115);
        send(cells,cc(0,21),1120); send(cells,cc(1,56),1120);
        RadioState.Snap snap=RadioState.update(cells,null,1,1130);
        check(snap.sims[0].ulGrant.grants==300 && snap.sims[0].ulGrant.pending==44023
            && snap.sims[0].ulGrant.paddingBsr==2,"12-bit P34 count and v2 pending bytes");
        check(snap.sims[1].ulGrant.grants==0 && snap.sims[1].ulGrant.pending==-1,"v1 measured zero and unavailable pending bytes");
        check("0 (≈ 0 м)".equals(snap.sims[0].accessTa) && snap.sims[0].accessTaAt==1115 && snap.sims[0].ta==null
            && snap.sims[1].accessTa==null,"RAR valid zero, separate estimate and exact per-SIM cell");
        send(cells,cc(0,22),1140);
        check(RadioState.update(cells,null,1,1140).sims[0].accessTa==null,"RAR must not cross PCI");
        send(cells,CaCardTest.frame(IcdScan.RRC_STATE,1).put(57,(byte)2),1150);
        check(RadioState.update(cells,null,1,1150).sims[1].ulGrant==null,"MAC stats clear on release");
        StringWriter w=new StringWriter();
        cells.icd.flush(w,"mtk.live");
        java.nio.file.Path dir=Files.createTempDirectory("p34");
        File raw=dir.resolve("full.jsonl").toFile(), clean=dir.resolve("lte.jsonl").toFile();
        Files.write(raw.toPath(),(w+"{\"source\":\"mtk.session\",\"timeMs\":1,\"result\":\"\"}\n").getBytes("UTF-8"));
        LteReport.write(raw,clean);
        int grants=0, access=0;
        for(String line:Files.readAllLines(clean.toPath())) {
            JSONObject j=new JSONObject(line);
            if(j.getString("source").endsWith("lte_mac_ul_grant")) {
                grants++;
                check(j.getInt("sim")==1 ? j.getInt("grants")==300 && j.getInt("pendingBytes")==44023
                    : j.getInt("grants")==0 && !j.has("pendingBytes"),"LTE export");
            }
            if(j.getString("source").endsWith("lte_rar_ta")) {
                access++;
                check(!j.has("temporaryCrnti") && (j.getInt("ta")==0 || j.getInt("ta")==9),"only radio measurements, no RNTI");
            }
        }
        check(grants==2 && access==2,"valid records only");
        Files.delete(clean.toPath()); Files.delete(raw.toPath()); Files.delete(dir);
        System.out.println("PASS P34 MAC UL grants and separate RAR TA, versions, zero, SIM, cell and export");
    }
}
