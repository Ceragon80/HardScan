package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Points of the drive for the map: a place and what the screen showed there, for each SIM. Written to a file of the
 * app at once, so nothing is lost with the process. No subscriber identities.
 */
final class DriveLog {
    static final int NONE=RadioState.NONE;
    static final class Point {
        long timeMs;int slot;double lat,lon;float acc=-1,speed=-1;
        String tech="",band="";
        /** Name of the network; empty in the tracks before 2.76. */
        String operator="";
        int channel=NONE,pci=NONE,area=NONE;long cell=-1;
        /** Answer of NrCheck; not known in the tracks before 2.80. */
        int five=NrCheck.UNKNOWN;
        /** The phone shows a 5G icon, whether a 5G cell is there or not. */
        boolean icon;
        /** Answer of LinkCheck; not known in the tracks before 2.91. */
        int link=LinkCheck.UNKNOWN;
        /** Why there was no 5G, a cause of NrCheck; not known in the tracks before 3.24. */
        int why=NrCheck.UNKNOWN;
        /** Blocks that needed more power than allowed, %, and what they lacked, dB; not known without a transmission and in the tracks before 3.26. */
        int cut=NONE,lack=NONE;
        /** What the commands of the base station added to the power of the phone, dB; LTE, not known in the tracks before 3.33. */
        int loop=NONE;
        /** Carriers beside the main one; not known in the tracks before 2.92. */
        List<Leg> legs=Collections.emptyList();
        final double[] v=new double[COUNT];
        Point() { Arrays.fill(v,Double.NaN); }
        String cellName() {
            return cell<0?channel==NONE?"":channel+"/"+(pci==NONE?"?":tech.equals("2G")?Integer.toString(pci,8):""+pci):tech.equals("LTE")?(cell>>8)+"-"+(cell&255):""+cell;
        }
    }
    /** A carrier added to the main one: the second and further of 4G, the 5G of NSA. */
    static final class Leg {
        String tech="",band="";int channel=NONE,pci=NONE,link=LinkCheck.UNKNOWN,cut=NONE,lack=NONE;double level=Double.NaN,sinr=Double.NaN,dl=Double.NaN,ul=Double.NaN;
        boolean five() { return tech.equals("NR"); }
        String role() { return five()?"5G NSA":"вторая несущая"; }
    }
    /** The 5G cell under an LTE anchor; null when there is none. */
    static Leg five(Point p) { for(Leg q:p.legs)if(q.five())return q;return null; }
    /** What 5G is worth beside an anchor of LTE: nothing, only the icon, a cell without a load (or without word of the data), a cell while the data goes by LTE, a cell that carries data. */
    static final int NO_FIVE=0,FAKE=1,JOINED=2,BY_LTE=3,REAL=4;
    static int nsa(Point p) {
        if(!p.tech.equals("LTE"))return NO_FIVE;
        if(p.five==NrCheck.PART||p.five==NrCheck.MOST)return REAL;
        if(p.five==NrCheck.VIA_LTE)return BY_LTE;
        if(five(p)!=null||p.five==NrCheck.IDLE)return JOINED;
        return p.icon||p.five==NrCheck.ICON||p.five==NrCheck.ICON_IDLE?FAKE:NO_FIVE;
    }
    /** The verdict for a tap and the plate; null without 5G. */
    static String nsaText(Point p) {
        switch(nsa(p)) {
            case REAL:return "5G настоящая: "+(p.five==NrCheck.MOST?"несёт основные данные":"несёт часть данных");
            case BY_LTE:return "5G подключена, но данные идут по LTE";
            case JOINED:return "5G подключена, "+(p.five==NrCheck.IDLE?"нагрузки нет":"передачу данных не проверить");
            case FAKE:return "Только значок 5G, соты 5G нет"+(p.five==NrCheck.ICON?": данные идут по LTE":p.five==NrCheck.ICON_IDLE?": нагрузки не было":"");
            default:return null;
        }
    }
    /** «4G + 5G передаёт» with an anchor. */
    static String net(Point p) {
        String n=DriveStats.net(p.tech);int k=nsa(p);
        return k==REAL?n+" + 5G передаёт":k>=JOINED?n+" + 5G без данных":k==FAKE?n+" · только значок 5G":n.equals("5G")?"5G SA":n;
    }
    /** «n1 · 429000/77 · −90 дБм · SINR 12». */
    static String text(Leg q) {
        StringBuilder b=new StringBuilder(q.band).append(" · ").append(q.channel==NONE?"?":q.channel+"").append('/').append(q.pci==NONE?"?":q.pci+"");
        if(!Double.isNaN(q.level))b.append(String.format(Locale.ROOT," · %.0f дБм",q.level));
        if(!Double.isNaN(q.sinr))b.append(String.format(Locale.ROOT," · SINR %.0f",q.sinr));
        if(!Double.isNaN(q.dl))b.append(String.format(Locale.ROOT," · DL %.1f",q.dl));
        return b.toString();
    }
    /** Is there anything of 5G at the place at all: without it nobody asks why there is none. */
    static boolean speaks(Point p) { return p.five>0||p.icon||p.why>NrCheck.NOT_ASKED&&p.why<NrCheck.REST; }
    /** «Почему нет 5G: …»; null when it is there or not known. */
    static String whyText(Point p) { return p.why<0||p.why>=NrCheck.CAUSES||nsa(p)>=JOINED?null:"Почему нет 5G: "+NrCheck.CAUSE[p.why]; }
    /** From this share of the blocks on the phone is at the limit of its power. */
    static final int AT_LIMIT=20;
    /** «64 % блоков, обычно 5 дБ» of 4G and of 5G; null when there was enough or nothing was sent. */
    static String powerText(Point p) {
        Leg q=five(p);boolean both=q!=null&&q.cut>0;
        if(p.cut<=0&&!both)return null;
        return "Не хватает мощности: "+(p.cut<=0?"":(both?DriveStats.net(p.tech)+" ":"")+PowerNeed.words(p.cut,p.lack))+(both?(p.cut>0?"; ":"")+"5G "+PowerNeed.words(q.cut,q.lack):"");
    }
    private static String fiveKey(Point p) { Leg q=five(p);return nsa(p)+(q==null?"":"/"+q.channel+"/"+q.pci); }
    static List<Leg> legs(RadioState.Snap s,int slot) {
        RadioState.Sim m=s.sims[slot];
        List<Leg> l=new ArrayList<>();
        if(m==null||!m.lte())return l;
        for(RadioState.Carrier c:m.carriers) {
            double[] by=c.active&&!c.primary&&c.channel!=NONE?RadioState.lteBand(c.channel):null;
            if(by==null)continue;
            Leg q=new Leg();q.tech="LTE";q.band="B"+(int)by[0];q.channel=c.channel;q.pci=c.pci;
            if(c.rsrp!=NONE&&c.rsrp>-140&&c.rsrp<0)q.level=c.rsrp;
            if(c.sinr!=NONE&&Math.abs(c.sinr)!=255)q.sinr=c.sinr;
            if(m.icd!=null&&c.index>0&&c.index<m.icd.length) {
                IcdNative.Cc n=m.icd[c.index];
                if(n!=null&&n.pci==c.pci&&n.dlRateAt>0&&s.nowMs>=n.dlRateAt&&s.nowMs-n.dlRateAt<=5000&&n.dlRate>=0)q.dl=n.dlRate/1e6;
            }
            l.add(q);
        }
        RadioState.NrCell c=s.nr[slot];NrNative.View n=s.nrNative[slot];
        // The phone is on the cell also before its level is measured.
        if(c==null||!c.known()||c.sa)return l;
        Leg q=new Leg();q.tech="NR";q.channel=c.arfcn;q.pci=c.pci;
        int number=c.band!=NONE?c.band:n!=null&&n.config!=null?n.config.band:NONE;
        q.band=number==NONE?"n?":"n"+number;
        if(c.ss[0]>-157&&c.ss[0]<0)q.level=c.ss[0];
        if(c.ss[2]!=NONE&&Math.abs(c.ss[2])!=255)q.sinr=c.ss[2];
        if(n!=null&&n.active) { if(n.dl[1]>=0)q.dl=n.dl[1]/1e6;if(n.ul[1]>=0)q.ul=n.ul[1]/1e6; }
        if(s.linkFive[slot]!=null)q.link=s.linkFive[slot].code;
        PowerNeed w=LinkCheck.power(s,slot,true);if(w!=null) { q.cut=w.limited;q.lack=w.lack; }
        l.add(q);return l;
    }
    /** What is left of the rate of the SIM for the main carrier. */
    static double own(double all,List<Leg> legs,boolean up) {
        for(Leg q:legs) { double v=up?q.ul:q.dl;if(!Double.isNaN(v))all=Math.max(0,all-v); }
        return all;
    }
    static final int LEVEL=0,QUALITY=1,SINR=2,DL=3,UL=4,CQI=5,RANK=6,MCS=7,CARRIERS=8,DISTANCE=9,COUNT=10;
    /** Colours by a value; after them the ones by a name. */
    static final int BAND=10,CHANNEL=11,PCI=12,CELL=13,TECH=14;
    /** Which SIM is better at the place; needs both, so it is drawn by the map itself. */
    static final int BEST=15;
    /** Is the 5G a working one. */
    static final int FIVE=16;
    /** What holds the connection back. */
    static final int LIMIT_BY=17;
    /** Levels of the carriers beside the main one. */
    static final int FIVE_LEVEL=18,SECOND_LEVEL=19;
    /** Why there is no 5G. */
    static final int WHY=20;
    /** Blocks that the phone had too little power for: the worse of 4G and 5G. */
    static final int POWER=21;
    static final String[] TITLES={"Уровень · RSRP / RSCP / RxLev","Качество · RSRQ / Ec/N0","SINR / Ec/N0 / C/I","Скорость DL","Скорость UL","CQI","Rank (MIMO)","MCS DL","Число несущих","Расстояние по TA",
        "Диапазон","Канал · EARFCN / UARFCN / ARFCN","PCI / PSC / BSIC","Сота","Стандарт","Кто лучше · SIM 1 или SIM 2","5G: настоящая или нет","Что мешает связи","5G NSA · SS-RSRP","Вторая несущая · RSRP","Почему нет 5G","Нехватка мощности телефона"};
    static final String[] SHORT={"Уровень","RSRQ","SINR","DL","UL","CQI","Rank","MCS","Несущие","TA, м","Диапазон","Канал","PCI","Сота","Стандарт","Кто лучше","5G","Что мешает","5G RSRP","RSRP 2-й","Нет 5G","Мощность"};
    private static final String[] UNITS={" дБм"," дБ"," дБ"," Мбит/с"," Мбит/с","","",""," "," м"};
    /** From the best to the worst: at least this; the last colour is for what is below. */
    private static final double[][] STEPS={Quality.steps("LTE",Quality.LEVEL),Quality.steps("LTE",Quality.RSRQ),Quality.steps("LTE",Quality.NOISE),{100,50,20,5},{30,15,5,1},{12,9,6,3},{4,3,2,1},{24,17,10,5},{4,3,2,1},null};
    static final int[] COLORS=Quality.COLORS;
    private static final int[] NAMES={0xff29b6f6,0xffffa726,0xffab47bc,0xff66bb6a,0xffef5350,0xffffee58,0xff26a69a,0xffec407a,0xff8d6e63,0xff7e57c2,0xffd4e157,0xff78909c};
    static final int EMPTY=0xff8a8a8a;
    static final double LTE_TA=AndroidLteTa.METERS_PER_UNIT,GSM_TA=553.5;

