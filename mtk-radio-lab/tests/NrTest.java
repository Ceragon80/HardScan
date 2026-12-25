package dev.hardscan.radio;

import java.io.*;
import java.util.*;

/** 5G: messages of tools/nr_test_vectors.py (another encoder, invented values), NAS by hand from TS 24.501, pages, switching. */
public final class NrTest {
    private static final String MIB="0b3214";
    private static final String SIB1="640111701040040400024602468acf14842682b00001880022592420000018820112cc013e003199abe0e74020b01d804934";
    private static final String SETUP_REQUEST="100000060728";
    private static final String SETUP_COMPLETE="100000df801300";
    private static final String RELEASE_LTE="128100a280";
    private static final String RELEASE_INACTIVE="12200000000000800000c4";
    private static final String NSA="0c1b04580a631a82927100009a4de180000188300842c0760124e1234a2a00047000271000a01000009022409817d8010204";
    private static final String REPORT="00440005415e140a00a84bc78368";

    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void same(Object got,Object want,String what) { check(Objects.equals(got,want),what+": "+got+" != "+want); }
    private static byte[] hex(String s) {
        s=s.replace(" ","");
        byte[] b=new byte[s.length()/2];
        for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return b;
    }

    public static void main(String[] args) throws Exception {
        RrcTree.nr=new RrcTree(new FileInputStream("assets/nr_rrc.bin"));
        rrc();nas();numbers();record();switching();merge();pages();limit();state();
        System.out.println("NrTest OK");
    }

    private static NrScan.View now(NrScan s) { return s.view(0); }

    private static void rrc() {
        NrScan s=new NrScan();
        String j=s.message(1300,hex(MIB),0,0x38a,1000);
        check(j.contains("\"msg\":\"MIB\"")&&j.contains("\"cellBarred\":\"notBarred\""),j);
        same(now(s).barred,"notBarred","barred");
        for(int type:new int[]{1310}) {
            j=s.message(type,hex(SIB1),0,0x38a,2000);
            NrScan.Cell c=now(s).sib;
            check(j.contains("\"msg\":\"SIB1\"")&&j.contains("\"nci\":"+0x12345678L),j);
            same(c.mcc+"/"+c.mnc,"001/02","PLMN");same(c.tac,0x123,"TAC");same(c.nci,0x12345678L,"NCI");same(c.band,78,"band");
            same(c.scs,"kHz30","SCS");same(c.rb,273,"RB");same(c.mhz(),100.0,"MHz");same(c.ulMhz(),100.0,"UL MHz");
            same(c.tdd,"5 ms · DL 7+6 · UL 2+4","TDD");same(c.ssbPeriod,"20 ms","SSB");same(c.power,17,"power");same(c.rxLevMin,-124,"qRxLevMin");
            same(c.offsetA,86,"offset");same(c.prach,159,"PRACH");
        }
        j=s.message(1313,hex(SETUP_REQUEST),0,0x37e,3000);
        check(j.contains("RRC Setup Request")&&j.contains("mo-Data")&&j.contains("\"dir\":\"ul\"")&&!j.contains("12345"),j);
        same(now(s).rrc,"CONNECTING","state");
        j=s.message(1302,hex(SETUP_COMPLETE),0,0x37e,3100);check(j.contains("RRC Setup Complete"),j);same(now(s).rrc,"CONNECTED","state");
        j=s.message(1301,hex(RELEASE_INACTIVE),0,0x37e,4000);check(j.contains("RRC Release"),j);same(now(s).rrc,"INACTIVE","suspended");
        j=s.message(1301,hex(RELEASE_LTE),0,0x37e,4000);check(j.contains("LTE EARFCN 1300"),j);same(now(s).rrc,"IDLE","released");

        j=s.message(1303,hex(NSA),0,0x37e,5000);
        NrScan.Cell g=now(s).scg;
        check(g!=null,"no SCG: "+j);
        same(g.pci,321,"PCI");same(g.ssb,640000,"SSB");same(g.pointA,638000,"point A");same(g.band,78,"band");same(g.mhz(),100.0,"MHz");same(g.power,18,"power");
        same(g.tdd,"5 ms · DL 7+6 · UL 2+4","TDD");
        check(j.contains("640000/321")&&j.contains("A3"),j);
        j=s.message(1302,hex(REPORT),0,0x37e,6000);
        NrScan.View v=now(s);
        same(v.reportEvent,"A3","event");same(v.report.size(),2,"cells");
        NrScan.Measured a=v.report.get(0),b=v.report.get(1);
        check(a.serving&&a.pci==321&&a.rsrp==-90&&a.rsrq==-11.5&&a.sinr==17,a.text());
        check(!b.serving&&b.pci==322&&b.arfcn==640000&&b.rsrp==-85&&b.rsrq==-11&&b.sinr==22,b.text());
        s.lteRelease(0);check(now(s).scg==null,"the leg goes with the anchor");
        same(s.view(1).signals.size(),0,"other SIM");same(now(s).signals.size(),8,"signals");
        for(LteSignal x:now(s).signals) {
            same(x.tag(),"NR","tag");
            String t=x.details(null);
            check(t.contains("OTA_NR_RRC_")&&!t.contains("дальше не разобрано")&&!t.contains("Нет описания"),t);
        }
        // A cut message must neither throw nor be taken for a whole one.
        byte[] cut=Arrays.copyOf(hex(SIB1),6);
        NrScan c=new NrScan();c.message(1310,cut,0,0x38a,1);check(now(c).sib==null,"cut SIB1");
        for(int t=NrScan.FIRST;t<=NrScan.LAST;t++)for(int n=0;n<4;n++)c.message(t,new byte[n],1,0,2);
        for(int t=802;t<=804;t++)for(int n=0;n<4;n++)c.message(t,new byte[n],1,0,2);
        same(NrScan.words("mobilityFromNRCommand"),"Mobility From NR Command","name");same(NrScan.words("ulInformationTransfer"),"UL Information Transfer","name");
        same(NrScan.words("scgFailureInformation"),"SCG Failure Information","name");same(NrScan.words("securityModeCommand"),"Security Mode Command","name");
        same(NrScan.words("ueCapabilityInformation"),"UE Capability Information","name");same(NrScan.words("mcgFailureInformation-r16"),"MCG Failure Information","name");
    }

