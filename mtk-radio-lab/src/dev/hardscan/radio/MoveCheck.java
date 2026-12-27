package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.*;
import org.json.*;

/**
 * Why the phone does not move to a stronger LTE cell it hears. In a connection the network decides: its events A3, A4, A5
 * (TS 36.331 5.5.4) say when the phone reports a neighbour, and only its command moves the phone. Without a connection the phone
 * decides by SIB3, SIB4 and SIB5 (TS 36.304 5.2.4). Whether a cell is barred or of another operator the measurements do not say.
 */
final class MoveCheck {
    static final int NONE=RadioState.NONE;
    static final int UNKNOWN=-1,BEST=0,LOCK=1,FAILED=2,REPORTED=3,HOLD=4,UNSEEN=5,SMALL=6,OWN_GOOD=7,WEAK_THERE=8,NOT_ASKED=9,BLACK=10,NO_RULES=11,
        NOT_SEARCHED=12,NOT_LISTED=13,QUALITY=14,CODES=15;
    static final String[] TEXT={"Более сильной соты не слышно","Включена блокировка: она держит на соте","Переход был, но не удался","Телефон сообщил о соседе, сеть не перевела",
        "Условие только что выполнено, идёт выдержка","По уровню пора перейти, причина не видна","Сосед сильнее, но меньше порога сети","Своя сота ещё достаточно сильная",
        "Сосед слабее порога сети","Сеть не просила сообщать о соседях этой частоты","Сосед в чёрном списке сети","Правила сети ещё не прочитаны",
        "Своя сота сильная: телефон других не ищет","Этой частоты нет в списке соты","Сеть сравнивает по качеству, а не по уровню"};
    private static final String[] HINT={null,"Снимите блокировку: меню → «Блокировки»","Телефон вернулся на прежнюю соту","Команду даёт базовая станция. Почему не дала — не сообщает",
        null,"Сота может быть закрытой или чужого оператора: из измерений не видно",null,null,null,"Без этого базовая о нём не узнает",null,null,null,"В ожидании телефон на неё не перейдёт",null};
    /** Ours: a cell counts as stronger from here on, dB; then it stays the one spoken of while it is within a step of the best. */
    private static final int STRONGER=3,STEP=2;
    private static final long REPORT_MS=10000,FAILED_MS=30000,GRACE_MS=3000,STEADY_MS=5000;

    static final class View {
        int code=UNKNOWN;
        final List<LinkCheck.Row> rows=new ArrayList<>();
        String hint() { return code<0?null:HINT[code]; }
    }
    /** What the rule says of one neighbour: the code, the rule in words, how long it must hold, dB that lack. */
    private static final class Verdict {
        final int code,hold;final String rule;final double lack;
        Verdict(int code,String rule,int hold,double lack) { this.code=code;this.rule=rule;this.hold=hold;this.lack=lack; }
    }
    private static final class State {
        String near="",own="";
        long last=-1,metAt=-1,since;
        int due=UNKNOWN,told=UNKNOWN;
        /** {at, measId, EARFCN or -1, PCI…} of the last reports. */
        final ArrayDeque<long[]> reports=new ArrayDeque<>();
    }
    private final State[] sims={new State(),new State()};
    private final StringBuilder pending=new StringBuilder();

    /** A Measurement Report of the phone: the fields LteMeas.report has read. */
    synchronized void report(int slot,String json,long now) {
        if(slot<0||slot>1)return;
        try {
            JSONObject o=new JSONObject("{"+json.substring(1)+"}");
            String event=o.optString("event","");
            if(!o.optString("neighbourRat").equals("LTE")||!event.isEmpty()&&!event.matches("A[345]"))return;
            String[] cells=o.optString("neighbours").split(" \\| "),object=o.optString("object").split(" ");
            long[] r=new long[3+cells.length];
            r[0]=now;r[1]=o.optInt("measId",-1);r[2]=object.length>1&&object[0].equals("LTE")?Long.parseLong(object[1]):-1;
            for(int i=0;i<cells.length;i++)r[3+i]=Long.parseLong(cells[i].split(" ")[0]);
            ArrayDeque<long[]> q=sims[slot].reports;q.addLast(r);if(q.size()>16)q.removeFirst();
        } catch(JSONException|NumberFormatException e) { /* Not a report about LTE cells. */ }
    }
    private static long reported(State s,IcdNative.Event[] events,int earfcn,int pci,long now) {
        for(Iterator<long[]> i=s.reports.descendingIterator();i.hasNext();) {
            long[] r=i.next();
            if(now<r[0]||now-r[0]>REPORT_MS)continue;
            long channel=r[2];
            if(channel<0)for(IcdNative.Event e:events)if(e.id==r[1])channel=e.channel;
            if(channel==earfcn)for(int k=3;k<r.length;k++)if(r[k]==pci)return r[0];
        }
        return -1;
    }

