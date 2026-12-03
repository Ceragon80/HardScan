package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.*;
import java.util.zip.*;

final class DmfTrace {
    private static final byte[] PREFIX="[CODE DMF] ".getBytes(StandardCharsets.US_ASCII);
    private static final String INDEXED_LTE_KEY="lte_(?:power|pathloss)\\[0\\]";
    private static final Pattern PARAM=Pattern.compile("(?:^|,\\s*)("+INDEXED_LTE_KEY+"|[a-zA-Z0-9_]+)\\s*=\\s*(-?\\d+)(?=,|$)");
    private static final Pattern WANTED=Pattern.compile("serv_earfcn|physical_cell_id|cell_id|servindex|serv_rsrp|serv_rsrq|serv_rssnr|(?:rsrp|rsrq|rssi|sinr)(?:_rx[0-3])?|lte_dl_mcs|dl_bler0|dl_bler|ul_bler|freq_band_indicator|dl_bandwidth|ul_bandwidth|cell_measurement_bw|sdap_throughput_dl|sdap_throughput_ul|is_rrc_idle_mode|rach_reason_temp_lte|rach_result|rach_attempt_counter|mcc|mnc|tracking_area_code|dl_frequency|ul_frequency|l1_dl_tput|l1_ul_tput|ip_sdap_dl_tput|ip_sdap_ul_tput|ul_grant|rank_indicator|cqi_codeword_0|pwr_lte|path_loss|power|lte_pathloss|lte_power|"+INDEXED_LTE_KEY);
    final Map<String,Integer> latest=new LinkedHashMap<>();
    long events, scanned, carrierMeasurements;
    long bandwidthCandidates;
    int parts, incompleteGzipParts;
    private static final long UL_FRESHNESS_NS=5_000_000_000L;
    private static final long POWER_WINDOW_FRESHNESS_NS=10_000_000_000L;
    private long ulRateSeen, ulBlerSeen, ulGrantSeen, ulIpRateSeen, ulReportSeen, powerWindowSeen;
    private LteUplinkReport.Sample lastUlReport;
    private long indexedPowerSeen, indexedPathLossSeen;
    private ServingCellHistory history=new ServingCellHistory();
    private final RecentDlMcs dlMcs=new RecentDlMcs();
    interface Progress {void update(long bytes,long events,Map<String,Integer> latest,String changes,String carriers,String averageMcs,LteUplinkReport.Sample ulReport,ServingCellHistory.Identity primary,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,Map<Integer,ServingCellHistory.Identity> secondary) throws IOException;}
    private Progress progress;
    private LongSupplier elapsedClock;
    private boolean live;
    private final Writer output;
    final LteSchedulingContext scheduling;
    final LteCarrierMcsContext carrierMcs;
    final LteDlMcsWindow dlMcsWindow;
    private final LteUplinkReport uplink;
    private final LteCellConfiguration cellConfiguration=new LteCellConfiguration();
    private final PeriodicLteIdentity periodicIdentity=new PeriodicLteIdentity();
    private String previousField="";
    private L1Record pendingL1;
    private int previousValue;
    private long previousOffset;
    private long measurementWidthOffset=-1;
    private int measurementWidthCode;
    private final PowerSamples powerSamples=new PowerSamples();
    private final PowerSamples pathLossSamples=new PowerSamples();

    private static final class PowerSamples {
        long count, sum;
        int min, max;
        Integer reportedTotal;

        void add(int value){
            if(count++==0){min=value;max=value;}
            else{min=Math.min(min,value);max=Math.max(max,value);}
            sum+=value;
        }

        boolean matches(int reportedMean){
            return count>0 && reportedTotal!=null && sum==reportedTotal && sum/count==reportedMean;
        }

        String json(){
            return "{\"count\":"+count+
                (count==0?"":",\"minCode\":"+min+",\"maxCode\":"+max+",\"sumCode\":"+sum)+
                ",\"reportedTotalCode\":"+reportedTotal+"}";
        }