    private static void nas() {
        NrScan s=new NrScan();
        String j=s.message(804,hex("7e00 41 79 000d 01 00f120 0000 0000 0000000000"),0,0x169,1);
        check(j.contains("Registration Request")&&j.contains("initial")&&j.contains("\"dir\":\"ul\""),j);same(now(s).registration,"REGISTERING","state");
        // Registration Accept: result, 5G-GUTI of the test network 001 02
        j=s.message(802,hex("7e00 42 01 01 77 000b f2 00f120 0a 0083 11223344 54 07 0000f120000123"),0,0x169,2);
        NrScan.View v=now(s);
        same(v.registration,"REGISTERED","state");same(v.guti,"001 02 · AMF 10/2/3 · TMSI 11223344","GUTI");
        check(!j.contains("11223344")&&!j.contains("GUTI"),"identity in the journal: "+j);
        check(v.signals.get(0).details(null).contains("5G-GUTI: 001 02"),"identity on the screen");same(v.signals.get(0).tag(),"5GMM","tag");
        j=s.message(802,hex("7e02 aabbccdd 05 7e00 44 1b"),0,0x169,3);check(j.contains("Registration Reject")&&j.contains("#27 N1 mode not allowed"),j);
        j=s.message(802,hex("7e02 aabbccdd 05 912345678899"),0,0x169,3);check(j.contains("зашифровано"),j);
        j=s.message(802,hex("7e00 4c 10 0007 f4 0083 11223344"),0,0x169,3);check(j.contains("Service Request")&&j.contains("\"data\"")&&!j.contains("11223344"),j);
        // PDU Session Establishment Accept: IPv4, one QoS rule, AMBR 500/100 Mbps, address, slice, flow with 5QI 9, DNN
        String accept="2e 05 01 c2 11 0006 01 0003 30 31 01 06 06 01f4 06 0064 29 05 01 0a000001 22 04 01 000001 79 0006 01 20 41 01 01 09 25 09 04 74657374 03 6c6162";
        j=s.message(803,hex(accept),0,0x167,4);
        v=now(s);same(v.sessions.size(),1,"sessions");
        NrScan.Session x=v.sessions.get(0);
        same(x.id,5,"id");same(x.type,"IPv4","type");same(x.ambr,"500 Mbps / 100 Mbps","AMBR");same(x.ip,"10.0.0.1","IP");same(x.slice,"SST 1 SD 000001","slice");same(x.dnn,"test.lab","DNN");same(x.qi,9,"5QI");
        check(!j.contains("10.0.0.1")&&!j.contains("test.lab")&&j.contains("\"5qi\":9"),"address in the journal: "+j);
        same(v.signals.get(0).tag(),"5GSM","tag");
        j=s.message(803,hex("2e 06 02 c3 1b"),0,0x167,5);check(j.contains("#27 missing or unknown DNN"),j);
        s.message(803,hex("2e 05 03 d4"),0,0x167,6);same(now(s).sessions.size(),0,"released");
        s.message(803,hex(accept),0,0x167,7);s.message(802,hex("7e00 45 01"),0,0x169,8);
        same(now(s).sessions.size(),0,"deregistered");same(now(s).registration,"NOT REGISTERED","state");
    }

