package dev.hardscan.radio;

import java.util.*;

/**
 * What a drive tells about the two SIMs: levels, troubled stretches, who is better where, sectors that serve where they should
 * not. Times are weighted as in DriveReport. The conclusions are rules with fixed thresholds, not a diagnosis.
 */
final class DriveStats {
    static final int NONE=RadioState.NONE;
    /** Values with their time in seconds. */
    static final class Series {
        private final List<double[]> all=new ArrayList<>();
        double time,sum;private boolean sorted=true;
        void add(double v,double t) { if(Double.isNaN(v)||!(t>0))return;all.add(new double[]{v,t});time+=t;sum+=v*t;sorted=false; }
        boolean empty() { return all.isEmpty(); }
        double mean() { return time==0?Double.NaN:sum/time; }
        /** Value that the share q of the time is not above. */
        double part(double q) {
            if(all.isEmpty())return Double.NaN;
            if(!sorted) { all.sort((a,b)->Double.compare(a[0],b[0]));sorted=true; }
            double t=0;
            for(double[] x:all) { t+=x[1];if(t>=q*time)return x[0]; }
            return all.get(all.size()-1)[0];
        }
        double most() { return part(1); }
        /** Shares of the time, %, by the steps of the colours of the map: the best first. */
        double[] steps(String tech,int metric) {
            double[] s=new double[5];
            for(double[] x:all)s[DriveLog.step(tech,x[0],metric)]+=x[1];
            for(int i=0;i<5;i++)s[i]=time==0?0:100*s[i]/time;
            return s;
        }
    }
    static final int WEAK=0,NOISE=1,SILENT=2;
    static final String[] ZONES={"Слабое покрытие","Помехи при хорошем уровне","Нет данных от SIM"};
    static final int[] ZONE_COLORS={0xffe5173f,0xfff57c00,0xff455a64};
    static final class Zone {
        int kind,slot,number;String tech="";double seconds,metres,worst=Double.NaN;long from,to;
        final List<double[]> path=new ArrayList<>();
        final LinkedHashMap<String,Double> cells=new LinkedHashMap<>();
        double[] middle() { return path.get(path.size()/2); }
        String cell() { String b="";double t=-1;for(Map.Entry<String,Double> e:cells.entrySet())if(e.getValue()>t) { t=e.getValue();b=e.getKey(); }return b; }
    }
    /** A sector of the base that served from a wrong side or from far away. */
    static final class Odd { int slot;String sector,text;double seconds; }
    static final class Sim {
        int slot;String operator="";boolean any;double seconds,metres,weak,known,noisy,silent;
        final LinkedHashMap<String,Double> techs=new LinkedHashMap<>(),bands=new LinkedHashMap<>();
        /** By the network: RSRP, RSCP and RxLev are not one scale. */
        final Map<String,Series> level=new HashMap<>(),sinr=new HashMap<>(),quality=new HashMap<>();
        /** Only while something was carried: at least 0.1 Mbit/s. */
        final Series dl=new Series(),ul=new Series();
        /** Seconds by the answer of NrCheck. */
        final double[] five=new double[NrCheck.CODES];
        /** Seconds by the cause of no 5G; whether there was anything of 5G. */
        final double[] why=new double[NrCheck.CAUSES];boolean speaks;
        /** Of 4G and of 5G. */
        final Power[] power={new Power("LTE"),new Power("NR")};
        /** Seconds by the answer of LinkCheck; the measures of each band. */
        final double[] link=new double[LinkCheck.CODES];
        final LinkedHashMap<String,Band> byBand=new LinkedHashMap<>();
        /** Cells beside the main one: the further carriers of 4G and the 5G of NSA. */
        final LinkedHashMap<String,Added> added=new LinkedHashMap<>();
        /** Seconds with a further carrier of 4G and with a 5G cell. */
        double second,fiveLeg;
        final Set<String> cells=new HashSet<>();
        int changes,returns;
        final int[] faults=new int[FaultLog.KINDS.length];
        int ok,refused,mute,handovers,handoversLost;
        int broken() { int n=0;for(int f:faults)n+=f;return n; }
        String tech() { return top(techs); }
        Series of(Map<String,Series> m) { return m.getOrDefault(tech(),new Series()); }
        String name() { return "SIM "+(slot+1)+(operator.isEmpty()?"":" · "+operator); }
        double share(String tech) { return seconds==0?0:100*techs.getOrDefault(tech,0.)/seconds; }
        double weakShare() { return known==0?Double.NaN:100*weak/known; }
        /** Without a value on a way too short to speak of it. */
        double perTen() { return metres<1000?Double.NaN:broken()*10000/metres; }
    }
    /** One band of one network on the way. */
    static final class Band {
        final String tech,name;double seconds,weak,metres;final Series level=new Series(),sinr=new Series(),dl=new Series(),ul=new Series();
        final double[] link=new double[LinkCheck.CODES];
        /** "" for the main carrier. */
        String role="";
        Band(String tech,String name) { this.tech=tech;this.name=name; }
        void add(double t,double way,double level,double sinr,double dl,double ul,int link) {
            seconds+=t;metres+=way;if(!Double.isNaN(level)&&level<FaultLog.weak(tech))weak+=t;if(link>=0&&link<LinkCheck.CODES)this.link[link]+=t;
            this.level.add(level,t);this.sinr.add(sinr,t);if(dl>=.1)this.dl.add(dl,t);if(ul>=.1)this.ul.add(ul,t);
        }
        /** The answer that spoiled the most of the time; "" when it was under a twentieth. */
        String trouble() { double all=0;int k=-1;for(int i=0;i<link.length;i++) { all+=link[i];if(i>=LinkCheck.LEVEL&&link[i]>0&&(k<0||link[i]>link[k]))k=i; }return k<0||link[k]<.05*all?"":LinkCheck.SHORT[k]+f(" %.0f %%",100*link[k]/all); }
    }
    /** Had the phone enough power to be heard; only the time with a transmission counts. */
    static final class Power {
        final String tech;double time,limit,blocks;final double[] steps=new double[5];final Series lack=new Series(),level=new Series(),loop=new Series();
        Power(String tech) { this.tech=tech; }
        void add(int cut,int lack,double level,double t) {
            if(cut<0||!(t>0))return;
            time+=t;blocks+=cut*t;steps[DriveLog.step(cut,DriveLog.POWER)]+=t;
            if(cut>=DriveLog.AT_LIMIT) { limit+=t;this.lack.add(lack,t);this.level.add(level,t); }
        }
        /** Time at the limit, %. */
        double part() { return time==0?0:100*limit/time; }
        /** Where it lacks power the cell itself is heard well: the way up is the weak one. */
        boolean heard() { return !level.empty()&&level.mean()>=FaultLog.weak(tech)+10; }
        String text() { return f("%.0f %% времени передачи, обычно не хватало %.0f дБ",part(),lack.part(.5)); }
    }
    static final class Added {
        final Band m;final int channel,pci;final LinkedHashMap<String,Double> main=new LinkedHashMap<>();
        Added(DriveLog.Leg q) { m=new Band(q.tech,q.band);m.role=q.role();channel=q.channel;pci=q.pci; }
    }
    /** The head and a row for each cell beside the main one, the most of the time first. */
    List<Object[]> addedRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"SIM","Стандарт","Роль","Диапазон","Канал","PCI","Время, с","Доля времени SIM, %","Путь, м","Уровень средний, дБм","Уровень худший, дБм","SINR средний, дБ","DL средняя, Мбит/с","DL макс., Мбит/с","UL макс., Мбит/с","Слабый сигнал, %","Чаще при основной соте"});
        for(Sim s:sims) {
            List<Added> a=new ArrayList<>(s.added.values());a.sort((x,y)->Double.compare(y.m.seconds,x.m.seconds));
            for(Added q:a) { Band x=q.m;l.add(new Object[]{s.slot+1,net(x.tech),x.role,x.name,q.channel==NONE?"":(Object)q.channel,q.pci==NONE?"":(Object)q.pci,Math.round(x.seconds),tenth(100*x.seconds/Math.max(1,s.seconds)),Math.round(x.metres),
                tenth(x.level.mean()),tenth(x.level.empty()?Double.NaN:x.level.part(0)),tenth(x.sinr.mean()),tenth(x.dl.mean()),tenth(x.dl.empty()?Double.NaN:x.dl.most()),tenth(x.ul.empty()?Double.NaN:x.ul.most()),tenth(100*x.weak/Math.max(1,x.seconds)),top(q.main)}); }
        }
        return l;
    }
    /** The band with a word for a carrier beside the main one, for a narrow column. */
    static String band(Object[] row) { return row[1]+" "+row[2]+(row[14].equals("")?"":row[1].equals("5G")?" NSA":" 2-я"); }
    /** The head and a row for each band of both SIMs, the most of the time first; numbers as numbers. */
    List<Object[]> bandRows() {
        List<Object[]> l=new ArrayList<>();
        l.add(new Object[]{"SIM","Стандарт","Диапазон","Время, с","Доля времени, %","Путь, м","Уровень средний, дБм","Уровень худших 5 %, дБм","SINR / C/I / Ec/N0 средний, дБ","DL средняя, Мбит/с","DL макс., Мбит/с","UL макс., Мбит/с","Слабый сигнал, %","Чаще всего мешает","Роль"});
        for(Sim s:sims) {
            List<Band> b=new ArrayList<>(s.byBand.values());b.sort((x,y)->Double.compare(y.seconds,x.seconds));
            for(Band x:b)l.add(new Object[]{s.slot+1,net(x.tech),x.name,Math.round(x.seconds),tenth(100*x.seconds/Math.max(1,s.seconds)),Math.round(x.metres),tenth(x.level.mean()),tenth(x.level.part(.05)),tenth(x.sinr.mean()),
                tenth(x.dl.mean()),tenth(x.dl.empty()?Double.NaN:x.dl.most()),tenth(x.ul.empty()?Double.NaN:x.ul.most()),tenth(100*x.weak/Math.max(1,x.seconds)),x.trouble(),x.role});
        }
        return l;
    }
    /** The mean rates of what was added, when something was carried. */
    private static String added(Sim s) {
        StringBuilder b=new StringBuilder();
        for(Band x:s.byBand.values())if(!x.role.isEmpty()&&x.dl.time>=10)b.append(b.length()==0?"; средняя DL при передаче: ":", ").append(net(x.tech)).append(' ').append(x.name).append(f(" — %.1f Мбит/с",x.dl.mean()));
        return b.toString();
    }
    private static Double tenth(double v) { return Double.isNaN(v)?v:Math.round(v*10)/10.; }
    /** A place both SIMs were measured at: 0 the first is better, 1 the second, 2 alike. */
    static final class Pair { double lat,lon,seconds,diff=Double.NaN;int win;long timeMs; }

    final Sim[] sims={new Sim(),new Sim()};
    /** The longest first, numbered in this order. */
    final List<Zone> zones=new ArrayList<>();
    final List<Odd> odd=new ArrayList<>();
    final List<Pair> pairs;
    final double[] win=new double[3];double diff=Double.NaN;
    /** 0 good, 1 plain, 2 to look at, 3 bad. */
    static final class Note { final int weight;final String text;Note(int weight,String text) { this.weight=weight;this.text=text; } }
    final List<Note> notes=new ArrayList<>();
    long from=Long.MAX_VALUE,to;

    private static String top(Map<String,Double> m) { String b="";double t=-1;for(Map.Entry<String,Double> e:m.entrySet())if(e.getValue()>t) { t=e.getValue();b=e.getKey(); }return b; }
    /** Standing still gives a point every 10 s; a longer gap is not time on this cell. */
    static double seconds(DriveLog.Point p,DriveLog.Point next) { long gap=next==null?1000:next.timeMs-p.timeMs;return gap<0?0:gap>15000?1:gap/1000.; }
    private static double metres(DriveLog.Point p,DriveLog.Point next) {
        long gap=next==null?-1:next.timeMs-p.timeMs;
        return gap>=0&&gap<=60000?MapGeo.metres(p.lat,p.lon,next.lat,next.lon):0;
    }
    static boolean weak(DriveLog.Point p) { double l=p.v[DriveLog.LEVEL];return !Double.isNaN(l)&&l<FaultLog.weak(p.tech); }
    /** The level is enough by 10 dB and the signal is still drowned. */
    static boolean noisy(DriveLog.Point p) {
        double l=p.v[DriveLog.LEVEL],q=p.v[p.tech.equals("3G")?DriveLog.QUALITY:DriveLog.SINR];
        return !Double.isNaN(l)&&!Double.isNaN(q)&&l>=FaultLog.weak(p.tech)+10&&q<(p.tech.equals("2G")?9:p.tech.equals("3G")?-14:0);
    }

    DriveStats(List<DriveLog.Point> points,List<DriveReport.Proc> procs,Collection<FaultLog.Fault> faults,SiteBase base) {
        List<List<DriveLog.Point>> by=Arrays.asList(new ArrayList<>(),new ArrayList<>());
        for(DriveLog.Point p:points)by.get(p.slot).add(p);
        for(int s=0;s<2;s++) { sims[s].slot=s;sim(sims[s],by.get(s)); }
        for(FaultLog.Fault f:faults) { sims[f.slot].faults[f.kind]++;time(f.wallMs); }
        for(DriveReport.Proc p:procs) {
            Sim s=sims[p.slot];time(p.wallMs);
            boolean moved=p.name.startsWith("Handover");
            if(p.result==SignalFlow.OK) { s.ok++;if(moved)s.handovers++; } else if(p.result==SignalFlow.FAIL) { s.refused++;if(moved)s.handoversLost++; } else s.mute++;
        }
        for(int s=0;s<2;s++) { for(int k=WEAK;k<=NOISE;k++)zones(by.get(s),k);silent(by.get(s),by.get(1-s)); }
        zones.sort((a,b)->Double.compare(b.seconds,a.seconds));
        for(int i=0;i<zones.size();i++)zones.get(i).number=i+1;
        pairs=compare(points);
        double sum=0,time=0;
        for(Pair p:pairs) { win[p.win]+=p.seconds;if(!Double.isNaN(p.diff)) { sum+=p.diff*p.seconds;time+=p.seconds; } }
        double all=win[0]+win[1]+win[2];
        if(all>0)for(int i=0;i<3;i++)win[i]=100*win[i]/all;
        if(time>0)diff=sum/time;
        if(base!=null&&base.size()>0)for(int s=0;s<2;s++)sectors(s,by.get(s),base);
        conclude();
    }
    boolean empty() { return !sims[0].any&&!sims[1].any; }
    private void time(long ms) { from=Math.min(from,ms);to=Math.max(to,ms); }

    private void sim(Sim s,List<DriveLog.Point> l) {
        Map<String,Double> names=new LinkedHashMap<>();
        String cell="",before="";long left=0;
        for(int i=0;i<l.size();i++) {
            DriveLog.Point p=l.get(i),n=i+1<l.size()?l.get(i+1):null;
            double t=seconds(p,n);
            time(p.timeMs);s.any=true;s.seconds+=t;s.metres+=metres(p,n);
            s.techs.merge(p.tech,t,Double::sum);
            if(!p.band.isEmpty())s.bands.merge(p.tech+" "+p.band,t,Double::sum);
            if(!p.operator.isEmpty())names.merge(p.operator,t,Double::sum);
            if(!Double.isNaN(p.v[DriveLog.LEVEL])) { s.known+=t;if(weak(p))s.weak+=t; }
            if(noisy(p))s.noisy+=t;
            if(p.five>=0&&p.five<NrCheck.CODES)s.five[p.five]+=t;
            if(p.why>=0&&p.why<NrCheck.CAUSES&&DriveLog.nsa(p)<DriveLog.JOINED)s.why[p.why]+=t;
            s.speaks|=DriveLog.speaks(p);
            DriveLog.Leg up=DriveLog.five(p);
            s.power[p.tech.equals("LTE")?0:1].add(p.cut,p.lack,p.v[DriveLog.LEVEL],t);if(up!=null)s.power[1].add(up.cut,up.lack,up.level,t);
            if(p.link>=0&&p.link<LinkCheck.CODES)s.link[p.link]+=t;
            if(!p.band.isEmpty()) {
                Band b=s.byBand.computeIfAbsent(p.tech+p.band,k->new Band(p.tech,p.band));
                // The rate of the point is of all carriers.
                b.add(t,metres(p,n),p.v[DriveLog.LEVEL],p.v[p.tech.equals("3G")?DriveLog.QUALITY:DriveLog.SINR],DriveLog.own(p.v[DriveLog.DL],p.legs,false),DriveLog.own(p.v[DriveLog.UL],p.legs,true),p.link);
            }
            boolean second=false,five=false;
            for(DriveLog.Leg q:p.legs) {
                if(q.five())five=true;else second=true;
                Band b=s.byBand.computeIfAbsent(q.tech+q.band+"+",k->new Band(q.tech,q.band));b.role=q.role();
                b.add(t,metres(p,n),q.level,q.sinr,q.dl,q.ul,q.link);
                Added x=s.added.computeIfAbsent(q.tech+"/"+q.channel+"/"+q.pci,k->new Added(q));
                x.m.add(t,metres(p,n),q.level,q.sinr,q.dl,q.ul,q.link);
                x.main.merge(p.cellName(),t,Double::sum);
            }
            if(second)s.second+=t;if(five)s.fiveLeg+=t;
            s.level.computeIfAbsent(p.tech,k->new Series()).add(p.v[DriveLog.LEVEL],t);
            s.sinr.computeIfAbsent(p.tech,k->new Series()).add(p.v[DriveLog.SINR],t);
            s.quality.computeIfAbsent(p.tech,k->new Series()).add(p.v[DriveLog.QUALITY],t);
            if(p.v[DriveLog.DL]>=.1)s.dl.add(p.v[DriveLog.DL],t);
            if(p.v[DriveLog.UL]>=.1)s.ul.add(p.v[DriveLog.UL],t);
            // The number of the cell comes later than its channel: the pair of channel and code tells the cells apart.
            if(p.channel==NONE||p.pci==NONE)continue;
            String now=p.tech+"/"+p.channel+"/"+p.pci;
            s.cells.add(now);
            if(now.equals(cell))continue;
            if(!cell.isEmpty()&&i>0&&p.timeMs-l.get(i-1).timeMs<=15000) {
                s.changes++;
                if(now.equals(before)&&p.timeMs-left<=10000)s.returns++;
                before=cell;left=p.timeMs;
            } else before="";
            cell=now;
        }
        s.operator=top(names);
    }

    private void zones(List<DriveLog.Point> l,int kind) {
        Zone z=null;int last=-1;
        for(int i=0;i<l.size();i++) {
            DriveLog.Point p=l.get(i);
            boolean bad=kind==WEAK?weak(p):noisy(p);
            // Up to five seconds of a better signal do not end a stretch; a gap in the track or another network does.
            if(z!=null&&(p.timeMs-l.get(last).timeMs>(bad&&last==i-1?15000:5000)||!p.tech.equals(z.tech))) { keep(z);z=null; }
            if(!bad)continue;
            if(z==null) { z=new Zone();z.kind=kind;z.slot=p.slot;z.tech=p.tech;z.from=p.timeMs;last=i; }
            for(int k=last;k<=i;k++)if(k==i||k>last) {
                DriveLog.Point q=l.get(k),n=k+1<l.size()?l.get(k+1):null;
                double t=seconds(q,n);
                z.seconds+=t;z.path.add(new double[]{q.lat,q.lon});
                if(k>0&&z.path.size()>1)z.metres+=metres(l.get(k-1),q);
                z.cells.merge(q.cellName(),t,Double::sum);z.to=q.timeMs;
                double v=q.v[kind==WEAK?DriveLog.LEVEL:q.tech.equals("3G")?DriveLog.QUALITY:DriveLog.SINR];
                if(!Double.isNaN(v))z.worst=Double.isNaN(z.worst)?v:Math.min(z.worst,v);
            }
            last=i;
        }
        if(z!=null)keep(z);
    }
    private void keep(Zone z) { if(z.seconds>=10||z.metres>=100)zones.add(z); }
    /** The other SIM went on being measured on the move while this one gave nothing. */
    private void silent(List<DriveLog.Point> l,List<DriveLog.Point> other) {
        int k=0;
        for(int i=0;i+1<l.size();i++) {
            DriveLog.Point a=l.get(i),b=l.get(i+1);
            if(b.timeMs-a.timeMs<=15000)continue;
            while(k<other.size()&&other.get(k).timeMs<=a.timeMs)k++;
            Zone z=new Zone();z.kind=SILENT;z.slot=a.slot;z.from=a.timeMs;
            DriveLog.Point was=null;
            for(int j=k;j<other.size()&&other.get(j).timeMs<b.timeMs;j++) {
                DriveLog.Point q=other.get(j);z.to=q.timeMs;z.path.add(new double[]{q.lat,q.lon});
                if(was!=null) { z.seconds+=seconds(was,q);z.metres+=metres(was,q); }
                was=q;
            }
            if(z.path.isEmpty())continue;
            z.cells.put(a.cellName(),1.);sims[a.slot].silent+=z.seconds;keep(z);
        }
    }

    private static int rank(String tech) { return tech.equals("NR")?4:tech.equals("LTE")?3:tech.equals("3G")?2:1; }
    /** Newer network first; in one network 3 dB of level decide. A point of the other SIM up to 10 s old counts at the same place. */
    static List<Pair> compare(List<DriveLog.Point> points) {
        List<Pair> l=new ArrayList<>();
        DriveLog.Point[] last=new DriveLog.Point[2];
        for(DriveLog.Point p:points) {
            last[p.slot]=p;
            DriveLog.Point a=last[0],b=last[1];
            if(a==null||b==null)continue;
            long apart=Math.abs(a.timeMs-b.timeMs);
            if(apart>10000||apart>1500&&MapGeo.metres(a.lat,a.lon,b.lat,b.lon)>20)continue;
            double x=a.v[DriveLog.LEVEL]-b.v[DriveLog.LEVEL];
            boolean one=a.tech.equals(b.tech);
            if(one&&Double.isNaN(x))continue;
            Pair q=new Pair();q.lat=p.lat;q.lon=p.lon;q.timeMs=p.timeMs;
            if(one)q.diff=x;
            q.win=one?x>=3?0:x<=-3?1:2:rank(a.tech)>rank(b.tech)?0:1;
            Pair w=l.isEmpty()?null:l.get(l.size()-1);
            // Both SIMs come with one time: the second completes the pair of the first.
            if(w!=null&&w.timeMs==q.timeMs) { l.set(l.size()-1,q);continue; }
            l.add(q);
        }
        for(int i=0;i<l.size();i++) { long gap=i+1<l.size()?l.get(i+1).timeMs-l.get(i).timeMs:1000;l.get(i).seconds=gap<0?0:gap>15000?1:gap/1000.; }
        return l;
    }

    // ---------- sectors against the base ----------
    private static final class Served { SiteBase.Sector s;double time,back,far,sin,cos;double[] a,b;int points; }
    private void sectors(int slot,List<DriveLog.Point> l,SiteBase base) {
        Map<SiteBase.Sector,Served> all=new LinkedHashMap<>();
        for(int i=0;i<l.size();i++) {
            DriveLog.Point p=l.get(i);
            if(p.cell<0)continue;
            SiteBase.Match m=base.find(p.tech,p.cell,p.area,p.channel,p.pci,p.lat,p.lon);
            if(m==null||m.siteOnly||!m.by.contains("номеру")||m.metres<150)continue; // Under the mast the azimuth tells nothing.
            Served x=all.computeIfAbsent(m.sector,k->{ Served y=new Served();y.s=k;y.a=new double[]{90,180};y.b=new double[]{-90,-180};return y; });
            double t=seconds(p,i+1<l.size()?l.get(i+1):null);
            x.time+=t;x.points++;
            x.a[0]=Math.min(x.a[0],p.lat);x.a[1]=Math.min(x.a[1],p.lon);x.b[0]=Math.max(x.b[0],p.lat);x.b[1]=Math.max(x.b[1],p.lon);
            if(!Double.isNaN(m.sector.azimuth)) {
                double off=MapGeo.turn(m.sector.azimuth,MapGeo.bearing(m.sector.lat,m.sector.lon,p.lat,p.lon));
                if(Math.abs(off)>90)x.back+=t;
                x.sin+=t*Math.sin(Math.toRadians(off));x.cos+=t*Math.cos(Math.toRadians(off));
            }
            if(m.metres>1500&&nearer(base,p,m.metres/2))x.far+=t;
        }
        for(Served x:all.values()) {
            // A short stay or a stop at one place is not enough to blame a sector.
            if(x.time<20||x.points<15||MapGeo.metres(x.a[0],x.a[1],x.b[0],x.b[1])<150)continue;
            String text=null;
            if(x.back>=.7*x.time)text=String.format(Locale.ROOT,"обслуживал со спины: %.0f %% времени дальше 90° от азимута, в среднем %+.0f°. Проверить азимут в базе, порядок секторов (перекрёст) или отражения",100*x.back/x.time,Math.toDegrees(Math.atan2(x.sin,x.cos)));
            else if(x.far>=.7*x.time)text=String.format(Locale.ROOT,"обслуживал издалека: %.0f %% времени вдвое ближе была другая площадка этой же сети. Проверить наклон антенны и соседства",100*x.far/x.time);
            if(text==null)continue;
            Odd o=new Odd();o.slot=slot;o.sector=MapDraw.title(x.s);o.text=text;o.seconds=x.time;odd.add(o);
        }
        odd.sort((a,b)->Double.compare(b.seconds,a.seconds));
    }
    private static boolean nearer(SiteBase base,DriveLog.Point p,double metres) {
        double dy=metres/111195,dx=dy/Math.max(.05,Math.cos(Math.toRadians(p.lat)));
        for(SiteBase.Sector s:base.within(p.lat-dy,p.lat+dy,p.lon-dx,p.lon+dx))if(s.tech.equals(p.tech)&&!s.off&&MapGeo.metres(p.lat,p.lon,s.lat,s.lon)<=metres)return true;
        return false;
    }

    // ---------- conclusions ----------
    static String kind(int i) { String k=FaultLog.KINDS[i];return k.substring(0,1).toLowerCase(Locale.ROOT)+k.substring(1); }
    static String net(String tech) { return tech.equals("LTE")?"4G":tech.equals("NR")?"5G":tech; }
    static String levelName(String tech) { return tech.equals("2G")?"RxLev":tech.equals("3G")?"RSCP":tech.equals("NR")?"SS-RSRP":"RSRP"; }
    static String span(double s) { long t=Math.round(s);return t<60?t+" с":t<3600?t/60+" мин"+(t%60==0?"":" "+t%60+" с"):t/3600+" ч "+t/60%60+" мин"; }
    private static String f(String form,Object... a) { return String.format(Locale.ROOT,form,a); }
    private void note(int weight,String text) { notes.add(new Note(weight,text)); }
    private void conclude() {
        if(empty()) { note(1,"Точек трека нет: без GPS анализ заезда невозможен.");return; }
        double way=Math.max(sims[0].metres,sims[1].metres),time=Math.max(sims[0].seconds,sims[1].seconds);
        if(way<1000||time<300)note(1,"Заезд короткий ("+MapGeo.length(way)+", "+span(time)+"): выводы предварительные.");
        if(!pairs.isEmpty()) {
            int best=win[0]>=win[1]?0:1;
            if(Math.abs(win[0]-win[1])<10)note(1,f("Операторы близки: %s лучше %.0f %% времени, %s — %.0f %%, на остальном разница меньше 3 дБ.",sims[0].name(),win[0],sims[1].name(),win[1]));
            else note(0,f("%s чаще лучше: %.0f %% времени против %.0f %% у %s; на остальном разница меньше 3 дБ.",sims[best].name(),win[best],win[1-best],sims[1-best].name()));
            if(!Double.isNaN(diff)&&Math.abs(diff)>=1)note(1,f("В одной и той же сети сигнал %s сильнее в среднем на %.0f дБ.",sims[diff>0?0:1].name(),Math.abs(diff)));
        }
        for(Sim s:sims)if(s.any) {
            String n=s.name()+": ";
            double weak=s.weakShare();
            Zone worst=null;int many=0;
            for(Zone z:zones)if(z.slot==s.slot&&z.kind==WEAK) { many++;if(worst==null)worst=z; }
            if(!Double.isNaN(weak)) {
                String where=worst==null?"":f(" Участков %d, самый долгий — №%d: %s, %s.",many,worst.number,MapGeo.length(worst.metres),span(worst.seconds));
                if(weak<2)note(0,n+(weak==0?"покрытие сплошное, слабого сигнала не было.":f("покрытие почти сплошное, слабый сигнал %.1f %% времени.",weak))+where);
                else note(weak<10?2:3,n+f("слабый сигнал %.0f %% времени.",weak)+where);
            }
            double noise=s.known==0?0:100*s.noisy/s.known;
            if(noise>=3)note(noise<10?2:3,n+f("помехи %.0f %% времени: уровень хороший, а качество низкое. Обычно это перекрытие сот или загрузка, а не нехватка покрытия.",noise));
            double old=s.share("2G")+s.share("3G");
            if(old>=5&&s.share("LTE")+s.share("NR")>0)note(old<20?2:3,n+f("%.0f %% времени без 4G (3G %.0f %%, 2G %.0f %%).",old,s.share("3G"),s.share("2G")));
            if(s.silent>=30)note(3,n+"нет данных "+span(s.silent)+", пока вторая SIM измерялась: сеть потеряна или радио занимала другая SIM.");
            if(s.broken()>0) {
                StringBuilder b=new StringBuilder();
                for(int i=0;i<s.faults.length;i++)if(s.faults[i]>0)b.append(b.length()==0?"":", ").append(kind(i)).append(" — ").append(s.faults[i]);
                note(s.faults[FaultLog.DROP]>0?3:2,n+"сбоев "+s.broken()+" ("+b+")"+(Double.isNaN(s.perTen())?"":f(", на 10 км — %.1f",s.perTen()))+".");
            } else if(way>=1000)note(0,n+"сбоев связи не замечено.");
            int h=s.handovers+s.handoversLost;
            if(h>=5) { double ok=100.*s.handovers/h;note(ok>=98?0:ok>=95?2:3,n+f("удачных хэндоверов %.1f %% (%d из %d).",ok,s.handovers,h)); }
            if(s.returns>=3&&s.returns>=.15*s.changes)note(2,n+f("частые возвраты на прежнюю соту: %d из %d смен за 10 с и меньше. Проверить гистерезис и время срабатывания.",s.returns,s.changes));
            if(s.second>=60||s.fiveLeg>=60)note(0,n+(s.second<60?"":"вторая несущая 4G работала "+f("%.0f %%",100*s.second/s.seconds)+" времени")+(s.second>=60&&s.fiveLeg>=60?", ":"")+(s.fiveLeg<60?"":"сота 5G добавлена "+f("%.0f %%",100*s.fiveLeg/s.seconds)+" времени")+added(s)+".");
            String link=LinkCheck.conclusion(s.link);
            if(link!=null)note(LinkCheck.weight(s.link),n+link);
            String five=NrCheck.conclusion(s.five);
            if(five!=null)note(NrCheck.weight(s.five),n+five);
            String why=s.speaks?NrCheck.causes(s.why):null;
            if(why!=null)note(s.why[NrCheck.NOT_GIVEN]>=.2*NrCheck.connected(s.why)?2:1,n+why);
            for(Power w:s.power)if(w.time>=20&&w.part()>=5)
                note(w.part()>=20?2:1,n+net(w.tech)+", телефон на пределе мощности "+w.text()+"."+(w.heard()?f(" Приём при этом хороший (%.0f дБм): слабое место — передача от телефона к соте.",w.level.mean()):""));
            if(s.dl.time>=20)note(1,n+f("скорость DL при передаче: средняя %.1f, в 90 %% времени не ниже %.1f, наибольшая %.1f Мбит/с.",s.dl.mean(),s.dl.part(.1),s.dl.most()));
        }
        for(int i=0;i<Math.min(3,odd.size());i++)note(2,"SIM "+(odd.get(i).slot+1)+", сектор "+odd.get(i).sector+": "+odd.get(i).text+".");
        if(odd.size()>3)note(2,"Ещё секторов с замечаниями: "+(odd.size()-3)+", см. таблицу.");
    }
}
