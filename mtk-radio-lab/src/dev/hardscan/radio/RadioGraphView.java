package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.View;
import android.os.SystemClock;
import org.json.JSONObject;
import org.json.JSONException;

/** Android view of the graphic screen: RadioGraph drawn on a Canvas; its height follows the content. */
final class RadioGraphView extends View implements GraphPainter {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private float density;
    private Canvas canvas;
    private RadioState.Snap snap;
    private String hint;
    private int slot;
    private int expert=-1;
    /** Which set of pages: GsmSwitch.LTE, GSM, UMTS or NR. */
    private int set;
    private boolean resetScroll;
    private OverviewHistory overview = new OverviewHistory();
    /** The page that slides in shows the same history as the one it comes beside. */
    void share(RadioGraphView other) { overview=other.overview; }
    java.util.function.Supplier<ScreenAudit> screenAudit;
    private JSONObject displayed;
    private final Rect visible = new Rect();
    private String source = "android_only";


    void showExpert(int page,int set) {
        if (expert != page || this.set != set) resetScroll=true;
        expert=page;
        this.set=set;
        setContentDescription(page<0?null:GsmSwitch.titles(set)[page]);
        requestLayout();
        invalidate();
    }

    private static final class Row {
        final Object item;final float top,bottom;
        Row(Object item,float top,float bottom) { this.item=item;this.top=top;this.bottom=bottom; }
    }
    private final java.util.ArrayList<Row> rows=new java.util.ArrayList<>();
    java.util.function.Consumer<Object> opened;
    private Object pressed;
    private float pressX,pressY;
    /** Every text of the last drawing, for the explanation by a long press. */
    private final java.util.ArrayList<Help.Word> words=new java.util.ArrayList<>();
    java.util.function.Consumer<Help.Now> explain;
    /** While the explanation is open it is told the value of every new drawing. */
    java.util.function.Consumer<Help.Now> live;
    private Help.Now asked;
    private float askedX,askedY;
    private String net() { return expert<0||set==GsmSwitch.LTE?"4G":set==GsmSwitch.GSM?"2G":set==GsmSwitch.NR||set==GsmSwitch.NSA?"5G":"3G"; }
    private void again() {
        if(live==null||asked==null)return;
        Help.Now n=Help.now(net(),words,neighbours,askedX,askedY,density);
        if(n==null||!n.entry.title.equals(asked.entry.title)||n.values.equals(asked.values))return;
        asked=n;
        java.util.function.Consumer<Help.Now> to=live;post(()->{ if(live==to)to.accept(n); });
    }
    private final Runnable hold=this::explainPressed;
    private void explainPressed() {
        if(explain==null)return;
        Help.Now e=Help.now(net(),words,neighbours,pressX,pressY,density);
        held=true;
        if(arrange!=null&&!slides)keep(); // A held finger trembles: until it goes far, the page stays.
        if(e==null)return;
        pressed=null; // The release must not open the row as well.
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        asked=e;askedX=pressX;askedY=pressY;
        explain.accept(e);
    }
    private void release() { removeCallbacks(hold);removeCallbacks(longer); }
    /** Held on: the pages are to be put in another order. */
    Runnable arrange;
    static final long ARRANGE_MS=5000;
    private final Runnable longer=this::arrangeHeld;
    private void arrangeHeld() {
        if(arrange==null)return;
        held=true;pressed=null;performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        arrange.run();
    }
    @Override protected void onDetachedFromWindow() { release();super.onDetachedFromWindow(); }

    @Override public void touch(Object item,float top,float bottom) { if(canvas!=null)rows.add(new Row(item,top,bottom)); }

