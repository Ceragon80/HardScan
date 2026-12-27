package dev.hardscan.radio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What a parameter on the screen means: assets/help.txt, shown by a long press on its name or its value. */
final class Help {
    static final class Entry {
        /** The drawn name it was found by. */
        Word word;
        final String title,text;
        Entry(String title,String text) { this.title=title;this.text=text; }
    }
    /** One drawn text: its box in pixels. */
    static final class Word {
        final String text;final float left,right,top,bottom;
        Word(String text,float left,float right,float top,float bottom) { this.text=text;this.left=left;this.right=right;this.top=top;this.bottom=bottom; }
    }
    private static final String FLOW="\n\nСправа — удачные из всех попыток с начала замера. Ниже — среднее, наибольшее и последнее время. «Без ответа» — ответ не пришёл или не попал в запись.";
    /** Section -> name in lower case -> text. */
    private static final Map<String,Map<String,String>> all=new HashMap<>();

    static synchronized void load(InputStream in) throws IOException {
        all.clear();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))) {
            Map<String,String> to=null;
            for(String s;(s=r.readLine())!=null;) {
                if(s.isEmpty()||s.startsWith("#"))continue;
                if(s.startsWith("[")) { String name=s.substring(1,s.indexOf(']'));to=all.get(name);if(to==null)all.put(name,to=new HashMap<>());continue; }
                int at=s.indexOf(" = ");
                if(at<0||to==null)throw new IOException("help: "+s);
                for(String name:s.substring(0,at).split("; "))to.put(name.trim().toLowerCase(Locale.ROOT),s.substring(at+3));
            }
        }
    }
    static synchronized boolean loaded() { return !all.isEmpty(); }

    /** The entry for a drawn text on a page of this network, or null: a value or an unknown name. */
    static synchronized Entry find(String net,String shown) {
        if(shown==null)return null;
        String s=shown.trim();
        int dot=s.indexOf(" · ");
        // Signaling Analysis writes "4G · Attach".
        if(dot>0&&s.substring(0,dot).matches("4G|EPS|3G|2G|MM|5G|5GS")) {
            String name=s.substring(dot+3),t=in("flow",name.toLowerCase(Locale.ROOT));
            if(t!=null)return new Entry(name,t+FLOW);
        }
        for(String part=s;;) {
            String key=part.toLowerCase(Locale.ROOT);
            String t=in(net,key);
            if(t==null)t=in("*",key);
            // "PUSCH TxPower · dBm" and "Rank 1 Usage (%)" begin with a known name; the longest one counts.
            for(int n=key.length()-1;t==null&&n>=2;n--) {
                if(Character.isLetterOrDigit(key.charAt(n))&&key.charAt(n-1)!='_')continue;
                String cut=key.substring(0,n).trim();
                if(cut.length()<2)break;
                t=in(net,cut);
                if(t==null)t=in("*",cut);
            }
            if(t!=null)return new Entry(s,t);
            int next=part.indexOf(" · ");
            if(next<0)return null;
            part=part.substring(next+3);
        }
    }
    private static String in(String section,String key) { Map<String,String> m=all.get(section);return m==null?null:m.get(key); }

    /**
     * The parameter under the finger: its own name, else the name to the left in the same line, else the one above it —
     * the head of a column or of a box. Names below the finger belong to something else.
     */
    static Entry at(String net,List<Word> words,float x,float y,float density) {
        Entry best=null;float least=Float.MAX_VALUE;
        for(Word w:words) {
            float dx=Math.max(0,Math.max(w.left-x,x-w.right)),up=Math.max(0,y-w.bottom),down=Math.max(0,w.top-y);
            if(up>280*density||down>8*density)continue;
            // Another column of the same table is not the head of this one.
            if(up>12*density&&dx>45*density)continue;
            float cost=up+3*down+dx*(x<w.left?.2f:.06f);
            if(cost>=least)continue;
            Entry e=find(net,w.text);
            if(e!=null) { best=e;best.word=w;least=cost; }
        }
        return best;
    }

    /** A parameter with what the page shows of it at this moment. */
    static final class Now {
        final String net;final Entry entry;final List<String> values;
        Now(String net,Entry entry,List<String> values) { this.net=net;this.entry=entry;this.values=values; }
    }
    /** The line with the address of a neighbour, as it was drawn. */
    static final class Neighbour {
        final float top,bottom;final List<String> shown;
        Neighbour(float top,float bottom,List<String> shown) { this.top=top;this.bottom=bottom;this.shown=shown; }
    }
    static Now now(String net,List<Word> words,float x,float y,float density) { return now(net,words,java.util.Collections.emptyList(),x,y,density); }
    static Now now(String net,List<Word> words,List<Neighbour> neighbours,float x,float y,float density) {
        Word pressed=under(words,x,y,density);
        for(Neighbour n:neighbours)if(y>=n.top&&y<=n.bottom) {
            Entry e=find(net,"Адрес соседней соты");
            if(e!=null)return new Now(net,e,n.shown);
        }
        Entry e=at(net,words,x,y,density);
        return e==null?null:new Now(net,e,values(net,words,e.word,pressed,density));
    }
    private static Word under(List<Word> words,float x,float y,float d) {
        Word best=null;float least=Float.MAX_VALUE;
        for(Word w:words) {
            float dx=Math.max(0,Math.max(w.left-x,x-w.right)),dy=Math.max(0,Math.max(w.top-y,y-w.bottom));
            if(dx<=14*d&&dy<=4*d&&dx+3*dy<least) { best=w;least=dx+3*dy; }
        }
        return best;
    }
    private static final java.util.regex.Pattern MODULATION=java.util.regex.Pattern.compile("(QPSK|\\d+QAM).*");
    /** Not a name of another parameter: the modulation is a value as well as a name. */
    private static boolean value(String net,Word w) { return !w.text.trim().isEmpty()&&w.text.length()<=48&&(MODULATION.matcher(w.text).matches()||find(net,w.text)==null); }
    /** The value under the finger; of a pressed name those in its line, or the one below it when it is the head of a column. */
    private static List<String> values(String net,List<Word> words,Word name,Word pressed,float d) {
        List<String> out=new java.util.ArrayList<>();
        if(pressed!=null&&pressed!=name&&value(net,pressed)) { add(out,pressed);return out; }
        List<Word> line=new java.util.ArrayList<>();
        float mid=(name.top+name.bottom)/2;
        for(Word w:words)if(w!=name&&w.left>=name.right-2*d&&Math.abs((w.top+w.bottom)/2-mid)<=6*d)line.add(w);
        line.sort((a,b)->Float.compare(a.left,b.left));
        for(Word w:line) { if(!value(net,w))break;add(out,w); }
        if(!out.isEmpty()||!line.isEmpty()&&value(net,line.get(0)))return out;
        Word below=null;float at=(name.left+name.right)/2;
        for(Word w:words)if(w.top>=name.bottom-5*d&&w.top<=name.bottom+16*d&&(w.left<=at+20*d&&w.right>=at-20*d)&&(below==null||w.top<below.top))below=w;
        if(below!=null&&value(net,below))add(out,below);
        return out;
    }
    static final String NONE="нет данных";
    /** A dash is no value. */
    private static void add(List<String> out,Word w) {
        boolean dash=w.text.matches("[-—–/x ]+");
        if(dash) { if(out.isEmpty())out.add(NONE);return; }
        out.remove(NONE);
        if(out.size()<4)out.add(w.text.trim());
    }
}
