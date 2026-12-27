package dev.hardscan.radio;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.*;

/** All the pages of the network as small pictures, to be put in another order with the finger, as icons on a home screen. */
final class PageBoard extends View {
    interface Host {
        /** Draws the page 360 wide and 576 high, at density 1. */
        void draw(GraphPainter p,int page);
        void open(int page);
        /** The order has changed: keep it. */
        void changed();
    }
    static final int WIDE=360,HIGH=(int)(WIDE*PageOrder.Grid.SHAPE);
    private static final String[] BUTTONS={"Как было","Готово"};
    private final Host host;private final int set,now;
    private final boolean bare;
    private final Runnable close;
    private final List<Integer> pages;
    private final HelpView.Ink ink=new HelpView.Ink();
    private final Map<Integer,Bitmap> pictures=new HashMap<>();
    private final Map<Integer,float[]> at=new HashMap<>();
    private final Paint smooth=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF box=new RectF();
    private final float d=getResources().getDisplayMetrics().density;
    private final int slop;
    private PageOrder.Grid grid;
    private int inTop,inBottom,held=-1,button=-1;
    private boolean dragged;
    private float downX,downY,x,y,grabX,grabY;
    private long drawn;

    private PageBoard(Activity a,int set,int now,boolean bare,Host host,Runnable close) {
        super(a);this.set=set;this.now=now;this.bare=bare;this.host=host;this.close=close;
        pages=PageOrder.shown(set,bare);slop=ViewConfiguration.get(a).getScaledTouchSlop();
        setContentDescription("Порядок страниц");
        setOnApplyWindowInsetsListener((v,in)->{ inTop=in.getSystemWindowInsetTop();inBottom=in.getSystemWindowInsetBottom();lay();return in; });
    }
    /** now: the page on the screen. */
    static Dialog show(Activity a,int set,int now,boolean bare,Host host) {
        Dialog box=new Dialog(a,android.R.style.Theme_Material_NoActionBar);
        PageBoard v=new PageBoard(a,set,now,bare,host,box::dismiss);
        box.setContentView(v);
        if(box.getWindow()!=null)box.getWindow().setBackgroundDrawable(new ColorDrawable(Look.fill(RadioGraph.BG)));
        box.show();
        return box;
    }
    static String net(int set) { return set==GsmSwitch.GSM?"2G":set==GsmSwitch.UMTS?"3G":set==GsmSwitch.LTE?"4G":set==GsmSwitch.NSA?"5G вместе с 4G":"5G"; }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { lay(); }
    private void lay() {
        if(getWidth()==0||getHeight()==0)return;
        PageOrder.Grid old=grid;
        grid=new PageOrder.Grid(pages.size(),4*d,inTop+56*d,getWidth()-4*d,getHeight()-inBottom-60*d,10*d,16*d);
        if(old==null||old.tileW!=grid.tileW) { pictures.clear();at.clear(); }
        invalidate();
    }
    private Bitmap picture(int page) {
        Bitmap b=Bitmap.createBitmap(Math.max(1,(int)grid.tileW),Math.max(1,(int)grid.tileH),Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);
        c.drawColor(Look.fill(ExpertLte.BG));c.scale(b.getWidth()/(float)WIDE,b.getWidth()/(float)WIDE);
        HelpView.Ink p=new HelpView.Ink();p.canvas=c;
        try { host.draw(p,page); } catch(RuntimeException e) { /* The name under it is enough. */ }
        return b;
    }
    private float buttonTop() { return getHeight()-inBottom-52*d; }

