package dev.hardscan.radio;

import java.util.*;

/**
 * Calls over IMS as their SIP messages tell: ICD 0x2000 (version 2), one record a message, with the clock of the modem.
 * The start line and the user agent hold numbers and are never read; the Call-ID is for the screen only. The quality of
 * the voice is counted from the numbers and the times of the RTP packets themselves (0x2224), see docs/volte-286.md.
 */
final class ImsCall {
    private static final int KEEP=5,LINES=40,SIZE=1429;
    private static final String[] METHOD={"REGISTER","INVITE","REFER","UPDATE","CANCEL","MESSAGE","ACK","BYE","OPTIONS","SUBSCRIBE","NOTIFY","PUBLISH","INFO","PRACK"};
    private static final int INVITE=1,CANCEL=4,ACK=6,BYE=7;

    static final class Message { double at;boolean up;int method,code; String name() { return code==0?METHOD[method]:code+" "+phrase(code,method); } }

    /** Packets of one direction, seen by the phone. */
    static final class Stream {
        int packets,lost,late,silence,pauses;double jitter,worstJitter,longest;
        private int last=-1;private long stamp;private double at;
        Stream copy() { Stream s=new Stream();s.packets=packets;s.lost=lost;s.late=late;s.silence=silence;s.pauses=pauses;s.jitter=jitter;s.worstJitter=worstJitter;s.longest=longest;return s; }

        /** clock: ticks of the RTP time in one ms. */
        void packet(int number,long time,double ms,int clock,boolean quiet) {
            packets++;if(quiet)silence++;
            if(last>=0) {
                int step=(number-last)&0xffff;
                if(step==0)return;
                if(step>0x8000) { if(0x10000-step<100) { late++;if(lost>0)lost--;return; } }   // An old number: late, not lost.
                else if(step<=500) {
                    lost+=step-1;
                    double pause=ms-at,sent=((time-stamp)&0xffffffffL)/(double)clock;
                    // The sender keeps silent for 160 ms and more: only what goes over its own pace is a pause.
                    if(sent<60000) {
                        jitter+=(Math.abs(pause-sent)-jitter)/16;
                        if(packets>16)worstJitter=Math.max(worstJitter,jitter);
                        if(pause-sent>longest)longest=pause-sent;
                        if(pause-sent>100)pauses++;
                    }
                }
            }
            last=number;stamp=time;at=ms;
        }
        double loss() { return packets+lost==0?0:100.0*lost/(packets+lost); }
    }

