package dev.hardscan.radio;

import java.io.*;
import java.util.*;

/** Conclusions about a drive, the three views of the map and the pages of the printed report. All cells and places are made up. */
public final class DriveTest {
    private static void check(boolean ok,String s) { if(!ok)throw new AssertionError(s); }
    private static void near(double a,double b,double by,String s) { check(Math.abs(a-b)<=by,s+": "+a+" instead of "+b); }

    static DriveLog.Point point(int slot,long sec,double lat,double lon,String tech,int channel,int pci,long cell,double level,double sinr) {
        DriveLog.Point p=new DriveLog.Point();p.slot=slot;p.timeMs=1700000000000L+sec*1000;p.lat=lat;p.lon=lon;p.tech=tech;p.channel=channel;p.pci=pci;p.cell=cell;p.area=100;
        p.band=tech.equals("LTE")?"B3":tech.equals("3G")?"B1":"GSM900";p.speed=10;p.acc=5;p.operator=slot==0?"Первый":"Второй";
        Arrays.fill(p.v,Double.NaN);p.v[DriveLog.LEVEL]=level;p.v[DriveLog.SINR]=sinr;return p;
    }
    /** Points of one SIM once a second to the north, 10 m each. */
    private static List<DriveLog.Point> way(int slot,int from,double... levels) {
        List<DriveLog.Point> l=new ArrayList<>();
        for(int i=0;i<levels.length;i++)l.add(point(slot,from+i,10+(from+i)*10/111195.,20,"LTE",1300,5,25601,levels[i],10));
        return l;
    }
    private static double[] flat(int n,double v) { double[] a=new double[n];Arrays.fill(a,v);return a; }
    private static DriveStats stats(List<DriveLog.Point> l) { l.sort((a,b)->Long.compare(a.timeMs,b.timeMs));return new DriveStats(l,new ArrayList<>(),new ArrayList<>(),null); }
    private static String notes(DriveStats s) { StringBuilder b=new StringBuilder();for(DriveStats.Note n:s.notes)b.append(n.weight).append(' ').append(n.text).append('\n');return b.toString(); }

