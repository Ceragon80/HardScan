package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * All the elements of a NAS message (TS 24.301, TS 24.008) as text for the details on the screen; never for the journal.
 * Which elements a message has: assets/nas.txt, tools/nas_schema.py. An element without a reading of its own is shown in bytes.
 * IMEI, telephone numbers, texts of SMS, passwords and answers of authentication are named only.
 */
final class NasTree {
    static volatile NasTree shared;
    private static final class Element { char kind;int tag,octets;String name; }
    private final Map<String,Element[]> messages=new HashMap<>();

    NasTree(InputStream in) throws IOException {
        try(BufferedReader r=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))) {
            for(String l;(l=r.readLine())!=null;) {
                String[] p=l.split("\\|"),h=p[0].split(" ");
                List<Element> list=new ArrayList<>();
                for(int i=1;i<p.length;i++) {
                    if(p[i].isEmpty())continue;
                    String[] f=p[i].split(",");
                    Element e=new Element();e.kind=f[0].charAt(0);e.tag=Integer.parseInt(f[1],16);e.octets=Integer.parseInt(f[2]);e.name=f[3];list.add(e);
                }
                String key=h[0]+h[1]+h[2];
                messages.put(key,list.toArray(new Element[0]));
            }
        }
        if(messages.size()<100)throw new IOException("nas.txt");
    }

    /** null: not a NAS message that is known here. */
    String text(boolean uplink,byte[] b) { StringBuilder t=new StringBuilder();return message(t,uplink,b,0,b.length,"",0)?t.toString():null; }

    private boolean message(StringBuilder t,boolean up,byte[] b,int o,int end,String pad,int depth) {
        if(end-o<2||depth>3)return false;
        int pd=b[o]&15,high=(b[o]&255)>>4;
        String layer;int type,at;
        if(pd==7) {
            if(high==12) {
                if(end-o<4)return false;
                t.append(pad).append("KSI: ").append((b[o+1]&255)>>5).append("\n").append(pad).append("Sequence Number (short): ").append(b[o+1]&31).append('\n');
                return true;
            }
            if(high>4)return false;
            if(high>0) {
                if(end-o<8)return false;
                t.append(pad).append("Security Header: ").append(new String[]{"","integrity protected","integrity protected and ciphered","integrity protected, new context","integrity protected and ciphered, new context"}[high])
                    .append('\n').append(pad).append("Sequence Number: ").append(b[o+5]&255).append('\n');
                int in=b[o+6]&15;
                if(in==7&&(b[o+6]&255)>>4==0||in==2)return message(t,up,b,o+6,end,pad,depth+1)||t.append(pad).append("дальше зашифровано\n").length()>0;
                t.append(pad).append("дальше зашифровано\n");return true;
            }
            layer="EMM";type=b[o+1]&255;at=o+2;
        } else if(pd==2) {
            if(end-o<3)return false;
            layer="ESM";type=b[o+2]&255;at=o+3;
            t.append(pad).append("EPS Bearer Id: ").append(high).append('\n').append(pad).append("Transaction Id: ").append(b[o+1]&255).append('\n');
        } else if(pd==8) { layer="GMM";type=b[o+1]&255;at=o+2; }
        else if(pd==5) { layer="MM";type=b[o+1]&63;at=o+2; }
        else if(pd==10) { layer="SM";type=b[o+1]&255;at=o+2;t.append(pad).append("Transaction Id: ").append(high&7).append('\n'); }
        else return false;
        String key=layer+(layer.equals("EMM")||layer.equals("GMM")?up?"ul":"dl":"*")+Integer.toHexString(type);
        Element[] list=messages.get(key);
        if(list==null)return false;
        int half=0,k=0;
        for(;k<list.length;k++) {
            Element e=list[k];
            if("HftLE".indexOf(e.kind)>=0)break;
            if(at>=end)return cut(t,pad);
            if(e.kind=='h') {
                int v=half==0?(b[at]&255)>>4:b[at]&15;
                if(!e.name.equals("-"))line(t,pad,e.name,half(e.name,v));
                half^=1;if(half==0)at++;
                continue;
            }
            int n=e.kind=='v'?e.octets:e.kind=='l'?b[at++]&255:at+1<end?(b[at]&255)<<8|b[at+1]&255:end;
            if(e.kind=='e')at+=2;
            if(at+n>end)return cut(t,pad);
            value(t,up,e.name,b,at,n,pad,depth,layer);at+=n;
        }
        while(at<end) {
            int tag=b[at]&255;
            Element e=null;
            for(int i=k;i<list.length&&e==null;i++) { Element x=list[i];if(x.kind=='H'?tag>=0x80&&tag>>4==(x.tag>15?x.tag>>4:x.tag):x.tag==tag)e=x; }
            // TS 24.007 11.2.4: the tag itself says how long an unknown element is.
            char kind=e!=null?e.kind:(tag&0x80)!=0?'H':(tag&0x78)==0x78&&!layer.endsWith("MM")||(tag&0x78)==0x78&&layer.equals("EMM")?'E':'L';
            String name=e!=null?e.name:String.format("IEI 0x%02X",tag);
            at++;
            if(kind=='H') { line(t,pad,name,half(name,tag&15));continue; }
            if(kind=='f') { line(t,pad,name,"есть");continue; }
            if(kind!='t'&&at>=end||kind=='E'&&at+1>=end)return cut(t,pad);
            int n=kind=='t'?e.octets:kind=='L'?b[at++]&255:(b[at]&255)<<8|b[at+1]&255;
            if(kind=='E')at+=2;
            if(at+n>end)return cut(t,pad);
            value(t,up,name,b,at,n,pad,depth,layer);at+=n;
        }
        return true;
    }
    private static boolean cut(StringBuilder t,String pad) { t.append(pad).append("дальше не разобрано\n");return true; }
    private static void line(StringBuilder t,String pad,String name,String v) { t.append(pad).append(name).append(": ").append(v).append('\n'); }
    private static String pick(int v,String... all) { return v<all.length&&all[v]!=null?all[v]+" ("+v+")":Integer.toString(v); }

    private static String half(String name,int v) {
        switch(name) {
            case "EPS Attach Type": return pick(v&7,null,"EPS attach","combined EPS/IMSI attach",null,null,null,"emergency");
            case "EPS Attach Result": return pick(v&7,null,"EPS only","combined EPS/IMSI");
            case "EPS Update Type": return pick(v&7,"TA updating","combined TA/LA updating","combined TA/LA updating with IMSI attach","periodic updating")+((v&8)!=0?", active flag":"");
            case "EPS Update Result": return pick(v&7,"TA updated","combined TA/LA updated",null,null,"TA updated, ISR","combined TA/LA updated, ISR");
            case "EPS Detach Type": return pick(v&7,null,"EPS detach (вниз: re-attach required)","IMSI detach (вниз: re-attach not required)","combined EPS/IMSI detach (вниз: IMSI detach)")+((v&8)!=0?", switch off":"");
            case "Service Type": return pick(v,"MO CSFB","MT CSFB","MO CSFB emergency",null,null,null,null,null,"packet services");
            case "CSFB Response": return pick(v&7,"rejected by the UE","accepted by the UE");
            case "Additional Update Type": return (v&1)!=0?"SMS only":"no additional information";
            case "Additional Update Result": return pick(v&3,"no additional information","CSFB not preferred","SMS only");
            case "NAS KSI": case "CKSN": case "GPRS CKSN": return (v&7)==7?"нет ключа (7)":v+"";
            case "Identity Type": return pick(v&7,null,"IMSI","IMEI","IMEISV","TMSI");
            case "Request Type": return pick(v&7,null,"initial request","handover","unused","emergency");
            case "PDN Type": return pick(v&7,null,"IPv4","IPv6","IPv4v6",null,"non IP");
            case "Attach Type": return pick(v&7,null,"GPRS attach",null,"combined GPRS/IMSI attach","emergency");
            case "Attach Result": return pick(v&7,null,"GPRS only",null,"combined GPRS/IMSI");
            case "Update Type": return pick(v&7,"RA updating","combined RA/LA updating","combined RA/LA updating with IMSI attach","periodic updating")+((v&8)!=0?", follow-on":"");
            case "Update Result": return pick(v&7,"RA updated","combined RA/LA updated",null,null,"RA updated, ISR","combined RA/LA updated, ISR");
            case "Location Update Type": return pick(v&3,"normal","periodic","IMSI attach")+((v&8)!=0?", follow-on":"");
            case "Service": return pick(v,null,"MO call","emergency call",null,"SMS",null,null,null,"supplementary service");
            case "TMSI Status": return (v&1)!=0?"valid TMSI":"no valid TMSI";
            case "Connection Type": return v+"";
            default: return v+"";
        }
    }

    private void value(StringBuilder t,boolean up,String name,byte[] b,int o,int n,String pad,int depth,String layer) {
        String v=null;
        try {
            if(name.equals("ESM Message Container")) {
                line(t,pad,name,n+" байт");
                StringBuilder in=new StringBuilder();
                t.append(message(in,up,b,o,o+n,pad+"  ",depth+1)?pad+"  "+OtaScan.session(b[o+2]&255)+"\n"+in:pad+"  "+hex(b,o,n)+"\n");
                return;
            }
            if(name.endsWith("Protocol Configuration Options")) { line(t,pad,name,n+" байт");options(t,b,o,o+n,pad+"  ",up);return; }
            if(name.startsWith("Traffic Flow")) { line(t,pad,name,n+" байт");filters(t,b,o,o+n,pad+"  ");return; }
            v=read(name,b,o,n,layer);
        } catch(IndexOutOfBoundsException e) { v=null; }
        line(t,pad,name,v!=null?v:n==0?"пусто":hex(b,o,n));
    }

    private static int u8(byte[] b,int o) { return b[o]&255; }
    private static int u16(byte[] b,int o) { return u8(b,o)<<8|u8(b,o+1); }
    private static String hex(byte[] b,int o,int n) { StringBuilder t=new StringBuilder();for(int i=0;i<n;i++)t.append(i==0?"":" ").append(String.format("%02X",b[o+i]&255));return t.toString(); }

    private static String read(String name,byte[] b,int o,int n,String layer) {
        switch(name) {
            case "EPS Mobile Identity": case "GUTI": case "Additional GUTI": case "Old GUTI":
                if((b[o]&7)==6&&n>=11)return "GUTI "+GsmMm.plmn(b,o+1)+" · MME "+u16(b,o+4)+"/"+u8(b,o+6)+" · M-TMSI "+hex(b,o+7,4).replace(" ","");
                return identity(b,o,n,(b[o]&7)==3?2:b[o]&7);
            case "Mobile Identity": case "MS Identity": case "Additional Id": case "Allocated P-TMSI": case "P-TMSI": case "IMEISV": return identity(b,o,n,b[o]&7);
            case "TAI List": return areas(b,o,o+n);
            case "Old TAI": return GsmMm.plmn(b,o)+" TAC "+u16(b,o+3);
            case "LAI": case "Old LAI": return GsmMm.plmn(b,o)+" LAC "+u16(b,o+3);
            case "RAI": case "Old RAI": case "Additional RAI": return GsmMm.plmn(b,o)+" LAC "+u16(b,o+3)+" RAC "+u8(b,o+5);
            case "T3412": case "T3402": case "T3423": case "T3324": case "T3346": case "T3302": case "T3319": case "T3323": case "T3442": case "T3448":
            case "Periodic RA Update Timer": case "Negotiated READY Timer": case "Request READY Timer": return GsmMm.timerText(u8(b,o));
            case "T3412 Extended": case "T3312 Extended": case "T3396": case "T3447": case "Back Off Timer": return LteNas.timer3(u8(b,o));
            case "EMM Cause": case "GMM Cause": case "Reject Cause": return OtaScan.mobilityCause(u8(b,o));
            case "ESM Cause": case "SM Cause": return sessionCause(u8(b,o));
            case "Equivalent PLMN List": { StringBuilder t=new StringBuilder();for(int i=0;i+3<=n;i+=3)t.append(i==0?"":", ").append(GsmMm.plmn(b,o+i));return t.toString(); }
            case "Emergency Number List": {
                StringBuilder t=new StringBuilder();
                for(int p=o;p<o+n;p+=1+u8(b,p)) {
                    t.append(t.length()==0?"":", ");
                    for(int i=0;i<u8(b,p)-1;i++) { int x=u8(b,p+2+i);t.append(x&15);if(x>>4<10)t.append(x>>4); }
                }
                return t.toString();
            }
            case "UE Network Capability": case "UE Security Capability":
                return "шифрование "+bits(u8(b,o),8,"EEA",0)+" · целостность "+bits(u8(b,o+1),8,"EIA",0)
                    +(n>=4&&u8(b,o+2)!=0?" · 3G "+bits(u8(b,o+2),8,"UEA",0)+(((u8(b,o+3)&127)==0)?"":" "+bits(u8(b,o+3)&127,7,"UIA",1)):"")
                    +(n>=5&&name.startsWith("UE N")?((u8(b,o+4)&8)!=0?" · LPP":"")+((u8(b,o+4)&1)!=0?" · NF":"")+((u8(b,o+4)&2)!=0?" · SRVCC 1x":""):"")
                    +(n>=7&&name.startsWith("UE N")&&(u8(b,o+6)&0x20)!=0?" · N1 mode (5G)":"")+(n>=7&&name.startsWith("UE N")&&(u8(b,o+6)&0x10)!=0?" · DCNR (EN-DC)":"");
            case "NAS Security Algorithms": return "шифрование EEA"+(u8(b,o)>>4&7)+" · целостность EIA"+(u8(b,o)&7);
            case "EPS Network Feature Support": {
                int x=u8(b,o);
                return "IMS VoPS "+yes(x&1)+" · emergency "+yes(x&2)+" · LCS "+yes(x&4)+(n>1?" · 5G "+((u8(b,o+1)&64)!=0?"ограничено (RestrictDCNR)":"не ограничено"):"");
            }
            case "Voice Domain Preference": return pick(u8(b,o)&3,"CS voice only","IMS PS voice only","CS voice preferred, IMS PS secondary","IMS PS voice preferred, CS secondary")+((u8(b,o)&4)!=0?" · data centric":" · voice centric");
            case "DRX Parameter": { int x=u8(b,o+1)>>4;return "SPLIT PG "+u8(b,o)+" · цикл DRX для S1 "+(x==0?"не задан телефоном":x>=6&&x<=9?"T="+(32<<x-6)+" кадров":x+""); }
            case "Full Network Name": case "Short Network Name": return "«"+LteNas.name(b,o,n)+"»";
            case "Local Time Zone": return zone(u8(b,o));
            case "Universal Time And Time Zone": {
                int[] v=new int[6];for(int i=0;i<6;i++)v[i]=(b[o+i]&15)*10+(u8(b,o+i)>>4);
                return String.format(Locale.ROOT,"20%02d-%02d-%02d %02d:%02d:%02d UTC, ",v[0],v[1],v[2],v[3],v[4],v[5])+zone(u8(b,o+6));
            }
            case "DL Saving Time": return "+"+(b[o]&3)+" ч";
            case "EPS QoS": {
                String t="QCI "+u8(b,o)+" ("+LteNas.qciName(u8(b,o))+")";
                if(n>=5)t+=" · MBR DL/UL "+pair(b,o,n,2,1,6,5)+" · GBR DL/UL "+pair(b,o,n,4,3,8,7);
                return t;
            }
            case "APN AMBR": return "DL/UL "+LteNas.ambrText(new long[]{LteNas.ambrRate(u8(b,o),n>2?u8(b,o+2):0,n>4?u8(b,o+4):0),LteNas.ambrRate(u8(b,o+1),n>3?u8(b,o+3):0,n>5?u8(b,o+5):0)});
            case "QoS": { if(n<11)return null;UmtsRrc.Session s=new UmtsRrc.Session();UmtsRrc.qos(s,b,o,n);return "класс "+pick(u8(b,o+3)>>5,"по подписке","conversational","streaming","interactive","background")+" · MBR DL/UL "+s.mbr+" · GBR DL/UL "+s.gbr; }
            case "APN": { String a=UmtsRrc.label(b,o,n);return a; }
            case "PDN Address": {
                int k=b[o]&7;
                return k==1?"IPv4 "+ip(b,o+1,4):k==2?"IPv6 …"+ip(b,o+1,8):k==3?"IPv4v6 "+ip(b,o+9,4)+" · …"+ip(b,o+1,8):null;
            }
            case "PDP Address": return n<2?null:u8(b,o+1)==0x21?"IPv4 "+(n>=6?ip(b,o+2,4):"назначит сеть"):u8(b,o+1)==0x57?"IPv6 "+(n>=18?ip(b,o+2,16):"назначит сеть"):u8(b,o+1)==0x8d?"IPv4v6 "+(n>=6?ip(b,o+2,4):"назначит сеть"):null;
            case "EPS Bearer Context Status": case "PDP Context Status": {
                StringBuilder t=new StringBuilder();int x=u8(b,o)|u8(b,o+1)<<8;
                for(int i=0;i<16;i++)if((x>>i&1)!=0)t.append(t.length()==0?"":", ").append(i);
                return t.length()==0?"активных нет":"активны "+t;
            }
            case "NAS Message Container": return "SMS, "+n+" байт";
            case "NSAPI": case "LLC SAPI": case "Linked NSAPI": return n==1?(b[o]&15)+"":null;
            case "RAND": case "AUTN": case "AUTS": case "RES": case "RES Extended": case "MAC": return n+" байт";
            case "Calling Number": return "скрыт";
            case "MS Classmark 1": case "MS Classmark 2": return "ревизия "+(u8(b,o)>>5&3)+" · A5/1 "+((u8(b,o)&8)==0?"есть":"нет")+(n>=3?" · A5/2 "+yes(u8(b,o+2)&1)+" · A5/3 "+yes(u8(b,o+2)&2):"")+" · класс мощности "+((u8(b,o)&7)+1);
            default: return null;
        }
    }
    private static String yes(int v) { return v!=0?"да":"нет"; }
    private static String ip(byte[] b,int o,int n) {
        if(n==4)return u8(b,o)+"."+u8(b,o+1)+"."+u8(b,o+2)+"."+u8(b,o+3);
        StringBuilder t=new StringBuilder();for(int i=0;i<n;i+=2)t.append(i==0?"":":").append(Integer.toHexString(u16(b,o+i)));return t.toString();
    }
    private static String pair(byte[] b,int o,int n,int dl,int ul,int dlx,int ulx) {
        long d=LteNas.ambrRate(u8(b,o+dl),n>dlx?u8(b,o+dlx):0,0),u=LteNas.ambrRate(u8(b,o+ul),n>ulx?u8(b,o+ulx):0,0);
        return LteNas.ambrText(new long[]{Math.max(0,d),Math.max(0,u)});
    }
    private static String zone(int v) { return String.format(Locale.ROOT,"пояс %s%.2f ч",(v&8)!=0?"−":"+",((v&7)*10+(v>>4))/4.); }
    private static String bits(int v,int n,String name,int from) {
        StringBuilder t=new StringBuilder();
        for(int i=0;i<n;i++)if((v>>n-1-i&1)!=0)t.append(t.length()==0?name:"/").append(i+from);
        return t.length()==0?name+" нет":t.toString();
    }
    private static String identity(byte[] b,int o,int n,int type) {
        if(type==4&&n>=5)return "TMSI "+hex(b,o+1,4).replace(" ","");
        if(type==2||type==3)return "IMEI (скрыт)";
        if(type!=1)return type==0?"нет":null;
        StringBuilder t=new StringBuilder("IMSI ").append(u8(b,o)>>4);
        for(int i=1;i<n;i++) { t.append(b[o+i]&15);if(u8(b,o+i)>>4<10)t.append(u8(b,o+i)>>4); }
        return t.toString();
    }
    private static String areas(byte[] b,int p,int end) {
        StringBuilder t=new StringBuilder();
        while(p<end) {
            int type=b[p]>>5&3,k=(b[p]&31)+1;p++;
            if(t.length()>0)t.append("; ");
            if(type==0) { t.append(GsmMm.plmn(b,p)).append(" TAC ");p+=3;for(int i=0;i<k;i++,p+=2)t.append(i==0?"":", ").append(u16(b,p)); }
            else if(type==1) { int a=u16(b,p+3);t.append(GsmMm.plmn(b,p)).append(" TAC ").append(a).append(k>1?"…"+(a+k-1):"");p+=5; }
            else for(int i=0;i<k;i++,p+=5)t.append(i==0?"":", ").append(GsmMm.plmn(b,p)).append(" TAC ").append(u16(b,p+3));
        }
        return t.toString();
    }

    /** TS 24.008 10.5.6.3: protocols and containers. */
    private static void options(StringBuilder t,byte[] b,int o,int end,String pad,boolean up) {
        for(int p=o+1;p+3<=end;) {
            int id=u16(b,p),n=u8(b,p+2);p+=3;
            if(p+n>end) { cut(t,pad);return; }
            String name,v=null;
            switch(id) {
                case 0x8021: name="IPCP (адреса DNS)";v=ipcp(b,p,n);break;
                case 0xc021: name="LCP";break;
                case 0xc023: name="PAP";v="логин и пароль скрыты";break;
                case 0xc223: name="CHAP";v="логин и пароль скрыты";break;
                case 0x01: name="P-CSCF IPv6";v=!up&&n==16?ip(b,p,16):null;break;
                case 0x02: name="IM CN Subsystem Signalling Flag";break;
                case 0x03: name="DNS IPv6";v=!up&&n==16?ip(b,p,16):null;break;
                case 0x04: name="Policy Control Rejection Code";break;
                case 0x05: name="Bearer Control Mode";v=!up&&n==1?pick(u8(b,p),null,"MS only","MS/NW"):null;break;
                case 0x0a: name="IP Address Allocation Via NAS";break;
                case 0x0b: name="IP Address Allocation Via DHCPv4";break;
                case 0x0c: name="P-CSCF IPv4";v=!up&&n==4?ip(b,p,4):null;break;
                case 0x0d: name="DNS IPv4";v=!up&&n==4?ip(b,p,4):null;break;
                case 0x0e: name="MSISDN";v=up?null:"скрыт";break;
                case 0x10: name="IPv4 Link MTU";v=!up&&n==2?u16(b,p)+"":null;break;
                case 0x11: name="Local Address In TFT";break;
                case 0x12: name="P-CSCF Re-selection";break;
                case 0x1a: name="PDU Session Id";v=n==1?u8(b,p)+"":null;break;
                case 0x1c: name="Session-AMBR";break;
                case 0x23: name="QoS Rules, 2 Octets";break;
                case 0x24: name="QoS Flow Descriptions, 2 Octets";break;
                default: name=String.format("0x%04X",id);
            }
            line(t,pad,name,v!=null?v:n==0?"запрос / есть":hex(b,p,n));
            p+=n;
        }
    }
    private static String ipcp(byte[] b,int o,int n) {
        if(n<4)return null;
        StringBuilder t=new StringBuilder(pick(u8(b,o),null,"request","ack","nak","reject"));
        for(int p=o+4;p+2<=o+n&&u8(b,p+1)>=2;p+=u8(b,p+1))
            if((u8(b,p)==129||u8(b,p)==131)&&p+6<=o+n)t.append(u8(b,p)==129?" · DNS1 ":" · DNS2 ").append(ip(b,p+2,4));
        return t.toString();
    }

    /** TS 24.008 10.5.6.12. */
    private static void filters(StringBuilder t,byte[] b,int o,int end,String pad) {
        int op=u8(b,o)>>5,count=b[o]&15,p=o+1;
        line(t,pad,"Операция",pick(op,"spare","create new TFT","delete existing TFT","add packet filters","replace packet filters","delete packet filters","no operation")+" · фильтров "+count);
        for(int i=0;i<count&&p<end;i++) {
            if(op==5) { line(t,pad,"Фильтр",(b[p++]&15)+"");continue; }
            int id=u8(b,p),stop=p+3+u8(b,p+2);
            if(stop>end) { cut(t,pad);return; }
            StringBuilder v=new StringBuilder(new String[]{"pre-Rel-7","DL","UL","DL+UL"}[id>>4&3]).append(" · приоритет ").append(u8(b,p+1));
            p+=3;
            while(p<stop) {
                int c=u8(b,p++),n;String s;
                switch(c) {
                    case 0x10: case 0x11: n=8;s=(c==0x10?"remote ":"local ")+ip(b,p,4)+"/"+Integer.bitCount(u16(b,p+4)<<16|u16(b,p+6));break;
                    case 0x20: n=32;s="remote "+ip(b,p,16);break;
                    case 0x21: case 0x23: n=17;s=(c==0x21?"remote ":"local ")+ip(b,p,16)+"/"+u8(b,p+16);break;
                    case 0x30: n=1;s=u8(b,p)==17?"UDP":u8(b,p)==6?"TCP":u8(b,p)==1?"ICMP":"протокол "+u8(b,p);break;
                    case 0x40: n=2;s="local port "+u16(b,p);break;
                    case 0x41: n=4;s="local ports "+u16(b,p)+"–"+u16(b,p+2);break;
                    case 0x50: n=2;s="remote port "+u16(b,p);break;
                    case 0x51: n=4;s="remote ports "+u16(b,p)+"–"+u16(b,p+2);break;
                    case 0x60: n=4;s="SPI";break;
                    case 0x70: n=2;s="ToS "+hex(b,p,2);break;
                    case 0x80: n=3;s="flow label";break;
                    default: n=stop-p;s=String.format("0x%02X",c);
                }
                v.append(" · ").append(s);p+=n;
            }
            p=stop;
            line(t,pad,"Фильтр "+(id&15),v.toString());
        }
    }

    /** TS 24.301 9.9.4.4 and TS 24.008 10.5.6.6. */
    static String sessionCause(int c) { String s=SESSION.get(c);return "#"+c+(s==null?"":" "+s); }
    private static final Map<Integer,String> SESSION=new HashMap<>();
    static {
        Object[] v={8,"запрещено оператором",26,"нехватка ресурсов",27,"APN неизвестен или отсутствует",28,"тип PDN неизвестен",29,"ошибка аутентификации пользователя",
            30,"отказ S-GW/P-GW",31,"отказ без указания причины",32,"услуга не поддерживается",33,"услуга не подключена у абонента",34,"услуга временно недоступна",
            35,"PTI уже используется",36,"обычное отключение",37,"QoS не принят",38,"сбой сети",39,"нужна повторная активация",41,"ошибка в TFT",42,"ошибка синтаксиса TFT",
            43,"неверный EPS bearer",44,"ошибка в фильтрах пакетов",45,"ошибка синтаксиса фильтров",46,"уже есть bearer без TFT",47,"PTI не совпал",49,"последнее PDN отключать нельзя",
            50,"разрешён только IPv4",51,"разрешён только IPv6",52,"разрешён один адрес на bearer",53,"нет данных ESM",54,"соединения PDN нет",55,"несколько PDN на один APN не разрешены",
            56,"коллизия с запросом сети",57,"разрешён только IPv4v6",59,"QCI не поддерживается",60,"обработка bearer не поддерживается",65,"достигнут предел числа bearer",
            66,"APN недоступен в этой сети и RAT",81,"неверный PTI",95,"неверное сообщение",96,"неверный обязательный элемент",97,"неизвестный тип сообщения",98,"сообщение не к месту",
            99,"неизвестный элемент",100,"ошибка условного элемента",101,"сообщение не к состоянию",111,"ошибка протокола",112,"APN несовместим с контекстом"};
        for(int i=0;i<v.length;i+=2)SESSION.put((Integer)v[i],(String)v[i+1]);
    }
}
