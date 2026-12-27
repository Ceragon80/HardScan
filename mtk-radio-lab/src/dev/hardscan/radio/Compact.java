package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The other way to show a page: only what has a reading. A row of dashes takes no room, a heading without rows goes with them, a dash
 * among readings is left out with its name. The rows below move up, so this page does move. The opposite of Steady.
 */
final class Compact implements GraphPainter {
    private static final class Word { String text;float x;int color;Runnable draw; }
    private static final class Block { String kind,label;float from;boolean solid;final List<Object> ink=new ArrayList<>(); }
    private final GraphPainter to;
    private final List<Block> waiting=new ArrayList<>();
    private Block open;private boolean titled,any;private float w,d;

    Compact(GraphPainter to) { this.to=to; }
    void begin(float w,float d) { waiting.clear();open=null;titled=any=false;this.w=w;this.d=d; }
    void drop() { waiting.clear();open=null; }

    @Override public float place(String kind,String label,float y) {
        // The card on top of the page keeps its height.
        if(!titled&&open==null&&!kind.equals("title"))return y;
        y=close(y);
        if(kind.equals("gap"))return y;
        if(kind.equals("title"))y=back("",y);else if(caption(kind))y=back(kind,y);
        open=new Block();open.kind=kind;open.label=label;open.from=y;open.solid=kind.equals("chart")||kind.equals("card");
        return y;
    }
    float end(float y) {
        y=back("",close(y));
        if(titled&&!any) { to.text("Данных пока нет",w/2,y+24*d,13*d,false,ExpertLte.DIM,CENTER);y+=40*d; }
        return y;
    }
    private static boolean caption(String kind) { return kind.equals("head")||kind.equals("legend"); }
    /** Headings without rows: all of them, or for the next caption those of its rank. */
    private float back(String kind,float y) {
        while(!waiting.isEmpty()) {
            Block last=waiting.get(waiting.size()-1);
            if(!kind.isEmpty()&&last.kind.equals("title"))break;
            // The names of the columns stand under the caption of the table.
            if(kind.equals("head")&&last.kind.equals("legend"))break;
            y=last.from;waiting.remove(waiting.size()-1);
        }
        return y;
    }
    private float close(float y) {
        Block b=open;open=null;
        if(b==null)return y;
        int texts=0;boolean dash=false,reading=false;Set<Float> none=new HashSet<>();
        for(Object o:b.ink)if(o instanceof Word) {
            Word t=(Word)o;texts++;
            if(empty(t.text)) { dash=true;none.add(t.x); }
            else if(!label(b,t))reading=true;
        }
        boolean title=b.kind.equals("title");
        if(title&&!titled) { titled=true;paint(b,none);any|=texts>1||b.solid;return y; }
        if(title&&texts<2&&!b.solid||caption(b.kind)) { waiting.add(b);return y; }
        if(b.kind.equals("note")) { if(!waiting.isEmpty())return b.from; }
        else if(!b.solid&&!title&&dash&&!reading)return b.from;
        for(Block x:waiting)paint(x,new HashSet<>());
        waiting.clear();any=true;paint(b,none);
        return y;
    }
    private static boolean empty(String s) { return s.isEmpty()||s.replace("n/a","").replaceAll("[-—–x×/·:()\\s]","").isEmpty(); }
    private static boolean label(Block b,Word t) {
        return t.text.equals(b.label)||t.color==ExpertLte.DIM&&t.text.matches("(?s).*\\p{L}.*")||t.text.matches("[\\p{L}+]{1,2}");
    }
    private static void paint(Block b,Set<Float> none) {
        boolean pairs=b.kind.equals("grid");
        for(Object o:b.ink) {
            if(o instanceof Word) { Word t=(Word)o;if(empty(t.text)||pairs&&none.contains(t.x)&&label(b,t))continue;t.draw.run(); }
            else ((Runnable)o).run();
        }
    }

    private void add(Runnable r) { if(open!=null)open.ink.add(r);else r.run(); }
    @Override public float text(String s,float x,float y,float size,boolean bold,int argb,int align) {
        if(open==null)return to.text(s,x,y,size,bold,argb,align);
        Word t=new Word();t.text=s;t.x=x;t.color=argb;t.draw=()->to.text(s,x,y,size,bold,argb,align);open.ink.add(t);
        return to.measure(s,size,bold);
    }
    @Override public void line(float x1,float y1,float x2,float y2,float width,int argb) { add(()->to.line(x1,y1,x2,y2,width,argb)); }
    @Override public void rect(float l,float t,float r,float b,float radius,int argb) { add(()->to.rect(l,t,r,b,radius,argb)); }
    @Override public void shade(float l,float t,float r,float b,float radius,int from,int till,boolean down) { add(()->to.shade(l,t,r,b,radius,from,till,down)); }
    // The arrays belong to the page, which can use them again.
    @Override public void curve(float[] xy,int n,float width,int argb,float bottom) { solid();float[] c=xy.clone();add(()->to.curve(c,n,width,argb,bottom)); }
    @Override public void body(float[] xy,int n,float top,float bottom,int argb) { solid();float[] c=xy.clone();add(()->to.body(c,n,top,bottom,argb)); }
    @Override public void polyline(float[] xy,int n,float width,int argb) { solid();float[] c=xy.clone();add(()->to.polyline(c,n,width,argb)); }
    @Override public void polygon(float[] xy,int n,int argb) { float[] c=xy.clone();add(()->to.polygon(c,n,argb)); }
    private void solid() { if(open!=null)open.solid=true; }
    @Override public void running(String s,float left,float right,float y,float size,int argb) { add(()->to.running(s,left,right,y,size,argb)); }
    @Override public void neighbour(float top,float bottom,List<String> shown) { add(()->to.neighbour(top,bottom,shown)); }
    @Override public void observation(String key,String shown,float baseline) { add(()->to.observation(key,shown,baseline)); }
    @Override public void touch(Object item,float top,float bottom) { add(()->to.touch(item,top,bottom)); }
    @Override public void chart(ChartHand.Area area) { solid();add(()->to.chart(area)); }
    @Override public void legend(String key,float left,float top,float right,float bottom) { add(()->to.legend(key,left,top,right,bottom)); }
    @Override public float measure(String s,float size,boolean bold) { return to.measure(s,size,bold); }
    @Override public float give() { return to.give(); }
    @Override public boolean compact() { return true; }
}