    private static void compare() {
        List<DriveLog.Point> l=way(0,0,flat(100,-80));l.addAll(way(1,0,flat(100,-100)));
        DriveStats s=stats(l);
        check(s.pairs.size()==100&&s.win[0]==100&&s.win[1]==0,"the first is better everywhere: "+s.pairs.size()+" "+Arrays.toString(s.win));near(s.diff,20,1e-9,"by 20 dB");
        near(s.sims[0].seconds,100,1e-9,"time");near(s.sims[0].metres,990,1,"way");near(s.sims[0].level.get("LTE").mean(),-80,1e-9,"mean");
        check(notes(s).contains("SIM 1 · Первый чаще лучше: 100 %")&&notes(s).contains("сильнее в среднем на 20 дБ"),notes(s));
        l=way(0,0,flat(60,-80));l.addAll(way(1,0,flat(60,-82)));check(stats(l).win[2]==100,"2 dB decide nothing");
        l=way(0,0,flat(60,-110));for(int i=0;i<60;i++)l.add(point(1,i,10+i*10/111195.,20,"2G",50,9,1,-60,20));
        s=stats(l);check(s.win[0]==100&&Double.isNaN(s.diff),"a newer network is better, the levels are not compared");
        l=way(0,0,flat(60,-80));check(stats(l).pairs.isEmpty(),"one SIM");
        l=way(0,0,flat(30,-80));l.addAll(way(1,60,flat(30,-80)));check(stats(l).pairs.isEmpty(),"another time is another place");
    }
    private static void zones() {
        double[] v=flat(100,-90);for(int i=20;i<60;i++)v[i]=-120;v[40]=v[41]=v[42]=-110;v[30]=-125;v[80]=-130;
        DriveStats s=stats(way(0,0,v));
        check(s.zones.size()==1,"one stretch: "+s.zones.size());
        DriveStats.Zone z=s.zones.get(0);
        check(z.kind==DriveStats.WEAK&&z.number==1&&z.worst==-125&&z.cell().equals("100-1"),"weak "+z.worst+" "+z.cell());near(z.seconds,40,1e-9,"time of the stretch");near(z.metres,390,1,"length");
        near(s.sims[0].weakShare(),38,1e-9,"share of the weak time");check(notes(s).contains("3 SIM 1 · Первый: слабый сигнал 38 % времени"),notes(s));
        List<DriveLog.Point> l=way(0,0,flat(60,-90));for(int i=10;i<30;i++)l.get(i).v[DriveLog.SINR]=-3;
        s=stats(l);check(s.zones.size()==1&&s.zones.get(0).kind==DriveStats.NOISE&&s.zones.get(0).worst==-3,"noise");
        l=way(0,0,flat(60,-110));for(int i=10;i<30;i++)l.get(i).v[DriveLog.SINR]=-3;check(stats(l).zones.isEmpty(),"a poor level is not noise");
        l=way(0,0,flat(20,-90));l.addAll(way(0,80,flat(20,-90)));l.addAll(way(1,0,flat(100,-90)));
        s=stats(l);check(s.zones.size()==1&&s.zones.get(0).kind==DriveStats.SILENT&&s.zones.get(0).slot==0,"silence");near(s.sims[0].silent,59,1,"time of the silence");
        l=way(0,0,flat(20,-90));l.addAll(way(0,80,flat(20,-90)));check(stats(l).zones.isEmpty(),"both silent: the program was off");
        l=way(0,0,flat(60,-90));for(int i=20;i<24;i++)l.get(i).pci=6;for(int i=40;i<60;i++)l.get(i).pci=7;
        s=stats(l);check(s.sims[0].changes==3&&s.sims[0].returns==1&&s.sims[0].cells.size()==3,"changes "+s.sims[0].changes+" "+s.sims[0].returns);
        DriveStats.Series q=new DriveStats.Series();for(int i=1;i<=100;i++)q.add(i,1);q.add(Double.NaN,5);near(q.part(.05),5,0,"part");near(q.part(1),100,0,"most");near(q.mean(),50.5,1e-9,"mean");
    }
    private static SiteBase.Sector sector(String site,double lat,double lon,double azimuth,long cell,int pci) {
        SiteBase.Sector s=new SiteBase.Sector();s.site=site;s.name=site+" 1";s.tech="LTE";s.cell=cell;s.enb=(int)(cell>>8);s.lat=lat;s.lon=lon;s.azimuth=azimuth;s.channel=1300;s.pci=pci;return s;
    }
    private static void sectors() {
        SiteBase b=new SiteBase();b.set(new ArrayList<>(Arrays.asList(sector("Южная",9.99,20,180,25601,5))));
        DriveStats s=new DriveStats(way(0,0,flat(60,-90)),new ArrayList<>(),new ArrayList<>(),b);
        check(s.odd.size()==1&&s.odd.get(0).text.contains("со спины")&&s.odd.get(0).text.contains("100 %"),"behind the antenna");
        b.set(new ArrayList<>(Arrays.asList(sector("Южная",9.99,20,0,25601,5))));check(new DriveStats(way(0,0,flat(60,-90)),new ArrayList<>(),new ArrayList<>(),b).odd.isEmpty(),"in front of it");
        b.set(new ArrayList<>(Arrays.asList(sector("Дальняя",9.95,20,0,25601,5),sector("Ближняя",10.001,20.002,0,51201,8))));
        s=new DriveStats(way(0,0,flat(60,-90)),new ArrayList<>(),new ArrayList<>(),b);check(s.odd.size()==1&&s.odd.get(0).text.contains("издалека"),"too far");
    }