    @Override public void chart(ChartHand.Area area) { if(canvas!=null)charts.add(area);else { measured++;tall=area.bottom-area.top; } }
    /** While measuring: how many charts the page has and the height of the last one. */
    private int measured;
    private float tall,give;
    /** The visible height the page was measured for. */
    private int port;
    @Override public float give() { return give; }
    /** Top and bottom of every text and low bar outside the charts, for the edges of the glass. */
    private final java.util.ArrayList<float[]> things=new java.util.ArrayList<>();
    private void things() {
        for(Help.Word x:words)things.add(new float[]{x.top,x.bottom});
        things.removeIf(t->{ for(ChartHand.Area c:charts)if(t[0]>=c.top-1&&t[1]<=c.bottom+1)return true;return false; });
    }
    float lower(float edge) { return PageEdge.lower(edge,things,64*density); }
    float upper(float edge) { return PageEdge.upper(edge,things,64*density); }
    int ground() { return Look.fill(expert>=0?ExpertLte.BG:RadioGraph.BG); }
    @Override public void invalidate() { super.invalidate();if(getParent() instanceof GraphScroll)((View)getParent()).invalidate(); }
    private final java.util.ArrayList<ChartHand.Area> charts=new java.util.ArrayList<>();
    /** The names of the lines, left, top, right, bottom. */
    private final java.util.LinkedHashMap<String,float[]> legends=new java.util.LinkedHashMap<>();
    @Override public void legend(String key,float left,float top,float right,float bottom) { if(canvas!=null)legends.put(key,new float[]{left,top,right,bottom}); }
    /** The name under the finger, or the nearest one a few points above or below. */
    private String named(float x,float y) {
        String best=null;float least=7*density;
        for(java.util.Map.Entry<String,float[]> e:legends.entrySet()) {
            float[] b=e.getValue();float off=Math.max(0,Math.max(b[1]-y,y-b[3]));
            if(x>=b[0]&&x<b[2]&&off<least) { best=e.getKey();least=off; }
        }
        return best;
    }
    /** A line was switched off or on. */
    Runnable toggled;
    /** The chart under the first finger; the line of the read-out in the hand; fingers on a chart: their distance and the span at the start. */
    private ChartHand.Area chart;
    private boolean led,moved,held;
    /** The slider is in the hand, taken so far from the finger. */
    private boolean slides;
    private float beside;
    /** The slider was let go. */
    Runnable slid;
    private float apart;
    private int spanFrom;
    /** The finger is for the chart: neither the page turns nor the list scrolls. */
    private void keep() { if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true); }
    private static float distance(android.view.MotionEvent e) { return (float)Math.max(1,Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1))); }

    /** The item under the finger at the moment of the press: the list may have moved by the release. */
    @Override public boolean onTouchEvent(android.view.MotionEvent e) {
        int a=e.getActionMasked();
        if(a==android.view.MotionEvent.ACTION_DOWN) {
            pressed=null;pressX=e.getX();pressY=e.getY();chart=null;led=moved=held=slides=false;apart=0;
            for(Row r:rows)if(pressY>=r.top&&pressY<r.bottom)pressed=r.item;
            for(ChartHand.Area c:charts)if(c.has(pressX,pressY)||c.zoom&&pressY>=c.top&&pressY<=c.bottom+16*density&&Math.abs(c.cut-pressX)<=22*density)chart=c;
            float line=chart!=null&&chart.zoom&&chart.shows(ChartHand.at)?Math.abs(chart.x(ChartHand.at)-pressX):Float.MAX_VALUE;
            if(chart!=null&&chart.zoom&&Math.abs(chart.cut-pressX)<=Math.min(22*density,line)) { slides=true;beside=chart.cut-pressX;keep(); }
            else if(chart!=null&&chart.zoom&&chart.shows(ChartHand.at)&&Math.abs(chart.x(ChartHand.at)-pressX)<=24*density) { led=true;keep(); }
            release();
            if(!led) { postDelayed(hold,android.view.ViewConfiguration.getLongPressTimeout());if(arrange!=null)postDelayed(longer,ARRANGE_MS); }
            return true;
        }
        int slop=android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
        if(a==android.view.MotionEvent.ACTION_POINTER_DOWN)removeCallbacks(longer);
        if(held&&!slides&&!moved&&arrange!=null&&a==android.view.MotionEvent.ACTION_MOVE) {
            if(Math.hypot(e.getX()-pressX,e.getY()-pressY)<=32*density)return true;
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
        }
        if(a==android.view.MotionEvent.ACTION_POINTER_DOWN&&e.getPointerCount()==2&&chart!=null&&chart.zoom) {
            slides=false;keep();release();pressed=null;led=false;moved=true;apart=distance(e);spanFrom=ChartHand.span;
            return true;
        }
        if(apart>0) {
            if(a==android.view.MotionEvent.ACTION_MOVE&&e.getPointerCount()>1) {
                int to=ChartHand.spread(spanFrom,distance(e)/apart);
                if(to!=ChartHand.span) { ChartHand.span=to;performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);requestLayout();invalidate(); }
            }
            return true;
        }
        if(Math.abs(e.getX()-pressX)>slop||Math.abs(e.getY()-pressY)>slop) {
            // Up and down the page scrolls.
            if(slides&&!moved&&Math.abs(e.getY()-pressY)>Math.abs(e.getX()-pressX)&&getParent()!=null) { slides=false;getParent().requestDisallowInterceptTouchEvent(false); }
            moved=true;
        }
        if(slides&&moved) {
            release();pressed=null;
            if(a==android.view.MotionEvent.ACTION_MOVE) { ChartHand.slide(chart,e.getX()+beside);invalidate(); }
            else if(slid!=null)slid.run();
            return true;
        }
        if(led) {
            if(a==android.view.MotionEvent.ACTION_MOVE&&moved) { ChartHand.at=chart.time(e.getX());invalidate(); }
            else if(a==android.view.MotionEvent.ACTION_UP&&!moved) { ChartHand.at=-1;invalidate(); }
            return true;
        }
        if(a==android.view.MotionEvent.ACTION_CANCEL||moved) { pressed=null;release(); }
        else if(a==android.view.MotionEvent.ACTION_UP) {
            release();
            String name=held?null:named(pressX,pressY);
            if(name!=null&&(chart==null||!chart.has(pressX,pressY))) {
                pressed=null;ChartHand.toggle(name);performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                if(toggled!=null)toggled.run();
                invalidate();
            } else if(pressed!=null)performClick();
            else if(chart!=null&&chart.zoom&&!held) { ChartHand.tap(chart,pressX,24*density);invalidate(); }
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        Object item=pressed;pressed=null;
        if(item==null||opened==null)return false;
        opened.accept(item);
        return true;
    }

    private String failure;

    /** A mistake in one page must not close the application, nor keep it from starting on that page. */
    private float render(float width,float screen) {
        try { return page(width,screen); }
        catch(RuntimeException e) {
            steady.drop();only.drop();
            StackTraceElement[] at=e.getStackTrace();
            String where=at.length==0?"":at[0].getFileName()+":"+at[0].getLineNumber();
            for(StackTraceElement x:at)if(x.getClassName().startsWith("dev.hardscan.")) { where=x.getFileName()+":"+x.getLineNumber();break; }
            String text=e.getClass().getSimpleName()+" · "+where;
            if(!text.equals(failure))android.util.Log.e("RadioLab","page "+expert,e);
            failure=text;
            float d=density,h=Math.max(screen,160*d);
            rect(0,0,width,h,0,RadioGraph.BG);
            text("Ошибка страницы. Пришлите снимок экрана",width/2,60*d,14*d,false,RadioGraph.TEXT,CENTER);
            text(text,width/2,84*d,11*d,false,RadioGraph.RED,CENTER);
            text("Другие страницы работают: листайте или ☰",width/2,108*d,12*d,false,RadioGraph.DIM,CENTER);
            return h;
        }
    }

    private final Steady steady=new Steady(this);private final Compact only=new Compact(this);
    /** Only what has a reading, or every row in its place. */
    static boolean compact;
    private String key() { return set==GsmSwitch.UMTS?ExpertUmts.KEYS[expert]:set==GsmSwitch.NR?ExpertNr.KEYS[expert]:set==GsmSwitch.NSA?ExpertNr.NSA_KEYS[expert]:set==GsmSwitch.GSM?ExpertGsm.KEYS[expert]:ExpertLte.KEYS[expert]; }
    private float page(float width,float screen) {
        // The lists of messages move by themselves; everything else keeps its place.
        if(expert<0||snap==null||key().matches("signaling|events|faults"))return page(this,width,screen);
        if(compact) { only.begin(width,density);return only.end(page(only,width,screen)); }
        steady.begin(set+"/"+key()+"/"+slot+(snap.androidOnly?"/phone":""),width,density,System.currentTimeMillis());
        Steady.owners(steady,snap,slot);
        return steady.end(page(steady,width,screen));
    }
    private float page(GraphPainter p,float width,float screen) {
        return expert>=0?draw(p,expert,set,width,density,screen)
            :RadioGraph.draw(this,snap,width,density,hint,slot,false,overview);
    }

    private float draw(GraphPainter p,int page,int set,float width,float d,float screen) {
        return set==GsmSwitch.UMTS?ExpertUmts.draw(p,snap,slot,page,width,d,screen):set==GsmSwitch.NR||set==GsmSwitch.NSA?ExpertNr.draw(p,snap,overview,slot,set==GsmSwitch.NSA,page,width,d,screen)
            :set==GsmSwitch.GSM?ExpertGsm.draw(p,snap,slot,page,width,d,screen):ExpertLte.draw(p,snap,overview,slot,page,width,d,screen);
    }
    /** Any page with the present readings, for a small picture of it. */
    void small(GraphPainter p,int page,int set,float width,float screen) { draw(p,page,set,width,1,screen); }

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

    void show(RadioState.Snap s, String hint, String source) {
        this.source=source;
        snap = s;
        if (s != null) overview.update(s);
        this.hint = hint;
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        density = getResources().getDisplayMetrics().density * (Look.large ? Look.LARGE : 1);
        canvas = null;
        // ScrollView measures a page shorter than itself again with its own height.
        // A longer one is asked without a mode: the size, or the parent, tells what is visible.
        port = MeasureSpec.getSize(h);
        if (port == 0 && getParent() instanceof View && ((View)getParent()).getHeight() > 0) port = ((View)getParent()).getHeight();
        give = 0; measured = 0;
        float height = render(width, port);
        if (measured == 1) {
            give = PageEdge.give(height, port, tall, ExpertLte.LEAST * density);
            if (give > 0) height = render(width, port);
        }
        height = Math.max(port, height);
        // Keep the scroll range across gaps, without retaining any previous readings.
        if (!resetScroll && getParent() instanceof android.widget.ScrollView) {
            View scroll = (View)getParent();
            if (scroll.getScrollY() > 0) height = Math.max(height, scroll.getHeight() + scroll.getScrollY());
        }
        resetScroll = false;
        setMeasuredDimension(width, (int)Math.ceil(height));
    }

    @Override protected void onDraw(Canvas c) {
        ScreenAudit audit=screenAudit==null?null:screenAudit.get();
        if(audit!=null && audit.active() && snap!=null) {
            if(!getLocalVisibleRect(visible)) visible.setEmpty();
            displayed=new JSONObject();
        }
        try {
            canvas = c;
            rows.clear();words.clear();charts.clear();legends.clear();things.clear();lines.clear();neighbours.clear();
            c.drawColor(Look.fill(expert>=0?ExpertLte.BG:RadioGraph.BG));
            render(getWidth(), port);
            things();again();
            if(displayed!=null) writeScreen(audit);
        } finally {
            canvas = null;
            displayed = null;
        }
    }

    private void writeScreen(ScreenAudit audit) {
        try {
            RadioState.Sim sim=snap.sims[slot];
            JSONObject meta=new JSONObject().put("sim",slot+1).put("pane",expert>=0?set==GsmSwitch.UMTS?"umts_"+ExpertUmts.KEYS[expert]:set==GsmSwitch.NR?"nr_"+ExpertNr.KEYS[expert]:set==GsmSwitch.NSA?"nsa_"+ExpertNr.NSA_KEYS[expert]:set==GsmSwitch.GSM?"gsm_"+ExpertGsm.KEYS[expert]:"lte_"+ExpertLte.KEYS[expert]:"overview")
                .put("source",source).put("values",displayed);
            if(sim.earfcn>=0) meta.put("earfcn",sim.earfcn);
            if(sim.pci>=0) meta.put("pci",sim.pci);
            if(expert==7&&set==GsmSwitch.LTE || expert<0) {
                JSONObject ta=displayed.optJSONObject("ta_em");
                String shown=ta==null?"—":ta.optString("shown","—");
                String reason=!snap.fromModem?"not_modem":!sim.empty()&&!sim.lte()?"not_lte"
                    : !"—".equals(shown)&&!ExpertLte.NA.equals(shown)?shown.contains("↺")?"last_value":"shown":sim.emMacTaReason;
                meta.put("taReason",reason);
                if(snap.unassignedEmTa!=null) meta.put("emEarfcn",snap.unassignedEmTa.earfcn)
                    .put("emPci",snap.unassignedEmTa.pci);
            }
            audit.accept(SystemClock.elapsedRealtime(),meta.toString());
        } catch(JSONException ignored) { /* Typed telemetry must not break drawing. */ }
    }

    @Override public void observation(String key,String shown,float baseline) {
        if(displayed==null || !UiScreenTrace.accepts(key,shown)) return;
        try {
            displayed.put(key,new JSONObject().put("shown",shown)
                .put("visible",baseline>=visible.top && baseline<visible.bottom).put("state",UiScreenTrace.state(shown)));
        } catch(JSONException ignored) {}
    }

    public void rect(float l, float t, float r, float b, float radius, int argb) {
        if (canvas == null) return;
        fill.setColor(Look.fill(argb));
        rect.set(l, t, r, b);
        if (b - t <= 44 * density && r - l > 8 * density) things.add(new float[]{t, b});
        if (radius > 0) canvas.drawRoundRect(rect, radius, radius, fill);
        else canvas.drawRect(rect, fill);
    }

    @Override public void shade(float l, float t, float r, float b, float radius, int from, int to, boolean down) {
        if (canvas == null) return;
        if (b - t <= 44 * density && b - t > 6 * density && r - l > 8 * density) things.add(new float[]{t, b});
        rect.set(l, t, r, b);
        fill.setColor(0xff000000);
        fill.setShader(new LinearGradient(l, t, down ? l : r, down ? b : t, Look.fill(from), Look.fill(to), Shader.TileMode.CLAMP));
        if (radius > 0) canvas.drawRoundRect(rect, radius, radius, fill);
        else canvas.drawRect(rect, fill);
        fill.setShader(null);
    }

    @Override public void curve(float[] xy, int n, float width, int argb, float bottom) {
        if (canvas == null || n < 2) return;
        int c = Look.ink(argb);
        float top = bottom;
        for (int i = 0; i < n; i++) top = Math.min(top, xy[2 * i + 1]);
        trace(xy, n);
        path.lineTo(xy[2 * n - 2], bottom);
        path.lineTo(xy[0], bottom);
        path.close();
        fill.setColor(0xff000000);
        fill.setShader(new LinearGradient(0, top, 0, Math.max(top + 1, bottom), c & 0xffffff | 0x2a000000, c & 0xffffff, Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);
        trace(xy, n);
        stroke.setColor(c & 0xffffff | 0x30000000);
        stroke.setStrokeWidth(3.4f * width);
        canvas.drawPath(path, stroke);
        stroke.setColor(c);
        stroke.setStrokeWidth(width);
        canvas.drawPath(path, stroke);
    }

    @Override public void body(float[] xy, int n, float top, float bottom, int argb) {
        if (canvas == null || n < 3) return;
        trace(xy, n);
        path.close();
        fill.setColor(0xff000000);
        fill.setShader(new LinearGradient(0, top, 0, bottom, Look.fill(Relief.lit(argb, .18f)), Look.fill(Relief.dim(argb, .42f)), Shader.TileMode.CLAMP));
        canvas.drawPath(path, fill);
        fill.setShader(null);
    }

    private void trace(float[] xy, int n) {
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 1; i < n; i++) path.lineTo(xy[2 * i], xy[2 * i + 1]);
    }

    public void line(float x1, float y1, float x2, float y2, float width, int argb) {
        if (canvas == null) return;
        stroke.setColor(Look.ink(argb));
        stroke.setStrokeWidth(width);
        canvas.drawLine(x1, y1, x2, y2, stroke);
    }

    public void polyline(float[] xy, int n, float width, int argb) {
        if (canvas == null || n < 2) return;
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 1; i < n; i++) path.lineTo(xy[2 * i], xy[2 * i + 1]);
        stroke.setColor(Look.ink(argb));
        stroke.setStrokeWidth(width);
        canvas.drawPath(path, stroke);
    }

    public void polygon(float[] xy, int n, int argb) {
        if (canvas == null || n < 3) return;
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 1; i < n; i++) path.lineTo(xy[2 * i], xy[2 * i + 1]);
        path.close();
        fill.setColor(Look.fill(argb));
        canvas.drawPath(path, fill);
    }

    public float text(String s, float x, float y, float size, boolean bold, int argb, int align) {
        setText(size, bold);
        float w = text.measureText(s);
        if (canvas != null) {
            text.setColor(Look.ink(argb));
            float left = align == CENTER ? x - w / 2 : align == RIGHT ? x - w : x;
            canvas.drawText(s, left, y, text);
            words.add(new Help.Word(s, left, left + w, y - size, y + size * .3f));
        }
        return w;
    }

    public float measure(String s, float size, boolean bold) {
        setText(size, bold);
        return text.measureText(s);
    }

    private final java.util.ArrayList<Help.Neighbour> neighbours=new java.util.ArrayList<>();
    @Override public void neighbour(float top,float bottom,java.util.List<String> shown) { if(canvas!=null)neighbours.add(new Help.Neighbour(top,bottom,shown)); }
    private static final class Line { String s;float left,right,y,size,wide;int argb; }
    private final java.util.ArrayList<Line> lines=new java.util.ArrayList<>();
    @Override public void running(String s,float left,float right,float y,float size,int argb) {
        if(canvas==null)return;
        Line l=new Line();l.s=s;l.left=left;l.right=right;l.y=y;l.size=size;l.argb=argb;l.wide=measure(s,size,false);
        lines.add(l);
        words.add(new Help.Word(s,left,right,y-size,y+size*.3f));
    }
    /** The running lines, over the page: it is not drawn again for them. True when one of them is seen. */
    boolean run(Canvas c,int top,int bottom) {
        boolean seen=false;
        for(Line l:lines) {
            if(l.y+l.size<top||l.y-l.size>bottom)continue;
            seen=true;
            float around=l.wide+Nearby.GAP*density,x=l.left-Nearby.gone(SystemClock.uptimeMillis(),around,density);
            setText(l.size,false);text.setColor(Look.ink(l.argb));
            c.save();c.clipRect(l.left,l.y-1.2f*l.size,l.right,l.y+.5f*l.size);
            c.drawText(l.s,x,l.y,text);c.drawText(l.s,x+around,l.y,text);
            c.restore();
        }
        return seen;
    }

    private void setText(float size, boolean bold) {
        text.setTextSize(size);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        // A figure over a bright bar stays readable.
        if (Look.light) text.clearShadowLayer(); else text.setShadowLayer(1.6f * density, 0, .8f * density, 0xb0000000);
    }
}
