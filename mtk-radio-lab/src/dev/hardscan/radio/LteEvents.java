package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * LTE procedures of each SIM under the event names NSG uses. Built only from decoded messages and MAC reports;
 * details hold cells, levels and times, never identities.
 */
final class LteEvents {
    static final int KEEP=200;
    /** RRC trace and ICD tell of the same procedure within this time. */
    private static final long SAME_MS=3000;

    static final class Event {
        final long at;
        final String name,clock,detail;
        Event(long at,String name,String clock,String detail) { this.at=at;this.name=name;this.clock=clock;this.detail=detail; }
    }
    private final List<ArrayDeque<Event>> list=java.util.Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT);
    private final String[] target=new String[2], carriers=new String[2], gap=new String[2];

    synchronized void add(long at,int slot,String name,String detail) {
        if(slot<0||slot>1)return;
        ArrayDeque<Event> a=list.get(slot);
        a.addFirst(new Event(at,name,clock.format(new java.util.Date()),detail==null?"":detail));
        while(a.size()>KEEP)a.removeLast();
    }
    /** Newest first. */
    synchronized List<Event> of(int slot) { return new ArrayList<>(list.get(slot)); }

    private synchronized boolean known(long at,int slot,String name,String end) {
        for(Event e:list.get(slot))if(e.name.equals(name)&&at-e.at<=SAME_MS&&at>=e.at&&e.detail.endsWith(end))return true;
        return false;
    }
    private static String cell(int earfcn,int pci) { return earfcn+(pci>=0?", "+pci:""); }

    void handoverStart(long at,int slot,int fromEarfcn,int fromPci,int earfcn,int pci) {
        String to=cell(earfcn,pci);
        if(!known(at,slot,"LTE_Handover_Attempt","-> "+to))add(at,slot,"LTE_Handover_Attempt",(fromEarfcn>=0?cell(fromEarfcn,fromPci):"?")+" -> "+to);
    }
    void handoverDone(long at,int slot,int earfcn,int pci) {
        String to="EARFCN: "+earfcn+", PCI: "+pci;
        if(!known(at,slot,"LTE_Handover_Complete",to))add(at,slot,"LTE_Handover_Complete",to);
    }

    /** Reconfiguration of one connection: target cell, SCells added or changed, measurement gap; null = not in it. */
    void reconfiguration(long at,int slot,int earfcn,int pci,int toEarfcn,int toPci,String scells,String newGap) {
        target[slot]=null;carriers[slot]=null;
        if(toPci>=0) {
            handoverStart(at,slot,earfcn,pci,toEarfcn,toPci);
            target[slot]=toEarfcn+"/"+toPci;
        }
        if(scells!=null) { add(at,slot,"LTE_CA_Init",scells);carriers[slot]=scells;turn(at,slot,scells); }
        if(newGap!=null&&!newGap.equals(gap[slot]))add(at,slot,"LTE_MeasGap_Setup",newGap);
        if(newGap!=null)gap[slot]=newGap;
    }
    private static final long TURN_MS=30000;
    private static final int TURNS=8;
    private final List<ArrayDeque<Object[]>> tried=java.util.Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>()); // {Long at, EARFCN, PCI}
    private final boolean[] turning=new boolean[2];
    private void turn(long at,int slot,String scells) {
        ArrayDeque<Object[]> a=tried.get(slot);
        for(String c:scells.split(" \\+ ")) { String[] p=c.split(", ");if(p.length==2)a.addLast(new Object[]{at,p[0],p[1]}); }
        String t=turns(slot,at);
        if(t!=null&&!turning[slot])add(at,slot,"LTE_CA_Cycling",t);
        turning[slot]=t!=null;
    }
    /** The base station adds SCells of one channel and takes them back again and again: "38000: 19 за 30 с · PCI 1, 2"; null when it does not. */
    synchronized String turns(int slot,long now) {
        ArrayDeque<Object[]> a=tried.get(slot);
        while(!a.isEmpty()&&(now-(Long)a.peekFirst()[0]>TURN_MS||now<(Long)a.peekFirst()[0]))a.removeFirst();
        java.util.Map<String,Integer> n=new java.util.TreeMap<>();
        for(Object[] x:a)n.merge((String)x[1],1,Integer::sum);
        for(java.util.Map.Entry<String,Integer> e:n.entrySet())if(e.getValue()>=TURNS) {
            java.util.Set<Integer> pci=new java.util.TreeSet<>();
            for(Object[] x:a)if(x[1].equals(e.getKey()))pci.add(Integer.parseInt((String)x[2]));
            return e.getKey()+": "+e.getValue()+" за 30 с · PCI "+pci.toString().replaceAll("[\\[\\]]","");
        }
        return null;
    }
    /** SCells of "+SCell1 1724/201 15 МГц … −SCell2 …" that are added, as "1724, 201"; null without one. */
    static String added(String json) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\+SCell[0-9] ([0-9]+)/([0-9]+)").matcher(json);
        StringBuilder t=new StringBuilder();
        while(m.find())t.append(t.length()==0?"":" + ").append(m.group(1)).append(", ").append(m.group(2));
        return t.length()==0?null:t.toString();
    }

    /** An RRC or NAS message by its name; cause: of a reject, or null. */
    void message(long at,int slot,String name,String cause) {
        String e=null,detail=cause;
        switch(name) {
            case "RRC Connection Request": e="LTE_RRC_Connection_Attempt";break;
            case "RRC Connection Setup Complete": e="LTE_RRC_Connection_Success";break;
            case "RRC Connection Reject": e="LTE_RRC_Connection_Reject";break;
            case "RRC Connection Release": e="LTE_RRC_Connection_Release";gap[slot]=null;break;
            case "RRC Connection Reestablishment Request": e="LTE_RRC_Reestablishment_Attempt";break;
            case "RRC Connection Reestablishment Complete": e="LTE_RRC_Reestablishment_Success";break;
            case "RRC Connection Reestablishment Reject": e="LTE_RRC_Reestablishment_Reject";break;
            case "RRC Connection Reconfiguration Complete":
                if(target[slot]!=null) {
                    String[] c=target[slot].split("/");
                    handoverDone(at,slot,Integer.parseInt(c[0]),Integer.parseInt(c[1]));
                }
                if(carriers[slot]!=null)add(at,slot,"LTE_CA_Success",carriers[slot]);
                target[slot]=carriers[slot]=null;
                return;
            case "Service Request": e="Service_Request";break;
            case "Extended Service Request": e="CSFB_Attempt";break;
            case "Attach Request": e="Attach_Attempt";break;
            case "Attach Accept": e="Attach_Accept";break;
            case "Attach Complete": e="Attach_Complete";break;
            case "Attach Reject": e="Attach_Reject";break;
            case "TAU Request": e="TAU_Attempt";break;
            case "TAU Accept": e="TAU_Accept";break;
            case "TAU Complete": e="TAU_Complete";break;
            case "TAU Reject": e="TAU_Reject";break;
            case "Service Reject": e="Service_Reject";break;
            case "Authentication Reject": case "Authentication Failure": case "Security Mode Reject": case "Security Mode Failure":
            case "PDN Disconnect Reject": case "Bearer Resource Allocation Reject": case "Bearer Resource Modification Reject": case "EMM Status": case "ESM Status":
                e=name.replace(' ','_');break;
            case "Activate Default EPS Bearer Reject": e="Default_Bearer_Reject";break;
            case "Activate Dedicated EPS Bearer Reject": e="Dedicated_Bearer_Reject";break;
            case "Modify EPS Bearer Reject": e="Bearer_Modification_Reject";break;
            case "PDN Connectivity Reject": e="PDN_Connectivity_Reject";break;
            case "Detach Request": e="Detach_Request";break;
            case "Activate Default EPS Bearer Request": e="Default_Bearer_Activation";break;
            case "Activate Dedicated EPS Bearer Request": e="Dedicated_Bearer_Activation";break;
            case "Deactivate EPS Bearer Request": e="Bearer_Deactivation";break;
            default: return;
        }
        add(at,slot,e,detail);
    }

    /** Main steps in 2G; NSG has no names of its own for them in the material at hand. */
    void gsm(long at,int slot,String name,String detail) { below4g(at,slot,name,detail,"GSM_"); }
    void dataMode(long at,int slot,String change) { add(at,slot,"UMTS_Data_Mode",change); }
    void umts(long at,int slot,String name,String detail) { below4g(at,slot,name,detail,"UMTS_"); }
    private void below4g(long at,int slot,String name,String detail,String net) {
        switch(name) {
            case "RRC Connection Request": case "RRC Connection Setup": case "RRC Connection Setup Complete": case "RRC Connection Reject": case "RRC Connection Release":
            case "Cell Update": case "Cell Update Confirm": case "URA Update": case "Active Set Update": case "Active Set Update Failure":
            case "Radio Bearer Setup": case "Radio Bearer Setup Failure": case "Radio Bearer Release": case "Radio Bearer Reconfiguration": case "Radio Bearer Reconfiguration Failure":
            case "Physical Channel Reconfiguration": case "Physical Channel Reconfiguration Failure": case "Transport Channel Reconfiguration": case "Security Mode Failure":
            case "Handover To UTRAN Complete": case "Handover From UTRAN Command GSM": case "Handover From UTRAN Command EUTRA": case "Handover From UTRAN Failure":
            case "Cell Change Order From UTRAN":
                if(net.equals("UMTS_"))add(at,slot,net+name.replace(' ','_'),detail);
                break;
            case "Assignment Command": case "Assignment Complete": case "Assignment Failure": case "Handover Command": case "Handover Complete": case "Handover Failure":
            case "Channel Release": case "Ciphering Mode Command": case "GPRS Suspension Request":
            case "GPRS Attach Request": case "GPRS Attach Accept": case "GPRS Attach Reject": case "Routing Area Update Request": case "Routing Area Update Accept":
            case "Routing Area Update Reject": case "Location Updating Request": case "Location Updating Accept": case "Location Updating Reject":
            case "CM Service Request": case "CM Service Reject": case "CM Service Abort": case "CM Re-establishment Request": case "Abort": case "IMSI Detach Indication":
            case "Authentication Reject": case "Authentication Failure": case "Authentication and Ciphering Reject": case "Authentication and Ciphering Failure":
            case "GPRS Detach Request": case "GPRS Service Reject": case "Activate Secondary PDP Context Reject": case "Modify PDP Context Reject": case "RR Status":
            case "MM Status": case "GMM Status": case "SM Status": case "Paging Response":
            case "Activate PDP Context Request": case "Activate PDP Context Accept": case "Activate PDP Context Reject": case "Deactivate PDP Context Request":
                add(at,slot,(name.startsWith("GPRS")?"":net)+name.replace(' ','_'),detail);break;
            default:
        }
    }

    private final java.util.List<java.util.Map<Integer,String>> conditions=new ArrayList<>(java.util.Arrays.asList(new java.util.HashMap<>(),new java.util.HashMap<>()));
    /** Measurement configuration of the modem: measId to "event|condition". */
    synchronized void conditions(int slot,java.util.Map<Integer,String> list) { if(slot==0||slot==1)conditions.set(slot,list); }
    private final java.util.Map<String,Long> reported=new java.util.HashMap<>();
    private static final java.util.regex.Pattern REPORT=java.util.regex.Pattern.compile("\"measId\":([0-9]+)(?:,\"event\":\"([AB][1-6])\")?.*?\"pcellRsrp\":(-?[0-9]+),\"pcellRsrq\":(-?[0-9.]+)");
    /**
     * Measurement report: as in NSG, the event is written when the phone reports it, with the condition of the network,
     * and not when the condition is set. Repeats of one measId within a second count once.
     */
    synchronized void report(long at,int slot,String json) {
        java.util.regex.Matcher m=REPORT.matcher(json);
        if(slot<0||slot>1||!m.find())return;
        String known=conditions.get(slot).get(Integer.parseInt(m.group(1))),event=m.group(2);
        if(known!=null&&event!=null&&!known.startsWith(event+"|"))known=null;
        if(event==null) { if(known==null)return;event=known.substring(0,known.indexOf('|')); }
        String key=slot+":"+m.group(1)+event;
        Long old=reported.get(key);
        if(old!=null&&at>=old&&at-old<1000)return;
        reported.put(key,at);
        add(at,slot,"ERRC_Meas_Event_"+event,known!=null?known.substring(known.indexOf('|')+1)+", Id: "+m.group(1)
            :"rsrp: "+m.group(3)+", rsrq: "+m.group(4)+", Id: "+m.group(1));
    }

    /** A finished random access of the MAC report, by its own stage times. */
    void access(long at,int slot,EmLteScan.Access a) {
        String why=EmLteScan.accessReason(a.reason);
        add(at,slot,"LTE_RACH_Attempt",why==null?null:why);
        add(at,slot,"LTE_RACH_Msg1",(a.preamble==RadioState.NONE?"":"preamble: "+a.preamble+", ")+"t: "+a.last+" ms");
        add(at,slot,"LTE_RACH_Msg2","t: "+a.rar+" ms");
        // Msg4 answers it; the report keeps no time of its own for Msg3.
        if(a.msg4!=RadioState.NONE)add(at,slot,"LTE_RACH_Msg3",null);
        if(a.msg4!=RadioState.NONE)add(at,slot,"LTE_RACH_Msg4","t: "+a.msg4+" ms");
        add(at,slot,"LTE_RACH_Attempt_OK","delay: "+a.delay+" ms");
    }
}
