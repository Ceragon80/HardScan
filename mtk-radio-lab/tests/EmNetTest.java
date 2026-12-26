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
    private static void send(EmNetScan s,ByteBuffer b,long now) { s.accept(0x13,now);for(byte x:b.array())s.accept(x&255,now); }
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

    /** Messages that come only when asked: found among other bytes, the first ones written to the log. */
    private static void asked() throws Exception {
        java.nio.ByteBuffer b=java.nio.ByteBuffer.allocate(84).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put(0,(byte)0x13).putShort(1,(short)84).putShort(8,(short)0x11).putInt(16,101).putInt(20,16624).putInt(24,32).putInt(56,174).putShort(70,(short)21);
        EmAsked x=new EmAsked();
        check("нет".equals(x.summary()),"nothing asked");
        for(int c:new int[]{0x13,7,0x13,84})x.accept(c,1);
        for(byte c:b.array())x.accept(c&255,1000);
        b.putInt(20,16735);for(byte c:b.array())x.accept(c&255,1500);
        b.putInt(20,16624).putShort(70,(short)22);for(byte c:b.array())x.accept(c&255,2000);
        java.io.StringWriter w=new java.io.StringWriter();x.flush(w,"t");
        String[] rows=w.toString().split("\n");
        check("{16624=2}".equals(x.summary())&&rows.length==2,"count "+x.summary());
        check(rows[0].startsWith("{\"source\":\"t.em_asked\",\"id\":16624,\"module\":17,\"n\":1,\"from56\":\"ae000000")&&rows[1].contains("1600"),"row "+rows[0]);
        check("24,11,12,13,16,17,18,19,26,28,57,53,56,361,394,396,307,174,176,178,194,195,503,504,935,940,975,+0,+5,+6,+8,+51,+58,+950,+70,+75,+500,+201".equals(EmAsked.argument()),"numbers "+EmAsked.argument());
    }
    public static void main(String[] args) throws Exception {
        asked();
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