    private static void numbers() {
        same(NrScan.mhz(640000),3600.0,"3.6 GHz");check(Math.abs(NrScan.mhz(155050)-775.25)<1e-6&&Math.abs(NrScan.mhz(2071667)-27550.08)<1e-6,"frequency");
        same(NrScan.bandwidth("kHz15",106),20.0,"20 MHz");same(NrScan.bandwidth("kHz120",264),400.0,"400 MHz");check(Double.isNaN(NrScan.bandwidth("kHz30",7)),"none");
        same(NrScan.duplex(78),"TDD","n78");same(NrScan.duplex(28),"FDD","n28");same(NrScan.duplex(258),"TDD","n258");same(NrScan.duplex(-1),null,"none");
        same(NrScan.rate(1,64),"64 Kbps","rate");same(NrScan.rate(11,2),"2 Gbps","rate");same(NrScan.rate(5,8),"2.0 Mbps","2048 Kbps");
    }

    /** The trace record: u16 module at 14, marker, u16 4, channel, length, message. */
    private static byte[] trace(int type,int module,byte[] m) {
        byte[] r=new byte[36+m.length];
        r[14]=(byte)module;r[15]=(byte)(module>>8);
        int[] mark={0x8f,0x9a,0x9a,0x8d,4,0,type&255,type>>8,0,0,m.length&255,m.length>>8};
        for(int i=0;i<12;i++)r[24+i]=(byte)mark[i];
        System.arraycopy(m,0,r,36,m.length);
        return r;
    }

    private static void record() throws Exception {
        RadioEvents e=new RadioEvents();
        OtaScan o=new OtaScan(e);
        byte[] r=trace(1310,0x38b,hex(SIB1));o.record(r,r.length,1000);
        r=trace(802,0x16a,hex("7e00 44 0b"));o.record(r,r.length,2000);o.record(r,r.length,2010);
        same(o.nr.view(1).signals.size(),2,"SIM 2, the repeat dropped");same(o.nr.view(0).signals.size(),0,"SIM 1");same(o.nr.view(1).sib.band,78,"band");
        check(e.lte.of(1).toString().length()>0&&e.lte.of(1).size()==1,"event");
        StringWriter w=new StringWriter();o.flush(w,"mtk.live");
        String[] rows=w.toString().trim().split("\n");
        same(rows.length,2,"rows");
        for(String x:rows)check("mtk.live.ota".equals(new org.json.JSONObject(x).getString("source")),x);
    }

