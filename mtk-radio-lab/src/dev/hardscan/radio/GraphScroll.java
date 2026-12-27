package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.widget.ScrollView;

/** Scrolls a page; a line that the edge of the glass would cut is hidden until it fits. */
final class GraphScroll extends ScrollView {
    private final RadioGraphView page;
    private final Paint cover=new Paint();
    GraphScroll(Context c,RadioGraphView page) {
        super(c);this.page=page;
        setFillViewport(true);
        addView(page,new LayoutParams(-1,-2));
    }
    @Override protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        int top=getScrollY(),bottom=top+getHeight();
        // Only this view is drawn again for the next step, the page under it stays as recorded.
        if(page.run(c,top,bottom))postInvalidateDelayed(33);
        cover.setColor(page.ground());
        float low=page.lower(bottom),high=top==0?0:page.upper(top);
        if(low<bottom)c.drawRect(0,low,getWidth(),bottom,cover);
        if(high>top)c.drawRect(0,top,getWidth(),high,cover);
    }
}
