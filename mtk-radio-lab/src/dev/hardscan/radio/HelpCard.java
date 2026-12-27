package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The window of a long press: the parameter, its value now, where it is on the scale from bad to good, and what it means. */
final class HelpCard {
    /** A scale from low to high: the bounds between its parts, with a colour and a word for each part. */
    static final class Scale {
        final double low,high;final double[] steps;final int[] colors;final String[] words;
        Scale(double low,double high,double[] steps,int[] colors,String... words) { this.low=low;this.high=high;this.steps=steps;this.colors=colors;this.words=words; }
        int part(double v) { int i=0;while(i<steps.length&&v>=steps[i])i++;return i; }
        float at(double v) { return (float)Math.max(0,Math.min(1,(v-low)/(high-low))); }
    }
    private static final int S=Quality.STRONG,G=Quality.GOOD,F=Quality.FAIR,W=Quality.WEAK,B=Quality.BAD;
    static final int BACK=0xff28303b,TEXT=0xfff2f4f7,SOFT=0xffa4adb9,CYAN=0xff35c3df;
    private HelpCard() {}

    private static Scale quality(String net,int kind,double below,double above) {
        double[] s=Quality.steps(net,kind);int n=s.length;double[] up=new double[n];
        for(int i=0;i<n;i++)up[i]=s[n-1-i];
        return new Scale(up[0]-below,up[n-1]+above,up,new int[]{B,W,F,G,S},"плохо","слабо","нормально","хорошо","отлично");
    }
    /** The scale of a parameter, or null when more is neither better nor worse. */
    static Scale scale(String net,String title) {
        String t=title.toLowerCase(Locale.ROOT);
        if(t.contains("rsrp/rssi")||t.contains("difference")||t.contains("reduction"))return null;
        if(t.matches("((ss|csi|nr)[- ])?rsrp\\b.*")||t.matches("rscp\\b.*")||t.matches("rxlev\\b.*"))return quality(net,Quality.LEVEL,15,15);
        if(t.matches("((ss|csi)[- ])?rsrq\\b.*")||t.matches("ec/n[0o]\\b.*"))return quality("3G".equals(net)&&!t.startsWith("ec")?"4G":net,Quality.RSRQ,5,5);
        if(t.matches("((rs|ss|csi|l3)[- ])?sinr\\b.*")||t.equals("c/i"))return quality(net,Quality.NOISE,15,10);
        if(t.matches("(pdsch |pusch )?i?bler\\b.*"))return new Scale(0,40,new double[]{5,12,20},new int[]{G,F,W,B},"хорошо","норма сети — около 10 %","много ошибок","очень много ошибок");
        if(t.matches("cqi\\b.*"))return new Scale(0,15,new double[]{6,9,12},new int[]{B,W,F,G},"плохо","слабо","нормально","хорошо");
        if(!"2G".equals(net)&&t.matches("(phr|power headroom)\\b.*"))return new Scale(-10,40,new double[]{1,5,12},new int[]{B,W,F,G},"передаёт на пределе","запаса почти нет","запас небольшой","запас есть");
        if(!"2G".equals(net)&&t.matches("((pusch|pucch|pusch/pucch|ue|srs) )?tx ?power\\b.*|tx по phr"))return new Scale(-20,24,new double[]{10,18,22},new int[]{G,F,W,B},"запас большой","средняя","высокая","почти на пределе");
        return null;
    }
    private static final Pattern NUMBER=Pattern.compile("([-−]?\\d+(?:[.,]\\d+)?) ?(?:dBm|dB|дБм|дБ|%)?(?: ?↺.*)?");
    /** The number of a plain reading; NaN of a word, a pair or a cell number. */
    static double number(String v) {
        Matcher m=NUMBER.matcher(v.trim());
        return m.matches()?Double.parseDouble(m.group(1).replace('−','-').replace(',','.')):Double.NaN;
    }
    /** The first sentence, and the rest of it. */
    static String[] split(String t) {
        Matcher m=Pattern.compile("(?<=[^\\s.]{2}[.!?]) +(?=[A-ZА-ЯЁ0-9«])|\\n+").matcher(t);
        return m.find()?new String[]{t.substring(0,m.start()),t.substring(m.end()).trim()}:new String[]{t,""};
    }

