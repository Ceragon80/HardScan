package dev.hardscan.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.*;
import android.location.Location;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;

/** The last page: the map with the drive, the sites and the line to the serving sector. Its buttons are at the bottom. */
final class MapPage extends FrameLayout {
    /** Request codes of the file pickers. */
    static final int IMPORT=20,ADD=21,EARTH=22,MY_MAPS=23,CSV=24,SAMPLE=25,REPORT=26;
    private static final String SOURCE="map_source",KEY="map_key_",METRIC="map_metric",SITES="map_sites",NAMES="map_names",SECTORS="map_sectors",FAULTS="map_faults",CLEARED="map_cleared",FOLLOW="map_follow",AT="map_at";
    private final Activity host;
    private final ExecutorService files;
    private final SharedPreferences prefs;
    private final float d;
    private final Sheet sheet;
    private final MapTiles tiles;
    private final MapDraw draw=new MapDraw();
    private final DriveLog log=new DriveLog();
    private final List<DriveLog.Point> pending=new ArrayList<>();
    private final TextView metricButton,followButton;
    private MapSource source;
    private boolean follow,placed,loaded;
    /** Failures on the map by their key; the ones without a place near in time are only remembered as seen. */
    private final LinkedHashMap<String,FaultLog.Fault> faults=new LinkedHashMap<>();
    /** Procedures that wait for the file; how many are in it. */
    private final List<DriveReport.Proc> procs=new ArrayList<>();
    private int procCount;
    private final Map<String,FaultLog.Fault> seen=new HashMap<>();
    private long lastFix;
    /** Shows a long text: title, text. */
    java.util.function.BiConsumer<String,String> reader=(title,text)->{};

    MapPage(Activity host,ExecutorService files,String version) {
        super(host);
        this.host=host;this.files=files;
        prefs=host.getSharedPreferences("map",0);
        d=getResources().getDisplayMetrics().density;
        tiles=new MapTiles(host,version,()->sheetChanged());
        draw.d=d;draw.bottom=46*d;
        draw.metric=Math.max(0,Math.min(DriveLog.TITLES.length-1,prefs.getInt(METRIC,0)));
        draw.showSites=prefs.getBoolean(SITES,true);draw.showNames=prefs.getBoolean(NAMES,true);draw.showSectors=prefs.getBoolean(SECTORS,true);draw.showFaults=prefs.getBoolean(FAULTS,true);
        draw.faults=faults.values();
        follow=prefs.getBoolean(FOLLOW,true);
        String[] at=prefs.getString(AT,"").split(" ");
        if(at.length==3)try { draw.cx=Double.parseDouble(at[0]);draw.cy=Double.parseDouble(at[1]);draw.zoom=Double.parseDouble(at[2]);placed=draw.zoom>6; } catch(NumberFormatException e) { /* The whole country is shown. */ }
        sheet=new Sheet();addView(sheet,new LayoutParams(-1,-1));
        LinearLayout row=new LinearLayout(host);
        metricButton=button(row,"",2,v->chooseMetric());
        button(row,"Карта",1.5f,v->chooseSource());
        button(row,"Ещё",1.2f,v->more());
        followButton=button(row,"◎",.8f,v->follow(true));followButton.setContentDescription("К моему месту и следить");
        button(row,"−",.8f,v->zoom(-1)).setContentDescription("Дальше");
        button(row,"+",.8f,v->zoom(1)).setContentDescription("Ближе");
        LayoutParams lp=new LayoutParams(-1,(int)(38*d),Gravity.BOTTOM);lp.setMargins((int)(4*d),0,(int)(4*d),(int)(4*d));
        addView(row,lp);
        setKeepScreenOn(true);
        source(MapSource.named(prefs.getString(SOURCE,"OSM")));
        labels();
        files.execute(()->{
            List<DriveLog.Point> old=new ArrayList<>();SiteBase base=new SiteBase();String trouble=null;
            try { old=DriveLog.load(trackFile()); } catch(IOException e) { trouble="Прошлый трек не прочитан"; }
            if(siteFile().isFile())try(InputStream in=new FileInputStream(siteFile())) { base.set(SiteBase.read(in).sectors); } catch(IOException e) { trouble="База площадок не прочитана"; }
            LinkedHashMap<String,FaultLog.Fault> marks=new LinkedHashMap<>();
            try { marks=FaultLog.load(faultFile()); } catch(IOException e) { trouble="Прошлые сбои не прочитаны"; }
            int done=0;try { done=DriveReport.load(procFile()).size(); } catch(IOException e) { trouble="Прошлые процедуры не прочитаны"; }
            int count=done;List<DriveLog.Point> before=old;String t=trouble;Map<String,FaultLog.Fault> known=marks;
            post(()->{ faults.putAll(known);procCount+=count;log.before(before);draw.track=log.points();draw.sites=base;loaded=true;if(t!=null)note(t);sheet.invalidate(); });
        });
    }
    private void sheetChanged() { if(sheet!=null)sheet.invalidate(); }
    private File trackFile() { return new File(host.getFilesDir(),"map-drive.csv"); }
    private File procFile() { return new File(host.getFilesDir(),"map-procedures.txt"); }
    private File faultFile() { return new File(host.getFilesDir(),"map-faults.txt"); }
    private File siteFile() { return new File(host.getFilesDir(),"map-sites.csv"); }
    private void note(String s) { Toast.makeText(host,s,Toast.LENGTH_LONG).show(); }