    static final class Call {
        double start=-1,trying=-1,progress=-1,ringing=-1,answer=-1,end=-1;
        boolean incoming,over,byPhone;int code,cause=-1,rat;
        String id="",clock="";
        private boolean told;
        final List<Message> lines=new ArrayList<>();
        /** Downlink, uplink. */
        final Stream[] voice={new Stream(),new Stream()};
        Call copy() {
            Call c=new Call();c.start=start;c.trying=trying;c.progress=progress;c.ringing=ringing;c.answer=answer;c.end=end;c.incoming=incoming;c.over=over;c.byPhone=byPhone;
            c.code=code;c.cause=cause;c.rat=rat;c.id=id;c.clock=clock;c.lines.addAll(lines);for(int i=0;i<2;i++)c.voice[i]=voice[i].copy();
            return c;
        }
        String net() { return rat==0?"VoLTE":rat==1?"VoNR":rat==2?"VoWiFi":"IMS"; }
        double span(double a,double b) { return a<0||b<a?-1:b-a; }
        String outcome() {
            if(!over)return answer>=0?"идёт разговор":ringing>=0?"гудки":"соединение";
            if(answer>=0)return byPhone?"завершил этот телефон":"завершила другая сторона или сеть";
            return code>=400&&code!=487?"отказ "+code+" "+phrase(code,INVITE):"отменён до ответа";
        }
    }
    interface Signals { void add(int slot,LteSignal m); }
    Signals signals;
    LteEvents events;
    /** IP, UDP and RTP header of the last call, bytes; 0 unknown. */
    synchronized int header(int slot) { return header[slot]; }
    private final int[] header=new int[2];
    private final List<ArrayDeque<Call>> calls=Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT);
    private static final java.util.regex.Pattern CAUSE=java.util.regex.Pattern.compile("cause=\"?([0-9]{1,3})");

    static String phrase(int code,int method) {
        switch(code) {
            case 100: return "Trying";case 180: return "Ringing";case 181: return "Call Is Being Forwarded";case 183: return "Session Progress";case 200: return "OK · "+METHOD[method];
            case 401: return "Unauthorized";case 403: return "Forbidden";case 404: return "Not Found";case 408: return "Request Timeout";case 480: return "Temporarily Unavailable";
            case 486: return "Busy Here";case 487: return "Request Terminated";case 488: return "Not Acceptable Here";case 500: return "Server Internal Error";
            case 503: return "Service Unavailable";case 504: return "Server Time-out";case 580: return "Precondition Failure";case 603: return "Decline";
            default: return METHOD[method];
        }
    }
    private static int u16(byte[] r,int o) { return (r[o]&255)|(r[o+1]&255)<<8; }
    private static String text(byte[] r,int o,int n) {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<n&&r[o+i]!=0;i++) { int c=r[o+i]&255;if(c<32||c>126)break;b.append((char)c); }
        return b.toString();
    }

    /** b = first byte after the version, n = length of the body with it. */
    synchronized void message(int slot,byte[] r,int b,int n,double ms,long nowMs,StringBuilder log) {
        if(slot<0||slot>1||n<SIZE)return;
        int direction=r[b]&255,rat=r[b+1]&255,type=r[b+3]&255,method=r[b+4]&255,code=u16(r,b+5);
        if(direction>1||rat>3||type>1||method>=METHOD.length||type==1&&(code<100||code>699)||type==0&&code!=0)return;
        Message m=new Message();m.at=ms;m.up=direction==0;m.method=method;m.code=code;
        String id=text(r,b+647,128);
        // Only the kind of the address is taken from it.
        String from=text(r,b+519,64);if(!from.isEmpty())header[slot]=from.indexOf(':')>=0?60:40;
        java.util.regex.Matcher why=CAUSE.matcher(text(r,b+777,128));
        int cause=why.find()?Integer.parseInt(why.group(1)):-1;
        String shown=clock.format(new Date());
        if(signals!=null) {
            StringBuilder d=new StringBuilder("RAT: ").append(rat==0?"LTE":rat==1?"NR":rat==2?"Wi-Fi":"другая").append("\nCall-ID: ").append(id).append("\nCSeq: ").append(u16(r,b+775)).append(' ').append(METHOD[method]);
            String codec=codecs(text(r,b+1161,256));
            if(!codec.isEmpty())d.append("\nSDP: ").append(codec).append(u16(r,b+1421)>0?"\nb=AS: "+u16(r,b+1421)+" кбит/с":"");
            if(cause>=0)d.append("\nReason: причина ").append(cause);
            LteSignal s=new LteSignal("SIP "+m.name(),shown,m.up,LteSignal.SIP,-1,-1,cause>=0?"причина "+cause:codec.isEmpty()?null:codec,new byte[0]);
            s.own=d.append('\n').toString();signals.add(slot,s);
        }
        Call c=null;
        for(Call x:calls.get(slot))if(x.id.equals(id)&&ms>=x.start) { c=x;break; }
        if(c==null&&method==INVITE&&type==0&&!id.isEmpty()) {
            c=new Call();c.id=id;c.start=ms;c.incoming=!m.up;c.rat=rat;c.clock=shown.substring(0,8);
            ArrayDeque<Call> q=calls.get(slot);q.addFirst(c);if(q.size()>KEEP)q.removeLast();
            event(nowMs,slot,"Call_Setup",c.incoming?"входящий":"исходящий");
        }
        if(c!=null) {
            if(c.lines.size()<LINES)c.lines.add(m);
            if(!c.over)step(c,slot,m,cause,ms,nowMs);
        }
        log.append("{\"source\":\"%SRC%.ims_sip\",\"sim\":").append(slot+1).append(",\"uplink\":").append(m.up).append(",\"method\":\"").append(METHOD[method]).append('"');
        if(code>0)log.append(",\"status\":").append(code);
        if(cause>=0)log.append(",\"cause\":").append(cause);
        if(c!=null)log.append(",\"sinceInviteMs\":").append(Math.round(ms-c.start));
        log.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if(c!=null&&c.over&&!c.told) { c.told=true;summary(slot,c,nowMs,log); }
    }
    private void step(Call c,int slot,Message m,int cause,double ms,long nowMs) {
        if(m.method==INVITE&&c.answer<0) {
            if(m.code==100&&c.trying<0)c.trying=ms;
            else if(m.code==183&&c.progress<0)c.progress=ms;
            else if(m.code==180&&c.ringing<0) { c.ringing=ms;event(nowMs,slot,"Call_Ringing",time(ms-c.start)+" от INVITE"); }
            else if(m.code/100==2) { c.answer=ms;event(nowMs,slot,"Call_Connected",time(ms-c.start)+" от INVITE"); }
            else if(m.code>=300&&m.code!=401&&m.code!=407) { c.code=m.code;end(c,slot,m.up,cause,ms,nowMs,m.code==487?"Call_Cancelled":"Call_Setup_Fail",m.code+" "+phrase(m.code,INVITE)); }
        } else if(m.method==BYE&&m.code==0)end(c,slot,m.up,cause,ms,nowMs,"Call_End",m.up?"завершил этот телефон":"BYE от сети");
    }
    private void end(Call c,int slot,boolean up,int cause,double ms,long nowMs,String name,String detail) {
        c.over=true;c.end=ms;c.byPhone=up;c.cause=cause;
        event(nowMs,slot,name,detail+(cause>=0?" · причина "+cause:""));
    }
    private void event(long nowMs,int slot,String name,String detail) { if(events!=null)events.add(nowMs,slot,"IMS_"+name,detail); }
    private static void summary(int slot,Call c,long nowMs,StringBuilder log) {
        log.append("{\"source\":\"%SRC%.ims_call_analysis\",\"sim\":").append(slot+1).append(",\"technology\":\"").append(c.net()).append("\",\"incoming\":").append(c.incoming);
        put(log,"tryingMs",c.span(c.start,c.trying));put(log,"progressMs",c.span(c.start,c.progress));put(log,"ringingMs",c.span(c.start,c.ringing));put(log,"answerMs",c.span(c.start,c.answer));put(log,"endMs",c.span(c.start,c.end));
        if(c.code>0)log.append(",\"status\":").append(c.code);
        if(c.cause>=0)log.append(",\"cause\":").append(c.cause);
        log.append(",\"endedByPhone\":").append(c.byPhone);
        for(int i=0;i<2;i++) {
            Stream s=c.voice[i];if(s.packets==0)continue;
            log.append(i==0?",\"dl\":{":",\"ul\":{").append("\"packets\":").append(s.packets).append(",\"lost\":").append(s.lost).append(",\"late\":").append(s.late).append(",\"silence\":").append(s.silence);
            if(i==0)log.append(String.format(Locale.ROOT,",\"jitterMs\":%.1f,\"maxJitterMs\":%.1f,\"longestDelayMs\":%.0f,\"pauses\":%d",s.jitter,s.worstJitter,s.longest,s.pauses));
            log.append('}');
        }
        log.append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    private static void put(StringBuilder log,String name,double ms) { if(ms>=0)log.append(",\"").append(name).append("\":").append(Math.round(ms)); }

    /** A packet of the voice; way 0 downlink, 1 uplink. */
    synchronized void packet(int slot,int way,int number,long time,int kind,int length,double ms) {
        Call c=calls.get(slot).peekFirst();
        if(c==null||c.over||ms<c.start)return;
        // The RTP clock of AMR is 8 kHz, of AMR-WB and EVS 16 kHz. Frames of silence are 5–8 bytes in all of them.
        c.voice[way].packet(number,time,ms,kind==0?8:16,length>0&&length<=8);
    }
    synchronized List<Call> view(int slot) { List<Call> l=new ArrayList<>();for(Call c:calls.get(slot))l.add(c.copy());return l; }

    /** «127;3,105;42»: payload type; codec. */
    static String codecs(String list) {
        Set<String> l=new LinkedHashSet<>();
        for(String x:list.split(",")) {
            String[] p=x.trim().split(";");
            if(p.length!=2||!p[1].matches("[0-9]{1,2}"))continue;
            int k=Integer.parseInt(p[1]);
            l.add(k==1?"AMR":k==2?"AMR-WB":k==3?"EVS":k==4?"PCMA":k==5?"PCMU":k==21?"H263":k==22?"H264":k==23?"H265":k==31?"T140":k==41||k==42?"DTMF":"кодек "+k);
        }
        return String.join(", ",l);
    }

    // ---------- drawing ----------
    private static String time(double ms) { return ms<0?"—":ms<1000?Math.round(ms)+" мс":String.format(Locale.ROOT,"%.1f с",ms/1000); }
    private static float line(GraphPainter p,String name,String value,int color,float w,float d,float y) {
        ExpertLte.text(p,d,name,10*d,y+14*d,12,false,ExpertLte.DIM,GraphPainter.LEFT,.6f*w-14*d);
        ExpertLte.text(p,d,value,w-10*d,y+14*d,13,false,color,GraphPainter.RIGHT,.4f*w-10*d);
        return y+20*d;
    }
    private static float bar(GraphPainter p,String name,double ms,double most,int color,float w,float d,float y) {
        if(ms<0)return y;
        ExpertLte.text(p,d,name,10*d,y+14*d,12,false,ExpertLte.DIM,GraphPainter.LEFT,.5f*w-14*d);
        ExpertLte.bar(p,d,.52f*w,y+4*d,.28f*w,13*d,(float)Math.min(1,ms/most),color);
        ExpertLte.text(p,d,time(ms),w-10*d,y+14*d,13,false,ExpertLte.TEXT,GraphPainter.RIGHT,.17f*w);
        return y+21*d;
    }
    static float draw(GraphPainter p,List<Call> all,float w,float d,float y) {
        if(all==null||all.isEmpty())return y;
        Call c=all.get(0);
        y+=8*d;p.rect(6*d,y,w-6*d,y+42*d,4*d,ExpertLte.CARD);
        ExpertLte.text(p,d,"Ход звонка "+c.net(),14*d,y+17*d,14,false,ExpertLte.TEXT,GraphPainter.LEFT,w-84*d);
        ExpertLte.text(p,d,c.clock,w-14*d,y+17*d,12,false,ExpertLte.DIM,GraphPainter.RIGHT,60*d);
        ExpertLte.text(p,d,(c.incoming?"входящий · ":"исходящий · ")+c.outcome()+(c.cause>=0?" · причина "+c.cause:""),14*d,y+34*d,12,false,c.code>=400&&c.code!=487?0xffff8a80:ExpertLte.DIM,GraphPainter.LEFT,w-28*d);
        y+=48*d;
        double tried=c.trying>=0?c.trying:c.start,found=c.progress>=0?c.progress:tried;
        double[] v={c.span(c.start,c.trying),c.progress>=0?c.span(tried,c.progress):-1,c.span(found,c.ringing),c.ringing>=0?c.span(c.ringing,c.answer):-1};
        String[] names={"INVITE → сеть приняла","Поиск абонента","Согласование речи → гудки","Гудки → ответ"};
        double most=1;int worst=-1;
        for(int i=0;i<3;i++)if(v[i]>most) { most=v[i];worst=i; }
        for(int i=0;i<4;i++)y=bar(p,names[i],v[i],most,i==3?ExpertLte.DIM:i==worst?ExpertLte.WEAK:ExpertLte.GOOD,w,d,y);
        if(c.ringing>=0)y=line(p,"Всего до гудков",time(c.span(c.start,c.ringing)),ExpertLte.TEXT,w,d,y);
        if(c.answer>=0&&c.over)y=line(p,"Разговор",time(c.span(c.answer,c.end)),ExpertLte.TEXT,w,d,y);
        Stream dl=c.voice[0],ul=c.voice[1];
        if(dl.packets>0) {
            y=line(p,"Потеряно пакетов DL",String.format(Locale.ROOT,"%d из %d · %.2f %%",dl.lost,dl.packets+dl.lost,dl.loss()),dl.loss()>=1?ExpertLte.WEAK:ExpertLte.GOOD,w,d,y);
            y=line(p,"Джиттер прихода, сейчас / макс.",String.format(Locale.ROOT,"%.0f / %.0f мс",dl.jitter,dl.worstJitter),dl.worstJitter>=50?ExpertLte.WEAK:ExpertLte.GOOD,w,d,y);
            y=line(p,"Самая большая задержка пакета",Math.round(dl.longest)+" мс"+(dl.pauses>0?" · пауз "+dl.pauses:""),dl.pauses>0?ExpertLte.WEAK:ExpertLte.GOOD,w,d,y);
        }
        if(dl.packets>0||ul.packets>0)y=line(p,"Кадры тишины DL / UL",share(dl)+" / "+share(ul),ExpertLte.TEXT,w,d,y);
        y+=6*d;ExpertLte.text(p,d,"Обмен SIP",8*d,y+12*d,13,false,ExpertLte.DIM,GraphPainter.LEFT,w-16*d);y+=17*d;
        for(Message m:c.lines) {
            ExpertLte.text(p,d,String.format(Locale.ROOT,"%.3f",(m.at-c.start)/1000),58*d,y+14*d,11,false,ExpertLte.DIM,GraphPainter.RIGHT,52*d);
            ExpertLte.text(p,d,m.up?"↑":"↓",72*d,y+14*d,13,false,m.up?0xffffbc41:0xff249dcc,GraphPainter.CENTER,14*d);
            ExpertLte.text(p,d,m.name(),84*d,y+14*d,13,false,m.code>=400?0xffff8a80:ExpertLte.TEXT,GraphPainter.LEFT,w-94*d);
            y+=18*d;
        }
        for(int i=1;i<all.size();i++) {
            Call o=all.get(i);
            ExpertLte.text(p,d,o.clock+" · "+(o.incoming?"входящий":"исходящий")+" · до гудков "+time(o.span(o.start,o.ringing))+" · "+o.outcome(),10*d,y+15*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-20*d);
            y+=17*d;
        }
        return y+6*d;
    }
    private static String share(Stream s) { return s.packets==0?"—":Math.round(100.0*s.silence/s.packets)+" %"; }
}
