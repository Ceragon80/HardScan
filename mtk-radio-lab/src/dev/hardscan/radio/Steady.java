package dev.hardscan.radio;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps every row of a page in its place. The pages are drawn row by row and tell the beginning of each one (place). A row that was here
 * before and has no reading now is drawn again with dashes instead of its values, so nothing below it moves. Only the first appearance
 * of a row moves the page, and the places are kept between the starts of the application.
 */
final class Steady implements GraphPainter {
    /** What is known only sometimes stays a week; the rows and columns of a second carrier and the tails of lists, five minutes. */
    static final long KEEP=7*86400000L,CARRIER=5*60000L;
    private static final class Op { boolean line,bold;float a,b,c,e,size;int color,align;String text; }
    private static final class Mark { String key,name;float height;long seen;List<Op> ops=new ArrayList<>();
        /** The last readings of the row by their place in it. */
        Map<Integer,Held> held; }
    private static final class Held { String text;long at;int color;float size;boolean bold;List<float[]> bars;List<int[]> paint; }
    /** A reading that is not repeated stays on the screen with its age, while the cell is the same. */
    static final long HOLD=5*60000L;
    static final class Bar { float[] at;int[] paint;Bar(float l,float t,float r,float b,float radius,int from,int till,boolean down) { at=new float[]{l,t,r,b,radius};paint=new int[]{from,till,down?1:0}; } }
    private static final class Page { final List<Mark> marks=new ArrayList<>();final Map<String,Long> kept=new HashMap<>();final Map<String,String> owners=new HashMap<>(); }
    private static final Map<String,Page> pages=new HashMap<>();
    /** The size the remembered rows were drawn for. */
    private static float wide,dense;
    static boolean dirty;
    static Map<String,Integer> DEBUG;

    GraphPainter to;
    private Page page;private String name;
    private int cursor;private final Map<String,Integer> count=new HashMap<>();private String section="";
    private Mark open;private float from;private List<Op> ink;private boolean loose;private final List<Bar> bars=new ArrayList<>();
    private long now;private float d;

    Steady(GraphPainter to) { this.to=to; }

    /** A page begins; coming to another page forgets what has not been there for long. */
    void begin(String name,float w,float d,long now) {
        if(w!=wide||d!=dense) {
            // Another screen or letter: the same places in its measure.
            for(Page p:pages.values())for(Mark m:p.marks)for(Op o:m.ops) { o.a*=w/wide;o.c*=w/wide;o.b*=d/dense;o.e*=d/dense;o.size*=d/dense; }
            wide=w;dense=d;
        }
        page=pages.computeIfAbsent(name,k->new Page());
        if(!name.equals(this.name)) {
            page.marks.removeIf(m->now-m.seen>age(m.key)||m.seen>now+KEEP);
            if(page.kept.entrySet().removeIf(e->now-e.getValue()>age(e.getKey())||e.getValue()>now+KEEP))for(Mark m:page.marks)flat(m,d);
        }
        this.name=name;this.now=now;this.d=d;
        cursor=0;count.clear();section="";open=null;ink=null;loose=false;
    }
    private static final java.util.regex.Pattern SECOND=java.util.regex.Pattern.compile("(^|[^\\p{L}\\d])(S[1-7]|SCell.*)($|[^\\p{L}\\d])");
    /** Grey print can be a reading as well: an old one must not pass for a new one. */
    private static final java.util.regex.Pattern READING=java.util.regex.Pattern.compile("^[≈+−-]?\\d[\\d.,]* ?(dB|дБ|мс|%|°|[КкМM]|Гб|с$)");
    /** A row over several second carriers is high; without them it is an ordinary one again. */
    private static void flat(Mark m,float d) {
        if(!m.key.contains("|table|")||m.height<30)return;
        m.height=20;for(Op o:m.ops)o.b=o.e=15*d;
    }
    private static long age(String key) { return SECOND.matcher(key).find()||key.matches("(?s).*\\|\\d+")?CARRIER:KEEP; }

