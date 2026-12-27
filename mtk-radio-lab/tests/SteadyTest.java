package dev.hardscan.radio;
import java.io.*;import java.util.*;

/** The places of the rows: a row that lost its reading stays with a dash, a new one moves the page once. */
public class SteadyTest {
    static final class Ink implements GraphPainter {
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
    static void page(String name,String... rows) {
        ink=new Ink();steady=steady==null?new Steady(ink):steady;steady.to=ink;
        steady.begin(name,400,1,now);float[] y={0};
        for(String r:rows)row(steady,y,r,"v"+r);
        end=steady.end(y[0]);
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
        Steady.clear();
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
        steady.begin("k",400,1,now);check(!steady.keep("a",false)&&steady.keep("a",true)&&steady.keep("a",false),"keep");
        float y=steady.place("row","r",0);steady.text("12 dB",0,10,12,false,ExpertLte.DIM,0);steady.end(y+20);
        ink=new Ink();steady.to=ink;steady.begin("k",400,1,now);steady.end(0);check(ink.at.containsKey("-")&&!ink.at.containsKey("12 dB"),"old reading");
        compact();
        System.out.println("SteadyTest OK");
    }
}
