package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * RRC messages of 3G (TS 25.331) and the packet sessions of the NAS below (TS 24.008). The names come from the choice of the
 * message, the settings from the text tree of the message (assets/umts_rrc.bin). Identities stay out of the journal.
 */
final class UmtsRrc {
    static final int DL_CCCH=0x386,DL_DCCH=0x387,UL_CCCH=0x38c,UL_DCCH=0x38d,MIB=0x3e8,PCCH=0x3f2,SIB11=0x3f6;
    private static final int KEEP=200;

    static boolean accepts(int type) { return type==DL_CCCH||type==DL_DCCH||type==UL_CCCH||type==UL_DCCH||type==MIB||type==PCCH||type==SIB11; }
    static boolean uplink(int type) { return type==UL_CCCH||type==UL_DCCH; }
    static String channel(int type) {
        return type==DL_CCCH?"DL-CCCH":type==DL_DCCH?"DL-DCCH":type==UL_CCCH?"UL-CCCH":type==UL_DCCH?"UL-DCCH":type==MIB||type==SIB11?"BCCH":"PCCH";
    }
    private static final String[] DD={"Active Set Update","Assistance Data Delivery","Cell Change Order From UTRAN","Cell Update Confirm","Counter Check",
        "Downlink Direct Transfer","Handover From UTRAN Command GSM","Handover From UTRAN Command CDMA2000","Measurement Control","Paging Type 2",
        "Physical Channel Reconfiguration","Physical Shared Channel Allocation","Radio Bearer Reconfiguration","Radio Bearer Release","Radio Bearer Setup",
        "RRC Connection Release","Security Mode Command","Signalling Connection Release","Transport Channel Reconfiguration",
        "Transport Format Combination Control","UE Capability Enquiry","UE Capability Information Confirm","Uplink Physical Channel Control",
        "URA Update Confirm","UTRAN Mobility Information","Handover From UTRAN Command GERAN Iu","MBMS Modified Services Information",
        "ETWS Primary Notification","Handover From UTRAN Command EUTRA","UE Information Request"};
    private static final String[] UD={"Active Set Update Complete","Active Set Update Failure","Cell Change Order From UTRAN Failure","Counter Check Response",
        "Handover To UTRAN Complete","Initial Direct Transfer","Handover From UTRAN Failure","Measurement Control Failure","Measurement Report",
        "Physical Channel Reconfiguration Complete","Physical Channel Reconfiguration Failure","Radio Bearer Reconfiguration Complete",
        "Radio Bearer Reconfiguration Failure","Radio Bearer Release Complete","Radio Bearer Release Failure","Radio Bearer Setup Complete",
        "Radio Bearer Setup Failure","RRC Connection Release Complete","RRC Connection Setup Complete","RRC Status","Security Mode Complete",
        "Security Mode Failure","Signalling Connection Release Indication","Transport Channel Reconfiguration Complete",
        "Transport Channel Reconfiguration Failure","Transport Format Combination Control Failure","UE Capability Information","Uplink Direct Transfer",
        "UTRAN Mobility Information Confirm","UTRAN Mobility Information Failure","MBMS Modification Request","UL DCCH Extension"};
    private static final String[] DC={"Cell Update Confirm","RRC Connection Reject","RRC Connection Release","RRC Connection Setup","URA Update Confirm"};
    private static final String[] UC={"Cell Update","RRC Connection Request","URA Update"};

    static String name(int type,byte[] b) {
        if(type==MIB)return "Master Information Block";
        if(type==PCCH)return "Paging Type 1";
        if(type==SIB11)return "SIB11";
        String[] names=type==DL_DCCH?DD:type==UL_DCCH?UD:type==DL_CCCH?DC:UC;
        int bits=type==DL_CCCH?3:type==UL_CCCH?2:5,at=1;
        if(b.length>0&&(b[0]&128)!=0)at+=36; // Integrity check and its sequence number.
        if(at+bits>8*b.length)return "?";
        int i=0;
        for(int k=0;k<bits;k++,at++)i=i<<1|b[at>>3]>>7-(at&7)&1;
        return i<names.length?names[i]:channel(type)+" "+i;
    }

