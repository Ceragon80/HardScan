package dev.hardscan.radio;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ScrollView;

/** HelpCard in a window at the bottom of the screen; the value in it goes on as on the page. */
final class HelpView extends View {
    /** The colours of the light look, as on the pages. */
    private static final class Ink extends CanvasPainter {
        @Override public void rect(float l,float t,float r,float b,float radius,int c) { super.rect(l,t,r,b,radius,Look.fill(c)); }
        @Override public void shade(float l,float t,float r,float b,float radius,int from,int to,boolean down) { super.shade(l,t,r,b,radius,Look.fill(from),Look.fill(to),down); }
        @Override public void line(float a,float b,float c,float e,float width,int color) { super.line(a,b,c,e,width,Look.ink(color)); }
        @Override public float text(String s,float x,float y,float size,boolean bold,int c,int align) { return super.text(s,x,y,size,bold,Look.ink(c),align); }
    }
    private final Ink ink=new Ink();
    private final Canvas none=new Canvas();
    private Help.Now now;
    private HelpView(Activity a,Help.Now now) { super(a);this.now=now; }
    private float density() { return getResources().getDisplayMetrics().density*(Look.large?Look.LARGE:1); }
    @Override protected void onMeasure(int w,int h) {
        int wide=MeasureSpec.getSize(w);ink.canvas=none;
        setMeasuredDimension(wide,(int)Math.ceil(HelpCard.draw(ink,now,wide,density(),0)));
    }
    @Override protected void onDraw(Canvas c) { ink.canvas=c;HelpCard.draw(ink,now,getWidth(),density(),getHeight()); }

    static Dialog show(Activity a,RadioGraphView page,Help.Now first) {
        HelpView v=new HelpView(a,first);
        ScrollView scroll=new ScrollView(a);scroll.setVerticalScrollBarEnabled(false);scroll.addView(v);
        Dialog box=new Dialog(a,android.R.style.Theme_Material_Dialog_NoActionBar);
        box.setContentView(scroll);box.setCanceledOnTouchOutside(true);
        v.setContentDescription(first.entry.title+". "+String.join(", ",first.values)+". "+first.entry.text);
        v.setOnClickListener(x->box.dismiss());
        Window window=box.getWindow();
        if(window!=null) {
            window.setBackgroundDrawable(new ColorDrawable(0));window.setGravity(Gravity.BOTTOM);window.setDimAmount(.45f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        page.live=n->{ v.now=n;v.requestLayout();v.invalidate(); };
        box.setOnDismissListener(x->page.live=null);
        box.show();
        v.setAlpha(0);v.setTranslationY(48*v.density());
        v.animate().alpha(1).translationY(0).setDuration(200).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        return box;
    }
}