    /** The name of a row without what changes in it: the numbers of a cell, how old a list is. */
    static String plain(String label) {
        if(label==null)return "";
        return label.replaceAll(" · \\d+ с назад","").replaceAll(" ?↺.*","").replaceAll("^Частота .*","Частота").replaceAll("^[AB]\\d ?· .*","A").replaceAll("\\d{3,}|^\\d+|\\d+(?= шт)","#").replaceAll("# / (\\d+|—)","# / #");
    }

    @Override public boolean keep(String key,boolean there) {
        if(page==null)return there;
        if(there) { page.kept.put(key,now);return true; }
        return page.kept.containsKey(key);
    }

    @Override public float place(String kind,String label,float y) {
        if(page==null)return y;
        y=close(y);
        String key=plain(label);
        // A caption can count: its number is not its name.
        if(kind.equals("legend"))key=key.replaceAll("\\d+|n/a| -(?= |$)","#").replaceAll(" #","#");
        if(kind.equals("title")) { section=key;key="title|"+key; }
        // A table with a name of its own is the same one under whatever heading comes before it.
        else key=(kind.equals("chart")&&!key.isEmpty()?"page":section)+"|"+kind+"|"+key;
        int n=count.merge(key,1,Integer::sum);if(n>1)key+="|"+n;
        List<Mark> l=page.marks;
        int at=-1;for(int i=0;i<l.size();i++)if(l.get(i).key.equals(key)) { at=i;break; }
        if(at>=cursor) { while(cursor<at)y=ghost(l.get(cursor++),y);open=l.get(at);cursor++; }
        else {
            // New here, or the order has changed: it takes its place among the others from now on.
            if(DEBUG!=null)DEBUG.merge((at>=0?"moved ":"new ")+name+" "+key,1,Integer::sum);
            if(at>=0) { open=l.remove(at);cursor--; } else { open=new Mark();open.key=key; }
            l.add(cursor++,open);dirty=true;
        }
        open.seen=now;open.name=label;from=y;ink=new ArrayList<>();bars.clear();loose=kind.equals("chart");
        return y;
    }
    /** The rows that would have followed the last one. */
    float end(float y) {
        if(page==null)return y;
        y=close(y);
        // Nothing stands under the last list: its empty rows, and its caption when no row is left, hold no place.
        int till=page.marks.size();
        while(till>cursor&&nameless(page.marks.get(till-1)))till--;
        if(till<page.marks.size())while(till>cursor&&page.marks.get(till-1).key.contains("|legend|"))till--;
        while(cursor<till)y=ghost(page.marks.get(cursor++),y);
        page=null;
        return y;
    }
    /** A row of a list of cells: its name was their numbers. */
    private static boolean nameless(Mark m) {
        if(!m.key.contains("|row|"))return false;
        for(Op o:m.ops)if(!o.line&&!o.text.equals("-"))return false;
        return true;
    }
    /** The cells whose readings are on the page. */
    static void owners(GraphPainter p,RadioState.Snap snap,int slot) {
        RadioState.Sim m=snap.sims[slot];
        if(m==null||m.earfcn==RadioState.NONE||m.pci==RadioState.NONE)return;
        p.owner("P",m.tech+" "+m.earfcn+"/"+m.pci);
        for(RadioState.Carrier c:m.carriers)if(!c.primary&&c.index>0&&c.channel>0&&c.pci>=0)p.owner("S"+c.index,c.channel+"/"+c.pci);
        NrNative.View n=snap.nrNative[slot];
        if(n!=null&&n.cc[0]!=null&&n.cc[0].arfcn!=RadioState.NONE)p.owner("5G",n.cc[0].arfcn+"/"+n.cc[0].pci);
    }
    /** After a mistake in a page. */
    void drop() { page=null;open=null; }

