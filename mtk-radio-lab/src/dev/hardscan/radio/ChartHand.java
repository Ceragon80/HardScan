package dev.hardscan.radio;

/** What the finger did to the charts: the seconds they show and the moment that is read out. The same for all pages. */
final class ChartHand {
    private static final int[] SPANS={30,60,120,180,300};
    static int span=ExpertLte.SPAN;
    /** Of the clock of the points; −1 when nothing is read out. */
    static long at=-1;
    /** Where the slider stands, a share of the width: right of it a second always has the same width, left of it lies all the rest of the record. */
    static float split=.3f;
    static final float SPLIT_MOST=.92f;

    /** Lines switched off by a tap on their name, "first line of the chart/line". */
    static final java.util.Set<String> hidden=new java.util.HashSet<>();
    static String key(String[] names,int k) { return names[0]+"/"+names[k]; }
    static void toggle(String key) { if(!hidden.remove(key))hidden.add(key); }

    /** A chart as it was drawn last, for the touch. */
    static final class Area {
        final float left,top,right,bottom;final long now;final int span;final boolean zoom;
        /** The slider, the moment at it and the one at the left edge. */
        float cut;long mid,from;
        Area(float left,float top,float right,float bottom,long now,int span,boolean zoom) { this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.now=now;this.span=span;this.zoom=zoom;cut=left;mid=from=now-span*1000L; }
        boolean has(float x,float y) { return x>=left&&x<=right&&y>=top&&y<=bottom; }
        /** The field left of the slider: up to oldest, but never wider for a second than the field right of it. */
        Area split(float share,long oldest) {
            cut=left+(right-left)*Math.max(0,Math.min(SPLIT_MOST,share));
            mid=now-Math.round((right-cut)/(right-left)*span*1000.);
            from=Math.min(oldest,now-span*1000L);
            return this;
        }
        boolean pressed() { return from<now-span*1000L; }
        long time(float x) { if(x<cut)return mid-Math.round((cut-Math.max(left,x))/(cut-left)*(mid-from));return now-Math.round((right-Math.max(left,Math.min(right,x)))/(right-left)*span*1000.); }
        float x(long at) { if(at<mid&&cut>left)return cut-(mid-at)*(cut-left)/(mid-from);return right-(now-at)*(right-left)/(span*1000f); }
        boolean shows(long at) { return at>=0&&at<=now&&at>=(cut>left?from:now-span*1000L); }
    }
    private ChartHand() {}

    /** The slider follows the finger. */
    static void slide(Area a,float x) { split=Math.max(0,Math.min(SPLIT_MOST,(x-a.left)/(a.right-a.left))); }

    /** The span for fingers that have moved apart by this much, from the one it was at the start. */
    static int spread(int from,float ratio) {
        double want=from/Math.max(.05,ratio);int best=SPANS[0];
        for(int s:SPANS)if(Math.abs(Math.log(s/want))<Math.abs(Math.log(best/want)))best=s;
        return best;
    }
    /** A tap reads a moment out; on the line itself it takes it away. */
    static void tap(Area a,float x,float near) { at=a.shows(at)&&Math.abs(a.x(at)-x)<=near?-1:a.time(x); }
}
