package dev.hardscan.radio;

import java.util.*;

/**
 * Temperatures of the phone and its antennas, one page for every network. The processor comes from the thermal zones of
 * the kernel (root), the radio part from the modem, the battery and the throttling from Android. The zones are told
 * apart by their names alone, so all of them are listed too.
 */
final class Heat {
    static final String TITLE="Antennas & Temperature",KEY="heat";
    static final int CPU=0,GPU=1,MODEM=2,AMPLIFIER=3,CASE=4,KINDS=5;
    private static final int NONE=RadioState.NONE,PERIOD=3000,OLD=15000,KEEP=300000;
    private static final String[] THROTTLE={"нет","лёгкое","умеренное","сильное","критическое","аварийное","выключение"};
    private static final String[] NAMES={"Процессор","Графика","Модем (чип)","Усилители","Плата / корпус"};

    static final class Zone {
        final String name;final double celsius;
        /** Time of the reading; a sensor that sleeps keeps its last one. */
        long at;
        Zone(String name,double celsius) { this.name=name;this.celsius=celsius; }
    }
    static final class View {
        long nowMs;
        /** Hottest zone of each kind; NaN when there is none. */
        final double[] top=new double[KINDS];final long[] topAt=new long[KINDS];
        /** Radio part by the modem: LTE and 5G, with the time of the reading. */
        final int[] rf={NONE,NONE};final long[] rfAt=new long[2];
        double battery=Double.NaN,cpuMost=Double.NaN;
        int throttle=-1,rfMost=NONE;
        List<Zone> zones=Collections.emptyList();
        /** Processor, radio part of LTE and of 5G, battery. */
        final List<RadioState.Point> history=new ArrayList<>();
        View() { Arrays.fill(top,Double.NaN); }
        boolean fresh(int i) { return rf[i]!=NONE&&nowMs-rfAt[i]<=OLD; }
    }

    private static List<Zone> zones=Collections.emptyList();
    private static long zonesAt=-1,phoneAt=-1,pointAt=-1;
    private static double battery=Double.NaN,cpuMost=Double.NaN;
    private static int throttle=-1,rfMost=NONE;
    /** The hottest core changes with every task: the page shows the mean of the last three readings. */
    private static final double[] lastCpu={Double.NaN,Double.NaN,Double.NaN};private static long lastCpuAt=-1;
    private static double steadyCpu() { double s=0;int n=0;for(double x:lastCpu)if(!Double.isNaN(x)) { s+=x;n++; }return n==0?Double.NaN:s/n; }
    private static final int[] rf={NONE,NONE};
    private static final long[] rfAt=new long[2];
    private static final List<RadioState.Point> points=new ArrayList<>();
    private Heat() {}

    static synchronized void reset() {
        zones=Collections.emptyList();zonesAt=phoneAt=pointAt=-1;battery=cpuMost=Double.NaN;throttle=-1;rfMost=NONE;
        Arrays.fill(rf,NONE);points.clear();Arrays.fill(lastCpu,Double.NaN);
    }

    /** −1 for a zone of another part. */
    static int kind(String name) {
        String s=name.toLowerCase(Locale.ROOT);
        if(s.contains("cpu"))return CPU;
        if(s.contains("gpu"))return GPU;
        if(s.matches("md\\d.*|.*modem.*|mdm.*"))return MODEM;
        if(s.matches(".*(lte|nr|md|rf)_?pa.*|.*(^|[_-])pa([_-]|\\d|$).*"))return AMPLIFIER;
        if(s.matches(".*(skin|shell|board|quiet).*|ap_ntc.*"))return CASE;
        return -1;
    }
    /** "name value": thousandths of a degree, or whole degrees in some drivers. Null for an idle or broken sensor. */
    static Zone zone(String line) {
        int cut=line.lastIndexOf(' ');
        if(cut<=0||!line.substring(cut+1).matches("-?\\d{1,7}"))return null;
        int raw=Integer.parseInt(line.substring(cut+1));
        double v=Math.abs(raw)>=1000?raw/1000.:raw;
        return raw==0||v< -30||v>150?null:new Zone(line.substring(0,cut).trim(),v);
    }
    static double top(List<Zone> all,int kind) {
        double v=Double.NaN;
        for(Zone z:all)if(kind(z.name)==kind&&!(z.celsius<=v))v=z.celsius;
        return v;
    }

