package dev.hardscan.radio;

import java.nio.ByteBuffer;

public final class PcellNearBlerTest {
    private static final int PCI=56;
    private static ByteBuffer frame(int code,int slot) {
        ByteBuffer b=ByteBuffer.allocate(1100).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        return b.putShort(14,(short)0xd673).putShort(10,(short)(0x3b0+slot))
            .putInt(16,16).putInt(20,1024).putInt(44,code==0x415f?code:code+slot);
    }
    private static void send(IcdScan i,ByteBuffer f,long t,long ms) {
        i.tick(t); i.record(f.array(),f.capacity(),ms);
    }
    private static void cc(IcdScan i,int slot,int pci,boolean measured,long t,long ms) {
        send(i,frame(0x415f,slot).putShort(76,(short)pci).putInt(80,1575)
            .putShort(244,(short)(measured?-96:0)),t,ms);
    }
    private static void dl(IcdScan i,int slot,int index,long t,long ms) {
        send(i,frame(IcdScan.PDSCH0,slot).putInt(56,index<<22).put(56,(byte)3)
            .putInt(60,1000).putShort(65,(short)(3<<6)),t,ms);
    }
    private static void check(IcdScan i,int slot,long time,boolean expected,String reason) {
        RadioState.Snap s=new RadioState.Snap(); s.nowMs=time;
        i.fill(s.sims[slot],slot,time);
        for(int page:new int[]{4,6,9}) {
            ExpertLteTest.Painter p=ExpertLteTest.paint(s,slot,page);
            boolean visible="0 %".equals(p.samples.get("cc0_cw0_bler"));
            if(visible!=expected) throw new AssertionError(reason+": page "+page+" "+p.samples);
            if("1".equals(p.samples.get("ca_receiving_count"))) throw new AssertionError("false CA");
        }
    }
    public static void main(String[] args) {
        IcdScan i=new IcdScan();
        cc(i,0,PCI,true,100,1000);
        dl(i,1,0,101,1001); check(i,1,1001,false,"different SIM");
        dl(i,0,1,102,1001); check(i,0,1001,false,"SCell not paired");
        dl(i,0,0,109,1001); check(i,0,1001,false,"stale modem ticks");
        cc(i,0,PCI,true,200,1010);
        dl(i,0,0,208,1010); check(i,0,1010,true,"0% at exact tick limit, same buffer");
        cc(i,0,57,false,209,1011);
        dl(i,0,0,210,1011); check(i,0,1011,false,"changed identity cannot reuse old report");
        cc(i,0,57,true,220,1012);
        dl(i,0,0,221,1013); check(i,0,1013,true,"new measured identity");
        i.tick(200); check(i,0,1013,false,"clock reversed");
        cc(i,0,57,true,230,1014);
        dl(i,0,0,231,1015); check(i,0,1015,true,"before screen boundary");
        i.screenSince=1016; check(i,0,1016,false,"screen boundary");
        cc(i,0,57,true,240,1017);
        send(i,frame(IcdScan.RRC_STATE,0).put(57,(byte)2),241,1018);
        dl(i,0,0,242,1019); check(i,0,1019,false,"release");
        System.out.println("PASS P34 CC0 nearby BLER: same SIM, strict time, real zero and boundaries");
    }
}
