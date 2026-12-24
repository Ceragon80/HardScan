package dev.hardscan.radio;

import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Network frames of the engineering mode. All numbers are invented. */
public final class EmNetTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static ByteBuffer frame(int id,int length,int group,int module) {
        return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN).putInt(0,length<<8|0x13).putInt(8,module)
            .putInt(16,101).putInt(20,id).putInt(24,length-52).putInt(56,group);
    }
    private static void digits(ByteBuffer b,int at,int size,String... nets) {
        for(int i=0;i<size;i++)for(int k=0;k<6;k++)b.put(at+6*i+k,(byte)(i<nets.length&&k<nets[i].length()?nets[i].charAt(k)-'0':15));
    }
    private static void send(EmNetScan s,ByteBuffer b,long now) { for(byte x:b.array())s.accept(x&255,now); }
    private static ByteBuffer networks(int module) {
        ByteBuffer b=frame(16529,192,54,module);
        digits(b,63,1,"00101");digits(b,69,5,"00102","001003");digits(b,99,4);digits(b,172,1,"00101");
        return b;
    }
    private static ByteBuffer ims(int module,int voice,int emergency,int state,int rat) {
        return frame(16806,80,603,module).put(66,(byte)voice).put(69,(byte)emergency).put(70,(byte)state).put(71,(byte)rat);
    }
    private static ByteBuffer procedure(int module,int id,int status,int tries,int good) {
        return frame(16672,92,225,module).put(60,(byte)id).put(61,(byte)status).putInt(64,tries).putInt(68,good);
    }
    private static String log(IcdNative n) throws Exception { StringWriter w=new StringWriter();n.flush(w,"t");return w.toString(); }

    public static void main(String[] args) throws Exception {
        IcdNative icd=new IcdNative(null);
        EmNetScan s=new EmNetScan(icd);
        check(s.net(0).equivalent==null&&s.net(0).voice==null,"nothing before the first frame");
        send(s,networks(295),1000);
        EmNetScan.Net n=s.net(0);
        check("001 01".equals(n.registered)&&"001 02, 001 003".equals(n.equivalent)&&n.forbidden.isEmpty()&&"001 01".equals(n.home),"networks "+n.equivalent);
        check(s.net(1).home==null,"the other SIM is not touched");
        ByteBuffer bad=networks(295);bad.put(70,(byte)11);send(s,bad,1100);
        check("001 02, 001 003".equals(s.net(0).equivalent),"a frame with a byte that is no digit is dropped");

        send(s,ims(748,1,0,1,3),1200);
        check(s.net(1).voice&&!s.net(1).emergency&&s.net(0).voice==null,"voice of SIM2");
        send(s,ims(748,1,0,1,0),1300);
        check(s.net(1).voice==null,"no claim about LTE while in 2G");
        send(s,ims(748,1,0,2,4),1400);
        check(s.net(1).voice==null,"nor while searching");

        send(s,procedure(727,6,0,20,18),2000);
        check(icd.mobility(1).get(6)[0]==20&&icd.mobility(1).get(6)[1]==18&&log(icd).isEmpty(),"a start is counted, not logged");
        send(s,procedure(727,6,1,20,19),2100);send(s,procedure(727,6,1,20,19),2101);
        String t=log(icd);
        check(icd.mobility(1).get(6)[1]==19&&t.split("lte_mobility",-1).length==2&&t.contains("\"success\":true"),"a result is logged once: "+t);
        send(s,procedure(722,57,2,5,3),2200);
        check(log(icd).contains("\"success\":false")&&icd.mobility(0).containsKey(57),"a failure of SIM1");
        send(s,procedure(730,57,2,9,3),2300);
        check(icd.mobility(0).get(57)[0]==5,"an unknown module is not a SIM");
        ByteBuffer other=procedure(722,57,2,8,3);other.putInt(56,1);send(s,other,2400);
        check(icd.mobility(0).get(57)[0]==5,"the group word must match");
        StringWriter w=new StringWriter();s.flush(w,"t");
        check(w.toString().contains("t.em_networks")&&w.toString().split("em_ims_network",-1).length==4,"journal "+w);
        System.out.println("EmNetTest OK");
    }
}
