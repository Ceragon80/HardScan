package dev.hardscan.radio;

import java.io.Serializable;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Identities of the subscriber and of the PDN connections for the owner's screen: IMSI, GUTI, APN, IP, P-CSCF.
 * They never go to the journal, the reports, the screen trace or the shared copy of the cache: only to the screen and to
 * a file in the private directory of the app, so that they are there when the recording starts after the attach.
 */
final class NasIds {
    private NasIds() {}

    /** 24.301 9.9.3.12. group is -1 when only the S-TMSI is known. */
    static final class Guti implements Serializable {
        private static final long serialVersionUID=1L;
        String plmn;
        int group=-1,code;
        long tmsi,wallMs;
        String text() { return (plmn==null?"- -":plmn)+" "+(group<0?"-":String.format("%04X",group))+String.format(" %02X %08X",code,tmsi); }
    }
    static final class Pdn implements Serializable {
        private static final long serialVersionUID=1L;
        int ebi,qci;
        String apn,ip,ambr;
        final ArrayList<String> pcscf=new ArrayList<>();
        long wallMs;
    }
    static final class Saved implements Serializable {
        private static final long serialVersionUID=1L;
        String imsi;
        Guti guti;
        /** Default bearers: the data one and IMS. */
        Pdn data,ims;
    }
    /** By Android subscription, like UeProfile. */
    static final Map<Integer,Saved> SAVED=new ConcurrentHashMap<>();
    static volatile boolean changed;

    static synchronized Saved of(int slot,boolean create) {
        int sub=UeProfile.SUBSCRIPTION.get(slot);
        if(sub<0)return null;
        Saved s=SAVED.get(sub);
        if(s==null&&create)SAVED.put(sub,s=new Saved());
        return s;
    }

    private static int plain(byte[] r,int d,int n) {
        int h=(r[d]&255)>>4;
        return d+(h>=1&&h<=4?6:0);
    }
    static Guti guti(byte[] r,int o,int len,int end) {
        if(len!=11||o+11>end||(r[o]&7)!=6)return null;
        Guti g=new Guti();
        int a=r[o+1]&255,b=r[o+2]&255,c=r[o+3]&255;
        g.plmn=""+(a&15)+(a>>4)+(b&15)+" "+(c&15)+(c>>4)+((b>>4)==15?"":""+(b>>4));
        g.group=(r[o+4]&255)<<8|r[o+5]&255;g.code=r[o+6]&255;
        for(int i=7;i<11;i++)g.tmsi=g.tmsi<<8|r[o+i]&255;
        return g.plmn.matches("[0-9]{3} [0-9]{2,3}")?g:null;
    }

    /** GUTI the phone uses or gets in an EMM message, or null. */
    static Guti guti(String name,byte[] r,int d,int n) {
        try {
            int end=d+n,o=plain(r,d,n)+2;
            switch(name) {
                case "Attach Request": case "TAU Request": case "Detach Request":
                    return end-o<8?null:guti(r,o+2,r[o+1]&255,end); // a network-initiated detach is shorter and has none
                case "Attach Accept":
                    o+=2;o+=1+(r[o]&255);o+=2+((r[o]&255)<<8|r[o+1]&255);
                    break;
                case "TAU Accept": o+=1;break;
                default: return null;
            }
            while(o+1<end) {
                int iei=r[o]&255;
                if(iei==0x50)return guti(r,o+2,r[o+1]&255,end);
                if(iei>=0x80) { o++;continue; }
                if(iei==0x5a||iei==0x59||iei==0x17||iei==0x53) { o+=2;continue; }
                if(iei==0x13) { o+=6;continue; }
                if(iei>=0x78) { o+=3+((r[o+1]&255)<<8|r[o+2]&255);continue; }
                o+=2+(r[o+1]&255);
            }
        } catch(IndexOutOfBoundsException e) { /* A cut message has no GUTI. */ }
        return null;
    }

    /** S-TMSI of an RRC Connection Request (36.331), or null when the phone sent a random value. */
    static Guti stmsi(byte[] r,int d,int n) {
        if(n<6||(r[d]&0xf0)!=0x40)return null;
        long v=0;
        for(int i=0;i<6;i++)v=v<<8|r[d+i]&255;
        Guti g=new Guti();
        g.code=(int)(v>>36&255);g.tmsi=v>>4&0xffffffffL;
        return g;
    }

    /** This modem writes zeros over the IMSI and the addresses in its trace: zeros are "not known", never a value. */
    private static boolean usable(String imsi) { return imsi.matches("[0-9]{6,15}")&&!imsi.matches("0+"); }
    private static boolean blank(byte[] r,int o,int len) {
        for(int i=0;i<len;i++)if(r[o+i]!=0)return false;
        return true;
    }

