package dev.hardscan.radio;

import java.util.*;

/**
 * Procedures of the signalling: each request with its answer, the time between them by the clock of the modem, refusals with
 * their cause and requests without an answer. Both SIMs, all networks. A request that was seen after its answer or an answer
 * whose request was before the recording counts for nothing.
 */
final class SignalFlow {
    static final int OK=0,FAIL=1,SILENT=2;
    private static final int KEEP=30;

    private static final class Kind {
        final String net,name;final Set<String> start,ok,fail;final long limit;boolean repeats;
        Kind repeated() { repeats=true;return this; }
        Kind(String net,String name,long limit,String start,String ok,String fail) { this.net=net;this.name=name;this.limit=limit;this.start=set(start);this.ok=set(ok);this.fail=set(fail); }
        private static Set<String> set(String s) { return s.isEmpty()?Collections.<String>emptySet():new HashSet<>(Arrays.asList(s.split("\\|"))); }
        /** Every few seconds under load: counted, but not written down one by one. */
        boolean frequent() { return start.contains("RRC Connection Reconfiguration")||start.contains("RRC Reconfiguration"); }
    }
    private static final Kind[] KINDS={
        // The answer of the network ends a connection request: the trace of some recordings has no «Complete» of the phone.
        // The limits are the longest guard timers of the standard for the request, with a reserve.
        new Kind("4G","RRC Connection",8000,"RRC Connection Request","RRC Connection Setup","RRC Connection Reject"),
        new Kind("4G","RRC Reestablishment",4000,"RRC Connection Reestablishment Request","RRC Connection Reestablishment Complete","RRC Connection Reestablishment Reject"),
        new Kind("4G","RRC Reconfiguration",3000,"RRC Connection Reconfiguration","RRC Connection Reconfiguration Complete","RRC Connection Reestablishment Request"),
        new Kind("4G","Handover (RRC)",3000,"Handover","RRC Connection Reconfiguration Complete","RRC Connection Reestablishment Request"),
        new Kind("4G","Security Mode (AS)",3000,"Security Mode Command","Security Mode Complete","Security Mode Failure"),
        new Kind("4G","UE Capability",3000,"UE Capability Enquiry","UE Capability Information",""),
        new Kind("EPS","Attach",16000,"Attach Request","Attach Accept","Attach Reject"),
        new Kind("EPS","TAU",16000,"TAU Request","TAU Accept","TAU Reject"),
        new Kind("EPS","Service Request",6000,"Service Request","Radio Bearers","Service Reject"),
        new Kind("EPS","CSFB",12000,"Extended Service Request","CS Fallback","Service Reject"),
        new Kind("EPS","Authentication",7000,"Authentication Request","Authentication Response","Authentication Failure|Authentication Reject"),
        new Kind("EPS","Security Mode (NAS)",7000,"Security Mode Command","Security Mode Complete","Security Mode Reject"),
        new Kind("EPS","PDN Connectivity",9000,"PDN Connectivity Request","Activate Default EPS Bearer Request","PDN Connectivity Reject"),
        new Kind("EPS","Default Bearer",9000,"Activate Default EPS Bearer Request","Activate Default EPS Bearer Accept","Activate Default EPS Bearer Reject"),
        new Kind("EPS","Dedicated Bearer",9000,"Activate Dedicated EPS Bearer Request","Activate Dedicated EPS Bearer Accept","Activate Dedicated EPS Bearer Reject"),
        new Kind("EPS","Bearer Modification",9000,"Modify EPS Bearer Request","Modify EPS Bearer Accept","Modify EPS Bearer Reject"),
        new Kind("EPS","Bearer Deactivation",9000,"Deactivate EPS Bearer Request","Deactivate EPS Bearer Accept",""),
        new Kind("EPS","PDN Disconnect",9000,"PDN Disconnect Request","Deactivate EPS Bearer Request","PDN Disconnect Reject"),
        new Kind("EPS","Bearer Resource",9000,"Bearer Resource Allocation Request|Bearer Resource Modification Request","Activate Dedicated EPS Bearer Request|Modify EPS Bearer Request|Deactivate EPS Bearer Request",
            "Bearer Resource Allocation Reject|Bearer Resource Modification Reject"),
        new Kind("EPS","Detach",16000,"Detach Request","Detach Accept",""),
        new Kind("EPS","Identity",7000,"Identity Request","Identity Response",""),
        new Kind("EPS","GUTI Reallocation",7000,"GUTI Reallocation Command","GUTI Reallocation Complete",""),
        new Kind("EPS","SMS",45000,"SMS RP-DATA","SMS RP-ACK","SMS RP-ERROR|SMS CP-ERROR"),
        new Kind("3G","RRC Connection",8000,"RRC Connection Request","RRC Connection Setup","RRC Connection Reject"),
        new Kind("3G","Cell Update",8000,"Cell Update","Cell Update Confirm","RRC Connection Release"),
        new Kind("3G","Radio Bearer Setup",6000,"Radio Bearer Setup","Radio Bearer Setup Complete","Radio Bearer Setup Failure"),
        new Kind("3G","Radio Bearer Reconfiguration",6000,"Radio Bearer Reconfiguration","Radio Bearer Reconfiguration Complete","Radio Bearer Reconfiguration Failure"),
        new Kind("3G","Radio Bearer Release",6000,"Radio Bearer Release","Radio Bearer Release Complete","Radio Bearer Release Failure"),
        new Kind("3G","Physical Channel Reconf.",6000,"Physical Channel Reconfiguration","Physical Channel Reconfiguration Complete","Physical Channel Reconfiguration Failure"),
        new Kind("3G","Transport Channel Reconf.",6000,"Transport Channel Reconfiguration","Transport Channel Reconfiguration Complete","Transport Channel Reconfiguration Failure"),
        new Kind("3G","Active Set Update",4000,"Active Set Update","Active Set Update Complete","Active Set Update Failure"),
        new Kind("3G","Security Mode",4000,"Security Mode Command","Security Mode Complete","Security Mode Failure"),
        // The phone repeats a channel request until it is answered: together they are one access.
        new Kind("2G","Channel Access",6000,"Channel Request","Immediate Assignment|Dedicated Channel","").repeated(),
        new Kind("2G","Packet Access",6000,"Packet Channel Request","Packet Assignment","").repeated(),
        new Kind("2G","Packet Resource",5000,"Packet Resource Request","Own Uplink Assignment",""),
        new Kind("2G","Ciphering",5000,"Ciphering Mode Command","Ciphering Mode Complete",""),
        new Kind("2G","Assignment",5000,"Assignment Command","Assignment Complete","Assignment Failure"),
        new Kind("2G","Handover",5000,"Handover Command","Handover Complete","Handover Failure"),
        new Kind("MM","Location Updating",21000,"Location Updating Request","Location Updating Accept","Location Updating Reject"),
        // The start of ciphering stands for the acceptance.
        new Kind("MM","CM Service",12000,"CM Service Request","CM Service Accept|Security Started","CM Service Reject"),
        new Kind("MM","Paging Response",12000,"Paging Response","Security Started",""),
        new Kind("MM","GPRS Attach",16000,"GPRS Attach Request","GPRS Attach Accept","GPRS Attach Reject"),
        new Kind("MM","Routing Area Update",16000,"Routing Area Update Request","Routing Area Update Accept","Routing Area Update Reject"),
        new Kind("MM","Authentication",7000,"Authentication Request|Authentication and Ciphering Request","Authentication Response|Authentication and Ciphering Response",
            "Authentication Failure|Authentication and Ciphering Failure|Authentication Reject|Authentication and Ciphering Reject"),
        new Kind("MM","PDP Context Activation",31000,"Activate PDP Context Request","Activate PDP Context Accept","Activate PDP Context Reject"),
        new Kind("MM","PDP Context Modification",16000,"Modify PDP Context Request","Modify PDP Context Accept","Modify PDP Context Reject"),
        new Kind("MM","PDP Context Deactivation",16000,"Deactivate PDP Context Request","Deactivate PDP Context Accept",""),
        new Kind("MM","GPRS Detach",16000,"GPRS Detach Request","GPRS Detach Accept",""),
        new Kind("MM","GPRS Service",12000,"GPRS Service Request","GPRS Service Accept|Security Started","GPRS Service Reject"),
        new Kind("MM","Call Re-establishment",12000,"CM Re-establishment Request","CM Service Accept|Security Started","CM Service Reject"),
        new Kind("MM","Identity",13000,"Identity Request|GMM Identity Request","Identity Response|GMM Identity Response",""),
        new Kind("MM","TMSI Reallocation",13000,"TMSI Reallocation Command|P-TMSI Reallocation Command","TMSI Reallocation Complete|P-TMSI Reallocation Complete",""),
        new Kind("MM","SMS",45000,"SMS RP-DATA","SMS RP-ACK","SMS RP-ERROR|SMS CP-ERROR"),
        new Kind("5G","RRC Setup",8000,"RRC Setup Request","RRC Setup","RRC Reject"),
        new Kind("5G","RRC Resume",8000,"RRC Resume Request","RRC Resume|RRC Setup","RRC Reject"),
        new Kind("5G","RRC Reconfiguration",3000,"RRC Reconfiguration","RRC Reconfiguration Complete","RRC Reestablishment Request"),
        new Kind("5G","RRC Reestablishment",4000,"RRC Reestablishment Request","RRC Reestablishment Complete",""),
        new Kind("5GS","Registration",16000,"Registration Request","Registration Accept","Registration Reject"),
        new Kind("5GS","Service Request",16000,"Service Request","Service Accept","Service Reject"),
        new Kind("5GS","PDU Session",17000,"PDU Session Establishment Request","PDU Session Establishment Accept","PDU Session Establishment Reject"),
        new Kind("5G","Security Mode",3000,"Security Mode Command","Security Mode Complete","Security Mode Failure"),
        new Kind("5G","UE Capability",3000,"UE Capability Enquiry","UE Capability Information",""),
        new Kind("5GS","Authentication",7000,"Authentication Request","Authentication Response","Authentication Failure|Authentication Reject"),
        new Kind("5GS","Security Mode",7000,"Security Mode Command","Security Mode Complete","Security Mode Reject"),
        new Kind("5GS","Identity",7000,"Identity Request","Identity Response",""),
        new Kind("5GS","Configuration Update",7000,"Configuration Update Command","Configuration Update Complete",""),
        new Kind("5GS","Deregistration",16000,"Deregistration Request (UE)|Deregistration Request (NW)","Deregistration Accept (UE)|Deregistration Accept (NW)",""),
        new Kind("5GS","PDU Session Modification",17000,"PDU Session Modification Request","PDU Session Modification Command","PDU Session Modification Reject"),
        new Kind("5GS","PDU Session Release",17000,"PDU Session Release Request","PDU Session Release Command","PDU Session Release Reject")};

