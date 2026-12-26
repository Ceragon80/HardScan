package dev.hardscan.radio;

/** What the finger did to the charts: the seconds they show and the moment that is read out. The same for all pages. */
final class ChartHand {
    private static final int[] SPANS={30,60,120,180,300};
    static int span=ExpertLte.SPAN;
    /** Of the clock of the points; −1 when nothing is read out. */
    static long at=-1;
    /** The right edge of the charts when an earlier stretch is looked at; −1 = the present. */
    static long end=-1;
    /** Width of the button «сейчас» at the top right corner, dp. */
    static final int BACK=76;
    private static final int[] WHOLE={120,180,300,600,900};

    /** A chart as it was drawn last, for the touch. */
    static final class Area {
        final float left,top,right,bottom;final long now;final int span;final boolean zoom;
        /** The history beside the chart; the present and the oldest reading. */
        Area past;long clock,first;
        Area(float left,float top,float right,float bottom,long now,int span,boolean zoom) { this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.now=now;this.span=span;this.zoom=zoom; }
        boolean has(float x,float y) { return x>=left&&x<=right&&y>=top&&y<=bottom; }
        long time(float x) { return now-Math.round((right-Math.max(left,Math.min(right,x)))/(right-left)*span*1000.); }
        float x(long at) { return right-(now-at)*(right-left)/(span*1000f); }
        boolean shows(long at) { return at>=0&&at<=now&&at>=now-span*1000L; }
    }
    private ChartHand() {}

    /** Seconds of the history field: all there is, and always twice the chart at the least. */
    static int whole(long age,int span) { for(int s:WHOLE)if(s*1000L>=age&&s>=2*span)return s;return WHOLE[WHOLE.length-1]; }
    /** The right edge now: an earlier one stays within the readings kept. */
    static long edge(long now,long first,int span) {
        if(end<0||end>=now||first<0||first+span*1000L>=now) { end=-1;return now; }
        return Math.max(end,first+span*1000L);
    }
    /** Look at the stretch that ends here; close to the present it runs on again. */
    static void show(Area a,long to) { end=to>=a.clock-1500?-1:Math.max(to,Math.min(a.clock,a.first+a.span*1000L)); }
    /** The press in the history: where the edge is taken by the finger, ms. Beside the frame the frame comes under it. */
    static long take(Area a,float x) {
        long t=a.past.time(x);
        return t<=a.now&&t>=a.now-a.span*1000L?a.now-t:a.span*500L;
    }

    /** The span for fingers that have moved apart by this much, from the one it was at the start. */
    static int spread(int from,float ratio) {
        double want=from/Math.max(.05,ratio);int best=SPANS[0];
        for(int s:SPANS)if(Math.abs(Math.log(s/want))<Math.abs(Math.log(best/want)))best=s;
        return best;
    }
    /** A tap reads a moment out; on the line itself it takes it away. */
    static void tap(Area a,float x,float near) { at=a.shows(at)&&Math.abs(a.x(at)-x)<=near?-1:a.time(x); }
}
