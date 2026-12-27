package dev.hardscan.radio;

import android.content.Context;
import android.net.TrafficStats;
import android.os.Build;
import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.json.JSONObject;

final class LiveSession {
    private final Context app;
    private final long requestedAtMs;
    private File active;
    LiveSession(Context app,long requestedAtMs){this.app=app;this.requestedAtMs=requestedAtMs;}
    private synchronized void opened(File f) throws IOException {
        if(active!=null || finished || f.length()!=0) throw new IOException("Запись уже завершена или файл занят");
        synchronized(DriveRest.PAYLOAD){CloudJob.recording.incrementAndGet();}
        try {gate.open(f);active=f;mark(f.getName());screenAudit.start();}
        catch(IOException e){CloudJob.recording.decrementAndGet();throw e;}
    }
    private synchronized void closed(boolean success) {
        if(active==null)return;
        screenAudit.cancel();
        File f=active;
        active=null;
        mark(null);
        try { if(success) CloudJob.enqueue(app,f,true); }
        catch(RuntimeException e){CloudJob.status(app,"Ошибка подготовки очереди");}
        finally {CloudJob.recording.decrementAndGet();}
        if(success && CloudJob.prefs(app).getBoolean("auto",false)) CloudJob.schedule(app);
    }
    /** The running recording by name: what is left there at the next start was cut off together with the process. */
    private void mark(String name){marks(app).edit().putString("recording",name).commit();}
    private static android.content.SharedPreferences marks(Context c){return c.getSharedPreferences("capture",0);}
    static String lostRecording(Context c){
        if(current!=null)return null;
        String name=marks(c).getString("recording",null);
        if(name!=null)marks(c).edit().remove("recording").apply();
        return name;
    }
    interface Observer {
        void radio(long bytes,long fields,Map<String,Integer> last,String changes,String carriers,String averageMcs,String carrierMcs,String mobileRate,LteUplinkReport.Sample ulReport,Integer androidBandwidthKHz,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,RegistryLteBandwidth.Sample registryBandwidth,String dataCell,String dataCellHistory);
        /** The modem link broke and is being opened again; the recording goes on. */
        void link(String text);
        void done(String message);
    }
    /** The capture of this process: it outlives the screen that started it. */
    static volatile LiveSession current;
    /** The screen now in front; none while the activity is being made anew. */
    volatile Observer observer;
    final Relink relink=new Relink();
    private volatile LiveTrack track;
    private boolean everStarted;
    private long recordStartElapsed;
    /** Why the recording ended without «Завершить», for the screen. */
    volatile String recordFailure;
    private static final long RAW_ROOM=500L<<20, LOG_ROOM=100L<<20;
    private Process helper;
    private String stopRequestedBy;
    private long stopRequestedAtMs;
    private boolean finished;
    private volatile RadioState.Snap screen;
    volatile boolean helperStarted;
    private long lastBytes;
    synchronized RadioState.Snap snapshot(boolean root){return !root || finished || stopRequestedBy!=null ? null : screen;}
    private final SpeedTestEvents speedTestEvents=new SpeedTestEvents();

    void markSpeedTest(SpeedTestEvents.Event event){
        speedTestEvents.add(event,System.currentTimeMillis(),SystemClock.elapsedRealtime());
    }

    void markSpeedTest(String line){speedTestEvents.add(line);}

    synchronized void requestStop(String reason){
        if(finished || stopRequestedBy!=null)return;
        stopRequestedBy=reason;
        stopRequestedAtMs=System.currentTimeMillis();
        closeHelperInput();
        notifyAll();
        Process p=helper;
        if(p==null)return;
        // The helper gives the modem back within seconds; a stuck one must not hold the session.
        Thread end=new Thread(()->{try{Thread.sleep(STOP_GRACE_MS);if(p.isAlive())p.destroy();}catch(InterruptedException ignored){}},"mtk-stop");
        end.setDaemon(true);end.start();
    }
    private static final long STOP_GRACE_MS=15000;
    synchronized boolean stopping(){return stopRequestedBy!=null||finished;}
    long startedMs(){return requestedAtMs;}
    boolean monitor;

    private void closeHelperInput(){
        if(helper!=null)try{helper.getOutputStream().close();}catch(IOException ignored){}
    }
    private final GateWriter gate=new GateWriter();
    final ScreenAudit screenAudit=new ScreenAudit();
    private RawTee rawTee;
    private File pendingRecord;
    private boolean pendingDspWindow;
    private final StringBuilder report=new StringBuilder();
    private long recordStartMs;
    private volatile String appVersion="?";