    static final class Session {
        int nsapi=-1;
        String apn,ip,mbr,gbr,state;
    }
    /** What the messages of one SIM have told; everything about the channel lives as long as the connection. */
    static final class State implements Cloneable {
        /** Of the last message that ordered a state. */
        String rrc,cause,cellUpdate,release,sfUl,sfDl,algorithm,step,tti,codes,harq,mac,grant,report;
        /** Set by the messages for HSPA and the dedicated channel. */
        String cqiCycle,cqiPower,deltas,scch,happy,bler,etfci;
        boolean hsdpa,hsupa,qam64,qam16Ul;
        double accessEcno=Double.NaN,reportRscp=Double.NaN,reportEcno=Double.NaN;
        int maxTx=RadioState.NONE;
        UmtsMeas meas=new UmtsMeas();
        State copy() { try { State s=(State)clone();s.meas=meas.copy();return s; } catch(CloneNotSupportedException e) { throw new AssertionError(e); } }
        void channel() { sfUl=sfDl=algorithm=step=tti=codes=harq=mac=grant=cqiCycle=cqiPower=deltas=scch=happy=bler=etfci=null;hsdpa=hsupa=qam64=qam16Ul=false;maxTx=RadioState.NONE;meas.clear(); }
    }
    private final State[] state={new State(),new State()};
    @SuppressWarnings("unchecked")
    private final ArrayDeque<LteSignal>[] signals=new ArrayDeque[]{new ArrayDeque<>(),new ArrayDeque<>()};
    @SuppressWarnings("unchecked")
    private final TreeMap<Integer,Session>[] sessions=new TreeMap[]{new TreeMap<>(),new TreeMap<>()};

    synchronized State state(int slot) { return state[slot].copy(); }
    synchronized void signal(int slot,LteSignal m) { signals[slot].addFirst(m);while(signals[slot].size()>KEEP)signals[slot].removeLast(); }
    synchronized List<LteSignal> signals(int slot) { return new ArrayList<>(signals[slot]); }
    synchronized List<Session> sessions(int slot) { return new ArrayList<>(sessions[slot].values()); }