    private TextView button(LinearLayout row,String text,float weight,OnClickListener l) {
        TextView t=new TextView(host);t.setText(text);t.setTextColor(0xfff0f0f0);t.setTextSize(13);t.setGravity(Gravity.CENTER);t.setMaxLines(1);
        android.graphics.drawable.GradientDrawable b=new android.graphics.drawable.GradientDrawable();
        b.setColor(0xd0121417);b.setCornerRadius(8*d);b.setStroke(Math.max(1,(int)d),0xff3a424e);t.setBackground(b);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,weight);lp.setMargins((int)(2*d),0,(int)(2*d),0);
        row.addView(t,lp);
        return t;
    }
    private void labels() {
        metricButton.setText(DriveLog.SHORT[draw.metric]+" ▾");
        followButton.setTextColor(follow?MapDraw.LINE:0xfff0f0f0);
    }

    /** Once a second, also while another page is open: the drive goes on being collected. */
    void update(RadioState.Snap snap,int slot,Location fix) {
        long now=System.currentTimeMillis();
        boolean fresh=fix!=null&&(android.os.SystemClock.elapsedRealtimeNanos()-fix.getElapsedRealtimeNanos())/1000000<15000;
        draw.slot=slot;
        draw.now=null;
        if(fresh) {
            draw.lat=fix.getLatitude();draw.lon=fix.getLongitude();draw.acc=fix.hasAccuracy()?fix.getAccuracy():-1;
            draw.heading=fix.hasBearing()&&fix.hasSpeed()&&fix.getSpeed()>1?fix.getBearing():Float.NaN;
        } else { draw.lat=draw.lon=Double.NaN; }
        for(int i=0;i<2;i++) {
            DriveLog.Point p=DriveLog.of(snap.sims[i],i,now,draw.lat,draw.lon);
            if(p==null)continue;
            if(i==slot)draw.now=p;
            // A new fix only, and not a guess by the network a block away.
            if(!fresh||fix.getTime()==lastFix||fix.hasAccuracy()&&fix.getAccuracy()>100)continue;
            p.acc=draw.acc;p.speed=fix.hasSpeed()?fix.getSpeed():-1;
            if(log.add(p))pending.add(p);
        }
        if(fresh)lastFix=fix.getTime();
        // Not into the file before the old points are read from it.
        if(loaded&&!pending.isEmpty()) {
            List<DriveLog.Point> add=new ArrayList<>(pending);pending.clear();
            files.execute(()->{ try { DriveLog.append(trackFile(),add); } catch(IOException e) { post(()->draw.notice="Трек не записывается: нет места?"); } });
        }
        draw.track=log.points();
        if(loaded)mark(snap);
        procs.addAll(DriveReport.take());
        if(loaded&&!procs.isEmpty()) {
            List<DriveReport.Proc> add=new ArrayList<>(procs);procs.clear();procCount+=add.size();
            files.execute(()->{ try { DriveReport.append(procFile(),add); } catch(IOException e) { post(()->draw.notice="Процедуры не записываются: нет места?"); } });
        }
        draw.locate(snap.sims[slot]);
        if(getVisibility()!=VISIBLE)return;
        if(fresh&&(follow||!placed)) {
            draw.centre(draw.lat,draw.lon);
            if(!placed) { draw.zoom=14;placed=true; }
        }
        sheet.invalidate();
    }

    /** Puts new cards, and the ones that have grown, at the place where the phone was then. */
    private void mark(RadioState.Snap snap) {
        List<FaultLog.Fault> add=new ArrayList<>();
        long cleared=prefs.getLong(CLEARED,0);
        for(List<FaultLog.Fault> l:snap.faults)for(int i=l.size()-1;i>=0;i--) {
            FaultLog.Fault f=l.get(i),old=seen.put(f.key(),f);
            if(old==f||f.wallMs<=cleared)continue;
            FaultLog.Fault was=faults.get(f.key());
            // Without a place it is only in the report.
            if(was!=null&&!Double.isNaN(was.lat)) { f.lat=was.lat;f.lon=was.lon; }
            else FaultLog.place(f,log.points());
            faults.put(f.key(),f);add.add(f);
        }
        if(!add.isEmpty())files.execute(()->{ try { FaultLog.append(faultFile(),add); } catch(IOException e) { post(()->draw.notice="Сбои не записываются: нет места?"); } });
    }

    /** The station and sector of the shown SIM in one line; null without a base. */
    String station() { return draw.sites.size()==0?null:SiteBase.line(draw.station,draw.now); }
    boolean found() { return draw.station!=null; }

    void close() {
        prefs.edit().putString(AT,draw.cx+" "+draw.cy+" "+draw.zoom).apply();
        tiles.close();
    }

    private void zoom(double by) { draw.zoom(by,draw.w/2,draw.h/2);sheet.invalidate(); }
    private void follow(boolean on) {
        follow=on;prefs.edit().putBoolean(FOLLOW,on).apply();labels();
        if(!on)return;
        if(Double.isNaN(draw.lat))note("Координат GPS пока нет");
        else { draw.centre(draw.lat,draw.lon);if(draw.zoom<12)draw.zoom=14;placed=true;sheet.invalidate(); }
    }
    private void chooseMetric() {
        new AlertDialog.Builder(host).setTitle("Что показывает трек").setSingleChoiceItems(DriveLog.TITLES,draw.metric,(q,i)->{
            draw.metric=i;prefs.edit().putInt(METRIC,i).apply();labels();sheet.invalidate();q.dismiss();
        }).setNegativeButton("Закрыть",null).show();
    }

    private String key(MapSource s) { return prefs.getString(KEY+s.name(),""); }
    private void source(MapSource s) {
        source=s;prefs.edit().putString(SOURCE,s.name()).apply();
        tiles.use(s,key(s));sheet.invalidate();
    }
    private void chooseSource() {
        MapSource[] all=MapSource.values();String[] names=new String[all.length];
        for(int i=0;i<all.length;i++)names[i]=all[i].title+(all[i].help!=null&&!key(all[i]).isEmpty()?" ✓":"");
        AlertDialog.Builder b=new AlertDialog.Builder(host).setTitle("Подложка").setSingleChoiceItems(names,source.ordinal(),(q,i)->{
            q.dismiss();
            if(all[i].help!=null&&key(all[i]).isEmpty())askKey(all[i]);else source(all[i]);
        }).setNegativeButton("Закрыть",null);
        if(source.help!=null)b.setNeutralButton(source==MapSource.OWN?"Адрес…":"Ключ…",(q,i)->askKey(source));
        b.show();
    }
    private void askKey(MapSource s) {
        boolean own=s==MapSource.OWN;
        EditText in=new EditText(host);in.setText(key(s));in.setSingleLine();
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(own?android.text.InputType.TYPE_TEXT_VARIATION_URI:android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
        in.setHint(own?"https://…/{z}/{x}/{y}.png":"Ключ API");
        FrameLayout box=new FrameLayout(host);int pad=(int)(20*d);box.setPadding(pad,0,pad,0);box.addView(in);
        new AlertDialog.Builder(host).setTitle(own?"Своя подложка":s.credit.replace("© ","")).setMessage(s.help+(own?"":"\nКлюч хранится только в телефоне.")).setView(box)
            .setNegativeButton("Отмена",null).setPositiveButton("Готово",(q,i)->{
                String v=in.getText().toString().trim();
                if(own?!MapSource.template(v):!v.matches("[A-Za-z0-9_.-]{8,200}")) { note(own?"Нужен адрес https:// с {z}, {x} и {y}":"Это не похоже на ключ");return; }
                prefs.edit().putString(KEY+s.name(),v).apply();source(s);
            }).show();
    }

    void importSites() {
        if(draw.sites.size()==0) { open(IMPORT);return; }
        new AlertDialog.Builder(host).setTitle("В базе уже "+draw.sites.size()+" секторов").setItems(new String[]{"Заменить базу","Добавить к базе"},(q,i)->open(i==0?IMPORT:ADD)).setNegativeButton("Отмена",null).show();
    }
    private void more() {
        int n=draw.sites.size();
        List<String> names=new ArrayList<>();List<Runnable> acts=new ArrayList<>();
        names.add("Импорт сот 2G, 3G, 4G (CSV, XLSX, KML)");acts.add(this::importSites);
        names.add("Сохранить образец таблицы площадок");acts.add(()->create(SAMPLE,"text/csv","sites-sample.csv"));
        if(n>0) {
            names.add(draw.showSites?"Скрыть площадки полностью":"Показать площадки");acts.add(()->{ draw.showSites=!draw.showSites;prefs.edit().putBoolean(SITES,draw.showSites).apply();sheet.invalidate(); });
            if(draw.showSites) {
                names.add(draw.showNames?"Скрыть номера площадок":"Показать номера площадок");acts.add(()->{ draw.showNames=!draw.showNames;prefs.edit().putBoolean(NAMES,draw.showNames).apply();sheet.invalidate(); });
                names.add(draw.showSectors?"Скрыть секторы (точки останутся)":"Показать секторы");acts.add(()->{ draw.showSectors=!draw.showSectors;prefs.edit().putBoolean(SECTORS,draw.showSectors).apply();sheet.invalidate(); });
            }
            names.add("Удалить базу площадок");acts.add(()->sure("Удалить базу: секторов "+draw.sites.size()+"?","Удалить",()->{ draw.sites=new SiteBase();draw.serving=draw.station=null;draw.others.clear();files.execute(()->siteFile().delete());sheet.invalidate(); }));
        }
        if(!faults.isEmpty()) { names.add(draw.showFaults?"Скрыть сбои":"Показать сбои ("+faults.size()+")");acts.add(()->{ draw.showFaults=!draw.showFaults;prefs.edit().putBoolean(FAULTS,draw.showFaults).apply();sheet.invalidate(); }); }
        String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmm",Locale.ROOT).format(new Date());
        boolean any=!log.points().isEmpty()||!faults.isEmpty()||procCount>0;
        if(any) {
            names.add("Отчёт по заезду: таблица по сотам");acts.add(this::report);
            names.add("Отчёт по заезду → Excel (.xlsx)");acts.add(()->create(REPORT,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","report-"+stamp+".xlsx"));
        }
        if(!log.points().isEmpty()) {
            names.add("Заезд → Google Планета Земля (.kml)");acts.add(()->create(EARTH,"application/vnd.google-earth.kml+xml","drive-"+stamp+".kml"));
            names.add("Заезд → слой Google Мои карты (.kml, до 2000 объектов)");acts.add(()->create(MY_MAPS,"application/vnd.google-earth.kml+xml","mymaps-"+stamp+".kml"));
            names.add("Заезд → таблица (.csv)");acts.add(()->create(CSV,"text/csv","drive-"+stamp+".csv"));
        }
        if(any) {
            names.add("Новый заезд (очистить трек, сбои и процедуры)");acts.add(()->sure("Стереть точек: "+log.points().size()+(faults.isEmpty()?"":", сбоев: "+faults.size())+(procCount>0?", процедур: "+procCount:"")+"? Сначала сохраните нужное.","Стереть",()->{
                log.clear();pending.clear();draw.track=log.points();faults.clear();prefs.edit().putLong(CLEARED,System.currentTimeMillis()).apply();files.execute(()->{ trackFile().delete();faultFile().delete();procFile().delete(); });procs.clear();procCount=0;sheet.invalidate(); }));
        }
        new AlertDialog.Builder(host).setTitle("Точек "+log.points().size()+" · секторов "+n).setItems(names.toArray(new String[0]),(q,i)->acts.get(i).run()).setNegativeButton("Закрыть",null).show();
    }
    /** From the files, on the thread that writes them: all that was before is in them. */
    private DriveReport readReport() throws IOException {
        SiteBase base=new SiteBase();
        if(siteFile().isFile())try(InputStream in=new FileInputStream(siteFile())) { base.set(SiteBase.read(in).sectors); }
        return new DriveReport(DriveLog.load(trackFile()),DriveReport.load(procFile()),FaultLog.load(faultFile()).values(),base);
    }
    private void report() {
        note("Собираю отчёт…");
        files.execute(()->{
            try { String t=readReport().text();post(()->reader.accept("Отчёт по заезду",t)); }
            catch(IOException|RuntimeException e) { post(()->note("Отчёт не собран: "+e.getMessage())); }
        });
    }
    private void sure(String question,String yes,Runnable act) {
        new AlertDialog.Builder(host).setMessage(question).setPositiveButton(yes,(q,i)->act.run()).setNegativeButton("Отмена",null).show();
    }
    private void open(int code) { start(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),code); }
    private void create(int code,String type,String name) { start(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name),code); }
    private void start(Intent i,int code) { try { host.startActivityForResult(i,code); } catch(android.content.ActivityNotFoundException e) { note("На телефоне нет приложения для выбора файлов"); } }

    /** True when the answer of the picker was for the map. */
    boolean result(int code,Uri uri) {
        if(code<IMPORT||code>REPORT)return false;
        // The activity may be new after the picker: everything is read from the files, not from this page.
        if(code==IMPORT||code==ADD)files.execute(()->{
            try(InputStream in=host.getContentResolver().openInputStream(uri)) {
                if(in==null)throw new IOException("Файл недоступен");
                SiteBase.Import r=SiteBase.read(in);
                List<SiteBase.Sector> all=new ArrayList<>();
                if(code==ADD&&siteFile().isFile())try(InputStream old=new FileInputStream(siteFile())) { all.addAll(SiteBase.read(old).sectors); }
                all.addAll(r.sectors);
                SiteBase base=new SiteBase();base.set(all);base.save(siteFile());
                int ids=0,codes=0,az=0,where=0,off=0;TreeMap<String,Integer> kinds=new TreeMap<>();
                for(SiteBase.Sector s:r.sectors) { kinds.merge(s.tech.isEmpty()?"без стандарта":s.tech.equals("LTE")?"4G":s.tech.equals("NR")?"5G":s.tech,1,Integer::sum);if(!s.address.isEmpty())where++;if(s.off)off++;if(s.cell>=0)ids++;if(s.channel!=RadioState.NONE&&s.pci!=RadioState.NONE)codes++;if(!Double.isNaN(s.azimuth))az++; }
                String text="Прочитано строк: "+r.sectors.size()+(r.skipped>0?", пропущено без координат: "+r.skipped:"")+(r.removed>0?"\nДемонтированных исключено: "+r.removed:"")+(off>0?"\nВыключенных: "+off:"")+"\nВ базе площадок: "+base.sites()+", секторов: "+base.size()
                    +"\n\n"+kinds.toString().replaceAll("[{}]","").replace("="," — ")+"\nС адресом: "+where+"\nС азимутом: "+az+"\nС номером соты: "+ids+"\nС каналом и PCI (PSC, BSIC): "+codes+"\n\nКолонки: "+r.columns
                    +(ids==0&&codes==0?"\n\nСтанцию, на которой телефон, определить нельзя: нужны номер соты (eNB и CellID, ECI) или канал с PCI.":"");
                post(()->{ draw.sites=base;draw.showSites=true;prefs.edit().putBoolean(SITES,true).apply();sheet.invalidate();
                    if(!host.isFinishing())new AlertDialog.Builder(host).setTitle("Площадки загружены").setMessage(text).setPositiveButton("OK",null).show(); });
            } catch(OutOfMemoryError e) { post(()->note("Таблица не поместилась в память: оставьте в ней один регион"));
            } catch(IOException|RuntimeException e) { post(()->{ if(!host.isFinishing())new AlertDialog.Builder(host).setTitle("Файл не загружен").setMessage(e.getMessage()+"\n\nОбразец таблицы: Ещё → Сохранить образец.").setPositiveButton("OK",null).show(); }); }
        });
        else { int metric=draw.metric;files.execute(()->{
            try(OutputStream o=host.getContentResolver().openOutputStream(uri,"wt")) {
                if(o==null)throw new IOException("файл недоступен");
                if(code==REPORT)readReport().xlsx(o);
                else try(Writer w=new BufferedWriter(new OutputStreamWriter(o,StandardCharsets.UTF_8))) {
                    if(code==SAMPLE)w.write(SiteBase.SAMPLE);
                    else {
                        List<DriveLog.Point> p=DriveLog.load(trackFile());
                        if(code==CSV) { w.write(DriveLog.HEADER+"\n");for(DriveLog.Point x:p)w.write(DriveLog.line(x)+"\n"); }
                        else {
                            SiteBase base=new SiteBase();
                            if(siteFile().isFile())try(InputStream in=new FileInputStream(siteFile())) { base.set(SiteBase.read(in).sectors); }
                            DriveLog.kml(w,p,base.near(p,5000),FaultLog.load(faultFile()).values(),metric,code==MY_MAPS?DriveLog.MY_MAPS:0);
                        }
                    }
                }
                post(()->note("Файл сохранён"));
            } catch(IOException|RuntimeException e) { post(()->note("Файл не сохранён: "+e.getMessage())); }
        }); }
        return true;
    }

    private final class Sheet extends View implements GraphPainter {
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG),stroke=new Paint(Paint.ANTI_ALIAS_FLAG),text=new Paint(Paint.ANTI_ALIAS_FLAG),image=new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF box=new RectF();private final Rect part=new Rect();private final Path path=new Path();
        private Canvas canvas;
        private final ScaleGestureDetector pinch;private final GestureDetector touch;

        Sheet() {
            super(host);
            stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeJoin(Paint.Join.ROUND);stroke.setStrokeCap(Paint.Cap.ROUND);
            pinch=new ScaleGestureDetector(host,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector g) {
                    if(g.getScaleFactor()>0)draw.zoom(Math.log(g.getScaleFactor())/Math.log(2),follow?draw.w/2:g.getFocusX(),follow?draw.h/2:g.getFocusY());
                    placed=true;invalidate();return true;
                }
            });
            touch=new GestureDetector(host,new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onScroll(MotionEvent a,MotionEvent b,float dx,float dy) {
                    if(pinch.isInProgress())return true;
                    if(follow) { follow=false;prefs.edit().putBoolean(FOLLOW,false).apply();labels(); }
                    placed=true;draw.move(-dx,-dy);invalidate();return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) { draw.zoom(1,e.getX(),e.getY());placed=true;invalidate();return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    List<FaultLog.Fault> f=draw.faultsAt(e.getX(),e.getY());
                    if(f.size()==1) { reader.accept(f.get(0).title,f.get(0).text);return true; }
                    if(!f.isEmpty()) {
                        String[] n=new String[f.size()];
                        for(int i=0;i<n.length;i++)n[i]=new java.text.SimpleDateFormat("dd.MM HH:mm:ss",Locale.ROOT).format(new Date(f.get(i).wallMs))+"\n"+f.get(i).title;
                        new AlertDialog.Builder(host).setTitle("Сбоев здесь: "+n.length).setItems(n,(q,i)->reader.accept(f.get(i).title,f.get(i).text)).setNegativeButton("Закрыть",null).show();
                        return true;
                    }
                    String s=draw.at(e.getX(),e.getY());
                    if(s!=null)new AlertDialog.Builder(host).setMessage(s).setPositiveButton("Закрыть",null).show();
                    return true;
                }
            });
            // A held finger is there to move the map, not to press long.
            touch.setIsLongpressEnabled(false);
            setContentDescription("Карта заезда и площадок");
        }
        @Override public boolean onTouchEvent(MotionEvent e) { pinch.onTouchEvent(e);touch.onTouchEvent(e);return true; }

        @Override protected void onDraw(Canvas c) {
            canvas=c;draw.w=getWidth();draw.h=getHeight();
            c.drawColor(source==MapSource.NONE?0xff1b1e22:0xffdcdcdc);
            if(source!=MapSource.NONE)base(c);
            draw.notice=source==MapSource.NONE?null:tiles.problem;
            draw.draw(this);
            if(!source.credit.isEmpty()) {
                float s=10*d,n=measure(source.credit,s,false);
                rect(draw.w-n-10*d,draw.h-draw.bottom-16*d,draw.w-4*d,draw.h-draw.bottom,3*d,0xc0ffffff);
                text(source.credit,draw.w-7*d,draw.h-draw.bottom-4*d,s,false,0xff202020,RIGHT);
            }
            canvas=null;
        }
        private void base(Canvas c) {
            int z=source.level(draw.zoom,d),n=1<<z;double world=draw.world(),side=world/n;
            int x0=(int)Math.floor((draw.cx-draw.w/2/world)*n),x1=(int)Math.floor((draw.cx+draw.w/2/world)*n);
            int y0=Math.max(0,(int)Math.floor((draw.cy-draw.h/2/world)*n)),y1=Math.min(n-1,(int)Math.floor((draw.cy+draw.h/2/world)*n));
            List<int[]> want=new ArrayList<>();
            for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++) {
                int tx=Math.floorMod(x,n);
                float l=draw.sx((double)x/n),t=draw.sy((double)y/n);
                box.set(l,t,l+(float)side+.6f,t+(float)side+.6f);
                Bitmap b=tiles.ready(z,tx,y);
                if(b!=null)c.drawBitmap(b,null,box,image);
                else {
                    want.add(new int[]{z,tx,y,(int)Math.hypot(l+side/2-draw.w/2,t+side/2-draw.h/2)});
                    // Until it comes, the piece of a coarser tile that is already here.
                    for(int k=1;k<=4&&z-k>=0;k++) {
                        Bitmap up=tiles.ready(z-k,tx>>k,y>>k);
                        if(up==null)continue;
                        int s=1<<k,w=up.getWidth()/s,h=up.getHeight()/s,px=(tx&(s-1))*w,py=(y&(s-1))*h;
                        part.set(px,py,px+w,py+h);c.drawBitmap(up,part,box,image);
                        break;
                    }
                }
            }
            want.sort((a,b)->Integer.compare(a[3],b[3]));
            tiles.want(want);
        }

        @Override public void rect(float l,float t,float r,float b,float radius,int argb) { fill.setColor(argb);box.set(l,t,r,b);canvas.drawRoundRect(box,radius,radius,fill); }
        @Override public void line(float x1,float y1,float x2,float y2,float width,int argb) { stroke.setColor(argb);stroke.setStrokeWidth(width);canvas.drawLine(x1,y1,x2,y2,stroke); }
        private void path(float[] xy,int n) { path.rewind();for(int i=0;i<n;i++)if(i==0)path.moveTo(xy[0],xy[1]);else path.lineTo(xy[2*i],xy[2*i+1]); }
        @Override public void polyline(float[] xy,int n,float width,int argb) { path(xy,n);stroke.setColor(argb);stroke.setStrokeWidth(width);canvas.drawPath(path,stroke); }
        @Override public void polygon(float[] xy,int n,int argb) { path(xy,n);path.close();fill.setColor(argb);canvas.drawPath(path,fill); }
        @Override public float text(String s,float x,float y,float size,boolean bold,int argb,int align) {
            text.setTextSize(size);text.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);text.setColor(argb);
            text.setTextAlign(align==LEFT?Paint.Align.LEFT:align==RIGHT?Paint.Align.RIGHT:Paint.Align.CENTER);
            canvas.drawText(s,x,y,text);return text.measureText(s);
        }
        @Override public float measure(String s,float size,boolean bold) { text.setTextSize(size);text.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);return text.measureText(s); }
    }
}
