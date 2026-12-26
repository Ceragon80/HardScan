package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/**
 * Report of a drive by cells: time, way and levels from the track, procedures of the signalling, failures. The procedures
 * are taken from the decoder with the cell of that moment and kept in a file of the app next to the track.
 */
final class DriveReport {
    static final int NONE=RadioState.NONE;
    /** A cell as the track, a procedure and the card of a failure name it. */
    private static final class Id {
        final String tech,channel,pci,cell;
        Id(String tech,String channel,String pci,String cell) { this.tech=tech;this.channel=channel;this.pci=pci;this.cell=cell; }
        String radio() { return tech+"|"+channel+"|"+pci; }
        boolean known() { return !cell.isEmpty()||!channel.isEmpty(); }
    }
    private static Id id(DriveLog.Point p) {
        return new Id(p.tech,p.channel==NONE?"":""+p.channel,p.pci==NONE?"":"2G".equals(p.tech)?Integer.toString(p.pci,8):""+p.pci,p.cell<0?"":p.cellName());
    }
    static final class Proc {
        long wallMs;int slot,result;double ms;String net,name,tech="",channel="",pci="",cell="",cause="";
        private Id id() { return new Id(tech,channel,pci,cell); }
    }

    // ---------- from the decoder ----------
    private static final int WAITING=5000;
    private static final ArrayDeque<Proc> fresh=new ArrayDeque<>();
    private final DriveLog.Point[] before=new DriveLog.Point[2];
    /** Once per snapshot. The cell is that of the snapshot before: a handover belongs to the cell that sent the phone away. */
    void collect(RadioState.Snap s,SignalFlow flow) {
        for(int slot=0;slot<2;slot++) {
            DriveLog.Point now=DriveLog.of(s.sims[slot],slot,0,0,0),p=before[slot]!=null?before[slot]:now;
            for(SignalFlow.Done d:flow.drain(slot)) {
                Proc x=new Proc();
                x.wallMs=System.currentTimeMillis();x.slot=slot;x.result=d.result;x.ms=d.ms;x.net=d.net;x.name=d.name;x.cause=d.cause==null?"":d.cause;
                if(p!=null) { Id i=id(p);x.tech=i.tech;x.channel=i.channel;x.pci=i.pci;x.cell=i.cell; }
                synchronized(fresh) { fresh.addLast(x);if(fresh.size()>WAITING)fresh.removeFirst(); }
            }
            before[slot]=now;
        }
    }
    /** What has come since the last call; for the only reader, the map. */
    static List<Proc> take() { synchronized(fresh) { List<Proc> l=new ArrayList<>(fresh);fresh.clear();return l; } }