    /** The short line of the message for the list, null without one. */
    synchronized String message(int slot,int type,String name,String tree) {
        State s=state[slot];
        if(type==MIB)s.meas.sib.clear(); // Read first on a new cell.
        if(tree==null||type==MIB||type==PCCH)return null;
        if(type==SIB11) { s.meas.sib11(tree);int n=s.meas.sib.list.size();return n>0?"соседей 3G: "+n:null; }
        String detail=null;
        if(type==UL_CCCH) {
            double e=ecno(find(tree,"cpich-Ec-N0"));
            if(!Double.isNaN(e))s.accessEcno=e;
            if(name.equals("RRC Connection Request")) { s.channel();s.release=null;detail=s.cause=find(tree,"establishmentCause"); }
            else if(name.equals("Cell Update"))detail=s.cellUpdate=find(tree,"cellUpdateCause");
            return detail;
        }
        if(name.equals("Measurement Report")) {
            double e=ecno(find(tree,"cpich-Ec-N0"));
            Integer r=number(find(tree,"cpich-RSCP")),psc=number(find(tree,"primaryScramblingCode"));
            String event=event(tree);
            if(psc!=null) { s.report=(event==null?"":event+" · ")+"PSC "+psc;s.reportEcno=e;s.reportRscp=r==null||r>91?Double.NaN:r-116; }
            return event!=null?event+(psc==null?"":" · PSC "+psc):psc==null?null:"PSC "+psc+(Double.isNaN(e)?"":" · Ec/N0 "+e+" dB");
        }
        if(uplink(type))return null;
        if(name.equals("RRC Connection Release")||name.equals("RRC Connection Reject")) {
            String c=find(tree,name.endsWith("Release")?"releaseCause":"rejectionCause");
            s.channel();s.rrc="IDLE";return s.release=c;
        }
        if(name.equals("Measurement Control")) {
            int n=count(tree,"primaryScramblingCode: ");
            String rule=s.meas.control(tree);
            return n==0?rule:(rule==null?"":rule+" · ")+"сот в сообщении: "+n;
        }
        s.meas.gaps(tree);
        Integer tx=number(find(tree,"maxAllowedUL-TX-Power"));if(tx!=null)s.maxTx=tx;
        String to=find(tree,"rrc-StateIndicator");
        if(to==null)return null;
        s.rrc=to.replace('-','_').toUpperCase(Locale.ROOT);
        if(!s.rrc.equals("CELL_DCH")) { s.channel();return "→ "+s.rrc; }
        String v=find(tree,"spreadingFactor");if(v!=null)s.sfUl=v.replace("sf","");
        v=match(tree,"sf-AndCodeNumber\\s+sf(\\d+): ");if(v!=null)s.sfDl=v;
        v=find(tree,"algorithm1");
        if(v!=null) { s.algorithm="1";s.step="0".equals(v)?"1 dB":"2 dB"; }
        else if(find(tree,"algorithm2")!=null) { s.algorithm="2";s.step="1 dB"; }
        if(tree.contains("dl-HSPDSCH-Information")||tree.contains("servingHSDSCH-RL-indicator: true"))s.hsdpa=true;
        if(tree.contains("ul-EDCH-Information")||tree.contains("servingEDCH-RL-indicator: true")) { s.hsupa=true; }
        if(tree.contains("notPresent"))s.sfUl=null; // Only the enhanced channel is left in the uplink.
        v=find(tree,"numberOfProcesses");if(v!=null)s.harq=v.replace("n","");
        if(tree.contains("mac-ehs"))s.mac="MAC-ehs"; else if(tree.contains("mac-hs"))s.mac="MAC-hs";
        if("true".equals(find(tree,"dl-64QAM-Configured")))s.qam64=true;
        v=match(tree,"\\be-dch[^\\n]*\\n(?:[^\\n]*\\n){0,6}?\\s*tti: tti(\\d+)");if(v!=null)s.tti=v+" ms";
        v=find(tree,"maxChannelisationCodes");if(v!=null)s.codes=v.replace("-and-"," + ").replaceAll("sf(\\d+)x(\\d+)","$2×SF$1").replace("sf","SF");
        v=match(tree,"servingGrant\\s+value: (\\d+)");if(v!=null)s.grant=v;
        v=find(tree,"feedback-cycle");if(v!=null)s.cqiCycle=v.replace("fc","")+" ms";
        Integer x=signed(find(tree,"measurementPowerOffset"));if(x!=null)s.cqiPower=RadioState.mhz(x/2.)+" dB";
        String hs=UmtsMeas.block(tree,"measurement-feedback-Info"),ul=UmtsMeas.block(tree,"ul-DPCH-PowerControlInfo");
        String ack=ul==null?null:find(ul,"deltaACK"),nack=ul==null?null:find(ul,"deltaNACK"),cqi=hs==null?null:find(hs,"deltaCQI");
        if(ack!=null&&nack!=null&&cqi!=null)s.deltas=ack+" / "+nack+" / "+cqi;
        v=match(tree,"hS-SCCHChannelisationCodeInfo: (\\d+)");if(v!=null)s.scch=v;
        v=find(tree,"happyBit-DelayCondition");if(v!=null)s.happy=v.replace("ms","")+" ms";
        v=find(tree,"e-TFCI-TableIndex");if(v!=null)s.etfci=v;
        if(tree.contains("ul-16QAM-Settings"))s.qam16Ul=true;
        v=target(tree);if(v!=null)s.bler=v;
        return "→ "+s.rrc+(s.hsdpa?" · HSDPA":"")+(s.hsupa?" · HSUPA":"");
    }

    /** Fields for the journal: no identities among them. */
    synchronized String json(int slot) {
        State s=state[slot];
        StringBuilder b=new StringBuilder();
        String[] all={"rrc",s.rrc,"establishment",s.cause,"cellUpdate",s.cellUpdate,"release",s.release,"sfUl",s.sfUl,"sfDl",s.sfDl,"harq",s.harq,"mac",s.mac,"edchTti",s.tti,"grant",s.grant,"cqiCycle",s.cqiCycle,"cqiPower",s.cqiPower,"blerTarget",s.bler,"compressed",s.meas.gapsText()};
        for(int i=0;i<all.length;i+=2)if(all[i+1]!=null)b.append(",\"").append(all[i]).append("\":\"").append(all[i+1]).append('"');
        return b.append(",\"hsdpa\":").append(s.hsdpa).append(",\"hsupa\":").append(s.hsupa).toString();
    }