    /** A made up drive of twenty minutes with all that the report can show. */
    static List<DriveLog.Point> drive() {
        List<DriveLog.Point> l=new ArrayList<>();Random r=new Random(5);
        for(int i=0;i<1200;i++) {
            double a=i/1200.*2*Math.PI,lat=10+.022*Math.sin(a)+.004*Math.sin(5*a),lon=20+.03*Math.cos(a)+.003*Math.sin(7*a);
            for(int s=0;s<2;s++) {
                if(s==1&&i>=300&&i<380)continue;
                int c=(i+s*40)/75;String t=s==1&&i>800&&i<900?"3G":s==1&&i>=900&&i<960?"2G":"LTE";
                double wave=-88-14*Math.sin(i/47.+s*1.7)-(s==0?0:6)-(i>500&&i<560?26:0)+r.nextGaussian()*2,sinr=Math.max(-8,Math.min(30,(wave+112)*.7+r.nextGaussian()*2))-(s==0&&i>200&&i<230?30:0);
                DriveLog.Point p=point(s,i+(i>700?600:0),lat,lon,t,t.equals("LTE")?1300+c%3*100:t.equals("3G")?10700:50,c*7%500,(1000+s*500+c/3)*256L+c%3+1,wave,t.equals("3G")?Double.NaN:sinr);
                if(t.equals("LTE")) { p.band=c%3==0?"B3":c%3==1?"B7":"B20";p.v[DriveLog.QUALITY]=-10-r.nextDouble()*5; } else if(t.equals("3G"))p.v[DriveLog.QUALITY]=-9;
                if(s==0&&i>60&&i<1100) { p.v[DriveLog.DL]=Math.max(.2,sinr*4+r.nextDouble()*10);p.v[DriveLog.UL]=2+r.nextDouble()*8; }
                p.speed=(float)(9+4*Math.sin(i/30.));p.v[DriveLog.DISTANCE]=500;l.add(p);
            }
        }
        return l;
    }
    static List<FaultLog.Fault> faults(List<DriveLog.Point> l) {
        List<FaultLog.Fault> f=new ArrayList<>();
        int[][] at={{520,0,0},{530,0,1},{900,1,2},{1500,1,3},{1000,0,1}};String[] title={"Обрыв радиосоединения","Хэндовер не удался","Отказ TAU, причина 15","Вызов прерван"};
        for(int[] a:at) {
            String v="слабое покрытие, RSRP −119",n=title[a[2]];
            FaultLog.Fault x=new FaultLog.Fault(1700000000000L+a[0]*1000L,a[1],a[2],n,"","","",v,n+"\nОценка: "+v+"\n");
            FaultLog.place(x,l);f.add(x);
        }
        return f;
    }
    static SiteBase base() {
        SiteBase b=new SiteBase();List<SiteBase.Sector> l=new ArrayList<>();
        for(int i=0;i<12;i++)for(int k=0;k<3;k++) { double a=i/12.*2*Math.PI+.1;l.add(sector("Пример-"+(i+1),10+.026*Math.sin(a),20+.035*Math.cos(a),60+120*k,(1000+i)*256L+k+1,i*3+k)); }
        b.set(l);return b;
    }
    static List<DriveReport.Proc> procs() {
        List<DriveReport.Proc> l=new ArrayList<>();
        for(int i=0;i<60;i++) { DriveReport.Proc p=new DriveReport.Proc();p.wallMs=1700000000000L+i*18000L;p.slot=i%2;p.result=i%25==24?SignalFlow.FAIL:SignalFlow.OK;p.ms=40;p.net="4G";p.name=i%3==0?"TAU":"Handover";p.tech="LTE";p.cause="";l.add(p); }
        return l;
    }
    static DriveBook book(GraphPainter ruler) {
        List<DriveLog.Point> l=drive();List<FaultLog.Fault> f=faults(l);SiteBase b=base();
        return new DriveBook(new DriveStats(l,procs(),f,b),new DriveReport(l,procs(),f,b),l,b,ruler,"тест");
    }
    static MapDraw view(int mode,int metric) {
        MapDraw m=new MapDraw();List<DriveLog.Point> l=drive();
        m.d=2;m.w=720;m.h=1300;m.bottom=92;m.track=l;m.sites=base();m.faults=faults(l);m.mode=mode;m.metric=metric;
        m.lat=l.get(700).lat;m.lon=l.get(700).lon;m.centre(10,20);m.zoom=13;
        for(DriveLog.Point p:l)if(p.timeMs==l.get(700).timeMs) { m.now[p.slot].point=p; }
        for(int i=0;i<2;i++)m.locate(i,new RadioState.Sim());
        return m;
    }

