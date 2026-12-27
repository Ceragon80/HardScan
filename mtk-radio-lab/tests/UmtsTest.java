package dev.hardscan.radio;

import java.io.*;
import java.nio.*;
import java.util.*;

/** 3G: engineering frames, RRC messages of another encoder, sessions, pages, switching. All values are invented. */
public final class UmtsTest {
    private static final String REQUEST="3100000000001010000080f0",CELL_UPDATE="0800000000000000004c",REPORT="22400018c8a0a0003200",TO_FACH="28000140",RELEASE="3c00";
    private static final int NONE=RadioState.NONE;

    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void same(Object got,Object want,String what) { check(Objects.equals(got,want),what+": "+got+" != "+want); }
    private static byte[] hex(String s) {
        s=s.replace(" ","");
        byte[] b=new byte[s.length()/2];
        for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return b;
    }

    public static void main(String[] args) throws Exception {
        RrcTree.umts=new RrcTree(new FileInputStream("assets/umts_rrc.bin"));
        frames();noise();rrc();channel();sessions();record();merge();switching();pages();dataMode();orders();asked();phone();
        System.out.println("UmtsTest OK");
    }

    private static ByteBuffer frame(int id,int module,int length) {
        ByteBuffer b=ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        return b.put(0,(byte)0x13).putShort(1,(short)length).putShort(6,(short)77).putShort(8,(short)module).putInt(16,101).putInt(20,id).putInt(24,length-52).putInt(56,77);
    }
    private static ByteBuffer dch(int slot) {
        ByteBuffer b=frame(16571,163+slot,2752).put(60,(byte)17).put(61,(byte)1).put(62,(byte)3);
        int[][] c={{10700,100,-85,-7,0},{10700,200,-95,-14,1},{10700,300,-101,-20,1}};
        for(int i=0;i<3;i++) {
            int o=64+84*i;
            b.putShort(o,(short)c[i][0]).putShort(o+2,(short)c[i][1]).putInt(o+4,c[i][2]).putInt(o+8,c[i][3]).put(o+12,(byte)c[i][4]).put(o+13,(byte)1)
                .putInt(o+16,-78).putInt(o+20,12<<16|345).putShort(o+26,(short)1).putShort(o+28,(short)2).putShort(o+50,(short)678).put(o+52,(byte)9).putShort(o+78,(short)9750);
        }
        return b.putShort(90,(short)250).putShort(92,(short)99);
    }
    private static ByteBuffer camped(int slot) {
        ByteBuffer b=frame(16564,167+slot,192).putShort(62,(short)10700).putShort(64,(short)100).put(67,(byte)-18).put(68,(byte)-115)
            .putInt(72,25*4096).putInt(76,10*4096).putInt(80,-90*4096).putInt(84,-8*4096-2048).put(91,(byte)1).putInt(92,-80).putInt(96,12<<16|345);
        b.put(109,(byte)1);
        byte[] plmn={2,5,0,9,9,15};for(int i=0;i<6;i++)b.put(110+i,plmn[i]);
        return b.put(146,(byte)1).putShort(148,(short)678).put(150,(byte)1).put(151,(byte)9).put(152,(byte)1).put(154,(byte)16).put(155,(byte)1).put(156,(byte)2)
            .put(182,(byte)33).put(183,(byte)-104).putShort(186,(short)9750);
    }
    private static ByteBuffer rrcState(int module,int state) { return frame(16562,module,72).put(60,(byte)4).put(61,(byte)state); }
    private static ByteBuffer antenna(int slot) {
        return frame(16633,370+slot,96).put(60,(byte)1).putShort(70,(short)11).putShort(82,(short)13).putShort(86,(short)-84).putShort(88,(short)-88).putShort(90,(short)-77).putShort(92,(short)-81);
    }
    private static void feed(EmUmtsScan s,ByteBuffer b,long at) { s.accept(0x13,at);for(byte x:b.array())s.accept(x&255,at); }