    private static RadioState.Snap snap(String a,String b) {
        RadioState.Snap s=new RadioState.Snap();s.sims[0].tech=a;s.sims[1].tech=b;return s;
    }
    private static void switching() {
        GsmSwitch w=new GsmSwitch();
        check(!w.update(snap("LTE","LTE"))&&w.set==GsmSwitch.LTE,"LTE");
        check(w.update(snap("NR","LTE"))&&w.set==GsmSwitch.NR,"5G by itself");
        check(!w.update(snap(null,"LTE"))&&w.set==GsmSwitch.NR,"a pause");
        w.pages(GsmSwitch.LTE);check(!w.update(snap("NR","LTE"))&&w.set==GsmSwitch.NR&&!w.offers(GsmSwitch.LTE),"no LTE pages in 5G SA");
        w.choose(1);same(w.set,GsmSwitch.LTE,"other SIM");w.choose(0);same(w.set,GsmSwitch.NR,"back");
        check(w.update(snap("2G","LTE"))&&w.set==GsmSwitch.GSM,"5G to 2G");check(w.update(snap("LTE","LTE"))&&w.set==GsmSwitch.LTE,"LTE again");
        RadioState.Snap nsa=snap("LTE","LTE");nsa.nr[0]=new RadioState.NrCell();nsa.nr[0].pci=321;
        w.pages(GsmSwitch.NSA);same(w.set,GsmSwitch.LTE,"no 5G leg");
        nsa.nowMs=1000;check(w.update(nsa)&&w.set==GsmSwitch.NSA&&w.offers(GsmSwitch.LTE)&&!w.offers(GsmSwitch.NR),"NSA by itself, LTE stays in the panel");
        w.pages(GsmSwitch.LTE);check(!w.update(nsa)&&w.set==GsmSwitch.LTE,"LTE pages by hand");w.pages(GsmSwitch.NSA);
        RadioState.Snap gone=snap("LTE","LTE");gone.nowMs=5000;check(!w.update(gone)&&w.set==GsmSwitch.NSA,"a handover of the anchor");
        gone.nowMs=11000;check(w.update(gone)&&w.set==GsmSwitch.LTE,"the leg is gone");
    }

    private static RadioState.Sim phone(boolean sa) {
        RadioState.Sim m=new RadioState.Sim();m.tech=sa?"NR":"LTE";m.nr=new RadioState.NrCell();
        m.nr.sa=sa;m.nr.arfcn=640000;m.nr.pci=321;m.nr.band=78;m.nr.nci=sa?0x12345678L:-1;m.nr.ss[0]=-90;m.nr.ss[1]=-11;m.nr.ss[2]=17;
        return m;
    }
    private static void merge() {
        RadioState.Snap modem=new RadioState.Snap();modem.nowMs=100000;
        modem.nrModem[0]=new NrScan.View();
        modem.sims[0].tech="LTE";                                   // LTE left over, nothing measured
        modem.sims[1].tech="LTE";modem.sims[1].rsrp=-100;
        RadioState.Snap s=RadioState.merge(modem,new RadioState.Sim[]{phone(true),phone(false)},0,100500);
        check(s.fromModem&&s.sims[0].nr()&&s.nr[0].sa&&s.nrModem[0]==modem.nrModem[0],"SA from Android next to the modem");
        check(s.sims[1].lte()&&s.sims[1].rsrp==-100&&!s.nr[1].sa,"NSA keeps the anchor of the modem");
        same(s.nrHistory[0].size(),1,"point");same(s.nrHistory[0].get(0).nr[0],-90.0,"RSRP");
        s=RadioState.merge(modem,new RadioState.Sim[]{phone(true),phone(false)},0,101500);same(s.nrHistory[0].size(),2,"second point");
        s=RadioState.merge(null,new RadioState.Sim[]{phone(true),new RadioState.Sim()},0,102500);check(!s.fromModem&&s.nr[1]==null&&s.nrHistory[0].size()==3,"Android alone");
    }