    /** A zone out of this reading stays in its place with the old value, so that the page does not jump. */
    private static List<Zone> held(List<Zone> all,long now) {
        List<Zone> out=new ArrayList<>();
        for(Zone z:all)z.at=now;
        List<Zone> left=new ArrayList<>(all);
        for(Zone old:zones) {
            Zone found=null;
            for(Zone z:left)if(z.name.equals(old.name)) { found=z;break; }
            if(found!=null) { left.remove(found);out.add(found); }
            else if(now>=old.at&&now-old.at<=KEEP)out.add(old);
        }
        out.addAll(left);
        return out;
    }
    static synchronized void zones(List<Zone> all,long now) {
        zones=held(all,now);zonesAt=now;
        double cpu=top(all,CPU);
        if(!Double.isNaN(cpu)) { if(now-lastCpuAt>4*PERIOD)Arrays.fill(lastCpu,Double.NaN);lastCpu[2]=lastCpu[1];lastCpu[1]=lastCpu[0];lastCpu[0]=cpu;lastCpuAt=now; }
        if(!Double.isNaN(cpu)&&!(cpu<=cpuMost))cpuMost=cpu;
        point(now);
    }
    static synchronized void radio(int which,int celsius,long at) {
        if(celsius==NONE||at<rfAt[which]&&rfAt[which]-at<KEEP)return;
        rf[which]=celsius;rfAt[which]=at;
        if(rfMost==NONE||celsius>rfMost)rfMost=celsius;
        point(at);
    }
    static synchronized void phone(double celsius,int status,long now) { battery=celsius;throttle=status;phoneAt=now;point(now); }

    private static double cpu(long now) { return zonesAt>=0&&Math.abs(now-zonesAt)<=OLD?steadyCpu():Double.NaN; }
    private static void point(long now) {
        // The modem and the sensors read the clock apart, so a reading may come a little before the last one.
        if(now<pointAt-KEEP)points.clear();
        else if(pointAt>=0&&now-pointAt<PERIOD)return;
        pointAt=now;
        RadioState.Point p=new RadioState.Point();
        p.ms=now;p.leg[0]=cpu(now);
        for(int i=0;i<2;i++)if(rf[i]!=NONE&&now-rfAt[i]<=OLD)p.leg[1+i]=rf[i];
        if(phoneAt>=0&&now-phoneAt<=OLD)p.leg[3]=battery;
        points.add(p);
        while(points.size()>1&&now-points.get(0).ms>KEEP)points.remove(0);
    }

    static synchronized View view(long now) {
        View v=new View();
        v.nowMs=now;
        if(zonesAt>=0&&now-zonesAt<=OLD) { v.zones=zones;for(int i=0;i<KINDS;i++) {
            for(Zone z:zones)if(kind(z.name)==i&&z.at>v.topAt[i])v.topAt[i]=z.at;
            for(Zone z:zones)if(kind(z.name)==i&&z.at==v.topAt[i]&&!(z.celsius<=v.top[i]))v.top[i]=z.celsius;
        } if(!Double.isNaN(v.top[CPU])&&!Double.isNaN(steadyCpu()))v.top[CPU]=steadyCpu(); }
        for(int i=0;i<2;i++)if(rf[i]!=NONE&&now-rfAt[i]<=KEEP) { v.rf[i]=rf[i];v.rfAt[i]=rfAt[i]; }
        if(phoneAt>=0&&now-phoneAt<=OLD) { v.battery=battery;v.throttle=throttle; }
        v.cpuMost=cpuMost;v.rfMost=rfMost;for(RadioState.Point q:points)if(q.ms<=now)v.history.add(q);
        return v;
    }

