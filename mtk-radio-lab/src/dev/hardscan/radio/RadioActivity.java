package dev.hardscan.radio;

import android.Manifest;
import android.app.Activity;
import android.os.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.telephony.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class RadioActivity extends Activity {
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    /** Saving files: the worker is taken by the capture for as long as the modem is connected. */
    private final ExecutorService files=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile int generation;
    private ScheduledFuture<?> loop;
    private File log;
    private TextView state, cells, debug;
    private Button toggle, export, exportRaw, exportTrack, openTrace, liveButton;
    private LiveSession liveSession;
    private CloudPanel cloud;
    private boolean recordBusy;
    /** Live page shown (NsgPages.NAMES), and the last dashboard text for page 0. */
    private int livePage;
    private CharSequence dashboard="";

    private void showPage(){
        if(livePage==0){cells.setTypeface(Typeface.DEFAULT);cells.setTextSize(16);cells.setText(dashboard);return;}
        String[] p=NsgPages.latest;String t=p==null?null:p[livePage];
        cells.setTypeface(Typeface.MONOSPACE);cells.setTextSize(12);
        cells.setText(NsgPages.NAMES[livePage]+"\n\n"+(t==null?"данных пока нет: страница заполняется во время живого замера MTK":t));
    }
    private FrameLayout screens;
    private LinearLayout radioPage;
    private SpeedTestPage speedTest;
    private Button speedTestButton;
    private boolean speedTestVisible;
    private Runnable unregisterSpeedTestBack;
    private CheckBox root;
    private int count;
    private boolean useRoot,rootAvailable;
    private JSONObject channels;
    private volatile String refresh="cached";
    private void requestUpdate(TelephonyManager manager,int gen){
        refresh="requested";
        manager.requestCellInfoUpdate(getMainExecutor(),new TelephonyManager.CellInfoCallback(){
            @Override public void onCellInfo(List<CellInfo> result){
                if(gen==generation)refresh="callback: "+result.size();
            }
            @Override public void onError(int code,Throwable detail){
                if(gen==generation)refresh="error: "+code;
            }
        });
    }
    private static final int PERMS=1, SAVE=2, TRACE=3, SAVE_RAW=4, AUTO_PERMS=5, NOTIFY=6, SAVE_KML=7, SAVE_CSV=8, SAVE_PARTS=9, SAVE_SPEED=10;
    private File splitSource;
    private static final String LIVE_START="Живой MTK · запись до остановки";
    private static final String[] NEEDED={Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.READ_PHONE_STATE};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        EmAsked.review(getSharedPreferences(ModemFilter.PREFS,0));
        android.content.SharedPreferences looks=getSharedPreferences(UI_PREFS,0);
        Look.light=looks.getBoolean(LIGHT,false);Look.large=looks.getBoolean(LARGE,false);
        ChartHand.split=looks.getFloat(SPLIT,ChartHand.split);
        for(int set=0;set<GsmSwitch.SETS;set++)PageOrder.load(set,looks.getString(PAGE_ORDER+set,null));
        ChartHand.hidden.clear();ChartHand.hidden.addAll(looks.getStringSet(HIDDEN,java.util.Collections.emptySet()));
        open=new java.lang.ref.WeakReference<>(this);
        cloud=new CloudPanel(this);
        cloud.restore(saved);
        RadioGraphView.compact=getSharedPreferences(UI_PREFS,0).getBoolean(COMPACT,false);loadPlaces();
        if(new UploadQueue(getFilesDir()).files().length>0) CloudJob.schedule(this);
        radioPage=new LinearLayout(this);radioPage.setOrientation(1);
        radioPage.setClickable(true);
        LinearLayout page=new LinearLayout(this); page.setOrientation(1);
        devPage=page;
        radioPage.addView(page,new LinearLayout.LayoutParams(-1,-1));
        buildNormalPage();
        int p=(int)(16*getResources().getDisplayMetrics().density);page.setPadding(p,p,p,p);
        TextView title=label(page,"Радиолаб",25);title.setTypeface(null,Typeface.BOLD);
        Button normalView=new Button(this);normalView.setText("Обычный вид (графика) · выйти из режима разработчика");normalView.setAllCaps(false);page.addView(normalView);
        normalView.setOnClickListener(v->setDevMode(false));
        root=new CheckBox(this);root.setText("Root · несущие и диагностика модема");root.setChecked(true);page.addView(root);
        toggle=new Button(this);toggle.setText("Начать замер");page.addView(toggle);
        export=new Button(this);export.setText("Сохранить последний журнал (.jsonl)");page.addView(export);
        exportRaw=new Button(this);exportRaw.setText("Сохранить сырой поток модема (.bin.gz)");page.addView(exportRaw);
        exportRaw.setOnClickListener(v->{File raw=rawFile();if(raw==null)return;if(askParts(raw))return;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,raw.getName());startActivityForResult(i,SAVE_RAW);});
        exportTrack=new Button(this);exportTrack.setText("Сохранить трек GPS (.kml / .csv)");page.addView(exportTrack);
        exportTrack.setOnClickListener(v->{File k=trackFile(true);if(k==null){state.setText("Трека нет: в последнем замере не было координат GPS");return;}
            new android.app.AlertDialog.Builder(this).setTitle("Трек GPS").setItems(new String[]{"KML (Google Earth, карты)","CSV (таблица)"},(d,w)->{
                File f=trackFile(w==0);if(f==null)return;
                Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(w==0?"application/vnd.google-earth.kml+xml":"text/csv").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,f.getName());
                startActivityForResult(i,w==0?SAVE_KML:SAVE_CSV);}).show();});
        openTrace=new Button(this);openTrace.setText("Разобрать трассу NSG");page.addView(openTrace);
        openTrace.setOnClickListener(v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),TRACE));
        liveButton=new Button(this);liveButton.setText(LIVE_START);page.addView(liveButton);
        liveButton.setOnClickListener(v->{
            if(liveSession!=null){liveSession.requestStop("user");liveButton.setEnabled(false);return;}
            live(false);
        });
        Button filterButton=new Button(this);filterButton.setText("Фильтр модема (emdlogger)");page.addView(filterButton);
        filterButton.setOnClickListener(v->modemFilter());
        CheckBox any=new CheckBox(this);any.setText("Любой процессор MediaTek (без проверки модема)");page.addView(any);
        any.setChecked(getSharedPreferences(UI_PREFS,0).getBoolean(AnyModem.PREF,false));
        any.setOnClickListener(v->anyModem(any));
        Button streamReport=new Button(this);streamReport.setText("Отчёт: что читается с этого модема");streamReport.setAllCaps(false);page.addView(streamReport);
        streamReport.setOnClickListener(v->streamReport());
        speedTestButton=new Button(this);
        speedTestButton.setText("Тест скорости · Яндекс");
        speedTestButton.setOnClickListener(v->showSpeedTest());
        page.addView(speedTestButton);
        state=label(page,"Готов к замеру",16);
        HorizontalScrollView tabScroll=new HorizontalScrollView(this);LinearLayout tabs=new LinearLayout(this);tabScroll.addView(tabs);page.addView(tabScroll);
        for(int i=0;i<NsgPages.NAMES.length;i++){int n=i;Button b=new Button(this);b.setText(NsgPages.NAMES[i]);b.setAllCaps(false);b.setOnClickListener(v->{livePage=n;showPage();});tabs.addView(b);}
        ScrollView scroll=new ScrollView(this);page.addView(scroll);
        LinearLayout details=new LinearLayout(this);details.setOrientation(1);scroll.addView(details);
        cells=label(details,"LTE / NR",16);debug=label(details,"",14);debug.setTextIsSelectable(true);
        screens=new FrameLayout(this);
        screens.addView(radioPage,new FrameLayout.LayoutParams(-1,-1));
        setContentView(screens);
        screens.setOnApplyWindowInsetsListener((v,in)->{int q=devMode?p:0;v.setPadding(q+in.getSystemWindowInsetLeft(),q+in.getSystemWindowInsetTop(),q+in.getSystemWindowInsetRight(),q+in.getSystemWindowInsetBottom());return in;});
        String last=getPreferences(0).getString("last",null);
        if(last!=null) log=new File(getFilesDir(),last);
        saveButtons();
        toggle.setOnClickListener(v->{if(loop!=null) stop();else permissions();});
        export.setOnClickListener(v->{if(askParts(log))return;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,log.getName());startActivityForResult(i,SAVE);});
        setDevMode(getSharedPreferences(UI_PREFS,0).getBoolean(DEV_MODE,false));
        adopt();
        if(saved==null)leaving=false;else if(leaving){finishAndRemoveTask();return;}
        if(saved==null)askPermissions();else ui.postDelayed(this::autoConnect,2000);
        if(liveSession==null)lostRecording();
    }

    // ---------- normal (graphic) view; the text view above is the developer mode ----------
    private static final String UI_PREFS="ui", DEV_MODE="dev_mode", AUTO_CONNECT="auto_connect",LIGHT="light",LARGE="large",SPLIT="chart_split",HIDDEN="chart_hidden",PAGE_ORDER="page_order_";
    /** The screen that is there now, for «Выйти» in the notification. */
    private static java.lang.ref.WeakReference<RadioActivity> open=new java.lang.ref.WeakReference<>(null);
    /** False without a screen: the caller stops the modem itself. */
    static boolean leaveNow() {
        RadioActivity a=open.get();
        if(a==null||a.isDestroyed()||a.isFinishing())return false;
        a.leave();
        return true;
    }
    private LinearLayout devPage, normalPage;
    private RadioGraphView graph;
    private TextView startButton, recordButton, menuButton, simButton, panelStatus, footRecord;
    private PageDots expertDots;
    private final java.util.List<Integer> dotPages=new java.util.ArrayList<>();
    /** Modem data on the screen, not only a running capture. */
    /** The modem is not connected: only the pages and fields Android can fill. */
    private boolean bare;
    private boolean modemShown, checkingRoot, noRoot, autoDone;
    /** «Выход» was chosen: nothing connects again until the next start. Static: a rotation meanwhile makes a new activity. */
    private static volatile boolean leaving;
    private android.app.Dialog leavingDialog;
    private android.app.Dialog panel;
    private int shownSim;
    private ScrollView graphScroll;
    private int radioPanel; // the last LTE page
    private final int[] panels=new int[GsmSwitch.SETS]; // the last page of each set but LTE
    private static final String[] PANEL_KEYS={"radioPanel","gsmPanel","nr5gPanel","umtsPanel","nsaPanel"};
    private final GsmSwitch network=new GsmSwitch();

    /** Connect as soon as the capture that is being stopped has given the modem back. */
    private boolean connectNext;
    /** The recording was asked for before the modem was connected. */
    private boolean recordNext;
    private long liveStartedMs;
    private boolean devMode, resumed;
    private AndroidRadio androidRadio;
    private final Runnable graphTick=new Runnable(){public void run(){
        if(!resumed&&!collecting()){tickAt=0;return;}
        stood();
        boolean wait=swipe.busy();refreshGraph();ui.postDelayed(this,wait?120:1000);}};
    static final String BACKGROUND="background";
    /** Setting: the station and the address under the cells of the tables. */
    private static final String NEAR="near_addresses",COMPACT="only_received";
    private boolean background(){return getSharedPreferences(UI_PREFS,0).getBoolean(BACKGROUND,true);}
    /** The data go on while the phone is locked: a session of the modem, or the phone asked under the service. */
    private boolean collecting(){return background()&&(liveSession!=null||CaptureService.phone);}
    private long tickAt,longestStop;
    private boolean stopTold;
    /** A phone that puts the application to sleep in spite of the service leaves a hole in the charts: it is told, not drawn over. */
    private void stood(){
        long now=SystemClock.elapsedRealtime();
        if(tickAt>0&&now-tickAt>longestStop)longestStop=now-tickAt;
        tickAt=now;
    }
    private void tellStop(){
        if(longestStop<20000||stopTold)return;
        stopTold=true;
        new android.app.AlertDialog.Builder(this).setTitle("Телефон усыплял приложение")
            .setMessage("При закрытом экране сбор стоял "+longestStop/1000+" с, поэтому на графике разрыв. Откройте настройки приложения: «Контроль активности» (батарея) → «Нет ограничений».")
            .setNegativeButton("Позже",null).setPositiveButton("Настройки",(d,w)->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:"+getPackageName())))).show();
    }
    static RadioState.Snap shown(){RadioActivity a=open.get();return a==null||a.isDestroyed()?null:a.shownSnap;}

    private void buildNormalPage(){
        float dp=getResources().getDisplayMetrics().density;
        normalPage=new LinearLayout(this);normalPage.setOrientation(1);normalPage.setBackgroundColor(Look.fill(RadioGraph.BG));
        radioPage.addView(normalPage,new LinearLayout.LayoutParams(-1,-1));
        graph=new RadioGraphView(this);
        ScrollView sc=new GraphScroll(this,graph);
        graphScroll=sc;
        if(!Help.loaded())
            try { Help.load(getAssets().open("help.txt")); }
            catch(java.io.IOException e) { android.util.Log.e("RadioLab","help",e); }
        graph.slid=()->getSharedPreferences(UI_PREFS,0).edit().putFloat(SPLIT,ChartHand.split).apply();
        graph.toggled=()->getSharedPreferences(UI_PREFS,0).edit().putStringSet(HIDDEN,new java.util.HashSet<>(ChartHand.hidden)).apply();
        graph.explain=this::explain;graph.arrange=this::arrangePages;
        graph.opened=item->{ if(item instanceof LteSignal)showSignal((LteSignal)item);else if(item instanceof FaultLog.Fault)showText(((FaultLog.Fault)item).title,((FaultLog.Fault)item).text); };
        graph.screenAudit=()->liveSession==null?null:liveSession.screenAudit;
        // The neighbour that slides in; the page itself stays in one view.
        side=new RadioGraphView(this);side.share(graph);
        sideScroll=new GraphScroll(this,side);sideScroll.setVisibility(View.INVISIBLE);
        swipe=new PageSwipe(this,new PageSwipe.Pages() {
            @Override public View current() { return mapShown?map:graphScroll; }
            @Override public boolean map() { return mapShown; }
            @Override public View beside(int way) { return besidePage(way); }
            @Override public void settled(int way,boolean turned) { settledPage(turned); }
        });
        PageSwipe middle=swipe;
        middle.addView(sideScroll,new FrameLayout.LayoutParams(-1,-1));
        middle.addView(sc,new FrameLayout.LayoutParams(-1,-1));
        map=new MapPage(this,files,version());map.reader=this::showText;map.setVisibility(View.GONE);
        middle.addView(map,new FrameLayout.LayoutParams(-1,-1));
        // Lying on its side the phone shows the map to the left of the pages.
        LinearLayout both=new LinearLayout(this);both.setBaselineAligned(false);
        mapSide=new FrameLayout(this);mapSide.setVisibility(View.GONE);
        both.addView(mapSide,new LinearLayout.LayoutParams(0,-1,1));
        both.addView(middle,new LinearLayout.LayoutParams(0,-1,1));
        normalPage.addView(both,new LinearLayout.LayoutParams(-1,0,1));
        // The station the phone is on, under every page; without a base it takes no room.
        stationLine=new TextView(this);stationLine.setTextSize(Look.large?14:12);stationLine.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        stationLine.setGravity(Gravity.CENTER);stationLine.setPadding((int)(8*dp),(int)(3*dp),(int)(8*dp),(int)(3*dp));stationLine.setVisibility(View.GONE);
        stationLine.setOnClickListener(v->showMap(true));
        normalPage.addView(stationLine,new LinearLayout.LayoutParams(-1,-2));
        // The speed test: a line of its own only while it runs and shortly after.
        TextView speedLine=new TextView(this);speedLine.setTextSize(Look.large?15:13);speedLine.setFontFeatureSettings("tnum");speedLine.setMaxLines(2);
        speedLine.setGravity(Gravity.CENTER);speedLine.setPadding((int)(8*dp),(int)(3*dp),(int)(8*dp),(int)(3*dp));
        normalPage.addView(speedLine,new LinearLayout.LayoutParams(-1,-2));
        // Nothing above the page: the controls are in the panel behind ☰, in one line with the dots.
        LinearLayout foot=new LinearLayout(this);foot.setBaselineAligned(false);
        int high=(int)(36*dp);
        menuButton=footer("☰",20);menuButton.setOnClickListener(v->showPanel());
        foot.addView(menuButton,new LinearLayout.LayoutParams((int)(46*dp),high));
        footRecord=footer("●",20);footRecord.setFontFeatureSettings("tnum");footRecord.setMaxLines(2);footRecord.setOnClickListener(v->recordFromFoot());
        foot.addView(footRecord,new LinearLayout.LayoutParams((int)(52*dp),high));
        expertDots=new PageDots(this,this::pickDot);
        expertDots.setOnClickListener(v->chooseRadioPanel());
        foot.addView(expertDots,new LinearLayout.LayoutParams(0,high,1));
        TextView speedButton=footer("▼▲",14);speedButton.setFontFeatureSettings("tnum");speedButton.setMaxLines(2);
        foot.addView(speedButton,new LinearLayout.LayoutParams((int)(52*dp),high));
        speed=new SpeedPanel(this,speedHost,speedButton,speedLine);
        simButton=footer("SIM 1",12);simButton.setFontFeatureSettings("tnum");simButton.setMaxLines(2);
        simButton.setOnClickListener(v->pickSim(1-shownSim));
        foot.addView(simButton,new LinearLayout.LayoutParams((int)(56*dp),high));
        normalPage.addView(foot,new LinearLayout.LayoutParams(-1,-2));
        buildPanel(dp);
        selectSim(getPreferences(0).getInt("displaySlot",0)==1?1:0);
        network.slot=shownSim;
        for(int set=1;set<panels.length;set++)panels[set]=Math.max(0,Math.min(GsmSwitch.titles(set).length-1,getPreferences(0).getInt(PANEL_KEYS[set],0)));
        int saved=getPreferences(0).getInt("radioPanel",0);
        setRadioPanel(Math.max(0,Math.min(ExpertLte.TITLES.length-1,saved)));
        showMap(getPreferences(0).getBoolean("map",false));
        arrange(getResources().getConfiguration());
    }

    private SpeedPanel speed;
    private final SpeedPanel.Host speedHost=new SpeedPanel.Host() {
        public TextView chip(String text) { return RadioActivity.this.chip(text); }
        public TextView heading(LinearLayout box,String title,float dp) { return RadioActivity.this.heading(box,title,dp); }
        public void tiles(LinearLayout box,TextView[] items,int height,int gap) { RadioActivity.this.tiles(box,items,height,gap); }
        public void mark(TextView t,boolean selected) { RadioActivity.this.mark(t,selected); }
        public RadioState.Snap snap() { return resumed&&!devMode?shownSnap:liveSession==null?null:liveSession.snapshot(root.isChecked()); }
        public android.location.Location place() { return androidRadio==null?null:androidRadio.place(); }
        public void journal(String line) { if(liveSession!=null)liveSession.markSpeedTest(line); }
        public void portal() { showSpeedTest(); }
        public void record() { recordFromFoot(); }
        public boolean recording() { return liveSession!=null&&liveSession.recording(); }
        public String recordText() { return recording()?recordButton.getText().toString():recordNext?"● Ждём модем…":"● Начать запись"; }
        public void export(File table) {
            Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"speed-"+System.currentTimeMillis()+".csv");
            try { startActivityForResult(i,SAVE_SPEED); } catch(android.content.ActivityNotFoundException e) { note("На телефоне нет приложения для выбора файла"); }
        }
    };

    private FrameLayout mapSide;
    /** The map stands beside the pages and is not one of them. */
    private boolean wide;
    @Override public void onConfigurationChanged(android.content.res.Configuration to) { super.onConfigurationChanged(to);arrange(to); }
    private void arrange(android.content.res.Configuration to) {
        boolean lying=to.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        if(lying==wide)return;
        swipe.finish();
        ((ViewGroup)map.getParent()).removeView(map);
        map.setTranslationX(0);graphScroll.setTranslationX(0);
        if(lying) {
            boolean asPage=mapShown;
            mapShown=false;wide=true;
            mapSide.addView(map,new FrameLayout.LayoutParams(-1,-1));
            mapSide.setVisibility(View.VISIBLE);map.setVisibility(View.VISIBLE);graphScroll.setVisibility(View.VISIBLE);
            getPreferences(0).edit().putBoolean("map",asPage).apply();
            dots(network.set,shownPage());
        } else {
            wide=false;
            swipe.addView(map,new FrameLayout.LayoutParams(-1,-1));mapSide.setVisibility(View.GONE);
            showMap(getPreferences(0).getBoolean("map",false));
        }
        if(resumed)refreshGraph();
    }

    /** «За рулём»: over everything, a touch or «назад» closes it. */
    private android.app.Dialog drive;
    private void showDrive() {
        final CanvasPainter ink=new CanvasPainter();
        View page=new View(this) {
            @Override protected void onDraw(android.graphics.Canvas c) {
                ink.canvas=c;
                String place=shownSnap==null||shownSnap.sims[shownSim].empty()?null:map.station();
                DriveScreen.draw(ink,shownSnap,shownSim,place,liveSession!=null&&liveSession.recording(),getWidth(),getHeight(),getResources().getDisplayMetrics().density);
                ink.canvas=null;
            }
        };
        page.setKeepScreenOn(true);page.setContentDescription("За рулём. Касание закрывает");
        drive=new android.app.Dialog(this,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        drive.setContentView(page);page.setOnClickListener(v->drive.dismiss());
        drive.setOnDismissListener(x->{ driveView=null; });
        driveView=page;drive.show();
    }
    private View driveView;

    /** The colours are set when the views are made: they are made anew. The capture goes on. */
    private void look(String key,boolean on) {
        getSharedPreferences(UI_PREFS,0).edit().putBoolean(key,on).apply();
        panel.dismiss();recreate();
    }

    private MapPage map;
    private boolean mapShown;
    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(),0).versionName; } catch(PackageManager.NameNotFoundException e) { return "0"; }
    }
    /** The map is the last page of every set; the page under it stays chosen. */
    private void showMap(boolean on) {
        if(wide)return;
        mapShown=on;
        getPreferences(0).edit().putBoolean("map",on).apply();
        map.setVisibility(on?View.VISIBLE:View.GONE);
        graphScroll.setVisibility(on?View.INVISIBLE:View.VISIBLE);
        if(on&&resumed)refreshGraph(); // Not while the screen is still being built.
        dots(network.set,shownPage());
    }
    private PageSwipe swipe;
    private TextView stationLine;
    private ScrollView sideScroll;
    private RadioGraphView side;
    private RadioState.Snap shownSnap;
    private String shownHint="",shownSource="android_only";
    private static final int MAP=Integer.MAX_VALUE;
    private int besideTo;
    /** The pages go round: after the map comes the first one again. */
    private View besidePage(int way) {
        int set=network.set,page=shownPage(),last=GsmSwitch.titles(set).length;
        if(goTo!=null)besideTo=goTo;
        else if(mapShown)besideTo=way>0?GsmSwitch.step(set,-1,1,bare):GsmSwitch.step(set,last,-1,bare);
        else { besideTo=GsmSwitch.step(set,page,way,bare);if(besideTo==page)besideTo=!wide?MAP:way>0?GsmSwitch.step(set,-1,1,bare):GsmSwitch.step(set,last,-1,bare); }
        if(besideTo==MAP) { map.setVisibility(View.VISIBLE);return map; }
        side.selectSlot(shownSim);
        side.showExpert(besideTo,set);
        if(shownSnap!=null)side.show(shownSnap,shownHint,shownSource);
        sideScroll.scrollTo(0,0);sideScroll.setVisibility(View.VISIBLE);
        return sideScroll;
    }
    private void pickDot(int place,boolean led) {
        swipe.finish();
        if(place>=dotPages.size())return;
        int to=dotPages.get(place),from=dotPages.indexOf(mapShown?MAP:shownPage());
        if(place==from)return;
        if(led) { besideTo=to;settledPage(true); }
        else { goTo=to;swipe.turn(place>from?1:-1);goTo=null; }
    }
    /** The page of a tapped dot, only while the slide to it is set up. */
    private Integer goTo;
    private void settledPage(boolean turned) {
        if(turned) {
            int to=besideTo;
            if(to==MAP)showMap(true);
            else {
                if(mapShown)showMap(false);
                setPanel(network.set,to);
                if(shownSnap!=null)graph.show(shownSnap,shownHint,shownSource);
            }
        }
        sideScroll.setVisibility(View.INVISIBLE);
        if(!mapShown&&!wide)map.setVisibility(View.GONE);
    }

    private TextView footer(String text,int size) {
        TextView t=new TextView(this);t.setText(text);t.setTextColor(Look.ink(RadioGraph.DIM));t.setTextSize(size);
        t.setGravity(Gravity.CENTER);t.setMaxLines(1);
        return t;
    }

    /** By hand: kept for the next start, unlike the SIM of a 2G call that comes to the screen by itself. */
    private void pickSim(int slot) {
        getPreferences(0).edit().putInt("displaySlot",slot).apply();
        int before=network.set;
        network.choose(slot);
        selectSim(slot);
        if(before!=network.set)showPages();
    }

    private int wantedPage() { return network.set==GsmSwitch.LTE?radioPanel:panels[network.set]; }
    private int shownPage() { return GsmSwitch.fit(network.set,wantedPage(),bare); }
    private void showPages() { setPanel(network.set,wantedPage()); }
    /** Pages without anything to show leave the dots and the swipe; the page chosen before comes back with the modem. */
    private void setBare(boolean on) {
        if(on==bare)return;
        bare=on;
        showPages();
    }
    private void setPanel(int set,int page) { if(set==GsmSwitch.LTE)setRadioPanel(page);else setNetworkPanel(set,page); }

    private void selectSim(int slot) {
        shownSim=slot;
        graph.selectSlot(slot);
        simLabel();
    }

    /** The SIM and under it where its data come from. */
    private void simLabel() {
        boolean on=modemShown||liveSession!=null;
        String mode=modemShown?"модем":on?"модем…":checkingRoot?"root?":"Android";
        android.text.SpannableStringBuilder t=new android.text.SpannableStringBuilder("SIM "+(shownSim+1)+"\n");
        int at=t.length();
        t.append(mode);
        t.setSpan(new android.text.style.RelativeSizeSpan(.8f),at,t.length(),0);
        t.setSpan(new android.text.style.ForegroundColorSpan(Look.ink(modemShown?RadioGraph.GREEN:0xffffbc41)),at,t.length(),0);
        if(!t.toString().contentEquals(simButton.getText()))simButton.setText(t);
        simButton.setContentDescription("Показана SIM "+(shownSim+1)+", режим: "+mode+". Переключить SIM");
    }

    private boolean automatic() { return getSharedPreferences(UI_PREFS,0).getBoolean(AUTO_CONNECT,true); }

    private void setAutomatic(boolean on) {
        getSharedPreferences(UI_PREFS,0).edit().putBoolean(AUTO_CONNECT,on).apply();
        autoDone=true;
        if(on)connect();
        else note("Модем подключается только кнопкой «Подключить модем»");
    }


    /** Once at the start and when the setting is turned on. After «Отключиться» only the button connects again. */
    private void autoConnect() {
        if(leaving||autoDone||!automatic()||!root.isChecked())return;
        autoDone=true;connect();
    }

    /** Root first: without it the capture cannot start and the screen stays on what Android tells. */
    private void connect() {
        if(liveSession!=null&&liveSession.stopping()&&!leaving){connectNext=true;return;}
        if(leaving||liveSession!=null||loop!=null||checkingRoot||isDestroyed())return;
        checkingRoot=true;noRoot=false;
        state.setText("Проверяем root…");refreshGraph();
        new Thread(()->{
            boolean ok=RootRadio.available();
            ui.post(()->{
                checkingRoot=false;
                if(leaving||isDestroyed()||liveSession!=null||loop!=null)return;
                noRoot=!ok;
                if(ok) { live(true);note("Режим: модем"); }
                else { state.setText("root не предоставлен");note(recordNext?"Запись не начата: root не предоставлен":"Режим: Android · root не предоставлен");recordNext=false; }
                refreshGraph();
            });
        },"root-check").start();
    }

    /** Panel from the bottom edge: connection, recording, SIM, settings, files. */
    private void buildPanel(float dp) {
        // The texts of these come with every beat of the graph; the menu shows them.
        startButton=chip("");recordButton=chip("● Запись");
        panelStatus=new TextView(this);
        menu=new MenuView(this,menuHost);
        ScrollView scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);scroll.addView(menu);
        panel=new android.app.Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
        panel.setContentView(scroll);
        panel.setCanceledOnTouchOutside(true);
        Window window=panel.getWindow();
        android.graphics.drawable.GradientDrawable sheet=Raised.sheet(dp);sheet.setColors(MenuCard.back());window.setBackgroundDrawable(sheet);
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    private MenuView menu;
    private final SettingsMenu.Host menuHost=new SettingsMenu.Host() {
        private android.content.SharedPreferences kept() { return getSharedPreferences(UI_PREFS,0); }
        private android.content.SharedPreferences filters() { return getSharedPreferences(ModemFilter.PREFS,0); }
        public String version() { return "версия "+RadioActivity.this.version(); }
        public String status() { return panelStatus.getText().toString(); }
        public int lamp() { return modemShown?MenuCard.GREEN:liveSession!=null?MenuCard.AMBER:MenuCard.GREY; }
        public boolean running() { return liveSession!=null; }
        public boolean canStart() { return startButton.isEnabled(); }
        public String recordText() { return recordButton.getText().toString(); }
        public boolean recording() { return liveSession!=null&&liveSession.recording(); }
        public int sim() { return shownSim; }
        public void sim(int slot) { pickSim(slot); }
        public boolean map() { return mapShown; }
        public boolean wide() { return wide; }
        public String locks() { return LockPage.active(RadioActivity.this); }
        public String trial() { return !kept().getBoolean(AnyModem.PREF,false)?"":liveSession!=null&&liveSession.unproven()?"Процессор не проверен: числа могут быть неверны":"Любой процессор MediaTek"; }
        private String name(String key) {
            switch(key) {
                case SettingsMenu.AUTO: return AUTO_CONNECT;
                case SettingsMenu.TAKEN: return LiveSession.TAKE;
                case SettingsMenu.ONLY: return COMPACT;
                case SettingsMenu.NEAR: return RadioActivity.NEAR;
                case SettingsMenu.LIGHT: return RadioActivity.LIGHT;
                case SettingsMenu.LARGE: return RadioActivity.LARGE;
                case SettingsMenu.LOUD: return CaptureService.SOUND;
                case SettingsMenu.VIBRATE: return CaptureService.VIBRATE;
                default: return BACKGROUND;
            }
        }
        public boolean on(String key,boolean otherwise) { return key.equals(SettingsMenu.ALL)?ModemFilter.all(filters()):key.equals(SettingsMenu.BACK)?background():kept().getBoolean(name(key),otherwise); }
        public void flip(String key,boolean on) {
            if(key.equals(SettingsMenu.LIGHT)||key.equals(SettingsMenu.LARGE)) { look(name(key),on);return; }
            if(key.equals(SettingsMenu.AUTO)) { setAutomatic(on);return; }
            if(key.equals(SettingsMenu.ALL)) {
                ModemFilter.all(filters(),on);
                note((on?"Все данные включены":"Набор NSG выключен: часть данных 4G и 5G пропадёт после перезагрузки телефона")+(liveSession!=null?" · со следующего подключения к модему":""));
                return;
            }
            kept().edit().putBoolean(name(key),on).apply();
            switch(key) {
                case SettingsMenu.TAKEN: note(on?"Если модем занят, Радиолаб заберёт его. Запись в другой программе прервётся":"Если модем занят, Радиолаб только сообщит об этом");break;
                case SettingsMenu.BACK: CaptureService.phone(RadioActivity.this,on&&missingPermissions().isEmpty());break;
                case SettingsMenu.ONLY: RadioGraphView.compact=on;refreshGraph();break;
                case SettingsMenu.NEAR: refreshGraph();break;
                case SettingsMenu.LOUD: if(on)CaptureService.sound(Alerts.DROP);break;
                case SettingsMenu.VIBRATE: if(on)CaptureService.vibrate(RadioActivity.this,Alerts.DROP);break;
            }
        }
        public void go(String what) {
            panel.dismiss();
            switch(what) {
                case SettingsMenu.START: connectToggle();break;
                case SettingsMenu.RECORD: recordToggle();break;
                case SettingsMenu.MAP_PAGE: showMap(!mapShown);break;
                case SettingsMenu.DRIVE: showDrive();break;
                case SettingsMenu.PAGES: arrangePages();break;
                case SettingsMenu.LOCKS: new LockPage(RadioActivity.this,getPreferences(0).getInt("displaySlot",0)==1?1:0).show();break;
                case SettingsMenu.TRIAL: streamReport();break;
                case SettingsMenu.SITES: map.importSites();break;
                case SettingsMenu.ABOUT: About.show(RadioActivity.this,RadioActivity.this.version());break;
                default: service(java.util.Arrays.asList(SettingsMenu.DEVELOPER,SettingsMenu.SPEED,SettingsMenu.JOURNAL,SettingsMenu.RAW,SettingsMenu.TRACK,SettingsMenu.SEND,SettingsMenu.QUEUE,SettingsMenu.DSP,SettingsMenu.DICTIONARY,SettingsMenu.EXIT).indexOf(what));
            }
        }
    };

    private void showPanel() {
        refreshGraph();
        menu.update();
        panel.show();
    }

    private TextView heading(LinearLayout box,String title,float dp) {
        TextView t=new TextView(this);t.setText(title);t.setTextColor(Look.ink(RadioGraph.DIM));t.setTextSize(12);
        t.setPadding((int)(2*dp),(int)(12*dp),0,0);
        box.addView(t);
        return t;
    }

    /** Two equal columns. */
    private void tiles(LinearLayout box,TextView[] items,int height,int gap) {
        for(int i=0;i<items.length;i+=2) {
            // Aligned by text, a one-line and a two-line tile would shift and be cut.
            LinearLayout row=new LinearLayout(this);row.setBaselineAligned(false);
            for(int k=0;k<2;k++) {
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,height,1);
                if(k==1)lp.leftMargin=gap;
                if(i+k<items.length)items[i+k].setAutoSizeTextTypeUniformWithConfiguration(9,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
                row.addView(i+k<items.length?items[i+k]:new View(this),lp);
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=gap;
            box.addView(row,lp);
        }
    }

    /** Thin outline, regular weight; the text shrinks before it is cut. */
    private TextView chip(String text) {
        float dp=getResources().getDisplayMetrics().density;
        TextView t=new TextView(this);t.setText(text);t.setTextColor(Look.ink(RadioGraph.TEXT));t.setTextSize(14);t.setGravity(Gravity.CENTER);
        t.setPadding((int)(8*dp),0,(int)(8*dp),0);t.setMaxLines(2);
        t.setBackground(Raised.button(dp,RadioGraph.TEXT,true));Raised.wave(t,dp);
        return t;
    }

    private void outline(TextView t,int color,boolean enabled) {
        t.setEnabled(enabled);t.setAlpha(enabled?1f:0.45f);t.setTextColor(Look.ink(color));
        Raised.tint((android.graphics.drawable.GradientDrawable)t.getBackground(),getResources().getDisplayMetrics().density,color,true);
    }

    private void mark(TextView t,boolean selected) { outline(t,selected?0xff13c5dd:RadioGraph.TEXT,true); }

    private void chooseRadioPanel() {
        java.util.List<String> shown=new java.util.ArrayList<>();
        java.util.List<int[]> pages=new java.util.ArrayList<>();
        int at=-1;
        for(int set=0;set<GsmSwitch.SETS;set++) {
            if(!network.offers(set))continue;
            for(int i:PageOrder.shown(set,bare)) {
                if(set==network.set&&i==shownPage())at=pages.size();
                shown.add(GsmSwitch.title(set,i));pages.add(new int[]{set,i});
            }
        }
        final int now=mapShown?shown.size():at;
        shown.add("Карта · заезд и площадки");
        new android.app.AlertDialog.Builder(this).setTitle("Экран")
            .setSingleChoiceItems(shown.toArray(new String[0]),now,(d,w)->{if(w==pages.size())showMap(true);else pickPage(pages.get(w)[0],pages.get(w)[1]);d.dismiss();})
            .setNegativeButton("Закрыть",null).show();
    }

    /** Fields of one signalling message as a tree, over the list. */
    private void showSignal(LteSignal m) {
        new Thread(()->{
            RrcTree tree=RrcTree.shared;
            if(tree==null)
                try { RrcTree.shared=tree=new RrcTree(getAssets().open("lte_rrc.bin")); }
                catch(java.io.IOException e) { /* The header is shown without the fields. */ }
            if(NasTree.shared==null)
                try { NasTree.shared=new NasTree(getAssets().open("nas.txt")); }
                catch(java.io.IOException e) { /* The short form stays. */ }
            if(RrcTree.umts==null&&UmtsRrc.accepts(m.type))
                try { RrcTree.umts=new RrcTree(getAssets().open("umts_rrc.bin")); }
                catch(java.io.IOException e) { /* The same. */ }
            if(RrcTree.nr==null&&NrScan.accepts(m.type))
                try { RrcTree.nr=new RrcTree(getAssets().open("nr_rrc.bin")); }
                catch(java.io.IOException e) { /* The same. */ }
            String details=m.details(tree);
            runOnUiThread(()->showText(m.name,details));
        },"rrc-details").start();
    }
    /** A long text of fixed width, to scroll both ways and to copy. */
    /** What the parameter under a long press means. */
    private void explain(Help.Now e) {
        if(isFinishing()||isDestroyed())return;
        help=HelpView.show(this,graph,e);
    }
    private android.app.Dialog help,board;
    /** The pages as tiles, to be put in another order; the finger may still be on the page. */
    private void arrangePages() {
        if(isFinishing()||isDestroyed()||board!=null&&board.isShowing())return;
        if(help!=null)help.dismiss();
        swipe.finish();
        final int set=network.set;
        board=PageBoard.show(this,set,shownPage(),bare,new PageBoard.Host() {
            public void draw(GraphPainter p,int page) { graph.small(p,page,set,PageBoard.WIDE,PageBoard.HIGH); }
            public void open(int page) { pickPage(set,page); }
            public void changed() {
                getSharedPreferences(UI_PREFS,0).edit().putString(PAGE_ORDER+set,PageOrder.save(set)).apply();
                if(set==network.set)dots(set,shownPage());
            }
        });
    }

    private void showText(String title,String details) {
        if(isFinishing()||isDestroyed())return;
        float dp=getResources().getDisplayMetrics().density;
        int pad=(int)(12*dp);
        TextView body=new TextView(this);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(12);
        body.setTextColor(Look.ink(RadioGraph.TEXT));
        body.setTextIsSelectable(true);
        body.setPadding(pad,pad,pad,pad);
        body.setText(details);
        android.widget.HorizontalScrollView wide=new android.widget.HorizontalScrollView(this);
        wide.addView(body);
        android.widget.ScrollView tall=new android.widget.ScrollView(this);
        tall.setBackgroundColor(Look.fill(RadioGraph.BG));
        tall.addView(wide);
        android.app.AlertDialog box=new android.app.AlertDialog.Builder(this).setView(tall)
            .setPositiveButton("Копировать",(d,w)->{
                ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(android.content.ClipData.newPlainText(title,details));
                Toast.makeText(this,"Скопировано",Toast.LENGTH_SHORT).show();
            }).setNegativeButton("Закрыть",null).show();
        if(box.getWindow()!=null)box.getWindow().setLayout(-1,-2);
    }

    /** By hand. */
    private void pickPage(int set,int page) {
        if(!network.offers(set))return; // The network has changed while the list was open.
        network.pages(set);
        if(mapShown)showMap(false);
        setPanel(set,page);
    }

    private void setNetworkPanel(int set,int page) {
        panels[set]=page;
        getPreferences(0).edit().putInt(PANEL_KEYS[set],page).apply();
        page=shownPage();
        graph.showExpert(page,set);
        graphScroll.scrollTo(0,0);
        dots(set,page);
    }

    private void setRadioPanel(int page) {
        radioPanel=page;
        getPreferences(0).edit().putInt("radioPanel",page).apply();
        page=GsmSwitch.fit(GsmSwitch.LTE,page,bare);
        graph.showExpert(page,GsmSwitch.LTE);
        graphScroll.scrollTo(0,0);
        dots(GsmSwitch.LTE,page);
    }

    private void dots(int set,int page) {
        java.util.List<String> names=new java.util.ArrayList<>();
        dotPages.clear();
        for(int i:PageOrder.shown(set,bare)) {
            dotPages.add(i);names.add(GsmSwitch.title(set,i));
        }
        if(!wide) { dotPages.add(MAP);names.add("Карта"); }
        expertDots.set(names.toArray(new String[0]),Math.max(0,dotPages.indexOf(mapShown?MAP:page)));
    }

    private void note(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }

    private void driveReport(){
        final File selected = log;
        if (busyLog() || selected == null || !selected.isFile() ||
                !selected.getName().matches("live-[0-9]+\\.jsonl") ||
                (liveSession != null && liveSession.recording())) {
            Toast.makeText(this, "Сначала завершите запись LTE в Радиолабе", Toast.LENGTH_LONG).show();
            return;
        }
        ReportProvider.choose(this,selected,false);
    }

    private static final long DSP_WINDOW_MS=20000;

    private void service(int action){
        switch(action){
            case 0: setDevMode(true); break;
            case 1: speed.open(); break;
            case 2: if(saveButtons()&&export.isEnabled())export.performClick();else note(busyLog()?"Идёт запись: сначала завершите её":"Журнала ещё нет: ☰ → «Запись»"); break;
            case 3: if(saveButtons()&&exportRaw.isEnabled())exportRaw.performClick();else note(busyLog()?"Идёт запись: сначала завершите её":"Сырого потока ещё нет: ☰ → «Запись»"); break;
            case 4: exportTrack.performClick(); break;
            case 5: driveReport(); break;
            case 6: cloud.open(log); break;
            case 7: recordToggle(true); break;
            case 8: saveDictionary(); break;
            case 9: exit(); break;
        }
    }

    private void anyModem(CheckBox box){
        boolean on=box.isChecked();
        if(!on){getSharedPreferences(UI_PREFS,0).edit().putBoolean(AnyModem.PREF,false).apply();state.setText("Проверка процессора включена. Действует со следующего подключения");return;}
        box.setChecked(false);
        new android.app.AlertDialog.Builder(this).setTitle("Любой процессор MediaTek")
            .setMessage("Радиолаб проверен только на MT6897. На другом процессоре он сам найдёт порт и службу журнала модема, попробует читать поток и составит отчёт.\n\n"
                +"Нужен root. Числа на экране могут быть неверны. Записи незнакомой версии пропускаются.\n\n"
                +"Модем получит набор команд, какие данные писать в журнал; он сбрасывается перезагрузкой телефона. Блокировки сот и частот на другом процессоре не работают.")
            .setPositiveButton("Включить",(d,w)->{getSharedPreferences(UI_PREFS,0).edit().putBoolean(AnyModem.PREF,true).apply();box.setChecked(true);
                state.setText(liveSession==null?"Готово. Нажмите «Подключить модем» в обычном виде":"Готово. Отключите модем и подключите снова");})
            .setNegativeButton("Отмена",null).show();
    }
    /** What the trial mode has found; before a connection only the phone is looked at. */
    private void streamReport(){
        if(!StreamCheck.last.isEmpty()||liveSession!=null){showStreamReport(StreamCheck.last.isEmpty()?"Отчёт появится через несколько секунд после подключения с включённым режимом «Любой процессор MediaTek».":StreamCheck.last);return;}
        note("Смотрим, что есть на телефоне…");
        new Thread(()->{AnyModem a=AnyModem.probe();String t=a.text();a.rest();runOnUiThread(()->showStreamReport(t));}).start();
    }
    private void showStreamReport(String text){
        if(isDestroyed()||isFinishing())return;
        new android.app.AlertDialog.Builder(this).setTitle("Что читается с модема").setMessage(text).setPositiveButton("Закрыть",null)
            .setNeutralButton("Отправить",(d,w)->startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT,"Радиолаб "+version()+"\n"+text),"Отправить отчёт"))).show();
    }

    private void setDevMode(boolean on){
        devMode=on;tickAt=0;
        getSharedPreferences(UI_PREFS,0).edit().putBoolean(DEV_MODE,on).apply();
        devPage.setVisibility(on?View.VISIBLE:View.GONE);
        normalPage.setVisibility(on?View.GONE:View.VISIBLE);
        int bg=on?Color.WHITE:Look.fill(RadioGraph.BG);
        radioPage.setBackgroundColor(bg);screens.setBackgroundColor(bg);
        getWindow().setStatusBarColor(bg);getWindow().setNavigationBarColor(bg);
        View decor=getWindow().getDecorView();
        int f=decor.getSystemUiVisibility();
        f=on||Look.light?f|View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR:f&~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        decor.setSystemUiVisibility(f);
        screens.requestApplyInsets();
        ui.removeCallbacks(graphTick);
        if(!on&&resumed)ui.post(graphTick);
    }

    private void exit(){
        if(leaving)return;
        if(liveSession==null||!liveSession.recording()){leave();return;}
        new android.app.AlertDialog.Builder(this).setTitle("Идёт запись").setMessage("Завершить запись, остановить модем и выйти? Запись сохранится.")
            .setPositiveButton("Выйти",(d,w)->leave()).setNegativeButton("Отмена",null).show();
    }
    /** The screen closes only when the capture has given the modem back, so NSG can take it at once. */
    private void leave(){
        if(leaving)return;
        leaving=true;connectNext=recordNext=false;
        if(speed!=null)speed.stop();
        stop();
        if(liveSession==null){finishAndRemoveTask();return;}
        leavingDialog=new android.app.AlertDialog.Builder(this).setMessage("Останавливаем модем…").setCancelable(false).show();
        liveSession.requestStop("exit");
        ui.postDelayed(()->{
            if(isDestroyed())return;
            Toast.makeText(getApplicationContext(),"Модем ещё не освобождён, остановка идёт в фоне",Toast.LENGTH_LONG).show();
            finishAndRemoveTask();
        },20000);
    }

    private void connectToggle(){
        if(liveSession!=null){connectNext=recordNext=false;liveSession.requestStop("user");liveButton.setEnabled(false);refreshGraph();return;}
        root.setChecked(true);
        connect();
    }

    private void recordToggle(){recordToggle(false);}

    /** One tap: with no connection the modem is connected first and the recording starts by itself. */
    private void recordFromFoot(){
        if(liveSession!=null&&!liveSession.stopping()){recordNext=false;recordToggle();return;}
        if(recordNext){recordNext=false;refreshGraph();return;}
        if(loop!=null){note("Сначала остановите замер Android");return;}
        if(!root.isChecked()){note("Для записи модема включите root в режиме разработчика");return;}
        recordNext=true;note("Подключаемся к модему, запись начнётся сама");connect();refreshGraph();
    }

    private void recordToggle(boolean dspWindow){
        LiveSession session=liveSession;
        if(session==null){note("Сначала нажмите ☰ → «Подключить модем»");return;}
        if(recordBusy)return;
        if(dspWindow&&session.recording()){
            Toast.makeText(this,"Сначала завершите текущую запись",Toast.LENGTH_SHORT).show();return;
        }
        recordBusy=true;
        if(session.recording()){
            new Thread(()->{
                try{session.stopRecording();}catch(IOException e){ui.post(()->{recordBusy=false;saveButtons();state.setText("Ошибка завершения записи: "+e.getMessage());});return;}
                ui.post(()->{recordBusy=false;if(isDestroyed())return;saveButtons();
                    state.setText("Запись сохранена · ☰ → «Облако»");refreshGraph();});
            }).start();
            return;
        }
        File f=new File(getFilesDir(),"live-"+System.currentTimeMillis()+".jsonl");
        File before=log;
        log=f;getPreferences(0).edit().putString("last",f.getName()).apply();
        export.setEnabled(false);exportRaw.setEnabled(false);
        new Thread(()->{
            try{session.startRecording(f,dspWindow);ui.post(()->{
                recordBusy=false;
                if(isDestroyed())return;
                refreshGraph();
                if(dspWindow){
                    Toast.makeText(this,"Диагностика DSP: 20 секунд",Toast.LENGTH_SHORT).show();
                    ui.postDelayed(()->{
                        if(!isDestroyed()&&liveSession==session&&log==f&&session.recording()) recordToggle();
                    },DSP_WINDOW_MS);
                }
            });}
            catch(IOException e){ui.post(()->{recordBusy=false;log=before;getPreferences(0).edit().putString("last",before==null?null:before.getName()).apply();saveButtons();state.setText("Ошибка записи: "+e.getMessage());});}
        }).start();
        refreshGraph();
    }

    private void refreshGraph(){
        if(devMode||isDestroyed())return;
        // A page on its way is only moved: the poll of the phone would make it stumble.
        if(swipe.busy())return;
        boolean running=liveSession!=null;
        startButton.setText(running?"Отключиться":"Подключить модем");
        outline(startButton,running?RadioGraph.RED:RadioGraph.GREEN,liveButton.isEnabled()||running);
        boolean rec=running&&liveSession.recording();
        long t=rec?liveSession.recordingMs()/1000:0;
        if(running&&liveSession.recordFailure!=null){
            String why=liveSession.recordFailure;liveSession.recordFailure=null;
            saveButtons();
            tell("Запись остановлена","Причина: "+why+". Всё записанное до этого сохранено: ☰ → «Сохранить журнал».");
        }
        String clock=t>=3600?String.format(java.util.Locale.ROOT,"%d:%02d:%02d",t/3600,t/60%60,t%60):String.format(java.util.Locale.ROOT,"%02d:%02d",t/60,t%60);
        recordButton.setText(rec?"■ Завершить "+clock:"● Запись");
        outline(recordButton,rec?RadioGraph.RED:RadioGraph.TEXT,running);
        menuButton.setTextColor(Look.ink(rec?RadioGraph.RED:running?RadioGraph.GREEN:RadioGraph.TEXT));
        String mark=rec?"■\n"+clock:recordNext?"●\nждём":"●";
        if(!mark.contentEquals(footRecord.getText()))footRecord.setText(mark);
        footRecord.setTextSize(mark.length()>1?11:20);footRecord.setTextColor(Look.ink(rec||recordNext?RadioGraph.RED:RadioGraph.DIM));
        footRecord.setContentDescription(rec?"Завершить запись, "+clock:"Начать запись журнала");
        menuButton.setContentDescription("Панель управления · "+(running?"модем подключён":"модем не подключён"));
        if(androidRadio==null)androidRadio=new AndroidRadio(getApplicationContext());
        RadioState.Sim[] android=androidRadio.read(SystemClock.elapsedRealtime());
        RadioState.Snap modem=running?liveSession.snapshot(root.isChecked()):null;
        // The worker can publish during the Android poll. Read the clock after taking both snapshots.
        long now=SystemClock.elapsedRealtime();
        RadioState.Snap snap=RadioState.merge(modem,android,androidRadio.dataSlot,now);
        snap.androidOnly=!running;
        if(!running)HeatReader.phone(getApplicationContext());
        snap.heat=Heat.view(now);LockPage.active(this);
        setBare(!running);
        modemShown=snap.fromModem;
        simLabel();
        String status=snap.fromModem?"Режим: модем · "+state.getText():
                !running?"Режим: Android · "+(noRoot?"нет root · ":"")+state.getText()
                :modem!=null?"Режим: модем · показан Android, пауза потока модема"
                :"Режим: модем · пока Android, "+(liveSession.helperStarted?"ждём первые данные модема":"запускаем захват")
                    +" · "+Math.max(0,(now-liveStartedMs)/1000)+" с";
        panelStatus.setText(status);
        if(panel.isShowing())menu.update();
        snap.gps=androidRadio.gpsLine(now);
        String hint=!missingPermissions().isEmpty()?"Нет разрешений на геолокацию и телефон: Android не сообщает соты":snap.fromModem?"Нет свежих измерений модема":"Нет данных Android о сети. Нажмите ☰ внизу → «Подключить модем» (нужен root)";
        String displaySource=snap.fromModem?"modem":!running?"android_only"
            :modem==null?"android_waiting":"android_stale";
        int before=network.set;
        if(network.update(snap)) {
            if(network.slot!=shownSim)selectSim(network.slot);
            if(network.set!=before)showPages();
        }
        map.update(snap,shownSim,androidRadio.place());
        if(snap!=null)snap.near=getSharedPreferences(UI_PREFS,0).getBoolean(NEAR,true)?map.near():null;
        // An empty SIM: the line of the station says why there is nothing on the page.
        boolean silent=snap.sims[shownSim].empty();
        String station=silent?hint:map.station();
        // It takes its room once and does not grow and shrink with every address: the page above would jump.
        if(station!=null)stationLine.setVisibility(View.VISIBLE);
        else if(stationLine.getVisibility()==View.VISIBLE)stationLine.setText(" ");
        if(stationLine.getLineCount()>stationLine.getMinLines())stationLine.setMinLines(Math.min(3,stationLine.getLineCount()));
        if(station!=null) { if(!station.contentEquals(stationLine.getText()))stationLine.setText(station);stationLine.setTextColor(Look.ink(!silent&&map.found()?MapDraw.LINE:0xff8a93a0)); }
        speed.show();
        shownSnap=snap;shownHint=hint;shownSource=displaySource;
        if(driveView!=null)driveView.invalidate();
        // Nobody sees a locked screen: only the data are taken.
        if(!mapShown&&resumed)graph.show(snap,hint,displaySource);
    }
    /** Shows which emdlogger filter is installed and offers the full one or the stock one back. */
    private void modemFilter(){
        if(liveSession!=null){state.setText("Остановите живой замер: смена фильтра перезапускает emdlogger");return;}
        state.setText("Проверка фильтра модема…");
        new Thread(()->{
            ModemFilter.State st=ModemFilter.status();
            runOnUiThread(()->{
                state.setText(st.text());
                if(st.error!=null)return;
                new android.app.AlertDialog.Builder(this).setTitle("Фильтр модема")
                    .setMessage(st.text()+"\n\nДля обычных замеров здесь ничего менять не нужно: достаточно ☰ → «Все данные (как NSG)».\n\nПолный фильтр (PLS_PS_ONLY + блоки ICD из пресета Default) отправляет модему все блоки явно: внутренних сообщений и MIPC в журнале больше. "
                        +"Перед установкой штатный файл сохраняется рядом (catcher_filter_PLS_PS_ONLY.radiolab-orig). emdlogger не перезапускается: "
                        +"при перезапуске и после перезагрузки телефона он сам ставит штатный фильтр из образа модема. Фильтр читается в начале замера.")
                    .setPositiveButton("Установить полный",(d,w)->filterAction(true))
                    .setNeutralButton("Вернуть штатный",(d,w)->filterAction(false))
                    .setNegativeButton("Ещё…",(d,w)->moreFilter()).show();
            });
        }).start();
    }
    /** Second menu: diagnostics and the ICD+ switch (filter commands sent into the stream at the start of a capture). */
    private void moreFilter(){
        android.content.SharedPreferences sp=getSharedPreferences(ModemFilter.PREFS,0);
        boolean on=sp.getBoolean(ModemFilter.ICD_PLUS,true);
        boolean verbose=sp.getBoolean(ModemFilter.EMD_VERBOSE,false);
        new android.app.AlertDialog.Builder(this).setTitle("Фильтр модема")
            .setItems(new String[]{"Диагностика",(on?"Выключить":"Включить")+" ICD+ (данные как у NSG) в замерах",
                    (verbose?"Выключить":"Включить")+" подробный журнал emdlogger",
                    "Сохранить раскладку кадров модема",
                    (sp.getBoolean(EmAsked.PREF,false)?"Выключить":"Включить")+" запрос скрытых данных (опыт)"},(d,w)->{
                if(w==0){diagnose();return;}
                if(w==3){saveLayout();return;}
                if(w==4){askEm(sp);return;}
                if(w==2){
                    sp.edit().putBoolean(ModemFilter.EMD_VERBOSE,!verbose).apply();
                    state.setText("Перезапуск emdlogger…");
                    new Thread(()->{
                        String msg;
                        try{msg=ModemFilter.setVerbose(!verbose);}catch(Exception e){msg="emdlogger: "+e.getMessage();}
                        String m=msg;runOnUiThread(()->state.setText(m));
                    }).start();
                    return;
                }
                sp.edit().putBoolean(ModemFilter.ICD_PLUS,!on).apply();
                state.setText(on?"ICD+ выключен для следующих замеров. Уже включённые в модеме сообщения остаются до перезагрузки телефона."
                    :"ICD+ включён: в начале замера модему отправляются команды ICD пресета Default, как это делает NSG (TA, RACH, мощность, модуляция, RLC/PDCP). "
                    +"Поток станет больше. Набор в модеме сохраняется до перезагрузки телефона.");
            }).show();
    }
    /** Off by default: unlike everything else here it is a command to the modem. */
    private void askEm(android.content.SharedPreferences sp){
        if(sp.getBoolean(EmAsked.PREF,false)){
            sp.edit().putBoolean(EmAsked.PREF,false).apply();
            state.setText("Запрос скрытых данных выключен");
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Запрос скрытых данных")
            .setMessage("Часть данных модем отдаёт только по запросу. Проверено: счётчики HSDPA и HSUPA в 3G. Остальные ответы пока только пишутся в журнал. "
                +"В начале замера программа попросит их той же командой, что и инженерное меню MediaTek (AT+EINFO), а в конце отменит запрос.\n\n"
                +"Это опыт. На обеих записях 3G с этим запросом модем переставал присылать саму соту: уровень остаётся только от Android, соседей нет. "
                +"Если связь начнёт пропадать или опустеют экраны, выключите этот пункт и перезагрузите телефон.")
            .setPositiveButton("Включить",(d,w)->{sp.edit().putBoolean(EmAsked.PREF,true).apply();state.setText("Запрос скрытых данных включён для следующих замеров");})
            .setNegativeButton("Отмена",null).show();
    }
    /** Snapshot of the logging set-up for comparing with NSG: run it while NSG is recording. */
    private void diagnose(){
        state.setText("Сбор диагностики…");
        new Thread(()->{
            String msg;
            try{msg=ModemFilter.diagnose();}catch(Exception e){msg="Диагностика: "+e.getMessage();}
            String m=msg;runOnUiThread(()->state.setText(m));
        }).start();
    }
    /** The modem's own names of the EM fields; the partition is only read. */
    private void saveLayout(){
        state.setText("Чтение раздела модема…");
        new Thread(()->{
            String msg;
            try{msg=ModemLayout.save(this);}catch(Exception e){msg="Раскладка кадров модема: "+e.getMessage();}
            String m=msg;runOnUiThread(()->{
                state.setText(m);
                if(!isFinishing())new android.app.AlertDialog.Builder(this).setTitle("Раскладка кадров модема").setMessage(m).setPositiveButton("OK",null).show();
            });
        }).start();
    }
    private void saveDictionary(){
        state.setText("Копируем словарь модема…");
        new Thread(()->{
            String msg;
            try{msg=ModemLayout.saveDictionary();}catch(Exception e){msg="Словарь модема: "+e.getMessage();}
            String m=msg;runOnUiThread(()->{
                state.setText(m);
                if(!isFinishing())new android.app.AlertDialog.Builder(this).setTitle("Словарь модема").setMessage(m).setPositiveButton("OK",null).show();
            });
        }).start();
    }
    private void filterAction(boolean full){
        state.setText(full?"Установка полного фильтра…":"Возврат штатного фильтра…");
        new Thread(()->{
            String msg;
            try{msg=full?ModemFilter.installFull(this):ModemFilter.restore();}
            catch(Exception e){msg="Фильтр модема: "+e.getMessage();}
            String text=msg+"\n"+ModemFilter.status().text();
            runOnUiThread(()->state.setText(text));
        }).start();
    }
    /** Precise location and phone state: without them Android hides the cell identities (CellInfo, PhysicalChannelConfig). */
    private List<String> missingPermissions(){
        List<String> m=new ArrayList<>();
        for(String n:NEEDED)if(checkSelfPermission(n)!=PackageManager.PERMISSION_GRANTED)m.add(n);
        return m;
    }
    private void askPermissions(){
        List<String> m=missingPermissions();
        if(!m.isEmpty())requestPermissions(NEEDED,AUTO_PERMS);
        else { checkLocationService();autoConnect(); }
    }
    private void checkLocationService(){
        android.location.LocationManager lm=getSystemService(android.location.LocationManager.class);
        if(lm==null||lm.isLocationEnabled())return;
        new android.app.AlertDialog.Builder(this).setTitle("Геолокация выключена")
            .setMessage("Пока геолокация выключена, Android не сообщает приложению обслуживающую соту. Данные модема это не затрагивает.")
            .setNegativeButton("Позже",null)
            .setPositiveButton("Включить",(d,w)->startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))).show();
    }
    private void permissionsDenied(){
        List<String> m=missingPermissions();
        boolean onlyPrecise=m.size()==1&&m.contains(Manifest.permission.ACCESS_FINE_LOCATION);
        String text=onlyPrecise?"Выдано только приблизительное местоположение. Для данных о сотах нужно точное: Разрешения → Местоположение → «Точное местоположение».":
            "Без доступа к местоположению (точному) и к телефону Android не отдаёт данные о сотах; сравнение с модемом будет пустым.";
        state.setText(onlyPrecise?"Нужно точное местоположение":"Разрешите точную геопозицию и доступ к телефону для чтения сот");
        new android.app.AlertDialog.Builder(this).setTitle("Разрешения").setMessage(text)
            .setNegativeButton("Позже",null)
            .setNeutralButton("Запросить снова",(d,w)->requestPermissions(NEEDED,AUTO_PERMS))
            .setPositiveButton("Настройки",(d,w)->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package",getPackageName(),null)))).show();
    }
    private File trackFile(boolean kml){
        if(log==null||!log.getName().startsWith("live-"))return null;
        File f=kml?LiveTrack.kmlFor(log):LiveTrack.csvFor(log);return f.isFile()?f:null;
    }
    private File rawFile(){
        if(log==null||!log.getName().startsWith("live-"))return null;
        File raw=RawTee.forLog(log);return raw.isFile()?raw:null;
    }
    private TextView label(LinearLayout l,String s,int size){TextView t=new TextView(this);t.setTextSize(size);t.setText(s);l.addView(t);return t;}
    private void permissions(){
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED ||
           checkSelfPermission(Manifest.permission.READ_PHONE_STATE)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.READ_PHONE_STATE},PERMS);
        }else start();
    }
    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] grants){
        super.onRequestPermissionsResult(code,perms,grants);
        boolean ok=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==0 && checkSelfPermission(Manifest.permission.READ_PHONE_STATE)==0;
        if(code==NOTIFY)return;
        if(code==AUTO_PERMS){if(ok)checkLocationService();else permissionsDenied();autoConnect();return;}
        if(code==PERMS && ok){checkLocationService();start();}
        else permissionsDenied();
    }
    private void start(){
        if(loop!=null)return;
        File file=new File(getFilesDir(),"mtk-"+System.currentTimeMillis()+".jsonl");
        try{if(!file.createNewFile())throw new IOException("Файл уже существует");}catch(IOException e){state.setText(e.toString());return;}
        log=file;getPreferences(0).edit().putString("last",file.getName()).apply();
        int gen=++generation; useRoot=root.isChecked();
        liveButton.setEnabled(false);openTrace.setEnabled(false);root.setEnabled(false); export.setEnabled(false);toggle.setText("Остановить");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        state.setText(useRoot?"Запуск · подтвердите запрос KernelSU":"Запуск…");debug.setText("");cells.setText("");
        worker.execute(()->{count=0;rootAvailable=useRoot;channels=null;});
        loop=worker.scheduleWithFixedDelay(()->sample(gen,file),0,2,TimeUnit.SECONDS);
    }
    private void stop(){
        if(loop==null)return;generation++;loop.cancel(false);loop=null;
        toggle.setText("Начать замер");liveButton.setEnabled(true);openTrace.setEnabled(true);root.setEnabled(true);export.setEnabled(true);
        state.setText("Замер остановлен · журнал сохранён");getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private static Object number(int n){return n==Integer.MAX_VALUE?JSONObject.NULL:n;}
    private void sample(int gen, File file){
        if(gen!=generation)return;
        try{
            JSONObject row=new JSONObject();JSONArray data=new JSONArray();StringBuilder view=new StringBuilder();
            row.put("schema",1).put("timeMs",System.currentTimeMillis()).put("elapsedMs",SystemClock.elapsedRealtime()).put("source","android.cellinfo").put("cells",data);
            try{
                TelephonyManager tm=getSystemService(TelephonyManager.class);
                int sub=SubscriptionManager.getDefaultDataSubscriptionId();
                row.put("requestedDataSubId",sub);
                if(SubscriptionManager.isValidSubscriptionId(sub))tm=tm.createForSubscriptionId(sub);
                if(count%5==0){
                    try{ requestUpdate(tm,gen); }catch(RuntimeException e){ refresh=e.toString(); }
                }
                row.put("refresh",refresh);
                List<CellInfo> list=tm.getAllCellInfo();
                if(list!=null)for(CellInfo info:list){
                    JSONObject cell=new JSONObject();
                    if(info instanceof CellInfoLte){
                        CellInfoLte l=(CellInfoLte)info;CellIdentityLte id=l.getCellIdentity();CellSignalStrengthLte s=l.getCellSignalStrength();
                        cell.put("rat","LTE").put("earfcn",number(id.getEarfcn())).put("pci",number(id.getPci())).put("eci",number(id.getCi())).put("tac",number(id.getTac())).put("bandwidthKHz",number(id.getBandwidth())).put("bands",new JSONArray(id.getBands()));
                        cell.put("rsrpDbm",number(s.getRsrp())).put("rsrqDb",number(s.getRsrq())).put("rssnrDb",number(s.getRssnr())).put("rssiDbm",number(s.getRssi())).put("cqi",number(s.getCqi())).put("ta",number(s.getTimingAdvance()));
                    }else if(info instanceof CellInfoNr){
                        CellIdentityNr id=(CellIdentityNr)((CellInfoNr)info).getCellIdentity();CellSignalStrengthNr s=(CellSignalStrengthNr)((CellInfoNr)info).getCellSignalStrength();
                        cell.put("rat","NR").put("earfcn",number(id.getNrarfcn())).put("pci",number(id.getPci())).put("ssRsrpDbm",number(s.getSsRsrp())).put("ssRsrqDb",number(s.getSsRsrq())).put("ssSinrDb",number(s.getSsSinr()));
                    }else continue;
                    cell.put("registered",info.isRegistered()).put("status",number(info.getCellConnectionStatus())).put("measurementElapsedMs",info.getTimestampMillis());
                    data.put(cell);view.append(info.isRegistered()?"● ":"○ ").append(cell.getString("rat")).append("  ARFCN ").append(cell.opt("earfcn")).append("  PCI ").append(cell.opt("pci")).append("  ").append(cell.opt(cell.has("rsrpDbm")?"rsrpDbm":"ssRsrpDbm")).append(" dBm\n");
                    if(info.isRegistered() && info instanceof CellInfoLte)
                        view.append("RSRQ ").append(cell.opt("rsrqDb")).append(" дБ · RSSI ").append(cell.opt("rssiDbm"))
                            .append(" дБм · TA ").append(cell.opt("ta")).append("\nECI ").append(cell.opt("eci"))
                            .append(" · TAC ").append(cell.opt("tac")).append('\n');
                }
            }catch(Exception e){row.put("cellError",e.toString());}
            if(rootAvailable && count%3==0){
                try{channels=RootRadio.snapshot(count==0);channels.put("sampleTimeMs",System.currentTimeMillis());row.put("rootSample",channels);}
                catch(Exception e){rootAvailable=false;channels=new JSONObject().put("rootError",e.toString());row.put("rootSample",channels);}
            }
            if(gen!=generation)return;
            if(channels!=null && channels.has("carriers")){
                JSONArray ca=channels.getJSONArray("carriers");
                view.append("\nНесущие по данным модема / Android\n");
                if(ca.length()==0)view.append("Прошивка не выдала конфигурацию\n");
                for(int j=0;j<ca.length();j++){
                    JSONObject c=ca.getJSONObject(j);
                    view.append(c.optString("mConnectionStatus","?")).append(" · ")
                        .append(c.optString("mNetworkType","?")).append(" · PCI ")
                        .append(c.optString("mPhysicalCellId","—")).append(" · канал ")
                        .append(c.optString("mDownlinkChannelNumber","—")).append(" · DL ")
                        .append(c.optString("mCellBandwidthDownlinkKhz","—")).append(" кГц\n");
                }
            }
            try(FileOutputStream out=new FileOutputStream(file,true)){out.write((row.toString()+"\n").getBytes("UTF-8"));}
            int seq=++count;String body=view.length()==0?"Нет данных LTE/NR. Проверьте геолокацию и активную SIM.":view.toString();
            String diag=(row.has("cellError")?row.optString("cellError")+"\n":"")+(channels==null?"Root отключён":channels.toString(2));
            ui.post(()->{if(gen==generation){state.setText("Идёт замер · записей "+seq);cells.setText(body);debug.setText(diag);}});
        }catch(Exception e){ui.post(()->{if(gen==generation){stop();state.setText("Ошибка записи: "+e);}});}
    }

    private void showSpeedTest(){
        if(speedTestVisible)return;
        markSpeedTest(SpeedTestEvents.Event.PORTAL_SHOWN);
        if(speedTest==null){
            speedTest=new SpeedTestPage(this,this::showRadioPage,this::markSpeedTest);
            screens.addView(speedTest,new FrameLayout.LayoutParams(-1,-1));
        }
        speedTestVisible=true;
        showScreen(speedTest,radioPage);
        if(Build.VERSION.SDK_INT>=33)registerSpeedTestBack();
    }

    private void showRadioPage(){
        if(!speedTestVisible)return;
        markSpeedTest(SpeedTestEvents.Event.RADIO_SHOWN);
        speedTestVisible=false;
        showScreen(radioPage,speedTest);
        speedTestButton.setText("Вернуться к тесту · Яндекс");
        clearSpeedTestBack();
    }

    private void markSpeedTest(SpeedTestEvents.Event event){
        if(liveSession!=null)liveSession.markSpeedTest(event);
    }

    private static void showScreen(ViewGroup foreground,ViewGroup background){
        // Keep both views attached and visible so switching screens preserves the portal session.
        foreground.bringToFront();
        foreground.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        foreground.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        background.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        background.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
    }

    @android.annotation.TargetApi(33)
    private void registerSpeedTestBack(){
        android.window.OnBackInvokedDispatcher dispatcher=getOnBackInvokedDispatcher();
        android.window.OnBackInvokedCallback callback=this::showRadioPage;
        dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
        unregisterSpeedTestBack=()->dispatcher.unregisterOnBackInvokedCallback(callback);
    }

    private void clearSpeedTestBack(){
        if(unregisterSpeedTestBack==null)return;
        unregisterSpeedTestBack.run();
        unregisterSpeedTestBack=null;
    }

    @Override public void onBackPressed(){
        if(speedTestVisible)showRadioPage();
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle saved){
        cloud.save(saved);
        super.onSaveInstanceState(saved);
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;cloud.resume();
        ui.removeCallbacks(graphTick);
        // Begun here: Android lets a service see the cells and the place later only when it began on an open screen.
        if(background()&&missingPermissions().isEmpty())CaptureService.phone(this,true);
        if(collecting()&&!devMode)stood();
        tellStop();longestStop=0;
        if(!devMode)ui.post(graphTick);
    }
    /** Where the rows of the pages stand, so that they need not find their places again; no readings in it. */
    private File places() { return new File(getFilesDir(),"places.bin"); }
    private int release() { try { return getPackageManager().getPackageInfo(getPackageName(),0).versionCode; } catch(android.content.pm.PackageManager.NameNotFoundException e) { return 0; } }
    private void savePlaces() {
        if(!Steady.dirty)return;
        File part=new File(getFilesDir(),"places.part");
        try(java.io.DataOutputStream out=new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(part)))) { Steady.save(out,release()); }
        catch(java.io.IOException e) { part.delete();return; }
        if(!part.renameTo(places()))part.delete();
    }
    private void loadPlaces() {
        if(places().exists())try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(places())))) { if(Steady.load(in,release(),0))return; }
        catch(java.io.IOException e) { /* those of the application */ }
        try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.BufferedInputStream(getAssets().open("places.bin")))) { Steady.load(in,0,System.currentTimeMillis()); }
        catch(java.io.IOException e) { /* learned again */ }
    }
    @Override protected void onPause(){
        savePlaces();
        cloud.pause();resumed=false;swipe.finish();
        if(!collecting()){ui.removeCallbacks(graphTick);tickAt=0;}
        super.onPause();
    }
    @Override protected void onDestroy(){
        cloud.destroy();
        if(open.get()==this)CaptureService.phone(this,false);
        if(panel!=null)panel.dismiss();
        if(help!=null)help.dismiss();
        if(board!=null)board.dismiss();
        if(failure!=null)failure.dismiss();
        if(speed!=null)speed.close();
        if(drive!=null)drive.dismiss();
        if(open.get()==this)open.clear();
        if(leavingDialog!=null)leavingDialog.dismiss();
        ui.removeCallbacks(graphTick);
        if(androidRadio!=null)androidRadio.release();
        if(map!=null)map.close();
        clearSpeedTestBack();
        if(speedTest!=null)speedTest.releaseWebView();
        if(liveSession!=null){
            // A recording goes on without the screen, and so does the link while Android only makes the screen anew.
            if(isFinishing()&&!liveSession.recording())liveSession.requestStop("activity_destroyed");
            if(liveSession.observer==screen)liveSession.observer=null;
        }
        stop();generation++;worker.shutdown();files.shutdown();super.onDestroy();
    }
    /** The files of the last recording can be saved unless they are being written. True: the buttons are up to date. */
    private boolean saveButtons(){
        boolean busy=busyLog();
        export.setEnabled(!busy&&log!=null&&log.isFile());
        exportRaw.setEnabled(!busy&&rawFile()!=null);
        return true;
    }
    private boolean busyLog(){return recordBusy||liveSession!=null&&liveSession.recording();}

    private void lostRecording(){
        String name=LiveSession.lostRecording(getApplicationContext());
        if(name==null)return;
        File f=new File(getFilesDir(),name);
        if(!f.isFile()||f.length()==0)return;
        log=f;getPreferences(0).edit().putString("last",name).apply();saveButtons();
        String why=ProcessEnd.after(getApplicationContext(),f.lastModified()-60000);
        tell("Прошлая запись прервалась","Процесс приложения был остановлен"+(why.isEmpty()?"":": "+why)+". Записанное до этого сохранено: ☰ → «Сохранить журнал» и «Сохранить сырой поток».");
    }
    private android.app.AlertDialog failure;
    private void tellFailure(String[] f){
        boolean waited=recordNext;recordNext=false;
        refreshGraph();
        if(isFinishing())return;
        if(failure!=null)failure.dismiss();
        failure=new android.app.AlertDialog.Builder(this).setTitle("Модем не подключён")
            .setMessage("Причина: "+f[0]+".\n\n"+f[1]+"\n\nПока показаны данные Android."+(waited?" Запись не начата.":"")+"\n\nКод: "+f[2])
            .setNegativeButton("Закрыть",null).setPositiveButton("Повторить",(d,w)->{root.setChecked(true);connect();}).show();
    }
    private void tell(String title,String text){
        if(!isDestroyed()&&!isFinishing())new android.app.AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("Понятно",null).show();
    }

    /** The capture that a former screen of this process has started. */
    private void adopt(){
        LiveSession session=LiveSession.current;
        if(session==null)return;
        liveSession=session;liveStartedMs=session.startedMs();
        session.observer=screen;
        if(LiveSession.current!=session){liveSession=null;return;} // it ended meanwhile
        liveControls();
        state.setText(session.recording()?"Запись продолжается":"Модем подключён");
    }

    private void liveControls(){
        toggle.setEnabled(false);openTrace.setEnabled(false);root.setEnabled(false);saveButtons();
        liveButton.setText("Остановить живой MTK");
    }

    /** monitor: «Подключиться» — the stream goes to the screen, the files only while «Запись» is on. Lasts until it is stopped. */
    private void live(boolean monitor){
        if(!root.isChecked()){state.setText("Root выключен · измерения Android");refreshGraph();return;}
        File file=null;
        if(!monitor){
            file=new File(getFilesDir(),"live-"+System.currentTimeMillis()+".jsonl");
            try{if(!file.createNewFile())throw new IOException("Файл уже существует");}
            catch(IOException e){state.setText("Ошибка журнала: "+e.getMessage());return;}
            log=file;getPreferences(0).edit().putString("last",file.getName()).apply();
        }
        connectNext=false;
        liveStartedMs=SystemClock.elapsedRealtime();
        LiveSession session=new LiveSession(getApplicationContext(),liveStartedMs);
        session.monitor=monitor;session.observer=screen;
        LiveSession.current=liveSession=session;
        liveControls();
        state.setText(monitor?"Запускаем захват модема…":"Запрос root и состояния emdlogger…");
        NsgPages.latest=new String[NsgPages.NAMES.length];RadioState.reset();
        dashboard=LteDashboard.render(Collections.emptyMap(),"","","—","","—",null,null,null,null,null,"","");showPage();debug.setText("");
        if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},NOTIFY);
        CaptureService.start(this);
        String helper=getApplicationInfo().nativeLibraryDir+"/libmtkcapture.so";
        File target=file;Context app=getApplicationContext();
        // Its own thread: the capture may outlive this screen.
        new Thread(()->session.run(app,helper,target),"mtk-live").start();
        if(recordNext){recordNext=false;if(monitor)recordToggle();}
    }

    private final LiveSession.Observer screen=new LiveSession.Observer(){
        public void radio(long bytes,long count,Map<String,Integer> last,String changes,String carriers,String averageMcs,String carrierMcs,String mobileRate,LteUplinkReport.Sample ulReport,Integer androidBandwidthKHz,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,RegistryLteBandwidth.Sample registryBandwidth,String dataCell,String dataCellHistory){
            ui.post(()->{LiveSession session=liveSession;if(isDestroyed()||session==null)return;
                int breaks=session.relink.breaks;
                state.setText((session.unproven()?"Процессор не проверен · ":"")+(session.monitor?(session.recording()?"Запись · ":"Подключено · без записи · "):"")+(breaks>0?"связь восстановлена, обрывов: "+breaks+" · ":"")+RadioState.progress(bytes,count));
                dashboard=LteDashboard.render(last,changes,carriers,averageMcs,carrierMcs,mobileRate,ulReport,androidBandwidthKHz,cellConfig,servingIdentity,registryBandwidth,dataCell,dataCellHistory);showPage();});
        }
        public void link(String text){
            ui.post(()->{if(isDestroyed()||liveSession==null)return;
                state.setText(text+(liveSession.recording()?" · запись продолжается":""));refreshGraph();});
        }
        public void done(String message){
            ui.post(()->{if(isDestroyed())return;
                boolean monitor=liveSession!=null&&liveSession.monitor;
                String[] failed=liveSession!=null&&liveSession.neverStarted()?Relink.startFailure(message):null;
                liveSession=null;debug.setText(message);
                if(leaving){finishAndRemoveTask();return;}
                state.setText(failed!=null?"Модем не подключён: "+failed[0]:monitor?"Отключено от модема":"Сеанс завершён · результат ниже");
                liveButton.setText(LIVE_START);liveButton.setEnabled(true);toggle.setEnabled(true);
                openTrace.setEnabled(true);root.setEnabled(true);saveButtons();
                if(connectNext){connectNext=false;connect();}
                else if(failed!=null)tellFailure(failed);});
        }
    };
    private void importTrace(android.net.Uri uri){
        liveButton.setEnabled(false);toggle.setEnabled(false);openTrace.setEnabled(false);export.setEnabled(false);
        state.setText("Чтение трассы…");debug.setText("");cells.setText("");
        File target=new File(getFilesDir(),"dmf-"+System.currentTimeMillis()+".jsonl");
        worker.execute(()->{
            try{
                DmfTrace reader;
                try(InputStream input=getContentResolver().openInputStream(uri);
                    Writer out=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(target),"UTF-8"))){
                    if(input==null)throw new IOException("Не удалось открыть файл");
                    reader=new DmfTrace(out);reader.read(input);
                }
                StringBuilder summary=new StringBuilder(reader.importDetails());
                for(Map.Entry<String,Integer> field:reader.latest.entrySet())summary.append(field.getKey()).append("   ").append(field.getValue()).append('\n');
                ui.post(()->{if(isDestroyed())return;log=target;getPreferences(0).edit().putString("last",target.getName()).apply();
                    cells.setText(summary);state.setText(reader.importSummary());
                    if(reader.incompleteGzipParts>0)debug.setText("Незавершённых частей GZIP: "+
                        reader.incompleteGzipParts+". Сохранены доступные данные.");});
            }catch(Exception e){target.delete();ui.post(()->state.setText("Ошибка импорта: "+e.getMessage()));}
            finally{ui.post(()->{liveButton.setEnabled(true);toggle.setEnabled(true);openTrace.setEnabled(true);export.setEnabled(log!=null && log.isFile());});}
        });
    }
    /** A file above FileSplit.LIMIT (29 МБ) is saved as parts into a folder the user picks. */
    private boolean askParts(File f){
        if(f==null||!f.exists()||f.length()<=FileSplit.LIMIT)return false;
        splitSource=f;
        state.setText(String.format(Locale.ROOT,"%s: %.1f МБ — больше 29 МБ, выберите папку: сохраню частями",f.getName(),f.length()/1e6));
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),SAVE_PARTS);
        return true;
    }
    private void saveParts(android.net.Uri tree){
        File f=splitSource;
        if(f==null)return;
        files.execute(()->{try{
            android.net.Uri dir=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));
            List<long[]> parts=FileSplit.parts(f,FileSplit.LIMIT);
            StringBuilder names=new StringBuilder();
            for(int k=0;k<parts.size();k++){
                String name=FileSplit.partName(f.getName(),k,parts.size());
                android.net.Uri doc=android.provider.DocumentsContract.createDocument(getContentResolver(),dir,"application/octet-stream",name);
                if(doc==null)throw new IOException("не удалось создать "+name);
                try(OutputStream out=getContentResolver().openOutputStream(doc,"wt")){
                    if(out==null)throw new IOException("Файл недоступен");
                    FileSplit.copy(f,parts.get(k)[0],parts.get(k)[1],out);
                }
                names.append(names.length()==0?"":", ").append(name.substring(name.lastIndexOf(".part")+1));
            }
            ui.post(()->note("Сохранено частями ("+parts.size()+"): "+f.getName()+" · "+names));
        }catch(Exception e){ui.post(()->note("Ошибка экспорта: "+e));}});
    }
    @Override protected void onActivityResult(int code,int result,Intent intent){
        super.onActivityResult(code,result,intent);
        if(cloud.result(code,result,intent))return;
        if(result!=RESULT_OK || intent==null || intent.getData()==null)return;
        if(map.result(code,intent.getData()))return;
        if(code==TRACE){importTrace(intent.getData());return;}
        if(code==SAVE_PARTS){saveParts(intent.getData());return;}
        if(code!=SAVE && code!=SAVE_RAW && code!=SAVE_KML && code!=SAVE_CSV && code!=SAVE_SPEED)return;
        File source=code==SAVE_SPEED?new File(getFilesDir(),"speed.csv"):code==SAVE_RAW?rawFile():code==SAVE_KML?trackFile(true):code==SAVE_CSV?trackFile(false):log;
        if(source==null)return;
        files.execute(()->{try(OutputStream out=getContentResolver().openOutputStream(intent.getData(),"wt")){
            if(out==null)throw new IOException("Файл недоступен");Files.copy(source.toPath(),out);
            ui.post(()->note("Файл сохранён: "+source.getName()));
        }catch(Exception e){ui.post(()->note("Ошибка экспорта: "+e));}});
    }
}
