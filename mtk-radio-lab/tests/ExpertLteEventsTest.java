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

    /** Unaligned PER fields given as value,width pairs, zero padded to whole octets. */
    private static int[] per(int... fields) {
        StringBuilder bits=new StringBuilder();
        for(int i=0;i<fields.length;i+=2)
            for(int k=fields[i+1]-1;k>=0;k--) bits.append(fields[i]>>k&1);
        while(bits.length()%8!=0) bits.append('0');
        int[] out=new int[bits.length()/8];
        for(int i=0;i<out.length;i++) out[i]=Integer.parseInt(bits.substring(i*8,i*8+8),2);
        return out;
    }

    /** c1, UEInformationResponse, transaction, c1/r9, then rach-Report, rlf-Report and extension flags. */
    private static int[] r9(int transaction,int preambles,boolean contention) {
        return per(0,1,11,4,transaction,2,0,3,1,1,0,2,preambles-1,8,contention?1:0,1);
    }

    /** Only connEstFailReport-r11 (TS 36.331): v930 → v1020 → v1130, cell without MCC, no neighbours. */
    private static int[] r11(int transaction,int preambles,boolean contention,boolean maxTx,int seconds) {
        return per(0,1,11,4,transaction,2,0,3,0,2,1,1, 0,1,1,1, 0,1,1,1, 1,1,0,1,
            0,4, 0,1,0,1,0,4,1,4,1234567,28, 0,1,40,7, preambles-1,8,contention?1:0,1,maxTx?1:0,1,seconds,18);
    }

    private static void row(String expected,String[] got) {
        if(!got[0].matches("[0-2][0-9]:[0-5][0-9]:[0-5][0-9]")) throw new AssertionError("report time "+got[0]);
        same(expected,String.join(" · ",java.util.Arrays.copyOfRange(got,1,got.length)));
    }

    private static void reportHistory() throws Exception {
        L1CellScan cells=new L1CellScan();
        ota(cells,0x2d6,0x2c2,1000,r9(0,1,false));
        ota(cells,0x2d6,0x2c2,1000,r9(1,3,true));    // Same time, another report.
        ota(cells,0x2d6,0x2c2,1030,r9(1,3,true));    // The same message from a second trace point.
        ota(cells,0x2d7,0x2c2,1100,r9(0,200,false)); // Other SIM, largest standard value.
        ota(cells,0x2d6,0x2c2,1200,per(0,1,11,4,2,2,0,3,0,3)); // Response without any report.
        ByteBuffer cell=CaCardTest.frame(IcdScan.CA_MEAS,0).putShort(76,(short)99).putInt(80,1575).putShort(244,(short)-95);
        cells.icd.record(cell.array(),cell.capacity(),1250); // Another serving cell does not erase the UE's history.
        ota(cells,0x2d6,0x2c2,1300,r9(3,3,true));    // Equal content later is a separate report.
        ota(cells,0x2d6,0x2c2,1400,r11(0,7,true,true,35));
        ExpertLteEvents s=ExpertLteEvents.capture(cells,2000);
        row("3 · да",s.r9(0,0));row("3 · да",s.r9(0,1));row("1 · нет",s.r9(0,2));same("n/a",s.r9(0,3)[0]);
        row("200 · нет",s.r9(1,0));same("n/a",s.r9(1,1)[0]);
        row("7 · да · да · 35 с",s.r11(0,0));same("n/a",s.r11(0,1)[0]);same("n/a",s.r11(1,0)[0]);
        same("3 · коллизия была · 0 с назад",s.rach(0)[15]); // R11 is not mixed into the R9 line.
        same("n/a",s.rach(0)[8]);same("n/a",s.rach(0)[9]);same("n/a",s.rach(0)[4]);
        same("n/a",ExpertLteEvents.capture(cells,1350).r11(0,0)[0]); // Nothing from the future.

        RadioState.Snap snap=new RadioState.Snap();
        snap.nowMs=2000;snap.fromModem=true;
        ExpertLteTest.Painter empty=ExpertLteTest.paint(snap,0,1);
        snap.expertEvents=s;
        ExpertLteTest.Painter one=ExpertLteTest.paint(snap,0,1),two=ExpertLteTest.paint(snap,1,1);
        for(String key:new String[]{"rach_r9_1","rach_r9_2","rach_r9_3","rach_r9_4","rach_r11_1","rach_r11_2"}) {
            same("n/a",empty.samples.get(key));
            for(ExpertLteTest.Painter p:new ExpertLteTest.Painter[]{empty,one,two})
                if(!UiScreenTrace.accepts(key,p.samples.get(key))) throw new AssertionError(key+" "+p.samples.get(key));
            if(UiScreenTrace.accepts(key,"private content")||UiScreenTrace.accepts(key,"12:00:00 · 201 · да"))
                throw new AssertionError("history allowlist "+key);
        }
        same(String.join(" · ",s.r9(0,0)),one.samples.get("rach_r9_1"));
        same(String.join(" · ",s.r11(0,0)),one.samples.get("rach_r11_1"));
        same(String.join(" · ",s.r9(1,0)),two.samples.get("rach_r9_1"));
        same("n/a",two.samples.get("rach_r11_1"));
        if(!UiScreenTrace.accepts("rach_ue_history",s.rach(1)[15])) throw new AssertionError("200 preambles lost by audit");
        String r11="Неудачные подключения · отчёт UE R11";
        if(!empty.labels.get(r11).equals(one.labels.get(r11))) throw new AssertionError("history moves the page");

        int r9Rows=0,r11Rows=0;
        java.io.StringWriter log=new java.io.StringWriter();
        cells.ota.flush(log,"mtk.live");
        for(String line:log.toString().split("\n")) {
            org.json.JSONObject safe=LteReport.radioOta(new org.json.JSONObject(line));
            if(safe==null) continue;
            if(safe.toString().contains("1234567")) throw new AssertionError("failed cell exported");
            if("mtk.live.lte_rach_ue_history".equals(safe.getString("source"))) { r9Rows++; continue; }
            r11Rows++;
            same("mtk.live.lte_conn_est_fail_history",safe.getString("source"));
            org.json.JSONObject f=safe.getJSONObject("connEstFail");
            if(safe.has("preambleTxCount")||f.getInt("preambleTxCount")!=7||!f.getBoolean("contentionDetected")
                ||!f.getBoolean("maxTxPowerReached")||f.getInt("sinceFailureS")!=35) throw new AssertionError(safe.toString());
        }
        if(r9Rows!=4||r11Rows!=1) throw new AssertionError("exported reports "+r9Rows+"/"+r11Rows);

        for(int i=0;i<20;i++) ota(cells,0x2d6,0x2c2,3000+i*100,r9(i%4,10+i,false));
        if(cells.ota.expertRachReports(OtaScan.RACH_R9,0,9000,0).size()!=OtaScan.RACH_KEEP) throw new AssertionError("bounded history");
        row("29 · нет",ExpertLteEvents.capture(cells,9000).r9(0,0));
        cells.icd.screenSince=8000; // The stream was interrupted: the context is no longer confirmed.
        s=ExpertLteEvents.capture(cells,9000);
        same("n/a",s.r9(0,0)[0]);same("n/a",s.r11(0,0)[0]);same("n/a",s.rach(0)[15]);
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

    public static void main(String[] args) throws Exception {
        previousAccess();reportHistory();macFailure();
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
