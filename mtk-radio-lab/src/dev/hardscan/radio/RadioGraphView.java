package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** Android view of the graphic screen: RadioGraph drawn on a Canvas; its height follows the content. */
final class RadioGraphView extends View implements GraphPainter {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final float density;
    private Canvas canvas;
    private RadioState.Snap snap;
    private String hint;
    private int slot;
    private boolean carriers;
    private boolean resetScroll;
    private final OverviewHistory overview = new OverviewHistory();

    void showCarriers(boolean on) {
        if (on != carriers) resetScroll = true;
        carriers = on;
        requestLayout();
        invalidate();
    }

    void selectSlot(int slot) {
        if (slot != this.slot) resetScroll = true;
        this.slot = slot;
        requestLayout();
        invalidate();
    }

    RadioGraphView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    void show(RadioState.Snap s, String hint) {
        snap = s;
        if (s != null) overview.update(s);
        this.hint = hint;
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        canvas = null;
        float height = RadioGraph.draw(this, snap, width, density, hint, slot, carriers, overview);
        // Keep the scroll range across gaps, without retaining any previous readings.
        if (!resetScroll && getParent() instanceof android.widget.ScrollView) {
            View scroll = (View)getParent();
            if (scroll.getScrollY() > 0) height = Math.max(height, scroll.getHeight() + scroll.getScrollY());
        }
        resetScroll = false;
        setMeasuredDimension(width, (int)Math.ceil(height));
    }

    @Override protected void onDraw(Canvas c) {
        canvas = c;
        c.drawColor(RadioGraph.BG);
        RadioGraph.draw(this, snap, getWidth(), density, hint, slot, carriers, overview);
        canvas = null;
    }

    public void rect(float l, float t, float r, float b, float radius, int argb) {
        if (canvas == null) return;
        fill.setColor(argb);
        rect.set(l, t, r, b);
        if (radius > 0) canvas.drawRoundRect(rect, radius, radius, fill);
        else canvas.drawRect(rect, fill);
    }

    public void line(float x1, float y1, float x2, float y2, float width, int argb) {
        if (canvas == null) return;
        stroke.setColor(argb);
        stroke.setStrokeWidth(width);
        canvas.drawLine(x1, y1, x2, y2, stroke);
    }

    public void polyline(float[] xy, int n, float width, int argb) {
        if (canvas == null || n < 2) return;
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 1; i < n; i++) path.lineTo(xy[2 * i], xy[2 * i + 1]);
        stroke.setColor(argb);
        stroke.setStrokeWidth(width);
        canvas.drawPath(path, stroke);
    }

    public void polygon(float[] xy, int n, int argb) {
        if (canvas == null || n < 3) return;
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 1; i < n; i++) path.lineTo(xy[2 * i], xy[2 * i + 1]);
        path.close();
        fill.setColor(argb);
        canvas.drawPath(path, fill);
    }

    public float text(String s, float x, float y, float size, boolean bold, int argb, int align) {
        setText(size, bold);
        float w = text.measureText(s);
        if (canvas != null) {
            text.setColor(argb);
            canvas.drawText(s, align == CENTER ? x - w / 2 : align == RIGHT ? x - w : x, y, text);
        }
        return w;
    }

    public float measure(String s, float size, boolean bold) {
        setText(size, bold);
        return text.measureText(s);
    }

    private void setText(float size, boolean bold) {
        text.setTextSize(size);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }
}