    /** «Запись» while connected: the journal and the raw stream go to this file (live-*.jsonl, raw-*.bin.gz beside it). */
    synchronized void startRecording(File f, boolean dspWindow) throws IOException {
        File dir=f.getParentFile();File keep=RawTee.forLog(f);
        pruneRaw(dir,keep);
        recordFailure=null;
        opened(f);
        recordStartMs=System.currentTimeMillis();recordStartElapsed=SystemClock.elapsedRealtime();
        try{gate.write(new JSONObject().put("source","mtk.live.record_start").put("timeMs",recordStartMs).put("appVersion",appVersion).put("rawMode",dspWindow?"dsp_window":"normal").toString()+"\n");}catch(org.json.JSONException ignored){}
        if(rawTee!=null)setRawTarget(rawTee,keep,dspWindow);
        else {pendingRecord=f;pendingDspWindow=dspWindow;}
    }

    /** The raw streams of the last two recordings stay: the newest one may not be saved yet. Older ones make room. */
    static void pruneRaw(File dir,File keep){
        File[] old=dir.listFiles((d,n)->n.startsWith("raw-"));
        if(old==null)return;
        java.util.Arrays.sort(old,(a,b)->b.getName().compareTo(a.getName()));
        int left=2;
        for(File o:old)if(!o.equals(keep)&&--left<0)o.delete();
    }

    /** Milliseconds of the running recording. */
    synchronized long recordingMs(){return gate.recording()?SystemClock.elapsedRealtime()-recordStartElapsed:0;}

    /** Runs with the data: the journal reaches the storage every few seconds, and a full storage ends the files, not the capture. */
    private void keepFiles(long nowMs) throws IOException {
        if(nowMs-filesCheckedMs<3000)return;
        filesCheckedMs=nowMs;
        synchronized(this){
            if(!gate.recording())return;
            gate.flush();
            File dir=active==null?null:active.getParentFile();
            long room=dir==null?Long.MAX_VALUE:dir.getUsableSpace();
            if(rawTee!=null&&room<RAW_ROOM)rawTee.abandon("мало места в памяти телефона");
            String why=gate.failure()!=null?"журнал не записывается: "+gate.failure():room<LOG_ROOM?"кончилось место в памяти телефона":null;
            if(why==null)return;
            recordFailure=why;
            // The modem link does not end with the file.
            try{stopRecording(why);}catch(IOException ignored){}
        }
    }
    private long filesCheckedMs;

    private static void setRawTarget(RawTee raw,File f,boolean dspWindow) throws IOException {
        if(dspWindow)raw.targetDspWindow(f);
        else raw.targetWindows(f);
    }

    /** Ends the recording; the capture goes on. The file gets the counters so far, as at the end of a session. */
    synchronized void stopRecording() throws IOException { stopRecording(null); }

    private void stopRecording(String endedBy) throws IOException {
        if(!gate.recording())return;
        LiveTrack gps=track;
        if(gps!=null&&active!=null)try{gps.save(active,recordStartMs);}catch(IOException e){synchronized(report){report.append("track_error=").append(e.getMessage()).append('\n');}}
        String result;synchronized(report){result=report.toString();}
        IOException rawFailure = null;
        try {
            if (rawTee != null) rawTee.finish();
        } catch (IOException e) { rawFailure = e; }
        try {
            // Modem parsing can still write; nothing may interleave with the footer or follow it.
            synchronized (gate) {
                screenAudit.finish(gate);
                try {
                    if (rawFailure == null) LteReport.writeRawDspStatus(gate, rawTee);
                    gate.write(new JSONObject().put("source","mtk.session").put("timeMs",System.currentTimeMillis())
                        .put("recordSeconds",(System.currentTimeMillis()-recordStartMs)/1000).put("linkBreaks",relink.breaks)
                        .put("endedBy",endedBy).put("stopRequestedAtMs",stopRequestedAtMs==0?null:stopRequestedAtMs).put("rawBytes",rawTee==null?0:rawTee.copied).put("rawFailure",rawTee==null?null:rawTee.failure).put("result",result).toString()+"\n");
                } catch (org.json.JSONException ignored) { }
                gate.closeTarget();
            }
            pendingRecord=null;
            if(rawTee!=null)rawTee.target(null,0,0);
            if (rawFailure != null) throw rawFailure;
            closed(true);
        } catch(IOException e){ if(!gate.recording())closed(false); throw e; }
    }

