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

    /** BCCH message of one cell: EARFCN and PCI are trace arguments before the array. */
    private static void bcch(L1CellScan cells,int module,int earfcn,int pci,long now,String hex) {
        int n=hex.length()/2;
        ByteBuffer b=ByteBuffer.allocate(64+n).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(14,(short)module).putInt(16,earfcn).putShort(20,(short)pci).putInt(32,0x8d9a9a8f).putShort(36,(short)4)
            .putInt(38,0x2bd).putShort(42,(short)n);
        for(int i=0;i<n;i++) b.put(44+i,(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16));
        cells.ota.record(b.array(),b.capacity(),now);
    }

    private static L1CellScan serving(int earfcn,int pci,long now) {
        L1CellScan cells=new L1CellScan();
        ByteBuffer m=CaCardTest.frame(IcdScan.CA_MEAS,0).putShort(76,(short)pci).putInt(80,earfcn).putShort(244,(short)-105);
        cells.icd.record(m.array(),m.capacity(),now);
        return cells;
    }

    /** Synthetic messages (PLMN 001-01) encoded from the TS 36.331 schema. */
    private static final String SIB2="00000c61bf848640d81272004000080142eb145596d0000e",SIB1="404004030001000000181820103080";

    private static void storedSib2() {
        SibCache.LTE.clear();
        L1CellScan cells=serving(525,54,1000);
        same("n/a",ExpertLteEvents.capture(cells,1100).rach(0)[6]);
        bcch(cells,0x2d6,525,54,1010,SIB2);
        String[] now=ExpertLteEvents.capture(cells,1100).rach(0);
        same("10",now[6]);same("2 дБ",now[7]);same("64 мс",now[12]);same("10 мс",now[13]);same("эта запись",now[17]);
        same("3",now[21]);same("2",now[3]);

        // A later recording on the same cell reads SIB1 only: SIB2 of that cell must survive, marked as stored.
        cells=serving(525,54,1000);
        bcch(cells,0x2d6,525,54,1010,SIB1);
        OtaScan.CellSi si=cells.ota.cellInfo(0,525,54);
        if(si.qRxLevMin!=-128||si.rsPower!=18||SibCache.get("525/54").si.rsPower!=18) throw new AssertionError("SIB1 erased the stored SIB2");
        String[] kept=ExpertLteEvents.capture(cells,1100).rach(0);
        same("10 ↺",kept[6]);same("2 дБ ↺",kept[7]);same("64 мс ↺",kept[12]);same("10 мс ↺",kept[13]);
        if(!kept[17].startsWith("сохранён ")||!UiScreenTrace.accepts("rach_sib2_source",kept[17])
            ||!UiScreenTrace.accepts("rach_sib2_source","эта запись")||UiScreenTrace.accepts("rach_sib2_source","PRIVATE"))
            throw new AssertionError("SIB2 source "+kept[17]);
        for(String[] kv:new String[][]{{"rach_max_preambles",kept[6]},{"rach_power_step",kept[7]},{"rach_cr_timer",kept[12]},{"rach_rar_window",kept[13]}})
            if(!UiScreenTrace.accepts(kv[0],kv[1])||!"last".equals(UiScreenTrace.state(kv[1]))) throw new AssertionError(kv[0]);
        same("n/a",kept[4]);same("n/a",kept[8]);
        same("n/a",ExpertLteEvents.capture(cells,1100).rach(1)[6]); // No serving cell on the other SIM.
        same("n/a",ExpertLteEvents.capture(serving(525,55,1000),1100).rach(0)[17]); // Another PCI on the channel.
        SibCache.LTE.clear();
    }

    /** Counts and spacing of four reports of one field recording (SIM2): two came 23 ms apart and are different. */
    private static void fieldSequence() {
        L1CellScan cells=new L1CellScan();
        ota(cells,0x2d7,0x2c2,1000,r9(0,6,true));ota(cells,0x2d7,0x2c2,1023,r9(1,1,false));
        ota(cells,0x2d7,0x2c2,13736,r9(2,1,false));ota(cells,0x2d7,0x2c2,19174,r9(3,2,true));
        ExpertLteEvents s=ExpertLteEvents.capture(cells,20000);
        row("2 · да",s.r9(1,0));row("1 · нет",s.r9(1,1));row("1 · нет",s.r9(1,2));row("6 · да",s.r9(1,3));
        same("n/a",s.r9(0,0)[0]);
    }

    private static void icd(L1CellScan cells,int code,int slot,long now,int... body) {
        ByteBuffer b=CaCardTest.frame(code,slot).putInt(20,8+body.length);
        for(int i=0;i<body.length;i++) b.put(56+i,(byte)body[i]);
        cells.icd.record(b.array(),b.capacity(),now);
    }

    /** Order of a field recording (SIM2): handover fails on RACH, RLF 1, re-establishment, later RLF 2, then a reset. */
    private static void linkFailures() throws Exception {
        L1CellScan cells=new L1CellScan();
        int[] ho={1,2,0,0, 0x27,6,0,0, 0,0,0,0, 0x27,6,0,0, 0,0,0,0, 56,0,0,0};
        icd(cells,IcdScan.HANDOVER,1,1000,ho);
        ho[2]=2;ho[3]=4;
        icd(cells,IcdScan.HANDOVER,1,1100,ho);
        if(cells.icd.handovers()!=0) throw new AssertionError("failed handover counted as done");
        icd(cells,IcdScan.RLF,1,1101,1,1,1,0);
        icd(cells,IcdScan.RRC_STATE,1,1102,1,4,0x12);
        String[] a=ExpertLteEvents.capture(cells,1200).rach(1);
        same("RRC Reestablishment",a[1]);
        if(!a[18].endsWith(" · Handover failure")||!UiScreenTrace.accepts("rach_last_rlf",a[18])) throw new AssertionError(a[18]);
        same("n/a",ExpertLteEvents.capture(cells,1200).rach(0)[18]);
        icd(cells,IcdScan.RLF,1,1300,1,2,2,0);
        icd(cells,IcdScan.RLF,1,1400,1,0,7,0);              // counter reset
        icd(cells,IcdScan.RLF,1,1401,1,3,9,0);              // unknown cause
        icd(cells,IcdScan.RLF,1,1402,2,3,1,0);              // unknown version
        if(!ExpertLteEvents.capture(cells,1500).rach(1)[18].endsWith(" · RACH failure")) throw new AssertionError("reset or unknown record replaced the RLF");
        java.io.StringWriter w=new java.io.StringWriter();cells.icd.flush(w,"mtk.live");String log=w.toString();
        for(String part:new String[]{"lte_handover_failure\",\"sim\":2,\"elapsedMs\":1100,\"fromEarfcn\":1575,\"toEarfcn\":1575,\"toPci\":56,\"causeCode\":4",
            "lte_rlf\",\"sim\":2,\"elapsedMs\":1101,\"count\":1,\"causeCode\":1}","lte_rlf\",\"sim\":2,\"elapsedMs\":1300,\"count\":2,\"causeCode\":2}"})
            if(!log.contains(part)) throw new AssertionError("missing "+part+" in "+log);
        if(log.split("lte_rlf",-1).length!=3) throw new AssertionError("extra RLF rows");
        cells.icd.screenSince=1450;
        same("n/a",ExpertLteEvents.capture(cells,1500).rach(1)[18]);
        same("сигнализация",IcdScan.purpose(0x0d));same("данные",IcdScan.purpose(0x0e));
    }

    /** Synthetic handover command encoded from the TS 36.331 schema, with every optional part of the common settings. */
    private static void handoverSettings() throws Exception {
        SibCache.LTE.clear();
        String hex="220824463d9c82468ff38067e039aec3b201b4048648040b06ce5d628ab75960"; // -> 15772/35
        L1CellScan cells=serving(15772,35,1200);
        same("n/a",ExpertLteEvents.capture(cells,1210).rach(0)[6]);
        int n=hex.length()/2;
        ByteBuffer b=ByteBuffer.allocate(64+n).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(14,(short)0x2d6).putInt(16,525).putShort(20,(short)54).putInt(32,0x8d9a9a8f).putShort(36,(short)4)
            .putInt(38,0x2bf).putShort(42,(short)n);
        for(int i=0;i<n;i++) b.put(44+i,(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16));
        cells.ota.record(b.array(),b.capacity(),1201);
        String[] a=ExpertLteEvents.capture(cells,1210).rach(0);
        same("3",a[6]);same("6 дБ",a[7]);same("64 мс",a[12]);same("2 мс",a[13]);same("команда хэндовера",a[17]);
        same("7",a[21]);same("3 / 8",a[3]);
        if(!UiScreenTrace.accepts("rach_sib2_source",a[17])) throw new AssertionError(a[17]);
        java.io.StringWriter w=new java.io.StringWriter();cells.ota.flush(w,"mtk.live");
        String line=null;for(String x:w.toString().split("\n")) if(x.contains("targetRach")) line=x;
        org.json.JSONObject safe=LteReport.radioOta(new org.json.JSONObject(line));
        if(safe.getInt("earfcn")!=15772||safe.getInt("pci")!=35||safe.getJSONObject("targetRach").getInt("dedicatedPreamble")!=11||safe.toString().contains("hex"))
            throw new AssertionError(safe.toString());
        // In a later recording the same cell shows them as stored; the source cell gets nothing.
        a=ExpertLteEvents.capture(serving(15772,35,1000),1100).rach(0);
        same("3 ↺",a[6]);
        same("n/a",ExpertLteEvents.capture(serving(525,54,1000),1100).rach(0)[6]);
        SibCache.LTE.clear();
    }

    private static void attempt(L1CellScan c,int ps,int reason,int result,int n,long now) {
        c.icd.dmfRach("rach_reason_temp_lte",reason,ps,now);c.icd.dmfRach("rach_result",result,-1,now);
        c.icd.dmfRach("rach_attempt_counter",n,-1,now);
    }

    /** Order of a field journal (SIM2): connection 2,2,0, then a handover 1,1,1,0. */
    private static void dmfAttempts() throws Exception {
        L1CellScan c=new L1CellScan();
        attempt(c,1,0,1,1,900);                            // no RRC state yet
        same("n/a",ExpertLteEvents.capture(c,950).rach(1)[8]);
        icd(c,IcdScan.RRC_STATE,1,1000,1,3,0x0e);
        attempt(c,1,0,2,1,1010);attempt(c,1,0,2,2,1050);attempt(c,0,0,0,3,1100); // the last one near the other SIM's text
        String[] a=ExpertLteEvents.capture(c,1110).rach(1);
        same("Connection Request",a[1]);same("3",a[8]);same("Success",a[11]);
        if(!UiScreenTrace.accepts("rach_mac_status",a[16])||!UiScreenTrace.accepts("rach_reason",a[1])||UiScreenTrace.accepts("rach_reason","PRIVATE"))
            throw new AssertionError(a[16]);
        same("n/a",ExpertLteEvents.capture(c,1110).rach(0)[8]);
        icd(c,IcdScan.RRC_STATE,1,1200,1,4,0x20);
        attempt(c,-1,4,1,1,1300);                           // unknown SIM, the other one never seen: not shown
        same("3",ExpertLteEvents.capture(c,1310).rach(1)[8]);
        attempt(c,1,4,1,2,1320);attempt(c,-1,4,1,3,1340);attempt(c,-1,4,0,4,1360);
        a=ExpertLteEvents.capture(c,1370).rach(1);
        same("Handover",a[1]);same("4",a[8]);same("Success",a[11]);
        attempt(c,1,4,9,5,1380);attempt(c,1,7,0,6,1390);    // unknown codes
        same("4",ExpertLteEvents.capture(c,1400).rach(1)[8]);
        icd(c,IcdScan.RRC_STATE,0,1500,1,4,0x20);           // both connected: only undisputed ps_id counts
        attempt(c,-1,4,0,1,3000);
        same("4",ExpertLteEvents.capture(c,3010).rach(1)[8]);same("n/a",ExpertLteEvents.capture(c,3010).rach(0)[8]);
        c.icd.screenSince=4000;
        same("n/a",ExpertLteEvents.capture(c,4010).rach(1)[8]);
    }

    private static void ri(L1CellScan c,int band,int ri,int[] counters,long now) {
        c.icd.dmfRank("lte_dl_frequency_band",band,now);c.icd.dmfRank("rank_indicator",ri,now);
        for(int i=0;i<36;i++)c.icd.dmfRank("rank_indicator_cnt_"+i%4,counters[i],now);
    }
    private static void pcell(L1CellScan c,int slot,int earfcn,int pci,int cqi,long now) {
        ByteBuffer f=CaCardTest.frame(IcdScan.CA_MEAS,slot).putShort(76,(short)pci).putInt(80,earfcn).putShort(244,(short)-105);
        f.putShort(252,(short)4).putShort(254,(short)cqi).putShort(256,(short)-1).putShort(258,(short)2);
        c.icd.record(f.array(),f.capacity(),now);
    }
    private static String shares(L1CellScan c,int slot,long now) {
        return java.util.Arrays.toString(ExpertLteEvents.capture(c,now).rank(slot).counts);
    }

    /** Old totals of other bands and cells must never enter the shares; only the growth counts. */
    private static void rankShares() throws Exception {
        L1CellScan c=new L1CellScan();
        int[] n=new int[36];n[0]=340;n[1]=2325;n[4]=1940;n[5]=640;
        icd(c,IcdScan.RRC_STATE,1,1000,1,4,0x20);
        pcell(c,1,200,46,7,1010);
        ri(c,1,1,n,1100);
        same("[0, 0, 0, 0]",shares(c,1,1110));                 // the first block is only a baseline
        for(int i=0;i<3;i++) { n[1]++;ri(c,1,1,n,1200+i*100); }
        n[0]++;ri(c,1,0,n,1500);
        same("[1, 3, 0, 0]",shares(c,1,1510));same("[0, 0, 0, 0]",shares(c,0,1510));
        n[5]++;ri(c,3,1,n,1600);                               // B3 while the PCell is B1
        same("[1, 3, 0, 0]",shares(c,1,1610));
        n[1]++;n[4]++;ri(c,1,1,n,1700);                        // two rows at once
        n[1]++;ri(c,1,0,n,1800);                               // growth disagrees with the block's RI
        n[1]=5;ri(c,1,1,n,1900);                               // counters restarted
        same("[1, 3, 0, 0]",shares(c,1,1910));
        c.icd.dmfRank("lte_dl_frequency_band",1,1950);c.icd.dmfRank("rank_indicator",1,1950);
        c.icd.dmfRank("rank_indicator_cnt_0",0,1950);c.icd.dmfRank("rank_indicator_cnt_2",9,1950); // torn text
        n[1]++;ri(c,1,1,n,2000);
        same("[1, 4, 0, 0]",shares(c,1,2010));
        pcell(c,0,200,54,-1,2050);                             // the other SIM idles on the same band
        n[1]++;ri(c,1,1,n,2100);
        same("[1, 5, 0, 0]",shares(c,1,2110));
        pcell(c,0,200,54,9,2150);                              // it reports CQI, its RRC state was not seen
        n[1]++;ri(c,1,1,n,2200);
        same("[1, 5, 0, 0]",shares(c,1,2210));
        icd(c,IcdScan.RRC_STATE,0,2250,1,4,0x20);pcell(c,0,200,54,9,2260);
        n[1]++;ri(c,1,1,n,2300);                               // both connected on one band
        same("[1, 5, 0, 0]",shares(c,1,2310));same("[0, 0, 0, 0]",shares(c,0,2310));
        icd(c,IcdScan.RRC_STATE,0,2320,1,2,3);
        pcell(c,1,200,46,7,4900);
        n[1]+=30;ri(c,1,1,n,5000);                             // text was lost for 2.7 s: baseline only
        same("[1, 5, 0, 0]",shares(c,1,5010));
        same("[0, 0, 0, 0]",shares(c,1,12500));
        same("[1, 5, 0, 0]",java.util.Arrays.toString(sum(ExpertLteEvents.capture(c,12500).rank(1).seconds)));
        c.icd.screenSince=12400;
        same("[0, 0, 0, 0]",java.util.Arrays.toString(sum(ExpertLteEvents.capture(c,12500).rank(1).seconds)));
    }
    /** The recording starts inside a connection: no RRC state has been seen yet. */
    private static void rankBeforeRrc() throws Exception {
        L1CellScan c=new L1CellScan();
        int[] n=new int[36];
        pcell(c,0,525,54,7,1000);pcell(c,1,3048,340,-1,1010);
        ri(c,1,1,n,1100);n[1]++;ri(c,1,1,n,1200);
        same("[0, 1, 0, 0]",shares(c,0,1210));same("[0, 0, 0, 0]",shares(c,1,1210));
        pcell(c,0,525,54,-1,1250);                             // no CQI and no RRC state: nobody is known to be connected
        n[1]++;ri(c,1,1,n,1300);
        same("[0, 1, 0, 0]",shares(c,0,1310));
        icd(c,IcdScan.RRC_STATE,0,1400,1,2,3);pcell(c,0,525,54,7,1410); // a seen IDLE state outweighs the CQI
        n[1]++;ri(c,1,1,n,1500);
        same("[0, 1, 0, 0]",java.util.Arrays.toString(sum(ExpertLteEvents.capture(c,1510).rank(0).seconds)));
    }
    private static int[] sum(int[][] seconds) {
        int[] all=new int[4];
        for(int[] s:seconds)for(int i=0;i<4;i++)all[i]+=s[i];
        return all;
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

    /** Details of a message: every field by name, no identities, a cut message keeps its readable part. */
    private static void details() throws Exception {
        RrcTree tree=new RrcTree(new java.io.FileInputStream("assets/lte_rrc.bin"));
        byte[] request={0x4a,(byte)0xbc,(byte)0xde,(byte)0xf0,0x12,0x36};
        String t=new LteSignal("RRC Connection Request","12:00:00.000",true,0x2c1,1425,352,null,request).details(tree);
        for(String v:new String[]{"RRC Connection Request","arfcn: 1425","pci: 352","OTA_LTE_RRC_UL_CCCH","rrcConnectionRequest","m-TMSI: 'CDEF0123'H","mmec: 'AB'H","establishmentCause: mo-Signalling"})
            if(!t.contains(v))throw new AssertionError(v+" in "+t);
        if(t.toLowerCase(java.util.Locale.ROOT).contains("abcdef")||t.contains("10101011"))throw new AssertionError("identity shown");
        t=tree.text(0x2c1,java.util.Arrays.copyOf(request,3));
        if(!t.contains("rrcConnectionRequest")||!t.contains("дальше не разобрано"))throw new AssertionError("cut message "+t);
        if(tree.text(0x999,request)!=null)throw new AssertionError("unknown channel");
        t=new LteSignal("Attach Request","12:00:00.000",true,LteSignal.NAS,-1,-1,null,request).details(tree);
        if(t.contains("4a")||!t.contains("не разбираются"))throw new AssertionError("NAS bytes "+t);
        for(String v:new String[]{"imei","locationInfo-r10","ssid-r15"})
            if(!RrcTree.hidden(v))throw new AssertionError(v);
        for(String v:new String[]{"c-RNTI","s-TMSI","plmn-Identity","cellIdentity","locationAreaCode","resourceAllocationOffset","drb-Identity","physCellId"})
            if(RrcTree.hidden(v))throw new AssertionError(v);
    }

    /** AMBR, bearer state and phone bands; the rate octets are those of the captures of 23.12.2026, the APN is made up. */
    private static void profile() throws Exception {
        same("256 Mbps / 256 Mbps",LteNas.ambrText(new long[]{LteNas.ambrRate(0xfe,0xfa,0),LteNas.ambrRate(0xfe,0xfa,0)}));
        same("1660 Mbps / 2000 Mbps",LteNas.ambrText(new long[]{LteNas.ambrRate(0xfe,0xb6,6),LteNas.ambrRate(0xfe,0xe2,7)}));
        same("8.7 Mbps / 128 kbps",LteNas.ambrText(new long[]{LteNas.ambrRate(0xfe,1,0),LteNas.ambrRate(0x48,0,0)}));
        if(LteNas.ambrRate(0,0,0)!=-1||LteNas.ambrRate(0xfe,0xfb,0)!=-1)throw new AssertionError("reserved rates");
        java.util.Arrays.asList(5,6).forEach(UeProfile.SAVED::remove);
        UeProfile.SUBSCRIPTION.set(0,5);UeProfile.SUBSCRIPTION.set(1,-1);
        L1CellScan cells=new L1CellScan();
        int[] data={0x52,1,0xc1,1,8,2,1,0x78,5,1,10,0,0,1,0x5d,1,0,0x32,3,0x84,0x34,1,0,0x5e,4,0xfe,0xfe,0xfa,0xfa,0x58,0x32,0x27,1,0x80};
        ota(cells,0x131,0x321,1000,data);
        ota(cells,0x131,0x321,1100,0x62,2,0xc1,1,5,2,1,0x79,5,1,10,0,0,2,0x5e,6,0xfe,0xfe,0xc2,0xc2,1,1); // IMS
        ExpertLteEvents e=ExpertLteEvents.capture(cells,1200);
        same("Default",e.sessions(0)[0][0]);same("Active Pending",e.sessions(0)[0][3]);
        same("256 Mbps / 256 Mbps",e.sessions(0)[0][5]);same("400 Mbps / 400 Mbps",e.sessions(0)[1][5]);
        same("x",e.sessions(0)[0][4]);same("10.0.0.1",e.sessions(0)[0][6]);
        same("256 Mbps / 256 Mbps",e.ambr(0));
        ota(cells,0x131,0x321,1300,0x52,0,0xc2);
        same("Active",ExpertLteEvents.capture(cells,1400).sessions(0)[0][3]);
        ota(cells,0x14f,0x321,1500,7,0x45,0x0a,11,1,2,3,4,5,6,7,8,9,10,11); // IMSI detach only
        same("8",ExpertLteEvents.capture(cells,1600).sessions(0)[0][1]);
        ota(cells,0x14f,0x321,1700,7,0x45,0x09,11,1,2,3,4,5,6,7,8,9,10,11);
        e=ExpertLteEvents.capture(cells,1800);
        same("n/a",e.sessions(0)[0][1]);
        if(!e.ambr(0).matches("256 Mbps / 256 Mbps ↺ \\d\\d\\.\\d\\d")||!UiScreenTrace.accepts("ambr",e.ambr(0)))throw new AssertionError(e.ambr(0));
        // Another recording: the same card has the saved value, another card and an unknown one have none.
        cells=new L1CellScan();
        if(ExpertLteEvents.capture(cells,1).ambr(0)==null)throw new AssertionError("saved AMBR");
        UeProfile.SUBSCRIPTION.set(0,6);
        if(ExpertLteEvents.capture(cells,2).ambr(0)!=null)throw new AssertionError("AMBR of another card");
        UeProfile.SUBSCRIPTION.set(0,-1);
        if(ExpertLteEvents.capture(cells,3).ambr(0)!=null)throw new AssertionError("AMBR of an unknown card");
        for(int cut=3;cut<data.length;cut++) { // a cut message never gives a rate that is not in it
            byte[] b=new byte[cut];for(int i=0;i<cut;i++)b[i]=(byte)data[i];
            long[] v=LteNas.ambr(b,0,cut);
            if(v!=null&&(v[0]!=256000||v[1]!=256000))throw new AssertionError("cut "+cut);
        }
        // UE-EUTRA-Capability up to the band list: rel15, category 4, ROHC, PHY, then bands 1, 7 and 20.
        RrcTree tree=new RrcTree(new java.io.FileInputStream("assets/lte_rrc.bin"));
        StringBuilder bits=new StringBuilder("0"+"0"+"0111"+"011"+"0"+"0"+"000000000"+"00"+"000010");
        for(int band:new int[]{1,7,20})bits.append(String.format("%6s",Integer.toBinaryString(band-1)).replace(' ','0')).append('0');
        same("1,7,20",tree.bands(pack(bits.toString())));
        same("null",String.valueOf(tree.bands(pack(bits.substring(0,bits.length()-9))))); // the list is not complete
        // UL MIMO: only a complete message with combinations tells.
        String cap="supportedBandCombination-r10: 1 элемент\nbandParametersUL-r10: 1 элемент\n";
        if(RrcTree.ulPorts(cap)!=1||RrcTree.ulPorts(cap+"supportedMIMO-CapabilityUL-r10: twoLayers")!=2||RrcTree.ulPorts(cap+"… дальше не разобрано\n")!=0
            ||RrcTree.ulPorts("ue-Category: 4")!=0||RrcTree.ulPorts(null)!=0)throw new AssertionError("UL ports");
        // Categories, combinations and modulations; indents tell the place, as RrcTree writes them.
        String can=String.join("\n","ue-Category: 4","rf-Parameters","  supportedBandListEUTRA: 3 элем.","    [0]","      bandEUTRA: 3","    [1]","      bandEUTRA: 7","    [2]","      bandEUTRA: 64",
            "  supportedBandListEUTRA-v9e0: 3 элем.","    [0]","    [1]","    [2]","      bandEUTRA-v9e0: 66","ue-Category-v1020: 7",
            "  supportedBandCombination-r10: 2 элем.","    [0]: 1 элемент","      [0]","        bandEUTRA-r10: 3","        bandParametersUL-r10: 1 элемент","          [0]","            ca-BandwidthClassUL-r10: a",
            "        bandParametersDL-r10: 1 элемент","          [0]","            ca-BandwidthClassDL-r10: a","            supportedMIMO-CapabilityDL-r10: fourLayers",
            "    [1]: 2 элем.","      [0]","        bandEUTRA-r10: 3","        bandParametersDL-r10: 1 элемент","          [0]","            ca-BandwidthClassDL-r10: c","            supportedMIMO-CapabilityDL-r10: twoLayers",
            "      [1]","        bandEUTRA-r10: 7","        bandParametersUL-r10: 1 элемент","          [0]","            ca-BandwidthClassUL-r10: a","        bandParametersDL-r10: 1 элемент","          [0]","            ca-BandwidthClassDL-r10: a",
            "  supportedBandListEUTRA-v1250: 3 элем.","    [0]","      dl-256QAM-r12: supported","    [1]","    [2]","      dl-256QAM-r12: supported","      ul-64QAM-r12: supported",
            "ue-CategoryDL-r12: 12","ue-CategoryUL-r12: 13","ue-CategoryDL-v1330: 18","ue-CategoryUL-v1430: n18",
            "  supportedBandCombination-v1430: 2 элем.","    [0]","    [1]","      bandParameterList-v1430: 2 элем.","        [0]","        [1]","          ul-256QAM-r14: supported",
            "supportedBandListEN-DC-r15: 1 элемент","  [0]","    bandNR-r15: 78");
        UeCapability uc=UeCapability.read(can);
        same("18|18|3|3,66|66|7|78|3Au;3C 7Au",uc.pack());same(uc.pack(),UeCapability.unpack(uc.pack()).pack());
        same("3 3 1",uc.most(0)+" "+uc.most(7)+" "+uc.mostUl());same("[3C+7A]",uc.best(7).toString());
        if(uc.most(20)!=0||!uc.best(20).isEmpty()||UeCapability.read(can+"\n… дальше не разобрано")!=null||UeCapability.read(null)!=null||UeCapability.unpack("1|2")!=null)throw new AssertionError("capability");
        if(ExpertLteEvents.capture(new L1CellScan(),4).ulAntennas()!=null)throw new AssertionError("UL ports unknown");
        UeProfile.SUBSCRIPTION.set(0,5);
        if(!UeProfile.keepUl(0,1)||UeProfile.keepUl(0,1)||UeProfile.keepUl(1,1)||UeProfile.SAVED.get(5).ambr==null)throw new AssertionError("UL ports kept");
        UeProfile.keep(0,null,0,"1,3",Long.MAX_VALUE);
        same("1",ExpertLteEvents.capture(new L1CellScan(),5).ulAntennas());
        if(!UiScreenTrace.accepts("ul_antennas","1"))throw new AssertionError("UL antennas in the journal");
        if(!UeProfile.keepCaps(0,uc.pack(),1000)||UeProfile.keepCaps(0,uc.pack(),2000)||UeProfile.keepCaps(1,uc.pack(),1000))throw new AssertionError("capability kept");
        ExpertLteEvents told=ExpertLteEvents.capture(new L1CellScan(),5);
        if(told.caps(0).dl!=18||told.capsDate(0).isEmpty()||told.caps(1)!=null||UeProfile.SAVED.get(5).ulPorts!=1)throw new AssertionError("saved capability");
        UeProfile.keepUl(0,2);
        if(ExpertLteEvents.capture(new L1CellScan(),6).ulAntennas()!=null)throw new AssertionError("UL MIMO is not a count");
        UeProfile.SAVED.remove(5);UeProfile.SUBSCRIPTION.set(0,-1);
        bits.setLength(bits.length()-7);bits.append("1111110"); // 64 without its number
        same("null",String.valueOf(tree.bands(pack(bits.toString()))));
    }
    private static void raRnti() {
        // TS 36.211 table 5.7.1-2: 3 is subframe 1, 20 is 4, 5 is 7, 6 is 1 and 6, 15 is 9, 57 is 1, 4 and 7.
        same("2",LteSib.raRnti(3,525));same("5",LteSib.raRnti(20,1724));same("8",LteSib.raRnti(5,3250));same("2 / 7",LteSib.raRnti(6,3048));
        same("10",LteSib.raRnti(15,525));same("2 / 5 / 8",LteSib.raRnti(57,525));
        for(int i:new int[]{-1,12,14,30,46,60,62,64})if(LteSib.raRnti(i,525)!=null)throw new AssertionError("index "+i);
        if(LteSib.raRnti(3,38000)!=null)throw new AssertionError("TDD");
        for(String v:new String[]{"2","2 / 7","2 / 5 / 8 ↺"})if(!UiScreenTrace.accepts("rach_ra_rnti",v))throw new AssertionError(v);
    }
    private static void textBearers() {
        L1CellScan c=new L1CellScan();
        java.util.Map<Integer,Long> none=new java.util.HashMap<>();
        c.icd.dmfBearer("qci",8,0,100,1000);c.icd.dmfBearer("eps_bearer_id",5,0,166,1000);
        c.icd.dmfBearer("qci",9,0,300,1000);c.icd.dmfBearer("eps_bearer_id",6,1,366,1000);     // the mark changed in between
        c.icd.dmfBearer("qci",9,0,500,1000);c.icd.dmfBearer("eps_bearer_id",6,0,900,1000);     // another record
        c.icd.dmfBearer("qci",0,0,1000,1000);c.icd.dmfBearer("eps_bearer_id",6,0,1066,1000);   // no bearer
        same("{5=8}",c.icd.textBearers(0,none).toString());same("{}",c.icd.textBearers(1,none).toString());
        ExpertLteEvents e=ExpertLteEvents.capture(c,1100);
        same("8",e.sessions(0)[0][1]);same("5",e.sessions(0)[0][2]);same("Active",e.sessions(0)[0][3]);same("n/a",e.sessions(0)[0][0]);
        none.put(5,1500L);same("{}",c.icd.textBearers(0,none).toString());
        c.icd.dmfBearer("qci",8,0,2000,1600);c.icd.dmfBearer("eps_bearer_id",5,0,2066,1600);
        same("{5=8}",c.icd.textBearers(0,none).toString());
        // Beside the data connection known from Android, and a message of the network goes first.
        String[][] rows={{"Default","n/a","n/a","Active","x","n/a","n/a"},{"Default","n/a","n/a","Active","ims","n/a","n/a"},{"n/a","n/a","n/a","n/a","n/a","n/a","n/a"}};
        java.util.Map<Integer,Integer> text=new java.util.TreeMap<>();text.put(5,8);
        ExpertLteEvents.textBearers(rows,2,text);
        same("8",rows[0][1]);same("5",rows[0][2]);same("n/a",rows[1][1]);same("n/a",rows[2][1]);
        rows[0][1]="9";ExpertLteEvents.textBearers(rows,2,text);same("9",rows[0][1]);same("n/a",rows[2][1]);
        ota(c,0x131,0x321,3000,0x52,1,0xcd,5);
        same("{}",c.icd.textBearers(0,c.ota.expertClosed(0)).toString());
    }
    /** Made-up identities: on the screen, saved per SIM card, never in the journal. */
    private static void identities() throws Exception {
        NasIds.SAVED.clear();UeProfile.SUBSCRIPTION.set(0,7);UeProfile.SUBSCRIPTION.set(1,-1);
        L1CellScan cells=new L1CellScan();
        ota(cells,0x14f,0x321,900,7,0x56,8,0x29,0x10,0x32,0x54,0x76,0x98,0x10,0x32);
        ota(cells,0x14f,0x321,950,7,0x49,1,0x5a,0x49,0x50,11,0xf6,0x52,0xf0,0x99,0x80,0xff,0x98,1,2,3,4,0x54,1,0);
        ota(cells,0x131,0x321,1000,0x52,1,0xc1,1,8,2,1,0x78,5,1,10,0,0,1,0x5e,2,0xfe,0xfe);
        ota(cells,0x131,0x321,1100,0x62,2,0xc1,1,5,4,3,0x69,0x6d,0x73,5,1,10,0,0,2,0x27,8,0x80,0,12,4,10,1,2,3);
        ExpertLteEvents e=ExpertLteEvents.capture(cells,1200);
        same("201234567890123",e.ids(0).imsi.replaceFirst("^2","2"));
        same("250 99 80FF 98 01020304",e.ids(0).guti.text());
        same("x",e.sessions(0)[0][4]);same("10.0.0.1",e.sessions(0)[0][6]);same("ims",e.sessions(0)[1][4]);
        same("10.1.2.3",e.ids(0).ims.pcscf.get(0));
        // The same S-TMSI in an RRC request keeps the full GUTI, another one leaves the MME group unknown.
        ota(cells,0x2d6,0x2c1,1300,0x49,0x80,0x10,0x20,0x30,0x46);
        same("250 99 80FF 98 01020304",ExpertLteEvents.capture(cells,1400).ids(0).guti.text());
        ota(cells,0x2d6,0x2c1,1500,0x49,0x80,0x10,0x20,0x30,0x56);
        same("- - - 98 01020305",ExpertLteEvents.capture(cells,1600).ids(0).guti.text());
        java.io.StringWriter out=new java.io.StringWriter();
        cells.ota.flush(out,"mtk.live");
        StringBuilder text=new StringBuilder(out.toString());
        cells.ota.overview(text);
        for(String secret:new String[]{"2012345","01020304","16909060","10.0.0.1","10.1.2.3","ims\""})
            if(text.indexOf(secret)>=0)throw new AssertionError("journal has "+secret);
        String details="";
        for(LteSignal m:e.signaling(0))details+=m.details(null);
        if(!details.contains("IMSI: 2")||!details.contains("APN: x")||!details.contains("GUTI: 250 99"))throw new AssertionError(details);
        cells=new L1CellScan();
        e=ExpertLteEvents.capture(cells,1);
        same("x",e.sessions(0)[0][4]);
        if(!e.sessions(0)[0][3].startsWith("↺")||e.ids(0).gutiDate.isEmpty())throw new AssertionError("saved without a date");
        UeProfile.SUBSCRIPTION.set(0,8);
        e=ExpertLteEvents.capture(cells,2);
        if(e.ids(0).imsi!=null||e.ids(0).guti!=null||!"n/a".equals(e.sessions(0)[0][4]))throw new AssertionError("another card");
        NasIds.siminfo("Row: 0 _id=8, imsi=250000000000001\nRow: 1 _id=9, imsi=NULL\n");
        same("250000000000001",ExpertLteEvents.capture(cells,3).ids(0).imsi);
        // Zeros written by the modem over the values are not values.
        cells=new L1CellScan();
        ota(cells,0x14f,0x321,900,7,0x56,8,9,0,0,0,0,0,0,0);
        ota(cells,0x131,0x321,1000,0x52,1,0xc1,1,8,2,1,0x78,5,1,0,0,0,0,0x27,8,0x80,0,12,4,0,0,0,0);
        e=ExpertLteEvents.capture(cells,1100);
        same("250000000000001",e.ids(0).imsi);same("n/a",e.sessions(0)[0][6]);same("x",e.sessions(0)[0][4]);
        if(!e.ids(0).pdns.get(5).pcscf.isEmpty())throw new AssertionError("zero P-CSCF");
        // The same connection and IMS from Android; the Wi-Fi line and the other SIM do not count.
        String agent="  NetworkAgentInfo{network{101}  handle{1}  ni{MOBILE[LTE] CONNECTED extra: %s}  Score(50)  created 1 lp{{InterfaceName: ccmni0 LinkAddresses: [ %s ] "
            +"DnsAddresses: [ /9.9.9.9 ] %sRoutes: [ 0.0.0.0/0 -> 10.7.7.7 ccmni0 ]}} nc{[ Transports: CELLULAR Capabilities: %s Specifier: <TelephonyNetworkSpecifier [mSubId = %d]>]}}\n";
        NasIds.take(String.format(agent,"x","10.0.0.9/32,fe80::1/64,2001:db8::1/64","","SUPL&INTERNET&NOT_VPN",8)
            +String.format(agent,"ims","10.0.0.8/32","PcscfAddresses: [ /10.5.5.5,/10.5.5.6 ] ","IMS&NOT_VPN",8)
            +String.format(agent,"other","10.0.0.7/32","","INTERNET",9)
            +"  NetworkAgentInfo{network{99} ni{WIFI CONNECTED} lp{{LinkAddresses: [ 192.168.0.2/24 ]}} nc{[ Transports: WIFI Capabilities: INTERNET]}}\n");
        e=ExpertLteEvents.capture(cells,1200);
        same("10.0.0.9 · 2001:db8::1",e.sessions(0)[0][6]);same("8",e.sessions(0)[0][1]);
        same("ims",e.sessions(0)[1][4]);same("10.0.0.8",e.sessions(0)[1][6]);same("n/a",e.sessions(0)[2][4]);
        same("10.5.5.6",NasIds.net(0,true).pcscf.get(1));same("9.9.9.9",NasIds.net(0,false).dns.get(0));
        e=ExpertLteEvents.capture(new L1CellScan(),1);
        same("Active",e.sessions(0)[0][3]);same("5",e.sessions(0)[0][2]);
        NasIds.take("");
        NasIds.SAVED.clear();UeProfile.SUBSCRIPTION.set(0,-1);
        byte[] whole={7,0x42,1,0x49,6,0,0x52,(byte)0xf0,(byte)0x99,1,2,0,1,9,0x50,11,(byte)0xf6,0x52,(byte)0xf0,(byte)0x99,1,2,3,4,5,6,7};
        same("250 99 0102 03 04050607",NasIds.guti("Attach Accept",whole,0,whole.length).text());
        for(int cut=0;cut<whole.length;cut++)if(NasIds.guti("Attach Accept",whole,0,cut)!=null)throw new AssertionError("cut GUTI "+cut);
    }
    private static byte[] pack(String bits) {
        byte[] b=new byte[(bits.length()+7)/8];
        for(int i=0;i<bits.length();i++)if(bits.charAt(i)=='1')b[i/8]|=(byte)(0x80>>i%8);
        return b;
    }

    public static void main(String[] args) throws Exception {
        raRnti();textBearers();previousAccess();reportHistory();fieldSequence();storedSib2();linkFailures();handoverSettings();dmfAttempts();rankShares();rankBeforeRrc();macFailure();profile();identities();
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
        same("Active Pending",got.sessions(1)[0][3]);
        same("n/a",got.sessions(1)[0][6]);
        boolean report=false;
        for(LteSignal m:got.signaling(0)) report|=m.name.equals("Measurement Report")&&m.uplink;
        if(!report) throw new AssertionError("uplink report listed");
        if(got.signaling(0).size()!=2 || got.signaling(1).size()!=2)
            throw new AssertionError("known stack isolation / NAS framing");
        ota(cells,0x132,0x321,1600,0x52,1,0xcd,36);
        same("n/a",ExpertLteEvents.capture(cells,1700).sessions(1)[0][1]);
        same("9",got.sessions(1)[0][1]); // prior snapshot immutable
        got.sessions(1)[0][1]="mutated";
        same("9",got.sessions(1)[0][1]);
        same("n/a",ExpertLteEvents.EMPTY.rach(0)[0]);
        if(!ExpertLteEvents.EMPTY.signaling(0).isEmpty()) throw new AssertionError("empty state");
        details();
        System.out.println("PASS expert RACH placeholders, LTE signaling directions and SIM isolation, validated EPS QoS");
    }
}