    // ---------- drawing ----------
    /** Limits only of the colours, they are not limits of the maker. */
    private static final int[] WARM_CHIP={65,80,95},WARM_RF={55,70,85},WARM_BODY={40,45,50};
    private static int color(double v,int[] at) { return v<at[0]?ExpertLte.GOOD:v<at[1]?ExpertLte.FAIR:v<at[2]?ExpertLte.WEAK:ExpertLte.BAD; }
    private static String degrees(double v) { return Math.round(v)+" °C"; }

    private static float title(GraphPainter p,String name,float w,float d,float y) { y=p.place("title",name,y);
        ExpertLte.text(p,d,name,w/2,y+24*d,17,false,ExpertLte.TEXT,GraphPainter.CENTER,w-12*d);
        return y+32*d;
    }
    private static float bar(GraphPainter p,String name,double part,String value,int color,float w,float d,float y) { y=p.place("bar",name.replace(" · Tx",""),y);
        ExpertLte.text(p,d,name,8*d,y+16*d,13,false,ExpertLte.DIM,GraphPainter.LEFT,.36f*w-12*d);
        ExpertLte.bar(p,d,.37f*w,y+3*d,.36f*w,17*d,(float)Math.max(0,Math.min(1,part)),color);
        ExpertLte.text(p,d,value,w-8*d,y+16*d,14,false,ExpertLte.TEXT,GraphPainter.RIGHT,.25f*w);
        return y+25*d;
    }
    private static float heat(GraphPainter p,String name,double v,String note,int[] warm,float w,float d,float y) {
        return Double.isNaN(v)?y:bar(p,name,(v-20)/80,degrees(v)+note,color(v,warm),w,d,y);
    }
    private static float line(GraphPainter p,String name,String value,int color,float w,float d,float y) { y=p.place("line",name,y);
        ExpertLte.text(p,d,name,8*d,y+15*d,13,false,ExpertLte.DIM,GraphPainter.LEFT,.55f*w);
        ExpertLte.text(p,d,value,w-8*d,y+15*d,14,false,color,GraphPainter.RIGHT,.4f*w);
        return y+22*d;
    }
    private static float antenna(GraphPainter p,String name,int rsrp,boolean sends,String power,float w,float d,float y) {
        return bar(p,name+(sends?" · Tx":""),(rsrp+130)/70.,rsrp+" dBm"+power,rsrp>=-90?ExpertLte.GOOD:rsrp>=-100?ExpertLte.FAIR:rsrp>=-110?ExpertLte.WEAK:ExpertLte.BAD,w,d,y);
    }

    /** A row for each measure, a column for each path that is on. */
    private static float paths(GraphPainter p,String name,String[] rows,int[][] v,float w,float d,float y) {
        boolean any=false;
        for(int[] a:v)for(int x:a)any|=x!=NONE;
        if(!any)return y;
        y=title(p,name,w,d,y);
        // The phone switches its third and fourth path off for seconds: their column stays.
        boolean[] shown=new boolean[4];
        for(int i=0;i<4;i++) { boolean on=false;for(int[] a:v)on|=a[i]!=NONE;shown[i]=p.keep(name+" Rx"+i,on); }
        for(int k=-1;k<rows.length;k++) {
            boolean row=k<0;
            if(k>=0)for(int x:v[k])row|=x!=NONE;
            if(!row)continue;
            y=p.place("table",k<0?"Rx":rows[k],y);
            if(k>=0)ExpertLte.text(p,d,rows[k],8*d,y+14*d,13,false,ExpertLte.DIM,GraphPainter.LEFT,.2f*w);
            for(int i=0;i<4;i++) {
                String t=k<0?"Rx"+i:v[k][i]==NONE?ExpertLte.NA:Integer.toString(v[k][i]);
                if(shown[i])ExpertLte.text(p,d,t,(.3f+.2f*i)*w,y+14*d,k<0?12:14,false,k<0?ExpertLte.DIM:ExpertLte.TEXT,GraphPainter.CENTER,.19f*w);
            }
            y+=20*d;
        }
        return y;
    }

