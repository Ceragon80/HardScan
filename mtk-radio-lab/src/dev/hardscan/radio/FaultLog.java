package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One card for every failure: what broke, on which cell, the levels and neighbours of the last ten seconds, the messages
 * around it and how the phone came back. Failures that follow one another are one card. Lives with the decoder, so the
 * cards are made also while the screen is off. No subscriber identities: names and causes of messages only.
 */
final class FaultLog {
    static final int NONE=RadioState.NONE;
    static final int DROP=0,HANDOVER=1,REJECT=2,CALL=3;
    static final String[] KINDS={"Обрыв","Хэндовер","Отказ сети","Вызов / IMS"};
    static final String[] SIGNS={"×","H","!","V"};
    static final int[] COLORS={0xffe5173f,0xfff57c00,0xff8e24aa,0xff1565c0};
    private static final long BEFORE=10000,AFTER=10000,LONGEST=30000;
    private static final int KEEP=50,LINES=60;

    /** A finished picture of a card; a card that goes on gets a new one with the same time and SIM. */
    static final class Fault {
        final long wallMs;final int slot,kind;final String title,clock,cell,levels,verdict,text;
        /** Place of the map; NaN without one. */
        double lat=Double.NaN,lon=Double.NaN;
        Fault(long wallMs,int slot,int kind,String title,String clock,String cell,String levels,String verdict,String text) {
            this.wallMs=wallMs;this.slot=slot;this.kind=kind;this.title=title;this.clock=clock;this.cell=cell;this.levels=levels;this.verdict=verdict;this.text=text;
        }
        String key() { return wallMs+"/"+slot; }
    }

    private static final class Near { String label;int level; }
    static final class Sample {
        long at;String tech="",cell="";int channel=NONE,pci=NONE,tx=NONE,phr=NONE;
        double level=Double.NaN,quality=Double.NaN,sinr=Double.NaN;
        final List<Near> near=new ArrayList<>();
    }
    private static final class Line { String clock,text;Line(String clock,String text) { this.clock=clock;this.text=text; } }
    private static final class Case {
        long at,last,wallMs;int kind;String clock,back;
        final Set<String> titles=new LinkedHashSet<>(),notes=new LinkedHashSet<>();
        boolean link,asked;long backAt;String moved;
        final List<Sample> before=new ArrayList<>();
        final List<Line> lines=new ArrayList<>();
        boolean core=true;
    }

