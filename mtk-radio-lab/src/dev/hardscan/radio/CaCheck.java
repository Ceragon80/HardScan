package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.*;

/**
 * Why carrier aggregation of LTE does not work now. Facts of the stream only: what the network has set and switched on, what the phone
 * has told it can do, which other frequencies are heard. The network does not say why it gives no second carrier, and the answer says so.
 * That the network has not asked to measure is no cause: on the recordings it sets the second carrier first and asks after.
 */
final class CaCheck {
    static final int NONE=RadioState.NONE;
    static final int UNKNOWN=-1,WORKS=0,FEW_DATA=1,WEAK_SECOND=2,OFF=3,SET=4,REST=5,OTHER_SIM=6,LOCK=7,PHONE=8,TAKEN=9,ALONE=10,WEAK=11,NOT_GIVEN=12,CODES=13;
    static final String[] TEXT={"Агрегация работает","Вторая несущая настроена, но выключена: мало данных","Вторая несущая настроена, но выключена: она слабая",
        "Вторая несущая настроена, но сеть её не включает","Вторая несущая настроена, включена ли — неизвестно","Нет соединения: агрегации в ожидании не бывает",
        "Интернет идёт через другую SIM","Включена блокировка: она может мешать","Телефон не заявил сети агрегацию с этим диапазоном","Сеть сняла вторую несущую",
        "Других частот 4G не слышно","Другие частоты 4G слишком слабые","Сеть не дала вторую несущую"};
    /** What to do about it. */
    private static final String[] HINT={null,"Сеть включает её под нагрузкой: запустите закачку на 20–30 секунд","Подойдите ближе к соте или к окну",
        "Решает базовая станция, причину она не сообщает",null,"Запустите закачку на 20–30 секунд","Смотрите страницу той SIM, где включены мобильные данные",
        "Снимите блокировку: меню → «Блокировки»","Список зависит от прошивки и от диапазонов, о которых спросила сеть","На этой соте она уже была. Причину сеть не сообщает",
        "Возможно, здесь одна частота или телефон их ещё не измерил","Вторая несущая с таким уровнем почти ничего не даст","Частоты слышны, но решает базовая станция. Причину она не сообщает"};
    /** Ours, not of the standard: Mbit/s over five seconds, dBm. */
    private static final double LOAD=2;
    private static final int GOOD=-105,FAINT=-115;
    private static final long HOLD_MS=5000,SETTLE_MS=3000,STEADY_MS=5000;

    static final class View {
        int code=UNKNOWN;
        final List<LinkCheck.Row> rows=new ArrayList<>();
        String hint() { return code<0?null:HINT[code]; }
    }
    private static final class State {
        final double[] rate=new double[5];
        int at,filled,due=UNKNOWN,told=UNKNOWN;
        long last=-1,onAt=-1,cellAt,since,all,set,on;
        String cell="";
        final Set<String> had=new HashSet<>();
        View shown=new View();
    }
    private final State[] sims={new State(),new State()};
    private final StringBuilder pending=new StringBuilder();

    // Locks are kept by the screen; the decoder is told of them.
    private static final String[] locks={"",""};
    static void lock(int slot,String text) { synchronized(locks) { locks[slot]=text==null?"":text; } }
    static String lock(int slot) { synchronized(locks) { return locks[slot]; } }

    private static void row(View v,String name,String value,int mark) { v.rows.add(new LinkCheck.Row(name,value,mark)); }
    private static String band(int channel) { double[] b=RadioState.lteBand(channel);return b==null?""+channel:"B"+(int)b[0]; }
    private static boolean level(int v) { return v!=NONE&&v!=255&&v!=-255&&v>-140&&v<0; }