        void reset(){count=0;sum=0;reportedTotal=null;}
    }

    private static final class L1Record {
        final int value;
        final long offset, receivedMs;

        L1Record(int value,long offset,long receivedMs){
            this.value=value;this.offset=offset;this.receivedMs=receivedMs;
        }
    }

    DmfTrace(Writer output){
        this.output=output;
        this.scheduling=new LteSchedulingContext(output);
        this.carrierMcs=new LteCarrierMcsContext(output);
        this.dlMcsWindow=new LteDlMcsWindow(output);
        this.uplink=new LteUplinkReport(output);
    }

    void read(InputStream input) throws IOException {
        BufferedInputStream src=new BufferedInputStream(input);
        src.mark(4);
        int first=src.read(),second=src.read();src.reset();
        if(first=='P' && second=='K'){
            ZipInputStream zip=new ZipInputStream(src);ZipEntry entry;
            int entries=0;
            while((entry=zip.getNextEntry())!=null){
                if(++entries>32)throw new IOException("Слишком много частей в архиве");
                String name=entry.getName().toLowerCase(Locale.ROOT);
                if(!entry.isDirectory() && (name.endsWith(".log")||name.endsWith(".log.gz")))
                    part(zip,name.endsWith(".gz"));
                else throw new IOException("В архиве ожидаются только файлы .log или .log.gz");
                zip.closeEntry();
            }
        }else part(src,first==31 && second==139);
        if(events==0)throw new IOException("Поддерживаемые поля [CODE DMF] не найдены");
        output.flush();
    }
    private void part(InputStream input,boolean gzip) throws IOException {
        InputStream src=gzip?new GZIPInputStream(input):input;
        for(byte magic:new byte[]{'!','N','S','G'})if(src.read()!=magic)throw new IOException("Нет сигнатуры !NSG");
        parts++;history=new ServingCellHistory();previousField="";
        resetPowerSamples();
        uplink.reset();
        cellConfiguration.reset();
        periodicIdentity.reset();
        measurementWidthOffset=-1;
        scan(src,4,gzip);
    }
    void live(InputStream input,LongSupplier elapsedClock,Progress listener) throws IOException {
        live=true;this.elapsedClock=elapsedClock;progress=listener;scan(input,0,false);output.flush();
    }
    private void scan(InputStream src,long offset,boolean recoverGzip) throws IOException {
        long eventsAtStart=events;
        long nextUpdate=0;
        ShortEnvelopeProbe probe=new ShortEnvelopeProbe();
        byte[] buf=new byte[65536],line=new byte[384];long start=0;
        int matched=0,length=-1,n;
        while(true){
            try{n=src.read(buf);}catch(EOFException truncated){
                if(!recoverGzip || events==eventsAtStart)throw truncated;
                incompleteGzipParts++;
                output.write("{\"source\":\"nsg.import_warning\",\"part\":"+parts+
                    ",\"byteOffset\":"+offset+",\"reason\":\"incomplete_gzip\"}\n");
                break;
            }
            if(n==-1)break;
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            scanned+=n;
            if(scanned>1024L*1024*1024)throw new IOException("Лимит распаковки 1 ГиБ");
            for(int i=0;i<n;i++,offset++){
                int c=buf[i]&255;
                probe.accept(c);
                if(length>=0){
                    if(c==0){emit(line,length,start);length=-1;}
                    else if(c<32||c>126||length==line.length){
                        length=-1;finishPendingL1("");previousField="";scheduling.boundary();carrierMcs.boundary();dlMcsWindow.reset();uplink.reset();
                    }
                    else line[length++]=(byte)c;
                }else if(c==PREFIX[matched]){
                    if(++matched==PREFIX.length){matched=0;length=0;start=offset-PREFIX.length+1;}
                }else matched=c==PREFIX[0]?1:0;
            }
            if(live && System.nanoTime()>=nextUpdate){
                probe.writeLiveInterval(output);
                publish();nextUpdate=System.nanoTime()+500000000L;
            }
        }
        finishPendingL1("");
        scheduling.boundary();carrierMcs.boundary();dlMcsWindow.reset();
        if(live)probe.writeLiveInterval(output);
        probe.writeSummary(output,live,parts);
        if(live)publish();
    }
    private void publish() throws IOException {
        long now=System.currentTimeMillis();
        long monotonicNow=System.nanoTime();
        Map<String,Integer> snapshot=new LinkedHashMap<>(latest);
        if(monotonicNow-ulRateSeen>UL_FRESHNESS_NS)snapshot.remove("l1_ul_ip_sdap_summary");
        if(monotonicNow-ulBlerSeen>UL_FRESHNESS_NS)snapshot.remove("ul_bler");
        if(monotonicNow-ulGrantSeen>UL_FRESHNESS_NS)snapshot.remove("ul_grant");
        if(monotonicNow-ulIpRateSeen>UL_FRESHNESS_NS)snapshot.remove("ip_sdap_ul_tput");
        if(monotonicNow-powerWindowSeen>POWER_WINDOW_FRESHNESS_NS){
            snapshot.remove("lte_window_power_code");
            snapshot.remove("lte_window_path_loss_code");
        }
        if(monotonicNow-indexedPowerSeen>POWER_WINDOW_FRESHNESS_NS)snapshot.remove("lte_power[0]");
        if(monotonicNow-indexedPathLossSeen>POWER_WINDOW_FRESHNESS_NS)snapshot.remove("lte_pathloss[0]");
        ServingCellHistory.Identity primary=history.primaryIdentity(now);
        PeriodicLteIdentity.Sample identity=periodicIdentity.forPrimary(primary);
        LteCellConfiguration.Sample config=cellConfiguration.forPrimary(primary);
        if(config!=null && config.network!=null && identity!=null && !config.network.sameCell(identity.network))
            config=null;
        progress.update(scanned,events,snapshot,history.display(),
            history.carrierSummary(now),dlMcs.display(monotonicNow/1000000),
            monotonicNow-ulReportSeen<=UL_FRESHNESS_NS?lastUlReport:null,primary,config,identity,
            history.secondaryIdentities(now));
    }
    private void emit(byte[] bytes,int size,long offset) throws IOException {
        Matcher m=PARAM.matcher(new String(bytes,0,size,StandardCharsets.US_ASCII));
        if(!m.find()){history.accept("",0,0);finishPendingL1("");previousField="";scheduling.boundary();carrierMcs.boundary();dlMcsWindow.reset();uplink.reset();return;}
        do{
            String key=m.group(1);

            int value;
            try{value=Integer.parseInt(m.group(2));}catch(NumberFormatException ignore){history.accept("",0,0);finishPendingL1("");previousField="";scheduling.boundary();carrierMcs.boundary();dlMcsWindow.reset();uplink.reset();continue;}
            long receivedMs=live?System.currentTimeMillis():0;
            scheduling.accept(key,value,offset,receivedMs,parts,live);
            long observations=history.primaryObservations();
            boolean changed=history.accept(key,value,receivedMs);
            if(history.primaryObservations()!=observations){
                ServingCellHistory.Identity primary=history.primaryIdentity(receivedMs);
                cellConfiguration.observePrimary(primary,offset,receivedMs,parts,live,output);
                periodicIdentity.observePrimary(primary,offset,receivedMs,parts,live,output);
            }
            cellConfiguration.accept(key,value,offset,receivedMs);
            long receivedElapsedMs=live && key.equals("lte_dl_mcs")?elapsedClock.getAsLong():0;
            carrierMcs.accept(key,value,offset,receivedMs,receivedElapsedMs,parts,live,history);
            dlMcsWindow.accept(key,value,offset,receivedMs,receivedElapsedMs,parts,live);
            if(changed){
                resetPowerSamples();
                measurementWidthOffset=-1;
                uplink.reset();
                lastUlReport=null;
                if(live){latest.clear();dlMcs.clear();}
            }
            LteUplinkReport.Sample report=uplink.accept(key,value,offset,receivedMs,parts,live);
            if(live && report!=null){lastUlReport=report;ulReportSeen=System.nanoTime();}
            boolean pairedUlRate=pendingL1!=null && key.equals("l1_ul_tput");
            finishPendingL1(key);
            if(pairedUlRate){
                latest.put("l1_ul_ip_sdap_summary",value);
                ulRateSeen=System.nanoTime();
                output.write((live?"{\"timeMs\":"+receivedMs+",\"source\":\"mtk.live.l1_ul":
                    "{\"source\":\"nsg.dmf.l1_ul")+"\",\"part\":"+parts+",\"byteOffset\":"+offset+
                    ",\"context\":\"ip_sdap_summary\",\"rawValue\":"+value+"}\n");
            }
            if(key.equals("ul_bler"))ulBlerSeen=System.nanoTime();
            if(key.equals("ul_grant"))ulGrantSeen=System.nanoTime();
            if(key.equals("ip_sdap_ul_tput"))ulIpRateSeen=System.nanoTime();
            switch(key){
                case "lte_power[0]":
                    indexedPowerSeen=System.nanoTime();
                    powerSamples.add(value);
                    break;
                case "lte_pathloss[0]":
                    indexedPathLossSeen=System.nanoTime();
                    pathLossSamples.add(value);
                    break;
                case "lte_power":
                    powerSamples.reportedTotal=value;
                    break;
                case "lte_pathloss":
                    pathLossSamples.reportedTotal=value;
                    break;
            }
            if(key.equals("l1_dl_tput")){
                L1Record sample=new L1Record(value,offset,receivedMs);
                if(previousField.equals("dl_bler0"))writeL1(sample,"bler_report");
                else if(previousField.equals("ip_sdap_ul_tput"))pendingL1=sample;
                else writeL1(sample,"unclassified");
            }
            if(key.equals("power") && previousField.equals("path_loss"))
                writePowerWindow(previousValue,value,offset,receivedMs);
            if(key.equals("cell_measurement_bw")){
                measurementWidthOffset=offset;
                measurementWidthCode=value;
            }else if(key.equals("bw_lte")){
                writeBandwidthCandidate(value,offset,receivedMs);
            }
            boolean pairedCqi=key.equals("cqi_codeword_0") && previousField.equals("rank_indicator");
            int rankCode=previousValue;
            previousField=key;
            previousValue=value;
            previousOffset=offset;
            if(!WANTED.matcher(key).matches())continue;
            // Keep identity assembly on the same bounded stream of fields as the JSONL export.
            periodicIdentity.accept(key,value,offset,receivedMs);
            if(live && key.equals("lte_dl_mcs"))dlMcs.add(value,System.nanoTime()/1000000);
            if(!live || !(key.equals("servindex") || key.equals("physical_cell_id") ||
                key.equals("serv_earfcn") || key.equals("rank_indicator") || key.equals("cqi_codeword_0")))latest.put(key,value);
            if(live && pairedCqi){
                latest.put("rank_indicator",rankCode);
                latest.put("cqi_codeword_0",value);
            }
            events++;
            output.write((live?"{\"timeMs\":"+receivedMs+",\"source\":\"mtk.live":"{\"source\":\"nsg.dmf") + "\",\"part\":"+parts+",\"byteOffset\":"+offset+",\"field\":\""+key+"\",\"value\":"+value+"}\n");
            ServingCellHistory.Measurement signal=history.takeMeasurement();
            if(signal!=null)writeMeasurement(signal,offset);
        }while(m.find());
    }
    private void finishPendingL1(String nextField) throws IOException {
        if(pendingL1==null)return;
        writeL1(pendingL1,nextField.equals("l1_ul_tput")?"ip_sdap_summary":"unclassified");
        pendingL1=null;
    }

