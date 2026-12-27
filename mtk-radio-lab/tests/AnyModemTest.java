package dev.hardscan.radio;
import java.io.*;import java.nio.file.*;import java.util.*;

/** Trial mode on other chips: what is taken from the phone, and what of a stream is read and told. */
public class AnyModemTest {
    static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    static void le(ByteArrayOutputStream o,long v,int n) { for(int i=0;i<n;i++)o.write((int)(v>>8*i)&255); }
    static byte[] icd(int code,int version) {
        ByteArrayOutputStream o=new ByteArrayOutputStream();int n=40;long a=0x11|n<<8,b=0x18|(long)code<<16;
        le(o,a,4);le(o,b,4);le(o,a+b,4);le(o,1798000000000L,6);le(o,0,2);o.write(version);while(o.size()<n)o.write(0);return o.toByteArray();
    }
    static byte[] em(int id,int n) {
        ByteArrayOutputStream o=new ByteArrayOutputStream();o.write(0x13);le(o,n,2);o.write(0);le(o,0,4);le(o,774,4);le(o,0,4);le(o,101,4);le(o,id,4);le(o,n-52,4);while(o.size()<n)o.write(0);return o.toByteArray();
    }
    static byte[] block(int stream,byte[]... parts) {
        ByteArrayOutputStream b=new ByteArrayOutputStream(),o=new ByteArrayOutputStream();for(byte[] p:parts)b.writeBytes(p);
        le(o,0x10efcaacL,4);le(o,b.size(),4);o.write(0x10);o.write(stream);le(o,0,6);o.writeBytes(b.toByteArray());return o.toByteArray();
    }
    static String run(boolean foreign,StreamCheck c,byte[]... blocks) throws IOException {
        L1CellScan s=new L1CellScan();s.check(c);long n=0;
        for(byte[] b:blocks)for(byte x:b) { s.accept(x&255,1000,v->{});n++; }
        return c.report(n,0,0);
    }
    public static void main(String[] a) throws Exception {
        String own="platform=mt6897\nuid=0\nsocket=com.mediatek.mdlogger.socket1\nport=/dev/ttyGS0\nport=/dev/ttyGS3\nlogger=emdlogger\n";
        AnyModem p=AnyModem.parse(own);
        check(!p.foreign()&&p.prefix().isEmpty()&&p.hopeless()==null,"own chip");
        p=AnyModem.parse(own.replace("mt6897","mt6983"));
        check(p.foreign()&&p.prefix().equals("export RADIOLAB_ANY='/dev/ttyGS3 com.mediatek.mdlogger.socket1'; "),"usual port "+p.prefix());
        p=AnyModem.parse("platform=mt6785\nuid=0\nsocket=com.mediatek.mdlogger.socket3\nsocket=com.mediatek.mdlogger.socket1\nport=/dev/ttyGS0\nport=/dev/ttyGS1\nport=/dev/ttyGS2\nnamed=/dev/ttyGS1\nnamed=/dev/ttyGS7\nlogger=emdlogger1\n");
        check(p.port().equals("/dev/ttyGS1")&&p.socket().endsWith("socket1"),"port the logger names "+p.port());
        p=AnyModem.parse("platform=mt6785\nsocket=com.mediatek.mdlogger.x';reboot;'\nport=/dev/ttyGS1;reboot\n");
        check(!p.prefix().contains("reboot"),"nothing foreign in the command");
        check(AnyModem.parse("platform=kalama\nhardware=qcom\nuid=0\n").hopeless().contains("не MediaTek"),"other maker");
        check(AnyModem.parse("platform=mt6785\nuid=0\n").hopeless().contains("emdlogger"),"no logger");
        check(AnyModem.parse("platform=mt6785\nuid=2000\n").hopeless().equals("нет root"),"no root");
        check(!AnyModem.parse("").foreign()&&AnyModem.parse("").text().contains("неизвестно"),"silent phone");

        String known=new String(Files.readAllBytes(Paths.get("assets/"+StreamCheck.ASSET)),"UTF-8");
        byte[] good=block(0,icd(0x7100,4),em(16735,640)),odd=block(0,icd(0x7100,9),icd(0x71ee,1),em(16735,700),em(17000,64));
        String few="i 7100 4\ne 16735 640\n";
        StreamCheck c=new StreamCheck(few,true);
        String t=run(true,c,good,odd,block(0x96,new byte[64]));
        check(t.contains("видов 3, штук 3 · как на MT6897: 1")&&t.contains("7100 v9 (у нас v4) ×1")&&t.contains("71ee v1 ×1"),t);
        check(t.contains("16735/700 (у нас 640) ×1")&&t.contains("17000/64 ×1"),t);
        check(t.contains("Пропущено записей незнакомой версии: 2")&&t.contains("поток 96: 1"),t);
        c=new StreamCheck(few,false);t=run(false,c,good,odd);check(!t.contains("Пропущено"),"own chip reads all");
        for(int i=0;i<10;i++)c.cell(1111,100,1111,i<1?100:7);
        check(c.report(1000,1,0).contains("не верьте"),"another cell than Android");
        c=new StreamCheck(few,true);for(int i=0;i<10;i++)c.cell(1111,100,1111,i<1?7:100);c.cell(-1,-1,1,1);run(true,c,good);
        t=c.report(1000,5,0);check(t.contains("Сота совпадает")&&t.contains("совпала 9 из 10"),t);
        check(new StreamCheck(few,true).report(0,0,0).contains("не прислал"),"silent modem");
        check(run(true,new StreamCheck(few,true),new byte[5000]).contains("формат другой"),"no blocks");
        // Every line of the shipped table is read, and the records of the main pages are in it.
        new StreamCheck(known,true);for(String s:new String[]{"i 7100 ","i 7014 2","i 7588 ","e 16735 2128","e 16479 944","e 16715 3764"})check(known.contains(s),"table "+s);
        if(a.length>0&&a[0].endsWith(".bin")) { c=new StreamCheck(known,true);System.out.println(run(true,c,Files.readAllBytes(Paths.get(a[0])))); }
        System.out.println("AnyModemTest OK");
    }
}