    /** IMSI of an Identity Response or of an attach without GUTI, or null. */
    static String imsi(String name,byte[] r,int d,int n) {
        try {
            int o=plain(r,d,n)+2;
            if(name.equals("Attach Request"))o++;
            else if(!name.equals("Identity Response"))return null;
            int len=r[o]&255;
            if(len<4||len>8||o+1+len>d+n||(r[o+1]&7)!=1)return null;
            StringBuilder s=new StringBuilder().append((char)('0'+((r[o+1]&255)>>4)));
            for(int i=1;i<len;i++)s.append((char)('0'+(r[o+1+i]&15))).append((char)('0'+((r[o+1+i]&255)>>4)));
            if((r[o+1]&8)==0)s.setLength(s.length()-1);
            return usable(s.toString())?s.toString():null;
        } catch(IndexOutOfBoundsException e) { return null; }
    }

    /** APN, address and P-CSCF of Activate Default EPS Bearer Context Request, or null. */
    static Pdn pdn(byte[] r,int d,int n) {
        try {
            int end=d+n,o=d+3;
            if((r[d]&15)!=2||(r[d+2]&255)!=0xc1)return null;
            Pdn p=new Pdn();
            p.ebi=(r[d]&255)>>4;
            p.qci=r[o+1]&255;
            o+=1+(r[o]&255);
            p.apn=apn(r,o+1,r[o]&255,end);
            o+=1+(r[o]&255);
            p.ip=address(r,o+1,r[o]&255,end);
            o+=1+(r[o]&255);
            while(o+1<end) {
                int iei=r[o]&255;
                if(iei>=0x80) { o++;continue; }
                if(iei==0x58||iei==0x32) { o+=2;continue; }
                boolean wide=iei>=0x78;
                int len=wide?(r[o+1]&255)<<8|r[o+2]&255:r[o+1]&255,v=o+(wide?3:2);
                if(v+len>end)break;
                if(iei==0x27||iei==0x7b)for(int i=v+1;i+3<=v+len;) { // protocol configuration options, 24.008 10.5.6.3
                    int id=(r[i]&255)<<8|r[i+1]&255,l=r[i+2]&255;
                    if(i+3+l>v+len)break;
                    if((id==0x000c&&l==4||id==0x0001&&l==16)&&!blank(r,i+3,l))p.pcscf.add(host(r,i+3,l));
                    i+=3+l;
                }
                o=v+len;
            }
            return p;
        } catch(IndexOutOfBoundsException|java.net.UnknownHostException e) { return null; }
    }
    private static String host(byte[] r,int o,int len) throws java.net.UnknownHostException {
        return InetAddress.getByAddress(java.util.Arrays.copyOfRange(r,o,o+len)).getHostAddress().replaceFirst("(^|:)0(:0)+(:|$)","::");
    }
    /** Labels joined by dots, without the operator part mncXXX.mccXXX.gprs. */
    private static String apn(byte[] r,int o,int len,int end) {
        List<String> labels=new ArrayList<>();
        for(int stop=Math.min(end,o+len);o<stop;) {
            int l=r[o]&255;
            if(l==0||o+1+l>stop)return null;
            StringBuilder s=new StringBuilder();
            for(int i=1;i<=l;i++)s.append(r[o+i]>32&&r[o+i]<127?(char)r[o+i]:'?');
            labels.add(s.toString());o+=1+l;
        }
        String s=String.join(".",labels);
        return s.isEmpty()?null:s.replaceFirst("(?i)\\.mnc[0-9]{3}\\.mcc[0-9]{3}\\.gprs$","");
    }
    /** 24.301 9.9.4.9: IPv6 comes as an interface identifier only; the prefix is given later by the router. */
    private static String address(byte[] r,int o,int len,int end) throws java.net.UnknownHostException {
        if(len<5||o+len>end)return null;
        int type=r[o]&7;
        if(type==1)return blank(r,o+1,4)?null:host(r,o+1,4);
        if(type!=2&&type!=3||len<(type==2?9:13))return null;
        StringBuilder s=new StringBuilder("IPv6 …");
        for(int i=0;i<8;i+=2)s.append(i==0?"":":").append(Integer.toHexString((r[o+1+i]&255)<<8|r[o+2+i]&255));
        String six=blank(r,o+1,8)?null:s.toString(),four=type==2||blank(r,o+9,4)?null:host(r,o+9,4);
        return six==null?four:four==null?six:four+" · "+six;
    }

