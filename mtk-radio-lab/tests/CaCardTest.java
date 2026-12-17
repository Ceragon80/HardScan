package dev.hardscan.radio;

import java.nio.*;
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
            new Class[]{GraphPainter.class},(o,m,args)->{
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
    public static void main(String[] args){
        configure(188,0,1000);configure(188,1,1000);expect(snap(1000),"--");
        dl(1,0,1,10,1,1200);expect(snap(1200),"--");
        for(int i=0;i<18;i++)dl(0,i%2,0,100,1,1300+i);
        expect(snap(1400),"+-");
        dl(0,0,1,-1,0,1500);dl(0,1,1,0,1023,1550);expect(snap(1550),"+-");
        dl(0,1,1,0,2,1600);expect(snap(1600),"++");
        expect(RadioState.merge(snap(1600),null,1,4700),"--");
        configure(348,0,2000);expect(snap(2000),"--");
        dl(0,0,1,100,0,2000);expect(snap(2000),"--");
        dl(0,0,1,100,0,2100);expect(snap(2100),"-+");
        send(frame(0x5c415,0).putInt(60,1724).putShort(64,(short)21),2200);
        expect(snap(2200),"--");
        System.out.println("PASS synthetic ICD -> RadioGraph CA, SIM, CW, PCI, expiry and release");
    }
}