    /** One line of the page. */
    static final class Row {
        String net,name,cause;int ok,fail,silent;double average,longest,last;
        int all() { return ok+fail+silent; }
    }
    static final class Done { String net,name,clock,cause;int result;double ms;long at; }
    static final class View { final List<Row> rows=new ArrayList<>();final List<Done> last=new ArrayList<>(); }
    private static final class Sum { double open=-1,again,total,longest,last;int ok,fail,silent;String cause; }

    /** Every procedure as the page writes it. */
    static List<String> names() { List<String> l=new ArrayList<>();for(Kind k:KINDS)l.add(k.net+" · "+k.name);return l; }
    private final Sum[][] sums=new Sum[2][KINDS.length];
    private final List<ArrayDeque<Done>> done=Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final StringBuilder journal=new StringBuilder();
    private final java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT);

    /** ms: any clock that runs evenly. */
    synchronized void message(int slot,String net,String name,double ms,String cause,long nowMs) {
        if(slot<0||slot>1)return;
        for(int i=0;i<KINDS.length;i++) {
            Kind k=KINDS[i];
            Sum s=sums[slot][i];
            // Any message shows that the time for the answer is over.
            if(s!=null&&s.open>=0&&ms-s.open>k.limit)end(slot,i,SILENT,ms-s.open,null,nowMs);
            if(!k.net.equals(net))continue;
            if(s!=null&&s.open>=0) {
                if(ms<s.open-1000)s.open=-1; // The modem has started its clock anew.
                else if(k.ok.contains(name))end(slot,i,OK,Math.max(0,ms-s.open),null,nowMs);
                else if(k.fail.contains(name))end(slot,i,FAIL,Math.max(0,ms-s.open),cause!=null?cause:name,nowMs);
            }
            if(!k.start.contains(name))continue;
            if(s==null)s=sums[slot][i]=new Sum();
            if(s.open>=0) {
                // The same request in two layers of the trace, or a repeat without an answer. Reconfigurations may overlap.
                if(ms-s.open<100||k.frequent()||k.repeats&&ms-s.again<3000) { s.again=ms;continue; }
                end(slot,i,SILENT,ms-s.open,null,nowMs);
            }
            s.open=s.again=ms;
        }
    }
    /** ms: since the request. */
    private void end(int slot,int i,int result,double ms,String cause,long nowMs) {
        Sum s=sums[slot][i];Kind k=KINDS[i];
        s.open=-1;
        if(result==SILENT&&k.frequent())return; // One lost line of the trace among hundreds is not a failure.
        if(result==OK) { s.ok++;s.total+=ms;s.last=ms;s.longest=Math.max(s.longest,ms); }
        else if(result==FAIL) { s.fail++;s.cause=cause; }
        else s.silent++;
        if(result==OK&&k.frequent())return;
        Done d=new Done();d.net=k.net;d.name=k.name;d.result=result;d.ms=ms;d.cause=cause;d.at=System.currentTimeMillis()-Math.round(ms);d.clock=clock.format(new Date(d.at));
        // By the time of the request: that one stayed without an answer is known only later.
        ArrayDeque<Done> q=done.get(slot),newer=new ArrayDeque<>();
        while(!q.isEmpty()&&q.peekFirst().at>d.at)newer.push(q.removeFirst());
        q.addFirst(d);while(!newer.isEmpty())q.addFirst(newer.pop());
        if(q.size()>KEEP)q.removeLast();
        fresh.get(slot).add(d);if(fresh.get(slot).size()>1000)fresh.get(slot).remove(0);
        journal.append("{\"source\":\"%SRC%.signal_procedure\",\"sim\":").append(slot+1).append(",\"net\":\"").append(k.net).append("\",\"name\":\"").append(k.name)
            .append("\",\"result\":\"").append(result==OK?"ok":result==FAIL?"fail":"silent").append('"');
        if(result!=SILENT)journal.append(",\"ms\":").append(Math.round(ms));
        if(cause!=null)journal.append(",\"cause\":\"").append(cause.replace("\\","").replace("\"","")).append('"');
        journal.append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    /** Finished since the last call, oldest first; for the report of the drive. */
    private final List<List<Done>> fresh=Arrays.asList(new ArrayList<>(),new ArrayList<>());
    synchronized List<Done> drain(int slot) { List<Done> l=new ArrayList<>(fresh.get(slot));fresh.get(slot).clear();return l; }
    synchronized String journal() { String s=journal.toString();journal.setLength(0);return s; }

    synchronized View view(int slot) {
        View v=new View();
        for(int i=0;i<KINDS.length;i++) {
            Sum s=sums[slot][i];
            if(s==null||s.ok+s.fail+s.silent==0)continue;
            Row r=new Row();
            r.net=KINDS[i].net;r.name=KINDS[i].name;r.ok=s.ok;r.fail=s.fail;r.silent=s.silent;r.cause=s.cause;
            r.average=s.ok==0?-1:s.total/s.ok;r.longest=s.longest;r.last=s.last;
            v.rows.add(r);
        }
        v.last.addAll(done.get(slot));
        return v;
    }

    /** The page, the same in every network; returns the new y. */
    static float draw(GraphPainter p,View v,float w,float d,float y) { return draw(p,v,null,w,d,y); }
    private static boolean of(String tech,String net) {
        switch(tech) {
            case "2G": return net.equals("2G")||net.equals("MM");
            case "3G": return net.equals("3G")||net.equals("MM");
            case "4G": return net.equals("4G")||net.equals("EPS");
            default: return !net.equals("2G")&&!net.equals("3G")&&!net.equals("MM");
        }
    }
    /** tech: the network of now, its procedures come first; null when unknown. */
    static float draw(GraphPainter p,View v,String tech,float w,float d,float y) {
        int dim=ExpertLte.DIM,text=ExpertLte.TEXT;
        y+=6*d;
        ExpertLte.text(p,d,v==null||v.rows.isEmpty()?"Процедур ещё не было":"С начала замера · время по часам модема",w/2,y+12*d,11,false,dim,GraphPainter.CENTER,w-16*d);
        y+=20*d;
        if(v==null)return y;
        List<Row> rows=v.rows;int own=0;
        if(tech!=null&&tech.matches("[2-5]G.*")) {
            String t=tech.substring(0,2);
            rows=new ArrayList<>();
            for(Row r:v.rows)if(of(t,r.net))rows.add(own++,r);else rows.add(r);
        }
        boolean split=own>0&&own<rows.size();
        for(int i=0;i<rows.size();i++) {
            Row r=rows.get(i);
            if(split&&(i==0||i==own)) { ExpertLte.text(p,d,i==0?"Сейчас · "+tech.substring(0,2):"Другие сети",8*d,y+14*d,13,false,dim,GraphPainter.LEFT,w-16*d);y+=20*d; }
            boolean bad=r.fail>0,quiet=r.silent>0;
            y=p.place("flow",r.net+r.name,y);
            p.rect(7*d,y+5*d,10*d,y+34*d,1*d,bad?ExpertLte.BAD:quiet?ExpertLte.WEAK:ExpertLte.GOOD);
            ExpertLte.text(p,d,r.net+" · "+r.name,16*d,y+16*d,14,false,text,GraphPainter.LEFT,w*.62f);
            ExpertLte.text(p,d,r.ok+" / "+r.all()+" · "+Math.round(100.*r.ok/r.all())+" %",w-8*d,y+16*d,14,false,bad?0xffff8a80:text,GraphPainter.RIGHT,w*.3f);
            StringBuilder t=new StringBuilder();
            if(r.ok>0)t.append("среднее ").append(time(r.average)).append(" · макс. ").append(time(r.longest)).append(" · последняя ").append(time(r.last));
            else t.append("успешных нет");
            ExpertLte.text(p,d,t.toString(),16*d,y+31*d,11,false,dim,GraphPainter.LEFT,w-24*d);
            y+=36*d;
            if(bad||quiet) {
                String s=(bad?"отказов "+r.fail:"")+(bad&&quiet?" · ":"")+(quiet?"без ответа "+r.silent:"")+(r.cause==null?"":" · "+r.cause);
                ExpertLte.text(p,d,s,16*d,y+9*d,11,false,bad?0xffff8a80:ExpertLte.WEAK,GraphPainter.LEFT,w-24*d);y+=14*d;
            }
            Relief.rule(p,6*d,w-6*d,y+1*d,.7f*d,ExpertLte.GRID);y+=2*d;
        }
        if(v.last.isEmpty())return y;
        y=p.place("title","Последние процедуры",y);
        y+=18*d;ExpertLte.text(p,d,"Последние процедуры",8*d,y,15,false,dim,GraphPainter.LEFT,w-16*d);y+=6*d;
        for(Done x:v.last) {
            ExpertLte.text(p,d,x.clock,8*d,y+15*d,11,false,dim,GraphPainter.LEFT,54*d);
            ExpertLte.text(p,d,x.net+" · "+x.name,64*d,y+15*d,13,false,text,GraphPainter.LEFT,w-142*d);
            ExpertLte.text(p,d,x.result==OK?time(x.ms):x.result==FAIL?"отказ":"без ответа",w-8*d,y+15*d,13,false,x.result==OK?ExpertLte.GOOD:x.result==FAIL?0xffff8a80:ExpertLte.WEAK,GraphPainter.RIGHT,66*d);
            y+=21*d;
        }
        return y;
    }
    private static String time(double ms) { return ms<10000?Math.round(ms)+" мс":String.format(Locale.ROOT,"%.1f с",ms/1000); }
}
