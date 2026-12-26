package dev.hardscan.radio;

/** What the finger did to the charts: the seconds they show and the moment that is read out. The same for all pages. */
final class ChartHand {
    private static final int[] SPANS={30,60,120,180,300};
    static int span=ExpertLte.SPAN;
    /** Of the clock of the points; −1 when nothing is read out. */
    static long at=-1;

    /** A chart as it was drawn last, for the touch. */
    static final class Area {
        final float left,top,right,bottom;final long now;final int span;final boolean zoom;
        Area(float left,float top,float right,float bottom,long now,int span,boolean zoom) { this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.now=now;this.span=span;this.zoom=zoom; }
        boolean has(float x,float y) { return x>=left&&x<=right&&y>=top&&y<=bottom; }
        long time(float x) { return now-Math.round((right-Math.max(left,Math.min(right,x)))/(right-left)*span*1000.); }
        float x(long at) { return right-(now-at)*(right-left)/(span*1000f); }
        boolean shows(long at) { return at>=0&&at<=now&&at>=now-span*1000L; }
    }
    private ChartHand() {}

    /** The span for fingers that have moved apart by this much, from the one it was at the start. */
    static int spread(int from,float ratio) {
        double want=from/Math.max(.05,ratio);int best=SPANS[0];
        for(int s:SPANS)if(Math.abs(Math.log(s/want))<Math.abs(Math.log(best/want)))best=s;
        return best;
    }
    /** A tap reads a moment out; on the line itself it takes it away. */
    static void tap(Area a,float x,float near) { at=a.shows(at)&&Math.abs(a.x(at)-x)<=near?-1:a.time(x); }
}