    private List<Point> points=new ArrayList<>();
    private final Point[] last=new Point[2];
    static final int LIMIT=60000;
    List<Point> points() { return points; }
    void clear() { points=new ArrayList<>();last[0]=last[1]=null; }
    void before(List<Point> old) { old=new ArrayList<>(old);old.addAll(points);points=old; }

    /** One name for one network, whether the phone gave the name or the code; without commas for the file. */
    private static String operator(RadioState.Sim s) {
        if(s.plmn!=null)return s.plmn.replaceAll("[,\\s]+"," ").trim();
        if(s.networkCode==null)return "";
        String[] c=s.networkCode.trim().split("\\s+");
        return c.length==2&&c[0].matches("\\d{3}")&&c[1].matches("\\d{2,3}")?RadioState.operator(Integer.parseInt(c[0]),Integer.parseInt(c[1])):s.networkCode.replace(',',' ');
    }
    static Point of(RadioState.Sim s,int slot,long timeMs,double lat,double lon) {
        if(s.empty())return null;
        Point p=new Point();
        p.slot=slot;p.timeMs=timeMs;p.lat=lat;p.lon=lon;p.tech=s.tech;
        p.operator=operator(s);
        p.channel=s.earfcn;p.pci=s.pci;p.five=s.five;p.link=s.link;p.why=s.lte()?s.noFive:NrCheck.UNKNOWN;p.cut=s.cut;p.lack=s.lack;p.loop=s.loop;
        if(s.gsm()) {
            GsmView g=s.gsm;
            if(g!=null&&g.bcch>=0) { p.channel=g.bcch;p.pci=g.bsic>=0?g.bsic:NONE; }
            if(g!=null&&g.cid>=0) { p.cell=g.cid;if(g.lac>=0)p.area=g.lac; }
            else identity(p,s.cell,"LAC (\\d+) · CID (\\d+)",2,1);
            put(p,LEVEL,g!=null&&!Double.isNaN(g.rxlev)?g.rxlev:value(s.rxlev));
            put(p,SINR,g!=null&&!Double.isNaN(g.ci)?g.ci:value(s.ci));
            p.band=ExpertGsm.bandClass(p.channel).replace("M","");
            if(!p.band.matches("\\d+"))p.band="";else p.band="GSM"+p.band;
            double ta=g!=null&&g.ta>=0?g.ta:first(s.ta);put(p,DISTANCE,ta*GSM_TA);
        } else {
            if(s.lte()) {
                if(s.eci>0)p.cell=s.eci;
                p.area=s.tac;
                double[] by=s.band==NONE?RadioState.lteBand(s.earfcn):null;
                if(s.band!=NONE||by!=null)p.band="B"+(by==null?s.band:(int)by[0]);
                put(p,DISTANCE,ta(s)*LTE_TA);
                put(p,CQI,s.cqi==255?Double.NaN:value(s.cqi));put(p,RANK,value(s.ri));put(p,MCS,value(s.mcsDl));
                int n=0;for(RadioState.Carrier c:s.carriers)if(c.active)n++;
                if(n>0)put(p,CARRIERS,n);
            } else if(s.nr()) {
                RadioState.NrCell c=s.nr;
                if(c!=null) {
                    if(c.nci>=0)p.cell=c.nci;p.area=c.tac;
                    if(p.channel==NONE)p.channel=c.arfcn;if(p.pci==NONE)p.pci=c.pci;
                    if(c.band!=NONE)p.band="n"+c.band;
                } else identity(p,s.cell,"NCI (\\d+) · TAC (\\d+)",1,2);
            } else { identity(p,s.cell,"LAC (\\d+) · CID (\\d+)",2,1);int b=s.band!=NONE?s.band:UmtsView.band(s.earfcn);if(b!=NONE)p.band="B"+b; }
            // The floor of the scale: the cell was not measured.
            if(s.rsrp!=NONE&&s.rsrp>-140&&s.rsrp<0) { put(p,LEVEL,s.rsrp);put(p,QUALITY,value(s.rsrq));put(p,SINR,Math.abs(value(s.sinr))==255?Double.NaN:value(s.sinr)); }
        }
        if(s.dlMbps>=0)put(p,DL,s.dlMbps);
        if(s.ulMbps>=0)put(p,UL,s.ulMbps);
        return p;
    }
    private static void put(Point p,int i,double v) { p.v[i]=v; }
    private static double value(int v) { return v==NONE?Double.NaN:v; }
    /** Three sources of the modem, for the serving cell each: the MAC frame of every second, the reports of TA changes, the
     *  answer to the last access. The first stops when the base station no longer keeps the time of the phone. */
    static double ta(RadioState.Sim s) {
        if(s.emMacTa!=NONE&&s.emMacTa>=0)return s.emMacTa;
        if(s.ta!=null)return first(s.ta);
        return s.accessTa!=null&&s.pcellMs-s.accessTaAt<=10000?first(s.accessTa):Double.NaN;
    }
    private static double first(String ta) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(\\d+)").matcher(ta==null?"":ta);
        return m.find()?Integer.parseInt(m.group(1)):Double.NaN;
    }
    private static void identity(Point p,String text,String form,int cell,int area) {
        java.util.regex.Matcher m=java.util.regex.Pattern.compile(form).matcher(text==null?"":text);
        if(m.find()) { p.cell=Long.parseLong(m.group(cell));p.area=Integer.parseInt(m.group(area)); }
    }

    /** Keeps a point per second on the move; standing still in one cell, one every 10 s. True when it was kept. */
    boolean add(Point p) {
        Point o=last[p.slot];
        if(points.size()>=LIMIT)return false;
        if(o!=null&&p.timeMs-o.timeMs<10000&&p.timeMs>=o.timeMs&&MapGeo.metres(o.lat,o.lon,p.lat,p.lon)<5
            &&o.tech.equals(p.tech)&&o.channel==p.channel&&o.pci==p.pci&&o.cell==p.cell&&fiveKey(o).equals(fiveKey(p)))return false;
        last[p.slot]=p;points.add(p);
        return true;
    }

    static String name(Point p,int metric) {
        switch(metric) {
            case BAND:return p.band;
            case CHANNEL:return p.channel==NONE?"":""+p.channel;
            case PCI:return p.pci==NONE?"":p.tech.equals("2G")?"BSIC "+Integer.toString(p.pci,8):""+p.pci;
            case CELL:return p.cellName();
            case TECH:return p.tech;
            case FIVE:return p.five<0||p.five>=NrCheck.CODES?"":NrCheck.SHORT[p.five];
            case LIMIT_BY:return p.link<0||p.link>=LinkCheck.CODES?"":LinkCheck.SHORT[p.link];
            case WHY:return !p.tech.equals("LTE")?"":nsa(p)>=JOINED?"5G есть":p.why<0||p.why>=NrCheck.CAUSES?"":NrCheck.CAUSE_SHORT[p.why];
            default:return "";
        }
    }
    static boolean named(int metric) { return metric>=COUNT&&metric<FIVE_LEVEL||metric==WHY; }
    private static int scale(int metric) { return metric>=FIVE_LEVEL?LEVEL:metric; }
    static double value(Point p,int metric) {
        // 3G has no SINR: its own measure of the noise stands there, Ec/N0.
        if(metric==SINR&&p.tech.equals("3G")&&Double.isNaN(p.v[SINR]))return p.v[QUALITY];
        if(metric<COUNT)return p.v[metric];
        double best=Double.NaN;
        if(metric==POWER) { Leg q=five(p);int c=Math.max(p.cut,q==null?NONE:q.cut);return c<0?best:c; }
        for(Leg q:p.legs)if(q.five()==(metric==FIVE_LEVEL)&&!Double.isNaN(q.level)&&!(best>=q.level))best=q.level;
        return best;
    }
    static String text(Point p,int metric) {
        if(named(metric)) { String n=name(p,metric);return n.isEmpty()?"—":n; }
        double v=value(p,metric);if(metric==POWER)return Double.isNaN(v)?"—":String.format(Locale.ROOT,"%.0f %%",v);
        metric=scale(metric);
        return Double.isNaN(v)?"—":String.format(Locale.ROOT,metric==DL||metric==UL?"%.1f%s":"%.0f%s",v,UNITS[metric]).trim();
    }
    static int step(double v,int metric) {
        if(metric==DISTANCE)return v<500?0:v<1000?1:v<2000?2:v<5000?3:4;
        if(metric==POWER)return v<5?0:v<AT_LIMIT?1:v<50?2:v<80?3:4;
        double[] s=STEPS[scale(metric)];
        for(int i=0;i<s.length;i++)if(v>=s[i])return i;
        return s.length;
    }
    /** With the scale of the network of the point, as on its pages. */
    static int step(String tech,double v,int metric) { return metric==LEVEL||metric==QUALITY||metric==SINR?Quality.grade(tech,kind(tech,metric),v):step(v,metric); }
    private static int kind(String tech,int metric) { return metric==SINR&&tech.equals("3G")?QUALITY:metric; }
    /** Names get their colours in the order they were met, so the first twelve differ. */
    static final class Palette {
        private final Map<String,Integer> seen=new LinkedHashMap<>();
        private final int metric;
        Palette(int metric) { this.metric=metric; }
        int color(Point p) {
            if(!named(metric)) {
                double v=value(p,metric);
                if(Double.isNaN(v)) { empty=true;return EMPTY; }
                techs.add(p.tech.equals("2G")||p.tech.equals("3G")?p.tech:"4G");
                return COLORS[step(p.tech,v,metric)];
            }
            String n=name(p,metric);
            if(n.isEmpty()) { empty=true;return EMPTY; }
            Integer c=seen.get(n);
            if(c==null)seen.put(n,c=metric==FIVE?NrCheck.COLORS[p.five]:metric==LIMIT_BY?LinkCheck.COLORS[p.link]:metric==WHY?nsa(p)>=JOINED?0xff18c418:NrCheck.CAUSE_COLORS[p.why]:NAMES[seen.size()%NAMES.length]);
            return c;
        }
        /** The networks that were coloured, 4G (with 5G) first: 2G and 3G have steps of their own. */
        private final java.util.TreeSet<String> techs=new java.util.TreeSet<>(java.util.Collections.reverseOrder());
        private boolean empty;
        private boolean mixed() { return metric<=SINR&&techs.size()>1; }
        /** "4G / 3G", the order of the steps in the rows; empty when one scale serves all. */
        String nets() { return metric<=SINR&&(techs.size()>1||techs.size()==1&&!techs.contains("4G"))?String.join(" / ",techs):""; }
        LinkedHashMap<String,Integer> legend() {
            LinkedHashMap<String,Integer> l;
            if(mixed()) {
                l=new LinkedHashMap<>();
                int n=COLORS.length-1;
                for(int i=0;i<=n;i++) {
                    StringBuilder b=new StringBuilder(i<n?"≥ ":"< ");String sep="";
                    for(String t:techs) { b.append(sep).append(RadioState.mhz(Quality.steps(t,kind(t,metric))[Math.min(i,n-1)]));sep=" / "; }
                    l.put(b.toString(),COLORS[i]);
                }
            } else l=legend(techs.size()==1?techs.first():"LTE");
            if(empty&&!techs.isEmpty()||empty&&!seen.isEmpty())l.put("Нет данных",EMPTY);
            return l;
        }
        LinkedHashMap<String,Integer> legend(String tech) {
            LinkedHashMap<String,Integer> l=new LinkedHashMap<>();
            if(named(metric)) { l.putAll(seen);return l; }
            if(metric==DISTANCE) { String[] t={"< 500 м","< 1 км","< 2 км","< 5 км","≥ 5 км"};for(int i=0;i<5;i++)l.put(t[i],COLORS[i]);return l; }
            if(metric==POWER) { String[] t={"Хватает","5–19 % блоков","20–49 %","50–79 %","≥ 80 %"};for(int i=0;i<5;i++)l.put(t[i],COLORS[i]);return l; }
            int kind=scale(metric);
            double[] s=kind<=SINR?Quality.steps(tech,kind(tech,kind)):STEPS[kind];
            for(int i=0;i<s.length;i++)l.put("≥ "+RadioState.mhz(s[i]),COLORS[i]);
            if(metric!=RANK&&metric!=CARRIERS)l.put("< "+RadioState.mhz(s[s.length-1]),COLORS[s.length]);
            return l;
        }
    }

    /** The name of the measure in the network of the point. */
    private static String label(String tech,int i) {
        boolean two=tech.equals("2G"),three=tech.equals("3G");
        return i==LEVEL?"Уровень · "+(two?"RxLev":three?"RSCP":tech.equals("NR")?"SS-RSRP":"RSRP"):i==QUALITY?"Качество · "+(three?"Ec/N0":"RSRQ"):i==SINR?two?"C/I":"SINR":TITLES[i];
    }
    static String describe(Point p) {
        StringBuilder b=new StringBuilder(new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss",Locale.ROOT).format(new Date(p.timeMs)));
        b.append("\nSIM ").append(p.slot+1).append(p.operator.isEmpty()?"":" · "+p.operator).append(" · ").append(net(p));
        String five=nsaText(p);
        if(five!=null)b.append('\n').append(five).append(five(p)==null?"":"\n5G NSA · "+text(five(p))).append(nsa(p)==FAKE?"\nLTE":"\nЯкорь LTE");
        if(!p.band.isEmpty())b.append(" · ").append(p.band);
        if(p.channel!=NONE)b.append(p.tech.equals("2G")?"\nARFCN ":p.tech.equals("3G")?"\nUARFCN ":"\nКанал ").append(p.channel);
        if(p.pci!=NONE)b.append(p.tech.equals("2G")?" · ":p.tech.equals("3G")?" · PSC ":" · PCI ").append(name(p,PCI));
        if(p.cell>=0)b.append("\nСота ").append(p.cellName());
        if(p.area!=NONE)b.append(p.tech.equals("2G")||p.tech.equals("3G")?" · LAC ":" · TAC ").append(p.area);
        for(int i=0;i<COUNT;i++)if(!Double.isNaN(p.v[i]))b.append('\n').append(label(p.tech,i)).append(": ").append(text(p,i));
        for(Leg q:p.legs)if(!q.five())b.append("\nВторая несущая · ").append(text(q));
        if(p.five>0&&five==null)b.append("\nПроверка 5G: ").append(name(p,FIVE));
        if(powerText(p)!=null)b.append('\n').append(powerText(p));
        if(p.loop!=NONE)b.append("\nПоправка мощности от базовой: ").append(PowerNeed.loopText(p.loop));
        if(whyText(p)!=null)b.append('\n').append(whyText(p));
        if(p.link>=0)b.append("\nЧто мешает: ").append(p.link<=LinkCheck.FAIR?"ничего, условия — ":"").append(name(p,LIMIT_BY).toLowerCase(Locale.ROOT));
        if(p.speed>=0)b.append(String.format(Locale.ROOT,"\nДвижение %.0f км/ч",p.speed*3.6));
        return b.toString();
    }

    // ---------- file ----------
    static final String HEADER="time_ms,sim,tech,band,lat,lon,acc_m,speed_kmh,channel,pci_bsic,cell,tac_lac,level_dbm,rsrq_db,sinr_db,dl_mbps,ul_mbps,cqi,rank,mcs_dl,carriers,ta_m,operator,nr_check,link_check,legs,icon_5g,no_5g,ul_cut_pct,ul_lack_db,ul_loop_db";
    static String line(Point p) {
        StringBuilder b=new StringBuilder();
        b.append(p.timeMs).append(',').append(p.slot+1).append(',').append(p.tech).append(',').append(p.band)
            .append(String.format(Locale.ROOT,",%.6f,%.6f,",p.lat,p.lon)).append(p.acc<0?"":String.format(Locale.ROOT,"%.0f",p.acc)).append(',')
            .append(p.speed<0?"":String.format(Locale.ROOT,"%.1f",p.speed*3.6)).append(',').append(p.channel==NONE?"":p.channel+"").append(',')
            .append(p.pci==NONE?"":p.pci+"").append(',').append(p.cell<0?"":p.cell+"").append(',').append(p.area==NONE?"":p.area+"");
        for(double v:p.v)b.append(',').append(Double.isNaN(v)?"":String.format(Locale.ROOT,"%.1f",v));
        return b.append(',').append(p.operator).append(',').append(p.five<0?"":p.five+"").append(',').append(p.link<0?"":p.link+"").append(',').append(write(p.legs)).append(p.icon?",1,":",,").append(p.why<0?"":p.why+"").append(p.cut<0?",,":","+p.cut+","+p.lack).append(',').append(p.loop==NONE?"":""+p.loop).toString();
    }
    private static String cut(double v) { return Double.isNaN(v)?"":String.format(Locale.ROOT,"%.1f",v); }
    /** tech:band:channel:pci:level:sinr:dl:ul:answer of LinkCheck, then cut:lack when known; a carrier after a semicolon. */
    private static String write(List<Leg> l) {
        StringBuilder b=new StringBuilder();
        for(Leg q:l)b.append(b.length()==0?"":";").append(q.tech).append(':').append(q.band).append(':').append(q.channel==NONE?"":q.channel+"").append(':').append(q.pci==NONE?"":q.pci+"").append(':')
            .append(cut(q.level)).append(':').append(cut(q.sinr)).append(':').append(cut(q.dl)).append(':').append(cut(q.ul)).append(':').append(q.link<0?"":q.link+"").append(q.cut<0?"":":"+q.cut+":"+q.lack);
        return b.toString();
    }
    private static List<Leg> read(String s) {
        List<Leg> l=new ArrayList<>();
        if(!s.isEmpty())for(String one:s.split(";")) {
            String[] f=one.split(":",-1);
            if(f.length!=9&&f.length!=11)throw new NumberFormatException(one);
            Leg q=new Leg();q.tech=f[0];q.band=f[1];
            if(!f[2].isEmpty())q.channel=Integer.parseInt(f[2]);if(!f[3].isEmpty())q.pci=Integer.parseInt(f[3]);
            double[] v=new double[4];for(int i=0;i<4;i++)v[i]=f[4+i].isEmpty()?Double.NaN:Double.parseDouble(f[4+i]);
            q.level=v[0];q.sinr=v[1];q.dl=v[2];q.ul=v[3];if(!f[8].isEmpty())q.link=Integer.parseInt(f[8]);
            if(f.length==11) { q.cut=Integer.parseInt(f[9]);q.lack=Integer.parseInt(f[10]); }
            l.add(q);
        }
        return l;
    }
    /** null for a line cut by the end of the process. */
    static Point parse(String line) {
        String[] f=line.split(",",-1);
        if(f.length<12+COUNT||f.length>21+COUNT)return null;
        try {
            Point p=new Point();
            p.timeMs=Long.parseLong(f[0]);p.slot=Integer.parseInt(f[1])-1;p.tech=f[2];p.band=f[3];
            p.lat=Double.parseDouble(f[4]);p.lon=Double.parseDouble(f[5]);
            if(!f[6].isEmpty())p.acc=Float.parseFloat(f[6]);
            if(!f[7].isEmpty())p.speed=Float.parseFloat(f[7])/3.6f;
            p.channel=f[8].isEmpty()?NONE:Integer.parseInt(f[8]);p.pci=f[9].isEmpty()?NONE:Integer.parseInt(f[9]);
            p.cell=f[10].isEmpty()?-1:Long.parseLong(f[10]);p.area=f[11].isEmpty()?NONE:Integer.parseInt(f[11]);
            for(int i=0;i<COUNT;i++)if(!f[12+i].isEmpty())p.v[i]=Double.parseDouble(f[12+i]);
            if(f.length>12+COUNT)p.operator=f[12+COUNT];
            if(f.length>13+COUNT&&!f[13+COUNT].isEmpty())p.five=Integer.parseInt(f[13+COUNT]);
            if(f.length>14+COUNT&&!f[14+COUNT].isEmpty())p.link=Integer.parseInt(f[14+COUNT]);
            if(f.length>15+COUNT)p.legs=read(f[15+COUNT]);
            if(f.length>16+COUNT)p.icon=f[16+COUNT].equals("1");
            if(f.length>17+COUNT&&!f[17+COUNT].isEmpty())p.why=Integer.parseInt(f[17+COUNT]);
            if(f.length>19+COUNT&&!f[18+COUNT].isEmpty()) { p.cut=Integer.parseInt(f[18+COUNT]);p.lack=Integer.parseInt(f[19+COUNT]); }
            if(f.length>20+COUNT&&!f[20+COUNT].isEmpty())p.loop=Integer.parseInt(f[20+COUNT]);
            return p.slot==0||p.slot==1?p:null;
        } catch(NumberFormatException e) { return null; }
    }
    static List<Point> load(File f) throws IOException {
        List<Point> l=new ArrayList<>();
        if(!f.isFile())return l;
        try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))) {
            for(String s;(s=r.readLine())!=null&&l.size()<LIMIT;) { Point p=parse(s);if(p!=null)l.add(p); }
        }
        return l;
    }
    static void append(File f,List<Point> add) throws IOException {
        boolean fresh=!f.isFile();
        // A leading line break heals a line cut by the end of the process.
        try(Writer w=new OutputStreamWriter(new FileOutputStream(f,true),StandardCharsets.UTF_8)) {
            StringBuilder b=new StringBuilder(fresh?HEADER:"");
            for(Point p:add)b.append('\n').append(line(p));
            w.write(b.toString());
        }
    }

    // ---------- Google Earth and Google My Maps ----------
    /** Features of one import into Google My Maps, with a margin under its limit of 2000. */
    static final int MY_MAPS=1900;
    static List<Point> thin(List<Point> all,int most) {
        if(all.size()<=most)return all;
        List<Point> l=new ArrayList<>(most);
        for(int i=0;i<most;i++)l.add(all.get((int)((long)i*(all.size()-1)/Math.max(1,most-1))));
        return l;
    }
    static void kml(Writer w,List<Point> points,List<SiteBase.Sector> sectors,Collection<FaultLog.Fault> faults,int metric,int most) throws IOException {
        if(most>0) {
            sectors=sectors.subList(0,Math.min(sectors.size(),most/4));
            if(faults.size()>most/4)faults=new ArrayList<>(faults).subList(faults.size()-most/4,faults.size());
            points=thin(points,most-sectors.size()-faults.size());
        }
        Palette palette=new Palette(metric);
        Map<Integer,StringBuilder> folders=new LinkedHashMap<>();
        for(Point p:points) {
            int c=palette.color(p);
            StringBuilder b=folders.computeIfAbsent(c,k->new StringBuilder());
            b.append("<Placemark><name>").append(xml(text(p,metric))).append("</name><styleUrl>#c").append(hex(c)).append("</styleUrl><description>")
                .append(xml(describe(p))).append("</description><Point><coordinates>").append(String.format(Locale.ROOT,"%.6f,%.6f",p.lon,p.lat)).append("</coordinates></Point></Placemark>\n");
        }
        w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>Радиолаб · "+xml(TITLES[metric])+"</name>\n");
        for(int c:folders.keySet())w.write("<Style id=\"c"+hex(c)+"\"><IconStyle><color>"+abgr(c,255)+"</color><scale>0.6</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/shaded_dot.png</href></Icon></IconStyle><LabelStyle><scale>0</scale></LabelStyle></Style>\n");
        w.write("<Style id=\"s\"><LineStyle><color>ffddc513</color><width>2</width></LineStyle><PolyStyle><color>66ddc513</color></PolyStyle></Style>\n");
        Map<Integer,String> legend=new HashMap<>();
        for(Map.Entry<String,Integer> e:palette.legend().entrySet())legend.merge(e.getValue(),e.getKey(),(a,b)->a+", "+b);
        for(Map.Entry<Integer,StringBuilder> e:folders.entrySet())
            w.write("<Folder><name>"+xml(legend.getOrDefault(e.getKey(),"нет данных"))+"</name>\n"+e.getValue()+"</Folder>\n");
        if(!faults.isEmpty()) {
            for(int i=0;i<FaultLog.KINDS.length;i++)w.write("<Style id=\"f"+i+"\"><IconStyle><color>"+abgr(FaultLog.COLORS[i],255)+"</color><scale>1.2</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/caution.png</href></Icon></IconStyle></Style>\n");
            w.write("<Folder><name>Сбои</name>\n");
            for(FaultLog.Fault f:faults)if(!Double.isNaN(f.lat))w.write("<Placemark><name>"+xml(f.title)+"</name><styleUrl>#f"+f.kind+"</styleUrl><description>"+xml(f.text)+"</description>"
                +String.format(Locale.ROOT,"<Point><coordinates>%.6f,%.6f</coordinates></Point></Placemark>%n",f.lon,f.lat));
            w.write("</Folder>\n");
        }
        if(!sectors.isEmpty()) {
            w.write("<Folder><name>Площадки и сектора</name>\n");
            for(SiteBase.Sector s:sectors) {
                w.write("<Placemark><name>"+xml(MapDraw.title(s))+"</name><styleUrl>#s</styleUrl><description>"+xml(MapDraw.describe(s))+"</description>");
                if(Double.isNaN(s.azimuth))w.write(String.format(Locale.ROOT,"<Point><coordinates>%.6f,%.6f</coordinates></Point>",s.lon,s.lat));
                else {
                    w.write("<Polygon><outerBoundaryIs><LinearRing><coordinates>");
                    double half=MapDraw.beam(s)/2;
                    w.write(String.format(Locale.ROOT,"%.6f,%.6f ",s.lon,s.lat));
                    for(int i=0;i<=6;i++) { double[] q=MapGeo.away(s.lat,s.lon,s.azimuth-half+half*i/3,200);w.write(String.format(Locale.ROOT,"%.6f,%.6f ",q[1],q[0])); }
                    w.write(String.format(Locale.ROOT,"%.6f,%.6f</coordinates></LinearRing></outerBoundaryIs></Polygon>",s.lon,s.lat));
                }
                w.write("</Placemark>\n");
            }
            w.write("</Folder>\n");
        }
        w.write("</Document></kml>\n");
    }
    private static String hex(int c) { return String.format("%06x",c&0xffffff); }
    private static String abgr(int c,int a) { return String.format("%02x%02x%02x%02x",a,c&255,c>>8&255,c>>16&255); }
    static String xml(String s) { return s.replaceAll("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]","").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"); }
}
