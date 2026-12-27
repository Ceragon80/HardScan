package dev.hardscan.radio;

import java.util.*;

/**
 * A call the network took out of LTE (CSFB): how long each step lasted by the clock of the modem, why it was not VoLTE and when
 * the phone was back in LTE and 5G. Built from the names of the messages and the call events; a number is never seen here.
 */
final class CallPath {
    private static final int KEEP=5;
    private static final double NEVER=-1,LATE=60000;
    /** Points of a call, in their order. */
    static final int DIAL=0,ASK=1,LEAVE=2,RADIO=3,AREA=4,AREA_OK=5,SETUP=6,PROCEED=7,ALERT=8,TALK=9,END=10,LTE=11,TAU=12,FIVE=13,POINTS=14;

    static final class Call {
        final double[] at=new double[POINTS];
        boolean incoming,five,closed;
        int net,oldLac=-1,newLac=-1,cause=-1;
        /** The network lets the phone speak over LTE; null = not told yet. */
        Boolean volte;
        /** Where the phone tried the call before it went to 2G/3G (3 LTE, 4 Wi-Fi, 5 NR; 0 = nowhere, −1 not told) and why that failed. */
        int tried=-1,why=-1;
        String clock="",refused;
        Call() { Arrays.fill(at,NEVER); }
        boolean has(int i) { return at[i]>=0; }
        /** −1 when one of the ends is missing. */
        double span(int from,int to) { return has(from)&&has(to)&&at[to]>=at[from]?at[to]-at[from]:-1; }
        Call copy() {
            Call c=new Call();System.arraycopy(at,0,c.at,0,POINTS);
            c.incoming=incoming;c.five=five;c.closed=closed;c.net=net;c.oldLac=oldLac;c.newLac=newLac;c.cause=cause;c.volte=volte;c.clock=clock;c.refused=refused;c.tried=tried;c.why=why;
            return c;
        }
    }
    private final Call[] open=new Call[2];
    private final List<ArrayDeque<Call>> calls=Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final Boolean[] volte=new Boolean[2];
    /** What the modem holds of the network when the recording has no registration. */
    java.util.function.IntFunction<Boolean> allowed=slot->null;
    interface Leg { boolean on(int slot,long nowMs); }
    /** Does a 5G cell serve this SIM next to LTE? */
    Leg leg=(slot,now)->false;
    private final StringBuilder journal=new StringBuilder();
    private final java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT);

    private Call start(int slot,double ms,boolean incoming,long nowMs) {
        Call c=open[slot]=new Call();
        c.at[DIAL]=ms;c.incoming=incoming;c.five=leg.on(slot,nowMs);c.volte=volte[slot]!=null?volte[slot]:allowed.apply(slot);c.clock=clock.format(new Date());
        return c;
    }
    private static void mark(Call c,int point,double ms) { if(!c.has(point))c.at[point]=ms; }

    /** An event of the call, with the numbers of MIPC. */
    synchronized void call(int slot,int event,int cause,double ms,long nowMs) {
        if(slot<0||slot>1)return;
        Call c=open[slot];
        if(event==0x82||event==0) {
            // A call from the network: the phone has already asked to leave LTE when the call itself comes.
            if(event==0&&c!=null&&!c.closed&&c.has(ASK)&&ms>=c.at[DIAL]&&ms-c.at[DIAL]<20000)c.incoming=true;
            else start(slot,ms,event==0,nowMs);
            return;
        }
        if(c==null||c.closed||ms<c.at[DIAL])return;
        if(event==3)mark(c,PROCEED,ms);
        else if(event==2)mark(c,ALERT,ms);
        else if(event==6)mark(c,TALK,ms);
        else if(event==1||event==0x85) {
            mark(c,END,ms);
            if(cause>0&&c.cause<0)c.cause=cause;
            if(event==0x85) { c.closed=true;if(!c.has(ASK))open[slot]=null; }
        }
    }

    /** The domain of the call from the modem's own record, with the first attempt that failed. */
    synchronized void domain(int slot,int domain,int tried,int why) {
        Call c=slot<0||slot>1?null:open[slot];
        if(c==null||c.closed||domain>5||tried>5)return;
        if(tried>=3) { c.tried=tried;c.why=why==0xffff?-1:why; }
        else if(domain==1&&c.tried<0)c.tried=0;
    }

    /** A message of the signalling; extra is its line of the journal. */
    synchronized void message(int slot,String net,String name,String extra,double ms,long nowMs) {
        if(slot<0||slot>1)return;
        Call c=open[slot];
        if(net.equals("EPS")&&(name.equals("TAU Accept")||name.equals("Attach Accept"))&&extra!=null&&extra.contains("\"imsVoPs\":")) {
            volte[slot]=extra.contains("\"imsVoPs\":true");
            if(c!=null&&c.volte==null)c.volte=volte[slot];
        }
        if(c!=null&&(ms<c.at[DIAL]||c.has(END)&&ms-c.at[END]>LATE))c=open[slot]=null;
        if(net.equals("EPS")&&name.equals("Extended Service Request")) {
            if(c==null||c.closed)c=start(slot,ms,true,nowMs);
            if(!c.has(ASK)) { c.at[ASK]=ms;ArrayDeque<Call> q=calls.get(slot);q.addFirst(c);if(q.size()>KEEP)q.removeLast(); }
            return;
        }
        if(c==null||!c.has(ASK))return;
        boolean circuit=net.equals("2G")||net.equals("3G")||net.equals("MM");
        if(net.equals("4G")&&!c.has(LEAVE)&&(name.equals("RRC Connection Release")||name.equals("Mobility From EUTRA Command")))c.at[LEAVE]=ms;
        else if(net.equals("EPS")&&name.equals("Service Reject")&&!c.has(LEAVE))c.refused=name;
        else if(circuit&&c.has(LEAVE)&&!c.has(END)) {
            mark(c,RADIO,ms);
            if(c.net==0&&!net.equals("MM"))c.net=net.equals("2G")?2:3;
            if(name.equals("Location Updating Request")) { mark(c,AREA,ms);if(c.oldLac<0)c.oldLac=number(extra,"\"oldLac\":"); }
            else if(name.equals("Location Updating Accept")&&c.has(AREA)) { mark(c,AREA_OK,ms);if(c.newLac<0)c.newLac=number(extra,"\"lac\":"); }
            else if(name.equals("CM Service Request")||name.equals("Paging Response"))mark(c,SETUP,ms);
        } else if(c.has(END)||c.closed) {
            if(net.equals("4G")&&name.equals("RRC Connection Request"))mark(c,LTE,ms);
            else if(net.equals("EPS")&&name.equals("TAU Accept")&&c.has(LTE)&&!c.has(TAU)) { c.at[TAU]=ms;write(slot,c,nowMs); }
            else if(net.equals("5G")&&name.equals("RRC Reconfiguration Complete")&&c.has(LTE)&&!c.has(FIVE)) { c.at[FIVE]=ms;write(slot,c,nowMs); }
        }
    }
    private static int number(String extra,String key) {
        int i=extra==null?-1:extra.indexOf(key);
        if(i<0)return -1;
        int n=0,k=i+key.length(),from=k;
        while(k<extra.length()&&k-from<6&&Character.isDigit(extra.charAt(k)))n=10*n+extra.charAt(k++)-'0';
        return k==from?-1:n;
    }

    private static final String[] JSON={null,"askMs","leaveMs","radioMs","areaMs","areaDoneMs","setupMs","proceedingMs","alertingMs","connectMs","endMs","lteMs","tauMs","nrMs"};
    private void write(int slot,Call c,long nowMs) {
        journal.append("{\"source\":\"%SRC%.csfb_call\",\"sim\":").append(slot+1).append(",\"incoming\":").append(c.incoming).append(",\"net\":").append(c.net).append(",\"from5g\":").append(c.five);
        for(int i=1;i<POINTS;i++)if(c.has(i))journal.append(",\"").append(JSON[i]).append("\":").append(Math.round(c.at[i]-c.at[DIAL]));
        if(c.volte!=null)journal.append(",\"imsVoPs\":").append(c.volte);
        if(c.tried>=0)journal.append(",\"triedDomain\":").append(c.tried).append(",\"triedCause\":").append(c.why);
        journal.append(",\"areaChanged\":").append(c.oldLac>=0&&c.newLac>=0&&c.oldLac!=c.newLac).append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }
    synchronized String journal() { String s=journal.toString();journal.setLength(0);return s; }
    /** Newest first. */
    synchronized List<Call> view(int slot) { List<Call> l=new ArrayList<>();for(Call c:calls.get(slot))l.add(c.copy());return l; }

    // ---------- drawing ----------
    private static final Object[][] STEPS={{"Запрос ухода в 2G/3G",DIAL,ASK},{"Команда базовой станции",ASK,LEAVE},{"Поиск соты",LEAVE,RADIO},{"Location Update",AREA,AREA_OK},
        {"Запрос вызова → сеть приняла",SETUP,PROCEED},{"Сеть → гудки",PROCEED,ALERT},{"Гудки → ответ",ALERT,TALK}};
    static String seconds(double ms) { return ms<0?"—":String.format(Locale.ROOT,"%.1f с",ms/1000); }
    private static String net(Call c) { return c.net==0?"2G/3G":c.net+"G"; }

    /** What stands out in the call, the most important first. */
    static List<String> verdict(Call c) {
        List<String> l=new ArrayList<>();
        if(c.volte==null)l.add("Почему не VoLTE: ответа сети на регистрацию в записи нет.");
        else if(!c.volte)l.add("Почему не VoLTE: сеть не разрешила голос в LTE (IMS VoPS: нет).");
        else l.add("Почему не VoLTE: сеть голос в LTE разрешает, но телефон ушёл в "+net(c)+". Проверьте VoLTE в настройках и регистрацию IMS.");
        if(c.tried==0)l.add("Модем сразу начал звонок в "+net(c)+": попытки через VoLTE не было.");
        else if(c.tried>=3)l.add("Сначала модем пробовал "+(c.tried==3?"VoLTE":c.tried==4?"VoWiFi":"VoNR")+", не вышло"+(c.why>=0?": причина "+c.why:"")+".");
        double area=c.span(AREA,AREA_OK);
        if(area>=0&&c.oldLac>=0&&c.newLac>=0&&c.oldLac!=c.newLac)
            l.add("Лишние "+seconds(area)+": 4G записала телефон в LAC "+c.oldLac+", а сота "+net(c)+" в LAC "+c.newLac+", поэтому понадобился Location Update.");
        if(c.refused!=null)l.add("Сеть отказала в уходе: Service Reject.");
        else if(c.closed&&!c.has(RADIO))l.add("Телефон не дошёл до "+net(c)+".");
        if(c.five&&c.has(LTE)&&!c.has(FIVE))l.add("После звонка 5G ещё не вернулась.");
        return l;
    }

    static float draw(GraphPainter p,List<Call> all,float w,float d,float y) {
        if(all==null||all.isEmpty())return y;
        Call c=all.get(0);
        y+=6*d;
        Relief.card(p,d,6*d,y,w-6*d,y+42*d,7*d,ExpertLte.CARD);
        ExpertLte.text(p,d,"Звонок с уходом из "+(c.five?"5G":"LTE")+" в "+net(c)+" (CSFB)",14*d,y+17*d,14,false,ExpertLte.TEXT,GraphPainter.LEFT,w-84*d);
        ExpertLte.text(p,d,c.clock,w-14*d,y+17*d,12,false,ExpertLte.DIM,GraphPainter.RIGHT,60*d);
        ExpertLte.text(p,d,(c.incoming?"входящий":"исходящий")+(c.has(ALERT)?" · до гудков "+seconds(c.span(DIAL,ALERT)):"")
            +(c.span(TALK,END)>=0?" · разговор "+seconds(c.span(TALK,END)):c.has(END)?" · завершён":" · идёт"),14*d,y+34*d,12,false,ExpertLte.DIM,GraphPainter.LEFT,w-28*d);
        y+=48*d;
        double most=1;int worst=-1;
        for(int i=0;i<STEPS.length;i++) {
            double v=c.span((Integer)STEPS[i][1],(Integer)STEPS[i][2]);
            // The answer depends on the person, not on the network.
            if(i<STEPS.length-1&&v>most) { most=v;worst=i; }
        }
        for(int i=0;i<STEPS.length;i++) {
            double v=c.span((Integer)STEPS[i][1],(Integer)STEPS[i][2]);
            if(v<0)continue;
            y=step(p,(String)STEPS[i][0],v,most,i==worst?ExpertLte.WEAK:i==STEPS.length-1?ExpertLte.DIM:ExpertLte.GOOD,w,d,y);
        }
        double lte=c.span(END,LTE),five=c.span(END,FIVE),away=c.span(LEAVE,c.has(FIVE)?FIVE:LTE);
        if(lte>=0)y=step(p,"Отбой → LTE",lte,most,ExpertLte.GOOD,w,d,y);
        if(five>=0)y=step(p,"Отбой → 5G",five,most,ExpertLte.GOOD,w,d,y);
        if(away>=0)y=step(p,c.has(FIVE)?"Всего без 5G":"Всего без LTE",away,-1,0,w,d,y);
        y+=4*d;
        for(String s:verdict(c)) {
            String row="";
            for(String part:s.split("(?<= )")) {
                if(!row.isEmpty()&&p.measure(row+part,12*d,false)>w-24*d) { ExpertLte.text(p,d,row.trim(),10*d,y+13*d,12,false,ExpertLte.WEAK,GraphPainter.LEFT,w-20*d);y+=16*d;row=""; }
                row+=part;
            }
            ExpertLte.text(p,d,row.trim(),10*d,y+13*d,12,false,ExpertLte.WEAK,GraphPainter.LEFT,w-20*d);y+=20*d;
        }
        for(int i=1;i<all.size();i++) {
            Call o=all.get(i);
            ExpertLte.text(p,d,o.clock+" · "+(o.incoming?"входящий":"исходящий")+" · "+net(o)+" · до гудков "+seconds(o.span(DIAL,ALERT))+" · LTE через "+seconds(o.span(END,LTE)),10*d,y+13*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-20*d);
            y+=17*d;
        }
        Relief.rule(p,6*d,w-6*d,y+3*d,.7f*d,ExpertLte.GRID);
        return y+6*d;
    }
    private static float step(GraphPainter p,String name,double ms,double most,int color,float w,float d,float y) { y=p.place("line",name,y);
        ExpertLte.text(p,d,name,10*d,y+14*d,12,false,ExpertLte.DIM,GraphPainter.LEFT,.5f*w-14*d);
        if(most>0)ExpertLte.bar(p,d,.52f*w,y+4*d,.28f*w,13*d,(float)Math.min(1,ms/most),color);
        ExpertLte.text(p,d,seconds(ms),w-10*d,y+14*d,13,false,ExpertLte.TEXT,GraphPainter.RIGHT,.17f*w);
        return y+21*d;
    }
}
