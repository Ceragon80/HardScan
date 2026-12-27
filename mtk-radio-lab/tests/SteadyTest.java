package dev.hardscan.radio;
import java.io.*;import java.util.*;

/** The places of the rows: a row that lost its reading stays with a dash, a new one moves the page once. */
public class SteadyTest {
    static class Ink implements GraphPainter {
        final Map<String,Float> at=new LinkedHashMap<>();
        public void rect(float l,float t,float r,float b,float radius,int argb) {}
        public void line(float a,float b,float c,float d,float w,int argb) {}
        public void polyline(float[] xy,int n,float w,int argb) {}
        public void polygon(float[] xy,int n,int argb) {}
        public float text(String s,float x,float y,float size,boolean bold,int argb,int align) { at.put(s,y);return s.length()*size/2; }
        public float measure(String s,float size,boolean bold) { return s.length()*size/2; }
    }
    static Ink ink;static Steady steady;static long now=1_000_000_000L;static float end;
    static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what+" "+ink.at); }
    static void row(GraphPainter p,float[] y,String name,String value) {
        y[0]=p.place("row",name,y[0]);
        p.text(name,0,y[0]+10,12,false,ExpertLte.DIM,0);p.text(value,50,y[0]+10,13,false,ExpertLte.TEXT,0);y[0]+=20;
    }
    static boolean hold;static int cell;
    static void page(String name,String... rows) {
        ink=new Ink();steady=steady==null?new Steady(ink):steady;steady.to=ink;
        steady.begin(name,400,1,now);if(!hold)steady.owner("P",""+cell++);float[] y={0};
        for(String r:rows)row(steady,y,r,"v"+r);
        end=steady.end(y[0]);
    }
    /** As many second carriers as the modem tells of, in the table and in the matrix, each in its place. */
    static void carriers() {
        Steady.clear();
        for(int n:new int[]{2,5,3}) {
            RadioState.Snap s=new RadioState.Snap();s.nowMs=10000;s.fromModem=true;RadioState.Sim m=s.sims[0];
            m.tech="LTE";m.earfcn=1300;m.pci=100;m.rsrp=-90;m.emPhy=new EmLteScan.Phy(1300,100,9900,n,0,0,0,0,0);
            for(int i=0;i<n;i++) { EmLteScan.Cc c=new EmLteScan.Cc();c.index=i;c.earfcn=1300+i;c.pci=100+i;c.at=c.dlAt=9900;c.bwMHz=10;m.emPhy.cc[i]=c; }
            for(String key:new String[]{"cells","ca_dl","data"}) {
                ink=new Ink();steady.to=ink;steady.begin("cc"+key,784,2,now);
                steady.end(ExpertLte.draw(steady,s,null,0,Arrays.asList(ExpertLte.KEYS).indexOf(key),784,2,1500));
                if(key.equals("data")) { for(int i=0;i<n;i++)check(ink.at.containsKey(Integer.toString(1300+i)),"data "+i);continue; }
                if(key.equals("cells")) {
                    float last=ink.at.get("P");
                    for(int i=1;i<5;i++) { String name="S"+i;Float y=ink.at.get(name);check(n==2&&i>1?y==null:y!=null&&y>last,n+" carriers, "+name);if(y!=null)last=y; }
                    for(int i=0;i<n;i++)check(ink.at.containsKey(Integer.toString(1300+i)),"channel "+i);
                    check(ink.at.get("N")>last,"neighbours below");
                } else {
                    check(ink.at.containsKey(n==2?"SCell":"SCell 1/2/3/4"),"columns of "+n);
                    for(int i=0;i<n;i++) { final String id=(1300+i)+" / "+(100+i);check(ink.at.keySet().stream().anyMatch(t->t.startsWith(id)),"matrix "+id); }
                }
            }
        }
        // All the second carriers have gone: the rate of the SIM belongs to the first one alone.
        RadioState.Snap s=new RadioState.Snap();s.nowMs=10000;s.fromModem=true;RadioState.Sim m=s.sims[0];m.tech="LTE";m.earfcn=1300;m.pci=100;m.rsrp=-90;m.dlMbps=77.25;m.ulMbps=3;
        int[] total={0};
        steady.to=new Ink() { public float text(String t,float x,float y,float size,boolean bold,int c,int align) { if(t.startsWith("77"))total[0]++;return super.text(t,x,y,size,bold,c,align); } };
        steady.begin("ccdata",784,2,now);steady.end(ExpertLte.draw(steady,s,null,0,Arrays.asList(ExpertLte.KEYS).indexOf("data"),784,2,1500));
        check(((Ink)steady.to).at.containsKey("D")&&total[0]<=2,"rate of the SIM shown "+total[0]+" times");
    }
    /** A reading that is not repeated stays with its age while the cell is the same. */
    static void held() {
        Steady.clear();hold=true;now=2_000_000_000L;
        page("h","one","two");now+=2000;page("h","one");check(ink.at.containsKey("vtwo"),"a gap of two seconds");
        now+=38000;page("h","one");check(ink.at.containsKey("vtwo ↺40с")&&!ink.at.containsKey("-"),"age");
        ink=new Ink();steady.to=ink;steady.begin("h",400,1,now);float[] y={0};row(steady,y,"one","n/a");row(steady,y,"two","- / -");steady.end(y[0]);
        check(ink.at.containsKey("vone")&&ink.at.containsKey("vtwo ↺40с"),"a dash in the row");
        now+=80000;page("h");check(ink.at.containsKey("vtwo ↺2м")&&ink.at.containsKey("vone ↺1м"),"minutes");
        now+=Steady.HOLD;page("h");check(!ink.at.containsKey("vone")&&ink.at.containsKey("-"),"too old");
        page("h","one");steady.begin("h",400,1,now);steady.owner("P","a");steady.end(0);
        page("h","one");
        ink=new Ink();steady.to=ink;steady.begin("h",400,1,now);steady.owner("P","b");steady.end(0);check(ink.at.containsKey("-")&&!ink.at.containsKey("vone"),"another cell");
        // The age it had already goes on.
        ink=new Ink();steady.to=ink;steady.begin("h",400,1,now);y[0]=0;row(steady,y,"one","7 dB ↺9с");steady.end(y[0]);now+=5000;page("h");check(ink.at.containsKey("7 dB ↺14с"),"age goes on");
        // Neighbours have their own order; a state is not a reading.
        for(String kind:new String[]{"cell N","row Статус"}) for(int k=0;k<2;k++) {
            ink=new Ink();steady.to=ink;steady.begin("n",400,1,now);y[0]=0;
            if(k==0) { y[0]=steady.place(kind.split(" ")[0],kind.split(" ")[1],0);steady.text("-90",50,y[0]+10,13,false,ExpertLte.TEXT,0);y[0]+=20; }
            steady.end(y[0]);check((k==0)==ink.at.containsKey("-90"),kind);
        }
        hold=false;now=1_000_000_000L;Steady.clear();
    }
    static Compact only;static float[] cy;
    static void put(String kind,String name,String... values) {
        cy[0]=only.place(kind,name,cy[0]);
        for(int i=0;i<values.length;i++)only.text(values[i],10*(i/2),cy[0]+10,12,false,i%2==0?ExpertLte.DIM:ExpertLte.TEXT,0);
        cy[0]+=20;
    }
    /** Only what has a reading. */
    static void compact() {
        ink=new Ink();only=new Compact(ink);cy=new float[1];only.begin(400,1);
        put("grid","top","top","-");put("title","Page","Page");put("row","a","a","-");put("row","b","b","5 dBm");
        put("title","Empty","Empty");put("legend","cap","cap");put("head","h","h");put("row","c","c","- / -");put("note","","why");
        put("title","Full","Full");put("grid","g","g","-","k","7");put("cell","E","x","-");
        float y=only.end(cy[0]);
        check(ink.at.containsKey("top")&&ink.at.get("b")==50&&!ink.at.containsKey("a"),"row of dashes");
        check(!ink.at.containsKey("Empty")&&!ink.at.containsKey("cap")&&!ink.at.containsKey("h")&&!ink.at.containsKey("c")&&!ink.at.containsKey("why"),"heading without rows");
        check(ink.at.get("Full")==70&&ink.at.get("k")==90&&!ink.at.containsKey("g")&&y==100,"dash among readings "+y);
        ink=new Ink();only=new Compact(ink);cy=new float[1];only.begin(400,1);put("title","Page","Page");put("row","a","a","-");only.end(cy[0]);
        check(ink.at.containsKey("Page")&&ink.at.containsKey("Данных пока нет"),"nothing");
    }
    public static void main(String[] a) throws Exception {
        held();
        page("p","one","two","three");check(ink.at.get("three")==50&&end==60,"as drawn");
        page("p","one","three");check(ink.at.get("three")==50&&ink.at.get("two")==30&&ink.at.get("-")==30&&!ink.at.containsKey("vtwo")&&end==60,"ghost in the middle");
        page("p","one");check(ink.at.get("three")==50&&end==60,"ghosts at the end");
        page("p","one","new","two","three");check(ink.at.get("three")==70,"a new row moves once");
        page("p","one","two","three");check(ink.at.get("three")==70&&ink.at.get("new")==30,"and stays");
        page("p");check(end==80&&ink.at.size()==5,"all gone");
        // The numbers of a cell do not make another row, and a repeated name is another one.
        check(Steady.plain("1300 / 101").equals(Steady.plain("6200 / 7")),"numbers");
        page("q","5 с 1300","x","x");page("q","5 с 6200","x");check(end==60,"same row");
        // A second carrier leaves after five minutes, on opening only.
        page("c","S1","sinr");now+=Steady.CARRIER+1;page("c","sinr");check(ink.at.get("sinr")==30,"open page keeps");
        page("p");page("c","sinr");check(ink.at.get("sinr")==10,"opened anew");
        // Between the starts; another version or a broken file is nothing.
        ByteArrayOutputStream b=new ByteArrayOutputStream();Steady.save(new DataOutputStream(b),340);check(!Steady.dirty,"saved");
        byte[] f=b.toByteArray();Steady.clear();
        Steady.load(new DataInputStream(new ByteArrayInputStream(f)),341,0);page("p","one");check(end==20,"another version");
        Steady.clear();Steady.load(new DataInputStream(new ByteArrayInputStream(f,0,f.length/2)),340,0);page("p","one");check(end==20,"broken");
        Steady.clear();Steady.load(new DataInputStream(new ByteArrayInputStream(f)),340,0);page("p","one","three");check(ink.at.get("three")==70&&ink.at.containsKey("two"),"loaded");
        String text=new String(f,"UTF-8");check(!text.contains("vone"),"no readings in the file");
        // Fields that were shown, and an old reading in grey.
        steady.begin("k",400,1,now);steady.owner("P","x");check(!steady.keep("a",false)&&steady.keep("a",true)&&steady.keep("a",false),"keep");
        float y=steady.place("line","r",0);steady.text("12 dB",0,10,12,false,ExpertLte.DIM,0);steady.end(y+20);
        ink=new Ink();steady.to=ink;steady.begin("k",400,1,now);steady.owner("P","x"+cell++);steady.end(0);check(ink.at.containsKey("-")&&!ink.at.containsKey("12 dB"),"old reading");
        compact();carriers();
        // Rows of a list of cells: none is left, and nothing stands under them.
        Steady.clear();page("list","one");
        for(int k=0;k<2;k++) {
            ink=new Ink();steady.to=ink;steady.begin("list",400,1,now);float[] q={0};row(steady,q,"one","1 dBm");
            if(k==0) { q[0]=steady.place("legend","Соседи",q[0]);steady.text("Соседи",0,q[0]+10,11,false,ExpertLte.DIM,0);q[0]+=20;row(steady,q,"1300 / 101","-90 dBm"); }
            end=steady.end(q[0]);
        }
        check(end==20&&!ink.at.containsKey("Соседи")&&!ink.at.containsKey("-"),"empty list "+end);
        System.out.println("SteadyTest OK");
    }
}