    /** Draws the window as wide as w and returns its height. */
    static float draw(GraphPainter p,Help.Now now,float w,float d,float height) {
        float m=10*d,l=m+20*d,r=w-m-20*d,y=m;
        // The height is known from the pass before.
        if(height>0) {
            Relief.card(p,d,m,m,w-m,height-m,22*d,BACK);
        }
        Scale s=scale(now.net,now.entry.title);
        double first=Double.NaN;List<Double> marks=new ArrayList<>();
        if(s!=null)for(String v:now.values) { double x=number(v);if(!Double.isNaN(x)) { marks.add(x);if(Double.isNaN(first))first=x; } }
        int part=marks.isEmpty()?-1:s.part(first),tone=part<0?CYAN:s.colors[part];
        y+=20*d;
        List<String> name=wrap(p,now.entry.title,18*d,r-l-14*d);
        p.shade(l,y+1*d,l+4*d,y+(22*name.size()-3)*d,2*d,Relief.lit(tone,.35f),Relief.dim(tone,.35f),true);
        for(String z:name) { p.text(z,l+14*d,y+16*d,18*d,true,TEXT,GraphPainter.LEFT);y+=22*d; }
        if(!now.values.isEmpty()) {
            y+=10*d;
            p.text("СЕЙЧАС",l,y+9*d,10*d,true,SOFT,GraphPainter.LEFT);y+=14*d;
            String word=part<0?"":s.words[part];
            float size=28*d,chip=word.isEmpty()?0:p.measure(word,12*d,true)+20*d;
            String v=String.join("   ",now.values);
            boolean beside=p.measure(v,size,true)+chip+12*d<=r-l;
            while(size>17*d&&p.measure(v,size,true)>r-l)size-=d;
            for(String z:wrap(p,v,size,(r-l)/1.08f)) { y+=size*1.12f;p.text(z,l,y,size,true,part<0?TEXT:Relief.lit(tone,.3f),GraphPainter.LEFT); }
            if(chip>0) {
                float at=beside?r-chip:l,top=beside?y-20*d:y+10*d;
                p.shade(at,top,at+chip,top+22*d,11*d,Relief.lit(tone,.25f),Relief.dim(tone,.2f),true);
                p.text(word,at+chip/2,top+15.2f*d,12*d,true,Look.light||tone==B||tone==S?0xffffffff:0xff101214,GraphPainter.CENTER);
                if(!beside)y=top+22*d;
            }
            y+=12*d;
        }
        if(!marks.isEmpty()) {
            y+=6*d;
            float wide=r-l,top=y+4*d,bottom=top+8*d;int n=s.colors.length;
            // The colours run into one another between the middles of their parts.
            p.shade(l,top,r,bottom,4*d,s.colors[0],s.colors[0],false);
            p.shade(r-8*d,top,r,bottom,4*d,s.colors[n-1],s.colors[n-1],false);
            float was=l+4*d;
            for(int i=0;i<n;i++) {
                double a=i==0?s.low:s.steps[i-1],b=i==n-1?s.high:s.steps[i];
                float x=i==n-1?r-4*d:l+wide*s.at((a+b)/2);
                if(i>0)p.shade(was,top,x,bottom,0,s.colors[i-1],s.colors[i],false);
                was=x;
            }
            p.shade(l,top,r,top+4*d,3*d,Relief.white(0x50),Relief.white(0x08),true);
            for(double v:marks) {
                float x=l+4*d+(wide-8*d)*s.at(v),mid=(top+bottom)/2;
                p.shade(x-9*d,mid-8*d,x+9*d,mid+10*d,9*d,Relief.black(0x60),Relief.black(0x60),true);
                p.rect(x-8*d,mid-8*d,x+8*d,mid+8*d,8*d,0xfff7f9fb);
                p.rect(x-5*d,mid-5*d,x+5*d,mid+5*d,5*d,s.colors[s.part(v)]);
            }
            for(double z:s.steps)p.text(RadioState.mhz(z),l+wide*s.at(z),bottom+16*d,10*d,false,SOFT,GraphPainter.CENTER);
            y=bottom+22*d;
        }
        y+=8*d;
        Relief.rule(p,l,r,y,.8f*d,0xff4a5462);y+=8*d;
        String[] t=split(now.entry.text);
        for(String z:wrap(p,t[0],15*d,r-l)) { p.text(z,l,y+16*d,15*d,false,TEXT,GraphPainter.LEFT);y+=20*d; }
        if(!t[1].isEmpty()) {
            y+=5*d;
            for(String q:t[1].split("\n+"))for(String z:wrap(p,q,13*d,r-l)) { p.text(z,l,y+14*d,13*d,false,SOFT,GraphPainter.LEFT);y+=17.5f*d; }
        }
        y+=14*d;
        float ok=p.measure("Понятно",14*d,true)+44*d;
        Relief.card(p,d,r-ok,y,r,y+36*d,18*d,0xff1f8fa8);
        p.text("Понятно",r-ok/2,y+23*d,14*d,true,Look.light?0xff101214:0xffffffff,GraphPainter.CENTER);
        return y+36*d+16*d+m;
    }
    private static List<String> wrap(GraphPainter p,String t,float size,float wide) { return DriveBook.wrap(p,t,size,wide); }
}