    private static String event(String tree) { return match(tree,"\\be(?:vent)?([1-7][a-j])(?::|\\s|$)"); }
    private static double ecno(String v) { Integer n=number(v);return n==null||n>49?Double.NaN:n/2.-24.5; }
    /** Error rate the phone holds on the channels by asking for power: 10·log10 of it in tenths; several channels may differ. */
    private static String target(String tree) {
        java.util.TreeSet<Integer> all=new java.util.TreeSet<>();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("bler-QualityValue: (-?\\d{1,2})\\b").matcher(tree);
        while(m.find())all.add(-Integer.parseInt(m.group(1)));
        StringBuilder b=new StringBuilder();
        for(int v:all)b.append(b.length()==0?"":" / ").append(new java.math.BigDecimal(100*Math.pow(10,-v/10.)).round(new java.math.MathContext(1)).stripTrailingZeros().toPlainString()).append(" %");
        return b.length()==0?null:b.toString();
    }
    private static Integer signed(String v) { return v!=null&&v.matches("-?\\d{1,6}")?Integer.valueOf(v):null; }
    private static Integer number(String v) { return v!=null&&v.matches("\\d{1,6}")?Integer.valueOf(v):null; }
    private static int count(String s,String what) { int n=0;for(int i=-1;(i=s.indexOf(what,i+1))>=0;)n++;return n; }
    /** Value of the first field of this very name. */
    static String find(String tree,String field) {
        return match(tree,"(?:^|\\n)\\s*"+java.util.regex.Pattern.quote(field)+": ([^\\n]+)");
    }
    private static String match(String s,String form) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile(form).matcher(s);
        return m.find()?m.group(1):null;
    }

    /** Session management, the same in 2G and 3G; the APN and the address go to the screen only. */
    synchronized void session(int slot,byte[] b) {
        if(b.length<3||(b[0]&15)!=10)return;
        int ti=b[0]>>4&7,type=b[1]&255; // The side that opened it is in the highest bit.
        try {
            if(type==0x41) {
                Session s=new Session();
                s.nsapi=b[2]&15;s.state="Requested";
                int o=4+1+(b[4]&255);o+=1+(b[o]&255); // LLC SAPI, QoS, address.
                int a=tlv(b,o,0x28);
                if(a>=0)s.apn=apn(b,a);
                sessions[slot].put(ti,s);
            } else if(type==0x42) {
                Session s=sessions[slot].computeIfAbsent(ti,k->new Session());
                s.state="Active";
                qos(s,b,4,b[3]&255);
                int a=tlv(b,4+(b[3]&255)+1,0x2b);
                if(a>=0&&(b[a]&255)>=6&&(b[a+1]&15)==1&&(b[a+2]&255)==0x21)s.ip=(b[a+3]&255)+"."+(b[a+4]&255)+"."+(b[a+5]&255)+"."+(b[a+6]&255);
            } else if(type==0x43||type==0x47)sessions[slot].remove(ti);
        } catch(ArrayIndexOutOfBoundsException e) { /* A cut message tells nothing. */ }
    }
    /** Index of the length byte of an optional element, −1 without it. */
    private static int tlv(byte[] b,int o,int id) {
        while(o+1<b.length) {
            if((b[o]&255)==id)return o+1;
            o+=(b[o]&128)!=0?1:2+(b[o+1]&255);
        }
        return -1;
    }
    private static String apn(byte[] b,int at) { return label(b,at+1,b[at]&255); }
    /** Name of labels: 4 test 3 lab. */
    static String label(byte[] b,int from,int length) {
        StringBuilder t=new StringBuilder();
        for(int o=from,end=from+length;o<end;) {
            int n=b[o++]&255;
            if(n==0||o+n>end)return null;
            if(t.length()>0)t.append('.');
            for(int i=0;i<n;i++,o++) { if(b[o]<=32||b[o]>=127)return null;t.append((char)b[o]); }
        }
        return t.length()==0?null:t.toString();
    }
    /** TS 24.008 10.5.6.5; octet 3 of the element is the first byte here. */
    static void qos(Session s,byte[] b,int o,int n) {
        if(n<11)return;
        s.mbr=speed(b,o,n,6,12)+" / "+speed(b,o,n,5,14);
        s.gbr=speed(b,o,n,10,13)+" / "+speed(b,o,n,9,15);
    }
    private static String speed(byte[] b,int o,int n,int at,int more) {
        int v=b[o+at]&255,x=n>more?b[o+more]&255:0;
        if(v==0||v==255)return "-";
        int k=x>0&&x<=74?8600+100*x:x>74&&x<=186?16000+1000*(x-74):x>186&&x<=250?128000+2000*(x-186):v<64?v:v<128?64+8*(v-64):576+64*(v-128);
        return k<1000?k+" kbps":RadioState.mhz(k/1000.)+" Mbps";
    }
}
