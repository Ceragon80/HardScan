package dev.hardscan.radio;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Native ICD records 0x11 / 0x20 made up here; the cells are invented. */
public final class IcdNativeTest {
    private static final long MS=1_700_000_000_000L;

    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static void bits(byte[] b,int from,int off,int n,int v) {
        for(int i=0;i<n;i++)if((v>>i&1)!=0)b[from+(off+i>>3)]|=1<<(off+i&7);
    }
    private static byte[] record(int code,int sim,long ms,byte[] body) {
        boolean event=code>=0x7500&&code<0x7800||code>>8==0x22;
        int head=event?16:20,n=head+body.length,w0=(n<<8)|(event?0x20:0x11),w1=code<<16|0x2a00|sim<<4|8;
        ByteBuffer b=ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).putInt(w0).putInt(w1);
        if(!event)b.putInt(w0+w1);
        b.putInt((int)ms).putShort((short)(ms>>32)).putShort((short)0).put(body);
        return b.array();
    }
    private static byte[] head(int version,int pci,int cc,int count,int size) {
        byte[] b=new byte[4+size];b[0]=(byte)version;bits(b,1,0,9,pci);bits(b,1,9,3,cc);bits(b,1,19,5,count);return b;
    }
    private static byte[] pusch(int pci,int cc,int mod,int retx,int power) {
        byte[] b=head(2,pci,cc,2,40);
        for(int r=4;r<44;r+=20) { bits(b,r,14,2,mod);b[r+4]=97;bits(b,r,74,7,6);bits(b,r,96,5,r==4?0:retx);bits(b,r,101,1,1);b[r+16]=(byte)power; }
        return b;
    }
    /** One grant with two streams, then one with a single stream: the records differ in length. */
    private static byte[] pdsch(int pci,int id,int tm) {
        byte[] b=new byte[8+8+24+8+12];b[0]=4;bits(b,1,3,9,pci);bits(b,1,17,4,tm);bits(b,1,24,5,2);
        int r=8;
        for(int g=0;g<2;g++) {
            int streams=2-g;
            bits(b,r,21,7,20);bits(b,r,35,16,id);bits(b,r,51,3,streams);bits(b,r,62,2,streams);r+=8;
            for(int k=0;k<streams;k++,r+=12) { bits(b,r,0,1,g==0&&k==1?0:1);bits(b,r,20,5,10+k);bits(b,r,49,1,k);bits(b,r,68,2,2-k); }
        }
        return b;
    }
    private static IcdNative reader(List<String> known) { return new IcdNative((code,slot,r,body,n,now)->known.add(Integer.toHexString(code)+"/"+slot+"/"+(r[body]&255)+"/"+n)); }
    private static void feed(IcdNative x,byte[] b,long now) { for(byte c:b)x.accept(c&255,now); }

    private static void framing() {
        List<String> known=new ArrayList<>();
        IcdNative x=reader(known);
        byte[] good=record(0x7588,2,MS,new byte[]{1,7,0,0,0,0,0,0});
        // Noise with the first bytes of a header, directly before a record.
        feed(x,new byte[]{0x11,0x20,0x20,0x18,0,0,0x20,0x11},1000);feed(x,good,1000);
        feed(x,new byte[]{1,2,3},1000);feed(x,good,1000);
        check(known.size()==2&&known.get(0).equals("7588/1/1/8"),"records after noise "+known);
        byte[] torn=record(0x7006,1,MS,new byte[36]);torn[9]^=1;
        feed(x,torn,1000);
        check(known.size()==2,"a wrong sum is no record");
        byte[] old=record(0x7588,1,1000,new byte[8]);
        feed(x,old,1000);
        check(known.size()==2,"an impossible clock is no record");
        byte[] third=record(0x7588,3,MS,new byte[8]);
        feed(x,third,1000);feed(x,record(0x7588,0,MS,new byte[8]),1000);
        check(known.size()==2,"only the two SIMs are read");
        feed(x,record(0x7006,1,MS,new byte[36]),1000);
        check(known.size()==3&&known.get(2).startsWith("7006/0/"),"SIM1 record "+known);
    }

    private static void uplink() throws IOException {
        IcdNative x=reader(new ArrayList<>());
        feed(x,record(0x7014,1,MS,pusch(301,0,2,0,-7)),1000);
        check(x.view(0)[0].pusch==-7&&x.view(0)[0].ulRb==IcdNative.NONE,"power at once, shares after a second");
        feed(x,record(0x7014,1,MS+1100,pusch(301,0,1,3,9)),2100);
        IcdNative.Cc c=x.view(0)[0];
        check(c.pusch==9&&c.pathLoss==97&&c.ulRb==6&&c.ulBlocks==4&&c.ulRetx==1&&c.hop==0&&c.layers==1,"second of PUSCH");
        check(c.ulShare[2]==2&&c.ulShare[1]==1,"a repeated block does not count in the shares");
        check(x.view(1)[0]==null,"the other SIM stays empty");
        byte[] pucch=head(1,301,0,2,12+8+12);pucch[4+8]=-12;pucch[4+9]=2;pucch[4+20+8]=-3;
        feed(x,record(0x7012,1,MS,pucch),2200);
        check(x.view(0)[0].pucch==-3,"PUCCH after a record of variable length");
        byte[] power=head(4,301,0,1,20);power[4+16]=21;
        feed(x,record(0x7015,1,MS,power),2200);
        check(x.view(0)[0].pcmax==21,"Pcmax");
        // Five blocks of ten ask for 24, 26 and 25 dBm: the limit is 21.
        power=head(4,301,0,10,200);for(int i=0;i<10;i++) { power[4+20*i+2]=0x40;power[4+20*i+10]=(byte)(i<5?-2:-4);power[4+20*i+11]=-1;power[4+20*i+16]=21;power[4+20*i+14]=(byte)(i<5?10:i<7?24:i<9?26:25); }
        feed(x,record(0x7015,1,MS,power),3300);PowerNeed need=x.view(0)[0].need;
        check(need.limited==40&&need.loop==-3&&PowerNeed.loopText(-3).equals("−3 дБ")&&need.lack==3&&need.asked==25&&need.text().equals("40 % · −3 dB")&&need.fresh(8300)&&!need.fresh(8301),"lack of power "+need.text());
        byte[] dci=new byte[4+28];dci[0]=1;bits(dci,1,0,5,1);bits(dci,4,32,1,1);bits(dci,4,33,5,17);
        feed(x,record(0x700a,1,MS,dci),2200);
        check(x.view(0)[0].ulMcs==17,"UL MCS");
        StringWriter w=new StringWriter();x.flush(w,"t");
        check(w.toString().contains("\"source\":\"t.lte_icd_pusch\",\"sim\":1")&&!w.toString().contains("rnti"),"journal line");
        byte[] cut=pusch(301,0,2,0,1);bits(cut,1,19,5,31);
        feed(x,record(0x7014,1,MS+1200,cut),2300);
        check(x.view(0)[0].pusch==9,"a count beyond the record is refused");
        feed(x,record(0x7014,1,MS+2500,pusch(302,0,2,0,5)),3500);
        check(x.view(0)[0].pucch==IcdNative.NONE,"another cell starts anew");
    }

    private static void downlink() {
        IcdNative x=reader(new ArrayList<>());
        feed(x,record(0x700d,2,MS,pdsch(120,4660,4)),1000);
        IcdNative.Cc c=x.view(1)[0];
        check(c.dlRb==20&&c.dlLayers==2&&c.tm==4&&c.mcs[0]==10&&c.mcs[1]==11&&c.mod[1]==1,"first grant");
        feed(x,record(0x700d,2,MS+1500,pdsch(77,4660,9)),2500);
        c=x.view(1)[0];
        check(c.pci==120&&c.tm==4,"same connection: a stray PCI does not replace the cell");
        check(c.mcs[1]==11||c.mcs[1]==IcdNative.NONE,"codeword 1 only with two streams");
        feed(x,record(0x700d,2,MS+3000,pdsch(77,291,9)),4000);
        check(x.view(1)[0].pci==77,"a new connection on another cell");
        byte[] csf=new byte[4+32];csf[0]=1;bits(csf,1,0,5,1);bits(csf,4,14,3,4);bits(csf,4,17,2,1);bits(csf,4,19,4,12);bits(csf,4,23,4,9);
        feed(x,record(0x7016,2,MS,csf),4000);
        c=x.view(1)[0];
        check(c.ri==2&&c.cqi0==12&&c.cqi1==9,"CQI and RI");
        check(c.sub==null,"no subbands told");
        bits(csf,4,32,4,8);bits(csf,4,36,4,5);int[] level={0,1,2,3,0};for(int i=0;i<5;i++)bits(csf,4,64+4*i,4,level[i]);
        feed(x,record(0x7016,2,MS,csf),4100);
        check(java.util.Arrays.equals(c.sub,new int[]{0,1,2,-1,0})&&c.subWide==12&&c.subSize==8&&c.subAt==4100,"CQI by subbands, 36.213 table 7.2.1-2");
        bits(csf,4,64,4,7);feed(x,record(0x7016,2,MS,csf),4200);
        check(c.subAt==4100&&c.cqiAt==4200,"an offset level above 3 is not one");
        byte[] sss=new byte[20];sss[0]=2;bits(sss,1,14,9,77);bits(sss,1,56,18,1300);bits(sss,1,74,1,1);
        feed(x,record(0x7005,2,MS,sss),4000);
        check(x.prefix(1,1300,77)==1&&x.prefix(1,1300,78)==IcdNative.NONE&&x.prefix(0,1300,77)==IcdNative.NONE,"cyclic prefix of its own cell only");
    }

    private static void bearers() {
        IcdNative x=reader(new ArrayList<>());
        ByteBuffer rlc=ByteBuffer.allocate(8+440).order(ByteOrder.LITTLE_ENDIAN);
        rlc.put(0,(byte)2).put(1,(byte)2);
        for(int i=0;i<2;i++)rlc.putInt(8+220*i+16,100+i).putInt(8+220*i+48,3).putInt(8+220*i+76,1);
        ByteBuffer pdcp=ByteBuffer.allocate(8+136).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)1).putInt(4,1).putInt(8+40,90).putInt(8+20,2);
        feed(x,record(0x7088,1,MS,rlc.array()),1000);feed(x,record(0x708d,1,MS,pdcp.array()),1010);
        ByteBuffer up=ByteBuffer.allocate(8+224).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)4).putInt(4,2);
        up.putInt(8+28,30).putInt(8+96,10).putInt(8+100,40).putInt(120+28,10).putInt(120+40,2).putInt(120+96,50).putInt(120+100,90);
        feed(x,record(0x708e,1,MS,up.array()),1020);
        IcdNative.Bearer b=x.bearers(0);
        check(b.ulPdu==40&&b.ulDropped==2&&b.ulWait==20&&b.ulWaitMax==90,"PDCP uplink and its buffer");
        byte[] t={1,0,45,1,0x14,5,0,0,4,4,0,0,5,2,6,0,60,0,0,0};
        feed(x,record(0x7621,1,MS,t),1030);
        check(Arrays.equals(x.timers(0,1300,301),new int[]{600,600,1000,10,5000,1}),"timers are RRC indices from 0");
        check(x.timers(0,1300,302)==null&&x.timers(1,1300,301)==null,"timers of another cell or SIM");
        check(b.pdu==201&&b.retx==6&&b.nack==2&&b.pdcp==90&&b.pdcpLost==2,"RLC and PDCP of a second");
    }

    private static void network() throws IOException {
        IcdNative x=reader(new ArrayList<>());
        byte[] srs=head(1,301,0,2,32);srs[4+12]=27;srs[20+12]=9;bits(srs,20,14,1,1);
        feed(x,record(0x7009,1,MS,srs),1000);
        check(x.view(0)[0].srs==27,"SRS only where it is enabled");
        byte[] text="LTE UL64QAM enabled".getBytes("US-ASCII"),f=new byte[24];f[0]=1;f[1]=22;f[2]=20;System.arraycopy(text,0,f,4,text.length);
        feed(x,record(0x7625,1,MS,f),2000);
        check("LTE UL64QAM enabled".equals(x.features(0,1300,301,2500).get(22))&&x.features(0,1300,301,90000).size()==1,"feature stays while the cell does");
        check(x.features(0,1300,302,91000).isEmpty()&&x.features(1,1300,301,2000).isEmpty(),"another cell or SIM has none");
        byte[] m=new byte[28];m[0]=1;m[1]=6;m[2]=1;m[8]=10;m[12]=7;
        feed(x,record(0x7626,2,MS,m),2000);
        check(x.mobility(1).get(6)[0]==10&&x.mobility(1).get(6)[1]==7&&x.mobility(0).isEmpty(),"mobility counters");
        byte[] heat=new byte[48];heat[0]=5;
        feed(x,record(0x7019,1,MS,heat),2000);
        check(x.radio(0).temperature==IcdNative.NONE,"no temperature in the record");
        heat[1+33]=44;feed(x,record(0x7019,1,MS,heat),2000);
        check(x.radio(0).temperature==44,"temperature");
        for(int k=0;k<=8;k++) { byte[] d=new byte[8];d[0]=1;bits(d,1,24,1,1);bits(d,1,25,1,k&1);feed(x,record(0x7592,1,MS+(k/2)*500L+(k&1)*400L,d),3000); }
        check(x.radio(0).awake==20,"awake share "+x.radio(0).awake);
    }

    private static byte[] packet(int way,int status,int kind,int length,int ssrc) {
        return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)1).put(1,(byte)way).put(2,(byte)1).put(6,(byte)status).put(7,(byte)kind)
            .putShort(8,(short)length).put(10,(byte)0x80).put(11,(byte)104).putInt(20,ssrc).array();
    }
    private static void voice() throws IOException {
        IcdNative x=reader(new ArrayList<>());IcdVoice.Call c=x.voice.call(1);
        byte[] call=new byte[236];call[0]=2;call[1]=1;call[2]=1;
        feed(x,record(0x2200,2,MS,call),1000);
        check("VoLTE".equals(c.technology)&&"Voice".equals(c.type)&&x.voice.call(0).technology==null,"call of its SIM");
        feed(x,record(0x2220,2,MS,new byte[]{1,1,8,0}),1000);
        feed(x,record(0x2220,2,MS,new byte[]{1,1,9,0}),1000);
        check("AMR-WB/23.85".equals(c.codec),"silence is no codec change");
        check(x.voice.codec(1,0,1000)==null,"no packets, no codec at work");
        for(int i=0;i<=50;i++)feed(x,record(0x2224,2,MS+20L*i,packet(2,i==3?1:i==4?2:0,1,61,0x1234abcd)),1000+20*i);
        check(c.packets==51&&c.late==1&&c.dropped==1&&c.payload==61&&Math.abs(c.kbps[0]-51*73*8/1000.0)<1e-9&&"1234abcd".equals(c.ssrc[0])&&c.rateAt[1]==0,"downlink packets of a second");
        check("AMR-WB/23.85".equals(x.voice.codec(1,0,2100))&&x.voice.codec(1,1,2100)==null&&x.voice.codec(1,0,20000)==null,"codec of the direction");
        byte[] bad=packet(1,0,1,61,5);bad[10]=0x40;
        for(int i=0;i<=50;i++)feed(x,record(0x2224,2,MS+20L*i,bad),1000+20*i);
        check(c.rateAt[1]==0&&c.kindAt[1]==0,"RTP version 2 only");
        for(int i=0;i<=50;i++)feed(x,record(0x2223,2,MS+20L*i,ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)1).putInt(8,40+i%3*20).array()),2000);
        check(c.bufferMean==60&&c.bufferMin==40&&c.bufferMax==80,"jitter buffer "+c.bufferMean);
        feed(x,record(0x2222,2,MS,ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)1).putInt(8,7).array()),2000);
        ByteBuffer v2=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)2);
        IcdVoice.Call first=x.voice.call(0);
        feed(x,record(0x2222,1,MS,v2.array()),2000);
        check(first.jitter==IcdNative.NONE&&first.depthAt==0,"zeros before the first packet are no jitter");
        v2.putInt(24,3).putInt(28,60).putInt(32,40).putInt(36,2);
        feed(x,record(0x2222,1,MS,v2.array()),2000);
        check(first.jitter==3&&first.target==60&&first.depth==40&&first.underrun==2,"version 2 of the jitter record");
        feed(x,record(0x2226,2,MS,ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)2).putInt(4,97).putInt(8,3).put(12,(byte)1).array()),2000);
        check(c.jitter==7&&c.loss==3&&"сеть".equals(c.reason),"jitter and loss");
        feed(x,record(0x2225,2,MS,ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)1).putInt(40,61000).putInt(64,0).put(68,(byte)2).array()),2000);
        check(c.durationMs==61000&&c.lossPct==2&&c.roundTripMs==IcdNative.NONE,"no round trip without a report");
        java.io.StringWriter log=new java.io.StringWriter();x.flush(log,"t");
        check(log.toString().contains("t.ims_rtp")&&!log.toString().contains("1234abcd")&&!log.toString().contains("ssrc"),"journal without SSRC");
    }

    /** Settings of the access, handover, security and antenna; the numbers are invented, the layout is that of the modem. */
    private static void settings() {
        IcdNative x=reader(new ArrayList<>());
        byte[] a=new byte[12];a[0]=2;a[1]=23;a[2]=6;a[3]=8;a[4]=-104;a[5]=2;bits(a,1,40,7,48);bits(a,1,47,5,5);bits(a,1,52,4,3);bits(a,1,56,6,40);bits(a,1,62,6,8);bits(a,1,74,4,7);
        feed(x,record(0x7585,1,MS,a),1000);
        check(x.access(0,1300,301)==null,"settings without a cell");
        byte[] p=new byte[60];p[0]=5;bits(p,1,5,9,301);bits(p,1,24,17,1300);
        ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN).putInt(1+31,150000000).putInt(1+15,75000000);
        bits(p,1,280,1,1);bits(p,1,281,3,2);p[1+51]=1;p[1+52]=1;p[1+53]=12;
        feed(x,record(0x7018,1,MS,p),1000);feed(x,record(0x7585,1,MS,a),1000);
        IcdNative.Access q=x.access(0,1300,301);
        check(q!=null&&q.step==6&&q.preambles==8&&q.target==-104&&q.contention==48&&q.msg3==3&&q.groupA==40&&q.groupB==8&&q.window==7,"settings of the access");
        check(x.access(0,1300,302)==null&&x.access(1,1300,301)==null,"another cell or SIM");
        feed(x,record(0x7585,1,MS,new byte[]{2,0,0,0,0,0,0,0,0,0,0,0}),1000);check(x.access(0,1300,301)==q,"a reset is no setting");
        IcdNative.Radio r=x.radio(0);
        check(r.maxDl==150000000&&r.maxUl==75000000&&r.gap==80&&r.gapOffset==12&&r.srsPeriod==10,"physical settings");
        byte[] s=p.clone();bits(s,1,44,3,1);bits(s,1,24,17,1);feed(x,record(0x7018,1,MS,s),1000);check(r.cell==(1300<<10|301),"an added carrier is not the PCell");

        byte[] h=new byte[24];h[0]=1;h[1]=2;
        byte[] e=h.clone();e[2]=1;feed(x,record(0x7607,1,MS,e),1000);check(r.handover==0,"an end without a beginning");
        feed(x,record(0x7607,1,MS,h),1000);feed(x,record(0x7607,1,MS+47,e),1100);check(r.handover==1&&r.handoverMs==47,"handover");
        e[2]=2;e[3]=4;feed(x,record(0x7607,1,MS+5000,h),6000);feed(x,record(0x7607,1,MS+6000,e),7000);
        check(r.handover==2&&r.handoverMs==1000&&r.handoverCause==4,"failed handover");

        byte[] t=new byte[16];t[0]=2;t[1]=1;bits(t,4,3,4,2);bits(t,4,13,3,4);
        ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN).putShort(6,(short)-90).putShort(8,(short)-255).putShort(10,(short)-95).putShort(12,(short)-255);
        feed(x,record(0x7017,1,MS,t),7000);
        check(r.txAntenna==2&&Arrays.equals(r.txLevels,new int[]{-90,IcdNative.NONE,-95,IcdNative.NONE}),"antenna");
        bits(t,4,3,4,0);t[4]&=~0x78;feed(x,record(0x7017,1,MS,t),8000);check(r.txAt==7000,"antenna 0 is none");

        byte[] near=new byte[848];near[0]=2;near[1]=near[2]=1;
        ByteBuffer.wrap(near).order(ByteOrder.LITTLE_ENDIAN).putInt(4,640000).putShort(12,(short)77).putInt(16,-332).putInt(20,-46).putInt(24,29);near[9]=1;
        feed(x,record(0x7109,1,MS,near),7000);check(Arrays.equals(r.near5g[0],new int[]{640000,77,-332,-46,29}),"5G cell from LTE");
        near[1]=0;feed(x,record(0x7109,1,MS,near),7900);check(r.near5gAt==7000,"nothing measured");
        byte[] y=new byte[36];y[0]=1;ByteBuffer rx=ByteBuffer.wrap(y).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<16;i++)rx.putShort(4+2*i,(short)(i%4>1?i<8?-255:0:new int[]{-90,-79,7,-11}[i/4]-i%4));
        feed(x,record(0x701a,1,MS,y),7000);
        check(Arrays.equals(r.paths[0][0],new int[]{-90,-91,IcdNative.NONE,IcdNative.NONE})&&r.paths[0][2][1]==6&&r.paths[0][3][2]==IcdNative.NONE,"receive paths");
        // An idle SIM: the levels live, the SINR is a leftover. Then the receiver is off.
        for(int i=1;i<=40;i++) { rx.putShort(4,(short)(-90-i%2));feed(x,record(0x701a,1,MS,y),7000+100*i); }
        check(r.paths[0][0][1]==-91&&r.paths[0][2][0]==IcdNative.NONE&&r.paths[0][3][0]==-11,"a leftover SINR");
        rx.putShort(20,(short)9);feed(x,record(0x701a,1,MS,y),11100);check(r.paths[0][2][0]==9,"measured again");
        for(int i=1;i<=40;i++)feed(x,record(0x701a,1,MS,y),11100+100*i);check(r.paths[0]==null,"the receiver is off");
        byte[] u=new byte[40];u[0]=1;u[1]=1;u[2]=1;u[4]=3;u[9]=1;feed(x,record(0x770f,1,MS,u),7000);
        check(Arrays.equals(r.service,new int[]{1,1,0,3,0,1}),"voice and SMS");
        u[4]=9;feed(x,record(0x770f,1,MS,u),7000);check(r.service[3]==3,"no such setting");
        feed(x,record(0x7619,1,MS,new byte[]{1,1,0,0,0,0,0,0}),7000);check(Arrays.equals(r.overheating,new int[]{1,0,0,0}),"overheating");

        byte[] c=new byte[8+64];c[0]=2;c[4]=2;c[8]=33;c[12]=2;c[13]=2;c[40]=2;c[44]=2;c[48]=2;c[50]=1;c[52]=6;c[70]=5;
        feed(x,record(0x758c,1,MS,c),8000);
        check(r.cipher==2&&r.integrity==2&&x.rohc(0).size()==1&&x.rohc(0).get(5)[0]==2&&x.rohc(0).get(5)[1]==6,"security and RoHC");
        byte[] n=new byte[40];n[0]=2;n[4]=1;n[8]=33;feed(x,record(0x758c,1,MS,n),8000);check(r.cipher==0&&x.rohc(0).isEmpty(),"new connection");
        n[4]=9;n[12]=1;feed(x,record(0x758c,1,MS,n),8000);check(r.cipher==0,"a count beyond the record");

        byte[] d=new byte[12];d[0]=1;d[4]=5;d[8]=30;feed(x,record(0x7082,1,MS,d),9000);
        feed(x,record(0x7082,1,MS,new byte[]{1,0,0,0,0,0,0,0,0,0,0,0}),10000);check(r.answerMs==5&&r.accessMs==30&&r.accessAt==9000,"delays");
    }

    private static byte[] ints(int version,int... v) {
        ByteBuffer b=ByteBuffer.allocate(4+4*v.length).order(ByteOrder.LITTLE_ENDIAN).put(0,(byte)version);
        for(int i=0;i<v.length;i++)b.putInt(4+4*i,v[i]);
        return b.array();
    }
    /** MAC rates, RRC timers, cells of 2G and 3G, the mode of two SIMs; invented numbers. */
    private static byte[] shared(int code,long ms,byte[] body) {
        byte[] f=record(code,1,ms,body);f[4]=(byte)(f[4]&15);
        return f;
    }
    private static byte[] preempt(int status,int what) {
        byte[] b=new byte[16];b[0]=1;b[1]=(byte)status;b[4]=1;
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(8,what);
        return b;
    }
    private static void sims() throws Exception {
        IcdNative x=reader(new ArrayList<>());x.events=new LteEvents();
        byte[] setup={1,3,12};
        feed(x,shared(0x7704,MS,preempt(0,256)),1000);feed(x,shared(0x7704,MS+100,preempt(1,256)),1100);
        check(x.radio(0).taken==0&&x.radio(1).taken==0,"nobody is named without a connection beside it");
        feed(x,record(0x7602,2,MS+1000,setup),2000);
        feed(x,shared(0x7704,MS+1002,preempt(0,256|1)),2000);
        check(x.events.of(0).size()==1&&x.events.of(0).get(0).detail.equals("радио занимает SIM2: пейджинг"),"begin "+x.events.of(0).size());
        feed(x,shared(0x7704,MS+3202,preempt(1,256)),4200);
        IcdNative.Radio r=x.radio(0);
        check(r.taken==1&&r.takenLast==2200&&r.takenMs==2200&&x.radio(1).taken==0,"SIM1 waited for SIM2");
        feed(x,shared(0x7704,MS+3300,preempt(1,256)),4300);check(r.taken==1,"an end without a beginning");
        byte[] e=new byte[20];e[0]=1;e[2]=77;ByteBuffer.wrap(e).order(ByteOrder.LITTLE_ENDIAN).putInt(4,3333);e[19]=11;
        feed(x,record(0x7628,1,MS,e),5000);
        check(x.events.of(0).get(0).detail.equals("3333, 77 · неудачный перевыбор"),"excluded cell "+x.events.of(0).get(0).detail);
        byte[] tau={2,6,0,0,0,0,0,0};ByteBuffer.wrap(tau).order(ByteOrder.LITTLE_ENDIAN).putInt(4,3240);
        feed(x,record(0x7687,1,MS,tau),5000);check(r.tauPeriod==3240,"T3412");
        tau[1]=8;tau[4]=5;tau[5]=0;feed(x,record(0x7687,1,MS,tau),5000);check(r.tauPeriod==3240,"another timer");
        // Three windows without an answer in a row, an answer, one more; then no Msg4 and the lost alignment.
        int had=x.events.of(0).size();
        for(int t:new int[]{1,9,1,9,1,9})feed(x,record(0x7587,1,MS,new byte[]{1,(byte)t,0,0,0}),6000);
        check(r.noAnswer==3&&r.silentMost==3&&x.events.of(0).size()==had+1&&x.events.of(0).get(0).detail.equals("3 подряд"),"no answer "+r.noAnswer);
        for(int t:new int[]{1,5,9,10,8,0,4,11})feed(x,record(0x7587,1,MS,new byte[]{1,(byte)t,0,0,0}),7000);
        check(r.noAnswer==4&&r.silent==1&&r.silentMost==3&&r.noMsg4==1&&r.unaligned==1&&r.backoff==1&&x.radio(1).noAnswer==0,"MAC timers");
        feed(x,record(0x7685,1,MS,new byte[]{1,4,1,0}),8000);check(IcdNative.emm(r.emm,r.emmSub).equals("Registered · Normal Service"),"EMM");
        had=x.events.of(0).size();
        feed(x,record(0x7685,1,MS,new byte[]{1,4,4,0}),8100);check(r.emmSub==4&&x.events.of(0).size()==had,"no cell is no event");
        for(int i=0;i<2;i++)feed(x,record(0x7685,1,MS,new byte[]{1,4,3,0}),8200);
        check(x.events.of(0).size()==had+1&&x.events.of(0).get(0).detail.equals("Registered · Attempting to Update"),"a try of TAU, once");
        feed(x,record(0x7685,1,MS,new byte[]{1,9,0,0}),8300);check(r.emm==4,"an unknown state");
        had=x.events.of(0).size();
        feed(x,record(0x2203,1,MS,new byte[]{1,1,9,2}),8400);feed(x,record(0x2203,1,MS,new byte[]{1,1,99,0}),8400);check(x.events.of(0).size()==had,"the usual end of a transaction");
        feed(x,record(0x2203,1,MS,new byte[]{1,1,9,0}),8400);check(x.events.of(0).get(0).detail.equals("SUBSCRIBE · request"),"SIP timer");
        byte[] sib={2,0,77,0,5,13,0,0,3,0,0,0};
        feed(x,record(0x7604,1,MS,sib),8500);check(x.events.of(0).get(0).detail.equals("3333, 77 · прочитано: MIB, SIB1"),"SIB "+x.events.of(0).get(0).detail);
        sib[8]=0;feed(x,record(0x7604,1,MS,sib),8500);check(x.events.of(0).get(0).detail.endsWith("ничего"),"nothing read");
        feed(x,record(0x7605,1,MS,new byte[]{1,0,77,0,5,13,0,0}),8500);check(x.events.of(0).get(0).name.equals("LTE_SIB_Read_Failure"),"the exclusion comes on its own");
        feed(x,record(0x7590,1,MS,new byte[]{1,64,0,0}),8500);check(x.events.of(0).get(0).name.equals("LTE_SR_Max")&&x.events.of(0).get(0).detail.startsWith("64 "),"SR");
        check(r.lost==RadioState.NONE,"not told");feed(x,record(0x7603,1,MS,new byte[]{1,57,44,1}),8500);check(r.lost==300,"losses "+r.lost);
        check(IcdNative.emm(4,50).equals("Registered")&&IcdNative.emm(5,50).equals("TAU in progress")&&IcdNative.emm(0,0)==null,"an unknown detail");
    }
    private static void rates() {
        List<String> known=new ArrayList<>();
        IcdNative x=reader(known);IcdNative.Radio r=x.radio(0);
        byte[] p=pdsch(301,77,3);
        for(int o:new int[]{16,28,48})bits(p,o,4,16,o==48?700:1000);
        feed(x,record(0x700d,1,MS,p),1000);feed(x,record(0x700d,1,MS+1000,p),2000);
        IcdNative.Cc c=x.view(0)[0];
        check(c!=null&&c.dlTbs==900,"mean block "+(c==null?"-":c.dlTbs));
        feed(x,record(0x7080,1,MS,ints(3,4000,1000,2,0,3000,1000,1,1000,0)),2000);
        check(c.dlRate==3000&&r.padding[0]==25&&x.view(0)[1]==null,"rate of the PCell; no carrier from the rate alone");
        feed(x,record(0x7080,1,MS+2000,ints(3,4000,0,1,0,4000,0)),4000);check(c.dlRate==2000,"a record after two seconds "+c.dlRate);
        feed(x,record(0x7080,1,MS+3000,ints(3,0,0,0)),5000);check(c.dlRate==0&&r.padding[0]==0&&r.paddingAt[0]==4000,"an idle second");
        feed(x,record(0x7080,1,MS+4000,ints(3,8,0,3,0,8,0)),6000);check(c.dlRate==0,"a count beyond the record");
        feed(x,record(0x7081,1,MS,ints(3,800,0,1,0,800,0)),6000);check(c.ulRate==800&&c.ulRateAt==6000,"uplink");

        byte[] t=ints(1,600);feed(x,record(0x7606,1,MS,t),7000);t=ints(1,560);t[2]=1;feed(x,record(0x7606,1,MS,t),7000);
        check(Arrays.equals(r.rrc[0],new int[]{600,40,0}),"T300 "+Arrays.toString(r.rrc[0]));
        t=ints(1,500);t[1]=4;t[2]=1;feed(x,record(0x7606,1,MS,t),7000);check(r.rrc[4]==null,"an end without a beginning");
        t=ints(1,1000);t[1]=4;feed(x,record(0x7606,1,MS,t),7000);t=ints(1,0);t[1]=4;t[2]=2;feed(x,record(0x7606,1,MS,t),8000);
        check(r.rrc[4][2]==1&&r.rrc[4][1]==IcdNative.NONE,"T304 ran out");
        check(known.contains("7606/0/1/8"),"the events need the timers too");

        byte[] g=new byte[52];g[0]=1;g[1]=20;ByteBuffer w=ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<6;i++)w.put(4+8*i,(byte)(i==1?255:18)).putShort(6+8*i,(short)(20+i)).putInt(8+8*i,-400+8*i);
        feed(x,record(0x7107,1,MS,g),9000);
        check(r.near2g.length==6&&Arrays.equals(r.near2g[0],new int[]{25,18,-360})&&r.near2g[4][1]==-1,"2G cells, strongest first");
        byte[] u=new byte[1284];u[0]=1;u[1]=1;w=ByteBuffer.wrap(u).order(ByteOrder.LITTLE_ENDIAN);
        w.put(4,(byte)2).putInt(8,10600).putShort(12,(short)100).putInt(16,-400).putInt(20,-40).putShort(24,(short)101).putInt(28,-380).putInt(32,-36);
        feed(x,record(0x7106,1,MS,u),9000);
        check(r.near3g.length==2&&Arrays.equals(r.near3g[0],new int[]{10600,101,-380,-36}),"3G cells");
        check(r.twoSims==IcdNative.NONE,"mode unknown");feed(x,record(0x7708,1,MS,new byte[]{1,1,0}),9000);check(r.twoSims==1,"two receivers");
        u=new byte[36+28*2];u[0]=2;u[4]=3;for(int i=0;i<3;i++) { int o=8+28*i;u[o]=(byte)(i==0?33:i);u[o+1]=(byte)(i==2?1:0);u[o+2]=9;u[o+12]=5;u[o+13]=12;u[o+14]=70;u[o+16]=35;u[o+18]=15;u[o+20]=1;u[o+21]=(byte)(6+i); }
        feed(x,record(0x758e,1,MS,u),9000);
        check(r.bearers.size()==2&&Arrays.equals(r.bearers.get(2),new int[]{0,5,12,35,15,70,9,7})&&r.bearers.get(3)[0]==1,"data bearers without the signalling");
        feed(x,record(0x758e,1,MS,new byte[]{2,0,0,0,0,0,0,0}),9000);check(r.bearers.isEmpty(),"no connection, no bearers");
        for(int[] e:new int[][]{{2,4,20000},{0,4,21000},{0,4,21100},{9,9,22000},{9,9,22002},{9,9,25000},{1,4,31000},{1,4,31100}}) {
            if(e[0]==9) { u=new byte[12];u[0]=2;u[2]=3;u[3]=4;feed(x,record(0x7701,1,MS,u),e[2]); }
            else { u=new byte[4];u[0]=2;u[1]=(byte)e[0];u[2]=(byte)e[1];feed(x,record(0x7700,1,MS,u),e[2]); }
            if(e[2]==25000)check("сейчас · 1 раз · 5 с · поисков 2".equals(x.radio(0).outage(26000)),"out of service "+x.radio(0).outage(26000));
        }
        check("1 раз · 10 с · поисков 2".equals(x.radio(0).outage(99000))&&x.radio(1).outage(99000)==null,"service is back "+x.radio(0).outage(99000));
        u=new byte[36];u[0]=2;u[6]=1;u[9]=1+2;u[14]=39;feed(x,record(0x770b,1,MS,u),9000);
        check(Arrays.equals(r.ability,new int[]{1,0,0x300,0,39})&&IcdNative.volte(r.ability[2]).equals("сеть не даёт голос в IMS, нет регистрации IMS")&&IcdNative.reason(39).equals("нет поддержки"),"abilities "+Arrays.toString(r.ability));

        L1CellScan l=new L1CellScan();
        t=ints(1,10000);t[1]=7;l.icd.nativeRecord(0x7606,0,t,0,8,1000);t=ints(1,9880);t[1]=7;t[2]=1;l.icd.nativeRecord(0x7606,0,t,0,8,1120);
        t=ints(1,0);t[1]=4;t[2]=2;l.icd.nativeRecord(0x7606,0,t,0,8,2000);
        List<LteEvents.Event> e=l.icd.events.lte.of(0);
        check(e.size()==2&&e.get(1).detail.equals("T311 · сота найдена через 120 мс")&&e.get(0).detail.startsWith("T304 истёк"),"events of the timers");
    }

    /** MAC settings, measurement events, PDCCH symbols and uplink RLC with invented numbers. */
    private static void connection() {
        IcdNative x=reader(new ArrayList<>());IcdNative.Radio r=x.radio(0);
        byte[] m=new byte[20];m[0]=2;bits(m,1,2,14,1920);bits(m,1,56,2,3);bits(m,1,64,12,160);bits(m,1,76,12,33);bits(m,1,88,11,8);bits(m,1,99,12,60);bits(m,1,111,9,4);bits(m,1,120,10,40);bits(m,1,130,14,80);
        byte[] u=new byte[8];u[0]=2;bits(u,1,0,1,1);bits(u,1,1,5,5);bits(u,1,24,16,10);bits(u,1,40,16,320);
        feed(x,record(0x7584,1,MS,m),1000);feed(x,record(0x7586,1,MS,u),1000);feed(x,record(0x7580,1,MS,new byte[]{1,20,0,0}),1000);
        check(Arrays.equals(r.drx,new int[]{160,8,60,4,40,80})&&r.taTimer==1920,"DRX "+Arrays.toString(r.drx));
        check(r.harqUl==5&&r.bsrPeriod==10&&r.bsrRetx==320&&r.srPeriod==20&&!r.bundling,"uplink settings");

        byte[] e=new byte[4+28*3];e[0]=2;e[1]=3;e[2]=(byte)255;
        byte[][] v={{1,2,0,3,3,2,(byte)0x40,1,20,5,0,0,1,0,0,0,0,0,0,0,0,0,0,0,10},{2,2,0,5,3,0,40,0,20,5,0,0,1,0,0,0,3,1,40,0,3,1,30,0},{3,1,0,0,3}};
        for(int i=0;i<3;i++)System.arraycopy(v[i],0,e,4+28*i,v[i].length);
        feed(x,record(0x7616,1,MS,e),1000);
        check(r.events.length==2&&r.events[0].name().equals("A3")&&r.events[0].channel==1300&&r.events[0].text().equals("+5 дБ · гист. 1 · 320 мс"),"A3 "+r.events[0].text());
        check(r.events[1].text().equals("-100 дБм / -110 дБм · 40 мс"),"A5 "+r.events[1].text());
        m[1]|=2;feed(x,record(0x7584,1,MS,m),2000);check(r.drx==null&&r.events==null&&r.harqUl==IcdNative.NONE,"released");

        byte[] c=new byte[4+16];c[0]=1;bits(c,1,19,5,4);int[] cfi={1,2,2,3};
        for(int i=0;i<4;i++) { bits(c,4+4*i,14,9,i==3?302:301);bits(c,4+4*i,23,2,cfi[i]); }
        feed(x,record(0x700e,1,MS,c),2000);check(x.view(0)[0]==null,"no carrier from PCFICH alone");
        feed(x,record(0x7014,1,MS,pusch(301,0,2,0,-7)),2000);
        feed(x,record(0x700e,1,MS,c),10000);feed(x,record(0x700e,1,MS,c),11000);
        IcdNative.Cc k=x.view(0)[0];
        check(k.cfiAt==11000&&k.cfi[0]>0&&k.cfi[1]>0&&k.cfi[2]==0,"symbols of PDCCH, not of another cell "+Arrays.toString(k.cfi));

        byte[] q=new byte[12+264];q[0]=3;q[4]=2;for(int i=0;i<2;i++) { int o=12+132*i;q[o+12]=50;q[o+36]=3;q[o+48]=2;q[o+52]=1;q[o+64]=1; }
        feed(x,record(0x708a,1,MS,q),12000);IcdNative.Bearer w=x.bearers(0);
        check(w.rlcPdu==106&&w.rlcRetx==6&&w.rlcNack==6&&w.rlcExpired==2,"uplink RLC");
    }

    private static byte[] pss(int index,int place) { byte[] b=new byte[8];b[0]=1;bits(b,1,14,2,index);bits(b,1,40,16,place);return b; }
    private static byte[] cell(int earfcn,int pci,int cc) { byte[] b=new byte[8];b[0]=4;bits(b,1,0,9,pci);bits(b,1,9,3,cc);bits(b,1,24,17,earfcn);return b; }
    private static void frameAndPucch() {
        IcdNative x=reader(new ArrayList<>());IcdNative.Radio r=x.radio(0);
        feed(x,record(0x7004,1,MS,pss(1,4000)),1000);check(r.frame!=null&&r.frame.cell<0,"no cell yet");
        feed(x,record(0x7001,1,MS+100,cell(1300,303,0)),1100);check(r.frame.cell<0,"the old cell has another signal");
        feed(x,record(0x7001,1,MS+150,cell(1300,304,1)),1100);check(r.frame.cell<0,"a secondary carrier");
        feed(x,record(0x7001,1,MS+200,cell(1300,304,0)),1200);check(r.frame.cell==(1300<<10|304)&&r.frame.start()==3168,"FDD "+r.frame.start());
        check(r.frame.after(r.frameBefore)==IcdNative.NONE,"the first cell");
        feed(x,record(0x7004,1,MS+9000,pss(2,5375)),9000);feed(x,record(0x7001,1,MS+9100,cell(38000,302,0)),9100);
        check(r.frame.start()==3171&&r.frame.after(r.frameBefore)==3,"TDD beside FDD "+r.frame.start());
        feed(x,record(0x7004,1,MS+20000,pss(0,830)),20000);feed(x,record(0x7001,1,MS+20100,cell(1300,300,0)),20100);
        check(r.frame.start()==9598&&r.frame.after(r.frameBefore)==-3173,"over the edge of the half frame "+r.frame.after(r.frameBefore));
        feed(x,record(0x7004,1,MS+30000,pss(0,9600)),30000);check(r.frame.start()==9598,"out of range");
        feed(x,record(0x7004,1,MS+700000,pss(0,832)),700000);feed(x,record(0x7001,1,MS+700100,cell(1300,300,0)),700100);
        check(r.frame.after(r.frameBefore)==IcdNative.NONE,"too long ago for the clocks");

        byte[] b=new byte[4+16+12];b[0]=1;bits(b,1,0,9,300);bits(b,1,19,5,2);
        bits(b,4,14,4,1);b[4+9]=1;b[4+10]=-3;b[4+11]=-1;bits(b,20,14,4,3);b[20+10]=5;
        feed(x,record(0x7011,1,MS,b),1000);feed(x,record(0x7011,1,MS+500,b),1500);check(r.pucch==null,"the second is not over");
        feed(x,record(0x7011,1,MS+1000,b),2000);
        check(r.pucch!=null&&r.pucch[1]==2&&r.pucch[3]==2&&r.pucchG==5&&r.pucchAt==2000,"formats "+Arrays.toString(r.pucch)+" "+r.pucchG);
        bits(b,4,14,4,14);feed(x,record(0x7011,1,MS+2000,b),3000);check(r.pucch[1]==1&&r.pucch[3]==1,"the second before; an unknown format is not counted");
    }
    public static void main(String[] args) throws Exception {connection();frameAndPucch();settings();rates();sims();
        framing();uplink();downlink();bearers();network();voice();
        System.out.println("IcdNativeTest OK");
    }
}