    synchronized boolean recording(){return gate.recording();}
    private boolean qosNoted;
    private long startEpochMs;
    void run(Context context,String executable,File file){
        try(Writer log=gate){
            if(file!=null)synchronized(this){opened(file);pruneRaw(file.getParentFile(),RawTee.forLog(file));recordStartMs=System.currentTimeMillis();recordStartElapsed=SystemClock.elapsedRealtime();pendingRecord=file;}
            filesDir=context.getFilesDir();QosAsked.begin();
            try { appVersion=context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName; }
            catch (Exception e) { appVersion="?"; }
            log.write(new JSONObject().put("source","mtk.live.app").put("version",appVersion).put("package",context.getPackageName()).toString()+"\n");
            SibCache.load(filesDir);
            NasIds.readImsi();
            if(RrcTree.nr==null)
                try { RrcTree.nr=new RrcTree(context.getAssets().open("nr_rrc.bin")); }
                catch(IOException|RuntimeException e) { log.write(new JSONObject().put("source","mtk.live.rrc_schema").put("nr",true).put("error",e.toString()).toString()+"\n"); }
            if(RrcTree.umts==null)
                try { RrcTree.umts=new RrcTree(context.getAssets().open("umts_rrc.bin")); }
                catch(IOException|RuntimeException e) { log.write(new JSONObject().put("source","mtk.live.rrc_schema").put("umts",true).put("error",e.toString()).toString()+"\n"); }
            if(NasTree.shared==null)
                try { NasTree.shared=new NasTree(context.getAssets().open("nas.txt")); }
                catch(IOException|RuntimeException e) { log.write(new JSONObject().put("source","mtk.live.rrc_schema").put("nas",true).put("error",e.toString()).toString()+"\n"); }
            if(RrcTree.shared==null)
                try { RrcTree.shared=new RrcTree(context.getAssets().open("lte_rrc.bin")); }
                catch(IOException|RuntimeException e) { log.write(new JSONObject().put("source","mtk.live.rrc_schema").put("error",e.toString()).toString()+"\n"); }
            log.write(new JSONObject().put("source","mtk.live.sib_cache").put("lteCells",SibCache.lteCells()).put("gsmCells",SibCache.gsmCells())
                .put("load",SibCache.loadStatus).put("dir",context.getFilesDir().getPath()).toString()+"\n");
            try{
                if(!new File(executable).canExecute())throw new IOException("Нет ARM64-компонента");
                if(!executable.matches("[a-zA-Z0-9_./~=+:-]+"))throw new IOException("Путь APK не распознан");
                startEpochMs=System.currentTimeMillis()-2000;
                String icdArg="";
                if(context.getSharedPreferences(ModemFilter.PREFS,0).getBoolean(ModemFilter.ICD_PLUS,true)){
                    File f=ModemFilter.icdPlusFile(context);
                    if(f!=null&&f.getPath().matches("[a-zA-Z0-9_./-]+"))icdArg=" '"+f.getPath()+"'";
                    log.write(new JSONObject().put("source","mtk.live.icd_plus").put("file",f==null?"нет блоков ICD":f.getName()).put("bytes",f==null?0:f.length()).toString()+"\n");
                }
                log.write(new JSONObject().put("source","mtk.live.last_process_end").put("reasons",ProcessEnd.lastRuns(context)).toString()+"\n");
                // Measurements under a lock read differently: it is told in the log.
                log.write(new JSONObject().put("source","mtk.live.modem_locks").put("active",LockPage.active(context)).put("history",LockPage.history(context)).toString()+"\n");
                EmAsked.review(context.getSharedPreferences(ModemFilter.PREFS,0));
                boolean asksEm=context.getSharedPreferences(ModemFilter.PREFS,0).getBoolean(EmAsked.PREF,false);
                if(context.getSharedPreferences("ui",0).getBoolean(AnyModem.PREF,false)){
                    any=AnyModem.probe();check=new StreamCheck(StreamCheck.known(context),any.foreign());
                    StreamCheck.last=any.text();
                    log.write(new JSONObject().put("source","mtk.live.any_modem").put("foreign",any.foreign()).put("text",any.text()).toString()+"\n");
                    // The request for hidden data goes by numbers of our firmware.
                    if(any.foreign())asksEm=false;
                }
                String prefix=any==null?"":any.prefix();
                String command=prefix+"exec '"+executable+"' 0"+(icdArg.isEmpty()?" -":icdArg)+" "+android.os.Process.myPid()
                    +" "+(asksEm?EmAsked.argument():"-");
                boolean mayTake=context.getSharedPreferences("ui",0).getBoolean(TAKE,true);
                gate.endHeader();
                // Root checks here are read-only metadata, not prerequisites for starting the stream.
                Thread startupInfo=new Thread(()->{
                    ModemFilter.State filter=ModemFilter.status();
                    try {
                        gate.appendHeader(filter.json()+"\n");
                        String inst=ModemFilter.lastInstall;
                        if(inst!=null)gate.appendHeader(inst+"\n");
                    } catch(IOException ignored) { }
                    String verbose=ModemFilter.prop("persist.vendor.mdlog1.logmuch"), pid=ModemFilter.pid("emdlogger");
                    synchronized(report){report.append("emd_verbose=")
                        .append(context.getSharedPreferences(ModemFilter.PREFS,0).getBoolean(ModemFilter.EMD_VERBOSE,false)?"on":"off")
                        .append(" logmuch=").append(verbose).append(" emdlogger_pid=").append(pid)
                        .append("\nmodem_filter=").append(filter.mode()).append('\n');}
                },"mtk-startup-info");
                startupInfo.setDaemon(true);
                startupInfo.start();
                AndroidLteBandwidth bandwidth=new AndroidLteBandwidth(context);
                AndroidGsmCell gsmCell=new AndroidGsmCell(context);
                AndroidPoller android=new AndroidPoller(new AndroidLteTa(context),gsmCell,new AndroidDataCell(context),bandwidth);
                android.start();
                heat=new HeatReader(context);heat.start();
                LiveTrack gps=track=new LiveTrack(context);
                try(RegistryLteBandwidth registry=new RegistryLteBandwidth()){
                    while(true){
                        long began=SystemClock.elapsedRealtime();
                        synchronized(report){report.append("icd_plus=").append(icdArg.isEmpty()?"off":"on").append('\n');}
                        silent=false;
                        String error=attempt(command,log,android,gsmCell,gps,registry);
                        String part;
                        synchronized(report){part=report.toString();}
                        boolean started;int wait=-1;
                        synchronized(this){
                            if(part.contains("capture_started"))everStarted=true;
                            started=everStarted;
                            if(!started&&stopRequestedBy==null)wait=Relink.startPause(++failedStarts,part);
                        }
                        if(wait>0){
                            String why=Relink.startFailure(part)[0];
                            log.write(new JSONObject().put("source","mtk.live.start_retry").put("number",failedStarts).put("timeMs",System.currentTimeMillis())
                                .put("reason",why).put("error",error).put("retryInS",wait).put("result",part).toString()+"\n");
                            Observer o=observer;
                            if(o!=null)o.link("Модем не ответил: "+why+" · попытка "+(failedStarts+1)+" из "+Relink.FIRST_TRIES);
                            String take="";
                            if(mayTake&&Relink.takeNow(failedStarts,part)){
                                if(o!=null)o.link("Модем занят: забираем его");
                                String said;
                                try{said=ModemFilter.su(prefix+"'"+executable+"' free 2>&1",40,4000);}catch(IOException e){said=Relink.describe(e);}
                                log.write(new JSONObject().put("source","mtk.live.take_over").put("timeMs",System.currentTimeMillis()).put("result",said).toString()+"\n");
                                take=Relink.taken(said)+'\n';command+=" force";
                            }else if(command.endsWith(" force"))take="take_over=before\n";
                            synchronized(report){report.setLength(0);report.append("start_retries=").append(failedStarts).append('\n').append(take);}
                            if(!pause(wait))break;
                            continue;
                        }
                        synchronized(this){
                            // A first start that fails is told at once; a link that worked is opened again until «Отключиться».
                            if(stopRequestedBy!=null||!everStarted){
                                if(error!=null)synchronized(report){report.append("Ошибка: ").append(error);}
                                break;
                            }
                        }
                        long lasted=SystemClock.elapsedRealtime()-began;
                        int pause=relink.pauseAfter(lasted);
                        String why=Relink.reason(part,error,silent);
                        log.write(new JSONObject().put("source","mtk.live.link_break").put("number",relink.breaks).put("timeMs",System.currentTimeMillis())
                            .put("elapsedMs",SystemClock.elapsedRealtime()).put("lastedMs",lasted).put("reason",why).put("error",error)
                            .put("retryInS",pause).put("result",part).toString()+"\n");
                        keepFiles(SystemClock.elapsedRealtime());
                        Observer o=observer;
                        if(o!=null)o.link("Связь с модемом прервалась: "+why+" · восстанавливаем");
                        synchronized(report){report.setLength(0);report.append("link_breaks=").append(relink.breaks).append(" last=").append(why).append('\n');}
                        if(!pause(pause))break;
                    }
                }finally{android.finish();gps.stop();heat.finish();if(any!=null)any.rest();}
                android.drain(log);
                synchronized(report){report.append("gps_points=").append(gps.points.size()).append('\n');
                    report.append("android_poller_slowest_ms=").append(android.slowestMs).append('\n').append("capture_service=").append(CaptureService.state).append('\n');}
            }catch(Exception e){synchronized(report){report.append("Ошибка: ").append(Relink.describe(e));}}
            String result; synchronized(report){result=report.toString();}
            synchronized(this){finished=true;}
            speedTestEvents.close();
            speedTestEvents.writeTo(log);
            SibCache.save(context.getFilesDir());
            log.write(new JSONObject().put("source","mtk.live.sib_cache_saved").put("save",SibCache.saveStatus).toString()+"\n");
            if(startEpochMs!=0)for(String l:ModemFilter.emdloggerLog(startEpochMs))
                log.write(new JSONObject().put("source","mtk.live.emdlogger_log").put("line",l).toString()+"\n");
            synchronized(this){
                if (gate.recording()) {
                    stopRecording(stopRequestedBy==null?"сеанс захвата закончился":stopRequestedBy);
                }
            }
            end(context,result);
        }catch(Exception e){closed(false);end(context,"Ошибка журнала: "+Relink.describe(e));}
    }
    /** Setting: a modem held by another program is taken from it. */
    static final String TAKE="take_modem";
    private int failedStarts;
    /** The capture has ended by itself before it began. */
    synchronized boolean neverStarted(){return !everStarted&&stopRequestedBy==null;}
    /** False when the session was stopped meanwhile. */
    private synchronized boolean pause(int seconds) throws InterruptedException {
        long until=SystemClock.elapsedRealtime()+seconds*1000L,left;
        while(stopRequestedBy==null&&(left=until-SystemClock.elapsedRealtime())>0)wait(left);
        return stopRequestedBy==null;
    }
    /** One run of the helper, from its start to its last byte. Returns what went wrong in the app, null if nothing did. */
    private String attempt(String command,Writer log,AndroidPoller android,AndroidGsmCell gsmCell,LiveTrack gps,RegistryLteBandwidth registry){
        Process p=null;Thread diagnostic=null,watch=null;DmfTrace reader=null;String error=null;
        try{
            synchronized(this){
                if(stopRequestedBy!=null)throw new IOException("Замер отменён");
                p=helper=new ProcessBuilder("su","-c",command).start();
                helperStarted=true;
            }
            Process run=p;
            diagnostic=new Thread(()->{
                try(BufferedReader in=new BufferedReader(new InputStreamReader(run.getErrorStream()))){
                    String line;while((line=in.readLine())!=null)synchronized(report){if(report.length()<4096)report.append(line).append('\n');}
                }catch(IOException ignored){}
            });
            diagnostic.setDaemon(true);diagnostic.start();
            RawTee raw;
            synchronized(this){
                raw=rawTee;
                if(raw!=null)raw.source(p.getInputStream());
                else {
                    raw=new RawTee(p.getInputStream());
                    // Bounded whole-frame prefix, then streams 0x00 and 0x96 with short windows of the others.
                    if(pendingRecord!=null)setRawTarget(raw,RawTee.forLog(pendingRecord),pendingDspWindow);
                    rawTee=raw;
                }
            }
            watch=new Thread(()->watch(run),"mtk-watch");
            watch.setDaemon(true);watch.start();
            reader=new DmfTrace(log,"2311DRK48G".equalsIgnoreCase(Build.MODEL));
            lastBytes=lastSeenMs=0;
            reader.cells.check(check);
            read(reader,raw,log,android,gsmCell,gps,registry);
        }catch(Exception|StackOverflowError|OutOfMemoryError e){error=Relink.describe(e);}
        if(watch!=null)watch.interrupt();
        if(check!=null&&reader!=null)try{
            checkLoggedMs=0;tellCheck(reader,android,SystemClock.elapsedRealtime(),log);
            check.ended(reader.scanned,reader.cells.ota.messages,reader.events);
        }catch(IOException|RuntimeException ignored){}
        if(p==null)return error;
        synchronized(this){closeHelperInput();}
        try{
            // It puts the port of the modem back before it exits; the next run waits for that.
            if(!p.waitFor(STOP_GRACE_MS,java.util.concurrent.TimeUnit.MILLISECONDS))p.destroy();
            int exit=p.waitFor(2,java.util.concurrent.TimeUnit.SECONDS)?p.exitValue():-1;
            if(diagnostic!=null)diagnostic.join(2500);
            RawTee raw=rawTee;
            if(reader!=null&&raw!=null)
                synchronized(report){report.append("em_asked=").append(reader.cells.emAsked.summary()).append('\n').append("exit=").append(exit).append("  bytes=").append(reader.scanned).append("  fields=").append(reader.events).append("  carrier_measurements=").append(reader.carrierMeasurements).append("  lte_scheduling_records=").append(reader.scheduling.exported).append("  lte_bandwidth_candidates=").append(reader.bandwidthCandidates).append("  lte_dl_mcs_context=").append(reader.carrierMcs.exported).append("  lte_dl_mcs_window=").append(reader.dlMcsWindow.exported).append("  data_ps=").append(reader.dataPs).append("  ps_headers=").append(reader.psHeaders).append("  foreign_ps_fields=").append(reader.foreignPsFields).append("  raw_bytes=").append(raw.copied).append("  l1_blocks=").append(reader.cells.blocks).append("  l1_records=").append(reader.cells.records).append("  l1_cells=").append(reader.cells.cellRecords).append("  l1_rejected=").append(reader.cells.rejected).append("  dsp_records=").append(reader.cells.dsp.records).append("  dsp_decoded=").append(reader.cells.dsp.decoded).append("  mipc_messages=").append(reader.cells.mipc.messages).append("  mipc_decoded=").append(reader.cells.mipc.decoded).append("  meas_messages=").append(reader.cells.meas.messages).append("  meas_cells=").append(reader.cells.meas.cellsDecoded).append("  icd_messages=").append(reader.cells.icd.messages).append("  icd_cc_meas=").append(reader.cells.icd.decoded).append("  lte_handovers=").append(reader.cells.icd.handovers()).append("  lte_releases=").append(reader.cells.icd.releases()).append("  rrc_setups=").append(reader.cells.icd.rrcSetups()).append("  rrc_setup_failures=").append(reader.cells.icd.rrcFailures()).append("  rrc_failure_series=").append(reader.cells.icd.rrcFailureSeries()).append("  lte_ping_pong=").append(reader.cells.icd.pingPongs()).append("  gsm_rr_decoded=").append(reader.cells.gsm.decoded).append("  gsm_idle_decoded=").append(reader.cells.gsmIdle.decoded).append("  rat_transitions=").append(reader.cells.rat.transitions).append("  ota_messages=").append(reader.cells.ota.messages).append("  ota_duplicates=").append(reader.cells.ota.duplicates).append("  host_replies=").append(reader.cells.host.replies);}
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        return error;
    }

    private HeatReader heat;
    private volatile boolean silent;
    /** Of the reader: a jump means that the app stood still or the modem was silent. */
    private long lastSeenMs;
    /** The logger can restart and forget our request: the pipe stays open, and no data ever come. Ticks, not a clock: a frozen app has not waited. */
    private void watch(Process p){
        long seen=-1;int quiet=0;
        try{
            while(p.isAlive()){
                Thread.sleep(1000);
                RawTee raw=rawTee;
                long now=raw==null?0:raw.reads;
                if(now!=seen){seen=now;quiet=0;continue;}
                // Root may still be asked for: before the first data only a started capture is timed.
                synchronized(report){if(report.indexOf("capture_started")<0)continue;}
                if(++quiet<Relink.SILENCE_S)continue;
                silent=true;
                synchronized(this){if(helper==p)closeHelperInput();}
                return;
            }
        }catch(InterruptedException ended){}
    }

    private void end(Context context,String message){
        synchronized(this){finished=true;}
        CaptureService.stop(context);
        if(current==this)current=null;
        Observer o=observer;
        if(o!=null)o.done(message);
    }

    private void read(DmfTrace reader,RawTee raw,Writer log,AndroidPoller android,AndroidGsmCell gsmCell,LiveTrack gps,RegistryLteBandwidth registry) throws IOException {
        MobileTraffic traffic=new MobileTraffic();
        String[] lastRate={"—"};
        AndroidLteBandwidth.Sample[] loggedBandwidth={null};
        reader.live(raw,SystemClock::elapsedRealtime,(bytes,fields,last,changes,carriers,averageMcs,carrierMcs,ulReport,primary,cellConfig,servingIdentity,secondary)->{
            speedTestEvents.writeTo(log);
            android.drain(log);heat.drain(log);
            selectDataPs(reader,android.dataSlot,log);
            long elapsedMs=SystemClock.elapsedRealtime();
            gps.drain(reader.cells,reader.dataPs,elapsedMs,log);
            if(lastSeenMs>0&&elapsedMs-lastSeenMs>=2000)
                log.write("{\"source\":\"mtk.live.app_pause\",\"ms\":"+(elapsedMs-lastSeenMs)+",\"elapsedMs\":"+elapsedMs+"}\n");
            lastSeenMs=elapsedMs;
            if(traffic.due(elapsedMs)){
                MobileTraffic.Sample trafficSample=traffic.accept(elapsedMs,
                    TrafficStats.getMobileRxBytes(),TrafficStats.getMobileTxBytes());
                if(trafficSample!=null){
                    lastRate[0]=trafficSample.display();
                    writeTrafficSample(log,trafficSample,elapsedMs);
                }
            }
            android.primary=primary;
            AndroidLteBandwidth.Sample sample=android.sample;
            if(sample!=null && sample!=loggedBandwidth[0]){
                writeBandwidth(log,sample);
                loggedBandwidth[0]=sample;
            }
            // Also without a screen: this keeps the caches and the journal.
            String state=overview(reader,gsmCell,elapsedMs,log)+gps.status;
            keepFiles(elapsedMs);
            if(check!=null&&elapsedMs-checkedMs>=3000)tellCheck(reader,android,elapsedMs,log);
            try {
                Observer screenNow=observer;
                if(screenNow!=null)screenNow.radio(bytes,fields,last,changes,carriers+registry.secondarySummary(secondary),averageMcs,carrierMcs,lastRate[0],ulReport,
                    sample==null?null:sample.bandwidthKHz,cellConfig,servingIdentity,
                    registry.update(primary,cellConfig==null,secondary,log),
                    state+"\n\n"+psSummary(reader)+android.dataText+android.gsmText+cellTable(reader,servingIdentity,elapsedMs),android.dataHistory);
            } catch(InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        });
    }
    /** Trial mode of the developer: another chip may be behind the stream. Null when it is off. */
    private AnyModem any;
    private StreamCheck check;
    private long checkedMs,checkLoggedMs;
    boolean unproven(){AnyModem a=any;return a!=null&&a.foreign();}
    private void tellCheck(DmfTrace reader,AndroidPoller android,long nowMs,Writer log) throws IOException {
        checkedMs=nowMs;
        RadioState.Snap s=screen;int slot=android.dataSlot;int[] a=android.dataCell.lte;
        if(s!=null&&slot>=0&&slot<2&&s.sims[slot].lte())check.cell(s.sims[slot].earfcn,s.sims[slot].pci,a[0],a[1]);
        String text=check.report(reader.scanned,reader.cells.ota.messages,reader.events);
        StreamCheck.last=text+"\n"+any.text();
        if(checkLoggedMs!=0&&nowMs-checkLoggedMs<30000)return;
        checkLoggedMs=nowMs;
        try{log.write(new JSONObject().put("source","mtk.live.stream_check").put("elapsedMs",nowMs).put("foreign",any.foreign()).put("text",text).toString()+"\n");}
        catch(org.json.JSONException ignored){}
    }
    private static long lastPowerLog;
    private static volatile File filesDir;
    private String overview(DmfTrace reader,AndroidGsmCell gsm,long nowMs,Writer log) throws IOException {
        synchronized(gate) { screenAudit.drain(log); }
        NsgPages.update(reader.cells,gsm,reader.dataPs,reader.powerMcs,nowMs);
        if(reader.scanned>lastBytes){
            if(screen!=null && nowMs-screen.nowMs>RadioState.STREAM_TIMEOUT)
                reader.cells.icd.screenSince=nowMs;
            boolean first=lastBytes==0;
            lastBytes=reader.scanned;
            screen=RadioState.update(reader.cells,gsm,reader.dataPs,nowMs);
            if(first) gate.appendHeader("{\"source\":\"mtk.live.first_modem_snapshot\",\"elapsedMs\":"+nowMs
                +",\"startupMs\":"+Math.max(0,nowMs-requestedAtMs)+"}\n");
        }
        NasIds.refresh();AndroidTold.refresh();QosAsked.refresh(app);
        boolean on=recording();
        if(on&&!qosNoted)for(String n:QosAsked.LAST)if(n!=null&&!QosAsked.NOTES.contains(n))gate.append("{\"source\":\"mtk.live.qos_asked\","+n+",\"beforeRecord\":true,\"elapsedMs\":"+nowMs+"}\n");
        qosNoted=on;
        for(String n;(n=QosAsked.NOTES.poll())!=null;)gate.append("{\"source\":\"mtk.live.qos_asked\","+n+",\"elapsedMs\":"+nowMs+"}\n");
        if(filesDir!=null)SibCache.saveIfDue(filesDir);
        if(nowMs-lastPowerLog>=5000){
            String j=reader.powerMcs.json();
            if(!j.isEmpty()){
                lastPowerLog=nowMs;
                log.write("{\"source\":\"mtk.live.lte_power_mcs\",\"elapsedMs\":"+nowMs+",\"dataPs\":"+reader.dataPs+","+j+"}\n");
            }
        }
        return RadioOverview.render(reader.cells,gsm,reader.dataPs,nowMs);
    }
    private static String cellTable(DmfTrace reader,PeriodicLteIdentity.Sample serving,long nowMs){
        ServingCellHistory.Identity id=serving==null?null:serving.primary;
        return reader.cells.summary(nowMs,id==null?-1:id.earfcn,id==null?-1:id.pci)+reader.cells.dsp.summary(nowMs,reader.dataPs)+reader.cells.icd.summary(nowMs,reader.dataPs)+reader.cells.meas.summary(nowMs,reader.dataPs)+reader.cells.mipc.summary(nowMs,reader.dataPs);
    }
    // MTK numbers protocol stacks by SIM slot (ps_id 1 matched slot 1 in field logs): follow the data SIM.
    /** slot from the Android poller (-2 until its first run). */
    private static void selectDataPs(DmfTrace reader,int slot,Writer log) throws IOException {
        if(slot==-2)return;
        int ps=slot>=0?slot:-1;
        if(ps==reader.dataPs)return;
        reader.dataPs=ps;
        log.write("{\"source\":\"mtk.live.ps_filter\",\"timeMs\":"+System.currentTimeMillis()+
            ",\"elapsedMs\":"+SystemClock.elapsedRealtime()+",\"dataSlot\":"+slot+",\"dataPs\":"+ps+"}\n");
    }

    private static String psSummary(DmfTrace reader){
        int ps=reader.dataPs;
        return ps<0?"Поток MTK · SIM данных не определена, показаны обе SIM\n\n":
            "Поток MTK · только PS "+ps+" (SIM данных) · полей другой SIM: "+reader.foreignPsFields+"\n\n";
    }

    private static void writeBandwidth(Writer log,AndroidLteBandwidth.Sample sample) throws IOException {
        log.write("{\"source\":\"android.live.lte_bandwidth\",\"timeMs\":"+System.currentTimeMillis()+
            ",\"measurementElapsedMs\":"+sample.measurementElapsedMs+",\"earfcn\":"+sample.earfcn+
            ",\"pci\":"+sample.pci+",\"bandwidthKHz\":"+sample.bandwidthKHz+"}\n");
    }

    private static void writeTrafficSample(Writer log,MobileTraffic.Sample sample,long elapsedMs) throws IOException {
        try {
            JSONObject entry=new JSONObject()
                .put("source","android.mobile_traffic")
                .put("timeMs",System.currentTimeMillis())
                .put("elapsedMs",elapsedMs)
                .put("intervalMs",sample.intervalMs)
                .put("rxBytes",sample.rxBytes==null?JSONObject.NULL:sample.rxBytes)
                .put("txBytes",sample.txBytes==null?JSONObject.NULL:sample.txBytes)
                .put("rxMbps",sample.rxBytes==null?JSONObject.NULL:sample.mbps(sample.rxBytes))
                .put("txMbps",sample.txBytes==null?JSONObject.NULL:sample.mbps(sample.txBytes));
            log.write(entry.toString()+"\n");
        } catch(org.json.JSONException e) {
            throw new IOException("Ошибка записи счётчиков трафика",e);
        }
    }

}
