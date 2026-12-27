package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The menu on the screen: MenuCard with a finger on it. The state is asked for again after every tap and with every beat of the graph. */
final class MenuView extends View {
    private final CanvasPainter ink=new CanvasPainter();
    private final Canvas none=new Canvas();
    private final SettingsMenu.Host host;
    private final List<MenuCard.Zone> zones=new ArrayList<>();
    private final Map<String,Float> at=new HashMap<>();
    private MenuCard.Model model;private MenuCard.Zone held;private long drawn;

    MenuView(Context c,SettingsMenu.Host host) { super(c);this.host=host;model=SettingsMenu.of(host);setClickable(true); }
    /** The state may have changed. */
    void update() {
        model=SettingsMenu.of(host);
        setContentDescription("Меню. "+model.status);
        requestLayout();invalidate();
    }
    private float density() { return getResources().getDisplayMetrics().density*(Look.large?Look.LARGE:1); }
    @Override protected void onMeasure(int w,int h) {
        int wide=MeasureSpec.getSize(w);ink.canvas=none;
        setMeasuredDimension(wide,(int)Math.ceil(MenuCard.draw(ink,model,wide,density(),new ArrayList<>(),null)));
    }
    @Override protected void onDraw(Canvas c) {
        long now=android.os.SystemClock.uptimeMillis();float step=Math.min(.34f,(now-drawn)/160f);drawn=now;
        boolean moving=false;
        for(MenuCard.Group g:model.groups)for(MenuCard.Item i:g.items)if(i.kind==MenuCard.SWITCH) {
            float to=i.on?1:0,was=at.getOrDefault(i.title,to);
            was=was<to?Math.min(to,was+step):Math.max(to,was-step);
            at.put(i.title,was);i.at=was;moving|=was!=to;
        }
        zones.clear();ink.canvas=c;
        MenuCard.draw(ink,model,getWidth(),density(),zones,held);
        if(moving)postInvalidateOnAnimation();
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: held=MenuCard.find(zones,e.getX(),e.getY());drawn=android.os.SystemClock.uptimeMillis();invalidate();return true;
            case MotionEvent.ACTION_CANCEL: held=null;invalidate();return true; // The list is being moved.
            case MotionEvent.ACTION_UP:
                MenuCard.Zone z=held;held=null;invalidate();
                // What the finger went down on, though the list was drawn again meanwhile.
                if(z!=null&&e.getX()>=z.l&&e.getX()<z.r&&e.getY()>=z.t&&e.getY()<z.b) {
                    performClick();performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    z.act.run();update();
                }
                return true;
        }
        return true;
    }
    @Override public boolean performClick() { return super.performClick(); }
}
