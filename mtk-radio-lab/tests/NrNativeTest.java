package dev.hardscan.radio;

import java.io.StringWriter;

/** Native 5G records made up here (the cells are invented) and the answer whether 5G works. */
public final class NrNativeTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static void bits(byte[] b,int off,int n,long v) { for(int i=0;i<n;i++)if((v>>i&1)!=0)b[1+(off+i>>3)]|=1<<(off+i&7); }
    private static byte[] body(int version,int size) { byte[] b=new byte[1+size/8];b[0]=(byte)version;return b; }
    private static void give(NrNative x,int code,byte[] b,long now) { x.record(code,0,b,0,b.length,now); }

    private static byte[] serving(int arfcn,int pci,int rsrp,int sinr,boolean second) {
        byte[] b=body(5,88+256);
        bits(b,0,10,pci);bits(b,18,1,second?1:0);bits(b,24,22,arfcn);bits(b,46,9,78);bits(b,56,5,1);
        int o=88;bits(b,o+32,8,3);bits(b,o+40,1,1);bits(b,o+64,16,rsrp);bits(b,o+80,16,rsrp-2);bits(b,o+96,16,rsrp-9);bits(b,o+128,8,-11);bits(b,o+160,16,-70);bits(b,o+224,8,sinr);bits(b,o+232,8,sinr);bits(b,o+240,8,sinr-5);
        return b;
    }
    private static byte[] rate(int version,int off,int n,int size,long bps) { byte[] b=body(version,size);bits(b,off,n,bps);return b; }

    private static byte[] mib(int pci,int offset,boolean scs30,boolean barred) {
        byte[] b=body(3,56+64);bits(b,19,5,1);bits(b,56,10,pci);bits(b,66,1,1);bits(b,84,1,scs30?1:0);bits(b,88,4,offset);bits(b,101,1,barred?0:1);
        return b;
    }
    private static void records() throws Exception {
        NrNative x=new NrNative();
        check(!x.view(0,0).active&&!x.view(0,0).known,"nothing yet");
        give(x,0x90aa,rate(2,56,40,120,5000000),900);
        give(x,0x9001,serving(640000,77,-90,14,true),1000);
        give(x,0x9080,rate(4,56,40,184,9000000),1100);give(x,0x90aa,rate(2,56,40,120,8000000),1100);give(x,0x90ab,rate(1,24,32,56,1000000),1100);
        byte[] ta=body(3,56);bits(ta,20,2,2);bits(ta,24,32,48);give(x,0x9506,ta,1100);
        // 20 dBm at most with a step of SAR of 2; three blocks of twelve ask for 26.
        for(int k=0;k<2;k++) { byte[] pw=body(9,24+192*12);bits(pw,0,10,77);bits(pw,19,5,12);for(int i=0;i<12;i++) { int o=24+192*i;bits(pw,o+32,8,2);bits(pw,o+96,8,20);bits(pw,o+104,8,i<3?26:15);bits(pw,o+112,8,i<3?20:15); }give(x,0x9011,pw,100+1000*k); }
        NrNative.Cc tx=x.view(0,1100).primary();check(tx.sar==2&&tx.pcmax==20&&tx.need.limited==31&&tx.need.lack==6,"cut by Pcmax "+tx.sar+" "+tx.need.text());
        check(ExpertNr.half(7).equals("3.5 dB")&&ExpertNr.half(4).equals("2 dB"),"MPR in halves of a dB");
        byte[] phr=body(2,32);bits(phr,0,8,-3);give(x,0x9500,phr,1100);
        byte[] other=body(2,32);bits(other,0,8,30);bits(other,24,2,1);give(x,0x9500,other,1100);
        byte[] time=body(1,120);bits(time,24,32,250000);bits(time,56,32,600000);give(x,0x9512,time,1100);
        for(int[] t:new int[][]{{0,0},{4,0},{4,1},{1,2},{2,1}}) { byte[] m=body(2,32);bits(m,1,3,t[0]);bits(m,4,2,t[1]);give(x,0x9583,m,1090); }
        check(x.view(0,1095).beamFailures==1&&x.view(0,1095).ranOut[1]==1&&x.view(0,1095).ranOut[2]==0,"MAC timers of 5G");
        byte[] link=body(2,32);bits(link,14,2,1);bits(link,24,5,7);give(x,0x9502,link,1100);
        byte[] up=body(3,120+1216);bits(up,0,24,1);bits(up,24,32,1);bits(up,120+96,32,90);bits(up,120+288,32,10);give(x,0x90ae,up,1100);give(x,0x90ae,up,1200);
        byte[] cut=body(3,120+1000);bits(cut,24,32,1);bits(cut,120+96,32,90);give(x,0x90ae,cut,1200);
        byte[] down=body(1,56+1280);bits(down,0,8,1);bits(down,56+320,32,300);bits(down,56+192,32,2);give(x,0x90d6,down,1200);
        NrNative.View v=x.view(0,1300);NrNative.Cc c=v.primary();
        check(v.active&&v.nsa&&v.known&&c.arfcn==640000&&c.pci==77&&c.rsrp[0]==-90&&c.rsrp[2]==-99&&c.rsrq==-11&&c.sinr[0]==14&&c.beam==3,"serving cell");
        check(v.dl[0]==9000000&&v.dl[1]==8000000&&v.ul[1]==1000000&&v.dl[2]==-1,"rates by layer");
        check(v.ta==3&&Math.abs(v.metres-234.2)<.2,"timing advance "+v.metres);
        check(v.phr==-3&&v.txTime==25&&v.rxTime==60&&v.t310==1&&v.outSync==7,"power headroom, time, link");
        check(v.rlcUl[0]==180&&v.rlcUl[1]==20&&v.rlcUl[2]==2&&v.pdcpDl[0]==300&&v.pdcpDl[1]==2,"counters, a short record is left out");
        check(!x.view(1,1300).known,"the other SIM");
        // A version of the record that was never seen says nothing.
        byte[] strange=serving(650000,5,-60,30,true);strange[0]=9;give(x,0x9001,strange,1400);check(x.view(0,1400).primary().pci==77,"unknown version");
        byte[] off=body(5,16);bits(off,8,8,39);give(x,0x9602,off,1500);
        v=x.view(0,1500);check(!v.active&&v.known&&v.ta==RadioState.NONE&&v.dl[1]==-1,"released at once");
        give(x,0x9001,serving(640000,77,-90,14,true),2000);check(x.view(0,2000).active&&!x.view(0,2000+NrNative.FRESH+1).active,"old records are no cell");
        check(x.view(0,2000).mib==null,"no broadcast yet");
        give(x,0x900a,mib(77,15,false,false),2000);NrNative.Mib m=x.view(0,2000).mib;
        check(Boolean.FALSE.equals(m.sib1())&&!m.barred&&!m.scs30,"only a leg");
        give(x,0x900a,mib(77,2,false,true),2000);m=x.view(0,2000).mib;check(Boolean.TRUE.equals(m.sib1())&&m.barred,"SIB1 is there");
        give(x,0x900a,mib(77,15,true,false),2000);check(x.view(0,2000).mib.sib1()==null,"15 or 31 is not decided with 30 kHz");
        give(x,0x900a,mib(78,3,false,false),2000);check(x.view(0,2000).mib==null,"another cell");
        StringWriter w=new StringWriter();x.flush(w,"mtk.live");String s=w.toString();
        check(s.contains("\"scsCommon\":15,\"ssbOffset\":15,\"sib1\":false"),"broadcast in the log");
        check(s.contains("\"source\":\"mtk.live.nr_cell\"")&&s.contains("nr_state")&&!s.toLowerCase().contains("rnti"),"log "+s);
    }

    /** With 5G the speed of the SIM is that of both ways. */
    private static void split() {
        L1CellScan cells=new L1CellScan();
        RadioState.Sim m=new RadioState.Sim();m.dlMbps=30;m.ulMbps=5;
        RadioState.split(cells,m,leg(false,true,0,0),0,1000);check(m.lteMbps[0]==30&&m.lteMbps[1]==5,"LTE only");
        RadioState.split(cells,m,leg(true,true,18,9),0,1000);check(m.lteMbps[0]==12&&m.lteMbps[1]==0,"less 5G, never below zero "+m.lteMbps[0]);
        cells.icdNative.radio(0).net[0]=11000000;cells.icdNative.radio(0).netAt[0]=1000;
        RadioState.split(cells,m,leg(true,true,18,9),0,1500);check(m.lteMbps[0]==11,"its own count goes first");
        RadioState.split(cells,m,leg(true,true,18,9),0,9000);check(m.lteMbps[0]==12,"an old count is not used");
    }

    private static void details() throws Exception {
        NrNative x=new NrNative();RadioEvents e=new RadioEvents();x.events(e);
        byte[] b=body(4,56);bits(b,0,8,11);bits(b,8,8,3);bits(b,24,32,1000);give(x,0x9606,b,900);
        b=body(4,56);bits(b,0,8,11);bits(b,8,8,1);bits(b,24,32,940);give(x,0x9606,b,960);
        b=body(1,88);bits(b,0,8,1);bits(b,8,8,10);bits(b,16,8,1);bits(b,24,32,2000);give(x,0x9616,b,960);
        b=body(4,344);bits(b,1,12,50);give(x,0x9085,b,970);
        give(x,0x9001,serving(640000,77,-90,14,true),1000);
        b=body(3,232);bits(b,37,13,5);bits(b,50,6,4);bits(b,69,13,6);bits(b,82,6,0);bits(b,88,6,3);bits(b,138,4,13);bits(b,142,4,12);bits(b,152,10,77);give(x,0x9028,b,1000);
        for(int i=0;i<3;i++) {
            b=body(4,344);bits(b,1,12,10);bits(b,216,32,9);bits(b,152,32,1000);bits(b,184,32,250);bits(b,312,32,i==1?4096:0);give(x,0x9085,b,1000+500*i);
        }
        check(x.view(0,2000).detail.grants==20&&x.view(0,2000).detail.again==2&&x.view(0,2000).detail.given==2000&&x.view(0,2000).detail.used==500&&x.view(0,2000).detail.buffer==4096,"one full second of the uplink");
        for(int i=1;i<3;i++) { b=body(2,24);bits(b,16,8,i);give(x,0x9590,b,2100); }
        give(x,0x9085,body(4,344),3000);
        b=body(4,56+1088);bits(b,0,8,1);bits(b,56+224,32,99);bits(b,56+320,32,1);bits(b,56+928,32,7);bits(b,56+960,32,60);give(x,0x90d7,b,3000);
        b=body(1,24+96*2);bits(b,0,8,2);bits(b,24+9,2,1);bits(b,24+64,16,30);bits(b,120+9,2,0);bits(b,120+64,16,10);give(x,0x90d9,b,3000);
        // A stale buffer of the modem: too many entries, a bearer nobody named, an unfilled tail.
        b=body(1,24+96*21);bits(b,0,8,21);bits(b,24+64,16,500);give(x,0x90d9,b,3000);
        b=body(1,24+96*3);bits(b,0,8,3);bits(b,24+1,8,7);bits(b,24+64,16,500);bits(b,120+80,16,9);bits(b,120+64,16,500);bits(b,216+64,16,500);give(x,0x90d9,b,3000);
        b=body(5,248);bits(b,56,8,1);bits(b,88,8,1);bits(b,104,16,8);bits(b,152,16,10);bits(b,200,16,80);give(x,0x9588,b,3000);
        b=body(5,408);bits(b,24,2,1);
        for(int i=0;i<2;i++) { int o=88+64*i;bits(b,o,8,i==0?14:-128);bits(b,o+16,1,1);bits(b,o+25,7,2-i);bits(b,o+32,16,-95+i); }
        give(x,0x9013,b,3000);
        b=body(6,408);bits(b,184,16,45);give(x,0x9025,b,3000);
        b=body(4,24+192*2);bits(b,0,10,77);bits(b,10,5,2);
        for(int i=0;i<2;i++) { int o=24+192*i;bits(b,o+64,16,5+i);bits(b,o+144,16,-100+10*i);bits(b,o+160,8,3+i); }
        give(x,0x9022,b,3000);
        b=body(3,56+160);bits(b,0,10,77);bits(b,10,5,1);
        for(int i=0;i<4;i++) { bits(b,56+16*i,16,10+i);bits(b,136+16*i,16,i==3?-32768:-90-i); }
        give(x,0x9033,b,3000);
        b=body(6,104);for(int i=0;i<4;i++)bits(b,40+16*i,16,i==2?-32768:-70-i);
        give(x,0x9021,b,3000);
        NrDetail d=x.view(0,3100).detail;
        check(d.paths[0][1]==-91&&d.paths[1][1]==11&&d.paths[0][3]==RadioState.NONE&&d.paths[1][3]==RadioState.NONE&&d.paths[2][3]==-73&&d.paths[2][2]==RadioState.NONE,"receive paths");
        check(d.k0==0&&d.k1==3&&d.k2==4&&d.symUl==13&&d.symDl==12,"slots");
        check(d.requests==2&&d.requestsAgain==1,"requests "+d.requests);
        check(d.waitMean==7&&d.waitMost==60&&d.sent==99&&d.thrown==1,"waiting");
        check(d.legs[1]==30&&d.legs[0]==10&&d.legs[2]==0,"way of the packets");
        check(d.drx&&d.cycle==80&&d.on().equals("8 ms")&&d.inactivity==10&&d.shortCycle<0,"sleep");
        check(d.antennas.length==2&&d.antennas[0].index==1&&d.antennas[0].power==NrNative.NONE&&d.antennas[1].power==14&&d.antennas[1].rsrp==-95,"antennas");
        check(d.sender().index==2&&d.senderLoss()==1,"sends from the weaker antenna");
        NrDetail off=new NrDetail();NrDetail.Ant mute=new NrDetail.Ant();mute.rsrp=-80;mute.power=-50;off.antennas=new NrDetail.Ant[]{mute};check(off.sender()==null&&off.senderLoss()==RadioState.NONE,"transmitter off");
        b=body(10,232);bits(b,17,7,0);give(x,0x9007,b,3050);b=body(10,200);bits(b,17,7,12);bits(b,184,16,40);give(x,0x9003,b,3050);
        NrNative.Cc blocks=x.view(0,3100).primary();check(blocks!=null&&blocks.dl[0]==RadioState.NONE&&blocks.ul[0]==12,"no blocks, no errors to count");
        check(d.temperature==45&&d.addMs==60&&d.n310==10&&d.t310==2000&&d.n311==1,"timers");
        check(d.beams(77).size()==2&&d.beams(77).get(0).index==4&&d.beams(5).isEmpty(),"beams, the strongest first");
        check(x.view(0,3000).detail.json().contains("\"ulPacketsLteNrBoth\":[10,30,0]"),"log");
        b=body(4,56);bits(b,0,8,4);bits(b,8,8,2);give(x,0x9606,b,3200);check("T311".equals(x.view(0,3200).detail.expired),"a timer ran out");
        b=body(5,16);bits(b,8,8,39);give(x,0x9602,b,3300);d=x.view(0,3300).detail;
        check(d.k2==NrNative.NONE&&d.antennas.length==0&&!d.drxKnown&&d.legs[1]==30&&d.addMs==60,"released: only the sums stay");
    }

    /** Settings of the bearers, delivery and the transmitter; all the numbers are made up. */
    private static void settings() throws Exception {
        NrNative x=new NrNative();x.events(new RadioEvents());
        byte[] b=body(2,920);bits(b,0,8,1);bits(b,248,8,1);bits(b,256,8,1);bits(b,288,8,20);bits(b,296,8,32);bits(b,536,8,1);bits(b,600,16,10);bits(b,616,16,320);
        bits(b,632,8,1);bits(b,640,8,1);bits(b,680,16,65535);bits(b,792,8,1);bits(b,808,8,6);bits(b,824,16,200);bits(b,840,16,20);give(x,0x9587,b,900);
        b=body(1,24+672);bits(b,0,8,1);bits(b,24,8,1);bits(b,40,8,1);bits(b,64,8,12);bits(b,72,8,18);bits(b,80,8,35);bits(b,88,16,15);bits(b,104,16,45);bits(b,120,32,32);bits(b,184,8,8);bits(b,216,8,1);bits(b,224,8,7);give(x,0x95aa,b,900);
        b=body(3,56+384);bits(b,24,32,1);bits(b,56,8,1);bits(b,64,16,120);bits(b,56+27,2,2);bits(b,56+29,1,1);bits(b,88,32,102400);bits(b,56+72,8,18);bits(b,56+80,8,2);bits(b,56+272,16,300);give(x,0x95d4,b,900);
        b=body(3,24+192*2);bits(b,0,8,1);bits(b,8,8,2);
        for(int i=0;i<2;i++) { int o=24+192*i;bits(b,o,8,i+1);bits(b,o+8,8,2);bits(b,o+16,8,i==0?3:2);bits(b,o+24,8,1);bits(b,o+32,8,3);bits(b,o+48,16,320);bits(b,o+64,32,640000);bits(b,o+104,8,1);bits(b,o+96,8,1);bits(b,o+112,16,50);bits(b,o+160,8,-5); }
        give(x,0x961a,b,900);
        give(x,0x9001,serving(640000,77,-90,14,true),1000);
        b=body(6,408);bits(b,3,2,1);bits(b,5,2,3);bits(b,56,16,-48);bits(b,392,1,1);bits(b,400,4,1);give(x,0x9025,b,1000);
        bits(b,400,4,2);bits(b,56,16,320);give(x,0x9025,b,1010);
        b=body(2,24+64);bits(b,5,5,2);bits(b,24,32,999);bits(b,56,32,-6400);give(x,0x9030,b,1000);
        b=body(2,120);bits(b,8,16,77);bits(b,56,8,70);bits(b,64,8,65);bits(b,72,8,71);give(x,0x9101,b,1000);
        b=body(2,56+1792);bits(b,0,24,1);bits(b,88,32,400);bits(b,56+352,32,4);bits(b,56+576,32,3);bits(b,56+608,32,2);give(x,0x90ac,b,1000);
        for(int i=1;i<4;i++) { b=body(1,216);bits(b,0,4,i);give(x,0x95d6,b,1000); }
        NrDetail d=x.view(0,1100).detail;
        check(java.util.Arrays.equals(d.mac,new int[]{20,32,10,320,200,20,6,65535}),"MAC "+java.util.Arrays.toString(d.mac));
        check(java.util.Arrays.equals(d.rlc,new int[]{0,12,18,35,15,45,32,8,7}),"RLC "+java.util.Arrays.toString(d.rlc));
        check(java.util.Arrays.equals(d.pdcp,new int[]{120,2,1,102400,18,2,0,300}),"PDCP "+java.util.Arrays.toString(d.pdcp));
        check(d.rules.length==2&&d.rules[0].text().equals("-2.5 дБ · гист. 1.5 · 320 мс")&&d.rules[1].text().startsWith("-106 dBm")&&d.rules[0].rat==4,"events "+d.rules[0].text());
        check(d.loop==-48&&d.gain==1&&d.supply==3&&d.wave==1,"the data channel, not the control one");
        check(d.clock==-6400,"clock");check(d.filtered[0]==-86&&d.filtered[1]==-10.5&&d.filtered[2]==12.5,"layer 3");
        check(d.rlcDl[0]==400&&d.rlcDl[1]==4&&d.rlcDl[2]==5&&d.order[0]==1&&d.order[1]==1,"delivery");
        check(x.view(0,1100).detail.path==RadioState.NONE,"no way of the data yet");
        b=body(2,24);bits(b,0,8,2);bits(b,8,8,1);give(x,0x95d8,b,1100);check(x.view(0,1100).detail.path==(1|2<<4),"up on both, down on 5G");
        b=body(2,24);bits(b,8,8,1);give(x,0x9618,b,1200);b=body(5,16);bits(b,8,8,39);give(x,0x9602,b,1200);d=x.view(0,1200).detail;
        check(d.released.equals("смена соты LTE")&&d.mac==null&&d.rlc==null&&d.pdcp==null&&d.rules==null&&d.loop==NrNative.NONE&&d.rlcDl[0]==400,"released");
        // Another version or a cut record says nothing.
        give(x,0x9587,body(3,920),1300);b=body(3,56);bits(b,24,32,3);give(x,0x95d4,b,1300);check(x.view(0,1300).detail.mac==null&&x.view(0,1300).detail.pdcp==null,"unknown");
    }

    private static NrNative.View leg(boolean active,boolean nsa,double dl,double ul) {
        NrNative.View v=new NrNative.View();v.active=active;v.nsa=nsa;v.known=true;
        if(active) { v.dl[0]=99000000;v.dl[1]=(long)(dl*1e6);v.ul[1]=(long)(ul*1e6); }
        return v;
    }
    private static RadioState.Sim lte(double dl) { RadioState.Sim m=new RadioState.Sim();m.tech="LTE";m.earfcn=1300;m.pci=5;m.dlMbps=m.lteMbps[0]=dl;m.ulMbps=m.lteMbps[1]=0;return m; }
    private long now;
    private final RadioEvents events=new RadioEvents();
    private final NrCheck truth=new NrCheck(events);
    private NrCheck.View run(int seconds,double lte,NrNative.View v,boolean icon) { NrCheck.View o=null;for(int i=0;i<seconds;i++)o=truth.second(0,lte(lte),v,null,icon,now+=1000);return o; }
    private void answers() throws Exception {
        check(run(12,0,leg(false,true,0,0),false).code==NrCheck.NO,"no 5G");
        check(truth.second(0,null,leg(false,true,0,0),null,true,now).code==NrCheck.UNKNOWN,"no SIM");
        check(run(12,0,leg(false,true,0,0),true).code==NrCheck.ICON_IDLE,"icon, no load");
        NrCheck.View o=run(12,30,leg(false,true,0,0),true);check(o.code==NrCheck.ICON&&o.shareDl==0,"icon only");
        o=run(12,0,leg(true,true,0,0),true);check(o.code==NrCheck.IDLE&&Double.isNaN(o.shareDl),"padding of the MAC is no load");
        check(run(12,30,leg(true,true,.3,0),true).code==NrCheck.VIA_LTE,"by LTE");
        o=run(12,30,leg(true,true,10,1),true);check(o.code==NrCheck.PART&&Math.abs(o.shareDl-.25)<1e-9&&o.shareUl==1,"a part "+o.shareDl);
        o=run(12,10,leg(true,true,90,1),true);check(o.code==NrCheck.MOST&&o.works()&&o.shareAll>.5&&o.with==48&&o.all==84,"most "+o.with+"/"+o.all);
        // The leg leaves for a second at a handover of the anchor.
        check(run(2,10,leg(false,true,0,0),true).code==NrCheck.MOST,"short gap");
        check(run(12,0,leg(true,false,5,0),true).code==NrCheck.SA,"SA");
        StringWriter w=new StringWriter();truth.flush(w,"nsg");
        check(w.toString().split("\n").length==7&&w.toString().contains("\"source\":\"nsg.nr_check\""),"one row for a change "+w);
        truth.promise(0,1300,5,"upperLayerIndication-r15: true");check(run(1,0,leg(true,true,0,0),false).promised==1,"SIB2");
        truth.promise(0,1300,6,"upperLayerIndication-r15: true");check(run(1,0,leg(true,true,0,0),false).promised==-1,"of another cell");
        reasons();
        RadioState.Sim phone=new RadioState.Sim();phone.tech="LTE";phone.icon="5G NSA";phone.networkCode="001 01";
        check(NrCheck.phone(phone).code==NrCheck.UNKNOWN,"Android alone does not tell the way of the data");
        phone.tech="NR";check(NrCheck.phone(phone).code==NrCheck.SA,"but SA it does");
    }
    /** Why there is no 5G, and how long it was there. */
    private void reasons() {
        NrCheck c=new NrCheck(events);RadioState.Sim m=lte(0);NrNative.View no=leg(false,true,0,0);m.icdRadio=new IcdNative.Radio();
        check(c.second(0,m,no,null,true,1000).why==null,"no list of events, no judgement");
        IcdNative.Event a=new IcdNative.Event(),b=new IcdNative.Event();a.type=3;a.rat=3;b.type=7;b.rat=4;b.channel=429000;b.first="-140 дБм";
        m.icdRadio.events=new IcdNative.Event[]{a};NrCheck.View o=c.second(0,m,no,null,true,2000);
        check(o.why.equals("сеть не просит искать 5G")&&o.threshold==null&&NrCheck.detail(o).endsWith(o.why),"icon only "+o.why);
        m.icdRadio.events=new IcdNative.Event[]{a,b};o=c.second(0,m,no,null,true,3000);check(o.why.endsWith("не слышно")&&o.threshold.equals("-140 дБм"),"asked");
        m.icdRadio.near5g=new int[][]{{429000,77,-440,-68,NrNative.NONE}};m.icdRadio.near5gAt=3500;
        check(c.second(0,m,no,null,true,4000).why==null,"the addition takes a moment");
        m.icdRadio.near5gAt=6300;check(c.second(0,m,no,null,true,6400).why==null&&c.second(0,m,no,null,true,7000).cause==NrCheck.NOT_GIVEN,"heard for three seconds, not added");
        m.icdRadio.near5g[0][2]=-600;check(c.second(0,m,no,null,true,8000).cause==NrCheck.BELOW,"-150 against -140");
        check(c.second(0,m,no,null,true,17000).why.endsWith("не слышно"),"heard");
        c.idle(0,true);o=c.second(0,m,no,null,true,18000);check(o.cause==NrCheck.REST&&o.why.startsWith("нет передачи")&&o.threshold==null,"idle");
        c.idle(0,false);check(c.second(0,m,no,null,true,20000).why==null&&c.second(0,m,no,null,true,21000).cause==NrCheck.NOT_HEARD,"the list of the last connection is not believed");
        m.icdRadio.near5gAt=22000;check(c.second(0,m,leg(true,true,0,0),null,true,22000).why==null,"with a leg there is nothing to explain");
        check(c.second(0,m,no,null,true,25000).cause==NrCheck.NOT_HEARD,"heard before the leg, not after");
        NrNative.View v=new NrNative.View();v.leave(500);check(v.legs==0&&v.legLast==-1,"joined before the recording");
        v.join(10000);v.leave(12000);v.join(13000);v.leave(16000);check(v.legs==1&&v.legLast==6000,"a handover of the anchor");
        v.join(30000);v.leave(33000);check(v.legs==2&&v.legLast==3000&&v.legBest==6000&&NrNative.time(125000).equals("2 мин 5 с"),"two");
    }
    private static void drive() {
        double[] t=new double[NrCheck.CODES];t[NrCheck.NO]=100;check(NrCheck.conclusion(t)==null,"no 5G in the drive");
        t[NrCheck.MOST]=60;t[NrCheck.VIA_LTE]=20;t[NrCheck.ICON]=20;
        String s=NrCheck.conclusion(t);check(s.contains("была 40 %")&&s.contains("данные 60 %")&&s.contains("LTE — 10 %")&&NrCheck.weight(t)==1,s);
        t=new double[NrCheck.CODES];t[NrCheck.IDLE]=50;check(NrCheck.conclusion(t).contains("нужна закачка")&&NrCheck.weight(t)==1,"no load, no judgement");
        DriveLog.Point p=new DriveLog.Point();p.tech="LTE";p.five=NrCheck.MOST;
        DriveLog.Point q=DriveLog.parse(DriveLog.line(p));check(q.five==NrCheck.MOST&&DriveLog.name(q,DriveLog.FIVE).equals("5G: основные данные"),"in the track");
    }
    public static void main(String[] args) throws Exception {
        records();details();settings();split();new NrNativeTest().answers();drive();
        System.out.println("NrNativeTest OK");
    }
}