    /** Without the frames of the cell: the channel of the carrier report, the level of the antennas; counters of HSPA. */
    private static void asked() throws Exception {
        L1CellScan c=new L1CellScan();
        ByteBuffer r=ByteBuffer.allocate(105).order(ByteOrder.LITTLE_ENDIAN);
        r.putInt(16,8).putInt(20,65).position(32);r.put("ttyCMIPC".getBytes());
        r.putInt(48,0x24541984).put(56,(byte)2).putShort(58,(short)0x4419).putShort(62,(short)41).putShort(64,(short)0x7fe0).putShort(66,(short)37);
        r.putInt(68,4).put(72,(byte)1).putInt(73,5000).putInt(77,5000).putInt(81,10700).putInt(85,9750).putInt(93,100).putInt(97,1);
        c.mipc.record(r.array(),105,1000);
        same(c.mipc.umtsServing(1,2000)[1],100,"carrier report");same(c.mipc.umtsServing(1,40000),null,"an old one");same(c.mipc.umtsServing(0,2000),null,"the other SIM");
        ByteBuffer a=antenna(1).putShort(62,(short)1).putShort(64,(short)-84).putShort(66,(short)-9).putShort(68,(short)-77);
        feed(c.emUmts,a,2000);
        EmUmtsScan.Cell x=c.emUmts.heard(1,10700,100,true,2500);
        same(x.rscp+"/"+x.ecno+"/"+x.rssi+"/"+x.band,"-84.0/-9.0/-77/1","level by the antennas");same(c.emUmts.heard(1,10700,100,true,13000),null,"too old");
        ByteBuffer h=frame(16654,187,168).putInt(60,1).putInt(64,39328).putInt(68,52912).putInt(84,40).putInt(92,32);
        feed(c.emUmts,h,3000);
        ByteBuffer e=frame(16653,187,1308).putInt(60,1).putInt(76,5256).putInt(96,20).putInt(172,12).putInt(176,16);
        feed(c.emUmts,e,3000);
        EmUmtsScan.Hspa v=c.emUmts.hspa(1);
        same(v.dl+"/"+v.again()+"/"+v.ul+"/"+v.ack+"/"+v.nack,"39328/20/5256/12/16","counters");check(v.down(4000)&&!v.down(7000)&&!c.emUmts.hspa(0).down(4000),"for three seconds, of this SIM");
        feed(c.emUmts,h.putInt(84,10),5000);same(c.emUmts.hspa(1).again(),-1,"too few");
    }

