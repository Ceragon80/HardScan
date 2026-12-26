package dev.hardscan.radio;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The speed test on the screen: a button in the bottom line and one line of text above it. A tap starts and stops it,
 * a long press opens the settings and the results. It never touches the capture: a recording starts and ends meanwhile as always.
 */
final class SpeedPanel {
    interface Host {
        TextView chip(String text);
        TextView heading(LinearLayout box,String title,float dp);
        void tiles(LinearLayout box,TextView[] items,int height,int gap);
        void mark(TextView t,boolean selected);
        /** The state on the screen, or of the capture while the screen is off; null when there is none. */
        RadioState.Snap snap();
        android.location.Location place();
        void journal(String line);
        void portal();
        /** Starts or ends the recording, connects to the modem first when needed. */
        void record();
        /** What the button of the recording says now. */
        String recordText();
        boolean recording();
        void export(File table);
    }
    private static final String PREFS="speed",SECONDS="seconds",WAYS="ways",REPEAT="repeat",SERVER="server",VOLUME="volumeMb",WIFI="asPhone",KNOWN="known",FILE="speed.csv";
    private static final int[] REPEATS={0,1,5,15};
    private static final long SHOWN=90000;

    private final Activity activity;
    private final Host host;
    private final TextView button,line;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final File table;
    private SpeedTest test;
    private boolean waiting,closed;
    private long doneAt,nextAt;
    private String last;
    private Dialog sheet;private TextView big,small,go,rec;private LinearLayout history;
    private ConnectivityManager.NetworkCallback asked;
    // Radio while the download goes.
    private final List<Double> rsrp=new ArrayList<>(),sinr=new ArrayList<>(),modem=new ArrayList<>(),efficiency=new ArrayList<>();
    private String net="",cell="";private int sim=-1;

    SpeedPanel(Activity activity,Host host,TextView button,TextView line) {
        this.activity=activity;this.host=host;this.button=button;this.line=line;
        prefs=activity.getSharedPreferences(PREFS,0);table=new File(activity.getFilesDir(),FILE);
        button.setOnClickListener(v->{ if(running())stop();else if(!prefs.getBoolean(KNOWN,false))open();else begin(); });
        button.setOnLongClickListener(v->{ open();return true; });
        line.setOnClickListener(v->open());
        show();
    }
    boolean running() { return test!=null||waiting||nextAt>0; }

    /** Ends the run and the repeats. */
    void stop() {
        nextAt=0;waiting=false;ui.removeCallbacks(again);release();
        if(test!=null)test.stop();
        show();
    }
    void close() { closed=true;stop();ui.removeCallbacksAndMessages(null);if(sheet!=null)sheet.dismiss(); }

    private final Runnable again=this::begin;
    private void begin() {
        if(closed||test!=null||waiting)return;
        prefs.edit().putBoolean(KNOWN,true).apply();
        nextAt=0;ui.removeCallbacks(again);waiting=true;last=null;show();
        network();
    }