    private float close(float y) {
        if(open==null)return y;
        float high=(y-from)/d;Mark m=open;open=null;
        boolean blank=m.key.contains("|note|");
        List<Op> own=new ArrayList<>();
        // A card holds a verdict: without readings there is none, only its name is left.
        boolean card=m.key.contains("|card|");
        if(!blank)for(Op o:ink) {
            if(card&&own.size()>1)break;
            if(o.line) { own.add(o);continue; }
            // Small print in colour belongs to a cell that is not here any more.
            if(o.text.trim().isEmpty()||o.size<10.8f*d&&o.color!=ExpertLte.DIM)continue;
            boolean label=(o.color==ExpertLte.DIM||m.key.startsWith("title|"))&&o.text.matches(".*\\p{L}.*")&&!READING.matcher(o.text).find();
            if(card)label=own.isEmpty();
            // The name of the row can have a number, "in 100 ms"; other grey print with one is an old reading.
            o.text=label&&o.text.equals(m.name)?o.text:label?o.text.replaceAll(" · \\d+ с назад","").replaceAll("(?<![\\d.,])\\d[\\d.,]*(?= (мс|дБ|dB|дБм|dBm|%|км|м|Мбит/с|шт)(?![\\p{L}]))","-"):"-";
            own.add(o);
        }
        if(m.ops.size()!=own.size())dirty=true;
        m.ops=own;
        if(loose||high>=m.height-.1f) { m.height=high;return y; }
        return from+m.height*d;
    }
    private float ghost(Mark m,float y) {
        for(Op o:m.ops)if(o.line)to.line(o.a,y+o.b,o.c,y+o.e,o.size,o.color);else {
            if(m.key.startsWith("title|")&&o.align==CENTER&&o.size>=17*d)Relief.title(to,d,o.text,wide,y+o.b,o.size);
            if(!again(m,o.text,o.a,y,o.b,o.align))to.text(o.text,o.a,y+o.b,o.size,o.bold,o.color,o.align);
        }
        return y+m.height*d;
    }

    // ---------- between the starts ----------
    static void save(DataOutputStream out,int version) throws IOException {
        out.writeInt(version);out.writeFloat(wide);out.writeFloat(dense);out.writeInt(pages.size());
        for(Map.Entry<String,Page> e:pages.entrySet()) {
            out.writeUTF(e.getKey());Page p=e.getValue();
            out.writeInt(p.kept.size());for(Map.Entry<String,Long> k:p.kept.entrySet()) { out.writeUTF(k.getKey());out.writeLong(k.getValue()); }
            out.writeInt(p.marks.size());
            for(Mark m:p.marks) {
                out.writeUTF(m.key);out.writeFloat(m.height);out.writeLong(m.seen);out.writeInt(m.ops.size());
                for(Op o:m.ops) {
                    out.writeBoolean(o.line);out.writeFloat(o.a);out.writeFloat(o.b);out.writeFloat(o.size);out.writeInt(o.color);
                    if(o.line) { out.writeFloat(o.c);out.writeFloat(o.e); } else { out.writeUTF(o.text);out.writeBoolean(o.bold);out.writeByte(o.align); }
                }
            }
        }
        dirty=false;
    }
    /** fresh: when the rows count as seen, 0 as written. A file that cannot be read, or of another version with other rows, is as good as none. */
    static boolean load(DataInputStream in,int version,long fresh) {
        Map<String,Page> all=new HashMap<>();
        try {
            if(in.readInt()!=version)return false;
            float w=in.readFloat(),d=in.readFloat();
            for(int n=some(in);n>0;n--) {
                Page p=new Page();all.put(in.readUTF(),p);
                for(int k=some(in);k>0;k--) { String key=in.readUTF();p.kept.put(key,in.readLong()); }
                for(int k=some(in);k>0;k--) {
                    Mark m=new Mark();m.key=in.readUTF();m.height=in.readFloat();m.seen=in.readLong();
                    if(!(m.height>=0&&m.height<4000))return false;
                    for(int i=some(in);i>0;i--) {
                        Op o=new Op();o.line=in.readBoolean();o.a=in.readFloat();o.b=in.readFloat();o.size=in.readFloat();o.color=in.readInt();
                        if(o.line) { o.c=in.readFloat();o.e=in.readFloat(); } else { o.text=in.readUTF();o.bold=in.readBoolean();o.align=in.readByte(); }
                        m.ops.add(o);
                    }
                    if(fresh>0)m.seen=fresh;
                    p.marks.add(m);
                }
            }
            if(!(w>0&&d>0))return false;
            pages.clear();pages.putAll(all);wide=w;dense=d;return true;
        } catch(IOException|RuntimeException e) { return false; }
    }
    private static int some(DataInputStream in) throws IOException { int n=in.readInt();if(n<0||n>5000)throw new IOException("places");return n; }
    /**
     * The places that come with the application, from recordings: what every phone has. No second carriers, no lists,
     * no number of a cell.
     */
    static void common() {
        pages.keySet().removeIf(k->k.contains("/flow/"));
        for(Page p:pages.values()) {
            p.marks.removeIf(m->m.ops.stream().anyMatch(o->!o.line&&o.text.contains("BSIC ")&&o.text.matches(".*\\d.*")));
            p.kept.clear();p.marks.removeIf(m->SECOND.matcher(m.key).find()||m.key.matches("(?s).*\\|(chart\\|(Вклад|Диапазоны).*|cell\\|.*\\|\\d+|flow\\|.*|row\\|A(\\|\\d+)?)|.*(\\dA\\+|Частот|Функция|Процедура|Соседи|История|Последние|Куда уйдёт).*"));
            for(Mark m:p.marks)for(Op o:m.ops)if(!o.line)o.text=o.text.replaceAll("(?<!\\p{L})\\d{3,}","-");
            for(Mark m:p.marks)flat(m,dense);
        }
    }
    /** What was learned on one SIM is true for the other one. */
    static void both() { for(String k:new ArrayList<>(pages.keySet()))if(k.endsWith("/0"))pages.put(k.substring(0,k.length()-1)+"1",pages.get(k)); }
    static List<String> labels() {
        List<String> all=new ArrayList<>();
        for(Map.Entry<String,Page> e:pages.entrySet())for(Mark m:e.getValue().marks) {
            StringBuilder t=new StringBuilder(e.getKey()+" ["+m.key+"]");for(Op o:m.ops)if(!o.line)t.append(" ~ ").append(o.text);all.add(t.toString());
        }
        return all;
    }
    static void clear() { pages.clear();wide=dense=0;dirty=false; }

