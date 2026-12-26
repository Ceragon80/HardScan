package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** One dot for each page and a diamond for the map: a tap goes to the page, a finger led along them leafs through all. */
final class PageDots extends View {
    interface Pick {
        /** A page by its place; led is true while the finger goes along the dots. */
        void page(int place,boolean led);
    }
    private final Pick pick;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d,slop;
    private String[] names={};
    private int chosen,under=-1;
    private float downX;
    private boolean led;

    PageDots(Context c,Pick pick) {
        super(c);this.pick=pick;
        d=c.getResources().getDisplayMetrics().density;slop=ViewConfiguration.get(c).getScaledTouchSlop();
        paint.setTextAlign(Paint.Align.CENTER);
    }
    void set(String[] names,int chosen) {
        if(java.util.Arrays.equals(names,this.names)&&chosen==this.chosen)return;
        this.names=names;this.chosen=chosen;
        setContentDescription(names[chosen]+": "+(chosen+1)+" из "+names.length+". Выбрать экран");
        invalidate();
    }

    /** Between two dots; they spread over the whole width when there are many. */
    static float step(float width,int n,float most) { return Math.min(most,width/n); }
    /** The dot nearest to the finger; beyond the ends the last one there. */
    static int place(float x,float width,int n,float most) {
        float s=step(width,n,most);
        return Math.max(0,Math.min(n-1,(int)Math.floor((x-(width-s*n)/2)/s)));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if(names.length==0)return false;
        int at=place(e.getX(),getWidth(),names.length,24*d);
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX=e.getX();led=false;under=at;
                postDelayed(hold,ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                if(under<0||!led&&Math.abs(e.getX()-downX)<=slop)return true;
                removeCallbacks(hold);
                if(led&&at==under)return true;
                led=true;under=at;
                if(at!=chosen) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);pick.page(at,true); }
                break;
            case MotionEvent.ACTION_UP:
                removeCallbacks(hold);
                if(!led&&under>=0&&under!=chosen)pick.page(under,false);
                under=-1;break;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(hold);under=-1;break;
            default:return true;
        }
        invalidate();
        return true;
    }
    /** A finger that rests opens the list of all pages. */
    private final Runnable hold=()->{ under=-1;led=false;invalidate();performClick(); };

    @Override protected void onDraw(Canvas c) {
        int n=names.length;
        if(n==0)return;
        float s=step(getWidth(),n,24*d),left=(getWidth()-s*n)/2,y=getHeight()*.68f;
        for(int i=0;i<n;i++) {
            float x=left+s*(i+.5f),r=(i==chosen?4.6f:3.2f)*d;
            paint.setColor(Look.ink(i==chosen?0xff13c5dd:0xff5a5a5a));
            if(i==n-1) { c.save();c.rotate(45,x,y);c.drawRect(x-r,y-r,x+r,y+r,paint);c.restore(); }
            else c.drawCircle(x,y,r,paint);
        }
        // The name of the dot under the finger, else of the page itself.
        paint.setTextSize(11*d);paint.setColor(Look.ink(under>=0?0xfff0f0f0:RadioGraph.DIM));
        String t=names[under>=0?under:chosen];
        float half=Math.min(getWidth()/2f,paint.measureText(t)/2),x=under>=0?left+s*(under+.5f):getWidth()/2f;
        c.drawText(t,Math.max(half,Math.min(getWidth()-half,x)),getHeight()*.38f,paint);
    }
}