    // ---------- file ----------
    private static String plain(String s) { return s.replaceAll("[\\t\\r\\n]"," "); }
    static String line(Proc p) {
        return p.wallMs+"\t"+(p.slot+1)+"\t"+p.net+"\t"+p.name+"\t"+p.result+"\t"+Math.round(p.ms)+"\t"+p.tech+"\t"+p.channel+"\t"+p.pci+"\t"+p.cell+"\t"+plain(p.cause)+"\t";
    }
    /** null for a line cut by the end of the process. */
    static Proc parse(String line) {
        String[] f=line.split("\t",-1);
        if(f.length!=12||!f[11].isEmpty())return null;
        try {
            Proc p=new Proc();
            p.wallMs=Long.parseLong(f[0]);p.slot=Integer.parseInt(f[1])-1;p.net=f[2];p.name=f[3];p.result=Integer.parseInt(f[4]);p.ms=Double.parseDouble(f[5]);
            p.tech=f[6];p.channel=f[7];p.pci=f[8];p.cell=f[9];p.cause=f[10];
            return p.slot<0||p.slot>1||p.result<0||p.result>2?null:p;
        } catch(NumberFormatException e) { return null; }
    }
    static List<Proc> load(File f) throws IOException {
        List<Proc> l=new ArrayList<>();
        if(!f.isFile())return l;
        try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))) {
            for(String s;(s=r.readLine())!=null&&l.size()<DriveLog.LIMIT;) { Proc p=parse(s);if(p!=null)l.add(p); }
        }
        return l;
    }
    static void append(File f,List<Proc> add) throws IOException {
        try(Writer w=new OutputStreamWriter(new FileOutputStream(f,true),StandardCharsets.UTF_8)) {
            StringBuilder b=new StringBuilder();
            for(Proc p:add)b.append('\n').append(line(p));
            w.write(b.toString());
        }
    }

    // ---------- the report ----------
    static final class Count {
        String net,name,cause="";int ok,fail,silent;double sum,longest;
        void add(Proc p) { if(p.result==SignalFlow.OK) { ok++;sum+=p.ms;longest=Math.max(longest,p.ms); } else if(p.result==SignalFlow.FAIL) { fail++;if(!p.cause.isEmpty())cause=p.cause; } else silent++; }
        int all() { return ok+fail+silent; }
    }
    static final class Cell {
        int slot;String tech="",channel="",pci="",cell="",band="",site="",sector="",area="";
        long first=Long.MAX_VALUE;double seconds,metres,lat=Double.NaN,lon=Double.NaN;
        double level,levelTime,worst=Double.NaN,weakTime,sinr,sinrTime,fiveTime,fiveLeg,fiveWorks,fiveIcon,dl,dlTime,dlMost=Double.NaN,ulMost=Double.NaN;
        final int[] faults=new int[FaultLog.KINDS.length];
        /** Seconds by the cause of no 5G. */
        final double[] why=new double[NrCheck.CAUSES];
        /** Of the cell itself and of the 5G cells beside it: {band, channel, code} to the power. */
        final Map<List<String>,DriveStats.Power> power=new LinkedHashMap<>();
        final Map<String,Count> procs=new LinkedHashMap<>();
        String name() { return !cell.isEmpty()?cell:channel.isEmpty()?"не определена":channel+"/"+(pci.isEmpty()?"?":pci); }
        int broken() { int n=0;for(int f:faults)n+=f;return n; }
        /** ok, refused, without an answer. */
        int[] sum() { int[] n=new int[3];for(Count c:procs.values()) { n[0]+=c.ok;n[1]+=c.fail;n[2]+=c.silent; }return n; }
        int[] handovers() { int[] n=new int[2];for(Count c:procs.values())if(c.name.startsWith("Handover")) { n[0]+=c.ok;n[1]+=c.fail; }return n; }
        double mean() { return levelTime==0?Double.NaN:level/levelTime; }
        double meanSinr() { return sinrTime==0?Double.NaN:sinr/sinrTime; }
        double meanDl() { return dlTime==0?Double.NaN:dl/dlTime; }
        double weak() { return levelTime==0?Double.NaN:100*weakTime/levelTime; }
    }
    /** The worst first: by failures, then by refusals, then by time. */
    final List<Cell> cells=new ArrayList<>();
    final List<FaultLog.Fault> faults=new ArrayList<>();
    /** Was there anything of 5G for the SIM. */
    private final boolean[] speaks=new boolean[2];
    private final List<Id> faultIds=new ArrayList<>();
    private final Map<String,Cell> index=new LinkedHashMap<>();
    /** Cells by channel and code; null when the drive met two of one pair. */
    private final Map<String,String> names=new HashMap<>();
    long from=Long.MAX_VALUE,to;

    /** Of the decoder: only collects. */
    DriveReport() {}
    DriveReport(List<DriveLog.Point> points,List<Proc> procs,Collection<FaultLog.Fault> broken,SiteBase base) {
        faults.addAll(broken);faults.sort((a,b)->Long.compare(a.wallMs,b.wallMs));
        for(FaultLog.Fault f:faults)faultIds.add(id(f));
        for(int s=0;s<2;s++) {
            for(DriveLog.Point p:points)if(p.slot==s)name(s,id(p));
            for(Proc p:procs)if(p.slot==s)name(s,p.id());
            for(int i=0;i<faults.size();i++)if(faults.get(i).slot==s)name(s,faultIds.get(i));
            DriveLog.Point last=null;
            for(DriveLog.Point p:points)if(p.slot==s) { if(last!=null)point(last,p);last=p; }
            if(last!=null)point(last,null);
        }
        for(Proc p:procs) { time(p.wallMs);cell(p.slot,p.id(),p.wallMs).procs.computeIfAbsent(p.net+" "+p.name,k->{ Count c=new Count();c.net=p.net;c.name=p.name;return c; }).add(p); }
        for(int i=0;i<faults.size();i++) { FaultLog.Fault f=faults.get(i);time(f.wallMs);cell(f.slot,faultIds.get(i),f.wallMs).faults[f.kind]++; }
        cells.addAll(index.values());
        for(Cell c:cells)site(c,base);
        cells.sort((a,b)->a.slot!=b.slot?a.slot-b.slot:a.broken()!=b.broken()?b.broken()-a.broken():a.sum()[1]!=b.sum()[1]?b.sum()[1]-a.sum()[1]:Double.compare(b.seconds,a.seconds));
    }
    private void time(long ms) { from=Math.min(from,ms);to=Math.max(to,ms); }
    private void name(int slot,Id i) {
        if(i.cell.isEmpty()||i.channel.isEmpty()||i.pci.isEmpty())return;
        String k=slot+i.radio();
        if(!names.containsKey(k))names.put(k,i.cell);
        else if(!i.cell.equals(names.get(k)))names.put(k,null);
    }
    private Cell cell(int slot,Id i,long ms) {
        // A record without the number of the cell goes to the only cell with this channel and code.
        String cell=i.cell;
        if(cell.isEmpty()&&names.get(slot+i.radio())!=null)cell=names.get(slot+i.radio());
        Cell c=index.computeIfAbsent(slot+"|"+(!i.known()?"":cell.isEmpty()?i.radio():i.tech+"|"+cell),k->new Cell());
        c.slot=slot;c.first=Math.min(c.first,ms);
        if(i.known()) {
            c.tech=i.tech;c.cell=cell;
            if(!i.channel.isEmpty()) { c.channel=i.channel;if(!i.pci.isEmpty())c.pci=i.pci; }
        }
        return c;
    }
    private void point(DriveLog.Point p,DriveLog.Point next) {
        time(p.timeMs);
        Cell c=cell(p.slot,id(p),p.timeMs);
        // Standing still gives a point every 10 s; a longer gap is not time on this cell.
        long gap=next==null?1000:next.timeMs-p.timeMs;
        double t=gap<0?0:gap>15000?1:gap/1000.;
        c.seconds+=t;
        if(next!=null&&gap>=0&&gap<=60000)c.metres+=MapGeo.metres(p.lat,p.lon,next.lat,next.lon);
        c.lat=p.lat;c.lon=p.lon;
        if(!p.band.isEmpty())c.band=p.band;
        if(p.area!=NONE)c.area=""+p.area;
        double l=p.v[DriveLog.LEVEL],q=p.v[DriveLog.SINR],d=p.v[DriveLog.DL],u=p.v[DriveLog.UL];
        if(!Double.isNaN(l)) { c.level+=l*t;c.levelTime+=t;if(l<FaultLog.weak(p.tech))c.weakTime+=t;c.worst=Double.isNaN(c.worst)?l:Math.min(c.worst,l); }
        if(!Double.isNaN(q)) { c.sinr+=q*t;c.sinrTime+=t; }
        if(p.five>=0) { c.fiveTime+=t;if(p.five>=NrCheck.IDLE)c.fiveLeg+=t;if(p.five>=NrCheck.PART)c.fiveWorks+=t;if(p.five==NrCheck.ICON)c.fiveIcon+=t; }
        speaks[p.slot]|=DriveLog.speaks(p);
        if(p.cut>=0)c.power.computeIfAbsent(Collections.emptyList(),k->new DriveStats.Power(p.tech)).add(p.cut,p.lack,l,t);
        if(p.cut>=0&&p.loop!=NONE)c.power.get(Collections.emptyList()).loop.add(p.loop,t);
        DriveLog.Leg up=DriveLog.five(p);
        if(up!=null&&up.cut>=0)c.power.computeIfAbsent(Arrays.asList(up.band,up.channel==NONE?"":""+up.channel,up.pci==NONE?"":""+up.pci),k->new DriveStats.Power("NR")).add(up.cut,up.lack,up.level,t);
        if(p.why>=0&&p.why<NrCheck.CAUSES&&DriveLog.nsa(p)<DriveLog.JOINED)c.why[p.why]+=t;
        if(!Double.isNaN(d)) { c.dl+=d*t;c.dlTime+=t;c.dlMost=Double.isNaN(c.dlMost)?d:Math.max(c.dlMost,d); }
        if(!Double.isNaN(u))c.ulMost=Double.isNaN(c.ulMost)?u:Math.max(c.ulMost,u);
    }
    private static Id id(FaultLog.Fault f) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?m)^Сота до сбоя: (\\S+)(?: · (\\S+) / (\\S+))?(?: · (\\S+))?$").matcher(f.text);
        if(!m.find())return new Id("","","","");
        return new Id(m.group(1),m.group(2)==null?"":m.group(2),m.group(3)==null||m.group(3).equals("—")?"":m.group(3),m.group(4)==null?"":m.group(4));
    }
    private static int number(String s,int radix) { try { return Integer.parseInt(s,radix); } catch(NumberFormatException e) { return NONE; } }
    private static void site(Cell c,SiteBase base) {
        if(base==null||base.size()==0||c.tech.isEmpty())return;
        long id=-1;
        try { String[] n=c.cell.split("-");if(!c.cell.isEmpty())id=n.length==2?Long.parseLong(n[0])*256+Long.parseLong(n[1]):Long.parseLong(c.cell); } catch(NumberFormatException e) { /* By the channel then. */ }
        SiteBase.Match m=base.find(c.tech,id,number(c.area,10),number(c.channel,10),number(c.pci,"2G".equals(c.tech)?8:10),c.lat,c.lon);
        if(m==null)return;
        c.site=(m.by!=null&&m.by.contains("ближайшая")?"≈ ":"")+m.sector.site;
        if(!m.siteOnly)c.sector=m.sector.name;
    }

    // ---------- on the screen ----------
    private static String dash(Object v) { String s=text(v);return s.isEmpty()?"—":s; }
    private static String num(double v,int digits) { return Double.isNaN(v)?"—":String.format(Locale.ROOT,"%."+digits+"f",v); }
    private static String span(double s) { long t=Math.round(s);return t<3600?String.format(Locale.ROOT,"%d:%02d",t/60,t%60):String.format(Locale.ROOT,"%d:%02d:%02d",t/3600,t/60%60,t%60); }
    private static String cut(String s,int n) { return s.length()>n?s.substring(0,n-1)+"…":s; }
    private static String date(long ms,String form) { return new java.text.SimpleDateFormat(form,Locale.ROOT).format(new Date(ms)); }
    /** « 80 %» of the most frequent cause in a row of whyRows. */
    static String share(Object[] row) { double m=0;for(int i=7;i<11;i++)m=Math.max(m,(Double)row[i]);return " "+Math.round(m)+" %"; }
    private static String share(int[] n) { int all=n[0]+n[1]+n[2];return all==0?"—":Math.round(100.*n[0]/all)+" %"; }
    /** Conclusions of DriveStats, for the screen and the first sheet. */
    List<String> notes=Collections.emptyList();
    /** DriveStats.bandRows. */
    List<Object[]> bands=Collections.emptyList();
    /** DriveStats.addedRows. */
    List<Object[]> added=Collections.emptyList();
    boolean empty() { return cells.isEmpty(); }
    private List<String[]> summary() {
        List<String[]> l=new ArrayList<>();
        l.add(new String[]{"Заезд",date(from,"dd.MM.yyyy HH:mm")+" — "+date(to,"dd.MM.yyyy HH:mm")});
        for(int s=0;s<2;s++) {
            int n=0,f=0;double way=0,time=0;int[] p=new int[3],kinds=new int[FaultLog.KINDS.length];
            for(Cell c:cells)if(c.slot==s) {
                if(!c.tech.isEmpty())n++;
                f+=c.broken();way+=c.metres;time+=c.seconds;int[] a=c.sum();for(int i=0;i<3;i++)p[i]+=a[i];
                for(int i=0;i<kinds.length;i++)kinds[i]+=c.faults[i];
            }
            if(n==0&&f+p[0]+p[1]+p[2]==0)continue;
            StringBuilder b=new StringBuilder();
            for(int i=0;i<kinds.length;i++)if(kinds[i]>0)b.append(b.length()==0?" (":", ").append(FaultLog.KINDS[i].toLowerCase(Locale.ROOT)).append(' ').append(kinds[i]);
            l.add(new String[]{"SIM "+(s+1),"сот "+n+" · "+MapGeo.length(way)+" · "+span(time)+" · сбоев "+f+(b.length()==0?"":b+")")
                +" · процедур "+(p[0]+p[1]+p[2])+", успешных "+share(p)+(p[1]>0?", отказов "+p[1]:"")+(p[2]>0?", без ответа "+p[2]:"")});
        }
        return l;
    }
    String text() {
        if(empty())return "Данных ещё нет";
        StringBuilder t=new StringBuilder();
        for(String[] r:summary())t.append(r[0]).append(": ").append(r[1]).append('\n');
        if(!notes.isEmpty()) { t.append("\nГлавное\n");for(String n:notes)t.append("• ").append(n).append('\n'); }
        if(bands.size()>1) {
            t.append("\nДиапазоны\n").append(String.format(Locale.ROOT,"%-4s %-9s %6s %7s %6s %11s  %s%n","SIM","Диап.","Время%","Уров.","SINR","DL ср/макс","Чаще мешает"));
            for(Object[] b:bands.subList(1,bands.size()))t.append(String.format(Locale.ROOT,"%-4s %-9s %6s %7s %6s %11s  %s%n",b[0],DriveStats.band(b),b[4],dash(b[6]),dash(b[8]),dash(b[9])+"/"+dash(b[10]),b[13]).replaceAll("[ ]+\n","\n"));
        }
        if(added.size()>1) {
            t.append("\nВторая несущая и 5G · соты\n").append(String.format(Locale.ROOT,"%-4s %-7s %-11s %6s %7s %6s %6s %11s  %s%n","SIM","Диап.","Канал/PCI","Время%","Уров.","Мин.","SINR","DL ср/макс","При соте"));
            for(Object[] b:added.subList(1,added.size()))t.append(String.format(Locale.ROOT,"%-4s %-7s %-11s %6s %7s %6s %6s %11s  %s%n",b[0],b[1]+" "+b[3],dash(b[4])+"/"+dash(b[5]),b[7],dash(b[9]),dash(b[10]),dash(b[11]),dash(b[12])+"/"+dash(b[13]),b[16]).replaceAll("[ ]+\n","\n"));
        }
        List<Object[]> why=whyRows();
        if(why.size()>1) {
            t.append("\nПочему нет 5G · соты\n").append(String.format(Locale.ROOT,"%-4s %-13s %7s  %s%n","SIM","Сота LTE","Время","Чаще всего"));
            for(Object[] b:why.subList(1,why.size()))t.append(String.format(Locale.ROOT,"%-4s %-13s %7s  %s%n",b[0],cut(b[1]+"",13),span((Long)b[6]),b[11]+share(b)));
        }
        List<Object[]> weak=shortRows();
        if(!weak.isEmpty()) {
            t.append("\nНехватка мощности телефона · соты\n").append(String.format(Locale.ROOT,"%-4s %-7s %-13s %7s %8s %6s %7s%n","SIM","Сеть","Сота","Передача","Предел%","Нет дБ","Приём"));
            for(Object[] b:weak)t.append(String.format(Locale.ROOT,"%-4s %-7s %-13s %8s %7s %6s %7s%n",b[0],b[1],cut(b[2]+"",13),span((Long)b[7]),Math.round((Double)b[8]),b[10],dash(b[11])));
        }
        for(int s=0;s<2;s++) {
            boolean head=false;
            for(Cell c:cells)if(c.slot==s) {
                if(!head) {
                    head=true;
                    t.append("\nSIM ").append(s+1).append(" · сначала соты со сбоями\n")
                        .append(String.format(Locale.ROOT,"%-13s %-5s %-6s %-9s %7s %6s %5s %5s %6s %5s %5s %6s  %s%n","Сота","Сеть","Диап.","Канал/PCI","Время","Уров.","Мин.","SINR","DL","Сбои","Хэнд.","Проц.","Площадка"));
                }
                int[] h=c.handovers();
                t.append(String.format(Locale.ROOT,"%-13s %-5s %-6s %-9s %7s %6s %5s %5s %6s %5s %5s %6s  %s%n",cut(c.name(),13),c.tech,c.band,c.channel.isEmpty()?"—":c.channel+"/"+c.pci,span(c.seconds),
                    num(c.mean(),0),num(c.worst,0),num(c.meanSinr(),0),num(c.meanDl(),1),c.broken()==0?"·":""+c.broken(),h[0]+h[1]==0?"·":h[0]+"/"+(h[0]+h[1]),share(c.sum()),
                    cut(c.site+(c.sector.isEmpty()||c.sector.equals(c.site)?"":" · "+c.sector),40)).replaceAll("[ ]+\n","\n"));
            }
        }
        if(!faults.isEmpty()) {
            t.append("\nСбои\n");
            for(int i=0;i<faults.size();i++) { FaultLog.Fault f=faults.get(i);t.append(date(f.wallMs,"HH:mm:ss")).append("  SIM ").append(f.slot+1).append("  ").append(f.title).append("  [").append(cell(f.slot,faultIds.get(i),f.wallMs).name()).append("]\n"); }
        }
        return t.append("\nПроц. — доля успешных процедур; Хэнд. — успешные хэндоверы из всех.\nВремя и уровни — по точкам трека с GPS.\n").toString();
    }

    // ---------- table ----------
    private static double round(double v,int digits) { double k=Math.pow(10,digits);return Double.isNaN(v)?v:Math.round(v*k)/k; }
    private static Object value(String s) { return s.matches("\\d{1,9}")?(Object)Integer.valueOf(s):s; }
    private static Object percent(int ok,int all) { return all==0?"":(Object)round(100.*ok/all,1); }
    private List<Object[]> cellRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"SIM","Стандарт","Сота","Площадка","Сектор","Диапазон","Канал","PCI / PSC / BSIC","TAC / LAC","Первый раз","Время, с","Путь, м","Уровень средний, дБм","Уровень мин., дБм","Слабый уровень, % времени",
            "SINR / C/I средний, дБ","DL средняя, Мбит/с","DL макс., Мбит/с","UL макс., Мбит/с","Сбоев всего","Обрывы","Сбои хэндовера","Отказы сети","Вызов / IMS","Хэндоверы успешные","Хэндоверы неудачные",
            "Процедур","Успешных","Отказов","Без ответа","Успешных, %","Сота 5G, % времени","5G несёт данные, % времени","Только значок 5G, % времени"});
        for(Cell c:cells) {
            int[] n=c.sum(),h=c.handovers();int all=n[0]+n[1]+n[2];
            l.add(new Object[]{c.slot+1,c.tech,c.name(),c.site,c.sector,c.band,value(c.channel),"2G".equals(c.tech)?c.pci:value(c.pci),value(c.area),date(c.first,"dd.MM.yyyy HH:mm:ss"),Math.round(c.seconds),Math.round(c.metres),
                round(c.mean(),1),round(c.worst,1),round(c.weak(),1),round(c.meanSinr(),1),round(c.meanDl(),2),round(c.dlMost,2),round(c.ulMost,2),c.broken(),c.faults[0],c.faults[1],c.faults[2],c.faults[3],h[0],h[1],
                all,n[0],n[1],n[2],percent(n[0],all),five(c.fiveLeg,c),five(c.fiveWorks,c),five(c.fiveIcon,c)});
        }
        return l;
    }
    private static Object five(double t,Cell c) { return c.fiveTime==0?"":(Object)round(100*t/c.fiveTime,1); }
    /** Why there was no 5G, cell by cell, the longest first; only the heading when 5G was never near. */
    List<Object[]> whyRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"SIM","Сота LTE","Площадка","Диапазон","Канал","PCI","Без 5G при соединении, с",NrCheck.CAUSE_SHORT[0]+", %",NrCheck.CAUSE_SHORT[1]+", %",NrCheck.CAUSE_SHORT[2]+", %",NrCheck.CAUSE_SHORT[3]+", %","Чаще всего","С сотой 5G, % времени"});
        List<Cell> q=new ArrayList<>();for(Cell c:cells)if(speaks[c.slot]&&NrCheck.connected(c.why)>=1)q.add(c);
        q.sort((a,b)->a.slot!=b.slot?a.slot-b.slot:Double.compare(NrCheck.connected(b.why),NrCheck.connected(a.why)));
        for(Cell c:q) {
            double all=NrCheck.connected(c.why);
            l.add(new Object[]{c.slot+1,c.name(),c.site,c.band,value(c.channel),value(c.pci),Math.round(all),round(100*c.why[0]/all,1),round(100*c.why[1]/all,1),round(100*c.why[2]/all,1),round(100*c.why[3]/all,1),NrCheck.CAUSE[NrCheck.most(c.why)],five(c.fiveLeg,c)});
        }
        return l;
    }
    /** A row for each cell the phone sent to for five seconds or more, the longest at the limit of the power first. */
    List<Object[]> powerRows() {
        List<Object[]> l=new ArrayList<>();
        for(Cell c:cells)for(Map.Entry<List<String>,DriveStats.Power> e:c.power.entrySet()) {
            DriveStats.Power w=e.getValue();List<String> k=e.getKey();boolean own=k.isEmpty();
            if(w.time<5)continue;
            l.add(new Object[]{c.slot+1,DriveStats.net(w.tech)+(own?"":" NSA"),c.name(),c.site,own?c.band:k.get(0),value(own?c.channel:k.get(1)),value(own?c.pci:k.get(2)),Math.round(w.time),round(w.part(),1),round(w.blocks/w.time,1),
                w.lack.empty()?"":(Object)Math.round(w.lack.part(.5)),w.level.empty()?"":(Object)Math.round(w.level.mean()),w.loop.empty()?"":(Object)Math.round(w.loop.part(.5))});
        }
        l.sort((a,b)->!a[0].equals(b[0])?(Integer)a[0]-(Integer)b[0]:Double.compare((Double)b[8]*(Long)b[7],(Double)a[8]*(Long)a[7]));
        l.add(0,new Object[]{"SIM","Стандарт","Сота","Площадка","Диапазон","Канал","PCI","Время с передачей, с","На пределе мощности, % времени","Блоков без нужной мощности, %","Обычно не хватало, дБ","Уровень приёма при нехватке, дБм","Поправка мощности от базовой, дБ"});
        return l;
    }
    /** Without the cells where the phone was never at the limit. */
    List<Object[]> shortRows() { List<Object[]> l=powerRows();l.remove(0);l.removeIf(r->(Double)r[8]==0);return l; }
    private List<Object[]> procRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"SIM","Стандарт","Сота","Площадка","Уровень","Процедура","Всего","Успешных","Отказов","Без ответа","Успешных, %","Среднее время, мс","Макс. время, мс","Последняя причина"});
        for(Cell c:cells)for(Count x:c.procs.values())
            l.add(new Object[]{c.slot+1,c.tech,c.name(),c.site,x.net,x.name,x.all(),x.ok,x.fail,x.silent,percent(x.ok,x.all()),x.ok==0?"":(Object)Math.round(x.sum/x.ok),x.ok==0?"":(Object)Math.round(x.longest),x.cause});
        return l;
    }
    private List<Object[]> faultRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"Время","SIM","Вид","Сбой","Стандарт","Сота","Площадка","Оценка","Восстановление","Широта","Долгота"});
        for(int i=0;i<faults.size();i++) {
            FaultLog.Fault f=faults.get(i);Cell c=cell(f.slot,faultIds.get(i),f.wallMs);
            l.add(new Object[]{date(f.wallMs,"dd.MM.yyyy HH:mm:ss"),f.slot+1,FaultLog.KINDS[f.kind],f.title,c.tech,c.name(),c.site,part(f.text,"Оценка: "),part(f.text,"Восстановление: "),round(f.lat,6),round(f.lon,6)});
        }
        return l;
    }
    Cell cellOf(int fault) { FaultLog.Fault f=faults.get(fault);return cell(f.slot,faultIds.get(fault),f.wallMs); }
    static String part(String text,String name) { for(String s:text.split("\n"))if(s.startsWith(name))return s.substring(name.length());return ""; }

    void xlsx(OutputStream out) throws IOException {
        List<Object[]> top=new ArrayList<>();
        top.add(new Object[]{"Отчёт по заезду","Радиолаб"});for(String[] r:summary())top.add(r);
        for(String n:notes)top.add(new Object[]{"Вывод",n});
        top.add(new Object[]{"Уровни","По точкам трека с GPS. Слабый: RSRP ниже −115, RSCP ниже −105, RxLev ниже −100 дБм"});
        top.add(new Object[]{"Процедуры","Сота — та, что была за секунду до конца процедуры. RRC Reconfiguration не входит. «Без ответа» — ответа нет в потоке модема"});
        top.add(new Object[]{"Оценка сбоя","Предположение программы по порогам, не диагноз модема"});
        List<String> named=new ArrayList<>(Arrays.asList("Итог","Соты","Процедуры","Сбои"));
        List<List<Object[]>> sheets=new ArrayList<>(Arrays.asList(top,cellRows(),procRows(),faultRows()));
        if(bands.size()>1) { sheets.add(bands);named.add("Диапазоны"); }
        if(added.size()>1) { sheets.add(added);named.add("Вторая несущая и 5G"); }
        List<Object[]> why=whyRows();if(why.size()>1) { sheets.add(why);named.add("Почему нет 5G"); }
        List<Object[]> power=powerRows();if(power.size()>1) { sheets.add(power);named.add("Мощность телефона"); }
        String[] names=named.toArray(new String[0]);
        String x="<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n",main="http://schemas.openxmlformats.org/spreadsheetml/2006/main",rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships",
            pack="http://schemas.openxmlformats.org/package/2006/",type="application/vnd.openxmlformats-officedocument.spreadsheetml.";
        StringBuilder types=new StringBuilder(),list=new StringBuilder(),rels=new StringBuilder();
        for(int i=1;i<=names.length;i++) {
            types.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"").append(type).append("worksheet+xml\"/>");
            list.append("<sheet name=\"").append(names[i-1]).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
            rels.append("<Relationship Id=\"rId").append(i).append("\" Type=\"").append(rel).append("/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        }
        try(ZipOutputStream z=new ZipOutputStream(out)) {
            entry(z,"[Content_Types].xml",x+"<Types xmlns=\""+pack+"content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\""+type+"sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\""+type+"styles+xml\"/>"+types+"</Types>");
            entry(z,"_rels/.rels",x+"<Relationships xmlns=\""+pack+"relationships\"><Relationship Id=\"rId1\" Type=\""+rel+"/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            entry(z,"xl/workbook.xml",x+"<workbook xmlns=\""+main+"\" xmlns:r=\""+rel+"\"><sheets>"+list+"</sheets></workbook>");
            entry(z,"xl/_rels/workbook.xml.rels",x+"<Relationships xmlns=\""+pack+"relationships\">"+rels+"<Relationship Id=\"rId99\" Type=\""+rel+"/styles\" Target=\"styles.xml\"/></Relationships>");
            // 0 plain, 1 heading, 2 a row with failures.
            entry(z,"xl/styles.xml",x+"<styleSheet xmlns=\""+main+"\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                +"<fills count=\"4\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFD9E2EC\"/></patternFill></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFBE0E0\"/></patternFill></fill></fills>"
                +"<borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"3\"><xf/><xf fontId=\"1\" fillId=\"2\" applyFont=\"1\" applyFill=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf><xf fillId=\"3\" applyFill=\"1\"/></cellXfs></styleSheet>");
            for(int i=0;i<names.length;i++)entry(z,"xl/worksheets/sheet"+(i+1)+".xml",x+sheet(sheets.get(i),main,i));
        }
    }
    private static void entry(ZipOutputStream z,String name,String text) throws IOException { z.putNextEntry(new ZipEntry(name));z.write(text.getBytes(StandardCharsets.UTF_8));z.closeEntry(); }
    private static String column(int i) { return i<26?""+(char)('A'+i):""+(char)('A'+i/26-1)+(char)('A'+i%26); }
    private static String sheet(List<Object[]> rows,String main,int number) {
        StringBuilder b=new StringBuilder("<worksheet xmlns=\"").append(main).append("\">");
        int n=rows.get(0).length;
        if(number>0)b.append("<sheetViews><sheetView workbookViewId=\"0\"><pane xSplit=\"").append(number==3?1:3).append("\" ySplit=\"1\" topLeftCell=\"").append(number==3?"B2":"D2").append("\" activePane=\"bottomRight\" state=\"frozen\"/></sheetView></sheetViews>");
        b.append("<cols>");
        for(int i=0;i<n;i++) {
            int wide=8;
            for(int r=number==0?0:1;r<rows.size();r++)if(i<rows.get(r).length)wide=Math.max(wide,text(rows.get(r)[i]).length()+2);
            if(number>0)wide=Math.max(wide,Math.min(14,text(rows.get(0)[i]).length()+3));
            b.append("<col min=\"").append(i+1).append("\" max=\"").append(i+1).append("\" width=\"").append(Math.min(60,wide)).append("\" customWidth=\"1\"/>");
        }
        b.append("</cols><sheetData>");
        for(int r=0;r<rows.size();r++) {
            Object[] row=rows.get(r);
            int style=number==0?0:r==0?1:number==1&&(Integer)row[19]>0?2:0;
            b.append("<row r=\"").append(r+1).append('"').append(number>0&&r==0?" ht=\"48\" customHeight=\"1\"":"").append('>');
            for(int i=0;i<row.length;i++) {
                String t=text(row[i]);
                if(t.isEmpty()&&style==0)continue;
                b.append("<c r=\"").append(column(i)).append(r+1).append("\" s=\"").append(number==0&&(i==0||r==0)?1:style).append('"');
                if(t.isEmpty())b.append("/>");
                else if(row[i] instanceof Number)b.append("><v>").append(t).append("</v></c>");
                else b.append(" t=\"inlineStr\"><is><t>").append(DriveLog.xml(t)).append("</t></is></c>");
            }
            b.append("</row>");
        }
        b.append("</sheetData>");
        if(number>0)b.append("<autoFilter ref=\"A1:").append(column(n-1)).append(rows.size()).append("\"/>");
        return b.append("</worksheet>").toString();
    }
    private static String text(Object v) { return v==null||v instanceof Double&&Double.isNaN((Double)v)?"":v.toString(); }
}