    /** The modem tells that the SIM is in 3G and nothing of the cell: Android's own is shown and named so. */
    private static void phone() {
        RadioState.Snap m=snap("3G","LTE");m.nowMs=1000000;m.sims[0].umts=new UmtsView();
        RadioState.Point p=new RadioState.Point();p.ms=1000000;m.history[0].add(p);
        RadioState.Sim a=new RadioState.Sim(),b=new RadioState.Sim();
        a.slot=0;a.tech="3G";a.earfcn=10700;a.pci=100;a.rsrp=-85;a.rsrq=-7;a.cell="LAC 678 · CID "+(12<<16|345);a.networkCode="250 99";b.slot=1;
        RadioState.Snap s=RadioState.merge(m,new RadioState.Sim[]{a,b},0,1000500);
        check(s.fromModem&&s.sims[0].phoneLevel,"level of the phone");
        for(int i:new int[]{0,5,6,7})has(paint(s,i),"10700","-85.0 dBm","-7.0 dB","B01","678","12 / 345","от Android");
        same(p.umts[1],-85.,"the chart");
        a.rsrp=-90;same(RadioState.merge(m,new RadioState.Sim[]{a,b},0,1000900).sims[0].rsrp,-90,"follows the phone");
        // Joined in the middle of 3G: no registration yet, the report of the level names the network.
        L1CellScan c=new L1CellScan();
        ByteBuffer r=ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN);
        r.putInt(16,8).putInt(20,64).position(32);r.put("ttyCMIPC".getBytes());
        r.putInt(48,0x24541984).put(56,(byte)1).putShort(58,(short)MipcScan.SIGNAL_IND).putShort(62,(short)40).putShort(64,(short)0x10e).putShort(66,(short)36).putInt(96,96);
        c.mipc.record(r.array(),104,1000);
        same(c.mipc.registeredAct(0),96,"network by the level");same(c.mipc.registeredAct(1),-1,"the other SIM");
        // Another cell than the modem names: its level is not taken.
        m=snap("3G","LTE");m.nowMs=1000000;m.sims[0].earfcn=10700;m.sims[0].pci=200;
        s=RadioState.merge(m,new RadioState.Sim[]{a,b},0,1000500);
        check(!s.sims[0].phoneLevel&&s.sims[0].rsrp==NONE,"another cell");has(paint(s,5),"Модем не прислал кадры соты 3G");
        // The modem's own level stays.
        m=snap("3G","LTE");m.nowMs=1000000;m.sims[0].earfcn=10700;m.sims[0].pci=100;m.sims[0].rsrp=-70;
        same(RadioState.merge(m,new RadioState.Sim[]{a,b},0,1000500).sims[0].rsrp,-70,"level of the modem");
    }

    private static void frames() throws Exception {
        EmUmtsScan s=new EmUmtsScan();
        feed(s,camped(0),1000);feed(s,rrcState(173,1),1000);feed(s,rrcState(167,6),1000);
        EmUmtsScan.Cell c=s.serving(0,2000);
        check(c!=null&&!c.dch,"camped");
        same(c.uarfcn+"/"+c.psc+"/"+c.uarfcnUl,"10700/100/9750","cell");same(c.rscp+"/"+c.ecno,"-90.0/-8.5","level");same(c.rssi,-80,"RSSI");
        same(c.cid,12L<<16|345,"id");same(c.mcc+"/"+c.mnc+"/"+c.lac+"/"+c.rac,"250/99/678/9","area");same(c.txDbm,NONE,"no transmitter");
        same(s.state(0),"CELL_FACH","state");
        EmUmtsScan.Broadcast b=s.broadcast(0);
        same(b.qualMin+"/"+b.rxLevMin+"/"+b.srxlev+"/"+b.squal+"/"+b.cpichDbm+"/"+b.interference+"/"+b.ura,"-18/-115/25.0/10.0/33/-104/258","broadcast");

        feed(s,dch(0),3000);feed(s,rrcState(173,4),3000);feed(s,antenna(0),3000);
        c=s.serving(0,3000);
        check(c.dch,"dedicated");same(c.txDbm,17,"power");same(c.cells.size(),3,"cells");check(c.cells.get(0).active&&!c.cells.get(1).active,"active set");
        same(c.rscp+"/"+c.ecno,"-85.0/-7.0","level");same(c.cid,12L<<16|345,"id");same(s.state(0),"CELL_DCH","state");
        check(s.broadcast(0)!=null,"the broadcast is of the same cell");
        EmUmtsScan.Antennas a=s.antennas(0,3000);
        same(a.dpcch+"/"+a.headroom+"/"+a.rscp[0]+"/"+a.rscp[1]+"/"+a.rssi[1],"11/13/-84/-88/-81","antennas");
        check(s.serving(0,3000+EmUmtsScan.FRESH_MS+1)==null&&s.antennas(0,7000)==null,"old data");check(s.serving(1,3000)==null,"other SIM");
        feed(s,dch(1).put(61,(byte)0).putShort(66,(short)101),3000);
        same(s.serving(1,3000).psc,101,"SIM2");same(s.serving(1,3000).txDbm,NONE,"transmitter off");
        StringWriter w=new StringWriter();s.flush(w,"x");
        String j=w.toString();
        check(j.contains("x.umts_em_cell")&&j.contains("\"txDbm\":17")&&j.contains("x.umts_em_antennas"),j);
        check(!j.contains("678")&&!j.contains("345"),"area and cell in the journal: "+j);
    }

    private static void noise() {
        EmUmtsScan s=new EmUmtsScan();
        for(int k:new int[]{1,6,16,20,24,28,56}) { ByteBuffer b=dch(0);b.put(k,(byte)(b.get(k)^0x40));feed(s,b,1000);s.breakFrame(); }
        check(s.serving(0,1000)==null,"a wrong heading");
        feed(s,dch(0).putInt(68,0),1000);check(s.serving(0,1000)==null,"no level, no cell");
        s=new EmUmtsScan();feed(s,camped(0).putShort(62,(short)-1),1000);check(s.serving(0,1000)==null,"no channel");
        Random r=new Random(3);
        for(int i=0;i<300000;i++)s.accept(r.nextInt(8)==0?0x13:r.nextInt(256),i);
        check(s.serving(0,300000)==null&&s.serving(1,300000)==null,"noise");
        feed(s,camped(0),300001);feed(s,camped(0),300002);check(s.serving(0,300002)!=null,"after the noise");
    }

    private static String message(UmtsRrc u,int type,String h) { byte[] b=hex(h);return u.message(0,type,UmtsRrc.name(type,b),RrcTree.umts.text(type,b)); }
    private static void rrc() {
        UmtsRrc u=new UmtsRrc();
        same(UmtsRrc.name(UmtsRrc.UL_CCCH,hex(REQUEST)),"RRC Connection Request","name");same(UmtsRrc.name(UmtsRrc.UL_CCCH,hex(CELL_UPDATE)),"Cell Update","name");
        same(UmtsRrc.name(UmtsRrc.UL_DCCH,hex(REPORT)),"Measurement Report","name");same(UmtsRrc.name(UmtsRrc.DL_DCCH,hex(TO_FACH)),"Physical Channel Reconfiguration","name");
        same(UmtsRrc.name(UmtsRrc.DL_DCCH,hex(RELEASE)),"RRC Connection Release","name");same(UmtsRrc.name(UmtsRrc.DL_DCCH,new byte[0]),"?","empty");
        same(message(u,UmtsRrc.UL_CCCH,REQUEST),"originatingInteractiveCall","cause");same(u.state(0).accessEcno,-9.5,"Ec/N0 of the access");
        same(message(u,UmtsRrc.UL_CCCH,CELL_UPDATE),"cellReselection","cause");
        same(message(u,UmtsRrc.UL_DCCH,REPORT),"1a · PSC 100","report");
        same(u.state(0).reportEcno+"/"+u.state(0).reportRscp,"-14.5/-106.0","report");
        same(message(u,UmtsRrc.DL_DCCH,TO_FACH),"→ CELL_FACH","state");same(u.state(0).rrc,"CELL_FACH","state");
        same(message(u,UmtsRrc.DL_DCCH,RELEASE),"normalEvent","release");same(u.state(0).rrc,"IDLE","released");same(u.state(1).rrc,null,"other SIM");
        for(int t:new int[]{UmtsRrc.UL_CCCH,UmtsRrc.DL_CCCH,UmtsRrc.UL_DCCH,UmtsRrc.DL_DCCH,UmtsRrc.MIB,UmtsRrc.PCCH})for(int n=0;n<6;n++) {
            byte[] b=new byte[n];for(int k=0;k<n;k++)b[k]=(byte)(37*k+11*t);
            UmtsRrc.name(t,b);String tree=RrcTree.umts.text(t,b);u.message(1,t,UmtsRrc.name(t,b),tree);
        }
    }

    /** The fields of a channel as the tree writes them. */
    private static void channel() {
        UmtsRrc u=new UmtsRrc();
        String setup="rrc-StateIndicator: cell-DCH\npowerControlAlgorithm\n  algorithm1: 1\nspreadingFactor: sf32\nsf-AndCodeNumber\n  sf64: 5\n";
        same(u.message(0,UmtsRrc.DL_CCCH,"RRC Connection Setup",setup),"→ CELL_DCH","setup");
        UmtsRrc.State s=u.state(0);
        same(s.sfUl+"/"+s.sfDl+"/"+s.algorithm+"/"+s.step,"32/64/1/2 dB","dedicated");check(!s.hsdpa&&!s.hsupa,"no HSPA");
        String bearer="rrc-StateIndicator: cell-DCH\nul-TrCH-Type\n  e-dch\n    modeSpecific\n      fdd\n        tti: tti2\nnumberOfProcesses: 8\nmac-ehs\n  x: 1\nnotPresent\n"
            +"ul-EDCH-Information\n  maxChannelisationCodes: sf4x2-and-sf2x2\nservingGrant\n  value: 21\ndl-HSPDSCH-Information\n  dl-64QAM-Configured: true\n";
        same(u.message(0,UmtsRrc.DL_DCCH,"Radio Bearer Setup",bearer),"→ CELL_DCH · HSDPA · HSUPA","bearer");
        s=u.state(0);
        same(s.sfUl+"/"+s.tti+"/"+s.codes+"/"+s.harq+"/"+s.mac+"/"+s.grant+"/"+s.qam64,"null/2 ms/2×SF4 + 2×SF2/8/MAC-ehs/21/true","HSPA");
        u.message(0,UmtsRrc.DL_DCCH,"RRC Connection Release","releaseCause: normalEvent\n");
        s=u.state(0);check(!s.hsdpa&&s.codes==null&&s.sfDl==null&&s.harq==null,"nothing is left of the channel");
    }

    private static final String ACTIVATE="0a 41 05 03 0c 000000000000000000000000 02 0121 28 09 04 74657374 03 6c6162";
    // QoS: MBR 1024 kbps up and 8640 + 21 Mbps down, no guaranteed rate.
    private static final String ACCEPT="8a 42 03 0e 0000000000 87 fe 0000000000 4f 00 04 2b 06 0121 0a000001";
    private static void sessions() {
        UmtsRrc u=new UmtsRrc();
        u.session(0,hex(ACTIVATE));
        UmtsRrc.Session s=u.sessions(0).get(0);
        same(s.nsapi+"/"+s.apn+"/"+s.state,"5/test.lab/Requested","request");
        u.session(0,hex(ACCEPT));
        s=u.sessions(0).get(0);
        same(s.apn+"/"+s.ip+"/"+s.state,"test.lab/10.0.0.1/Active","accept");same(s.mbr,"21 Mbps / 1.024 Mbps","MBR");same(s.gbr,"- / -","GBR");
        for(int n=0;n<hex(ACCEPT).length;n++)u.session(1,Arrays.copyOf(hex(ACCEPT),n));
        u.session(0,hex("0a 47"));same(u.sessions(0).size(),1,"a cut message");
        u.session(0,hex("0a 47 00"));same(u.sessions(0).size(),0,"closed");
    }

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
        byte[] r=trace(UmtsRrc.UL_CCCH,0xb1,hex(REQUEST));o.record(r,r.length,1000);
        r=trace(UmtsRrc.DL_DCCH,0xb1,hex(TO_FACH));o.record(r,r.length,1500);
        r=trace(UmtsRrc.DL_DCCH,0xb1,hex(RELEASE));o.record(r,r.length,2000);
        r=trace(0x1a2,0x167,hex(ACTIVATE));o.record(r,r.length,2500);
        StringWriter w=new StringWriter();o.flush(w,"x");
        String j=w.toString();
        check(j.contains("\"rat\":\"3G\"")&&j.contains("RRC Connection Request")&&j.contains("\"release\":\"normalEvent\""),j);check(!j.contains("test.lab"),"APN in the journal");
        same(o.umts.sessions(0).get(0).apn,"test.lab","the APN is for the screen");
        List<LteSignal> all=o.umts.signals(0);
        int rrc=0;
        for(LteSignal x:all)if("UMTS".equals(x.tag())) {
            rrc++;String t=x.details(null);
            check(t.contains("OTA_UMTS_")&&!t.contains("дальше не разобрано")&&!t.contains("Нет описания"),t);
        }
        same(rrc,3,"messages");same(o.umts.signals(1).size(),0,"other SIM");
        boolean seen=false;
        for(LteEvents.Event x:e.lte.of(0))seen|=x.name.equals("UMTS_RRC_Connection_Release");
        check(seen,"event");
    }

    private static RadioState.Snap state(L1CellScan c,long now) { RadioState.reset();RadioState.update(c,null,0,now);return RadioState.latest; }
    private static L1CellScan live() {
        L1CellScan c=new L1CellScan();
        feed(c.emUmts,camped(0),1000);feed(c.emUmts,rrcState(173,4),1000);feed(c.emUmts,dch(0),2000);feed(c.emUmts,antenna(0),2000);
        return c;
    }
    private static void merge() {
        L1CellScan c=live();
        RadioState.Sim m=state(c,2500).sims[0];
        check(m.umts()&&!m.lte()&&!m.gsm()&&!m.nr(),"3G: "+m.tech);
        same(m.earfcn+"/"+m.pci+"/"+m.rsrp+"/"+m.rsrq+"/"+m.band+"/"+m.txDbm+"/"+m.rrc,"10700/100/-85/-7/1/17/CELL_DCH","numbers");
        same(m.networkCode,"250 99","PLMN");same(m.cell,"LAC 678 · CID "+(12<<16|345),"cell");check(m.umts.antennas!=null&&m.umts.broadcast!=null,"view");
        same(ExpertUmts.dl(10700),2140.0,"B1");same(ExpertUmts.dl(3000),940.0,"B8");check(Double.isNaN(ExpertUmts.dl(5)),"unknown band");
        check(!state(c,2000+EmUmtsScan.FRESH_MS+2500).sims[0].umts(),"3G is gone");
        check(state(c,2500).sims[1].empty(),"other SIM");
    }

    private static RadioState.Snap snap(String a,String b) { RadioState.Snap s=new RadioState.Snap();s.sims[0].tech=a;s.sims[1].tech=b;return s; }
    /** Orders to measure; the bytes are of another encoder (pycrate), the cells are invented. */
    private static void orders() {
        String setup="208003b8140205d0882d4a210d3006062a02702ecac144300180aa18834120",modify="2080310c80209842c9",remove="208048",gsm="20810a00c00c9c4b10832a131904580b2361a0",sib="019006008654410f20";
        UmtsRrc u=new UmtsRrc();
        same(message(u,UmtsRrc.DL_DCCH,modify),"сот в сообщении: 1","a change of an unknown rule");
        check(!u.state(0).meas.same.whole&&u.state(0).meas.rules.isEmpty(),"the list is known in part");
        same(message(u,UmtsRrc.DL_DCCH,setup),"№1 · 1a R 3.5 дБ · H 1 дБ · 320 мс; 1b R 6 дБ · 640 мс; 1f < −17 дБ · 1280 мс · сот в сообщении: 3","setup");
        UmtsMeas m=u.state(0).meas;
        same(m.same.list.toString(),"{0=11, 1=22, 5=33}","cells");check(m.same.whole,"whole list");
        same(message(u,UmtsRrc.DL_DCCH,modify),"№1 изменено · сот в сообщении: 1","modify");
        m=u.state(0).meas;
        same(m.same.list.toString(),"{0=11, 5=33, 6=44}","one out, one in");same(m.rules.get(1).events.size(),3,"the events stay");
        same(UmtsMeas.kind(m.rules.get(1)),"Своя частота · Ec/N0","kind");
        same(message(u,UmtsRrc.DL_DCCH,gsm),"№3 · 3a 3G < −104 дБм, 2G > −93 дБм · H 2 дБ · 100 мс","2G");
        same(u.state(0).meas.gsm.list.toString(),"{0=600 / 34, 1=611 / 50}","2G cells");
        same(message(u,UmtsRrc.DL_DCCH,remove),"№1 снято","release");same(u.state(0).meas.rules.keySet().toString(),"[3]","left");
        same(u.state(1).meas.rules.size(),0,"other SIM");
        same(message(u,UmtsRrc.DL_DCCH,TO_FACH),"→ CELL_FACH","state");
        check(u.state(0).meas.rules.isEmpty()&&u.state(0).meas.gsm.list.isEmpty(),"no orders without the channel");
        same(message(u,UmtsRrc.SIB11,sib),"соседей 3G: 2","SIB11");same(u.state(0).meas.sib.list.toString(),"{0=50, 2=60}","SIB11 cells");
        same(UmtsRrc.name(UmtsRrc.SIB11,hex(sib)),"SIB11","name");
        UmtsMeas g=new UmtsMeas();
        g.gaps("a\n  tgpsi: 1\n  tgps-Status\n    deactivate: NULL\n  tgmp: fdd-Measurement\n  tgpsi: 2\n  tgps-Status\n    deactivate: NULL\n  tgmp: gsm-CarrierRSSIMeasurement\n");
        same(g.gapsText(),"настроен, выключен","gaps");
        g.gaps("  tgpsi: 2\n  tgps-Status\n    activate\n      tgcfn: 5\n");same(g.gapsText(),"включён: 2G RSSI","gaps at work");
    }

    private static void signal(MipcScan m,int act,long at) {
        ByteBuffer b=ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(16,8).putInt(20,64).position(32);b.put("ttyCMIPC".getBytes());
        b.putInt(48,0x24541984).put(56,(byte)2).putShort(58,(short)MipcScan.SIGNAL_IND).putShort(62,(short)40)
            .putShort(64,(short)0x10e).putShort(66,(short)36).putInt(96,act).putInt(76,(int)at);
        m.record(b.array(),104,at);
    }
    private static void dataMode() throws Exception {
        MipcScan m=new MipcScan();
        same(m.mode(1,0),null,"nothing told");
        signal(m,4,1000);same(m.mode(1,1100),"3G","act 4");same(m.mode(0,1100),null,"the other SIM");
        signal(m,96,2000);signal(m,96,3000);same(m.mode(1,3100),"H+","act 96");
        signal(m,4,4000);same(m.mode(1,14001),null,"too old");
        signal(m,24,15000);same(m.mode(1,15000),"H","act 24");
        signal(m,0x1000,16000);same(m.mode(1,16000),"H","LTE is not a mode of 3G");
        StringWriter w=new StringWriter();m.flush(w,"x");
        String t=w.toString();
        check(t.contains("\"mode\":\"H+\",\"from\":\"3G\"")&&t.contains("\"mode\":\"3G\",\"from\":\"H+\"")&&t.split("umts_data_mode").length==5,t);
    }

    private static void switching() {
        GsmSwitch w=new GsmSwitch();
        String[] net={"LTE","2G","NR","3G"};
        for(int k:new int[]{GsmSwitch.UMTS,GsmSwitch.GSM,GsmSwitch.UMTS,GsmSwitch.LTE,GsmSwitch.UMTS,GsmSwitch.NR}) {
            check(w.update(snap(net[k],"LTE")),"to "+net[k]);
            for(int set=0;set<GsmSwitch.SETS;set++) {
                same(w.offers(set),set==k,net[k]+" offers "+set);
                w.pages(set);same(w.set,k,net[k]+" by hand "+set);
            }
        }
        for(int set=0;set<GsmSwitch.SETS;set++)for(int page=0;page<GsmSwitch.titles(set).length;page++) {
            check(!GsmSwitch.title(set,page).isEmpty(),"title");
            for(int way=-1;way<2;way+=2) { int to=GsmSwitch.step(set,page,way,true);check(to==page||GsmSwitch.open(set,to,true),"closed page"); }
        }
    }

    private static final class Paint implements GraphPainter {
        final StringBuilder all=new StringBuilder();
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
        public void observation(String key,String value,float y) { check(UiScreenTrace.accepts(key,value),key+" = "+value); }
    }
    private static String paint(RadioState.Snap s,int page) { Paint p=new Paint();ExpertUmts.draw(p,s,0,page,320,1,700);return p.all.toString(); }
    private static void has(String text,String... parts) { for(String p:parts)check(text.contains(p),p+" in "+text); }
    private static void pages() {
        same(ExpertUmts.KEYS.length,ExpertUmts.TITLES.length,"names");
        for(int i=0;i<ExpertUmts.TITLES.length;i++) { paint(null,i);paint(snap("3G","LTE"),i);paint(snap("LTE","LTE"),i); }
        L1CellScan c=live();
        for(String h:new String[]{REQUEST}) { byte[] r=trace(UmtsRrc.UL_CCCH,0xb1,hex(h));c.ota.record(r,r.length,1100); }
        byte[] q=trace(UmtsRrc.UL_DCCH,0xb1,hex(REPORT));c.ota.record(q,q.length,1200);
        c.ota.umts.session(0,hex(ACTIVATE));c.ota.umts.session(0,hex(ACCEPT));
        RadioState.Snap s=state(c,2500);s.fromModem=true;
        for(int i=0;i<ExpertUmts.TITLES.length;i++)has(paint(s,i),"10700","-85.0 dBm","-7.0 dB","B01","678","12 / 345","250 / 99");
        has(paint(s,1),"test.lab","10.0.0.1","Active");has(paint(s,2),"OriginatingInteractiveCall","-9.5 dB");
        has(paint(s,5),"CELL_DCH","10700 / 9750","2140 MHz","-78 dBm","17 dBm","-104 dBm","200","-95.0","1a · PSC 100");
        has(paint(s,6),"33 dBm","118.0 dB","-115 dBm","258");has(paint(s,7),"11 dBm","13 dB","-84 / -88 dBm");has(paint(s,8),"UMTS","Measurement Report");
        for(String h:new String[]{"208003b8140205d0882d4a210d3006062a02702ecac144300180aa18834120","20810a00c00c9c4b10832a131904580b2361a0"}) { q=trace(UmtsRrc.DL_DCCH,0xb1,hex(h));c.ota.record(q,q.length,1300); }
        s=state(c,2500);s.fromModem=true;
        has(paint(s,6),"1a · добавить соту","R 3.5 дБ · H 1 дБ · 320 мс","3a · уход в 2G","11, 22, 33","600 / 34, 611 / 50","Neighbours|3");
        // Without the modem: what Android knows, and no dashes in the place of the rest.
        RadioState.Snap a=snap("3G","LTE");a.androidOnly=true;
        a.sims[0].earfcn=10700;a.sims[0].pci=100;a.sims[0].rsrp=-85;
        for(int i:ExpertUmts.ANDROID)has(paint(a,i),"10700","-85.0 dBm");
        check(!paint(a,5).contains("UL Interference"),"an empty line of Android");
    }
}
