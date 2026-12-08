package dev.hardscan.radio;

import android.content.Context;
import android.net.TrafficStats;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.json.JSONObject;

final class LiveSession {
    interface Observer {
        void radio(long bytes,long fields,Map<String,Integer> last,String changes,String carriers,String averageMcs,String carrierMcs,String mobileRate,LteUplinkReport.Sample ulReport,Integer androidBandwidthKHz,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,RegistryLteBandwidth.Sample registryBandwidth,String dataCell,String dataCellHistory);
        void done(String message);
    }
    private Process helper;
    private String stopRequestedBy;
    private long stopRequestedAtMs;
    private boolean finished;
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
    void run(Context context,String executable,File file,Observer observer){
        StringBuilder report=new StringBuilder();
        try(Writer log=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file),StandardCharsets.UTF_8))){
            try{
                if(!new File(executable).canExecute())throw new IOException("Нет ARM64-компонента");
                if(!executable.matches("[a-zA-Z0-9_./~=+:-]+"))throw new IOException("Путь APK не распознан");
                Process p;
                synchronized(this){
                    if(stopRequestedBy!=null)throw new IOException("Замер отменён");
                    helper=new ProcessBuilder("su","-c","exec '"+executable+"'").start();p=helper;
                }
                Thread watchdog=new Thread(()->{
                    try{Thread.sleep(55000);requestStop("watchdog");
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
                try(InputStream in=p.getInputStream(); RegistryLteBandwidth registry=new RegistryLteBandwidth()){
                    DmfTrace reader=new DmfTrace(log,"2311DRK48G".equalsIgnoreCase(Build.MODEL));
                    MobileTraffic traffic=new MobileTraffic();
                    String[] lastRate={"—"};
                    AndroidLteBandwidth bandwidth=new AndroidLteBandwidth(context);
                    AndroidDataCell dataCell=new AndroidDataCell(context);
                    AndroidLteBandwidth.Sample[] loggedBandwidth={null};
                    reader.live(in,SystemClock::elapsedRealtime,(bytes,fields,last,changes,carriers,averageMcs,carrierMcs,ulReport,primary,cellConfig,servingIdentity,secondary)->{
                        speedTestEvents.writeTo(log);
                        long elapsedMs=SystemClock.elapsedRealtime();
                        if(traffic.due(elapsedMs)){
                            MobileTraffic.Sample trafficSample=traffic.accept(elapsedMs,
                                TrafficStats.getMobileRxBytes(),TrafficStats.getMobileTxBytes());
                            if(trafficSample!=null){
                                lastRate[0]=trafficSample.display();
                                writeTrafficSample(log,trafficSample,elapsedMs);
                            }
                        }
                        AndroidLteBandwidth.Sample sample=bandwidth.get(primary,SystemClock.elapsedRealtime());
                        if(sample!=null && sample!=loggedBandwidth[0]){
                            writeBandwidth(log,sample);
                            loggedBandwidth[0]=sample;
                        }
                        try {
                            observer.radio(bytes,fields,last,changes,carriers+registry.secondarySummary(secondary),averageMcs,carrierMcs,lastRate[0],ulReport,
                                sample==null?null:sample.bandwidthKHz,cellConfig,servingIdentity,
                                registry.update(primary,cellConfig==null,secondary,log),
                                dataCell.update(elapsedMs,log),dataCell.historySummary());
                        } catch(InterruptedException stopped) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException();
                        }
                    });
                    int exit=p.waitFor();diagnostic.join(2500);
                    synchronized(report){report.append("exit=").append(exit).append("  bytes=").append(reader.scanned).append("  fields=").append(reader.events).append("  carrier_measurements=").append(reader.carrierMeasurements).append("  lte_scheduling_records=").append(reader.scheduling.exported).append("  lte_bandwidth_candidates=").append(reader.bandwidthCandidates).append("  lte_dl_mcs_context=").append(reader.carrierMcs.exported).append("  lte_dl_mcs_window=").append(reader.dlMcsWindow.exported);}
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
            log.write(summary.toString()+"\n");
            log.flush();observer.done(result);
        }catch(Exception e){observer.done("Ошибка журнала: "+e.getMessage());}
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
