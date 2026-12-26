package dev.hardscan.radio;

import java.util.*;

/** The ribbon and the marks of a chart, the read-out, the light colours, one scale of quality, the line of the shade and the signals. */
public final class DesignTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static RadioState.Point at(long ms,int net,int channel,int pci,int rsrp) {
        RadioState.Point p=new RadioState.Point();p.ms=ms;p.net=(byte)net;p.channel=channel;p.pci=pci;p.rf[0]=rsrp;return p;
    }
    private static LteEvents.Event event(long at,String name,String detail) { return new LteEvents.Event(at,name,"",detail); }
    private static String text(List<Timeline.Mark> l) { StringBuilder b=new StringBuilder();for(Timeline.Mark m:l)b.append(m.at/1000).append(m.text).append(' ');return b.toString().trim(); }

    public static void main(String[] a) {
        marks();hand();past();legend();pane();edges();look();quality();alerts();screens();
        System.out.println("DesignTest OK");
    }

    private static void marks() {
        List<RadioState.Point> l=new ArrayList<>();
        for(int s=0;s<60;s++) {
            int net=s<10?Timeline.G4:s<20?Timeline.REAL:s==20?Timeline.G4:s<30?Timeline.JOINED:s<45?Timeline.G4:s<50?Timeline.G2:Timeline.G4;
            l.add(at(s*1000,net,net==Timeline.G2?50:1300,net==Timeline.G2?8:s<5?1:s<15?2:3,-90));
        }
        List<LteEvents.Event> e=Arrays.asList(event(44000,"LTE_Radio_Link_Failure","T310"),event(43000,"LTE_Radio_Link_Failure","T310"),event(14600,"LTE_Handover_Complete",""));
        // The absence of one second is a handover of the anchor; 5G that has gone is marked where it went.
        check(text(Timeline.marks(l,e)).equals("5сота 10+5G 15HO 30−5G 43обрыв 45→2G 50→4G"),text(Timeline.marks(l,e)));
        check(Timeline.marks(new ArrayList<>(),e).isEmpty(),"no points, no marks");
        check(!Timeline.known(Arrays.asList(new RadioState.Point())),"a chart without a network has no ribbon");
        l.clear();for(int s=0;s<12;s++)l.add(at(s*1000,Timeline.G4,1300,1,s<8?-90:-84));
        ExpertLte.Sample v=(q,k)->q.rf[0];
        check(Timeline.trend(l,11000,v,0,3)==1&&Timeline.trend(l,7000,v,0,3)==0&&Timeline.trend(l,11000,(q,k)->-q.rf[0],0,3)==-1,"trend");
        check(Timeline.trend(l,60000,v,0,3)==0,"old points say nothing");
    }

    private static void hand() {
        ChartHand.Area c=new ChartHand.Area(10,0,610,100,100000,60,true);
        check(c.time(610)==100000&&c.time(10)==40000&&c.time(-50)==40000&&Math.abs(c.x(70000)-310)<.01,"axis");
        ChartHand.at=-1;ChartHand.tap(c,310,20);check(ChartHand.at==70000,"read");
        ChartHand.tap(c,400,20);check(ChartHand.at==79000,"moved");ChartHand.tap(c,410,20);check(ChartHand.at==-1,"away");
        check(ChartHand.spread(60,1)==60&&ChartHand.spread(60,2)==30&&ChartHand.spread(60,.5f)==120&&ChartHand.spread(60,.01f)==300&&ChartHand.spread(300,20)==30,"spread");
    }

    /** The slider: the same second right of it, the whole record left of it. */
    private static void past() {
        ChartHand.Area c=new ChartHand.Area(0,0,600,100,1000000,60,true).split(.5f,100000);
        // Right: 10 px a second. Left: 870 s on 300 px.
        check(c.pressed()&&c.cut==300&&c.mid==970000&&c.from==100000,"fields");
        check(c.x(1000000)==600&&c.x(985000)==450&&c.x(970000)==300&&c.x(100000)==0&&Math.abs(c.x(535000)-150)<.1,"both scales meet at the slider");
        for(float x:new float[]{0,40,150,299,300,301,450,600})check(Math.abs(c.x(c.time(x))-x)<.2,"there and back "+x);
        check(c.shows(100000)&&!c.shows(99000)&&!c.shows(1000001),"what is on the chart");
        // A short record is not stretched: it runs through the slider as if there were none.
        c=new ChartHand.Area(0,0,600,100,1000000,60,true).split(.5f,980000);
        check(!c.pressed()&&c.x(960000)==200&&c.x(940000)==0,"short record");
        ChartHand.slide(c,120);check(Math.abs(ChartHand.split-.2f)<.001,"slides");ChartHand.slide(c,-50);check(ChartHand.split==0,"left end");
        ChartHand.slide(c,900);check(ChartHand.split==ChartHand.SPLIT_MOST,"right end");ChartHand.split=.3f;
        c=new ChartHand.Area(0,0,600,100,1000000,60,true).split(0,100000);check(c.cut==0&&c.x(940000)==0&&!c.shows(900000),"no left field");
        List<RadioState.Point> l=new ArrayList<>();
        for(int i=0;i<20000;i++) { l.add(at(i*1000,Timeline.G4,1,1,-90));RadioState.trim(l); }
        check(l.size()<=RadioState.HISTORY&&l.get(0).ms==0&&l.get(l.size()-1).ms==19999000,"the whole record is kept "+l.size());
        // The pressed part is one filled field, however long the record: its steps are not taken for gaps.
        for(RadioState.Point q:l) { q.rank[0]=60;q.rank[1]=40;q.lte=true; }
        RadioState.Snap s=new RadioState.Snap();s.nowMs=19999000;s.fromModem=true;s.sims[0].tech="LTE";s.history[0].addAll(l);
        int[] fills={0};Ink p=new Ink() { public void polygon(float[] a,int n,int k) { fills[0]++;check(a[0]>=7.9f&&a[0]<=121&&a[2*n-6]>=118,"without holes "+a[0]+" "+a[2*n-6]); } };p.w=392;p.h=800;
        ExpertLte.draw(p,s,null,0,5,392,1,800);check(fills[0]==4,"two fields of two parts "+fills[0]);
        long most=0;for(int i=1;i<l.size();i++) { long gap=l.get(i).ms-l.get(i-1).ms;most=Math.max(most,gap);check(l.get(i).ms<19999000-590000||gap==1000,"the last minutes are full"); }
        check(most<=3*20000000L/RadioState.HISTORY_OLD,"evenly thinned "+most);
        check(ExpertLte.ago(45).equals("45 с")&&ExpertLte.ago(600).equals("10 мин")&&ExpertLte.ago(5400).equals("1 ч 30 мин")&&ExpertLte.ago(65).equals("65 с"),"ago");
    }
    /** A line switched off by its name: grey in the legend, gone from the chart, its neighbours as they were. */
    private static void legend() {
        RadioState.Snap s=new RadioState.Snap();s.nowMs=30000;s.fromModem=true;s.sims[0].tech="LTE";
        for(int i=0;i<=30;i++) { RadioState.Point q=at(i*1000,Timeline.G4,1,1,-90);q.lte=true;q.rank[0]=70;q.rank[1]=30;s.history[0].add(q); }
        int[] drawn={0};float[] top={0};Map<String,float[]> names=new LinkedHashMap<>();
        class Page extends Ink {
            public void polygon(float[] a,int n,int k) { drawn[0]++; }
            public void polyline(float[] a,int n,float w,int k) { drawn[0]++; }
            public void legend(String k,float l,float t,float r,float b) { names.put(k,new float[]{l,t,r,b}); }
        }
        Page p=new Page();p.w=392;p.h=800;ExpertLte.draw(p,s,null,0,5,392,1,800);
        check(drawn[0]==2&&names.size()==4,"two parts, four names "+drawn[0]+" "+names.keySet());
        String key=names.keySet().iterator().next();
        ChartHand.toggle(key);drawn[0]=0;p.all.setLength(0);ExpertLte.draw(p,s,null,0,5,392,1,800);
        check(drawn[0]==1&&p.all.indexOf("Rank1 Usage · 70 %")>=0,"off, but its figure stays");
        for(String k:names.keySet())ChartHand.hidden.add(k);
        drawn[0]=0;ExpertLte.draw(p,s,null,0,5,392,1,800);check(drawn[0]==0&&p.all.indexOf("Все линии выключены")>=0,"all off");
        ChartHand.hidden.clear();
        // Another chart has its own switches; the digits follow the lines that are left.
        names.clear();drawn[0]=0;ExpertLte.draw(p,s,null,0,0,392,1,800);
        check(drawn[0]==1&&names.size()==7&&!names.containsKey(key),"levels "+drawn[0]+names.keySet());
        for(int k=0;k<4;k++)ChartHand.hidden.add(new ArrayList<>(names.keySet()).get(k));
        p.all.setLength(0);ExpertLte.draw(p,s,null,0,0,392,1,800);
        check(p.all.indexOf("\n-100\n")<0&&p.all.indexOf("\n20\n")>=0,"digits of SINR "+p.all);
        ChartHand.hidden.clear();
        check(Arrays.equals(ExpertLte.digits(new double[]{-20,35}),new double[]{-10,0,10,20,30})&&Arrays.equals(ExpertLte.digits(new double[]{0,7}),new double[]{2,4,6}),"round figures "+Arrays.toString(ExpertLte.digits(new double[]{0,7})));
    }
    /** No line is cut by the edge of the glass, and the lines below a chart have their room. */
    private static void edges() {
        List<float[]> l=new ArrayList<>();for(int i=0;i<10;i++) { l.add(new float[]{i*20+3,i*20+15});l.add(new float[]{i*20,i*20+18}); }
        check(PageEdge.lower(110,l,64)==100&&PageEdge.lower(119,l,64)==119&&PageEdge.upper(110,l,64)==118&&PageEdge.upper(100,l,64)==100,"whole rows");
        check(PageEdge.lower(110,Arrays.asList(new float[]{0,300}),64)==110,"what is higher than a line is cut as before");
        check(PageEdge.give(800,746,357,150)==54&&PageEdge.give(700,746,357,150)==0&&PageEdge.give(1200,746,357,150)==0&&PageEdge.give(800,0,357,150)==0,"the chart gives way");
        RadioState.Snap s=snap(30000,NrCheck.MOST,null);s.fromModem=true;
        for(int i=0;i<=30;i++)s.history[0].add(at(i*1000,Timeline.G4,1300,1,-90));
        RadioState.Sim m=s.sims[0];m.icdRadio=new IcdNative.Radio();m.icdRadio.awake=40;m.icdRadio.awakeAt=30000;m.icdRadio.temperature=41;m.icdRadio.temperatureAt=30000;
        float[] give={0},tall={0};
        class Page extends Ink { public float give() { return give[0]; } public void chart(ChartHand.Area a) { tall[0]=a.bottom-a.top; } }
        for(int page:new int[]{0,3,5,9,10})for(int port:new int[]{640,746,860}) {
            Page p=new Page();p.w=392;p.h=3000;give[0]=0;
            float h=ExpertLte.draw(p,s,null,0,page,392,1,port);
            give[0]=PageEdge.give(h,port,tall[0],ExpertLte.LEAST);
            float h2=ExpertLte.draw(p,s,null,0,page,392,1,port);
            check(give[0]==0||h2<=port+.5f&&tall[0]>=ExpertLte.LEAST,"page "+page+" on "+port+": "+h+" → "+h2);
            if(page==10&&port>=746)check(h>port&&give[0]>0,"the rows below the chart fit "+h);
        }
    }
    private static void pane() {
        List<RadioState.Point> l=new ArrayList<>();
        for(int i=0;i<20;i++) { RadioState.Point q=at(i*1000,Timeline.G4,1,1,-90);q.rank[0]=i%2==0?100:0;q.rank[1]=100-q.rank[0];l.add(q); }
        ExpertLte.Sample v=(q,k)->q.rank[k];
        ChartPane c=new ChartPane(0,0,100,100,5000,15000,5000);
        check(c.average(l,v,0)>=45&&c.average(l,v,0)<=55&&Double.isNaN(c.average(new ArrayList<>(),v,0)),"mean");
        check(c.samples(l,v,2,0).size()==20&&Math.abs(c.samples(l,v,2,2000).get(3)[1]-50)<.01,"steps");
        float[] box={1e9f,-1e9f,1e9f,-1e9f,0};
        GraphPainter p=new Ink() {
            private void in(float[] a,int n) { box[4]++;for(int i=0;i<n;i++) { box[0]=Math.min(box[0],a[2*i]);box[1]=Math.max(box[1],a[2*i]);box[2]=Math.min(box[2],a[2*i+1]);box[3]=Math.max(box[3],a[2*i+1]); } }
            public void polyline(float[] a,int n,float w,int k) { in(a,n); }
            public void polygon(float[] a,int n,int k) { in(a,n); }
        };
        c.curve(p,c.samples(l,v,2,0),0,0,100,0,1,1);
        check(box[4]==1&&box[0]==0&&box[1]==100&&box[2]>=-.01&&box[3]<=100.01,"the curve stays within its readings "+Arrays.toString(box));
        box[4]=0;c.stack(p,c.samples(l,v,2,0),2,100,0,new int[]{1,2});
        check(box[4]==2&&box[0]==0&&box[1]==100&&box[2]>=-.01&&box[3]<=100.01,"parts "+Arrays.toString(box));
        l.subList(6,14).clear();box[4]=0;c.curve(p,c.samples(l,v,2,0),0,0,100,0,1,1);check(box[4]>=1&&box[1]<=100&&box[0]>=0,"a gap is not joined "+Arrays.toString(box));
    }

    private static double shine(int c) { return .299*(c>>16&255)+.587*(c>>8&255)+.114*(c&255); }
    private static void look() {
        int[] colors={ExpertLte.BG,ExpertLte.CARD,ExpertLte.TEXT,ExpertLte.DIM,Quality.GOOD};
        for(int c:colors)check(Look.fill(c)==c&&Look.ink(c)==c,"the dark look is as it was");
        Look.light=true;
        try {
            check(shine(Look.fill(ExpertLte.BG))>235&&shine(Look.fill(ExpertLte.CARD))>200&&shine(Look.fill(ExpertLte.CARD))<shine(Look.fill(ExpertLte.BG)),"light page");
            check(shine(Look.ink(ExpertLte.TEXT))<40&&shine(Look.ink(ExpertLte.DIM))<90,"dark letters");
            for(int c:Quality.COLORS)check(Look.fill(c)==c,"a fill keeps its colour");
            for(int c:new int[]{Quality.GOOD,0xffffbc41,0xffe6cf3f,0xff53bfe3,0xffab6cd0})check(shine(Look.ink(c))<165,"seen on white "+Integer.toHexString(Look.ink(c)));
            check((Look.fill(0x90ffffff)>>>24)==0x90,"transparency stays");
        } finally { Look.light=false; }
    }

    private static void quality() {
        check(Quality.grade("LTE",Quality.LEVEL,-90)==1&&Quality.grade("2G",Quality.LEVEL,-90)==2&&Quality.grade("LTE",Quality.LEVEL,Double.NaN)==-1&&Quality.grade("5G",Quality.NOISE,-3)==4,"steps");
        // The page and the map have one colour for one reading.
        for(int v=-130;v<-60;v++) {
            DriveLog.Point p=new DriveLog.Point();p.tech="LTE";p.v[DriveLog.LEVEL]=v;
            check(new DriveLog.Palette(DriveLog.LEVEL).color(p)==ExpertLte.level("RSRP",v+" dBm"),"map "+v);
        }
        DriveLog.Palette two=new DriveLog.Palette(DriveLog.LEVEL);
        DriveLog.Point g=new DriveLog.Point();g.tech="2G";g.v[DriveLog.LEVEL]=-75;
        check(two.color(g)==Quality.GOOD&&two.legend().containsKey("≥ -80")&&!two.legend().containsKey("≥ -85"),"2G alone has its own legend");
    }

    private static RadioState.Snap snap(long now,int five,String rrc,LteEvents.Event... e) {
        RadioState.Snap s=new RadioState.Snap();s.nowMs=now;s.dataSlot=0;
        RadioState.Sim m=s.sims[0];m.tech="LTE";m.band=3;m.rsrp=-88;m.sinr=9;m.five=five;m.rrc=rrc;m.earfcn=1300;m.pci=1;
        s.expertEvents=events(e);
        return s;
    }
    private static ExpertLteEvents events(LteEvents.Event... e) {
        LteEvents l=new LteEvents();
        for(LteEvents.Event x:e)l.add(x.at,0,x.name,x.detail);
        try {
            java.lang.reflect.Constructor<ExpertLteEvents> make=ExpertLteEvents.class.getDeclaredConstructor(L1CellScan.class,long.class);make.setAccessible(true);
            java.lang.reflect.Field list=ExpertLteEvents.class.getDeclaredField("events");list.setAccessible(true);
            ExpertLteEvents x=make.newInstance(null,0L);
            list.set(x,Arrays.asList(l.of(0),l.of(1)));
            return x;
        } catch(ReflectiveOperationException e1) { throw new AssertionError(e1); }
    }
    private static RadioState.Snap low(long now) { RadioState.Snap s=snap(now,NrCheck.NO,null);s.sims[0]=new RadioState.Sim();s.sims[0].tech="2G";return s; }

    private static void alerts() {
        String on="соединение";
        Alerts x=new Alerts();
        LteEvents.Event before=event(500,"LTE_Radio_Link_Failure","T310"),drop=event(30000,"LTE_Radio_Link_Failure","T310");
        check(x.update(snap(1000,NrCheck.MOST,on,before))==Alerts.NONE,"what was before the start is silent");
        for(int t=2;t<10;t++)check(x.update(snap(t*1000,t==5?NrCheck.NO:NrCheck.MOST,on,before))==Alerts.NONE,"a handover");
        int got=0;for(int t=10;t<20;t++)if(x.update(snap(t*1000,NrCheck.NO,on))==Alerts.NO_FIVE)got++;
        check(got==1,"5G lost once: "+got);
        for(int t=20;t<24;t++)check(x.update(snap(t*1000,NrCheck.MOST,on))==Alerts.NONE,"back");
        for(int t=24;t<30;t++)check(x.update(snap(t*1000,NrCheck.NO,"ожидание"))==Alerts.NONE,"the end of the traffic is no loss");
        check(x.update(snap(31000,NrCheck.NO,on,drop))==Alerts.DROP&&x.update(snap(32000,NrCheck.NO,on,drop))==Alerts.NONE,"a drop once");
        got=0;for(int t=33;t<40;t++)if(x.update(low(t*1000))==Alerts.TO_2G)got++;
        check(got==1,"2G once: "+got);
        x=new Alerts();for(int t=1;t<9;t++)check(x.update(low(t*1000))==Alerts.NONE,"started in 2G");
    }

    private static class Ink implements GraphPainter {
        final StringBuilder all=new StringBuilder();float w,h,most;
        public void rect(float l,float t,float r,float b,float q,int c) {}
        public void line(float a,float b,float c,float d,float w,int k) {}
        public void polyline(float[] p,int n,float w,int c) {}
        public void polygon(float[] p,int n,int c) {}
        public float measure(String s,float size,boolean bold) { return s.length()*size*.56f; }
        public float text(String s,float x,float y,float size,boolean bold,int c,int align) {
            float n=measure(s,size,bold),l=align==CENTER?x-n/2:align==RIGHT?x-n:x;
            check(l>=-1&&l+n<=w+1&&y-size*.8f>=-1&&y<=h+1,"«"+s+"» is cut: "+l+"…"+(l+n)+" of "+w+", "+y+" of "+h);
            all.append(s).append('\n');return n;
        }
    }
    private static void screens() {
        RadioState.Snap s=snap(5000,NrCheck.MOST,null);
        check(DriveScreen.line(s,0).equals("4G B3 · −88 дБм · SINR 9 · 5G передаёт"),DriveScreen.line(s,0));
        check(DriveScreen.line(s,1).equals("нет сети"),"empty SIM");
        s.sims[0].five=NrCheck.IDLE;check(DriveScreen.line(s,0).endsWith("5G без данных"),"idle leg");
        for(float[] z:new float[][]{{320,560},{392,850},{850,392},{640,320}})for(int i=0;i<3;i++) {
            Ink p=new Ink();p.w=z[0];p.h=z[1];
            DriveScreen.draw(p,i==2?null:s,i,"≈ Площадка 1 · сектор 2 · азимут 120° · 1,2 км\nдлинный адрес площадки, улица и дом 10",true,z[0],z[1],1);
            check(i>0||p.all.indexOf("−88")>=0&&p.all.indexOf("4G + 5G без данных")>=0&&p.all.indexOf("Площадка 1")>=0,p.all.toString());
        }
    }
}
