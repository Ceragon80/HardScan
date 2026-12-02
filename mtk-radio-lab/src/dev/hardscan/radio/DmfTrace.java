package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

final class DmfTrace {
    private static final byte[] PREFIX="[CODE DMF] ".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern PARAM=Pattern.compile("(?:^|,\\s*)([a-zA-Z0-9_]+)\\s*=\\s*(-?\\d+)(?=,|$)");
    private static final Pattern WANTED=Pattern.compile("serv_earfcn|physical_cell_id|cell_id|servindex|serv_rsrp|serv_rsrq|serv_rssnr|(?:rsrp|rsrq|rssi|sinr)(?:_rx[0-3])?|lte_dl_mcs|dl_bler0|dl_bler|ul_bler|freq_band_indicator|dl_bandwidth|ul_bandwidth|cell_measurement_bw|sdap_throughput_dl|sdap_throughput_ul|is_rrc_idle_mode|rach_reason_temp_lte|rach_result|rach_attempt_counter|mcc|mnc|tracking_area_code|dl_frequency|ul_frequency|l1_dl_tput|l1_ul_tput|ip_sdap_dl_tput|ip_sdap_ul_tput|ul_grant");
    final Map<String,Integer> latest=new LinkedHashMap<>();
    long events, scanned, carrierMeasurements;
    int parts;
    private ServingCellHistory history=new ServingCellHistory();
    private final RecentDlMcs dlMcs=new RecentDlMcs();
    interface Progress {void update(long bytes,long events,Map<String,Integer> latest,String changes,String carriers,String averageMcs) throws IOException;}
    private Progress progress;
    private boolean live;
    private final Writer output;
    DmfTrace(Writer output){this.output=output;}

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
                    part(name.endsWith(".gz")?new GZIPInputStream(zip):zip);
                else throw new IOException("В архиве ожидаются только файлы .log или .log.gz");
                zip.closeEntry();
            }
        }else part(first==31 && second==139?new GZIPInputStream(src):src);
        if(events==0)throw new IOException("Поддерживаемые поля [CODE DMF] не найдены");
        output.flush();
    }
    private void part(InputStream src) throws IOException {
        for(byte magic:new byte[]{'!','N','S','G'})if(src.read()!=magic)throw new IOException("Нет сигнатуры !NSG");
        parts++;history=new ServingCellHistory();scan(src,4);
    }
    void live(InputStream input,Progress listener) throws IOException {
        live=true;progress=listener;scan(input,0);output.flush();
    }
    private void scan(InputStream src,long offset) throws IOException {
        long nextUpdate=0;
        byte[] buf=new byte[65536],line=new byte[384];long start=0;
        int matched=0,length=-1,n;
        while((n=src.read(buf))!=-1){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            scanned+=n;
            if(scanned>1024L*1024*1024)throw new IOException("Лимит распаковки 1 ГиБ");
            for(int i=0;i<n;i++,offset++){
                int c=buf[i]&255;
                if(length>=0){
                    if(c==0){emit(line,length,start);length=-1;}
                    else if(c<32||c>126||length==line.length)length=-1;
                    else line[length++]=(byte)c;
                }else if(c==PREFIX[matched]){
                    if(++matched==PREFIX.length){matched=0;length=0;start=offset-PREFIX.length+1;}
                }else matched=c==PREFIX[0]?1:0;
            }
            if(live && System.nanoTime()>=nextUpdate){
                publish();nextUpdate=System.nanoTime()+500000000L;
            }
        }
        if(live)publish();
    }
    private void publish() throws IOException {
        long now=System.currentTimeMillis();
        progress.update(scanned,events,new LinkedHashMap<>(latest),history.display(),
            history.carrierSummary(now),dlMcs.display(System.nanoTime()/1000000));
    }
    private void emit(byte[] bytes,int size,long offset) throws IOException {
        Matcher m=PARAM.matcher(new String(bytes,0,size,StandardCharsets.US_ASCII));
        if(!m.find()){history.accept("",0,0);return;}
        do{
            String key=m.group(1);

            int value;
            try{value=Integer.parseInt(m.group(2));}catch(NumberFormatException ignore){history.accept("",0,0);continue;}
            long receivedMs=live?System.currentTimeMillis():0;
            boolean changed=history.accept(key,value,receivedMs);
            if(!WANTED.matcher(key).matches())continue;
            if(live && changed){latest.clear();dlMcs.clear();}
            if(live && key.equals("lte_dl_mcs"))dlMcs.add(value,System.nanoTime()/1000000);
            if(!live || !(key.equals("servindex") || key.equals("physical_cell_id") ||
                key.equals("serv_earfcn")))latest.put(key,value);
            events++;
            output.write((live?"{\"timeMs\":"+receivedMs+",\"source\":\"mtk.live":"{\"source\":\"nsg.dmf") + "\",\"part\":"+parts+",\"byteOffset\":"+offset+",\"field\":\""+key+"\",\"value\":"+value+"}\n");
            ServingCellHistory.Measurement signal=history.takeMeasurement();
            if(signal!=null)writeMeasurement(signal,offset);
        }while(m.find());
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
