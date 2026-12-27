package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What every carrier of the 4G aggregation gave since the beginning of the measurement: data, its part of all, how long it was switched on. */
final class CaShare {
    /** One frequency; a carrier that was primary and became a secondary one is counted on as the same frequency. */
    static final class Part {
        final int earfcn;boolean second;double bytes;long seconds,on,known;
        Part(int earfcn) { this.earfcn=earfcn; }
        Part(Part p) { earfcn=p.earfcn;second=p.second;bytes=p.bytes;seconds=p.seconds;on=p.on;known=p.known; }
        /** Part of the time it was configured as a secondary carrier, %; -1 when the network did not tell. */
        int working() { return known<=0?-1:(int)Math.round(100.0*on/known); }
        String name() { double[] b=RadioState.lteBand(earfcn);return (b==null?"":"B"+(int)b[0]+" · ")+earfcn; }
    }
    private static final int MOST=12;
    private final List<Part> parts=new ArrayList<>();
    private long last;

    /** One report of the modem, about one a second; on: 1 or 0 by the carrier index, -1 not told. */
    void add(long now,EmLteScan.Cc[] cc,int[] on) {
        long ms=last>0&&now>last?Math.min(2000,now-last):1000;last=now;
        for(int i=0;i<cc.length;i++) {
            EmLteScan.Cc c=cc[i];
            if(c==null||c.at!=now||c.earfcn<=0)continue;
            Part p=null;for(Part q:parts)if(q.earfcn==c.earfcn)p=q;
            if(p==null) { if(parts.size()>=MOST)continue;parts.add(p=new Part(c.earfcn)); }
            p.bytes+=(c.bps[0]+c.bps[1])/8.0*ms/1000;p.seconds+=ms;
            if(i>0) { p.second=true;if(i<on.length&&on[i]>=0) { p.known+=ms;p.on+=on[i]*ms; } }
        }
    }
    /** By data, the greatest first; empty while there was no second carrier. */
    List<Part> shown() {
        List<Part> all=new ArrayList<>();boolean second=false;
        for(Part p:parts) { all.add(new Part(p));second|=p.second; }
        if(!second)all.clear();
        all.sort((a,b)->Double.compare(b.bytes,a.bytes));
        return all;
    }
    static double total(List<Part> l) { double t=0;for(Part p:l)t+=p.bytes;return t; }
    static String size(double bytes) { return bytes<1e6?String.format(Locale.ROOT,"%.0f КБ",bytes/1e3):bytes<1e9?String.format(Locale.ROOT,"%.1f МБ",bytes/1e6):String.format(Locale.ROOT,"%.2f ГБ",bytes/1e9); }
    static String percent(Part p,double total) { double v=total<=0?0:100*p.bytes/total;return v>0&&v<1?"<1 %":Math.round(v)+" %"; }
    /** A second carrier that is switched on and gives nothing, while there was something to give; null when there is none. */
    static String idle(List<Part> l) {
        double all=total(l);if(all<2e6)return null;
        for(Part p:l)if(p.second&&p.on>=20000&&p.bytes<.02*all)return p.name().replaceAll(" · .*","")+" включена "+p.working()+" % времени, данных "+percent(p,all);
        return null;
    }
}