    /** Once a second. idle: the modem has said so. */
    synchronized View second(int slot,RadioState.Sim m,UeCapability can,boolean idle,int dataSlot,long now) {
        State s=sims[slot];
        if(m==null||!m.lte()||m.earfcn==NONE||m.pci==NONE)return s.shown=new View();
        if(now<s.last) { s.onAt=-1;s.cellAt=now;s.filled=0; }
        s.last=now;
        String cell=m.earfcn+"/"+m.pci;
        if(!cell.equals(s.cell)) { s.cell=cell;s.cellAt=now;s.onAt=-1; }
        s.rate[s.at]=Math.max(0,m.lteMbps[0]);s.at=(s.at+1)%s.rate.length;s.filled=Math.min(s.rate.length,s.filled+1);
        double mbps=0;for(int i=0;i<s.filled;i++)mbps+=s.rate[(s.at-1-i+2*s.rate.length)%s.rate.length]/s.filled;

        View v=new View();
        boolean set=false,on=false,told=false;int second=NONE;
        LinkedHashMap<String,String> list=new LinkedHashMap<>();
        for(RadioState.Carrier q:m.carriers)if(!q.primary&&(q.configured||q.active)) {
            set=true;told|=q.on>=0;on|=q.on==1;
            if(level(q.rsrp)&&(second==NONE||q.rsrp>second))second=q.rsrp;
            // The same carrier may stand twice while its cell changes: the word of the network is the one kept.
            String name=band(q.channel)+" "+q.channel;
            if(q.on>=0||!list.containsKey(name))list.put(name,q.on==1?" вкл.":q.on==0?" выкл.":"");
        }
        if(on)s.onAt=now;
        boolean works=set&&s.onAt>=0&&now-s.onAt<=HOLD_MS;
        if(set)s.had.add(cell);
        if(!idle) { s.all++;if(set)s.set++;if(on)s.on++; }

        double[] own=RadioState.lteBand(m.earfcn);int band=own==null?0:(int)own[0];
        Set<Integer> with=can==null||band==0||can.combos.isEmpty()?null:can.partners(band);
        TreeMap<Integer,Integer> heard=new TreeMap<>();
        for(RadioState.Neighbour n:m.neighbours) {
            String[] a=n.label==null?new String[0]:n.label.split("/");
            if(a.length!=2||!a[0].matches("\\d{1,6}")||a[0].equals(""+m.earfcn)||!level(n.level))continue;
            double[] b=RadioState.lteBand(Integer.parseInt(a[0]));
            if(b!=null&&(with==null||with.contains((int)b[0])))heard.merge((int)b[0],n.level,Math::max);
        }
        int best=heard.isEmpty()?NONE:Collections.max(heard.values());
        String lock=lock(slot);
        boolean other=dataSlot>=0&&dataSlot!=slot;

        if(works)v.code=WORKS;
        else if(set)v.code=!told?SET:level(second)&&second<FAINT?WEAK_SECOND:mbps<LOAD?FEW_DATA:OFF;
        else if(idle)v.code=REST;
        else if(now-s.cellAt<SETTLE_MS)return s.shown; // A new cell sets its carriers a moment later.
        else if(other)v.code=OTHER_SIM;
        else if(!lock.isEmpty())v.code=LOCK;
        else if(with!=null&&with.isEmpty())v.code=PHONE;
        else if(s.had.contains(cell))v.code=TAKEN;
        else v.code=heard.isEmpty()?ALONE:best<FAINT?WEAK:NOT_GIVEN;

        StringBuilder t=new StringBuilder("B"+band);
        for(Map.Entry<String,String> e:list.entrySet())t.append(" + ").append(e.getKey()).append(e.getValue());
        row(v,"Несущие сейчас",set?t.toString():"одна: B"+band,works?0:set?1:LinkCheck.PLAIN);
        if(level(second))row(v,"Уровень второй несущей",second+" дБм",second>=GOOD?0:second>=FAINT?1:2);
        if(with==null)row(v,"Телефон умеет","список ещё не встречался",LinkCheck.PLAIN);
        else row(v,"Телефон умеет","B"+band+(with.isEmpty()?": ни одного сочетания":" + "+names(with)+" · до "+can.most(band)),with.isEmpty()?2:0);
        t.setLength(0);
        for(Map.Entry<Integer,Integer> e:heard.entrySet())t.append(t.length()==0?"B":" · B").append(e.getKey()).append(' ').append(e.getValue());
        row(v,"Слышны другие частоты",heard.isEmpty()?"нет измерений":t+" дБм",heard.isEmpty()?LinkCheck.PLAIN:best>=GOOD?0:best>=FAINT?1:2);
        row(v,"Нагрузка 4G вниз",String.format(Locale.ROOT,"%.1f Мбит/с",mbps)+(mbps<LOAD?" · для проверки мало":""),mbps<LOAD?1:0);
        if(!lock.isEmpty())row(v,"Блокировка",lock,1);
        if(s.all>=10)row(v,"За время соединения",String.format(Locale.ROOT,"настроена %.0f %% · включена %.0f %%",100.*s.set/s.all,100.*s.on/s.all),LinkCheck.PLAIN);

        if(v.code!=s.due) { s.due=v.code;s.since=now; }
        if(v.code>=0&&v.code!=s.told&&now-s.since>=STEADY_MS) {
            s.told=v.code;
            pending.append("{\"source\":\"%SRC%.ca_check\",\"sim\":").append(slot+1).append(",\"code\":").append(v.code).append(",\"band\":").append(band)
                .append(String.format(Locale.ROOT,",\"mbps\":%.1f",mbps)).append(",\"elapsedMs\":").append(now).append("}\n");
        }
        return s.shown=v;
    }
    private static String names(Set<Integer> bands) { StringBuilder b=new StringBuilder();for(int x:bands)b.append(b.length()==0?"B":", B").append(x);return b.toString(); }
    synchronized void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }

    static float draw(GraphPainter p,View v,float w,float d,float y) {
        if(v==null||v.code<0)return y;
        int c=v.code==WORKS?ExpertLte.GOOD:v.code==REST||v.code==OTHER_SIM||v.code==SET?ExpertLte.DIM:v.code<=OFF?ExpertLte.WEAK:ExpertLte.BAD;
        y=p.place("card","Агрегация 4G",y);
        return LinkCheck.list(p,v.rows,w,d,card(p,w,d,y+6*d,v.code==WORKS?"Агрегация 4G":"Почему не работает агрегация 4G",TEXT[v.code],v.hint(),c));
    }
    /** A question, its answer and what to do; the bottom of it. */
    static float card(GraphPainter p,float w,float d,float y,String name,String text,String hint,int c) {
        float high=hint==null?33*d:46*d;
        Relief.card(p,d,4*d,y,w-4*d,y+high,6*d,0xff2a2e34);p.rect(4*d,y,8*d,y+high,1*d,c);
        ExpertLte.text(p,d,name,14*d,y+12*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-24*d);
        ExpertLte.text(p,d,text,14*d,y+27*d,14,false,c==ExpertLte.DIM?ExpertLte.TEXT:c,GraphPainter.LEFT,w-24*d);
        if(hint!=null)ExpertLte.text(p,d,hint,14*d,y+41*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-24*d);
        return y+high+4*d;
    }
}