    private static String f(String s,Object... a) { return String.format(Locale.ROOT,s,a); }
    private static String db(double v) { return v==Math.rint(v)?""+Math.round(v):f("%.1f",v); }
    /** "12 79(+3)": the correction of one cell, 0 when it is not there. */
    private static int correction(String cells,int pci) {
        for(String c:cells.trim().split("\\s+")) {
            int at=c.indexOf('(');
            if(at>0&&c.substring(0,at).equals(""+pci))return Integer.parseInt(c.substring(at+1,c.length()-1).replace("+",""));
        }
        return 0;
    }
    /** "12 40+8": eight cells from 40 on. */
    private static boolean listed(String ranges,int pci) {
        for(String c:ranges.trim().split("\\s+"))if(c.matches("\\d+(\\+\\d+)?")) {
            String[] a=c.split("\\+");int from=Integer.parseInt(a[0]);
            if(pci>=from&&pci<from+(a.length>1?Integer.parseInt(a[1]):1))return true;
        }
        return false;
    }
    /** A threshold as IcdNative wrote it: "-98 дБм" is RSRP, "-16.5 дБ" RSRQ. */
    private static boolean power(String t) { return t.endsWith("дБм"); }
    private static double number(String t) { return Double.parseDouble(t.split(" ")[0]); }
    private static boolean known(double q) { return !Double.isNaN(q)&&q!=NONE&&q<=0&&q>-40; }

    /** The events of the connection; the one nearest to being met speaks when none is. */
    private static Verdict connected(LteMeas meas,IcdNative.Event[] events,RadioState.Sim m,double ownQ,int earfcn,int pci,int level,double q) {
        if(events.length==0)return new Verdict(NO_RULES,null,0,0);
        int cio=0,ofn=0,ownCio=0,ownOfn=0;
        for(String o:meas.objects.values()) {
            String[] w=o.split(" ");
            if(w.length<2||!w[0].equals("LTE"))continue;
            boolean there=w[1].equals(""+earfcn),here=w[1].equals(""+m.earfcn);
            int at=o.indexOf("CIO ");String cells=at<0?"":o.substring(at+4).split(" · ")[0];
            at=o.indexOf("offsetFreq ");int off=at<0?0:Integer.parseInt(o.substring(at+11).split(" ")[0].replace("+",""));
            if(there) { cio=correction(cells,pci);ofn=off; }
            if(here) { ownCio=correction(cells,m.pci);ownOfn=off; }
        }
        Verdict best=null;
        for(IcdNative.Event e:events) {
            if(e.rat!=3||e.channel!=earfcn||e.type<3||e.type>5)continue;
            Verdict v;
            if(e.type==3) {
                int[] link=meas.ids.get(e.id);String text=link==null?null:meas.reports.get(link[1]);
                boolean quality=text!=null&&text.startsWith("A3")&&text.contains("по RSRQ");
                if(quality&&(!known(q)||!known(ownQ)))continue;
                double need=e.offset+e.hysteresis+ownCio+ownOfn-cio-ofn,have=quality?q-ownQ:level-m.rsrp;
                v=new Verdict(have>need?HOLD:quality?QUALITY:SMALL,"A3: "+(quality?"RSRQ ":"")+"лучше нашей на "+db(need)+" дБ",e.ttt,Math.max(0,need-have));
            } else {
                String there=e.type==4?e.first:e.second;
                boolean p=there!=null&&power(there);
                if(there==null||there.equals("?")||!p&&!known(q))continue;
                double have=(p?level:q)+cio+ofn-e.hysteresis,least=number(there);
                String rule=e.type==4?"A4: сосед > "+there:"A5: наша < "+e.first+", сосед > "+there;
                v=new Verdict(have>least?HOLD:p?WEAK_THERE:QUALITY,rule,e.ttt,Math.max(0,least-have));
                if(e.type==5) {
                    if(e.first.equals("?")||!power(e.first)&&!known(ownQ))continue;
                    double over=(power(e.first)?m.rsrp:ownQ)+e.hysteresis-number(e.first);
                    if(over>=0&&number(e.first)<-44)v=new Verdict(OWN_GOOD,rule,e.ttt,over);
                }
            }
            if(best==null||v.code==HOLD&&best.code!=HOLD||best.code!=HOLD&&v.lack<best.lack)best=v;
        }
        if(best!=null)return best;
        String search="";
        for(IcdNative.Event e:events)if(e.type==2&&e.channel==m.earfcn&&e.first!=null)search+=(search.isEmpty()?"наша < ":" или ")+e.first;
        return new Verdict(NOT_ASKED,search.isEmpty()?null:"сначала "+search+" (A2)",0,0);
    }

