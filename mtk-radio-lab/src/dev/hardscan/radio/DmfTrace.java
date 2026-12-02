package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

final class DmfTrace {
    private static final byte[] PREFIX="[CODE DMF] ".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern PARAM=Pattern.compile("(?:^|,\\s*)([a-zA-Z0-9_]+)\\s*=\\s*(-?\\d+)(?=,|$)");
    private static final Pattern WANTED=Pattern.compile("serv_earfcn|physical_cell_id|cell_id|servindex|(?:rsrp|rsrq|rssi|sinr)(?:_rx[0-3])?|lte_dl_mcs|dl_bler0|dl_bler|ul_bler|freq_band_indicator|dl_bandwidth|ul_bandwidth|cell_measurement_bw|sdap_throughput_dl|sdap_throughput_ul|is_rrc_idle_mode|rach_reason_temp_lte|rach_result|rach_attempt_counter|mcc|mnc|tracking_area_code|dl_frequency|ul_frequency|l1_dl_tput|l1_ul_tput|ip_sdap_dl_tput|ip_sdap_ul_tput|ul_grant");
    final Map<String,Integer> latest=new LinkedHashMap<>();
    long events, scanned;
    int parts;
    private final ServingCellHistory history=new ServingCellHistory();
    interface Progress {void update(long bytes,long events,Map<String,Integer> latest,String changes);}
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
        parts++;scan(src,4);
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
                progress.update(scanned,events,new LinkedHashMap<>(latest),history.display());nextUpdate=System.nanoTime()+500000000L;
            }
        }
        if(live)progress.update(scanned,events,new LinkedHashMap<>(latest),history.display());
    }
    private void emit(byte[] bytes,int size,long offset) throws IOException {
        Matcher m=PARAM.matcher(new String(bytes,0,size,StandardCharsets.US_ASCII));
        while(m.find()){
            String key=m.group(1);
            if(!WANTED.matcher(key).matches())continue;
            int value;
            try{value=Integer.parseInt(m.group(2));}catch(NumberFormatException ignore){continue;}
            if(live && (key.equals("serv_earfcn") || key.equals("physical_cell_id")) &&
                latest.containsKey(key) && latest.get(key)!=value) {
                // A cell change invalidates values last seen on the previous cell.
                Integer index=latest.get("servindex");
                if(key.equals("serv_earfcn")){
                    Integer pci=latest.get("physical_cell_id");
                    latest.clear();
                    if(pci!=null)latest.put("physical_cell_id",pci);
                }else latest.clear();
                if(index!=null)latest.put("servindex",index);
            }
            long receivedMs=live?System.currentTimeMillis():0;
            if(live)history.accept(key,value,receivedMs);
            latest.put(key,value);events++;
            output.write((live?"{\"timeMs\":"+receivedMs+",\"source\":\"mtk.live":"{\"source\":\"nsg.dmf") + "\",\"part\":"+parts+",\"byteOffset\":"+offset+",\"field\":\""+key+"\",\"value\":"+value+"}\n");
        }
    }
}