    /** Looks after the edges of the page and the words on it. */
    private static final class Ink implements DriveBook.Paper {
        int maps,marks;float right=DriveBook.WIDE;final StringBuilder said=new StringBuilder();boolean inside;
        public void rect(float l,float t,float r,float b,float radius,int color) { if(!inside)check(l>=-1&&r<=DriveBook.WIDE+1&&b<=DriveBook.HIGH+1,"rect "+l+" "+r+" "+b); }
        public void line(float x,float y,float x1,float y1,float w,int c) { check(!Float.isNaN(x+y+x1+y1),"line"); }
        public void polyline(float[] xy,int n,float w,int c) { for(int i=0;i<2*n;i++)check(!Float.isNaN(xy[i])&&!Float.isInfinite(xy[i]),"polyline"); }
        public void polygon(float[] xy,int n,int c) { marks++; }
        public float measure(String s,float size,boolean bold) { return s.length()*size*.55f; }
        public float text(String s,float x,float y,float size,boolean bold,int color,int align) {
            float w=measure(s,size,bold),l=align==LEFT?x:align==RIGHT?x-w:x-w/2;
            if(!inside)check(l>=0&&l+w<=DriveBook.WIDE&&y<=DriveBook.HIGH&&y>0,"text out of the page: "+s+" "+l+" "+(l+w)+" "+y);
            check(!s.contains("NaN")&&!s.contains("null")&&!s.contains("-2147"),s);said.append(s).append('\n');return w;
        }
        public void observation(String key,String value,float y) {}
        public void map(MapDraw m,float l,float t,float r,float b) { check(b<=DriveBook.HIGH-30,"map "+b);maps++;inside=true;m.draw(this);inside=false; }
    }
    private static void book() throws Exception {
        Ink ink=new Ink();DriveBook b=book(ink);
        for(int i=0;i<b.size();i++)b.draw(i,ink);
        String s=ink.said.toString();
        for(String w:new String[]{"Отчёт по заезду","SIM 1 · Первый","SIM 2 · Второй","Кто лучше по пути, % времени","Карта заезда","Ход заезда","Плохие участки","Сбои связи","Соты: сначала со сбоями","Как это посчитано"})check(s.contains(w),"no \""+w+"\"");
        check(ink.maps>=8,"maps "+ink.maps);
        // One SIM, one point, nothing at all.
        for(List<DriveLog.Point> l:Arrays.asList(way(1,0,flat(50,-90)),way(0,0,-90),new ArrayList<DriveLog.Point>())) {
            ink=new Ink();b=new DriveBook(stats(l),new DriveReport(l,new ArrayList<>(),new ArrayList<>(),null),l,new SiteBase(),ink,"т");
            for(int i=0;i<b.size();i++)b.draw(i,ink);
        }
        check(ink.said.toString().contains("Точек трека нет"),"an empty drive says so");
    }
    /** 3G on the map: its own steps beside those of 4G, Ec/N0 for SINR, the colours of the sectors explained. */
    private static void third() {
        MapDraw m=view(1,DriveLog.LEVEL);
        SiteBase.Sector s=sector("Третья",10,20,0,(9L<<16)+5,7);s.tech="3G";m.sites=new SiteBase();m.sites.set(new ArrayList<>(Arrays.asList(s,sector("Четвёртая",10.001,20,90,25601,5))));
        Ink k=new Ink();k.inside=true;m.draw(k);String t=k.said.toString();
        check(t.contains("Уровень · 4G / 3G / 2G ▾")&&t.contains("≥ -85 / -75 / -70")&&t.contains("< -115 / -105 / -100")&&t.contains("Сектор 3G")&&t.contains("Сектор 4G")&&!t.contains("Сектор 2G"),"legend of three networks "+t);
        m.zoom=18;k=new Ink();k.inside=true;m.draw(k);check(k.said.toString().contains("\n3G\n")&&k.said.toString().contains("\n2G\n"),"shapes of the points off the screen "+k.said);m.zoom=13;
        List<DriveLog.Point> only=new ArrayList<>();for(DriveLog.Point p:drive())if(p.tech.equals("3G"))only.add(p);
        m.track=only;m.metric=DriveLog.SINR;k=new Ink();k.inside=true;m.draw(k);t=k.said.toString();
        check(t.contains("Ec/N0 · 3G ▾")&&t.contains("≥ -15.5")&&!t.contains("Нет данных"),"Ec/N0 "+t);
        DriveLog.Palette c=new DriveLog.Palette(DriveLog.SINR);check(c.color(only.get(0))==DriveLog.COLORS[2],"-9 dB is fair");
        String about=DriveLog.describe(only.get(0));check(about.contains("RSCP")&&about.contains("Ec/N0")&&about.contains("PSC")&&!about.contains("RSRQ")&&!about.contains("PCI"),about);
        m.track=new ArrayList<>();k=new Ink();k.inside=true;m.draw(k);check(k.said.toString().contains("Обозначения")&&k.said.toString().contains("Сектор 3G"),"without a track");
    }
    private static void modes() {
        third();
        String[] said=new String[3];int[] marks=new int[3];
        for(int i=0;i<3;i++) { Ink k=new Ink();k.inside=true;view(i,DriveLog.LEVEL).draw(k);said[i]=k.said.toString();marks[i]=k.marks; }
        check(said[0].contains("SIM 1 · Первый")&&!said[0].contains("SIM 2"),"only the first");check(said[1].contains("SIM 2 · Второй")&&!said[1].contains("SIM 1"),"only the second");
        check(said[2].contains("SIM 1 · слева")&&said[2].contains("SIM 2 · справа"),"both");
        check(said[1].contains("3G\n")&&said[1].contains("2G\n")&&!said[0].contains("3G\n"),"shapes of the networks in the legend");check(said[0].contains("Обрыв")&&!said[0].contains("Вызов / IMS")&&said[1].contains("Вызов / IMS"),"failures of the SIM");
        Ink k=new Ink();k.inside=true;view(MapDraw.BOTH,DriveLog.BEST).draw(k);check(k.said.toString().contains("Лучше SIM 1"),"who is better");
        MapDraw m=view(MapDraw.BOTH,0);DriveLog.Point p=m.track.get(0);StringBuilder at=new StringBuilder();for(String[] x:m.at(m.px(p.lat,p.lon),m.py(p.lat,p.lon)))at.append(x[0]).append(x[1]);check(at.indexOf("SIM 1")>=0&&at.indexOf("SIM 2")>=0,"both under the finger");
        m.draw(k);check(m.onLegend(20,1300-92-20)&&!m.onLegend(700,20),"legend");
    }
    /** An LTE anchor with 5G: seen in the plate, by a tap, on the site, with the 5G sector in the table and without it. */
    private static void nsa() {
        MapDraw m=view(0,DriveLog.LEVEL);DriveLog.Point p=m.track.get(1400);
        SiteBase.Sector home=m.sites.all().get(0);
        p.tech="LTE";p.cell=home.cell;p.channel=home.channel;p.pci=home.pci;
        DriveLog.Leg q=new DriveLog.Leg();q.tech="NR";q.band="n1";q.channel=429000;q.pci=77;q.level=-90;p.five=NrCheck.MOST;p.legs=new ArrayList<>(Arrays.asList(q));
        for(DriveLog.Point x:m.track)if(x.slot==p.slot&&x.tech.equals("LTE")&&Math.abs(x.timeMs-p.timeMs)<60000){ x.legs=p.legs;x.five=p.five; }
        check(DriveLog.net(p).equals("4G + 5G передаёт")&&DriveLog.describe(p).contains("5G настоящая: несёт основные данные\n5G NSA · n1 · 429000/77 · -90 дБм\nЯкорь LTE"),DriveLog.describe(p));
        List<MapDraw.Five> f=m.fives();MapDraw.Five own=null;for(MapDraw.Five x:f)if(x.lat==home.lat&&x.lon==home.lon)own=x;check(own!=null&&own.guess,"by the anchor");
        String at="";for(String[] x:m.at(m.px(p.lat,p.lon),m.py(p.lat,p.lon)))at+=x[0]+"\n";check(at.contains("Замер · SIM "+(p.slot+1)+" · 4G + 5G передаёт"),at);
        at="";for(String[] x:m.at(m.px(home.lat,home.lon),m.py(home.lat,home.lon)))at+=x[0]+"\n";check(at.contains("5G по замерам · сектора 5G нет в таблице\nn1 · 429000/77"),at);
        m.mode=MapDraw.BOTH;m.now[p.slot].point=p;Ink k=new Ink();k.inside=true;m.draw(k);String said=k.said.toString();
        check(said.contains("≈5G")&&said.contains("+ 5G NSA · n1 · 429000/77")&&said.contains("4G + 5G передаёт\n"),"drawn "+said);
        // Without a load the 5G cell goes away and the icon stays.
        MapDraw z=view(MapDraw.BOTH,DriveLog.LEVEL);
        for(DriveLog.Point x:z.track)if(x.slot==p.slot&&x.tech.equals("LTE")&&Math.abs(x.timeMs-p.timeMs)<60000) { x.cell=home.cell;x.channel=home.channel;x.pci=home.pci;x.legs=Collections.emptyList();x.five=NrCheck.UNKNOWN;x.icon=true;z.now[x.slot].point=x; }
        check(z.fives().size()==1&&!z.fives().get(0).cell&&z.fives().get(0).lat==home.lat,"the icon is told of the site");
        k=new Ink();k.inside=true;z.draw(k);said=k.said.toString();check(said.contains("5G?\n")&&said.contains("Только значок 5G, соты 5G нет")&&said.contains("4G, только значок 5G\n"),"icon "+said);
        DriveLog.Point i=DriveLog.parse(DriveLog.line(z.now[p.slot].point));check(i.icon&&DriveLog.net(i).equals("4G · только значок 5G"),"icon in the file");
        i.icon=false;i.five=NrCheck.ICON_IDLE;check(DriveLog.nsa(i)==DriveLog.FAKE&&DriveLog.nsaText(i).endsWith("нагрузки не было"),"an old file");i.five=NrCheck.VIA_LTE;check(DriveLog.net(i).equals("4G + 5G без данных")&&DriveLog.nsaText(i).endsWith("данные идут по LTE"),"connected, by LTE");i.five=NrCheck.PART;check(DriveLog.nsa(i)==DriveLog.REAL,"real");i.five=NrCheck.IDLE;check(DriveLog.nsa(i)==DriveLog.JOINED,"joined");i.five=NrCheck.NO;check(DriveLog.nsa(i)==0&&DriveLog.nsaText(i)==null,"none");
        // The table has the centre of the channel, the phone the SSB.
        List<SiteBase.Sector> l=new ArrayList<>(m.sites.all());SiteBase.Sector n=sector("Пример-5G",home.lat+.003,home.lon,60,5,77);n.tech="NR";n.cell=-1;n.channel=428000;l.add(n);
        SiteBase b=new SiteBase();b.set(l);m.sites=b;f=m.fives();check(!f.isEmpty(),"found");for(MapDraw.Five x:f)check(!x.guess&&x.lat==n.lat,"its own sector");
        DriveLog.Point a=way(0,0,-90).get(0),c=DriveLog.parse(DriveLog.line(a));DriveLog log=new DriveLog();log.add(a);c.timeMs+=1000;check(!log.add(c),"the same");
        c.legs=p.legs;check(log.add(c)&&DriveLog.five(DriveLog.parse(DriveLog.line(c))).pci==77,"5G comes on the spot, and is in the file");
    }
    /** Why there was no 5G: on the map, by a tap, in the file, in the notes, the table and the pages of the report. */
    private static void why() throws Exception {
        List<DriveLog.Point> l=way(0,0,flat(100,-80));
        for(int i=0;i<100;i++) { DriveLog.Point p=l.get(i);p.five=i<90?NrCheck.ICON:NrCheck.MOST;p.why=i<60?NrCheck.NOT_ASKED:i<80?NrCheck.NOT_GIVEN:i<90?NrCheck.REST:-1;if(i>=50)p.cell=25602; }
        DriveLog.Point a=l.get(0),b=DriveLog.parse(DriveLog.line(a));check(b.why==NrCheck.NOT_ASKED&&!b.icon&&DriveLog.line(b).equals(DriveLog.line(a)),"in the file");
        String s=DriveLog.line(a),was=s;for(int i=0;i<4;i++)was=was.substring(0,was.lastIndexOf(','));check(DriveLog.parse(was).why==-1,"files before 3.24");
        check(DriveLog.describe(a).contains("Почему нет 5G: сеть не просит искать 5G")&&DriveLog.whyText(l.get(95))==null,"by a tap");
        check(DriveLog.text(a,DriveLog.WHY).equals("Сеть не просит")&&DriveLog.text(l.get(95),DriveLog.WHY).equals("5G есть")&&DriveLog.named(DriveLog.WHY),"colours of the map");
        DriveLog.Palette c=new DriveLog.Palette(DriveLog.WHY);for(DriveLog.Point p:l)c.color(p);check(c.legend().size()==4,"legend "+c.legend());
        MapDraw m=view(0,DriveLog.LEVEL);m.now[0].point=a;Ink k=new Ink();k.inside=true;m.draw(k);check(k.said.toString().contains("Почему нет 5G: сеть не просит искать 5G"),"the plate");
        DriveStats t=stats(l);check(notes(t).contains("без 5G при соединении 1 мин 20 с: сеть не просит искать 5G — 75 %, телефон нашёл 5G, сеть не дала — 25 %."),notes(t));
        DriveReport r=new DriveReport(l,new ArrayList<>(),new ArrayList<>(),null);List<Object[]> q=r.whyRows();
        check(q.size()==3&&q.get(1)[1].equals("100-1")&&(Long)q.get(1)[6]==50&&(Double)q.get(2)[10]==66.7&&q.get(2)[11].equals(NrCheck.CAUSE[NrCheck.NOT_GIVEN])&&r.text().contains("Почему нет 5G · соты"),"cells "+Arrays.deepToString(q.toArray()));
        java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream();r.xlsx(o);int n=0;
        try(java.util.zip.ZipInputStream z=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(o.toByteArray()))) { for(java.util.zip.ZipEntry e;(e=z.getNextEntry())!=null;)if(e.getName().contains("worksheets/sheet"))n++; }
        check(n==5,"a sheet "+n);
        k=new Ink();DriveBook d=new DriveBook(t,r,l,new SiteBase(),k,"т");for(int i=0;i<d.size();i++)d.draw(i,k);
        s=k.said.toString();check(s.contains("Не просит")&&s.contains("Почему нет 5G · SIM 1"),"pages");
        // Where 5G never was, nobody asks.
        for(DriveLog.Point p:l) { p.five=NrCheck.NO;p.why=NrCheck.NOT_ASKED; }
        check(new DriveReport(l,new ArrayList<>(),new ArrayList<>(),null).whyRows().size()==1&&!notes(stats(l)).contains("без 5G"),"no 5G at all");
    }
    /** Too little power to be heard: the same places. */
    private static void power() throws Exception {
        List<DriveLog.Point> l=way(0,0,flat(100,-80));
        for(int i=0;i<100;i++) {
            DriveLog.Point p=l.get(i);p.cell=i<50?25601:25602;if(i<80) { p.cut=i<40?0:60;p.lack=i<40?0:5;p.loop=i<50?-3:7; }
            if(i<20) { DriveLog.Leg q=new DriveLog.Leg();q.tech="NR";q.band="n1";q.channel=429000;q.pci=77;q.level=-90;q.cut=i<10?90:3;q.lack=7;p.legs=new ArrayList<>(Arrays.asList(q)); }
        }
        DriveLog.Point a=l.get(0),b=l.get(60);
        for(DriveLog.Point p:l) { DriveLog.Point q=DriveLog.parse(DriveLog.line(p));check(q.cut==p.cut&&q.lack==p.lack&&q.loop==p.loop&&DriveLog.line(q).equals(DriveLog.line(p)),"in the file "+DriveLog.line(p)); }
        check(DriveLog.parse(DriveLog.line(a)).legs.get(0).cut==90,"5G in the file");
        String s=DriveLog.line(b);s=s.substring(0,s.lastIndexOf(','));check(DriveLog.parse(s).cut==60&&DriveLog.parse(s).loop==DriveLog.NONE,"files before 3.33");for(int i=0;i<2;i++)s=s.substring(0,s.lastIndexOf(','));check(DriveLog.parse(s).cut==DriveLog.NONE,"files before 3.26");
        check(DriveLog.describe(b).contains("Поправка мощности от базовой: +7 дБ")&&DriveLog.describe(a).contains("от базовой: −3 дБ"),"f(i) "+DriveLog.describe(b));
        check(DriveLog.describe(b).contains("Не хватает мощности: 60 % блоков, обычно 5 дБ")&&DriveLog.powerText(a).equals("Не хватает мощности: 5G 90 % блоков, обычно 7 дБ")&&DriveLog.powerText(l.get(30))==null&&DriveLog.powerText(l.get(90))==null,"by a tap "+DriveLog.powerText(a));
        check(DriveLog.text(a,DriveLog.POWER).equals("90 %")&&DriveLog.text(l.get(90),DriveLog.POWER).equals("—"),"the worse of two");
        DriveLog.Palette c=new DriveLog.Palette(DriveLog.POWER);check(c.color(l.get(30))==DriveLog.COLORS[0]&&c.color(b)==DriveLog.COLORS[3]&&c.color(a)==DriveLog.COLORS[4]&&c.color(l.get(90))==DriveLog.EMPTY&&c.legend().size()==6&&c.legend().containsKey("Нет данных"),"colours");
        MapDraw m=view(0,DriveLog.LEVEL);m.now[0].point=b;Ink k=new Ink();k.inside=true;m.draw(k);check(k.said.toString().contains("Не хватает мощности: 60 %"),"the plate");
        DriveStats t=stats(l);check(notes(t).contains("4G, телефон на пределе мощности 50 % времени передачи, обычно не хватало 5 дБ. Приём при этом хороший (-80 дБм)"),notes(t));
        DriveReport r=new DriveReport(l,new ArrayList<>(),new ArrayList<>(),null);List<Object[]> q=r.powerRows();
        check(q.size()==4&&q.get(1)[2].equals("100-2")&&(Double)q.get(1)[8]==100&&(Double)q.get(1)[9]==60&&(Long)q.get(1)[10]==5&&q.get(2)[1].equals("4G")&&(Double)q.get(2)[8]==20&&q.get(3)[1].equals("5G NSA")&&q.get(3)[6].equals(77)&&(Double)q.get(3)[8]==50&&(Long)q.get(3)[10]==7&&(Long)q.get(1)[12]==7&&(Long)q.get(2)[12]==-3&&q.get(3)[12].equals(""),"cells "+Arrays.deepToString(q.toArray()));
        check(r.text().contains("Нехватка мощности телефона · соты"),r.text());
        java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream();r.xlsx(o);String kinds="";
        try(java.util.zip.ZipInputStream z=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(o.toByteArray()))) { for(java.util.zip.ZipEntry e;(e=z.getNextEntry())!=null;)if(e.getName().equals("xl/workbook.xml"))kinds=new String(z.readAllBytes(),"UTF-8"); }
        check(kinds.contains("Мощность телефона"),"a sheet "+kinds);
        k=new Ink();DriveBook d=new DriveBook(t,r,l,new SiteBase(),k,"т");for(int i=0;i<d.size();i++)d.draw(i,k);
        check(k.said.toString().contains("Хватало ли телефону мощности")&&k.said.toString().contains("Нехватка мощности телефона · SIM 1"),"pages");
        for(DriveLog.Point p:l) { p.cut=p.lack=p.loop=DriveLog.NONE;p.legs=Collections.emptyList(); }
        check(new DriveReport(l,new ArrayList<>(),new ArrayList<>(),null).powerRows().size()==1&&!notes(stats(l)).contains("мощности"),"nothing known, nothing told");
    }
    private static void file() throws Exception {
        DriveLog.Point p=way(0,0,-90).get(0);String s=DriveLog.line(p);
        check(DriveLog.HEADER.split(",").length==s.split(",",-1).length&&s.endsWith(",Первый,,,,,,,,"),"operator in the file");
        check(DriveLog.line(DriveLog.parse(s)).equals(s),"back");
        DriveLog.Point old=DriveLog.parse(s.substring(0,s.indexOf(",Первый")));check(old.five==NrCheck.UNKNOWN&&DriveLog.parse(s.substring(0,s.length()-7)).operator.equals("Первый"),"files before 2.80");RadioState.Sim m=new RadioState.Sim();m.tech="LTE";m.networkCode="250 01";String code=DriveLog.of(m,0,1,1,1).operator;m.plmn=" А, Б ";check(code.equals("МТС")&&DriveLog.of(m,0,1,1,1).operator.equals("А Б"),"one name "+code);
        check(old!=null&&old.operator.isEmpty()&&old.v[DriveLog.LEVEL]==-90,"a line before 2.76");
    }
    public static void main(String[] a) throws Exception { nsa(); why(); power(); compare();zones();sectors();file();modes();book();System.out.println("DriveTest OK"); }
}