    private void writeL1(L1Record sample,String context) throws IOException {
        latest.put("l1_dl_"+context,sample.value);
        output.write((live?"{\"timeMs\":"+sample.receivedMs+",\"source\":\"mtk.live.l1_dl":
            "{\"source\":\"nsg.dmf.l1_dl")+"\",\"part\":"+parts+",\"byteOffset\":"+sample.offset+
            ",\"context\":\""+context+"\",\"rawValue\":"+sample.value+"}\n");
    }

    private void writePowerWindow(int pathLoss,int power,long offset,long receivedMs) throws IOException {
        latest.put("lte_window_path_loss_code",pathLoss);
        latest.put("lte_window_power_code",power);
        powerWindowSeen=System.nanoTime();
        output.write((live?"{\"timeMs\":"+receivedMs+",\"source\":\"mtk.live.lte_power_window":
            "{\"source\":\"nsg.dmf.lte_power_window")+"\",\"part\":"+parts+",\"byteOffset\":"+offset+
            ",\"pathLossCode\":"+pathLoss+",\"powerCode\":"+power+
            ",\"powerSamples\":"+powerSamples.json()+",\"pathLossSamples\":"+pathLossSamples.json()+
            ",\"sampleMeansMatch\":"+(powerSamples.count==pathLossSamples.count &&
                powerSamples.matches(power) && pathLossSamples.matches(pathLoss))+"}\n");
        resetPowerSamples();
    }