    // ---------- the painter ----------
    @Override public void line(float x1,float y1,float x2,float y2,float width,int argb) {
        if(open!=null&&!loose) { Op o=new Op();o.line=true;o.a=x1;o.b=y1-from;o.c=x2;o.e=y2-from;o.size=width;o.color=argb;ink.add(o); }
        to.line(x1,y1,x2,y2,width,argb);
    }
    @Override public float text(String s,float x,float y,float size,boolean bold,int argb,int align) {
        if(open!=null&&!loose) { Op o=new Op();o.text=s;o.a=x;o.b=y-from;o.size=size;o.bold=bold;o.color=argb;o.align=align;ink.add(o); }
        if(open!=null&&!loose&&holds(open)) {
            if(empty(s)) { if(again(open,s,x,from,y-from,align))return to.measure(s,size,bold); }
            else if(size>=10.8f*d&&!(argb==ExpertLte.DIM&&s.matches("(?s).*\\p{L}.*")&&!READING.matcher(s).find())) {
                Held h=new Held();h.text=s;h.at=now;h.color=argb;h.size=size;h.bold=bold;
                for(Bar b:bars)if(b.at[0]<=x&&x<=b.at[2]&&b.at[1]<=y&&y-size<=b.at[3]) {
                    if(h.bars==null) { h.bars=new ArrayList<>();h.paint=new ArrayList<>(); }
                    float[] a=b.at.clone();a[1]-=from;a[3]-=from;h.bars.add(a);h.paint.add(b.paint);
                }
                if(open.held==null)open.held=new HashMap<>();
                open.held.put(spot(x,y-from,align),h);
            }
        }
        return to.text(s,x,y,size,bold,argb,align);
    }
    @Override public void owner(String role,String cell) {
        if(page==null||cell==null)return;
        String was=page.owners.put(role,cell);
        if(was!=null&&!was.equals(cell))for(Mark m:page.marks)m.held=null;
    }
    /** Not the lists of cells and messages, which have their own order, and no states or verdicts. */
    private static boolean holds(Mark m) {
        return !m.key.contains("|cell|N")&&!m.key.matches("(?s)title\\|.*|.*\\|(card|note|legend|chart|flow|report|gap|head)\\|.*|.*\\|Статус(\\|\\d+)?|.*\\|row\\|# / #.*");
    }
    private static boolean empty(String s) { return s.replace("n/a","").replaceAll("[-—x/ ]","").isEmpty(); }
    private int spot(float x,float y,int align) { return (Math.round(x/(6*d))*400+Math.round(y/(6*d)))*3+align; }
    private static final java.util.regex.Pattern AGE=java.util.regex.Pattern.compile(" ?↺(\\d+)(с|м)");
    static String aged(long ms) { return ms<=3000?"":ms<60000?" ↺"+ms/1000+"с":" ↺"+ms/60000+"м"; }
    /** In place of a dash the last reading of this very place, paler and with its age. */
    private boolean again(Mark m,String s,float x,float top,float y,int align) {
        if(m.held==null||!holds(m)||!empty(s))return false;
        Held h=m.held.get(spot(x,y,align));
        if(h==null)return false;
        long old=0;java.util.regex.Matcher a=AGE.matcher(h.text);
        while(a.find())old=Math.max(old,Long.parseLong(a.group(1))*(a.group(2).equals("м")?60000:1000));
        old+=now-h.at;
        if(now<h.at||old>HOLD)return false;
        if(h.bars!=null)for(int i=0;i<h.bars.size();i++) {
            float[] b=h.bars.get(i);int[] c=h.paint.get(i);
            if(c[0]==c[1])to.rect(b[0],top+b[1],b[2],top+b[3],b[4],pale(c[0],old));else to.shade(b[0],top+b[1],b[2],top+b[3],b[4],pale(c[0],old),pale(c[1],old),c[2]==1);
        }
        String t=a.replaceAll("")+aged(old);
        to.text(t,x,top+y,t.length()>h.text.length()?h.size*.92f:h.size,h.bold,pale(h.color,old),align);
        return true;
    }
    private static int pale(int c,long old) { return old<=3000?c:c&0xffffff|(c>>>24)*(old<=10000?80:62)/100<<24; }
    @Override public void rect(float l,float t,float r,float b,float radius,int argb) { if(open!=null&&!loose)bars.add(new Bar(l,t,r,b,radius,argb,argb,true));to.rect(l,t,r,b,radius,argb); }
    @Override public void shade(float l,float t,float r,float b,float radius,int from,int till,boolean down) { if(open!=null&&!loose)bars.add(new Bar(l,t,r,b,radius,from,till,down));to.shade(l,t,r,b,radius,from,till,down); }
    @Override public void curve(float[] xy,int n,float width,int argb,float bottom) { to.curve(xy,n,width,argb,bottom); }
    @Override public void body(float[] xy,int n,float top,float bottom,int argb) { to.body(xy,n,top,bottom,argb); }
    @Override public void polyline(float[] xy,int n,float width,int argb) { to.polyline(xy,n,width,argb); }
    @Override public void polygon(float[] xy,int n,int argb) { to.polygon(xy,n,argb); }
    @Override public void running(String s,float left,float right,float y,float size,int argb) { to.running(s,left,right,y,size,argb); }
    @Override public void neighbour(float top,float bottom,List<String> shown) { to.neighbour(top,bottom,shown); }
    @Override public float measure(String s,float size,boolean bold) { return to.measure(s,size,bold); }
    @Override public void observation(String key,String shown,float baseline) { to.observation(key,shown,baseline); }
    @Override public void touch(Object item,float top,float bottom) { to.touch(item,top,bottom); }
    @Override public void chart(ChartHand.Area area) { to.chart(area); }
    @Override public void legend(String key,float left,float top,float right,float bottom) { to.legend(key,left,top,right,bottom); }
    @Override public float give() { return to.give(); }
}