    /** "Row: 0 _id=5, imsi=…" of the SIM table of Android. */
    static void siminfo(String text) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("_id=([0-9]+), imsi=([0-9]{6,15})\\b").matcher(text);
        while(m.find()) {
            int sub=Integer.parseInt(m.group(1));
            if(usable(m.group(2)))synchronized(NasIds.class) {
                Saved s=SAVED.get(sub);
                if(s==null)SAVED.put(sub,s=new Saved());
                synchronized(s) { if(!m.group(2).equals(s.imsi)) { s.imsi=m.group(2);changed=true; } }
            }
        }
    }
    /** One mobile connection as Android has it now. */
    static final class Net {
        int sub;
        boolean ims;
        String apn,ip;
        final List<String> pcscf=new ArrayList<>(),dns=new ArrayList<>();
        int mtu;
    }
    private static volatile List<Net> nets=java.util.Collections.emptyList();
    private static volatile long netsAt;
    private static final java.util.concurrent.atomic.AtomicBoolean READING=new java.util.concurrent.atomic.AtomicBoolean();

    private static List<String> addresses(String line,String name) {
        List<String> out=new ArrayList<>();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\b"+name+": \\[([^\\]]*)\\]").matcher(line);
        if(m.find())for(String a:m.group(1).split("[ ,]+")) {
            a=a.replaceFirst("^/","").replaceFirst("/[0-9]+$","");
            if(a.matches("[0-9a-fA-F:.]{3,45}")&&!a.toLowerCase(Locale.ROOT).startsWith("fe80")&&!a.equals("0.0.0.0"))out.add(a);
        }
        return out;
    }
    /** NetworkAgentInfo lines of "dumpsys connectivity": addresses, P-CSCF, capabilities and the subscription. */
    static List<Net> networks(String text) {
        List<Net> out=new ArrayList<>();
        for(String line:text.split("\n")) {
            if(!line.contains("NetworkAgentInfo{")||!line.contains("Transports: CELLULAR"))continue;
            java.util.regex.Matcher sub=java.util.regex.Pattern.compile("mSubId = ([0-9]+)").matcher(line),
                caps=java.util.regex.Pattern.compile("Capabilities: ([A-Z0-9_&]+)").matcher(line),
                apn=java.util.regex.Pattern.compile("\\bextra: ([A-Za-z0-9._-]+)").matcher(line);
            if(!sub.find()||!caps.find())continue;
            List<String> all=java.util.Arrays.asList(caps.group(1).split("&"));
            Net n=new Net();
            n.sub=Integer.parseInt(sub.group(1));n.ims=all.contains("IMS");
            if(!n.ims&&!all.contains("INTERNET"))continue;
            if(apn.find()&&!apn.group(1).equals("null"))n.apn=apn.group(1);
            List<String> ip=addresses(line,"LinkAddresses");
            if(!ip.isEmpty())n.ip=String.join(" · ",ip);
            n.pcscf.addAll(addresses(line,"PcscfAddresses"));
            n.dns.addAll(addresses(line,"DnsAddresses"));
            java.util.regex.Matcher mtu=java.util.regex.Pattern.compile("\\bMTU: ([0-9]{3,5})\\b").matcher(line);
            if(mtu.find())n.mtu=Integer.parseInt(mtu.group(1));
            out.add(n);
        }
        return out;
    }
    static void take(String text) { nets=networks(text);netsAt=System.nanoTime(); }
    /** Connection of the SIM in this slot from a dump of the last 90 seconds, or null. */
    static Net net(int slot,boolean ims) {
        int sub=UeProfile.SUBSCRIPTION.get(slot);
        if(sub<0||System.nanoTime()-netsAt>90_000_000_000L)return null;
        for(Net n:nets)if(n.sub==sub&&n.ims==ims)return n;
        return null;
    }
    /** Every 30 seconds of a capture, off its thread; nothing of the output is logged. */
    static void refresh() {
        if(netsAt!=0&&System.nanoTime()-netsAt<30_000_000_000L||!READING.compareAndSet(false,true))return;
        Thread t=new Thread(()->{
            try { take(ModemFilter.su("dumpsys connectivity | grep 'NetworkAgentInfo{' | grep CELLULAR",10,65536)); }
            catch(java.io.IOException|RuntimeException e) { netsAt=System.nanoTime();nets=java.util.Collections.emptyList(); }
            finally { READING.set(false); }
        },"networks");
        t.setDaemon(true);t.start();
    }

    /** The network asks for the IMSI only rarely; Android keeps it for root. Off the recording thread, its output is not logged. */
    static void readImsi() {
        Thread t=new Thread(()->{
            try { siminfo(ModemFilter.su("content query --uri content://telephony/siminfo --projection _id:imsi",10,8192)); }
            catch(java.io.IOException|RuntimeException e) { /* Then only from the air. */ }
        },"imsi");
        t.setDaemon(true);t.start();
    }

    static String date(long wallMs) { return " ↺ "+new java.text.SimpleDateFormat("dd.MM",Locale.ROOT).format(new java.util.Date(wallMs)); }
}