    /** Reselection by the SIBs of the serving cell. */
    private static Verdict idle(OtaScan.CellSi si,RadioState.Sim m,double ownQ,int earfcn,int pci,int level) throws JSONException {
        if(si==null||si.config==null||si.config[1]==null)return new Verdict(NO_RULES,null,0,0);
        JSONObject three=new JSONObject(si.config[1]);
        int least=si.qRxLevMin!=Integer.MIN_VALUE?si.qRxLevMin:three.getInt("qRxLevMinDbm"),own=three.getInt("cellReselectionPriority");
        double spare=m.rsrp-least;
        boolean same=earfcn==m.earfcn;
        int prio=own,floor=three.getInt("qRxLevMinDbm"),offset=0,hold=1000*three.optInt("tReselectionEutraS");
        JSONObject to=null;
        if(same) {
            if(si.config[2]!=null) {
                JSONObject four=new JSONObject(si.config[2]);
                if(listed(four.optString("blackList"),pci))return new Verdict(BLACK,"SIB4",0,0);
                JSONArray a=four.getJSONArray("neighbours");
                for(int i=0;i<a.length();i++)if(a.getJSONObject(i).getInt("pci")==pci)offset=a.getJSONObject(i).getInt("qOffsetCellDb");
            }
        } else {
            if(si.config[3]==null)return new Verdict(NO_RULES,null,0,0);
            JSONArray a=new JSONArray(si.config[3]);
            for(int i=0;i<a.length();i++)if(a.getJSONObject(i).getInt("earfcn")==earfcn)to=a.getJSONObject(i);
            if(to==null||to.optInt("priority",-1)<0)return new Verdict(NOT_LISTED,"SIB5",0,0);
            if(listed(to.optString("blackList"),pci))return new Verdict(BLACK,"SIB5",0,0);
            prio=to.getInt("priority");floor=to.getInt("qRxLevMinDbm");hold=1000*to.optInt("tReselectionS");
            offset=to.optInt("qOffsetFreqDb")+correction(to.optString("cells"),pci);
        }
        if(prio!=own) {
            boolean up=prio>own;
            String head="приоритет "+prio+(up?" выше":" ниже")+" нашего "+own+": ";
            if(three.has("threshServingLowQDb"))return new Verdict(QUALITY,head+"порог по RSRQ",hold,0);
            int low=least+three.getInt("threshServingLowDb"),need=floor+to.getInt(up?"threshXHighDb":"threshXLowDb");
            String rule=head+(up?"":"наша < "+low+", ")+"сосед > "+need+" дБм";
            if(!up&&m.rsrp>=low)return new Verdict(OWN_GOOD,rule,hold,m.rsrp-low);
            return level>need?new Verdict(HOLD,rule,hold,0):new Verdict(WEAK_THERE,rule,hold,need-level);
        }
        String key=same?"sIntraSearch":"sNonIntraSearch";
        if(three.has(key+"Db")&&spare>three.getInt(key+"Db")) {
            int limit=three.getInt(key+"Db"),limitQ=three.optInt(key+"QDb",-1);
            if(limitQ<0)return new Verdict(NOT_SEARCHED,"ищет при нашей ≤ "+(least+limit)+" дБм",hold,spare-limit);
            if(known(ownQ)&&three.has("qQualMinDb")&&ownQ-three.getInt("qQualMinDb")>limitQ)
                return new Verdict(NOT_SEARCHED,"ищет при нашей ≤ "+(least+limit)+" дБм или RSRQ ≤ "+(three.getInt("qQualMinDb")+limitQ)+" дБ",hold,spare-limit);
        }
        if(level<=floor)return new Verdict(WEAK_THERE,"сосед > "+floor+" дБм",hold,floor-level);
        int need=three.getInt("qHystDb")+offset;
        return new Verdict(level-m.rsrp>need?HOLD:SMALL,"лучше нашей на "+need+" дБ",hold,Math.max(0,need-(level-m.rsrp)));
    }

    private static void row(View v,String name,String value,int mark) { v.rows.add(new LinkCheck.Row(name,value,mark)); }

