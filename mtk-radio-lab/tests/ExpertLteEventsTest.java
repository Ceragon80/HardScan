package dev.hardscan.radio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class ExpertLteEventsTest {
    private static void ota(L1CellScan cells,int module,int type,long now,int... data) {
        ByteBuffer b=ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(14,(short)module).putInt(16,0x8d9a9a8f).putShort(20,(short)4)
            .putInt(22,type).putShort(26,(short)data.length);
        for(int i=0;i<data.length;i++) b.put(28+i,(byte)data[i]);
        cells.ota.record(b.array(),b.capacity(),now);
    }

    private static void same(String expected,String got) {
        if(!expected.equals(got)) throw new AssertionError(expected+" ≠ "+got);
    }

    private static void previousAccess() {
        L1CellScan cells=new L1CellScan();
        ota(cells,0x2d7,0x2c2,1000,0x58,0x20,0); // UEInformationResponse, one preamble, no contention.
        ota(cells,0x999,0x2c2,1010,0x58,0x20,0x0c); // Not a verified SIM stack.
        ota(cells,0x2d6,0x2c2,1020,0x58,0x27,0xfc); // Out-of-range count.
        ExpertLteEvents s=ExpertLteEvents.capture(cells,2000);
        same("n/a",s.rach(0)[15]);same("1 · без коллизии · 1 с назад",s.rach(1)[15]);
        same("n/a",s.rach(1)[8]); // Not a current MAC attempt count.
        same("n/a",s.rach(1)[9]); // No timing information in this report.
        if(!UiScreenTrace.accepts("rach_ue_history",s.rach(1)[15])
            ||UiScreenTrace.accepts("rach_ue_history","private content"))throw new AssertionError("UE history audit");
    }

    private static void macFailure() {
        L1CellScan cells=new L1CellScan();
        ByteBuffer cfg=CaCardTest.frame(IcdScan.CA_MEAS,0).putShort(76,(short)54)
            .putInt(80,525).putShort(244,(short)-105);
        ByteBuffer e=CaCardTest.frame(IcdScan.RACH_ATTEMPT,0).putInt(20,40).put(56,(byte)1)
            .put(57,(byte)3).put(58,(byte)9).putShort(66,(short)54).putShort(68,(short)525);
        cells.icd.record(e.array(),e.capacity(),1010);
        same("PCell unconfirmed",ExpertLteEvents.capture(cells,1020).rach(0)[16]);
        cells.icd.record(cfg.array(),cfg.capacity(),1050);
        same("Connection changed",ExpertLteEvents.capture(cells,1060).rach(0)[16]);
        cells.icd.record(e.array(),e.capacity(),1070);
        ExpertLteEvents s=ExpertLteEvents.capture(cells,1100);
        same("Shown",s.rach(0)[16]);
        same("No MAC report",s.rach(1)[16]);
        same("Report stale",ExpertLteEvents.capture(cells,11100).rach(0)[16]);
        if(!UiScreenTrace.accepts("rach_result","Failure at MSG2") || UiScreenTrace.accepts("rach_result","PRIVATE TEXT"))
            throw new AssertionError("RACH screen allowlist");
        same("3",s.rach(0)[8]);same("Failure at MSG2",s.rach(0)[11]);same("Contention Based",s.rach(0)[10]);
        same("n/a",s.rach(1)[11]);same("n/a",s.rach(0)[9]);
        if(RadioState.update(cells,null,0,1100).sims[0].accessTa!=null)throw new AssertionError("failure cannot supply TA");
    }

    public static void main(String[] args) {
        previousAccess();macFailure();
        L1CellScan cells=new L1CellScan();
        ota(cells,0x2d6,0x2c2,1000,8); // UL-DCCH C1 Measurement Report
        ota(cells,0x2d7,0x2c1,1100,64); // UL-CCCH Connection Request
        ota(cells,0x999,0x2c2,1200,8); // unknown module: no expert SIM assignment
        ota(cells,0x132,0x321,1300,0x52,1,0xc1,1,9); // validated QCI 9 / EBI 5
        ota(cells,0x131,0x321,1400,0x62,1,0xc1,9,5); // truncated QoS IE
        ByteBuffer frame=CaCardTest.frame(IcdScan.RRC_STATE,1).put(57,(byte)3).put(58,(byte)0x0d);
        cells.icd.record(frame.array(),frame.capacity(),1420);
        frame=CaCardTest.frame(IcdScan.RACH_INFO,1).put(56,(byte)1)
            .put(60,(byte)1).putShort(64,(short)23).put(68,(byte)1).put(84,(byte)3);
        cells.icd.record(frame.array(),frame.capacity(),1430);
        frame=CaCardTest.frame(IcdScan.RACH_INFO,1).put(56,(byte)1); // empty: all stage flags unset.
        cells.icd.record(frame.array(),frame.capacity(),1440);
        ExpertLteEvents got=ExpertLteEvents.capture(cells,1500);
        same("CONNECTING",got.rach(1)[0]);
        same("Connection Request",got.rach(1)[1]);
        same("n/a",got.rach(1)[4]);
        same("23 дБм",got.rach(1)[5]);
        same("n/a",got.rach(1)[9]);
        same("Contention Based",got.rach(1)[10]);
        same("Success",got.rach(1)[11]);
        same("n/a",got.rach(0)[5]);
        same("n/a",got.rach(0)[2]);
        same("n/a",got.sessions(0)[0][1]);
        same("9",got.sessions(1)[0][1]);
        same("5",got.sessions(1)[0][2]);
        same("n/a",got.sessions(1)[0][3]);
        same("n/a",got.sessions(1)[0][6]);
        same("↑ Measurement Report",got.signaling(0).get(0).split("\\n")[0]);
        if(got.signaling(0).size()!=2 || got.signaling(1).size()!=2)
            throw new AssertionError("known stack isolation / NAS framing");
        ota(cells,0x132,0x321,1600,0x52,1,0xcd,36);
        same("n/a",ExpertLteEvents.capture(cells,1700).sessions(1)[0][1]);
        same("9",got.sessions(1)[0][1]); // prior snapshot immutable
        got.sessions(1)[0][1]="mutated";
        same("9",got.sessions(1)[0][1]);
        same("n/a",ExpertLteEvents.EMPTY.rach(0)[0]);
        if(!ExpertLteEvents.EMPTY.signaling(0).isEmpty()) throw new AssertionError("empty state");
        System.out.println("PASS expert RACH placeholders, LTE signaling directions and SIM isolation, validated EPS QoS");
    }
}