    private static final class Paint implements GraphPainter {
        final StringBuilder all=new StringBuilder();
        final Map<String,String> seen=new HashMap<>();
        public void rect(float l,float t,float r,float b,float radius,int color) { check(l>=-1&&r<=321,"bar "+l+" "+r); }
        public void line(float x,float y,float x1,float y1,float width,int color) {}
        public void polyline(float[] xy,int n,float w,int c) {}
        public void polygon(float[] xy,int n,int c) {}
        public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
        public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
            float width=measure(s,size,bold),left=align==CENTER?x-width/2:align==RIGHT?x-width:x;
            check(left>=0&&left+width<=321,"overflow: "+s);
            all.append(s).append('|');
            return width;
        }
        public void observation(String key,String value,float y) { check(UiScreenTrace.accepts(key,value),key+" = "+value);seen.put(key,value); }
    }
    private static String paint(RadioState.Snap s,int page) { Paint p=new Paint();ExpertNr.draw(p,s,null,0,s!=null&&s.sims[0].lte(),page,320,1,700);return p.all.toString(); }

    private static void pages() {
        for(int i=0;i<ExpertNr.TITLES.length;i++)paint(null,i);
        for(int i=0;i<ExpertNr.NSA_TITLES.length;i++)paint(snap("LTE","LTE"),i);
        NrScan m=new NrScan();
        m.message(1310,hex(SIB1),0,0x38a,1);m.message(1303,hex(NSA),0,0x37e,2);m.message(1302,hex(REPORT),0,0x37e,3);
        m.message(803,hex("2e 05 01 c2 11 0006 01 0003 30 31 01 06 06 01f4 06 0064 29 05 01 0a000001 79 0006 01 20 41 01 01 09"),0,0x167,4);
        RadioState.Snap s=snap("NR","LTE");s.nowMs=5000;s.nrModem[0]=m.view(0);s.nr[0]=phone(true).nr;
        NrScan.Measured n=new NrScan.Measured();n.pci=322;n.arfcn=640000;n.rsrp=-99;s.nr[0].neighbours.add(n);
        for(int i=0;i<ExpertNr.TITLES.length;i++)check(paint(s,i).contains("-90 dBm|"),"header "+i);
        String t=paint(s,6);check(t.contains("SA|")&&t.contains("3600.00 MHz")&&t.contains("322|")&&t.contains("A3|"),t);
        t=paint(s,9);check(t.contains("100 MHz / 273 RB")&&t.contains("5 ms · DL 7+6 · UL 2+4")&&t.contains("TDD")&&t.contains("30 kHz")&&t.contains("012345678"),t);
        t=paint(s,2);check(t.contains("500 Mbps / 100 Mbps")&&t.contains("10.0.0.1"),t);
        t=paint(s,10);check(t.contains("Measurement Report")&&t.contains("5GSM|"),t);
        s.nr[0].nci=77;t=paint(s,9);check(!t.contains("273 RB"),"settings of another cell");
        s.nr[0]=phone(false).nr;s.sims[0].tech="LTE";t=paint(s,11);check(t.contains("638000")&&t.contains("18 dBm"),"NSA takes the added cell: "+t);
    }

    /** The limit is for files only: a capture ran into it after 225 s. */
    private static void limit() throws Exception {
        long was=DmfTrace.importLimit;
        DmfTrace.importLimit=100000;
        try {
            new DmfTrace(new StringWriter()).live(new ByteArrayInputStream(new byte[300000]),()->1000L,(x,f,l,c,ca,av,cm,ul,p,cf,id,sec)->{});
            boolean stopped=false;
            byte[] file=new byte[300000];System.arraycopy(new byte[]{33,78,83,71},0,file,0,4);
            try { new DmfTrace(new StringWriter()).read(new ByteArrayInputStream(file)); }
            catch(IOException e) { stopped=e.getMessage().contains("Лимит распаковки"); }
            check(stopped,"import keeps its limit");
        } finally { DmfTrace.importLimit=was; }
    }

    /** The modem tells the RRC state once: it holds while the cell is measured, and goes with the measurements. */
    private static void state() {
        L1CellScan c=new L1CellScan();
        java.nio.ByteBuffer f=CaCardTest.frame(IcdScan.RRC_STATE,0).putInt(20,11).put(56,(byte)1).put(57,(byte)4).put(58,(byte)0x20);
        c.icd.record(f.array(),f.capacity(),1000);
        for(long t=2000;t<=60000;t+=1000) {
            f=CaCardTest.frame(IcdScan.CA_MEAS,0).putShort(76,(short)9).putInt(80,200).putShort(244,(short)-105).putShort(252,(short)4).putShort(254,(short)9).putShort(256,(short)-1).putShort(258,(short)2);
            c.icd.record(f.array(),f.capacity(),t);
        }
        same(ExpertLteEvents.capture(c,60500).rach(0)[0],"CONNECTED","a minute later");
        same(ExpertLteEvents.capture(c,80000).rach(0)[0],"n/a","no measurements any more");
    }
}
