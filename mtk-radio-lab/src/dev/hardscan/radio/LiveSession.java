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
        try {gate.open(f);active=f;screenAudit.start();}
        catch(IOException e){CloudJob.recording.decrementAndGet();throw e;}
    }
    private synchronized void closed(boolean success) {
        if(active==null)return;
        screenAudit.cancel();
        File f=active;
        active=null;
        try { if(success) CloudJob.enqueue(app,f,true); }
        catch(RuntimeException e){CloudJob.status(app,"Ошибка подготовки очереди");}
        finally {CloudJob.recording.decrementAndGet();}
        if(success && CloudJob.prefs(app).getBoolean("auto",false)) CloudJob.schedule(app);
    }
    interface Observer {
        void radio(long bytes,long fields,Map<String,Integer> last,String changes,String carriers,String averageMcs,String carrierMcs,String mobileRate,LteUplinkReport.Sample ulReport,Integer androidBandwidthKHz,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,RegistryLteBandwidth.Sample registryBandwidth,String dataCell,String dataCellHistory);
        void done(String message);
    }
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

    synchronized void requestStop(String reason){
        if(finished || stopRequestedBy!=null)return;
        stopRequestedBy=reason;
        stopRequestedAtMs=System.currentTimeMillis();
        closeHelperInput();
    }

    private void closeHelperInput(){
        if(helper!=null)try{helper.getOutputStream().close();}catch(IOException ignored){}
    }
    /** Capture length in seconds, passed to the native helper (10..3600). */
    int seconds=30;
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
        File[] old=dir.listFiles();
        if(old!=null)for(File o:old)if(o.getName().startsWith("raw-")&&!o.equals(keep))o.delete();
        opened(f);
        recordStartMs=System.currentTimeMillis();
        try{gate.write(new JSONObject().put("source","mtk.live.record_start").put("timeMs",recordStartMs).put("appVersion",appVersion).put("rawMode",dspWindow?"dsp_window":"normal").toString()+"\n");}catch(org.json.JSONException ignored){}
        if(rawTee!=null)setRawTarget(rawTee,keep,dspWindow);
        else {pendingRecord=f;pendingDspWindow=dspWindow;}
    }

    private static void setRawTarget(RawTee raw,File f,boolean dspWindow) throws IOException {
        if(dspWindow)raw.targetDspWindow(f);
        else raw.targetWindows(f);
    }

    /** Ends the recording; the capture goes on. The file gets the counters so far, as at the end of a session. */
    synchronized void stopRecording() throws IOException {
        if(!gate.recording())return;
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
                        .put("recordSeconds",(System.currentTimeMillis()-recordStartMs)/1000).put("result",result).toString()+"\n");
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
    private long startEpochMs;
    void run(Context context,String executable,File file,Observer observer){
        try(Writer log=gate){
            if(file!=null)synchronized(this){opened(file);recordStartMs=System.currentTimeMillis();}
            filesDir=context.getFilesDir();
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
                synchronized(report){report.append("icd_plus=").append(icdArg.isEmpty()?"off":"on")
                    .append("\ncapture_seconds=").append(seconds).append('\n');}
                gate.endHeader();
                Process p;
                synchronized(this){
                    if(stopRequestedBy!=null)throw new IOException("Замер отменён");
                    helper=new ProcessBuilder("su","-c","exec '"+executable+"' "+seconds+icdArg).start();p=helper;
                    helperStarted=true;
                }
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
                Thread watchdog=new Thread(()->{
                    try{Thread.sleep(seconds*1000L+25000);requestStop("watchdog");
                        Thread.sleep(10000);if(p.isAlive())p.destroy();
                    }catch(InterruptedException finished){Thread.currentThread().interrupt();}
                });
                watchdog.setDaemon(true);watchdog.start();
                Thread diagnostic=new Thread(()->{
                    try(BufferedReader in=new BufferedReader(new InputStreamReader(p.getErrorStream()))){
                        String line;while((line=in.readLine())!=null)synchronized(report){if(report.length()<4096)report.append(line).append('\n');}
                    }catch(IOException ignored){}
                });
                diagnostic.start();
                // Long captures: bounded whole-frame prefix, then streams 0x00 and 0x96 with short windows of the others.
                RawTee raw=new RawTee(p.getInputStream());
                synchronized(this){
                    if(file!=null){
                        for(File old:file.getParentFile().listFiles())if(old.getName().startsWith("raw-"))old.delete();
                        if(seconds<=30)raw.target(RawTee.forLog(file),RawTee.LIMIT,RawTee.TOTAL);
                        else raw.targetWindows(RawTee.forLog(file));
                    }else if(pendingRecord!=null)setRawTarget(raw,RawTee.forLog(pendingRecord),pendingDspWindow);
                    rawTee=raw;
                }
                try(InputStream in=raw; RegistryLteBandwidth registry=new RegistryLteBandwidth()){
                    DmfTrace reader=new DmfTrace(log,"2311DRK48G".equalsIgnoreCase(Build.MODEL));
                    MobileTraffic traffic=new MobileTraffic();
                    String[] lastRate={"—"};
                    AndroidLteBandwidth bandwidth=new AndroidLteBandwidth(context);
                    AndroidDataCell dataCell=new AndroidDataCell(context);
                    AndroidGsmCell gsmCell=new AndroidGsmCell(context);
                    AndroidLteTa lteTa=new AndroidLteTa(context);
                    AndroidLteBandwidth.Sample[] loggedBandwidth={null};
                    AndroidPoller android=new AndroidPoller(lteTa,gsmCell,dataCell,bandwidth);
                    android.start();
                    LiveTrack track=new LiveTrack(context);
                    try{
                    reader.live(in,SystemClock::elapsedRealtime,(bytes,fields,last,changes,carriers,averageMcs,carrierMcs,ulReport,primary,cellConfig,servingIdentity,secondary)->{
                        speedTestEvents.writeTo(log);
                        android.drain(log);
                        selectDataPs(reader,android.dataSlot,log);
                        long elapsedMs=SystemClock.elapsedRealtime();
                        track.drain(reader.cells,reader.dataPs,elapsedMs,log);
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
                        try {
                            observer.radio(bytes,fields,last,changes,carriers+registry.secondarySummary(secondary),averageMcs,carrierMcs,lastRate[0],ulReport,
                                sample==null?null:sample.bandwidthKHz,cellConfig,servingIdentity,
                                registry.update(primary,cellConfig==null,secondary,log),
                                overview(reader,gsmCell,elapsedMs,log)+track.status+"\n\n"+psSummary(reader)+android.dataText+android.gsmText+cellTable(reader,servingIdentity,elapsedMs),android.dataHistory);
                        } catch(InterruptedException stopped) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException();
                        }
                    });
                    }finally{android.finish();track.stop();}
                    try{track.save(file);}catch(IOException e){synchronized(report){report.append("track_error=").append(e.getMessage()).append('\n');}}
                    synchronized(report){report.append("gps_points=").append(track.points.size()).append('\n');}
                    android.drain(log);
                    synchronized(report){report.append("android_poller_slowest_ms=").append(android.slowestMs).append('\n');report.append("capture_service=").append(CaptureService.state).append('\n');}
                    int exit=p.waitFor();diagnostic.join(2500);
                    synchronized(report){report.append("exit=").append(exit).append("  bytes=").append(reader.scanned).append("  fields=").append(reader.events).append("  carrier_measurements=").append(reader.carrierMeasurements).append("  lte_scheduling_records=").append(reader.scheduling.exported).append("  lte_bandwidth_candidates=").append(reader.bandwidthCandidates).append("  lte_dl_mcs_context=").append(reader.carrierMcs.exported).append("  lte_dl_mcs_window=").append(reader.dlMcsWindow.exported).append("  data_ps=").append(reader.dataPs).append("  ps_headers=").append(reader.psHeaders).append("  foreign_ps_fields=").append(reader.foreignPsFields).append("  raw_bytes=").append(raw.copied).append("  l1_blocks=").append(reader.cells.blocks).append("  l1_records=").append(reader.cells.records).append("  l1_cells=").append(reader.cells.cellRecords).append("  l1_rejected=").append(reader.cells.rejected).append("  dsp_records=").append(reader.cells.dsp.records).append("  dsp_decoded=").append(reader.cells.dsp.decoded).append("  mipc_messages=").append(reader.cells.mipc.messages).append("  mipc_decoded=").append(reader.cells.mipc.decoded).append("  meas_messages=").append(reader.cells.meas.messages).append("  meas_cells=").append(reader.cells.meas.cellsDecoded).append("  icd_messages=").append(reader.cells.icd.messages).append("  icd_cc_meas=").append(reader.cells.icd.decoded).append("  lte_handovers=").append(reader.cells.icd.handovers()).append("  lte_releases=").append(reader.cells.icd.releases()).append("  rrc_setups=").append(reader.cells.icd.rrcSetups()).append("  rrc_setup_failures=").append(reader.cells.icd.rrcFailures()).append("  rrc_failure_series=").append(reader.cells.icd.rrcFailureSeries()).append("  lte_ping_pong=").append(reader.cells.icd.pingPongs()).append("  gsm_rr_decoded=").append(reader.cells.gsm.decoded).append("  gsm_idle_decoded=").append(reader.cells.gsmIdle.decoded).append("  rat_transitions=").append(reader.cells.rat.transitions).append("  ota_messages=").append(reader.cells.ota.messages).append("  ota_duplicates=").append(reader.cells.ota.duplicates).append("  host_replies=").append(reader.cells.host.replies);}
                    raw.finish();
                }finally{
                    synchronized(this){finished=true;closeHelperInput();}
                    watchdog.interrupt();
                }
            }catch(Exception e){synchronized(report){report.append("Ошибка: ").append(e.getMessage());}}
            String result; synchronized(report){result=report.toString();}
            JSONObject summary=new JSONObject().put("source","mtk.session")
                .put("timeMs",System.currentTimeMillis()).put("result",result);
            synchronized(this){
                finished=true;
                if(stopRequestedBy!=null)summary.put("stopRequestedBy",stopRequestedBy)
                    .put("stopRequestedAtMs",stopRequestedAtMs);
            }
            speedTestEvents.close();
            speedTestEvents.writeTo(log);
            SibCache.save(context.getFilesDir());
            log.write(new JSONObject().put("source","mtk.live.sib_cache_saved").put("save",SibCache.saveStatus).toString()+"\n");
            if(startEpochMs!=0)for(String l:ModemFilter.emdloggerLog(startEpochMs))
                log.write(new JSONObject().put("source","mtk.live.emdlogger_log").put("line",l).toString()+"\n");
            synchronized(this){
                if (gate.recording()) {
                    screenAudit.finish(log);
                    LteReport.writeRawDspStatus(log, rawTee);
                    log.write(summary.toString()+"\n");
                    log.flush();
                    gate.closeTarget();
                    closed(true);
                }
            }
            observer.done(result);
        }catch(Exception e){closed(false);observer.done("Ошибка журнала: "+e.getMessage());}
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
        NasIds.refresh();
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