    /** Once a second. idle: the modem has said so. */
    synchronized View second(int slot,RadioState.Sim m,OtaScan.CellSi si,LteMeas meas,boolean idle,long now) {
        State s=sims[slot];View v=new View();
        if(m==null||!m.lte()||m.earfcn==NONE||m.pci==NONE||m.rsrp==NONE||m.rsrp<=-140||m.rsrp>=0)return v;
        if(now<s.last) { s.reports.clear();s.metAt=-1;s.since=now; }
        s.last=now;
        double ownQ=m.rsrq;
        RadioState.Neighbour top=null,kept=null;
        for(RadioState.Neighbour n:m.neighbours) {
            if(n.label==null||!n.label.matches("\\d{1,6}/\\d{1,3}")||n.level==NONE||n.level<=-140||n.level>=0||n.label.equals(m.earfcn+"/"+m.pci))continue;
            if(top==null||n.level>top.level)top=n;
            if(n.label.equals(s.near))kept=n;
        }
        String own=m.earfcn+"/"+m.pci+"/"+idle;
        if(!own.equals(s.own)) { s.own=own;s.metAt=-1; }
        if(kept!=null&&kept.level>=m.rsrp+STRONGER-1&&kept.level>=top.level-STEP)top=kept;
        else if(top!=null&&top.level<m.rsrp+STRONGER) { row(v,"Лучший сосед",cell(top),0);top=null;v.code=BEST; }
        IcdNative.Radio radio=m.icdRadio;
        IcdNative.Event[] events=radio==null||radio.events==null?new IcdNative.Event[0]:radio.events;
        double delta=0;
        if(top==null) { v.code=BEST;s.near="";s.metAt=-1; }
        else {
            if(!top.label.equals(s.near)) { s.near=top.label;s.metAt=-1; }
            String[] a=top.label.split("/");int earfcn=Integer.parseInt(a[0]),pci=Integer.parseInt(a[1]);
            delta=top.level-m.rsrp;
            Verdict r;
            try { r=idle?idle(si,m,ownQ,earfcn,pci,top.level):connected(meas,events,m,ownQ,earfcn,pci,top.level,top.quality); }
            catch(JSONException e) { r=new Verdict(NO_RULES,null,0,0); }
            if(r.code!=HOLD)s.metAt=-1;else if(s.metAt<0)s.metAt=now;
            long sent=idle?-1:reported(s,events,earfcn,pci,now);
            boolean failed=radio!=null&&radio.handover==2&&now>=radio.handoverAt&&now-radio.handoverAt<=FAILED_MS;
            v.code=!CaCheck.lock(slot).isEmpty()?LOCK:failed?FAILED:sent>=0?REPORTED:r.code==HOLD&&now-s.metAt>r.hold+GRACE_MS?UNSEEN:r.code;
            row(v,"Лучший сосед",cell(top),1);
            row(v,"Разница с нашей",f("%+d дБ · наша %d дБм",top.level-m.rsrp,m.rsrp),1);
            if(r.rule!=null)row(v,"Условие перехода",r.rule,LinkCheck.PLAIN);
            if(r.lack>0)row(v,"До порога",(r.code==OWN_GOOD||r.code==NOT_SEARCHED?"наша выше на ":"соседу не хватает ")+db(r.lack)+" дБ"+(r.code==QUALITY?" RSRQ":""),1);
            if(!idle)row(v,"Отчёт о соседе",sent<0?"за 10 с не было":"отправлен",sent<0?LinkCheck.PLAIN:0);
        }
        row(v,"Кто решает",idle?"телефон, по правилам соты (ожидание)":"базовая станция (соединение)",LinkCheck.PLAIN);

        if(v.code!=s.due) { s.due=v.code;s.since=now; }
        if(v.code!=s.told&&now-s.since>=STEADY_MS) {
            s.told=v.code;
            pending.append("{\"source\":\"%SRC%.move_check\",\"sim\":").append(slot+1).append(",\"code\":").append(v.code).append(",\"idle\":").append(idle)
                .append(",\"strongerDb\":").append(Math.round(delta)).append(",\"elapsedMs\":").append(now).append("}\n");
        }
        return v;
    }
    private static String cell(RadioState.Neighbour n) {
        double[] b=RadioState.lteBand(Integer.parseInt(n.label.split("/")[0]));
        return (b==null?"":"B"+(int)b[0]+" ")+n.label+" · "+n.level+" дБм";
    }
    synchronized void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }

    static float draw(GraphPainter p,View v,float w,float d,float y) {
        if(v==null||v.code<0)return y;
        int c=v.code==BEST?ExpertLte.GOOD:v.code==NO_RULES||v.code==HOLD?ExpertLte.DIM:v.code==FAILED||v.code==REPORTED||v.code==LOCK?ExpertLte.BAD:ExpertLte.WEAK;
        y=p.place("card","Соседняя сота",y);
        return LinkCheck.list(p,v.rows,w,d,CaCheck.card(p,w,d,y+6*d,v.code==BEST?"Соседняя сота":"Почему не переходит на соседнюю соту",TEXT[v.code],v.hint(),c));
    }
}
