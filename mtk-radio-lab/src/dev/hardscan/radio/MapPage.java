package dev.hardscan.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.*;
import android.hardware.*;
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
    static final int IMPORT=20,ADD=21,EARTH=22,MY_MAPS=23,CSV=24,SAMPLE=25,REPORT=26,PDF=27,ARCHIVE=28;
    private static final String TURN="map_turn",SOURCE="map_source",KEY="map_key_",METRIC="map_metric",MODE="map_mode",LEGEND="map_legend",SITES="map_sites",NAMES="map_names",SECTORS="map_sectors",FAULTS="map_faults",CLEARED="map_cleared",FOLLOW="map_follow",AT="map_at";
    private final Activity host;
    private final ExecutorService files;
    private final SharedPreferences prefs;
    private final float d;
    private final Sheet sheet;
    private final MapTiles tiles;
    private final MapDraw draw=new MapDraw();
    private final DriveLog log=new DriveLog();
    private final List<DriveLog.Point> pending=new ArrayList<>();
    private final TextView modeButton,metricButton,followButton;
    private final String version;
    /** The SIM of the other pages: the line of the station is about it. */
    private int slot;
    private MapSource source;
    private boolean follow,placed,loaded;
    /** The map lies along the way instead of the north; only while the place is followed. */
    private boolean ahead;
    private final MapHeading heading=new MapHeading();
    private final SensorManager sensors;private final Sensor vector;
    private float declination;private boolean listening;
    private final View needle;
    private final SensorEventListener turned=new SensorEventListener() {
        private final float[] r=new float[9];
        @Override public void onAccuracyChanged(Sensor s,int a) {}
        @Override public void onSensorChanged(SensorEvent e) {
            try { SensorManager.getRotationMatrixFromVector(r,e.values); }
            catch(IllegalArgumentException x) { // Some phones give more values than the call takes.
                SensorManager.getRotationMatrixFromVector(r,Arrays.copyOf(e.values,4));
            }
            double a=MapHeading.azimuth(r,host.getWindowManager().getDefaultDisplay().getRotation());
            heading.compass(Double.isNaN(a)?a:MapHeading.round(a+declination));
            turn();
        }
    };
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
        this.host=host;this.files=files;this.version=version;
        prefs=host.getSharedPreferences("map",0);
        d=getResources().getDisplayMetrics().density;
        tiles=new MapTiles(host,version,()->sheetChanged());
        draw.d=d;draw.bottom=46*d;
        draw.metric=Math.max(0,Math.min(DriveLog.TITLES.length-1,prefs.getInt(METRIC,0)));
        draw.mode=Math.max(0,Math.min(MapDraw.BOTH,prefs.getInt(MODE,MapDraw.BOTH)));draw.showLegend=prefs.getBoolean(LEGEND,true);
        draw.showSites=prefs.getBoolean(SITES,true);draw.showNames=prefs.getBoolean(NAMES,true);draw.showSectors=prefs.getBoolean(SECTORS,true);draw.showFaults=prefs.getBoolean(FAULTS,true);
        draw.faults=faults.values();
        follow=prefs.getBoolean(FOLLOW,true);
        ahead=prefs.getBoolean(TURN,false);draw.down=ahead?AHEAD:.5;
        sensors=host.getSystemService(SensorManager.class);
        Sensor best=sensors==null?null:sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        vector=best==null&&sensors!=null?sensors.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR):best;
        String[] at=prefs.getString(AT,"").split(" ");
        if(at.length==3)try { draw.cx=Double.parseDouble(at[0]);draw.cy=Double.parseDouble(at[1]);draw.zoom=Double.parseDouble(at[2]);placed=draw.zoom>6; } catch(NumberFormatException e) { /* The whole country is shown. */ }
        sheet=new Sheet();addView(sheet,new LayoutParams(-1,-1));
        LinearLayout row=new LinearLayout(host);
        modeButton=button(row,"",1.5f,v->mode((draw.mode+1)%3));modeButton.setContentDescription("Чьи измерения на карте: SIM 1, SIM 2 или обе");
        modeButton.setOnLongClickListener(v->{ chooseMode();return true; });
        metricButton=button(row,"",1.9f,v->chooseMetric());
        button(row,"Заезд",1.3f,v->drive()).setContentDescription("Отчёт, экспорт и очистка карты");
        button(row,"Карта",1.2f,v->chooseSource());
        button(row,"Ещё",1,v->more());
        LayoutParams lp=new LayoutParams(-1,(int)(38*d),Gravity.BOTTOM);lp.setMargins((int)(4*d),0,(int)(4*d),(int)(4*d));
        addView(row,lp);
        // Over the row at the right edge, above the line with the owner of the base.
        LinearLayout side=new LinearLayout(host);side.setOrientation(LinearLayout.VERTICAL);
        needle=new View(host) {
            private final CanvasPainter ink=new CanvasPainter();
            @Override protected void onDraw(Canvas c) { ink.canvas=c;MapDraw.compass(ink,getWidth()/2f,getHeight()/2f,d,draw.up,ahead);ink.canvas=null; }
        };
        TextView plate=button(side,"",1,null);side.removeView(plate);
        needle.setBackground(plate.getBackground());needle.setOnClickListener(v->ahead(!ahead));side.addView(needle,plate.getLayoutParams());
        button(side,"+",1,v->zoom(1)).setContentDescription("Ближе");
        button(side,"−",1,v->zoom(-1)).setContentDescription("Дальше");
        followButton=button(side,"◎",1,v->follow(true));followButton.setContentDescription("К моему месту и следить");
        lp=new LayoutParams((int)(42*d),(int)(168*d),Gravity.BOTTOM|Gravity.RIGHT);lp.setMargins(0,0,(int)(4*d),(int)(66*d));
        addView(side,lp);
        setKeepScreenOn(true);
        source(MapSource.named(prefs.getString(SOURCE,"OSM")));
        labels();
        files.execute(()->{
            List<DriveLog.Point> old=new ArrayList<>();SiteBase base=new SiteBase();String trouble=null;
            try { old=DriveLog.load(trackFile()); } catch(IOException e) { trouble="Прошлый трек не прочитан"; }
            SibCache.loadOwn(host.getFilesDir());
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
    /** All the columns of the imported tables, see SiteBase.Rows. */
    private File rowFile() { return new File(host.getFilesDir(),"map-sites.rows"); }
    private File siteFile() { return new File(host.getFilesDir(),"map-sites.csv"); }
    private void note(String s) { Toast.makeText(host,s,Toast.LENGTH_LONG).show(); }

    private TextView button(LinearLayout row,String text,float weight,OnClickListener l) {
        TextView t=new TextView(host);t.setText(text);t.setTextColor(0xfff0f0f0);t.setTextSize(13);t.setGravity(Gravity.CENTER);t.setMaxLines(1);
        android.graphics.drawable.GradientDrawable b=new android.graphics.drawable.GradientDrawable();
        b.setColor(0xd0121417);b.setCornerRadius(8*d);b.setStroke(Math.max(1,(int)d),0xff3a424e);t.setBackground(b);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp=row.getOrientation()==LinearLayout.VERTICAL?new LinearLayout.LayoutParams(-1,0,weight):new LinearLayout.LayoutParams(0,-1,weight);
        int gap=(int)(2*d);if(row.getOrientation()==LinearLayout.VERTICAL)lp.setMargins(0,gap,0,gap);else lp.setMargins(gap,0,gap,0);
        row.addView(t,lp);
        return t;
    }
    private void labels() {
        modeButton.setText(MapDraw.MODES[draw.mode]);modeButton.setTextColor(draw.mode==MapDraw.BOTH?0xfff0f0f0:MapDraw.SIMS[draw.mode]);
        metricButton.setText(DriveLog.SHORT[draw.metric]+" ▾");
        followButton.setTextColor(follow?MapDraw.LINE:0xfff0f0f0);
        needle.setContentDescription(ahead?"Карта по направлению движения. Нажмите, чтобы север был вверху":"Север вверху. Нажмите, чтобы карта поворачивалась по движению");
        needle.invalidate();
    }

    /** Once a second, also while another page is open: the drive goes on being collected. */
    void update(RadioState.Snap snap,int slot,Location fix) {
        long now=System.currentTimeMillis();
        boolean fresh=fix!=null&&(android.os.SystemClock.elapsedRealtimeNanos()-fix.getElapsedRealtimeNanos())/1000000<15000;
        this.slot=slot;last=snap;
        if(fresh) {
            draw.lat=fix.getLatitude();draw.lon=fix.getLongitude();draw.acc=fix.hasAccuracy()?fix.getAccuracy():-1;
            if(fix.getTime()!=lastFix) {
                if(fix.hasBearing()&&fix.hasSpeed())heading.course(fix.getBearing(),fix.getSpeed(),fix.getElapsedRealtimeNanos()/1000000);
                declination=new GeomagneticField((float)draw.lat,(float)draw.lon,(float)fix.getAltitude(),now).getDeclination();
            }
        } else { draw.lat=draw.lon=Double.NaN; }
        for(int i=0;i<2;i++) {
            DriveLog.Point p=DriveLog.of(snap.sims[i],i,now,draw.lat,draw.lon);
            draw.now[i].point=p;
            if(p==null)continue;
            p.legs=DriveLog.legs(snap,i);
            p.icon=snap.nrCheck[i]!=null&&snap.nrCheck[i].icon||NrCheck.five(snap.sims[i].icon);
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
        for(int i=0;i<2;i++)draw.locate(i,snap.sims[i]);
        if(getVisibility()!=VISIBLE)return;
        turn();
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

    /** For the tables of cells; null without a base. */
    Nearby near() { return draw.sites.size()==0?null:new Nearby(draw.sites,draw.lat,draw.lon,draw.now[slot].station); }
    /** The station and sector of the shown SIM in one line; null without a base. */
    String station() { return draw.sites.size()==0?null:SiteBase.line(draw.now[slot].station,draw.now[slot].point); }
    boolean found() { return draw.now[slot].station!=null; }

    void close() {
        prefs.edit().putString(AT,draw.cx+" "+draw.cy+" "+draw.zoom).apply();
        tiles.close();
    }

    /** The place stands lower then: the way is ahead. */
    private static final double AHEAD=.66;
    private void ahead(boolean on) {
        ahead=on;prefs.edit().putBoolean(TURN,on).apply();draw.down=on?AHEAD:.5;
        if(on&&!follow)follow(true);
        if(!Double.isNaN(draw.lat)&&follow)draw.centre(draw.lat,draw.lon);
        labels();turn();sheet.invalidate();
        Toast.makeText(host,!on?"Север вверху":Double.isNaN(heading.get(android.os.SystemClock.elapsedRealtime()))?"По направлению: компаса нет, карта повернётся на ходу":"По направлению движения",Toast.LENGTH_SHORT).show();
    }
    private long turnedAt;
    /** Turns the arrow, and the map by a part of the way at a time. A map moved by hand stays as it lies. */
    private void turn() {
        long now=android.os.SystemClock.elapsedRealtime();
        double to=heading.get(now);
        if(!Double.isNaN(to)&&!(Math.abs(MapHeading.way(draw.heading,to))<2)) { draw.heading=(float)to;if(!ahead)sheet.invalidate(); }
        if(ahead&&(!follow||Double.isNaN(to)))return;
        double way=MapHeading.way(draw.up,ahead?to:0);
        if(way==0||ahead&&Math.abs(way)<1.5||now-turnedAt<50)return;
        turnedAt=now;
        draw.up(Math.abs(way)<1.5?draw.up+way:draw.up+way*.3);
        sheet.invalidate();needle.invalidate();
        // Without a compass nothing else calls until the next second.
        postDelayed(this::turn,60);
    }
    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if(vector==null||visible==listening)return;
        listening=visible;
        if(visible)sensors.registerListener(turned,vector,SensorManager.SENSOR_DELAY_UI);else sensors.unregisterListener(turned);
    }

    private void zoom(double by) { draw.zoom(by,draw.w/2,draw.anchor());sheet.invalidate(); }
    private void follow(boolean on) {
        follow=on;prefs.edit().putBoolean(FOLLOW,on).apply();labels();
        if(!on)return;
        if(Double.isNaN(draw.lat))note("Координат GPS пока нет");
        else { draw.centre(draw.lat,draw.lon);if(draw.zoom<12)draw.zoom=14;placed=true;sheet.invalidate(); }
    }
    private void mode(int m) {
        draw.mode=m;
        // There is nothing to compare in one SIM.
        if(m!=MapDraw.BOTH&&draw.metric==DriveLog.BEST)draw.metric=DriveLog.LEVEL;
        prefs.edit().putInt(MODE,m).putInt(METRIC,draw.metric).apply();labels();sheet.invalidate();
    }
    private void chooseMode() {
        new AlertDialog.Builder(host).setTitle("Чьи измерения на карте").setSingleChoiceItems(new String[]{"Только SIM 1","Только SIM 2","Обе: сравнение операторов"},draw.mode,(q,i)->{ mode(i);q.dismiss(); }).setNegativeButton("Закрыть",null).show();
    }
    private void chooseMetric() {
        new AlertDialog.Builder(host).setTitle("Что показывает трек").setSingleChoiceItems(DriveLog.TITLES,draw.metric,(q,i)->{
            draw.metric=i;prefs.edit().putInt(METRIC,i).apply();if(i==DriveLog.BEST)mode(MapDraw.BOTH);labels();sheet.invalidate();q.dismiss();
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

    /** The text of an item; a sector also with its power and all the columns of the table. */
    private String full(String[] item) {
        SiteBase.Sector s=draw.touched.get(item);
        if(s==null)return item[1];
        SiteCard.Air a=new SiteCard.Air();
        if(s.tech.equals("LTE"))a.si=SibCache.of(s.channel,s.pci,s.cell);
        if(!Double.isNaN(draw.lat))a.metres=MapGeo.metres(draw.lat,draw.lon,s.lat,s.lon);
        for(int i=0;i<2&&last!=null;i++) {
            MapDraw.Now q=draw.now[i];RadioState.Sim m=last.sims[i];
            if(q.point!=null&&q.station!=null&&!q.station.siteOnly&&q.station.sector==s) {
                a.level=q.point.v[DriveLog.LEVEL];
                if(m.umts!=null&&m.umts.broadcast!=null&&m.umts.broadcast.uarfcn==s.channel&&m.umts.broadcast.psc==s.pci)a.pilot=m.umts.broadcast.cpichDbm;
            }
            if(!s.tech.equals("NR")||last.nrModem[i]==null)continue;
            for(SiteBase.Match o:q.others)if(o.sector==s) {
                NrScan.Cell c=last.nrModem[i].scg;
                if(c!=null&&c.pci==s.pci&&c.power!=RadioState.NONE) { a.pilot=c.power;a.rb=c.rb; }
            }
        }
        return item[1]+SiteCard.text(s,SiteBase.columns(rowFile(),s),a);
    }
    private RadioState.Snap last;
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
            names.add("Удалить базу площадок");acts.add(()->sure("Удалить базу: секторов "+draw.sites.size()+"?","Удалить",()->{ draw.sites=new SiteBase();for(MapDraw.Now x:draw.now) { x.serving=x.station=null;x.others.clear(); }files.execute(()->{ siteFile().delete();rowFile().delete(); });sheet.invalidate(); }));
        }
        if(!faults.isEmpty()) { names.add(draw.showFaults?"Скрыть сбои":"Показать сбои ("+faults.size()+")");acts.add(()->{ draw.showFaults=!draw.showFaults;prefs.edit().putBoolean(FAULTS,draw.showFaults).apply();sheet.invalidate(); }); }
        new AlertDialog.Builder(host).setTitle(n==0?"Площадки и карта":"Секторов в базе: "+n).setItems(names.toArray(new String[0]),(q,i)->acts.get(i).run()).setNegativeButton("Закрыть",null).show();
    }
    /** The drive: its report, its files, a new one. */
    private void drive() {
        int n=log.points().size();
        if(n==0&&faults.isEmpty()&&procCount==0) { note("Измерений на карте ещё нет: нужны сеть и координаты GPS");return; }
        String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmm",Locale.ROOT).format(new Date());
        List<String> names=new ArrayList<>();List<Runnable> acts=new ArrayList<>();
        names.add("Отчёт с анализом (.pdf)");acts.add(()->create(PDF,"application/pdf","report-"+stamp+".pdf"));
        names.add("Архив: PDF, Excel, трек KML и CSV (.zip)");acts.add(()->create(ARCHIVE,"application/zip","drive-"+stamp+".zip"));
        names.add("Отчёт на экране");acts.add(this::report);
        names.add("Таблица по сотам (.xlsx)");acts.add(()->create(REPORT,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","report-"+stamp+".xlsx"));
        if(n>0) {
            names.add("Трек для Google Планета Земля (.kml)");acts.add(()->create(EARTH,"application/vnd.google-earth.kml+xml","drive-"+stamp+".kml"));
            names.add("Слой Google Мои карты (.kml, до 2000 объектов)");acts.add(()->create(MY_MAPS,"application/vnd.google-earth.kml+xml","mymaps-"+stamp+".kml"));
            names.add("Трек таблицей (.csv)");acts.add(()->create(CSV,"text/csv","drive-"+stamp+".csv"));
        }
        names.add("Очистить карту…");acts.add(()->new AlertDialog.Builder(host).setTitle("Очистить карту?")
            .setMessage("Будет стёрто: точек трека — "+n+", сбоев — "+faults.size()+", процедур — "+procCount+". База площадок и журналы останутся.")
            .setPositiveButton("Очистить",(q,i)->clear()).setNeutralButton("Сначала архив",(q,i)->create(ARCHIVE,"application/zip","drive-"+stamp+".zip")).setNegativeButton("Отмена",null).show());
        new AlertDialog.Builder(host).setTitle("Заезд · точек "+n+(faults.isEmpty()?"":" · сбоев "+faults.size())).setItems(names.toArray(new String[0]),(q,i)->acts.get(i).run()).setNegativeButton("Закрыть",null).show();
    }
    private void clear() {
        log.clear();pending.clear();draw.track=log.points();faults.clear();procs.clear();procCount=0;
        prefs.edit().putLong(CLEARED,System.currentTimeMillis()).apply();
        files.execute(()->{ trackFile().delete();faultFile().delete();procFile().delete(); });
        sheet.invalidate();note("Карта очищена");
    }
    /** From the files, on the thread that writes them: all that was before is in them. */
    private DriveExport readDrive() throws IOException {
        SiteBase base=new SiteBase();
        if(siteFile().isFile())try(InputStream in=new FileInputStream(siteFile())) { base.set(SiteBase.read(in).sectors); }
        return new DriveExport(DriveLog.load(trackFile()),DriveReport.load(procFile()),FaultLog.load(faultFile()).values(),base);
    }
    private void report() {
        note("Собираю отчёт…");
        files.execute(()->{
            try { String t=readDrive().report.text();post(()->reader.accept("Отчёт по заезду",t)); }
            catch(IOException|RuntimeException e) { post(()->note("Отчёт не собран: "+e.getMessage())); }
        });
    }
    private void save(Uri uri,int code,int metric,DriveExport x) {
        String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmm",Locale.ROOT).format(new Date());
        try(OutputStream o=host.getContentResolver().openOutputStream(uri,"wt")) {
            if(o==null)throw new IOException("файл недоступен");
            if(code==PDF)x.pdf(o,tiles,source,version);
            else if(code==ARCHIVE)x.zip(o,tiles,source,version,metric,stamp);
            else if(code==REPORT)x.report.xlsx(o);
            else try(Writer w=new BufferedWriter(new OutputStreamWriter(o,StandardCharsets.UTF_8))) {
                if(code==SAMPLE)w.write(SiteBase.SAMPLE);
                else if(code==CSV)x.csv(w);
                else x.kml(w,metric==DriveLog.BEST?DriveLog.LEVEL:metric,code==MY_MAPS?DriveLog.MY_MAPS:0);
            }
            post(()->note("Файл сохранён"));
        } catch(OutOfMemoryError e) { post(()->note("Файл не сохранён: не хватило памяти"));
        } catch(IOException|RuntimeException e) { post(()->note("Файл не сохранён: "+e.getMessage())); }
    }
    private void sure(String question,String yes,Runnable act) {
        new AlertDialog.Builder(host).setMessage(question).setPositiveButton(yes,(q,i)->act.run()).setNegativeButton("Отмена",null).show();
    }
    private void open(int code) { start(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),code); }
    private void create(int code,String type,String name) { start(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name),code); }
    private void start(Intent i,int code) { try { host.startActivityForResult(i,code); } catch(android.content.ActivityNotFoundException e) { note("На телефоне нет приложения для выбора файлов"); } }

    /** True when the answer of the picker was for the map. */
    boolean result(int code,Uri uri) {
        if(code<IMPORT||code>ARCHIVE)return false;
        // The activity may be new after the picker: everything is read from the files, not from this page.
        if(code==IMPORT||code==ADD)files.execute(()->{
            // A replaced base gets a new file, which takes the place of the old one only with the base.
            File rows=code==ADD?rowFile():new File(rowFile().getPath()+".tmp");
            try(InputStream in=host.getContentResolver().openInputStream(uri);SiteBase.Rows keep=new SiteBase.Rows(rows,code==ADD)) {
                if(in==null)throw new IOException("Файл недоступен");
                SiteBase.Import r=SiteBase.read(in,keep);keep.close();
                List<SiteBase.Sector> all=new ArrayList<>();
                if(code==ADD&&siteFile().isFile())try(InputStream old=new FileInputStream(siteFile())) { all.addAll(SiteBase.read(old).sectors); }
                all.addAll(r.sectors);
                SiteBase base=new SiteBase();base.set(all);base.save(siteFile());
                if(code!=ADD&&!rows.renameTo(rowFile()))throw new IOException("Столбцы таблицы не сохранены");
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
        else {
            int metric=draw.metric;
            if(code!=SAMPLE)note(code==PDF||code==ARCHIVE?"Готовлю отчёт, это до минуты…":"Сохраняю…");
            files.execute(()->{
                try {
                    DriveExport x=code==SAMPLE?null:readDrive();
                    // The base of the maps may come slowly; the track must go on being written meanwhile.
                    new Thread(()->save(uri,code,metric,x),"drive-export").start();
                } catch(IOException|RuntimeException e) { post(()->note("Файл не сохранён: "+e.getMessage())); }
            });
        }
        return true;
    }

    private final class Sheet extends View {
        private final CanvasPainter ink=new CanvasPainter();
        private final Paint image=new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF box=new RectF();private final Rect part=new Rect();
        private final ScaleGestureDetector pinch;private final GestureDetector touch;

        Sheet() {
            super(host);
            pinch=new ScaleGestureDetector(host,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector g) {
                    if(g.getScaleFactor()>0)draw.zoom(Math.log(g.getScaleFactor())/Math.log(2),follow?draw.w/2:g.getFocusX(),follow?draw.anchor():g.getFocusY());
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
                    if(draw.onLegend(e.getX(),e.getY())) { draw.showLegend=!draw.showLegend;prefs.edit().putBoolean(LEGEND,draw.showLegend).apply();invalidate();return true; }
                    List<FaultLog.Fault> f=draw.faultsAt(e.getX(),e.getY());
                    if(f.size()==1) { reader.accept(f.get(0).title,f.get(0).text);return true; }
                    if(!f.isEmpty()) {
                        String[] n=new String[f.size()];
                        for(int i=0;i<n.length;i++)n[i]=new java.text.SimpleDateFormat("dd.MM HH:mm:ss",Locale.ROOT).format(new Date(f.get(i).wallMs))+"\n"+f.get(i).title;
                        new AlertDialog.Builder(host).setTitle("Сбоев здесь: "+n.length).setItems(n,(q,i)->reader.accept(f.get(i).title,f.get(i).text)).setNegativeButton("Закрыть",null).show();
                        return true;
                    }
                    under(draw.at(e.getX(),e.getY()));
                    return true;
                }
                /** The site when all of it is one. */
                private String where(List<String[]> l) {
                    String site=null;
                    for(String[] x:l) { SiteBase.Sector s=draw.touched.get(x);if(s==null||site!=null&&!site.equals(s.site))return "Под пальцем: "+l.size();site=s.site; }
                    return site+" · секторов "+l.size();
                }
                /** One thing at once, of several a list; from the text the way back to the list. */
                private void under(List<String[]> l) {
                    if(l.isEmpty())return;
                    if(l.size()==1) { new AlertDialog.Builder(host).setMessage(full(l.get(0))).setPositiveButton("Закрыть",null).show();return; }
                    String[] n=new String[l.size()];
                    for(int i=0;i<n.length;i++)n[i]=l.get(i)[0];
                    new AlertDialog.Builder(host).setTitle(where(l)).setItems(n,(q,i)->
                        new AlertDialog.Builder(host).setMessage(full(l.get(i))).setPositiveButton("Закрыть",null).setNeutralButton("К списку",(w,k)->under(l)).show())
                        .setNegativeButton("Закрыть",null).show();
                }
            });
            // A held finger is there to move the map, not to press long.
            touch.setIsLongpressEnabled(false);
            setContentDescription("Карта заезда и площадок");
        }
        @Override public boolean onTouchEvent(MotionEvent e) { pinch.onTouchEvent(e);touch.onTouchEvent(e);return true; }

        @Override protected void onDraw(Canvas c) {
            ink.canvas=c;draw.w=getWidth();draw.h=getHeight();
            c.drawColor(source==MapSource.NONE?0xff1b1e22:0xffdcdcdc);
            if(source!=MapSource.NONE)base(c);
            draw.notice=source==MapSource.NONE?null:tiles.problem;
            draw.draw(ink);
            if(!source.credit.isEmpty()) {
                float s=10*d,n=ink.measure(source.credit,s,false);
                ink.rect(draw.w-n-10*d,draw.h-draw.bottom-16*d,draw.w-4*d,draw.h-draw.bottom,3*d,0xc0ffffff);
                ink.text(source.credit,draw.w-7*d,draw.h-draw.bottom-4*d,s,false,0xff202020,GraphPainter.RIGHT);
            }
            ink.canvas=null;
        }
        private void base(Canvas c) {
            int z=source.level(draw.zoom,d),n=1<<z;double world=draw.world(),side=world/n;
            double[] r=draw.reach();float mx=draw.w/2,my=draw.anchor();
            int x0=(int)Math.floor((draw.cx-r[0]/world)*n),x1=(int)Math.floor((draw.cx+r[0]/world)*n);
            int y0=Math.max(0,(int)Math.floor((draw.cy-r[1]/world)*n)),y1=Math.min(n-1,(int)Math.floor((draw.cy+r[2]/world)*n));
            float half=(float)side/2;double far=Math.hypot(mx,Math.max(my,draw.h-my))+side*.71;
            c.save();if(draw.up!=0)c.rotate((float)-draw.up,mx,my);
            List<int[]> want=new ArrayList<>();
            for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++) {
                int tx=Math.floorMod(x,n);
                float l=draw.sx((double)x/n),t=draw.sy((double)y/n);
                if(draw.up!=0&&Math.hypot(l+half-mx,t+half-my)>far)continue; // In a corner of the square, never on the screen.
                box.set(l,t,l+(float)side+.6f,t+(float)side+.6f);
                Bitmap b=tiles.ready(z,tx,y);
                if(b!=null)c.drawBitmap(b,null,box,image);
                else {
                    want.add(new int[]{z,tx,y,(int)Math.hypot(l+side/2-mx,t+side/2-my)});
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
            c.restore();
            want.sort((a,b)->Integer.compare(a[3],b[3]));
            tiles.want(want);
        }
    }
}
