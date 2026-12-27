package dev.hardscan.radio;

import java.nio.*;
import java.io.*;
import java.util.zip.*;
import java.lang.reflect.Proxy;

public class CaCardTest {
    static IcdScan scan=new IcdScan();
    static ByteBuffer frame(int code,int slot){
        ByteBuffer b=ByteBuffer.allocate(1100).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(14,(short)0xd673).putShort(10,(short)(0x3b0+slot)).putInt(16,16).putInt(20,1024);
        b.putInt(44,code==0x415f?code:code+slot);
        return b;
    }
    static void send(ByteBuffer b,long ms){scan.record(b.array(),1100,ms);}
    static void configure(int pci,int flag,long ms){
        for(int i=0;i<2;i++)
            send(frame(0x5c401,0).put(57,(byte)i).putInt(60,i==0?1724:3250)
                .putShort(88,(short)(i==0?21:pci)),ms);
        send(frame(0x5c415,0).put(59,(byte)1).putInt(60,1724).putShort(64,(short)21)
            .putInt(76,3250).putShort(80,(short)pci).put(85,(byte)flag).putInt(96,1),ms);
        send(frame(0x415f,0).putShort(76,(short)21).putInt(80,1724)
            .putShort(108,(short)pci).putInt(112,3250)
            .putShort(244,(short)-90).putShort(436,(short)-110),ms);
    }
    static void dl(int slot,int cw,int index,int bps,int tb,long ms){
        send(frame(cw==0?0x5c01d:0x5c021,slot).putInt(56,index<<22)
            .putInt(60,bps).putShort(65,(short)(tb<<6)),ms);
    }
    static RadioState.Snap snap(long ms){
        RadioState.Snap s=new RadioState.Snap();s.nowMs=ms;
        scan.fill(s.sims[0],0,ms);return s;
    }
    static void expect(RadioState.Snap s,String expected){
        StringBuilder actual=new StringBuilder();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text")){
                    String v=(String)args[0];
                    if(v.contains("Приём по PDSCH"))actual.append("+");
                    if(v.contains("Приём не подтверждён"))actual.append("-");
                }
                return 0f;
            });
        RadioGraph.draw(p,s,392,1,null);
        if(!expected.equals(actual.toString()))throw new AssertionError(expected+" vs "+actual);
    }
    /** 0x415f: four antennas; -140, -145 and SINR -20 on every antenna mean no measurement. */
    static void antennas(){
        scan=new IcdScan();
        ByteBuffer b=frame(0x415f,0).putShort(76,(short)21).putInt(80,1724).putShort(244,(short)-90).putShort(248,(short)4);
        int[] rsrp={-91,-90,-102,-95},rssi={-80,-81,-92,-85};
        for(int i=0;i<4;i++)b.putShort(390+2*i,(short)rsrp[i]).putShort(382+2*i,(short)rssi[i]).putShort(398+2*i,(short)(3+i));
        send(b,1000);
        RadioState.Carrier c=snap(1100).sims[0].carriers.get(0);
        if(!"-91 / -90 / -102 / -95".equals(c.rxPower)||!"3 / 4 / 5 / 6".equals(c.rxSinr)||ExpertLte.antennaCount(c.rxPower)!=4)throw new AssertionError(c.rxPower+" "+c.rxSinr);
        b.putShort(394,(short)-145).putShort(396,(short)-145);
        for(int i=0;i<4;i++)b.putShort(398+2*i,(short)-20);
        send(b,1200);
        c=snap(1300).sims[0].carriers.get(0);
        if(!"-91 / -90 / — / —".equals(c.rxPower)||!"-80 / -81 / — / —".equals(c.rxRssi)||c.rxSinr!=null||c.sinr!=4)throw new AssertionError(c.rxPower+" "+c.rxRssi+" "+c.rxSinr);
        for(int i=0;i<4;i++)b.putShort(390+2*i,(short)-140);
        b.putShort(248,(short)-20);
        send(b,1400);
        c=snap(1500).sims[0].carriers.get(0);
        if(c.rxPower!=null||c.rsrp!=-90||c.sinr!=RadioState.NONE)throw new AssertionError("filled antennas "+c.rxPower+" "+c.sinr);
    }
    static void exports() throws Exception {
        scan=new IcdScan();
        dl(0,1,0,0,0,1);dl(0,1,1,-1,0,2);dl(0,0,1,0,1023,3);
        dl(1,0,2,0,0,4);
        java.io.StringWriter rows=new java.io.StringWriter();
        scan.flush(rows,"mtk.live");
        if(rows.toString().trim().contains("\n"))throw new AssertionError();
        org.json.JSONObject zero=new org.json.JSONObject(rows.toString());
        if(zero.getInt("sim")!=2 || zero.getInt("cellIndex")!=2 || zero.getInt("codeword")!=0
            || zero.getInt("bps")!=0 || zero.getInt("tb")!=0 || zero.has("pci"))throw new AssertionError();
        java.nio.file.Path dir=java.nio.file.Files.createTempDirectory("radio-export");
        java.io.File log=dir.resolve("live-1.jsonl").toFile(), out=dir.resolve("test.jsonl").toFile();
        String expected="[-94,null,-97,null]";
        String input=rows+"{\"source\":\"mtk.live.lte_cc_meas\",\"sim\":1,\"carriers\":[{"+
                "\"cc\":1,\"rssiRx\":"+expected+",\"rsrpRx\":[-94,null,-97,null,12],"+
                "\"sinrRx\":[-94,\"PRIVATE\",-97,{\"id\":1}]}]}\n"+
                "{\"source\":\"mtk.session\",\"timeMs\":1,\"result\":\"\"}\n";
        java.nio.file.Files.write(log.toPath(),input.getBytes("UTF-8"));
        for(int i=0;i<2;i++){
            if(i==0)LteReport.write(log,out);else UploadQueue.journal(log,out);
            java.util.List<String> lines=java.nio.file.Files.readAllLines(out.toPath());
            org.json.JSONObject z=new org.json.JSONObject(lines.get(0));
            if(z.getInt("cellIndex")!=2 || z.getInt("bps")!=0 || z.getInt("tb")!=0)throw new AssertionError();
            org.json.JSONObject cc=new org.json.JSONObject(lines.get(1)).getJSONArray("carriers").getJSONObject(0);
            for(String key:new String[]{"rssiRx","rsrpRx","sinrRx"})
                if(!expected.equals(cc.getJSONArray(key).toString()))throw new AssertionError(key);
        }
        java.nio.file.Files.delete(log.toPath());java.nio.file.Files.delete(out.toPath());java.nio.file.Files.delete(dir);
        System.out.println("PASS LTE + live antenna positions and secondary PDSCH zero");
    }
    static byte[] nsg(ByteBuffer b){
        int n=b.capacity();
        b.put(0,(byte)0x15).putInt(1,n).putShort(6,(short)0xf8f8);
        return ByteBuffer.allocate(20+n).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x47534e21).putInt(0x10efcaac).putInt(n).putLong(16).put(b.array()).array();
    }
    static DmfTrace read(byte[] data,String expected) throws IOException {
        StringWriter out=new StringWriter();
        DmfTrace trace=new DmfTrace(out);
        trace.read(new ByteArrayInputStream(data));
        if(!out.toString().contains(expected))throw new AssertionError(expected);
        return trace;
    }
    static void reject(byte[] data) throws IOException {
        try{read(data,"");throw new AssertionError("accepted invalid trace");}
        catch(IOException expected){}
    }
    static ByteBuffer clock(int tick){
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).put(5,(byte)5)
            .putShort(8,(short)0x101).putInt(10,tick);
    }
    static byte[] trace(ByteBuffer... frames){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(ByteBuffer b:frames){
            byte[] data=nsg(b);
            if(b.capacity()==16)data[27]=(byte)0xfd;
            int skip=out.size()==0?0:4;
            out.write(data,skip,data.length-skip);
        }
        return out.toByteArray();
    }
    static void pdschImport() throws IOException {
        ByteBuffer cfg=frame(0x5c415,0).put(59,(byte)1).putInt(60,1724).putShort(64,(short)21)
            .putInt(76,3250).putShort(80,(short)31).putInt(96,1);
        ByteBuffer pc=frame(0x5c401,0).putInt(60,1724).putShort(88,(short)21);
        ByteBuffer sc=frame(0x5c401,0).put(57,(byte)1).putInt(60,3250).putShort(88,(short)31);
        ByteBuffer yes=frame(0x5c01d,0).putInt(56,1<<22).putInt(60,100);
        ByteBuffer tb=frame(0x5c021,0).putInt(56,1<<22).putShort(65,(short)64);
        ByteBuffer zero=frame(0x5c01d,0).putInt(56,1<<22);
        ByteBuffer other=frame(0x5c01d,1).putInt(60,10);
        ByteBuffer changed=frame(0x5c401,0).put(57,(byte)1).putInt(60,3250).putShort(88,(short)32);
        byte[] first=trace(clock(10),cfg,clock(20),pc,sc,yes,clock(30),yes,tb,zero,other);
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(buf)){
            z.putNextEntry(new ZipEntry("a.log"));z.write(first);
            z.putNextEntry(new ZipEntry("b.log"));z.write(trace(clock(40),yes,zero));
        }
        String s=read(buf.toByteArray(),"nsg.lte_pdsch_stats").importDetails();
        if(!s.contains("строк: 7") || !s.contains("SIM 1 · SCell 1 · 3250/31 · приём: 2 · 0/0: 1")
            || !s.contains("SIM 1 · SCell 1 · приём: 2 · 0/0: 1") || !s.contains("SIM 2 · PCell · приём: 1"))
            throw new AssertionError(s);
        for(ByteBuffer gap:new ByteBuffer[]{changed,clock(1),frame(IcdScan.HANDOVER,0),
                frame(0x5c401,0).putInt(60,-1).putShort(88,(short)-1),clock(1000000)}){
            s=read(trace(clock(10),cfg,clock(20),pc,sc,clock(30),gap,yes),"nsg.lte_pdsch_stats").importDetails();
            if(!s.contains("Без привязки") || s.contains("3250/31"))throw new AssertionError(s);
        }
        s=read(trace(cfg,pc,sc,yes,tb),"nsg.lte_pdsch_stats").importDetails();
        if(!s.contains("Без привязки") || !s.contains("приём: 2"))throw new AssertionError(s);
        System.out.println("PASS NSG PDSCH rows, ticks, CW, SIM, PCI, release, handover and ZIP boundaries");
    }
    static void imports() throws IOException {
        byte[] cc=nsg(frame(0x415f,0).putShort(76,(short)21).putInt(80,1724).putShort(244,(short)-90));
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try(GZIPOutputStream gz=new GZIPOutputStream(buf)){gz.write(cc);}
        byte[] gz=buf.toByteArray();
        buf.reset();
        try(ZipOutputStream z=new ZipOutputStream(buf)){
            z.putNextEntry(new ZipEntry("a.log.gz"));z.write(gz);
        }
        for(byte[] data:new byte[][]{cc,gz,buf.toByteArray()}){
            DmfTrace t=read(data,"nsg.lte_cc_meas");
            if(t.events!=0 || t.blerCounterReports!=0 || !t.importSummary().contains("LTE ICD: 1"))
                throw new AssertionError(t.importSummary());
        }
        read(nsg(frame(0x5c401,0).putInt(60,1724).putShort(88,(short)21)),"nsg.lte_cell_identity");
        read(nsg(frame(0x5c415,0).put(59,(byte)1).putInt(60,1724).putInt(76,3250).putInt(96,1)),"nsg.lte_ca_config");
        read(nsg(frame(0x5c01d,0).putInt(60,100)),"nsg.lte_pdsch_stats");
        read(nsg(frame(0x5c229,0).putInt(60,1).putInt(64,1000)),"nsg.lte_rlc_ul");
        if(read("!NSG[CODE DMF] serv_earfcn=1724\0".getBytes("US-ASCII"),"serv_earfcn").events!=1)
            throw new AssertionError("DMF");
        reject(new byte[0]);reject("!NSG".getBytes("US-ASCII"));
        reject(nsg(frame(0,0)));reject(nsg(frame(0x415f,0)));reject(nsg(frame(0x5c01d,0)));
        reject(nsg(frame(0x5c01d,0).putInt(60,-1)));
        reject(java.util.Arrays.copyOf(cc,cc.length-1));
        gz[gz.length-8]^=1;reject(gz);
        buf.reset();
        try(ZipOutputStream z=new ZipOutputStream(buf)){z.putNextEntry(new ZipEntry("a.bin"));z.write(cc);}
        reject(buf.toByteArray());
        System.out.println("PASS NSG read: LTE ICD only, gzip, ZIP, legacy DMF and invalid inputs");
    }
    static void broadcastCard(){
        if(!"SIM 250 01 · сеть 250 001".equals(AndroidRadio.differentNetwork("25001","250001"))
            || AndroidRadio.differentNetwork("25001","25001")!=null
            || AndroidRadio.differentNetwork(null,"25099")!=null
            || AndroidRadio.differentNetwork("25001","")!=null)throw new AssertionError();
        L1CellScan cells=new L1CellScan();
        scan=cells.icd;
        for(int slot=0;slot<2;slot++)send(frame(0x5c401,slot).putInt(60,525).putShort(88,(short)46)
            .putShort(74,(short)1).putInt(84,1),1000);
        // BCCH-DL-SCH SIB1: two PLMNs, inherited MCC, first reserved, TAC and ECI 1.
        String bits="010000001"+"1"+"001001010000"+"0"+"00000001"+"0"+"0"+"1"+"000000000010"+"1"
            +"0000000000000001"+"0000000000000000000000000001"+"110";
        ByteBuffer b=ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(16,525).putShort(20,(short)46).putInt(22,0x8d9a9a8f).putShort(26,(short)4)
            .putInt(28,0x2bd).putShort(32,(short)20);
        for(int j=0;j<bits.length();j++)if(bits.charAt(j)=='1')b.array()[34+j/8]|=128>>(j%8);
        cells.ota.record(b.array(),54,1050);
        if(cells.ota.broadcast[0]!=null)throw new AssertionError("unknown module");
        b.putShort(14,(short)0x2d6);
        cells.ota.record(b.array(),54,1100);
        send(frame(0x5c401,0).putInt(60,525).putShort(88,(short)46).putShort(74,(short)1).putInt(84,1),1150);
        RadioState.Snap s=RadioState.update(cells,null,0,1200);
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text"))labels.add((String)args[0]);
                return 0f;
            });
        RadioGraph.draw(p,s,360,1,null,0);
        if(!labels.contains("250 01 (зарезервирована)") || !labels.contains("250 002")
            || s.sims[1].broadcast!=null)throw new AssertionError(labels);
        if(RadioState.update(cells,null,0,11101).sims[0].broadcast!=null)throw new AssertionError("expiry");
        send(frame(0x5c401,0).putInt(60,525).putShort(88,(short)47).putShort(74,(short)1).putInt(84,1),11200);
        cells.ota.record(b.array(),54,11300);
        if(RadioState.update(cells,null,0,11400).sims[0].broadcast!=null)throw new AssertionError("PCI");
        scan=new IcdScan();RadioState.reset();
        System.out.println("PASS SIB1 PLMN list, reservation, SIM, unknown module, expiry, PCI and home codes");
    }
    static void identityBoundary(){
        L1CellScan cells=new L1CellScan();scan=cells.icd;
        ByteBuffer cc=frame(0x415f,1).putShort(76,(short)17).putInt(80,1201).putShort(244,(short)-83);
        ByteBuffer id=frame(0x5c401,1).putInt(60,1201).putShort(88,(short)17).putInt(84,12345)
            .putShort(74,(short)7).putShort(64,(short)250).putShort(66,(short)1).put(68,(byte)2).put(69,(byte)150);
        send(id,900);send(cc,1000);
        RadioState.Sim a=new RadioState.Sim();a.slot=1;a.tech="LTE";a.pci=17;a.earfcn=1201;
        a.networkCode="250 01";a.eci=12345;a.tac=7;a.pcellMs=1000;
        RadioState.Sim[] phones={null,a};
        send(frame(0x5c401,1).putInt(60,-1).putShort(88,(short)-1),1000);
        RadioState.Snap s=RadioState.merge(RadioState.update(cells,null,1,1001),phones,1,1001);
        if(s.metadata[1]!=null || s.sims[1].eci>0)throw new AssertionError("identity after release in same buffer");
        a.pcellMs=1010;
        if(RadioState.merge(s,phones,1,1011).metadata[1]!=null)throw new AssertionError("released PCell");
        send(cc,1100);
        s=RadioState.merge(RadioState.update(cells,null,1,1101),phones,1,1101);
        if(s.metadata[1]!=null)throw new AssertionError("old callback after release");
        a.pcellMs=1100;
        if(RadioState.merge(s,phones,1,1102).metadata[1]!=null)throw new AssertionError("ambiguous timestamp");
        a.pcellMs=1102;
        if(RadioState.merge(s,phones,1,1103).metadata[1]!=a)throw new AssertionError("fresh callback");
        send(id,1200);
        send(frame(0x415f,1).putShort(76,(short)17).putInt(80,2801).putShort(244,(short)-91),1300);
        s=RadioState.merge(RadioState.update(cells,null,1,1301),phones,1,1301);
        RadioState.Sim b=s.sims[1];
        if(b.earfcn!=2801 || b.networkCode!=null || b.eci>0 || b.tac>0 || b.bwMHz>0 || s.metadata[1]!=null)
            throw new AssertionError("same PCI on another channel");
        send(id.putInt(60,2801).putInt(84,22222).putShort(74,(short)8).putShort(66,(short)2),1400);
        send(frame(0x5c401,0).putInt(60,2801).putShort(88,(short)17).putInt(84,33333)
            .putShort(74,(short)9).putShort(64,(short)250).putShort(66,(short)1).put(68,(byte)2),1400);
        s=RadioState.update(cells,null,1,1401);
        if(s.sims[0].eci!=33333 || s.sims[1].eci!=22222 || s.sims[1].tac!=8 || s.sims[1].bwMHz!=15
            || !"250 02".equals(s.sims[1].networkCode))throw new AssertionError("distinct identities");
        scan=new IcdScan();RadioState.reset();
        System.out.println("PASS release, same-buffer callback, reused PCI and independent identities");
    }
    static void modemIdentityGap() {
        for (int boundary = 0; boundary < 11; boundary++) {
            L1CellScan cells = new L1CellScan(); scan = cells.icd;
            if (boundary != 10) send(frame(IcdScan.RRC_STATE,0).put(57,(byte)4).put(58,(byte)0x20),999);
            for (long at = 1000; at <= 361000; at += 1000) {
                if (boundary == 5 && at >= 59000 && at <= 70000) continue;
                send(frame(0x415f,0).putShort(76,(short)202).putInt(80,1724).putShort(244,(short)-89),at);
                if (at == 1000) send(frame(0x5c401,0).putInt(60,1724).putShort(88,(short)202)
                    .putShort(74,(short)77).putInt(84,12345),1001);
                if (at == 60000) {
                    if (boundary == 1) send(frame(IcdScan.HANDOVER,0),60001);
                    if (boundary == 2) send(frame(0x5c401,0).putInt(60,-1).putShort(88,(short)-1),60001);
                    if (boundary == 3) send(frame(0x5c401,0).putInt(60,1724).putShort(88,(short)202)
                        .putShort(74,(short)88).putInt(84,23456),60001);
                    if (boundary == 4) scan.screenSince=60001;
                    if (boundary == 6) send(frame(0x415f,0).putShort(76,(short)203)
                        .putInt(80,1724).putShort(244,(short)-89),60001);
                    if (boundary >= 7 && boundary <= 9) send(frame(IcdScan.RRC_STATE,0).put(57,(byte)4)
                        .put(58,(byte)(boundary == 7 ? 0x16 : boundary == 8 ? 0x21 : 0xff)),60001);
                }
            }
            RadioState.Snap modem=RadioState.update(cells,null,0,361000);
            RadioState.Snap view=RadioState.merge(modem,null,0,361000);
            RadioState.Sim sim=view.sims[0];
            if (sim.lastEci != (boundary == 0 ? 12345 : RadioState.NONE)
                    || sim.eci != RadioState.NONE || view.sims[1].lastEci != RadioState.NONE)
                throw new AssertionError("identity boundary " + boundary);
            if (boundary != 0) continue;
            java.util.List<String> labels=new java.util.ArrayList<>();
            GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
                new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
            RadioGraph.draw(p,view,360,1,null,0);
            if (!labels.contains("ECI 12345 · TAC 77") || !labels.contains("eNB 48-57")
                    || !labels.contains("Последние ECI/TAC · модем ↺359с")) throw new AssertionError(labels);
            labels.clear();
            RadioGraph.draw(p,RadioState.merge(modem,null,0,371001),360,1,null,0);
            if (!labels.contains("ECI — · TAC —")) throw new AssertionError(labels);
        }
        System.out.println("PASS last modem ECI/TAC, age, timeout, SIM, handover, release, conflicting ECI and reconnect");
    }
    static void metadata(){
        L1CellScan c=new L1CellScan();scan=c.icd;
        send(frame(0x415f,1).putShort(76,(short)11).putInt(80,1201).putShort(244,(short)-89),1000);
        RadioState.Snap s=RadioState.update(c,null,1,1050);
        RadioState.Sim a=new RadioState.Sim(),other=new RadioState.Sim();
        RadioState.Sim[] pair={other,a};
        a.slot=1;a.tech="LTE";a.networkCode="250 001";a.eci=12345;a.tac=7;a.pci=11;a.earfcn=1201;a.pcellMs=1020;
        RadioState.Snap view=RadioState.merge(s,pair,1,1060);
        if(view.metadata[1]!=a || view.sims[1].eci!=RadioState.NONE || view.sims[1].rsrp!=-89)throw new AssertionError("metadata");
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        RadioGraph.draw(p,view,360,1,null,1);
        if(!labels.contains("Регистрация · 250 001 (Android)") || !labels.contains("ECI 12345 (Android) · TAC 7 (Android)"))
            throw new AssertionError(labels);
        other.tech="LTE";other.earfcn=1201;other.pci=11;
        if(RadioState.merge(s,pair,1,1070).metadata[1]!=null)throw new AssertionError("ambiguous");
        other.pci=12;a.pcellMs=990;
        if(RadioState.merge(s,pair,1,1070).metadata[1]!=null)throw new AssertionError("old");
        a.pcellMs=1020;s.sims[1].eci=12346;
        if(RadioState.merge(s,pair,1,1070).metadata[1]!=null)throw new AssertionError("conflict");
        s.sims[1].eci=12345;s.sims[1].tac=7;
        ByteBuffer reg=ByteBuffer.allocate(120).order(ByteOrder.LITTLE_ENDIAN);
        reg.putInt(16,8).putInt(20,80).position(32);reg.put("ttyCMIPC".getBytes());
        reg.putInt(48,0x24541984).put(56,(byte)2).putShort(58,(short)0x408).putShort(62,(short)56)
            .putShort(64,(short)0x100).putShort(66,(short)38).put(68,(byte)1).position(70);
        reg.put("25001".getBytes()).putInt(86,7).putInt(94,12345).putShort(112,(short)0x103).putShort(114,(short)4).putInt(116,0x1000);
        c.mipc.record(reg.array(),120,1100);
        if(!"250 01".equals(c.mipc.registrationCode(1,s.sims[1],1110))
            || c.mipc.registrationCode(0,s.sims[1],1110)!=null || c.mipc.registrationCode(1,s.sims[1],11200)!=null)
            throw new AssertionError("registration");
        // The registration names the PCell of the channel list only when it came after that cell.
        MipcScan early=new MipcScan();
        if(early.pcellIdentity(1,1300,11,1150)!=null)throw new AssertionError("identity without a cell");
        early.record(pcc(1300,11),105,1050);
        if(early.pcellIdentity(1,1300,11,1060)!=null)throw new AssertionError("identity without a registration");
        early.record(reg.array(),120,1100);
        long[] own=early.pcellIdentity(1,1300,11,1110);
        if(own==null||own[0]!=7||own[1]!=12345||!"250 01".equals(early.servingCode(1,12345,7))||early.servingCode(1,12346,7)!=null
            ||early.pcellIdentity(1,1300,12,1110)!=null||early.pcellIdentity(0,1300,11,1110)!=null)throw new AssertionError("identity of the PCell");
        early.record(pcc(1300,12),105,1200);
        if(early.pcellIdentity(1,1300,12,1210)!=null)throw new AssertionError("old registration, new cell");
        early.record(reg.array(),120,1250);
        if(early.pcellIdentity(1,1300,12,1260)!=null)throw new AssertionError("registration still names the old cell");
        reg.putInt(94,12399);early.record(reg.array(),120,1300);reg.putInt(94,12345);
        if(early.pcellIdentity(1,1300,12,1310)==null)throw new AssertionError("new registration, new cell");
        s.sims[1].identitySince=1100;
        if(c.mipc.registrationCode(1,s.sims[1],1110)!=null)throw new AssertionError("MIPC same timestamp");
        scan=new IcdScan();RadioState.reset();
        System.out.println("PASS registration MIPC, SIM, ECI/TAC fallback, ambiguity, stale and conflict");
    }
    static void networkCard(){
        scan=new IcdScan();
        for(int slot=0;slot<2;slot++)
            send(frame(0x5c401,slot).putInt(60,slot==0?525:2850).putShort(88,(short)(slot==0?46:321))
                .putShort(64,(short)250).putShort(66,(short)(slot==0?1:2)).put(68,(byte)2).putInt(84,-1),1000);
        RadioState.Snap s=snap(1000);scan.fill(s.sims[1],1,1000);s.sims[1].slot=1;
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text"))labels.add((String)args[0]);
                return 0f;
            });
        for(int slot=0;slot<2;slot++){
            labels.clear();RadioGraph.draw(p,s,360,1,null,slot);
            if(!labels.contains(slot==0?"LTE B1":"LTE B7") || !labels.contains("MCC MNC соты · 250 0"+(slot+1))
                || !labels.contains(slot==0?"DL 2162.5 МГц · UL 1972.5 МГц (расчёт FDD)":"DL 2630.0 МГц · UL 2510.0 МГц (расчёт FDD)"))
                throw new AssertionError(labels);
        }
        send(frame(0x415f,0).putShort(76,(short)99).putInt(80,2850).putShort(244,(short)-90),1100);
        labels.clear();RadioGraph.draw(p,snap(1100),360,1,null,0);
        if(!labels.contains("MCC MNC соты · нет данных") || !labels.contains("LTE B7"))throw new AssertionError(labels);
        RadioState.Sim x=new RadioState.Sim();RadioState.network(x,"250","001");
        if(!"250 001".equals(x.networkCode) || x.plmn!=null || !RadioState.frequencies(37750).contains("UL 2570.0 МГц (TDD · расчёт)")
            || RadioState.frequencies(9920).contains("UL") || RadioState.frequencies(600)!=null
            || RadioState.progress(100,0).contains("DMF") || !RadioState.progress(100,1).contains("DMF"))throw new AssertionError();
        scan=new IcdScan();
        System.out.println("PASS dual SIM PLMN, missing identity, FDD, TDD, SDL and DMF progress");
    }
    static String cwPage(RadioState.Snap s,int slot) {
        s.fromModem=true;
        StringBuilder out=new StringBuilder();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text")){
                    String v=(String)args[0];
                    if(v.startsWith("CW") || v.startsWith("BLER "))out.append(v).append("|");
                }
                return 0f;
            });
        RadioGraph.draw(p,s,320,1,null,slot,true);
        return out.toString();
    }
    static void lastValues(){
        scan=new IcdScan();
        send(frame(0x5c401,0).putInt(60,2850).putShort(88,(short)22).put(69,(byte)200).putInt(84,1),1000);
        for(int i=0;i<9;i++){
            int at=1100+8000*i;
            send(frame(0x415f,0).putShort(76,(short)22).putInt(80,2850).putShort(244,(short)-88)
                .putShort(254,(short)(i==0?0:-1)).putShort(258,(short)1),at);
            RadioState.Carrier k=snap(at).sims[0].carriers.get(0);
            if(k.bwMHz!=20 || k.time[3]!=1100 || k.shown[3]!=0 || k.time[5]!=at)throw new AssertionError("independent CC");
        }
        send(frame(0x415f,0).putShort(76,(short)22).putInt(80,2850),66000);
        RadioState.Carrier empty=snap(66000).sims[0].carriers.get(0);
        if(empty.bwMHz!=20 || empty.time[3]!=1100 || empty.active || !empty.label.contains("B7*"))
            throw new AssertionError("empty report");
        send(frame(0x5c401,0).putInt(60,2850).putShort(88,(short)22).putInt(84,2),66100);
        send(frame(0x415f,0).putShort(76,(short)22).putInt(80,2850).putShort(244,(short)-89).putShort(254,(short)-1),66200);
        RadioState.Carrier changed=snap(66200).sims[0].carriers.get(0);
        if(changed.bwMHz>0 || changed.time[3]!=0)throw new AssertionError("ECI reuse");
        scan=new IcdScan();configure(188,0,1000);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,777).putShort(65,(short)64),1200);
        send(frame(0x5c021,0).putInt(56,4|1<<22).putInt(60,999),1500);
        if(!cwPage(snap(5300),0).contains("777 бит/с ↺4с"))throw new AssertionError("unbound overwrite");
        send(frame(0x5c021,0).putInt(56,3|1<<22),5400);
        if(!cwPage(snap(5400),0).contains("CW1 · 0 бит/с|BLER 0 % ↺4с"))throw new AssertionError("BLER held");
        send(frame(0x5c401,0).putInt(60,-1).putShort(88,(short)-1),5500);
        if(cwPage(snap(5501),0).contains("бит/с"))throw new AssertionError("release");
        scan=new IcdScan();configure(188,0,1000);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,777).putShort(65,(short)64),1200);
        RadioState.Snap aged = snap(12001);
        if (!cwPage(aged,0).contains("777 бит/с ↺10с") || aged.sims[0].carriers.get(1).rxUntil >= aged.nowMs)
            throw new AssertionError("stale CC report hid retained SCell PDSCH or showed it active");
        if (cwPage(aged,1).contains("777 бит/с")) throw new AssertionError("cross-SIM retention");
        scan=new IcdScan();
        System.out.println("PASS last LTE metrics, 60s identity, per-field time, ECI, release and unbound CW");
    }
    static void keepCaRepeat() {
        scan=new IcdScan(); configure(188,0,1000);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,777).putShort(65,(short)64),1200);
        expect(snap(1210),"-+");
        ByteBuffer ca=frame(0x5c415,0).put(59,(byte)1).putInt(60,1724).putShort(64,(short)21)
            .putInt(76,3250).putShort(80,(short)188).putInt(96,1);
        send(ca,1300); expect(snap(1300),"-+");
        send(frame(0x5c415,0).put(59,(byte)9),1400); expect(snap(1400),"-+");
        RadioState.Snap expired=snap(12000);
        RadioState.Carrier configured=expired.sims[0].carriers.get(1);
        if(!configured.configured || configured.channel!=3250 || configured.pci!=188 || configured.measuredUntil>0)
            throw new AssertionError("SCell configuration-only lost actual frequency or looks measured");
    }
    /** Switched on and off, the same carriers: nothing leaves the screen, and the state is told. */
    static void caSwitch() {
        scan=new IcdScan();configure(188,0,1000);
        send(frame(0x5c01d,0).putInt(56,3).putInt(60,900).putShort(65,(short)64),1100);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,200).put(64,(byte)25).putShort(65,(short)256),1100);
        for(int k=0;k<6;k++) {
            int on=k%2;long at=1200+k*1500;
            send(frame(0x5c415,0).put(59,(byte)1).putInt(60,1724).putShort(64,(short)21).putInt(76,3250).putShort(80,(short)188).put(85,(byte)on).putInt(96,1),at);
            send(frame(0x415f,0).putShort(76,(short)21).putInt(80,1724).putShort(244,(short)-85).putShort(108,(short)188).putInt(112,3250),at+100);
            String shown=cwPage(snap(at+100),0);
            if(!shown.contains("900 бит/с")||!shown.contains("200 бит/с"))throw new AssertionError("switch "+k+" "+shown);
            RadioState.Carrier sc=null;for(RadioState.Carrier c:snap(at+100).sims[0].carriers)if(c.index==1)sc=c;
            if(sc==null||sc.on!=on)throw new AssertionError("state "+k);
        }
    }
    static void cwRows(){
        scan=new IcdScan(); configure(188,1,1000);
        send(frame(0x5c01d,0).putInt(56,3).putInt(60,80).putShort(65,(short)64),1000);
        if(cwPage(snap(1000),0).contains("80 бит"))throw new AssertionError("same tick");
        send(frame(0x5c01d,0).putInt(56,3).putInt(60,900).putShort(65,(short)64),1100);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,200).put(64,(byte)25).putShort(65,(short)256),1100);
        send(frame(0x5c021,1).putInt(56,3|1<<22).putInt(60,999),1200);
        RadioState.Snap first=snap(1200);
        String result=cwPage(first,0);
        if(!result.startsWith("CW0 · 900 бит/с|BLER 0 %|CW1 · —|BLER —|CW0 · —|BLER —|CW1 · 200 бит/с|BLER 25 %|"))
            throw new AssertionError(result);
        send(frame(0x5c01d,0).putInt(56,3|1<<22).putInt(60,111),3000);
        RadioState.Snap next=snap(3000);next.nowMs=4101;
        result=cwPage(next,0);
        if(!result.contains("CW0 · 111 бит/с|BLER —|CW1 · 200 бит/с ↺3с|BLER 25 % ↺3с|") || !result.contains("900 бит/с ↺3с"))throw new AssertionError(result);
        send(frame(0x5c01d,0).putInt(56,3|1<<22),4200);
        if(!cwPage(snap(4200),0).contains("CW0 · 0 бит/с|BLER —|") || snap(4200).sims[0].carriers.get(1).rxUntil!=6000)
            throw new AssertionError("secondary zero");
        configure(348,0,4300);
        // Another SCell takes only its own readings away: the PCell is the same.
        result=cwPage(snap(4300),0);
        if(result.contains("200 бит/с")||result.contains("0 бит/с|BLER —")||!result.contains("900 бит/с ↺3с"))throw new AssertionError("PCI "+result);
        send(frame(0x5c021,0).putInt(56,3|1<<22).putInt(60,45),4400);
        send(frame(IcdScan.HANDOVER,0),4500);
        if(cwPage(snap(4500),0).contains("бит/с"))throw new AssertionError("handover");
        scan=new IcdScan();
        configure(188,0,1000);
        send(frame(0x5c021,0).putInt(56,3).putInt(60,125).put(64,(byte)50).putShort(65,(short)128),1100);
        send(frame(0x5c01d,0).putInt(56,3).putInt(60,250).putShort(65,(short)128),9000);
        if(snap(9000).sims[0].blerDl!=25)throw new AssertionError("weighted BLER");
        send(frame(0x415f,0).putShort(76,(short)21).putInt(80,1724).putShort(244,(short)-85),11101);
        if(snap(11101).sims[0].blerDl!=0)throw new AssertionError("CW0 revived old CW1");
        send(frame(0x5c021,0).putInt(56,4).putInt(60,500),11200);
        if(cwPage(snap(11200),0).contains("500 бит"))throw new AssertionError("unknown layout");
        scan=new IcdScan();
        System.out.println("PASS live PDSCH CW rates and BLER, zero, SIM, expiry, PCI, handover");
    }

    static void tddUplink() {
        scan=new IcdScan();
        int channel=37900, pci=183;
        send(frame(0x415f,0).putShort(76,(short)pci).putInt(80,channel).putInt(84,55900)
                .putShort(244,(short)-90),1000);
        RadioState.Snap s=snap(1000);
        if(s.sims[0].freshUl(1000) || !RadioState.frequencies(channel).contains("UL 2585.0 МГц (TDD · расчёт)"))
            throw new AssertionError("invalid TDD channel");
        send(frame(0x5c401,0).putInt(60,channel).putInt(80,channel).putShort(88,(short)pci).put(69,(byte)200).put(70,(byte)100),1100);
        s=snap(1200); s.fromModem=true;
        if(s.sims[0].ulBwMHz!=10 || s.sims[0].bwMHz!=20 || s.sims[1].ulBwMHz!=0)throw new AssertionError("UL width "+s.sims[0].ulBwMHz);
        // 70 s later the identity is old but the same PCell is still measured; another PCell must not inherit it.
        IcdScan first=scan;
        for(int other=0;other<2;other++) {
            scan=new IcdScan();
            send(frame(0x5c401,0).putInt(60,channel).putInt(80,channel).putShort(88,(short)pci).put(69,(byte)200).put(70,(byte)100),1100);
            send(frame(0x415f,0).putShort(76,(short)(pci+other)).putInt(80,channel).putShort(244,(short)-90),71100);
            if(snap(71200).sims[0].ulBwMHz!=(other==0?10:0))throw new AssertionError("held UL width "+other+" "+snap(71200).sims[0].ulBwMHz);
        }
        scan=first;
        for(int page:new int[]{4,9}) {
            java.util.List<String> labels=new java.util.ArrayList<>();
            GraphPainter painter=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
                new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
            ExpertLte.draw(painter,s,null,0,page,360,1);
            if(!labels.contains("37900") || labels.contains("55900"))throw new AssertionError(labels);
        }
        if(s.sims[0].reportedUl!=37900 || !s.sims[0].freshUl(11100) || s.sims[0].freshUl(1099)
                || s.sims[0].freshUl(11101) || s.sims[1].freshUl(1200))throw new AssertionError("UL source/age");
        scan=new IcdScan();
        send(frame(0x415f,1).putShort(76,(short)pci).putInt(80,channel).putInt(84,channel)
                .putShort(244,(short)-90),2000);
        s=snap(2000);scan.fill(s.sims[1],1,2000);
        if(!s.sims[1].freshUl(2000) || s.sims[0].freshUl(2000))throw new AssertionError("TDD CC");
        System.out.println("PASS B38 direct identity/CC UL, derived frequency, SIM, age and expert pages");
    }

    static void carrierPage(){
        tddUplink();
        scan=new IcdScan();
        send(frame(0x415f,0).putShort(76,(short)11).putInt(80,525).putInt(84,18525)
            .putShort(244,(short)-90).putShort(252,(short)4).putShort(254,(short)0).putShort(256,(short)4).putShort(258,(short)2)
            .putShort(382,(short)-66).putShort(390,(short)-91)
            .putShort(108,(short)31).putInt(112,3250).putShort(436,(short)-103)
            .putShort(444,(short)3).putShort(446,(short)12).putShort(450,(short)1),1000);
        send(frame(0x415f,1).putShort(76,(short)12).putInt(80,1575).putInt(84,3)
            .putShort(244,(short)-88).putShort(254,(short)-1).putShort(256,(short)-1),1000);
        RadioState.Snap s=snap(1000);scan.fill(s.sims[1],1,1000);
        s=RadioState.merge(s,null,0,1000);
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        RadioGraph.draw(p,s,360,1,null,0,true);
        int j=labels.indexOf("CQI CW0");
        if(j<0 || !"0".equals(labels.get(j+1)) || !"4".equals(labels.get(j+3)) || !"2".equals(labels.get(j+5)) || !"4".equals(labels.get(j+7))
            || !labels.contains("12") || !labels.contains("UL EARFCN 18525 · модем")
            || !labels.toString().contains("-66 / — / — / —"))throw new AssertionError(labels);
        labels.clear();RadioGraph.draw(p,s,360,1,null,1,true);
        j=labels.indexOf("CQI CW0");
        if(j<0 || !"—".equals(labels.get(j+1)) || !"—".equals(labels.get(j+3)) || !"—".equals(labels.get(j+5))
            || labels.contains("12") || !labels.contains("UL EARFCN 19575 · расчёт FDD"))throw new AssertionError(labels);
        send(frame(0x5c401,1).putInt(60,1575).putInt(80,19575).putShort(88,(short)12),1100);
        send(frame(0x415f,1).putShort(76,(short)12).putInt(80,1575).putInt(84,3)
            .putShort(244,(short)-88).putShort(258,(short)1),1200);
        RadioState.Snap u=snap(1200);scan.fill(u.sims[1],1,1200);u.fromModem=true;
        labels.clear();RadioGraph.draw(p,u,320,1,null,1,true);
        if(!labels.contains("UL EARFCN 19575 · модем"))throw new AssertionError(labels);
        labels.clear();RadioGraph.draw(p,u,320,1,null,1,false);
        if(!labels.toString().contains("МГц (модем)"))throw new AssertionError(labels);
        send(frame(0x5c401,1).putInt(60,-1).putShort(88,(short)-1),1300);
        send(frame(0x5c401,1).putInt(60,1724).putShort(88,(short)12),1400);
        u=snap(1400);scan.fill(u.sims[1],1,1400);
        labels.clear();RadioGraph.draw(p,u,320,1,null,1,false);
        if(!labels.contains("HO 0 · освобождений 1") || labels.toString().contains("МГц (модем)"))throw new AssertionError(labels);
        labels.clear();float full=RadioGraph.draw(p,s,320,1,null,0,true);
        labels.clear();s.nowMs=11001;
        if(full!=RadioGraph.draw(p,s,320,1,null,0,true) || !labels.contains("CQI CW1") || labels.contains("4"))
            throw new AssertionError(labels);RadioGraph.draw(p,s,360,1,null,0,true);
        RadioState.Snap fresh=snap(1200);fresh.fromModem=true;
        java.util.Map<String,Float> positions=new java.util.HashMap<>();
        GraphPainter grid=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text"))positions.put((String)args[0],(Float)args[2]);return 0f;});
        RadioGraph.draw(grid,fresh,320,1,null,0,false);
        float chart=positions.get("Скорость"),signal=positions.get("RSRP");
        RadioState.Snap gap=new RadioState.Snap();gap.fromModem=true;gap.sims[0].tech="LTE";
        for(RadioState.Snap sample:new RadioState.Snap[]{gap,fresh}){
            positions.clear();RadioGraph.draw(grid,sample,320,1,null,0,false);
            if(chart!=positions.get("Скорость") || signal!=positions.get("RSRP"))throw new AssertionError(positions);
        }
        labels.clear();s.fromModem=false;RadioGraph.draw(p,s,360,1,null,0,true);
        if(labels.contains("12") || labels.contains("-90") || labels.toString().contains("18525"))throw new AssertionError(labels);
        scan=new IcdScan();RadioState.reset();
        System.out.println("PASS LTE carrier page, CW0 zero, CW1, stable grid, release, RI, TM, RSSI, UL validation, dual SIM and expiry");
    }
    static void liveCc(){
        scan=new IcdScan();
        configure(31,1,1000);
        send(frame(0x415f,0).putShort(76,(short)21).putInt(80,1724)
            .putShort(108,(short)31).putInt(112,3250)
            .putShort(244,(short)-90).putShort(246,(short)-255).putShort(248,(short)11)
            .putShort(436,(short)-110).putShort(438,(short)-14).putShort(440,(short)0)
            .putShort(582,(short)-94).putShort(584,(short)-255).putShort(586,(short)-97).putShort(588,(short)-255)
            .putShort(590,(short)0).putShort(594,(short)8),1100);
        ByteBuffer ul=frame(0x5c229,0).putInt(60,1).putInt(64,500).putInt(76,5).putInt(80,3)
            .putInt(84,300).putInt(96,1).putInt(104,1).putInt(108,90);
        send(ul,1110);
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text"))labels.add((String)args[0]);
                return 0f;
            });
        RadioState.Snap s=RadioState.merge(snap(1120),null,0,1120);
        RadioGraph.draw(p,s,360,1,null,0);
        if(!labels.contains("Rx0–3 · RSRP, дБм   -94 / — / -97 / —") || !labels.contains("Rx0–3 · SINR, дБ   0 / — / 8 / —")
            || !labels.contains("RLC UL · SIM 1") || !labels.contains("Новые 300 Б · повторно 90 Б")
            || !labels.contains("За 500 мс · повторы PDU 25.0%"))throw new AssertionError(labels);
        send(frame(0x5c229,0).putInt(60,1).putInt(64,500),1130);
        if(!snap(1130).sims[0].rlcUl.endsWith("PDU —"))throw new AssertionError();
        RadioState.Snap held=snap(1130);
        if(!"25.0 %".equals(held.sims[0].rlcRetx)||held.sims[0].rlcRetxAt!=1110||held.sims[1].rlcRetx!=null)
            throw new AssertionError("empty RLC interval erased or refreshed the previous value");
        ExpertLte.draw(p,held,null,0,4,360,1);
        if(!labels.contains("25.0 %"))throw new AssertionError("RLC UL retransmission missing in expert matrix");
        send(ul.putInt(76,4).putInt(104,0).putInt(108,0),1140);
        if(!snap(1140).sims[0].rlcUl.endsWith("0.0%"))throw new AssertionError();
        if(!"0.0 %".equals(snap(1140).sims[0].rlcRetx))throw new AssertionError("zero retransmissions lost");
        String line="RSRQ -14 дБ · SINR 0 дБ";
        if(!labels.contains(line) || !labels.contains("RSRQ — · SINR 11 дБ")
            || !labels.toString().contains("3250/31"))throw new AssertionError(labels);
        labels.clear();
        RadioGraph.draw(p,s,360,1,null,1);
        RadioGraph.draw(p,RadioState.merge(null,null,0,1200),360,1,null,0);
        RadioGraph.draw(p,snap(11141),360,1,null,0);
        send(frame(0x5c401,0).put(57,(byte)1).putInt(60,3250).putShort(88,(short)32),1200);
        RadioGraph.draw(p,snap(1200),360,1,null,0);
        send(frame(0x5c401,0).putInt(60,1724).putShort(88,(short)22),1210);
        if(snap(1210).sims[0].rlcUl!=null || snap(1210).sims[0].rlcRetx!=null || labels.toString().contains("Rx0–3"))throw new AssertionError(labels);
        System.out.println("PASS live Rx slots and RLC UL bytes, period, repeats and cell change");
        if(labels.contains(line))throw new AssertionError("stale CC");
        scan=new IcdScan();
        System.out.println("PASS live CC quality, missing, zero, SIM, source, expiry and PCI");
    }
    static void tabs(){
        RadioState.Snap s=new RadioState.Snap();
        for(int i=0;i<2;i++){
            s.sims[i].slot=i;s.sims[i].tech="LTE";s.sims[i].rsrp=-80-i*20;
            for(int j=0;j<2;j++){
                RadioState.Point q=new RadioState.Point();
                q.ms=1000+j*(i+3)*1000;q.rsrp=s.sims[i].rsrp;
                s.history[i].add(q);
            }
        }
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];
                if(m.getName().equals("text"))labels.add((String)args[0]);
                return 0f;
            });
        for(int slot:new int[]{0,1,1,0}){
            s.dataSlot=1-s.dataSlot;
            labels.clear();
            RadioGraph.draw(p,s,392,1,null,slot);
            if(!labels.contains("SIM"+(slot+1)) || labels.contains("SIM"+(2-slot))
                || !labels.contains("−"+(slot+3)+" с") || labels.contains("−"+(4-slot)+" с"))
                throw new AssertionError(labels);
        }
        s.sims[1].tech=null;
        labels.clear();
        RadioGraph.draw(p,s,392,1,null,1);
        if(!labels.contains("SIM 2 · нет данных") || labels.contains("SIM1"))throw new AssertionError(labels);
        System.out.println("PASS SIM tabs, separate chart histories, data SIM change and empty slot");
    }
    static void sources() throws Exception {
        RadioState.Sim[] a={new RadioState.Sim(),new RadioState.Sim()};
        a[0].tech=a[1].tech="LTE";a[0].rsrp=-80;a[1].rsrp=-105;
        if(RadioState.merge(null,a,1,100).sims[1].rsrp!=-105)throw new AssertionError("Android");
        LiveSession session=new LiveSession(null,0);
        if(session.snapshot(true)!=null)throw new AssertionError("waiting");
        scan=new IcdScan();
        configure(31,1,1000);
        send(frame(IcdScan.DL_RATE,0).putLong(64,1000000),1000);
        RadioState.Snap m=snap(1000);
        java.lang.reflect.Field screen=LiveSession.class.getDeclaredField("screen");
        screen.setAccessible(true);
        screen.set(session,m);
        if(RadioState.merge(session.snapshot(false),a,1,1000).fromModem)throw new AssertionError("root off");
        RadioState.Snap s=RadioState.merge(session.snapshot(true),a,1,1000);
        if(!s.fromModem || s.sims[0].rsrp==-80 || !s.sims[1].empty() || s.sims[0].dlMbps!=1
                || s.sims[0].ulMbps!=-1)throw new AssertionError("modem");
        expect(s,"--");
        s=RadioState.merge(m,a,1,11001);
        if(s.fromModem || !s.sims[1].android || s.sims[0].rsrp!=-80 || s.history[0].size()!=1)
            throw new AssertionError("timeout");
        scan.screenSince=12000;
        send(frame(IcdScan.UL_RATE,0).putInt(60,2000000),12000);
        s=RadioState.merge(snap(12000),a,1,12000);
        if(!s.fromModem || s.sims[0].dlMbps!=-1 || s.sims[0].ulMbps!=2 || s.sims[0].pci!=RadioState.NONE
            || s.sims[0].rsrp!=RadioState.NONE || !s.sims[0].carriers.isEmpty())throw new AssertionError("reconnect");
        scan=new IcdScan();
    }
    static void dspFrame(L1CellScan cells,long now,int id,int len,int simCc,boolean pdsch,int mcs) throws IOException {
        ByteBuffer b=ByteBuffer.allocate(20+len).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0,0x10efcaac).putInt(4,4+len).put(8,(byte)16).put(9,(byte)0x96);
        b.put(16,(byte)1).put(17,(byte)(2+len)).putShort(18,(short)id);
        b.put(20,(byte)simCc).put(21,(byte)(pdsch?2:0)).put(26,(byte)mcs);
        for(byte v:b.array())cells.accept(v&255,now,null);
    }
    static void txFrame(L1CellScan c,long now,int slot,int pusch,int pucch)throws IOException {
        ByteBuffer b=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0,0x10efcaac).putInt(4,12).put(8,(byte)16).put(9,(byte)0x96);
        b.put(16,(byte)1).put(17,(byte)10).putShort(18,(short)0x16cd);
        b.put(21,(byte)pusch).put(22,(byte)pucch).putShort(26,(short)slot);
        for(byte v:b.array())c.accept(v&255,now,null);
    }
    static void txPower() throws Exception {
        L1CellScan c=new L1CellScan();
        txFrame(c,1000,0,0,-8);txFrame(c,2000,1,-50,21);txFrame(c,2100,256,15,8);
        dspFrame(c,3000,0xb311,10,0,false,0);
        RadioState.Snap s=new RadioState.Snap();s.fromModem=true;
        for(int i=0;i<2;i++){
            s.sims[i].slot=i;s.sims[i].tech="LTE";RadioState.lteExtras(s.sims[i],c,i,3000);
        }
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        for(int i=0;i<3;i++){
            labels.clear();s.nowMs=i==0?4000:4001;RadioGraph.draw(p,s,320,1,null,i%2,false);
            int pos=labels.indexOf("PUSCH, дБм");
            if(pos<0 || !(i==0?"0":i==2?"0 ↺3с":"—").equals(labels.get(pos+1)) ||
                !(i==0?"-8":i==1?"21":"-8 ↺3с").equals(labels.get(pos+3)))throw new AssertionError(labels);
        }
        txFrame(c,4200,0,-50,12);
        RadioState.Sim mixed=new RadioState.Sim();RadioState.lteExtras(mixed,c,0,4200);
        if(mixed.tx.pusch!=0 || mixed.tx.puschAt!=1000 || mixed.tx.pucch!=12 || mixed.tx.pucchAt!=4200)
            throw new AssertionError("independent PUSCH/PUCCH");
        txFrame(c,4250,0,-50,-50);
        StringWriter txLog = new StringWriter();
        c.dsp.flushTx(txLog,true);
        c.dsp.flushTx(txLog,true);
        String[] txRows = txLog.toString().trim().split("\n");
        if (txRows.length != 3) throw new AssertionError(txLog);
        org.json.JSONObject first = new org.json.JSONObject(txRows[0]),
            second = new org.json.JSONObject(txRows[1]), third = new org.json.JSONObject(txRows[2]);
        if (first.getInt("puschDbm") != 0 || first.getInt("pucchDbm") != -8
                || second.getInt("sim") != 2 || second.has("puschDbm") || second.getInt("pucchDbm") != 21
                || third.getInt("elapsedMs") != 4200 || third.getInt("pucchDbm") != 12 || third.has("puschDbm")
                || third.has("cc")) throw new AssertionError(txLog);
        c.icd.screenSince=2500;
        RadioState.Sim reset=new RadioState.Sim();RadioState.lteExtras(reset,c,1,3000);
        if(reset.tx!=null)throw new AssertionError("pre-reconnect power");
        System.out.println("PASS P34 DSP Tx PUSCH/PUCCH, SIM, signed zero, gaps and expiry");
    }
    static void bsrEvent(L1CellScan c, int slot, int version, int sf, int type, int flags, int ce, long at) {
        ByteBuffer f = frame(0x1d64d, slot).putInt(20,16).put(56,(byte)version)
            .putShort(57,(short)((type << 14) | (sf << 10))).put(59,(byte)flags)
            .put(60,(byte)(ce >> 16)).put(61,(byte)(ce >> 8)).put(62,(byte)ce);
        c.icd.record(f.array(),1100,at);
    }
    static void bsr() throws Exception {
        L1CellScan c = new L1CellScan();
        bsrEvent(c,0,1,9,0,17,(4 << 18) | (23 << 12) | (18 << 6) | 1,1000);
        bsrEvent(c,1,1,0,2,2,(2 << 22),1100);
        bsrEvent(c,1,2,0,1,0,0,1200); // Unsupported version.
        bsrEvent(c,1,1,10,1,0,0,1300); // Invalid subframe.
        bsrEvent(c,1,1,0,3,0,0,1400); // Reserved type.
        RadioState.Snap s = new RadioState.Snap();
        s.fromModem = true;
        for (int i=0;i<2;i++) {
            s.sims[i].slot=i; s.sims[i].tech="LTE"; RadioState.lteExtras(s.sims[i],c,i,5000);
        }
        if (s.sims[0].bsr.index(2) != 18 || s.sims[0].bsr.triggerMask != 1
                || s.sims[1].bsr.index(2) != 0 || s.sims[1].bsr.lcg != 2) throw new AssertionError("BSR decoding");
        java.util.List<String> labels = new java.util.ArrayList<>();
        GraphPainter p = (GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        s.nowMs=5100; RadioGraph.draw(p,s,320,1,null,1,false);
        if (!labels.contains("Очередь UL (BSR)") || !labels.contains("усечённый ↺4с")
                || !labels.contains("Индекс LCG  2: 0")) throw new AssertionError(labels);
        StringWriter out = new StringWriter();
        c.icd.flush(out,"mtk.live");
        String[] rows = out.toString().trim().split("\n");
        if (rows.length != 2 || !rows[0].contains("\"lcg3Index\":1") || !rows[1].contains("\"lcg2Index\":0")
                || rows[1].contains("lcg0Index") || rows[1].contains("cellIndex")) throw new AssertionError(out);
        ByteBuffer release = frame(0x1d809,1).put(57,(byte)5);
        c.icd.record(release.array(),1100,5200);
        if (c.icd.bsr(1)!=null || c.icd.bsr(0)==null) throw new AssertionError("RRC/SIM isolation");
        System.out.println("PASS BSR V1 long/truncated, zero, age, SIM and invalid records");
    }
    static void mcsTable() throws IOException {
        L1CellScan cells=new L1CellScan();
        if (RadioState.modulation(20,null)!=null || !"64QAM".equals(RadioState.modulation(20,false))
                || !"256QAM".equals(RadioState.modulation(20,true)) || RadioState.modulation(-1,false)!=null
                || RadioState.modulation(28,true)!=null || RadioState.modulation(29,false)!=null)
            throw new AssertionError("MCS table boundaries");
        LteMeas config=cells.ota.meas[0];
        dspFrame(cells,1000,0x1c0e,14,0,true,21);
        // RRC Setup with only physicalConfigDedicated and optional v1250 altCQI.
        byte[] setup={96,0,(byte)192,0,(byte)129,2,8,16};
        for(int v=0;v<=4;v++){
            setup[7]=(byte)(16+(v<<2));
            config.setup(setup,0,v==4?7:8);
            RadioState.Sim sim=new RadioState.Sim();
            RadioState.lteExtras(sim,cells,0,1001);
            if(sim.mcsDl!=21 || (v==0 ? !"256QAM".equals(sim.modDl) : sim.modDl!=null))
                throw new AssertionError("altCQI "+v);
        }
        config.setup(new byte[]{96,0,(byte)128,0},0,4);
        if(!"64QAM".equals(RadioState.modulation(21,config.qam256)))throw new AssertionError("legacy");
        LtePowerMcs power=new LtePowerMcs();
        power.accept("lte_dl_mcs",21,1000);
        StringBuilder page=new StringBuilder();
        power.page(page,RadioState.NONE,null,null,null);
        if(!page.toString().contains("таблица неизвестна") || page.indexOf("QAM")>=0)throw new AssertionError(page);
        System.out.println("PASS MCS unknown, legacy, altCQI all, subsets, reserved and truncated");
    }
    static void dspMcs() throws IOException {
        L1CellScan cells=new L1CellScan();
        LteL1Stream dsp=cells.dsp;
        StringWriter log=new StringWriter();
        dspFrame(cells,1000,0x1c0e,14,0,true,14);
        dsp.maybeWrite(log,"mtk.live.l1_lte",1000,1000,true);
        dsp.maybeWrite(log,"mtk.live.l1_lte",2000,1000,true);
        if(!log.toString().contains("\"maxMcs\":14"))throw new AssertionError(log);
        log.getBuffer().setLength(0);
        dspFrame(cells,5500,0x1c0e,14,0,false,9);
        dspFrame(cells,5700,0xb311,10,0,false,0);
        dspFrame(cells,5900,0x1c1d,17,0,false,0);
        if(dsp.mcsReport(0,0,6000).mcs!=14 || dsp.mcsReport(0,0,6001)!=null)throw new AssertionError("DSP revived MCS");
        if(dsp.summary(6001,0).contains("MCS"))throw new AssertionError("DSP summary");
        dsp.maybeWrite(log,"mtk.live.l1_lte",6001,1000,true);
        if(!log.toString().contains("crcFail") || log.toString().contains("maxMcs") || log.toString().contains("maxTbSize"))
            throw new AssertionError(log);
        dspFrame(cells,6100,0x1c0e,14,1,true,8);
        dspFrame(cells,6100,0x1c0e,14,4,true,9);
        if(dsp.mcsReport(0,0,6100)!=null || dsp.mcsReport(1,0,6100).mcs!=8 || dsp.mcsReport(0,1,6100).mcs!=9)
            throw new AssertionError("SIM or CC");
        cells.ota.meas[0].qam256=Boolean.FALSE;
        dspFrame(cells,6200,0x1c0e,14,0,true,0);
        RadioState.Snap s=new RadioState.Snap();s.fromModem=true;s.nowMs=6200;s.sims[0].tech="LTE";
        RadioState.lteExtras(s.sims[0],cells,0,s.nowMs);
        java.util.List<String> labels=new java.util.ArrayList<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        for(long now:new long[]{6200,11201}){
            s.nowMs=now;labels.clear();RadioGraph.draw(p,s,320,1,null,0,false);
            int j=labels.indexOf("MCS DL · максимум в отчёте");
            if(j<0 || !(now==6200?"0":"0 ↺5с").equals(labels.get(j+1)) ||
                !labels.contains("Модуляция DL · оценка "+(now==6200?"QPSK":"QPSK ↺5с")))throw new AssertionError(labels);
        }
        log.getBuffer().setLength(0);
        dsp.maybeWrite(log,"mtk.live.l1_lte",11201,1000,true);
        if(log.toString().contains("maxMcs") || log.toString().contains("maxTbSize"))throw new AssertionError(log);
        dspFrame(cells,11300,0x1c0e,14,0,true,255);
        if(dsp.mcsReport(0,0,11300)!=null)throw new AssertionError("sentinel");
        cells=new L1CellScan();dsp=cells.dsp;log.getBuffer().setLength(0);
        dspFrame(cells,100,0x1c0e,14,0,true,0);
        dsp.maybeWrite(log,"nsg.l1_lte",100,4000000,false);
        dsp.maybeWrite(log,"nsg.l1_lte",4000100,4000000,false);
        if(!log.toString().contains("\"maxMcs\":0"))throw new AssertionError(log);
        log.getBuffer().setLength(0);
        dspFrame(cells,4100100,0xb311,10,0,false,0);
        dsp.maybeWrite(log,"nsg.l1_lte",8000100,4000000,false);
        if(log.toString().contains("maxMcs"))throw new AssertionError(log);
        System.out.println("PASS DSP RX_INFO MCS expiry, report maximum, zero, SIM, CC, graph and both exports");
    }
    static void unassigned() {
        scan = new IcdScan();
        dl(0,0,0,150,1,1000);
        dl(0,1,0,0,1,3800);
        dl(1,0,2,0,0,3900);
        RadioState.Snap s = snap(4100);
        scan.fill(s.sims[1],1,4100);
        s.fromModem = true;
        java.util.List<String> labels = new java.util.ArrayList<>();
        GraphPainter painter=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{if(m.getName().equals("place"))return args[2];if(m.getName().equals("keep"))return args[1];if(m.getName().equals("text"))labels.add((String)args[0]);return 0f;});
        RadioGraph.draw(painter,s,320,1,null,0,true);
        if (!labels.contains("SIM 1 · CC0 · CW0 ↺3с") || !labels.contains("SIM 1 · CC0 · CW1")
                || !labels.contains("0 бит/с · BLER 0 %")) throw new AssertionError(labels);
        labels.clear();
        RadioGraph.draw(painter,s,320,1,null,1,true);
        if (!labels.contains("SIM 2 · CC2 · CW0") || !labels.contains("0 бит/с · BLER —")
                || labels.contains("SIM 1 · CC0 · CW1")) throw new AssertionError(labels);
        send(frame(IcdScan.HANDOVER,0),4200);
        if(snap(4300).sims[0].unassignedDl[0]!=null) throw new AssertionError("handover");
        scan = new IcdScan();
    }

    public static void main(String[] args) throws Exception {
        unassigned();antennas();
        txPower();bsr();mcsTable();dspMcs();
        pdschImport();
        imports();
        broadcastCard();
        identityBoundary();
        metadata(); modemIdentityGap();
        networkCard();
        lastValues();cwRows();carrierPage();keepCaRepeat();caSwitch();
        liveCc();
        tabs();
        sources();
        exports();scan=new IcdScan();
        configure(188,0,1000);configure(188,1,1000);expect(snap(1000),"--");
        dl(1,0,1,10,1,1200);expect(snap(1200),"--");
        for(int i=0;i<18;i++)dl(0,i%2,0,100,1,1300+i);
        expect(snap(1400),"+-");
        dl(0,0,1,-1,0,1500);dl(0,1,1,0,1023,1550);expect(snap(1550),"+-");
        dl(0,1,1,0,2,1600);expect(snap(1600),"++");
        dl(0,1,1,0,0,1800);expect(snap(1800),"++");
        expect(RadioState.merge(snap(1800),null,1,4700),"--");
        configure(348,0,2000);expect(snap(2000),"+-");
        dl(0,0,1,100,0,2000);expect(snap(2000),"+-");
        dl(0,1,1,0,0,2050);expect(snap(2050),"+-");
        dl(0,0,1,100,0,2100);expect(snap(2100),"++");
        send(frame(0x5c415,0).putInt(60,1724).putShort(64,(short)21),2200);
        expect(snap(2200),"--");
        System.out.println("PASS synthetic ICD -> RadioGraph CA, SIM, CW, PCI, expiry and release");
    }

    /** Channel list of SIM2 with one LTE primary cell. */
    private static byte[] pcc(int earfcn,int pci) {
        ByteBuffer b=ByteBuffer.allocate(105).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(16,8).putInt(20,65).position(32);b.put("ttyCMIPC".getBytes());
        b.putInt(48,0x24541984).put(56,(byte)2).putShort(58,(short)0x4419).putShort(62,(short)41)
            .putShort(64,(short)0x7fe0).putShort(66,(short)37);
        b.putInt(68,0x1000).put(72,(byte)1).putInt(73,15000).putInt(77,15000).putInt(81,earfcn).putInt(85,earfcn+18000).putInt(93,pci).putInt(97,3);
        return b.array();
    }
}