    private void resetPowerSamples(){
        powerSamples.reset();
        pathLossSamples.reset();
    }

    private void writeBandwidthCandidate(int code,long offset,long receivedMs) throws IOException {
        boolean hasBand=previousField.equals("lte_dl_frequency_band") && offset-previousOffset<=256;
        boolean hasMeasurement=measurementWidthOffset>=0 && offset-measurementWidthOffset<=4096;
        ServingCellHistory.Identity primary=history.primaryIdentity(receivedMs);
        output.write((live?"{\"source\":\"mtk.live.lte_bandwidth_candidate\",\"timeMs\":"+receivedMs:
            "{\"source\":\"nsg.dmf.lte_bandwidth_candidate\"")+
            ",\"part\":"+parts+",\"byteOffset\":"+offset+",\"bwLteCode\":"+code+
            ",\"reportBandCode\":"+(hasBand?Integer.toString(previousValue):"null")+
            ",\"nearbyMeasurementBandwidthCode\":"+(hasMeasurement?Integer.toString(measurementWidthCode):"null")+
            ",\"nearbyMeasurementByteOffset\":"+(hasMeasurement?Long.toString(measurementWidthOffset):"null")+
            ",\"observedPrimaryEarfcn\":"+(primary==null?"null":Integer.toString(primary.earfcn))+
            ",\"observedPrimaryPci\":"+(primary==null?"null":Integer.toString(primary.pci))+"}\n");
        bandwidthCandidates++;
    }

    private void writeMeasurement(ServingCellHistory.Measurement signal,long offset) throws IOException {
        output.write((live?"{\"timeMs\":"+signal.receivedMs+",\"source\":\"mtk.live.carrier":
            "{\"source\":\"nsg.dmf.carrier") + "\",\"part\":"+parts+",\"byteOffset\":"+offset+
            ",\"servindex\":"+signal.index+",\"pci\":"+signal.pci+",\"earfcn\":"+signal.earfcn+
            ",\"serv_rsrp\":"+signal.rsrp+",\"serv_rsrq\":"+signal.rsrq+
            ",\"serv_rssnr\":"+signal.sinr+
            ",\"rsrp_dbm_estimate\":"+signal.rsrpEstimateDbm()+
            ",\"rsrp_quality\":\""+signal.rsrpQuality()+"\"}\n");
        carrierMeasurements++;
    }

}