    @Override protected void onDraw(Canvas c) {
        if(grid==null)return;
        long time=android.os.SystemClock.uptimeMillis();float step=1-(float)Math.exp(-Math.min(50,time-drawn)/60f);drawn=time;
        boolean again=false;
        ink.canvas=c;
        float w=getWidth();
        ExpertLte.text(ink,d,"Порядок страниц · "+net(set),w/2,inTop+24*d,17,false,RadioGraph.TEXT,GraphPainter.CENTER,w-16*d);
        ExpertLte.text(ink,d,"Перетащите страницу пальцем. Нажатие открывает её",w/2,inTop+43*d,12,false,RadioGraph.DIM,GraphPainter.CENTER,w-16*d);
        // One new picture a frame: the board opens at once.
        for(int page:pages)if(!pictures.containsKey(page)) { pictures.put(page,picture(page));again=true;break; }
        for(int turn=0;turn<2;turn++)for(int i=0;i<pages.size();i++) {
            int page=pages.get(i);boolean up=page==held&&dragged;
            if(up!=(turn==1))continue;
            float[] q=at.get(page);
            float toX=grid.x(i),toY=grid.y(i);
            if(q==null)at.put(page,q=new float[]{toX,toY});
            if(up) { q[0]=x-grabX;q[1]=y-grabY; }
            else {
                q[0]+=(toX-q[0])*step;q[1]+=(toY-q[1])*step;
                if(Math.abs(toX-q[0])+Math.abs(toY-q[1])<1) { q[0]=toX;q[1]=toY; } else again=true;
            }
            tile(c,page,i,q[0],q[1],up);
        }
        float t=buttonTop();
        for(int i=0;i<2;i++) {
            float l=8*d+i*(w-8*d)/2,r=l+(w-8*d)/2-8*d;
            Relief.card(ink,d,l,t,r,t+44*d,10*d,button==i?0xff4a5058:i==1?0xff1f5f6b:0xff2a2e34);
            ExpertLte.text(ink,d,BUTTONS[i],(l+r)/2,t+28*d,15,false,RadioGraph.TEXT,GraphPainter.CENTER,r-l-12*d);
        }
        if(again)postInvalidateOnAnimation();
    }
    private void tile(Canvas c,int page,int place,float l,float t,boolean up) {
        float k=up?1.12f:1,w=grid.tileW*k,h=grid.tileH*k;
        l-=(w-grid.tileW)/2;t-=(h-grid.tileH)/2;
        ink.rect(l-1.5f*d,t-1.5f*d,l+w+1.5f*d,t+h+1.5f*d,5*d,up?0xff13c5dd:page==now?0xff88b324:0xff4a4a4a);
        Bitmap b=pictures.get(page);
        box.set(l,t,l+w,t+h);
        if(b==null)ink.rect(l,t,l+w,t+h,4*d,ExpertLte.BG);else c.drawBitmap(b,null,box,smooth);
        ExpertLte.text(ink,d,fit(ink,(place+1)+" · "+name(set,page),8*d,grid.cellW-4*d),l+w/2,t+h+12*d,10,false,up||page==now?RadioGraph.TEXT:RadioGraph.DIM,GraphPainter.CENTER,grid.cellW-4*d);
    }
    static String fit(GraphPainter p,String s,float size,float room) {
        if(p.measure(s,size,false)<=room)return s;
        while(s.length()>1&&p.measure(s+"…",size,false)>room)s=s.substring(0,s.length()-1);
        return s.trim()+"…";
    }
    /** Without the network, which stands above. */
    static String name(int set,int page) { return GsmSwitch.title(set,page).replaceFirst("^(LTE|NSA|NR|GSM|GPRS|WCDMA|EUTRA|UTRA) ",""); }

    private int tileAt(float x,float y) {
        int i=grid.at(x,y,pages.size());
        return x>=grid.x(i)-6*d&&x<=grid.x(i)+grid.tileW+6*d&&y>=grid.y(i)-4*d&&y<=grid.y(i)+grid.tileH+16*d?i:-1;
    }
    private int buttonAt(float x,float y) { float t=buttonTop();return y<t||y>t+44*d?-1:x<getWidth()/2f?0:1; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if(grid==null)return false;
        x=e.getX();y=e.getY();
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX=x;downY=y;dragged=false;button=buttonAt(x,y);
                int i=button>=0?-1:tileAt(x,y);
                held=i<0?-1:pages.get(i);
                if(i>=0) { grabX=x-grid.x(i);grabY=y-grid.y(i); }
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if(held<0)return true;
                if(!dragged) {
                    if(Math.hypot(x-downX,y-downY)<=slop)return true;
                    dragged=true;performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                int to=grid.at(x-grabX+grid.tileW/2,y-grabY+grid.tileH/2,pages.size());
                if(pages.get(to)!=held) { pages.remove((Integer)held);pages.add(to,held);performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
                break;
            case MotionEvent.ACTION_UP: {
                int page=held,b=button;boolean moved=dragged;
                held=button=-1;dragged=false;
                if(moved)keep();
                else if(b>=0&&b==buttonAt(x,y)) {
                    performClick();
                    if(b==1)close.run();
                    else { PageOrder.reset(set);pages.clear();pages.addAll(PageOrder.shown(set,bare));host.changed(); }
                } else if(page>=0&&Math.hypot(x-downX,y-downY)<=slop) { performClick();close.run();host.open(page); }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                if(dragged)keep();
                held=button=-1;dragged=false;break;
            default:return true;
        }
        drawn=android.os.SystemClock.uptimeMillis();
        invalidate();
        return true;
    }
    private void keep() { PageOrder.put(set,pages);host.changed(); }
    @Override public boolean performClick() { return super.performClick(); }
}