    /** What carries the test now: Android gives a new network after a loss. */
    private volatile Network current;
    private boolean asPhone;
    /** The mobile network itself, also with Wi-Fi on: Android brings it up for the time of the test. */
    private void network() {
        ConnectivityManager cm=(ConnectivityManager)activity.getSystemService(Context.CONNECTIVITY_SERVICE);
        asPhone=prefs.getBoolean(WIFI,false);
        if(asPhone) {
            Network n=cm.getActiveNetwork();
            if(n==null) { ui.post(()->{ if(waiting)failed("телефон без интернета"); });return; }
            NetworkCapabilities c=cm.getNetworkCapabilities(n);
            asPhone=c!=null&&(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
            run(n,c!=null&&c.hasTransport(NetworkCapabilities.TRANSPORT_VPN));return;
        }
        ConnectivityManager.NetworkCallback mine=new ConnectivityManager.NetworkCallback() {
            private boolean used;
            @Override public void onAvailable(Network n) { ui.post(()->{ if(asked!=this)return;if(used) { if(test!=null&&!vpn)current=n;return; }if(!waiting)return;used=true;enter(n); }); }
            @Override public void onUnavailable() { ui.post(()->{ if(asked==this&&waiting)failed("нет мобильного интернета"); }); }
        };
        asked=mine;
        try {
            cm.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),mine,8000);
        } catch(RuntimeException e) { asked=null;failed("Android не дал мобильную сеть"); }
    }
    /**
     * Under a VPN Android may forbid the way around it. Then the test goes through the VPN when the VPN itself is on the
     * mobile network; over Wi-Fi it would measure Wi-Fi, so it says what to do instead.
     */
    private void enter(Network mobile) {
        String refused=null;
        try(Socket s=new Socket()) { mobile.bindSocket(s); }
        catch(IOException|RuntimeException e) { refused=SpeedTest.cause(e); }
        if(refused==null) { run(mobile,false);return; }
        ConnectivityManager cm=(ConnectivityManager)activity.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network now=cm.getActiveNetwork();NetworkCapabilities c=now==null?null:cm.getNetworkCapabilities(now);
        if(c==null||!c.hasTransport(NetworkCapabilities.TRANSPORT_VPN))failed(refused);
        else if(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))failed("VPN работает через Wi‑Fi и закрывает мобильную сеть. Выключите Wi‑Fi или VPN либо добавьте Радиолаб в исключения VPN");
        else run(now,true);
    }
    private void release() {
        ConnectivityManager.NetworkCallback old=asked;asked=null;
        if(old!=null)try { ((ConnectivityManager)activity.getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(old); }
            catch(RuntimeException e) { /* already gone after onUnavailable */ }
    }
    private void failed(String why) {
        waiting=false;release();
        SpeedTest.Result r=new SpeedTest.Result();r.timeMs=System.currentTimeMillis();r.error=why;
        finished(r);
    }
    private boolean vpn;
    private void run(Network n,boolean vpn) {
        waiting=false;this.vpn=vpn;current=n;rsrp.clear();sinr.clear();modem.clear();efficiency.clear();net=cell="";sim=-1;
        SpeedTest.Net way=new SpeedTest.Net() {
            public Socket socket() throws IOException { return current.getSocketFactory().createSocket(); }
            public InetAddress find(String name) throws IOException { return current.getByName(name); }
            public HttpURLConnection open(URL url) throws IOException { return (HttpURLConnection)current.openConnection(url); }
        };
        String server=prefs.getString(SERVER,"");
        test=new SpeedTest(way,SpeedServers.find(server),seconds(),prefs.getInt(WAYS,SpeedTest.BOTH),()->{});
        if(server.contains("://"))test.own=server;
        test.volume=prefs.getInt(VOLUME,0)*1000000L;
        host.journal("{\"source\":\"android.speedtest\",\"event\":\"start\",\"timeMs\":"+System.currentTimeMillis()+",\"elapsedMs\":"+SystemClock.elapsedRealtime()+",\"seconds\":"+seconds()+"}");
        test.start();button.setKeepScreenOn(true);ui.post(tick);show();
    }
    private int seconds() { return prefs.getInt(SECONDS,10); }

    private final Runnable tick=new Runnable() { public void run() {
        SpeedTest t=test;
        if(t==null)return;
        if(t.phase==SpeedTest.DONE) {
            test=null;button.setKeepScreenOn(false);release();radio(t.result);finished(t.result);return;
        }
        long at=SystemClock.elapsedRealtime();
        if((t.phase==SpeedTest.DOWN||t.phase==SpeedTest.UP)&&host.recording()&&at-toldAt>950) {
            toldAt=at;
            host.journal("{\"source\":\"android.speedtest\",\"event\":\"rate\",\"timeMs\":"+System.currentTimeMillis()+",\"elapsedMs\":"+at
                +(t.phase==SpeedTest.DOWN?",\"dlMbps\":":",\"ulMbps\":")+String.format(Locale.ROOT,"%.2f",t.live)+"}");
        }
        if(!asPhone&&t.phase==SpeedTest.DOWN&&t.live>0&&System.nanoTime()-t.phaseAt>2000000000L)sample();
        show();ui.postDelayed(this,300);
    } };
    private long sampledAt,toldAt;
    private void sample() {
        long now=SystemClock.elapsedRealtime();
        if(now-sampledAt<950)return;
        sampledAt=now;
        RadioState.Snap s=host.snap();
        if(s==null)return;
        for(int i=0;i<2;i++) {
            RadioState.Sim m=s.sims[i];
            if(m==null||!m.data||m.empty())continue;
            boolean five=s.nrNative[i]!=null&&s.nrNative[i].active;
            sim=i;net=m.lte()?five?"4G+5G":m.carriers.size()>1?"4G+":"4G":m.nr()?"5G":m.tech;
            int level=m.gsm()?m.rxlev:m.rsrp;
            if(level!=RadioState.NONE)rsrp.add((double)level);
            if(!m.gsm()&&m.sinr!=RadioState.NONE)sinr.add((double)m.sinr);
            cell=m.lte()&&m.lastEci>0&&m.lastEci!=RadioState.NONE?(m.lastEci>>8)+"/"+(m.lastEci&255):m.earfcn!=RadioState.NONE?m.earfcn+"/"+(m.pci==RadioState.NONE?"?":""+m.pci):"";
            if(s.fromModem&&m.dlMbps>=0)modem.add(m.dlMbps);
            double width=0;boolean known=m.bwMHz>0;
            for(RadioState.Carrier c:m.carriers)if(c.active&&!c.primary) { if(c.bwMHz>0)width+=c.bwMHz;else known=false; }
            if(s.fromModem&&m.lte()&&known&&m.lteMbps[0]>=0)efficiency.add(m.lteMbps[0]/(m.bwMHz+width));
        }
    }
    private void radio(SpeedTest.Result r) {
        String by=asPhone?"Wi‑Fi":net;
        r.net=by+(vpn?(by.isEmpty()?"":" · ")+"VPN":"");r.cell=cell;r.sim=sim;r.rsrp=SpeedTest.median(rsrp);r.sinr=SpeedTest.median(sinr);r.modem=mean(modem);r.efficiency=mean(efficiency);
        android.location.Location l=host.place();
        if(l!=null&&System.currentTimeMillis()-l.getTime()<30000) { r.lat=l.getLatitude();r.lon=l.getLongitude(); }
    }
    private static double mean(List<Double> l) { if(l.isEmpty())return Double.NaN;double s=0;for(double v:l)s+=v;return s/l.size(); }

    private void finished(SpeedTest.Result r) {
        last=SpeedLog.line(r);doneAt=SystemClock.elapsedRealtime();
        host.journal(SpeedLog.json(r,doneAt));
        if(r.any()||!r.stopped)try { SpeedLog.add(table,r); } catch(IOException e) { last+=" · не сохранено"; }
        int every=prefs.getInt(REPEAT,0);
        if(every>0&&!r.stopped&&!closed) { nextAt=doneAt+every*60000L;ui.postDelayed(again,every*60000L); }
        fill();show();
        if(!closed)ui.postDelayed(this::show,SHOWN+100);
    }

    /** Called every second by the screen too: the countdown and the end of the line. */
    void show() {
        SpeedTest t=test;long now=SystemClock.elapsedRealtime();
        String text=null,face="▼▲";int color=RadioGraph.DIM;
        if(waiting) { text="Скорость: жду мобильную сеть…";face="…"; }
        else if(t!=null) {
            int p=t.phase;String who=t.serverName.isEmpty()?"":" · "+t.serverName;
            long gone=(System.nanoTime()-t.phaseAt)/1000000000L;
            text=p==SpeedTest.SEARCH?"Скорость: ищу ближайший сервер…":p==SpeedTest.PING?"Скорость: пинг…"
                :(p==SpeedTest.UP&&!Double.isNaN(t.result.down)?"▼ "+SpeedLog.rate(t.result.down)+"  ":"")+(p==SpeedTest.UP?"▲ ":"▼ ")+SpeedLog.rate(t.live)+" Мбит/с"+(gone>=20&&t.mean>0?" · среднее "+SpeedLog.rate(t.mean):"")+byModem(p)+" · "+(t.volume>0?SpeedLog.traffic(t.direction())+" из "+SpeedLog.traffic(t.volume):clock(Math.min(gone,t.seconds))+" из "+clock(t.seconds))+(vpn?" · через VPN":"")+who;
            face=p==SpeedTest.DOWN||p==SpeedTest.UP?(p==SpeedTest.UP?"▲ ":"▼ ")+SpeedLog.rate(t.live)+"\nстоп":"…\nстоп";color=RadioGraph.TEXT;
        } else if(last!=null&&now-doneAt<SHOWN)text=last;
        if(t==null&&!waiting&&nextAt>0) {
            long left=Math.max(0,nextAt-now)/1000;
            face=String.format(Locale.ROOT,"↻ %d:%02d\nстоп",left/60,left%60);color=RadioGraph.TEXT;
        }
        set(button,face);button.setTextSize(face.length()>2?11:14);button.setTextColor(Look.ink(color));
        button.setContentDescription(running()?"Остановить измерение скорости":"Измерить скорость. Долгое нажатие: настройки и результаты");
        line.setVisibility(text==null?View.GONE:View.VISIBLE);
        if(text!=null) { set(line,text);line.setTextColor(Look.ink(RadioGraph.TEXT)); }
        if(sheet!=null&&sheet.isShowing()) {
            set(big,t!=null||waiting?text:last!=null?last:"Замера ещё не было");
            set(go,running()?"■ Остановить":"Измерить скорость");
            set(small,note());set(rec,host.recordText());host.mark(rec,host.recording());
        }
    }
    static String clock(long s) { return s<60?s+" с":s/60+":"+(s%60<10?"0":"")+s%60; }
    /** What the modem itself counts: the same number means that the network and not the server holds the speed. */
    private String byModem(int phase) {
        RadioState.Snap s=asPhone?null:host.snap();
        if(s!=null&&s.fromModem)for(RadioState.Sim m:s.sims)if(m!=null&&m.data&&!m.empty()) {
            double v=phase==SpeedTest.UP?m.ulMbps:m.dlMbps;
            if(v>=0)return " · модем "+SpeedLog.rate(v);
        }
        return "";
    }
    private static void set(TextView v,String s) { if(!s.contentEquals(v.getText()))v.setText(s); }
    /** How much a run may take at 50 Mbit/s: the traffic follows the speed. */
    private String note() {
        int w=prefs.getInt(WAYS,SpeedTest.BOTH),every=prefs.getInt(REPEAT,0),mb=prefs.getInt(VOLUME,0),sides=w==SpeedTest.BOTH?2:1;
        long bytes=mb>0?mb*1000000L*sides:Math.round(seconds()*50/8.*1e6*(sides==2?1.4:1));
        return (prefs.getBoolean(WIFI,false)?"Через ту сеть, которой сейчас пользуется телефон.":"Только через мобильную сеть, даже при включённом Wi‑Fi.")+" Запись не затрагивается, экран во время замера не гаснет.\n"
            +(mb>0?"Трафик: "+SpeedLog.traffic(bytes)+(sides==2?" на обе стороны":"")+", не дольше часа на сторону":"Трафик при 50 Мбит/с: около "+SpeedLog.traffic(bytes)+", время "+clock((long)seconds()*sides))+(every>0?", затем повтор":"")+".";
    }

    // The sheet.

    void open() {
        float dp=activity.getResources().getDisplayMetrics().density;int gap=(int)(6*dp),high=(int)(38*dp),side=(int)(14*dp);
        LinearLayout box=new LinearLayout(activity);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(side,(int)(14*dp),side,(int)(14*dp));
        big=new TextView(activity);big.setTextSize(17);big.setTextColor(Look.ink(RadioGraph.TEXT));big.setMinLines(2);box.addView(big);
        go=host.chip("Измерить скорость");go.setOnClickListener(v->{ if(running())stop();else begin(); });
        LinearLayout.LayoutParams wide=new LinearLayout.LayoutParams(-1,(int)(46*dp));wide.topMargin=gap;box.addView(go,wide);
        rec=host.chip(host.recordText());rec.setOnClickListener(v->{ host.record();show(); });
        TextView portal=host.chip("Яндекс Интернетометр");portal.setOnClickListener(v->{ sheet.dismiss();host.portal(); });
        host.tiles(box,new TextView[]{rec,portal},high,gap);
        small=new TextView(activity);small.setTextSize(12);small.setTextColor(Look.ink(RadioGraph.DIM));small.setPadding(0,gap,0,0);box.addView(small);
        host.heading(box,"Через какую сеть",dp);
        TextView[] ways={host.chip("Мобильная"),host.chip("Wi‑Fi (как телефон)")};
        for(int i=0;i<2;i++) { final boolean w=i==1;ways[i].setOnClickListener(v->{ prefs.edit().putBoolean(WIFI,w).apply();host.mark(ways[0],!w);host.mark(ways[1],w);show(); });host.mark(ways[i],prefs.getBoolean(WIFI,false)==w); }
        host.tiles(box,ways,high,gap);
        host.heading(box,"Сколько качать в каждую сторону",dp);
        amount(box,high,gap);
        host.heading(box,"Что измерять",dp);
        choice(box,new String[]{"Приём и передача","Только приём","Только передача"},new int[]{SpeedTest.BOTH,SpeedTest.ONLY_DOWN,SpeedTest.ONLY_UP},WAYS,SpeedTest.BOTH,high,gap);
        host.heading(box,"Повторять, пока приложение открыто",dp);
        choice(box,new String[]{"Один раз","Каждую минуту","Каждые 5 минут","Каждые 15 минут"},REPEATS,REPEAT,0,high,gap);
        host.heading(box,"Сервер в России",dp);
        TextView server=host.chip(serverText());server.setOnClickListener(v->pick(server));
        LinearLayout.LayoutParams one=new LinearLayout.LayoutParams(-1,high);one.topMargin=gap;box.addView(server,one);
        host.heading(box,"Результаты",dp);
        TextView save=host.chip("Сохранить таблицу (.csv)");
        save.setOnClickListener(v->{ if(table.isFile())host.export(table);else Toast.makeText(activity,"Замеров ещё нет",Toast.LENGTH_SHORT).show(); });
        host.tiles(box,new TextView[]{save},high,gap);
        TextView legend=new TextView(activity);legend.setTextSize(12);legend.setTextColor(Look.ink(RadioGraph.DIM));legend.setPadding(0,gap,0,0);
        legend.setText("▼ приём, ▲ передача. Пинг — время ответа сервера в покое; в таблице есть и пинг под нагрузкой: сильный рост говорит об очереди в сети. "
            +"бит/с/Гц — скорость LTE на 1 Гц полосы: чем больше, тем лучше радиоканал или свободнее сота.");box.addView(legend);
        history=new LinearLayout(activity);history.setOrientation(LinearLayout.VERTICAL);box.addView(history);
        ScrollView scroll=new ScrollView(activity);scroll.addView(box);
        if(sheet!=null)sheet.dismiss();
        sheet=new Dialog(activity,android.R.style.Theme_Material_Dialog_NoActionBar);
        sheet.setContentView(scroll);sheet.setCanceledOnTouchOutside(true);
        Window window=sheet.getWindow();
        android.graphics.drawable.GradientDrawable back=new android.graphics.drawable.GradientDrawable();
        float r=16*dp;back.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});back.setColor(Look.fill(RadioGraph.CARD));
        window.setBackgroundDrawable(back);window.setGravity(Gravity.BOTTOM);window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        prefs.edit().putBoolean(KNOWN,true).apply();
        sheet.show();fill();show();
    }
    private void choice(LinearLayout box,String[] names,int[] values,String key,int usual,int high,int gap) {
        TextView[] t=new TextView[names.length];
        for(int i=0;i<t.length;i++) {
            final int value=values[i];
            t[i]=host.chip(names[i]);
            t[i].setOnClickListener(v->{ prefs.edit().putInt(key,value).apply();for(int k=0;k<t.length;k++)host.mark(t[k],values[k]==value);if(key.equals(REPEAT)&&value==0) { nextAt=0;ui.removeCallbacks(again); }show(); });
            host.mark(t[i],prefs.getInt(key,usual)==value);
        }
        host.tiles(box,t,high,gap);
    }
    private static final int[] MINUTES={10,60,300,600},SIZES={100,1000,5000};
    /** By time or by volume, one of them. */
    private void amount(LinearLayout box,int high,int gap) {
        String[] names={"10 с","1 минута","5 минут","10 минут","100 МБ","1 ГБ","5 ГБ","Своё…"};
        TextView[] t=new TextView[names.length];
        Runnable marks=()->{
            int s=seconds(),mb=prefs.getInt(VOLUME,0);boolean found=false;
            for(int i=0;i<7;i++) { boolean on=i<4?mb==0&&s==MINUTES[i]:mb==SIZES[i-4];found|=on;host.mark(t[i],on); }
            t[7].setText(found?"Своё…":"Своё: "+(mb>0?SpeedLog.traffic(mb*1000000L):clock(s)));host.mark(t[7],!found);show();
        };
        for(int i=0;i<t.length;i++) {
            final int k=i;t[i]=host.chip(names[i]);
            t[i].setOnClickListener(v->{ if(k==7) { ask(marks);return; }if(k<4)amount(MINUTES[k],0);else amount(0,SIZES[k-4]);marks.run(); });
        }
        host.tiles(box,t,high,gap);marks.run();
    }
    private void amount(int seconds,int mb) { SharedPreferences.Editor e=prefs.edit().putInt(VOLUME,mb);if(mb==0)e.putInt(SECONDS,seconds);e.apply(); }
    /** The number of the field, or NaN; from 5 s to 2 hours, from 10 MB to 100 GB. */
    static int own(String text,int unit) {
        double v;try { v=Double.parseDouble(text.trim().replace(',','.')); } catch(NumberFormatException e) { return -1; }
        double x=v*(unit==0?60:unit==1?1:1000);
        return Double.isNaN(x)||x<(unit==0?5:10)||x>(unit==0?7200:100000)?-1:(int)Math.round(x);
    }
    private void ask(Runnable then) {
        EditText field=new EditText(activity);field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);field.setHint("Число");
        RadioGroup units=new RadioGroup(activity);units.setOrientation(LinearLayout.HORIZONTAL);
        String[] n={"минут","МБ","ГБ"};for(int i=0;i<3;i++) { RadioButton b=new RadioButton(activity);b.setText(n[i]);b.setId(i+1);units.addView(b); }units.check(1);
        LinearLayout in=new LinearLayout(activity);in.setOrientation(LinearLayout.VERTICAL);int pad=(int)(20*activity.getResources().getDisplayMetrics().density);in.setPadding(pad,0,pad,0);in.addView(field);in.addView(units);
        new android.app.AlertDialog.Builder(activity).setTitle("Сколько качать").setView(in).setNegativeButton("Отмена",null).setPositiveButton("Готово",(d,w)->{
            int unit=units.getCheckedRadioButtonId()-1,v=own(field.getText().toString(),unit);
            if(v<0) { Toast.makeText(activity,"От 5 секунд до 120 минут или от 10 МБ до 100 ГБ",Toast.LENGTH_LONG).show();return; }
            if(unit==0)amount(v,0);else amount(0,v);
            then.run();
        }).show();
    }
    private void address(TextView tile) {
        EditText field=new EditText(activity);field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);field.setHint("https://…");
        String old=prefs.getString(SERVER,"");if(old.contains("://"))field.setText(old);
        new android.app.AlertDialog.Builder(activity).setTitle("Ссылка на файл").setMessage("Прямая ссылка https на большой файл. Маленький файл будет скачиваться по кругу. Передача пойдёт через Яндекс.")
            .setView(field).setNegativeButton("Отмена",null).setPositiveButton("Готово",(d,w)->{
            String s=field.getText().toString().trim();
            try { if(!s.startsWith("https://")||new URL(s).getHost().isEmpty())throw new MalformedURLException(); }
            catch(MalformedURLException e) { Toast.makeText(activity,"Нужна ссылка, которая начинается с https://",Toast.LENGTH_LONG).show();return; }
            prefs.edit().putString(SERVER,s).apply();tile.setText(serverText());
        }).show();
    }
    private String serverText() {
        String own=prefs.getString(SERVER,"");
        if(own.contains("://")) { for(String[] b:SpeedServers.BIG)if(b[1].equals(own))return b[0];return own; }
        return iperfText();
    }
    private String iperfText() { SpeedServers.Server s=SpeedServers.find(prefs.getString(SERVER,""));return s==null?"Авто: Яндекс, Selectel и serv.host вместе":s.name; }
    private void pick(TextView tile) {
        List<String> names=new ArrayList<>(Arrays.asList("Авто (рекомендуется)","Своя ссылка на файл…")),keys=new ArrayList<>(Arrays.asList("",""));
        for(String[] b:SpeedServers.BIG) { names.add(b[0]);keys.add(b[1]); }
        for(SpeedServers.Server x:SpeedServers.IPERF) { names.add(x.name+" · iperf3");keys.add(x.host); }
        new android.app.AlertDialog.Builder(activity).setTitle("Откуда качать").setItems(names.toArray(new String[0]),(d,w)->{
            if(w==1) { address(tile);return; }
            prefs.edit().putString(SERVER,keys.get(w)).apply();tile.setText(serverText());
        }).setNegativeButton("Закрыть",null).show();
    }
    private void fill() {
        if(sheet==null||!sheet.isShowing())return;
        history.removeAllViews();
        List<String> l=SpeedLog.read(table);
        int pad=(int)(6*activity.getResources().getDisplayMetrics().density);
        for(int i=l.size()-1;i>=Math.max(0,l.size()-20);i--) {
            TextView t=new TextView(activity);t.setText(SpeedLog.shown(l.get(i)));t.setTextSize(13);t.setTextColor(Look.ink(RadioGraph.TEXT));t.setPadding(0,pad,0,pad);history.addView(t);
        }
    }
}
