package dev.hardscan.radio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Pages that follow the finger: the next one slides in beside the present one and both are only moved, not redrawn. */
final class PageSwipe extends FrameLayout {
    interface Pages {
        /** The page on the screen. */
        View current();
        /** Whether a sideways move starts at once; on the map it must be a quick flick, a held finger moves the map. */
        boolean map();
        /** The neighbour to the right (1) or left (−1), filled and visible. */
        View beside(int way);
        /** The neighbour takes the place, or the move was called off. */
        void settled(int way,boolean turned);
    }
    /** A finger that rests this long before it moves holds the map. */
    static final long HOLD_MS=180;
    private final Pages pages;
    private final float slop,flick;
    private VelocityTracker speed;
    private float downX,downY,from;
    private boolean decided,dragging;
    private View now,next;
    private int way;
    private ValueAnimator slide;

    PageSwipe(Context c,Pages pages) {
        super(c);
        this.pages=pages;
        ViewConfiguration v=ViewConfiguration.get(c);
        slop=v.getScaledTouchSlop();flick=350*getResources().getDisplayMetrics().density;
    }
    /** While it is true nothing should be drawn anew. */
    boolean busy() { return dragging||slide!=null; }

    /** 0 not yet known, 1 a turn of the page, −1 a move for the page itself. */
    static int decide(float x,float y,long heldMs,boolean map,float slop) {
        if(Math.hypot(x,y)<=slop)return map&&heldMs>=HOLD_MS?-1:0;
        if(Math.abs(x)<=1.5f*Math.abs(y))return -1;
        return map&&heldMs>=HOLD_MS?-1:1;
    }
    /** Whether the page is turned when the finger leaves: far enough, or quick, and not on the way back. */
    static boolean turns(float moved,float velocity,float width,int way,float flick) {
        float along=-moved*way,v=-velocity*way;
        return along>0&&(v>flick||along>width*.4f&&v>-flick);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        int a=e.getActionMasked();
        if(a==MotionEvent.ACTION_DOWN) {
            if(slide!=null)slide.end();
            downX=e.getX();downY=e.getY();decided=dragging=false;
            if(speed!=null)speed.recycle();
            speed=VelocityTracker.obtain();
        }
        if(speed!=null)speed.addMovement(e);
        if(a==MotionEvent.ACTION_POINTER_DOWN)decided=true; // Two fingers are for the map.
        if(a!=MotionEvent.ACTION_MOVE||decided)return false;
        int d=decide(e.getX()-downX,e.getY()-downY,e.getEventTime()-e.getDownTime(),pages.map(),slop);
        if(d==0)return false;
        decided=true;
        if(d<0)return false;
        dragging=true;from=e.getX();now=pages.current();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a=e.getActionMasked();
        if(!dragging) {
            // No child wanted the press: the moves come straight here.
            return a==MotionEvent.ACTION_DOWN||a==MotionEvent.ACTION_MOVE&&(onInterceptTouchEvent(e)||true);
        }
        speed.addMovement(e);
        if(a==MotionEvent.ACTION_MOVE)move(e.getX()-from);
        else if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL) {
            speed.computeCurrentVelocity(1000);
            float x=now.getTranslationX(),v=speed.getXVelocity();
            dragging=false;
            if(next!=null)glide(a==MotionEvent.ACTION_UP&&turns(x,v,getWidth(),way,flick),Math.abs(v));
        }
        return true;
    }
    private void move(float x) {
        int to=x<0?1:-1;
        if(x!=0&&(next==null||to!=way)) {
            if(next!=null) { next.setTranslationX(0);pages.settled(way,false); }
            way=to;next=pages.beside(way);
        }
        x=Math.max(-getWidth(),Math.min(getWidth(),x));
        place(x);
    }
    private void place(float x) {
        now.setTranslationX(x);
        if(next!=null)next.setTranslationX(x+way*getWidth());
    }
    void finish() { if(slide!=null)slide.end(); }
    /** The same slide without a finger, for the dots. */
    void turn(int way) {
        finish();
        if(dragging||getWidth()==0)return;
        now=pages.current();this.way=way;next=pages.beside(way);place(0);
        glide(true,0);
    }
    private void glide(boolean turned,float v) {
        float start=now.getTranslationX(),end=turned?-way*getWidth():0;
        long ms=(long)Math.max(90,Math.min(260,v>0?1.6f*1000*Math.abs(end-start)/Math.max(v,2*flick):260));
        slide=ValueAnimator.ofFloat(start,end);
        slide.setDuration(ms);
        slide.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
        slide.addUpdateListener(q->place((Float)q.getAnimatedValue()));
        slide.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator q) {
                slide=null;
                View a=now,b=next;next=null;
                pages.settled(way,turned);
                a.setTranslationX(0);b.setTranslationX(0);
            }
        });
        slide.start();
    }
}