    /** Only what is known takes a place. */
    static float draw(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen,float y) {
        if(snap==null)return y;
        IcdNative.Radio r=snap.sims[slot].icdRadio;
        NrNative.View five=snap.nrNative[slot];
        RadioState.Sim m=snap.sims[slot];
        if(snap.sims[slot].lte()&&r!=null&&r.txAntenna!=NONE&&r.txLevels!=null&&snap.nowMs-r.txAt<=30000) {
            y=title(p,"Антенны LTE",w,d,y);
            int best=NONE,worst=NONE;
            for(int i=0;i<r.txLevels.length;i++) {
                int v=r.txLevels[i];
                if(v==NONE)continue;
                y=antenna(p,"Антенна "+(i+1),v,i+1==r.txAntenna,"",w,d,y);
                if(best==NONE||v>best)best=v;
                if(worst==NONE||v<worst)worst=v;
            }
            if(best!=worst)y=line(p,"Разница антенн",best-worst+" dB",best-worst>=12?ExpertLte.WEAK:ExpertLte.TEXT,w,d,y);
            y=line(p,"Смен антенны передачи",Integer.toString(r.txMoves),ExpertLte.TEXT,w,d,y);
        }
        int[] two=m.gsm()&&m.gsm!=null?m.gsm.antennas:m.umts()&&m.umts!=null&&m.umts.antennas!=null?m.umts.antennas.rscp:null;
        if(two!=null) {
            y=title(p,m.gsm()?"Антенны 2G":"Антенны 3G",w,d,y);
            for(int i=0;i<2;i++)if(two[i]!=NONE)y=antenna(p,"Антенна "+(i+1),two[i],m.umts()&&i==0,"",w,d,y);
            if(two[0]!=NONE&&two[1]!=NONE)y=line(p,"Разница антенн",Math.abs(two[0]-two[1])+" dB",Math.abs(two[0]-two[1])>=12?ExpertLte.WEAK:ExpertLte.TEXT,w,d,y);
        } else if(!snap.androidOnly&&(m.gsm()||m.umts())) {
            ExpertLte.text(p,d,"Антенны: модем сообщает их во время звонка или передачи",w/2,y+18*d,11,false,ExpertLte.DIM,GraphPainter.CENTER,w-16*d);y+=22*d;
        }
        if(five!=null&&five.active&&five.detail!=null&&five.detail.antennas.length>0) {
            y=title(p,"Антенны 5G",w,d,y);
            for(NrDetail.Ant a:five.detail.antennas)
                y=antenna(p,"Антенна "+a.index,a.rsrp,a.power!=NONE&&a.power>-50,"",w,d,y);
            for(NrDetail.Ant a:five.detail.antennas)
                if(a.power!=NONE&&a.power>-50)y=line(p,"Мощность, антенна "+a.index,a.power+" dBm",ExpertLte.TEXT,w,d,y);
        }
        View h=snap.heat;
        if(h!=null) { y=temperatures(p,h,r,w,d,y);y=history(p,h,slot,w,d,y); }
        if(m.lte()&&r!=null)for(int cc=0;cc<3;cc++)if(r.paths[cc]!=null&&snap.nowMs-r.pathsAt[cc]<=(cc==0||m.carriers.size()>cc?15000:3000))
            y=paths(p,"Приём LTE · "+(cc==0?"PCell":"SCell "+cc),new String[]{"RSRP","RSSI","SINR","RSRQ"},r.paths[cc],w,d,y);
        if(five!=null&&five.active&&five.detail!=null)y=paths(p,"Приём 5G",new String[]{"RSRP","SNR","RSSI"},five.detail.paths,w,d,y);
        if(h!=null)y=sensors(p,h,w,d,y);
        return y;
    }
    private static float temperatures(GraphPainter p,View h,IcdNative.Radio r,float w,float d,float y) {
        y=title(p,"Температура",w,d,y);
        y=heat(p,NAMES[CPU],h.top[CPU],"",WARM_CHIP,w,d,y);
        for(int i=0;i<2;i++)if(h.rf[i]!=NONE)
            y=heat(p,i==0?"Радиочасть LTE":"Радиочасть 5G",h.rf[i],h.fresh(i)?"":" ↺"+(h.nowMs-h.rfAt[i])/1000+" с",WARM_RF,w,d,y);
        for(int k=GPU;k<KINDS;k++)y=heat(p,NAMES[k],h.top[k],h.nowMs-h.topAt[k]<=OLD?"":" ↺"+(h.nowMs-h.topAt[k])/1000+" с",k==CASE?WARM_BODY:k==AMPLIFIER?WARM_RF:WARM_CHIP,w,d,y);
        y=heat(p,"Батарея",h.battery,"",WARM_BODY,w,d,y);
        if(h.throttle>=0&&h.throttle<THROTTLE.length)
            y=line(p,"Замедление от нагрева",THROTTLE[h.throttle],h.throttle==0?ExpertLte.GOOD:h.throttle<3?ExpertLte.WEAK:ExpertLte.BAD,w,d,y);
        if(r!=null&&r.overheating!=null) {
            int[] o=r.overheating;
            y=line(p,"Отчёт сети о перегреве",o[1]+o[3]>0?"отправлен":o[0]+o[2]>0?"сеть ждёт":"не настроен",o[1]+o[3]>0?ExpertLte.WEAK:ExpertLte.TEXT,w,d,y);
        }
        if(!Double.isNaN(h.cpuMost))y=line(p,"Максимум процессора",degrees(h.cpuMost),ExpertLte.TEXT,w,d,y);
        if(h.rfMost!=NONE)y=line(p,"Максимум радиочасти",degrees(h.rfMost),ExpertLte.TEXT,w,d,y);
        return y;
    }
    /** The last five minutes: temperatures change slowly. */
    private static float history(GraphPainter p,View h,int slot,float w,float d,float y) {
        if(!h.zones.isEmpty()||h.history.size()>1) {
            RadioState.Snap own=new RadioState.Snap();
            own.nowMs=h.nowMs;own.androidOnly=true;own.history[slot].addAll(h.history);
            double[] scale={20,100};
            y=ExpertLte.plot(p,own,slot,w,d,y+230*d,y+4*d,KEEP/1000,new String[]{"Процессор","Радио LTE","Радио 5G","Батарея"},
                new int[]{0xffe34d51,0xff249dcc,0xffab6cd0,0xffffbc41},new double[][]{scale,scale,scale,scale},new double[]{40,60,80},(q,k)->q.leg[k]);
        }
        return y;
    }
    private static float sensors(GraphPainter p,View h,float w,float d,float y) {
        if(!h.zones.isEmpty()) {
            y=title(p,"Все датчики",w,d,y);
            for(int i=0;i<h.zones.size();i++) {
                Zone z=h.zones.get(i);
                float left=i%2*w/2;
                ExpertLte.text(p,d,z.name,left+8*d,y+12*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w/2-60*d);
                boolean live=h.nowMs-z.at<=OLD;
                ExpertLte.text(p,d,String.format(Locale.ROOT,"%.1f",z.celsius),left+w/2-10*d,y+12*d,11,false,live?ExpertLte.TEXT:ExpertLte.DIM,GraphPainter.RIGHT,40*d);
                if(i%2==1||i==h.zones.size()-1)y+=17*d;
            }
        }
        return y;
    }

    // ---------- journal ----------
    /** All the zones once in ten lines: they are many. */
    static String json(View v,boolean all) {
        StringBuilder b=new StringBuilder("{\"source\":\"android.thermal\"");
        String[] names={"cpu","gpu","modem","pa","board"};
        for(int i=0;i<KINDS;i++)if(!Double.isNaN(v.top[i]))b.append(",\"").append(names[i]).append("\":").append(v.top[i]);
        if(!Double.isNaN(v.battery))b.append(",\"battery\":").append(v.battery);
        if(v.throttle>=0)b.append(",\"throttling\":").append(v.throttle);
        if(all) {
            b.append(",\"zones\":[");
            for(int i=0;i<v.zones.size();i++)b.append(i>0?",":"").append("[\"").append(v.zones.get(i).name.replaceAll("[^A-Za-z0-9_.,: -]","")).append("\",").append(v.zones.get(i).celsius).append(']');
            b.append(']');
        }
        return b.append(",\"elapsedMs\":").append(v.nowMs).append("}\n").toString();
    }
}