    private final List<ArrayDeque<Sample>> samples=Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final List<ArrayDeque<Object[]>> trace=Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>()); // {Long seen, Line}
    private final Case[] open=new Case[2];
    private final LteEvents.Event[] lastEvent=new LteEvents.Event[2];
    private final LteSignal[] lastSignal=new LteSignal[2];
    private final List<LinkedHashMap<String,Fault>> done=Arrays.asList(new LinkedHashMap<>(),new LinkedHashMap<>());

    // ---------- which events are failures ----------
    /** Answers of a call or a registration that belong to its usual course: busy, cancelled, asked for a password. */
    private static final String USUAL="(401|407|412|42[0-3]|480|486|487|491|494|600|603|604)\\b.*";
    /** Kind of a failure, -1 for any other event. */
    static int kind(String name,String detail) {
        if(name.contains("Authentication")&&detail.startsWith("#21"))return -1; // The counters are matched and the network asks again.
        if(name.equals("LTE_Radio_Link_Failure"))return detail.equals("Handover failure")?HANDOVER:DROP;
        if(name.equals("VoLTE_Call_Failure"))return detail.matches(USUAL)?-1:CALL;
        if(name.equals("IMS_Registration_Failure"))return CALL;
        if(name.equals("UMTS_Cell_Update"))return detail.toLowerCase(Locale.ROOT).replaceAll("[^a-z]","").matches(".*(radiolinkfailure|rlcunrecoverableerror).*")?DROP:-1;
        if(name.equals("GSM_Channel_Release"))return detail.matches("#(1|2|3|4|8|9|10) .*")?DROP:-1;
        if(name.matches("NR_[MS]CG_Failure_Information"))return DROP;
        if(name.equals("GSM_Radio_Link_Timeout")||name.equals("GSM_Downlink_Signalling_Failure"))return DROP;
        if(name.equals("Detach_Request"))return detail.startsWith("#")?REJECT:-1; // Only the network names a cause.
        if(name.startsWith("UMTS_Handover_From_UTRAN")&&!name.endsWith("Failure"))return -1;
        if(name.contains("Handover")&&name.endsWith("_Failure"))return HANDOVER;
        return name.endsWith("_Reject")||name.endsWith("_Failure")?REJECT:-1;
    }
    /** The network core answered: the radio is not the cause. */
    private static boolean core(String name) {
        return name.matches("(Attach|Detach|TAU|Service|PDN|GPRS|IMS|VoLTE|SMS|Authentication|Security_Mode_Reject|(Default_|Dedicated_)?Bearer|NR_(Registration|Service|Authentication|Security|PDU)|(GSM|UMTS)_(Routing|Location|Activate|Modify|CM|Authentication))(_.*)?");
    }
    private static String title(String name,String detail) {
        String s;
        if(name.equals("LTE_Radio_Link_Failure"))s="Обрыв радиолинии (RLF)";
        else if(name.equals("LTE_Handover_Failure"))s="Хэндовер не удался";
        else if(name.equals("UMTS_Cell_Update"))s="Обрыв радиолинии 3G";
        else if(name.equals("GSM_Radio_Link_Timeout"))s="Обрыв радиолинии 2G";
        else if(name.equals("GSM_Downlink_Signalling_Failure"))s="Потеря соты 2G в ожидании";
        else if(name.equals("Detach_Request"))s="Сеть отключила телефон";
        else if(name.equals("GSM_Channel_Release"))s="Аварийное освобождение канала 2G";
        else {
            String n=name.replaceFirst("^LTE_","").replaceFirst("^GSM_","2G ").replaceFirst("^UMTS_","3G ").replaceFirst("^NR_","5G ");
            s=n.endsWith("_Reject")?"Отказ сети: "+n.substring(0,n.length()-7):"Сбой: "+n.replaceFirst("_Failure$","");
            s=s.replace('_',' ');
        }
        return detail.isEmpty()?s:s+" · "+detail;
    }
    /** Steps told by the messages themselves are not repeated as events. */
    private static boolean shown(LteEvents.Event e) {
        return kind(e.name,e.detail)>=0||e.name.matches("(LTE_(Handover|Radio|CA_|Cell_|RRC_Timer)|LTE_RACH_Attempt|ERRC_Meas|VoLTE|IMS|NR_|SIM_|GSM_|UMTS_).*");
    }
    private static boolean shown(LteSignal m) {
        return (m.tag().equals("LTE")||m.type==LteSignal.NAS)&&!m.name.matches("(MIB|SIB|SI |System Information|Paging).*");
    }

    // ---------- collecting ----------
    /** Once per snapshot of the modem; the events and messages come newest first. */
    synchronized List<List<Fault>> update(RadioState.Snap s) {
        for(int slot=0;slot<2;slot++) {
            // The clock of a new recording.
            Sample newest=samples.get(slot).peekLast();
            if(newest!=null&&s.nowMs<newest.at) { samples.get(slot).clear();trace.get(slot).clear();close(slot); }
            List<LteEvents.Event> events=fresh(s.expertEvents.events(slot),lastEvent[slot]);
            List<LteSignal> signals=fresh(s.expertEvents.signaling(slot),lastSignal[slot]);
            if(!events.isEmpty())lastEvent[slot]=events.get(events.size()-1);
            if(!signals.isEmpty())lastSignal[slot]=signals.get(signals.size()-1);
            List<Line> lines=new ArrayList<>();
            for(LteSignal m:signals)if(shown(m))lines.add(new Line(m.clock,(m.uplink?"↑ ":"↓ ")+m.name));
            for(LteEvents.Event e:events)if(shown(e))lines.add(new Line(e.clock,"· "+e.name+(e.detail.isEmpty()?"":" ("+e.detail+")")));
            lines.sort((a,b)->order(a.clock,b.clock));
            boolean changed=false;
            for(LteEvents.Event e:events) {
                Case c=open[slot];
                if(c!=null&&(e.at-c.last>AFTER||e.at-c.at>LONGEST)) { put(slot,c);close(slot);c=null; }
                int kind=kind(e.name,e.detail);
                if(kind>=0) {
                    if(c==null) {
                        c=open[slot]=new Case();
                        c.at=e.at;c.kind=kind;c.clock=e.clock;c.wallMs=System.currentTimeMillis()-Math.max(0,s.nowMs-e.at);
                        while(done.get(slot).containsKey(c.wallMs+"/"+slot))c.wallMs++; // The time is the key of a card.
                        for(Sample q:samples.get(slot))if(q.at<=e.at&&e.at-q.at<=BEFORE)c.before.add(q);
                        for(Object[] q:trace.get(slot))if(s.nowMs-(Long)q[0]<=BEFORE)c.lines.add((Line)q[1]);
                    }
                    c.last=e.at;c.titles.add(title(e.name,e.detail));c.asked=false;c.moved=null;c.core&=core(e.name);c.link|=kind<=HANDOVER&&!e.name.startsWith("NR_");
                    String why=Causes.explain(e.name,e.detail);if(why!=null)c.notes.add(why);c.back=null;changed=true;
                } else if(c!=null&&c.back==null) {
                    String how=e.name.equals("LTE_RRC_Reestablishment_Success")?"переустановление RRC":e.name.equals("LTE_RRC_Connection_Attempt")?"новое подключение 4G"
                        :e.name.equals("UMTS_RRC_Connection_Request")?"новое подключение 3G":e.name.equals("NR_RRC_Setup")?"новое подключение 5G":e.name.equals("LTE_Handover_Complete")?"хэндовер завершён":null;
                    if(how!=null&&!c.core) { c.back=how+" через "+seconds(e.at-c.last);c.backAt=e.at;c.asked=e.name.equals("LTE_Handover_Complete");changed=true; }
                }
            }
            Case c=open[slot];
            if(c!=null&&!lines.isEmpty()) { c.lines.addAll(lines);changed=true; }
            for(Line l:lines)trace.get(slot).addLast(new Object[]{s.nowMs,l});
            ArrayDeque<Object[]> t=trace.get(slot);
            while(t.size()>200||!t.isEmpty()&&s.nowMs-(Long)t.peekFirst()[0]>BEFORE)t.removeFirst();
            sample(s.sims[slot],slot,s.nowMs);
            if(c==null)continue;
            Sample now=samples.get(slot).peekLast();
            // A second later the cell on the screen is surely the new one. Only the first look counts: the phone goes on moving.
            if(c.link&&!c.asked&&c.back!=null&&now!=null&&now.at-c.backAt>=1000&&now.channel!=NONE&&now.pci!=NONE) { c.asked=true;c.moved=moved(c,s.expertEvents.events(slot),now);changed|=c.moved!=null; }
            if(changed)put(slot,c);
            if(s.nowMs-c.last>AFTER||s.nowMs-c.at>LONGEST)close(slot);
        }
        return Arrays.asList(list(0),list(1));
    }
    private void close(int slot) { open[slot]=null; }
    private List<Fault> list(int slot) { List<Fault> l=new ArrayList<>(done.get(slot).values());Collections.reverse(l);return l; }
    private void put(int slot,Case c) {
        LinkedHashMap<String,Fault> m=done.get(slot);
        Fault f=fault(slot,c);m.put(f.key(),f);
        if(m.size()>KEEP)m.remove(m.keySet().iterator().next());
    }
    /** What stands before the last seen one, oldest first. */
    private static <T> List<T> fresh(List<T> all,T last) {
        List<T> l=new ArrayList<>();
        for(T x:all) { if(x==last)break;l.add(x); }
        Collections.reverse(l);
        return l;
    }
    /** Longest time from the end of a handover to a drop that still speaks of the handover. TS 36.300 leaves it to the network. */
    private static final long EARLY=5000;
    /**
     * Which way the handover settings are wrong, as TS 36.300 22.4.2 sorts it: by the cell the phone came back in and the last
     * handover before the drop. Null when they do not tell.
     */
    private static String moved(Case c,List<LteEvents.Event> events,Sample now) {
        Sample was=known(c.before);
        if(was==null||was.channel==NONE||was.pci==NONE)return null;
        if(!was.tech.equals(now.tech))return "связь вернулась в "+now.tech+": своей сети "+was.tech+" рядом не нашлось";
        String from=null;
        for(LteEvents.Event e:events) { // Newest first: the attempt stands behind its end.
            if(e.at>c.at||c.at-e.at>EARLY)continue;
            if(e.name.equals("LTE_Handover_Attempt")&&e.detail.contains(" -> ")) { from=e.detail.substring(0,e.detail.indexOf(" -> "));break; }
        }
        String cell=now.channel+", "+now.pci,old=was.channel+", "+was.pci;
        if(from!=null)return cell.equals(from)?"слишком ранний хэндовер: телефон вернулся в "+from+", откуда его перевели"
            :cell.equals(old)?null:"хэндовер не в ту соту: связь вернулась в третьей, "+cell;
        return cell.equals(old)?"вернулся в ту же соту: причина не в хэндовере, а в провале сигнала или помехах"
            :"поздний хэндовер: телефон сам ушёл из "+old+" в "+cell;
    }
    /** Clocks of a day; the smaller one is later when midnight is between them. */
    private static int order(String a,String b) {
        boolean night=a.startsWith("23:")&&b.startsWith("00:")||a.startsWith("00:")&&b.startsWith("23:");
        return night?b.compareTo(a):a.compareTo(b);
    }
    private void sample(RadioState.Sim m,int slot,long now) {
        ArrayDeque<Sample> q=samples.get(slot);
        if(m.empty())return;
        Sample o=q.peekLast();
        if(o!=null&&now-o.at<900&&o.channel==m.earfcn&&o.pci==m.pci)return;
        Sample s=new Sample();
        s.at=now;s.tech=m.tech;s.channel=m.earfcn;s.pci=m.pci;
        DriveLog.Point p=DriveLog.of(m,slot,0,0,0);
        if(p!=null) {
            s.channel=p.channel;s.pci=p.pci;s.cell=p.cell<0?"":p.cellName();
            s.level=p.v[DriveLog.LEVEL];s.quality=p.v[DriveLog.QUALITY];s.sinr=p.v[DriveLog.SINR];
        }
        if(m.gsm()&&m.rxqual!=NONE)s.quality=m.rxqual;
        s.phr=m.phr;s.tx=m.txDbm;
        for(RadioState.Neighbour n:m.neighbours)if(n.level!=NONE&&s.near.size()<3) { Near x=new Near();x.label=n.label;x.level=n.level;s.near.add(x); }
        if(m.umts!=null&&m.umts.cell!=null) {
            EmUmtsScan.Cell c=m.umts.cell;s.tx=c.txDbm;s.near.clear();
            for(EmUmtsScan.Near n:c.cells)if((n.psc!=c.psc||n.uarfcn!=c.uarfcn)&&s.near.size()<3) { Near x=new Near();x.label=n.uarfcn+"/"+n.psc;x.level=(int)Math.round(n.rscp);s.near.add(x); }
        }
        q.addLast(s);
        while(q.size()>40||now-q.peekFirst().at>BEFORE+2000)q.removeFirst();
    }

    // ---------- the card ----------
    private static String seconds(long ms) { return String.format(Locale.ROOT,"%.1f с",Math.max(0,ms)/1000.); }
    private static String number(double v) { return Double.isNaN(v)?"—":String.format(Locale.ROOT,"%.0f",v); }
    private static String[] names(String tech) { return "2G".equals(tech)?new String[]{"RxLev","RxQual","C/I"}:"3G".equals(tech)?new String[]{"RSCP","Ec/No","SINR"}:new String[]{"RSRP","RSRQ","SINR"}; }

    /**
     * A guess from the last five seconds, by fixed limits, and named as a guess on the screen. LTE and 5G: RSRP below
     * −115 dBm, SINR below 0 dB; 3G: RSCP below −105 dBm, Ec/No below −14 dB; 2G: RxLev below −100 dBm, C/I below 9 dB.
     */
    static String verdict(List<Sample> before,long at,boolean core) {
        List<Double> level=new ArrayList<>(),quality=new ArrayList<>();Sample last=null;double first=Double.NaN,end=Double.NaN;
        // The modem may fall silent before a failure: then the five seconds end at what was measured last.
        Sample known=known(before);
        long end5=known==null||at-known.at<=5000?at:known.at;
        for(Sample s:before)if(end5-s.at<=5000&&s.at<=end5) {
            if(last!=null&&(last.channel!=s.channel||last.pci!=s.pci)) { level.clear();quality.clear();first=Double.NaN; }
            last=s;
            if(!Double.isNaN(s.level)) { level.add(s.level);if(Double.isNaN(first))first=s.level;end=s.level; }
            double q="3G".equals(s.tech)?s.quality:s.sinr;if(!Double.isNaN(q))quality.add(q);
        }
        List<String> r=new ArrayList<>();
        if(last!=null&&!level.isEmpty()) {
            boolean g2="2G".equals(last.tech),g3="3G".equals(last.tech);
            double l=median(level),q=quality.isEmpty()?Double.NaN:median(quality);
            boolean weak=l<weak(last.tech),noisy=q<(g2?9:g3?-14:0);
            if(weak)r.add("слабое покрытие, "+names(last.tech)[0]+" "+number(l));
            if(noisy)r.add((weak?"":"помехи: уровень достаточный, а ")+(g3?"Ec/No":names(last.tech)[2])+" "+number(q));
            if(first-end>=10)r.add("уровень упал на "+number(first-end)+" дБ за 5 с");
            Near best=null;for(Near n:last.near)if(best==null||n.level>best.level)best=n;
            if(best!=null&&best.level-end>=6)r.add("сосед "+best.label+" сильнее на "+number(best.level-end)+" дБ");
            if(!g2&&(last.phr!=NONE&&last.phr<=0||last.tx!=NONE&&last.tx>=(g3?24:23)))r.add("передатчик телефона на пределе"+(last.phr!=NONE&&last.phr<0?" (не хватает "+-last.phr+" дБ)":""));
        }
        String radio=(r.isEmpty()||end5==at?"":"по измерениям за "+number((at-end5)/1000.)+" с до сбоя: ")+String.join("; ",r);
        if(core)return "ответ сети, не радио"+(radio.isEmpty()?"":"; заодно "+radio);
        if(!radio.isEmpty())return radio;
        return level.isEmpty()?"нет измерений за 10 с до сбоя":"уровень и качество были в норме: смотрите сообщения, UL и настройки сети";
    }
    /** Below this, dBm, the coverage is called weak: RxLev, RSCP or RSRP. */
    static int weak(String tech) { return "2G".equals(tech)?-100:"3G".equals(tech)?-105:-115; }
    private static Sample known(List<Sample> before) {
        Sample k=null;
        for(Sample s:before)if(!Double.isNaN(s.level))k=s;
        return k;
    }
    private static double median(List<Double> l) { List<Double> a=new ArrayList<>(l);Collections.sort(a);return a.get(a.size()/2); }

    private static Fault fault(int slot,Case c) {
        Sample s=known(c.before);
        if(s==null&&!c.before.isEmpty())s=c.before.get(c.before.size()-1);
        String cell="",levels="";
        String[] n=names(s==null?"":s.tech);
        if(s!=null) {
            cell=s.tech+(s.channel==NONE?"":" · "+s.channel+" / "+(s.pci==NONE?"—":"2G".equals(s.tech)?Integer.toString(s.pci,8):""+s.pci))+(s.cell.isEmpty()?"":" · "+s.cell);
            levels=n[0]+" "+number(s.level)+(Double.isNaN(s.quality)?"":" · "+n[1]+" "+number(s.quality))+(Double.isNaN(s.sinr)?"":" · "+n[2]+" "+number(s.sinr));
        }
        String verdict=verdict(c.before,c.at,c.core),title=c.titles.iterator().next();
        StringBuilder t=new StringBuilder();
        for(String x:c.titles)t.append(t.length()==0?"":"→ ").append(x).append('\n');
        t.append(new java.text.SimpleDateFormat("dd.MM.yyyy ",Locale.ROOT).format(new Date(c.wallMs))).append(c.clock).append(" · SIM ").append(slot+1).append('\n');
        if(!cell.isEmpty())t.append("Сота до сбоя: ").append(cell).append('\n');
        t.append("Оценка: ").append(verdict).append('\n');
        for(String x:c.notes)t.append("Что значит: ").append(x).append('\n');
        if(c.moved!=null)t.append("Хэндовер: ").append(c.moved).append('\n');
        if(!c.core)t.append("Восстановление: ").append(c.back==null?"за 10 с не видно":c.back).append('\n');
        if(!c.before.isEmpty()) {
            t.append("\nУровни до сбоя: ").append(String.join(", ",n)).append('\n');
            for(Sample q:c.before) {
                t.append(String.format(Locale.ROOT,"−%4.1f с  %5s %5s %5s",(c.at-q.at)/1000.,number(q.level),number(q.quality),number(q.sinr)));
                if(q.phr!=NONE)t.append("  PHR ").append(q.phr);
                if(q.tx!=NONE)t.append("  Tx ").append(q.tx);
                if(q.channel!=s.channel||q.pci!=s.pci)t.append("  сота ").append(q.channel==NONE?"—":""+q.channel).append('/').append(q.pci==NONE?"—":""+q.pci);
                t.append('\n');
            }
            if(!s.near.isEmpty()) { t.append("Соседи:");for(Near x:s.near)t.append("  ").append(x.label).append(' ').append(x.level);t.append('\n'); }
        }
        if(!c.lines.isEmpty()) {
            t.append("\nСообщения и события\n");
            // The failure itself must stay in a long list.
            List<Line> lines=new ArrayList<>();
            for(int i=0;i<c.lines.size();i++) {
                Line l=c.lines.get(i);
                // The event next to a report says the same and its reason.
                if(l.text.endsWith(" Measurement Report")&&(measured(c.lines,i-1,l)||measured(c.lines,i+1,l)))continue;
                lines.add(l);
            }
            int at=0;for(Line l:lines) { if(order(l.clock,c.clock)>=0)break;at++; }
            int from=Math.max(0,at-LINES/2),to=Math.min(lines.size(),from+LINES);
            for(Line l:lines.subList(from,to))t.append(l.clock).append("  ").append(l.text).append('\n');
        }
        return new Fault(c.wallMs,slot,c.kind,title,c.clock,cell,levels,verdict,t.toString());
    }

    private static boolean measured(List<Line> a,int i,Line l) { return i>=0&&i<a.size()&&a.get(i).clock.equals(l.clock)&&a.get(i).text.startsWith("· ERRC_Meas"); }

    /** The page, the same in every network; returns the new y. */
    static float draw(GraphPainter p,List<Fault> all,float w,float d,float y) {
        int dim=ExpertLte.DIM,text=ExpertLte.TEXT;
        y+=6*d;
        ExpertLte.text(p,d,all==null||all.isEmpty()?"Сбоев ещё не было":"Новые сверху · нажмите, чтобы увидеть последние 10 секунд",w/2,y+12*d,11,false,dim,GraphPainter.CENTER,w-16*d);
        y+=20*d;
        if(all==null)return y;
        for(Fault f:all) {
            Relief.plate(p,7*d,y+5*d,29*d,y+27*d,11*d,COLORS[f.kind]);
            ExpertLte.text(p,d,SIGNS[f.kind],18*d,y+21*d,14,true,0xffffffff,GraphPainter.CENTER,20*d);
            ExpertLte.text(p,d,f.title,36*d,y+16*d,14,false,text,GraphPainter.LEFT,w-58*d);
            ExpertLte.text(p,d,f.clock+(f.cell.isEmpty()?"":" · "+f.cell),36*d,y+31*d,11,false,dim,GraphPainter.LEFT,w-58*d);
            if(!f.levels.isEmpty()) { ExpertLte.text(p,d,f.levels,36*d,y+45*d,11,false,dim,GraphPainter.LEFT,w-58*d);y+=14*d; }
            float top=y-(f.levels.isEmpty()?0:14*d);
            List<String> rows=new ArrayList<>();String row="Оценка: ";
            for(String part:f.verdict.split("(?<= )")) {
                if(!row.equals("Оценка: ")&&p.measure(row+part,11*d,false)>w-58*d) { rows.add(row);row=""; }
                row+=part;
            }
            rows.add(row);
            for(int i=0;i<rows.size();i++) { if(i>0)y+=14*d;ExpertLte.text(p,d,rows.get(i).trim(),36*d,y+45*d,11,false,ExpertLte.WEAK,GraphPainter.LEFT,w-58*d); }
            ExpertLte.text(p,d,"›",w-12*d,top+30*d,18,false,dim,GraphPainter.CENTER,14*d);
            p.touch(f,top,y+51*d);
            Relief.rule(p,6*d,w-6*d,y+51*d,.7f*d,ExpertLte.GRID);y+=52*d;
        }
        return y;
    }

    // ---------- file of the map ----------
    static String line(Fault f) {
        return f.wallMs+"\t"+(f.slot+1)+"\t"+f.kind+"\t"+String.format(Locale.ROOT,"%.6f\t%.6f",f.lat,f.lon)+"\t"+plain(f.title)+"\t"+plain(f.text);
    }
    private static String plain(String s) { return s.replace("\\","\\\\").replace("\t"," ").replace("\r","").replace("\n","\\n"); }
    /** null for a line cut by the end of the process. */
    static Fault parse(String line) {
        String[] f=line.split("\t",-1);
        if(f.length!=8||!f[7].isEmpty())return null;
        try {
            int slot=Integer.parseInt(f[1])-1,kind=Integer.parseInt(f[2]);
            if(slot<0||slot>1||kind<0||kind>=KINDS.length)return null;
            Fault x=new Fault(Long.parseLong(f[0]),slot,kind,text(f[5]),"","","","",text(f[6]));
            x.lat=Double.parseDouble(f[3]);x.lon=Double.parseDouble(f[4]);
            return x;
        } catch(NumberFormatException e) { return null; }
    }
    private static String text(String s) {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<s.length();i++) { char c=s.charAt(i);if(c=='\\'&&i+1<s.length()) { c=s.charAt(++i);b.append(c=='n'?'\n':c); } else b.append(c); }
        return b.toString();
    }
    /** A card is written again when it has grown: the last line of it counts. */
    static LinkedHashMap<String,Fault> load(File f) throws IOException {
        LinkedHashMap<String,Fault> m=new LinkedHashMap<>();
        if(!f.isFile())return m;
        try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))) {
            for(String s;(s=r.readLine())!=null&&m.size()<2000;) { Fault x=parse(s);if(x!=null)m.put(x.key(),x); }
        }
        return m;
    }
    static void append(File f,List<Fault> add) throws IOException {
        try(Writer w=new OutputStreamWriter(new FileOutputStream(f,true),StandardCharsets.UTF_8)) {
            StringBuilder b=new StringBuilder();
            for(Fault x:add)b.append('\n').append(line(x)).append('\t'); // The tab at the end tells a whole line.
            w.write(b.toString());
        }
    }
    /** Where the phone was: the point of the track nearest in time, at most ten seconds away. */
    static boolean place(Fault f,List<DriveLog.Point> track) {
        long best=10001;
        for(int i=track.size()-1;i>=0;i--) {
            DriveLog.Point p=track.get(i);long far=Math.abs(p.timeMs-f.wallMs);
            if(p.timeMs<f.wallMs-60000)break;
            if(p.slot==f.slot&&far<best) { best=far;f.lat=p.lat;f.lon=p.lon; }
        }
        return best<=10000;
    }
}
