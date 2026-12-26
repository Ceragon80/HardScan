package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Results of the speed test: a table on the phone, lines for the screen and for the journal. */
final class SpeedLog {
    static final String HEAD="Время;Сеть;SIM;Сота;RSRP, дБм;SINR, дБ;Приём, Мбит/с;Приём, пик;Передача, Мбит/с;Передача, пик;Пинг, мс;Джиттер, мс;"
        +"Пинг при приёме, мс;Пинг при передаче, мс;Приём по модему, Мбит/с;LTE, бит/с/Гц;Трафик, МБ;Сервер приёма;Сервер передачи;Широта;Долгота;Примечание;Простой, с";
    static final int KEEP=500;
    private SpeedLog() {}

    static String number(double v,int digits) { return Double.isNaN(v)?"":String.format(Locale.ROOT,"%."+digits+"f",v).replace('.',','); }
    /** Three digits are enough to compare: 7,42 — 87,4 — 312. */
    static String rate(double v) { return Double.isNaN(v)?"—":number(v,v<10?2:v<100?1:0); }
    static String traffic(long bytes) { return bytes<10000000?number(bytes/1e6,1)+" МБ":bytes<1000000000?bytes/1000000+" МБ":number(bytes/1e9,2)+" ГБ"; }

    static String row(SpeedTest.Result r) {
        String[] v={new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss",Locale.ROOT).format(new Date(r.timeMs)),r.net,r.sim<0?"":""+(r.sim+1),r.cell,number(r.rsrp,0),number(r.sinr,0),
            number(r.down,2),number(r.downPeak,2),number(r.up,2),number(r.upPeak,2),number(r.ping,0),number(r.jitter,0),number(r.downPing,0),number(r.upPing,0),
            number(r.modem,2),number(r.efficiency,2),number(r.bytes/1e6,1),r.downServer,r.upServer,number(r.lat,6),number(r.lon,6),r.stopped?"остановлен":r.error!=null?r.error:r.note,r.idleMs>0?number(r.idleMs/1e3,0):""};
        StringBuilder b=new StringBuilder();
        for(int i=0;i<v.length;i++)b.append(i>0?";":"").append(v[i]==null?"":v[i].replaceAll("[;\\r\\n\"]"," "));
        return b.toString();
    }
    /** Without a cell or a place: these are in the journal by themselves. */
    static String json(SpeedTest.Result r,long elapsedMs) {
        StringBuilder b=new StringBuilder("{\"source\":\"android.speedtest\",\"event\":\"result\",\"timeMs\":").append(System.currentTimeMillis()).append(",\"elapsedMs\":").append(elapsedMs);
        Object[] v={"dlMbps",r.down,"dlPeak",r.downPeak,"ulMbps",r.up,"ulPeak",r.upPeak,"pingMs",r.ping,"jitterMs",r.jitter,"pingDlMs",r.downPing,"pingUlMs",r.upPing,"modemDlMbps",r.modem};
        for(int i=0;i<v.length;i+=2)if(!Double.isNaN((Double)v[i+1]))b.append(",\"").append(v[i]).append("\":").append(String.format(Locale.ROOT,"%.2f",(Double)v[i+1]));
        return b.append(",\"bytes\":").append(r.bytes).append(",\"idleMs\":").append(r.idleMs).append(",\"gaps\":").append(r.gaps).append(",\"stopped\":").append(r.stopped).append(",\"failed\":").append(r.error!=null).append('}').toString();
    }
    /** "▼ 87,4  ▲ 23,1 Мбит/с · пинг 34 мс · 96 МБ". */
    static String line(SpeedTest.Result r) {
        if(!r.any())return "Скорость не измерена: "+(r.error==null?"нет ответа":r.error);
        return (Double.isNaN(r.down)?"":"▼ "+rate(r.down)+"  ")+(Double.isNaN(r.up)?"":"▲ "+rate(r.up)+" ")+"Мбит/с"
            +(Double.isNaN(r.ping)?"":" · пинг "+Math.round(r.ping)+" мс")+" · "+traffic(r.bytes)+(r.idleMs>=1000?" · простой "+r.idleMs/1000+" с":"")+(r.stopped?" · остановлен":r.error!=null?" · "+r.error:r.note!=null?" · "+r.note:"");
    }

    static synchronized List<String> read(File f) {
        try {
            if(!f.isFile())return new ArrayList<>();
            List<String> l=new ArrayList<>(Files.readAllLines(f.toPath(),StandardCharsets.UTF_8));
            if(!l.isEmpty())l.remove(0);
            return l;
        } catch(IOException e) { return new ArrayList<>(); }
    }
    static synchronized void add(File f,SpeedTest.Result r) throws IOException {
        List<String> l=read(f);l.add(row(r));
        if(l.size()>KEEP)l=l.subList(l.size()-KEEP,l.size());
        File part=new File(f.getPath()+".part");
        // The mark tells Excel that the text is UTF-8.
        Files.write(part.toPath(),("\ufeff"+HEAD+"\n"+String.join("\n",l)+"\n").getBytes(StandardCharsets.UTF_8));
        Files.move(part.toPath(),f.toPath(),StandardCopyOption.REPLACE_EXISTING);
    }
    /** A row of the table for the list on the screen. */
    static String shown(String row) {
        String[] v=row.split(";",-1);
        if(v.length<22)return row;
        boolean any=!v[6].isEmpty()||!v[8].isEmpty();
        return v[0].substring(0,Math.min(16,v[0].length()))+(v[1].isEmpty()?"":" · "+v[1])+(v[3].isEmpty()?"":" · "+v[3])+"\n"
            +(any?"▼ "+short1(v[6])+"  ▲ "+short1(v[8])+" Мбит/с"+(v[10].isEmpty()?"":" · пинг "+v[10]+" мс"):v[21])
            +(v[4].isEmpty()?"":"\nRSRP "+v[4]+(v[5].isEmpty()?"":" · SINR "+v[5])+(v[15].isEmpty()?"":" · "+v[15]+" бит/с/Гц"));
    }
    private static String short1(String s) { try { return s.isEmpty()?"—":rate(Double.parseDouble(s.replace(',','.'))); } catch(NumberFormatException e) { return "—"; } }
}
