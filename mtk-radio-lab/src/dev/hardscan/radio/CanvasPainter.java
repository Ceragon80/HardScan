package dev.hardscan.radio;

import android.graphics.*;

/** Draws on a canvas of Android: the map on the screen and the pages of the report. */
class CanvasPainter implements GraphPainter {
    private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG),stroke=new Paint(Paint.ANTI_ALIAS_FLAG),text=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box=new RectF();private final Path path=new Path();
    Canvas canvas;

    CanvasPainter() { stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeJoin(Paint.Join.ROUND);stroke.setStrokeCap(Paint.Cap.ROUND); }
    @Override public void rect(float l,float t,float r,float b,float radius,int argb) { fill.setColor(argb);box.set(l,t,r,b);if(radius>0)canvas.drawRoundRect(box,radius,radius,fill);else canvas.drawRect(box,fill); }
    @Override public void shade(float l,float t,float r,float b,float radius,int from,int to,boolean down) {
        fill.setColor(0xff000000);fill.setShader(new LinearGradient(l,t,down?l:r,down?b:t,from,to,Shader.TileMode.CLAMP));box.set(l,t,r,b);
        if(radius>0)canvas.drawRoundRect(box,radius,radius,fill);else canvas.drawRect(box,fill);
        fill.setShader(null);
    }
    @Override public void line(float x1,float y1,float x2,float y2,float width,int argb) { stroke.setColor(argb);stroke.setStrokeWidth(width);canvas.drawLine(x1,y1,x2,y2,stroke); }
    private void path(float[] xy,int n) { path.rewind();for(int i=0;i<n;i++)if(i==0)path.moveTo(xy[0],xy[1]);else path.lineTo(xy[2*i],xy[2*i+1]); }
    @Override public void polyline(float[] xy,int n,float width,int argb) { path(xy,n);stroke.setColor(argb);stroke.setStrokeWidth(width);canvas.drawPath(path,stroke); }
    @Override public void polygon(float[] xy,int n,int argb) { path(xy,n);path.close();fill.setColor(argb);canvas.drawPath(path,fill); }
    private void font(float size,boolean bold) { text.setTextSize(size);text.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT); }
    @Override public float text(String s,float x,float y,float size,boolean bold,int argb,int align) {
        font(size,bold);text.setColor(argb);
        text.setTextAlign(align==LEFT?Paint.Align.LEFT:align==RIGHT?Paint.Align.RIGHT:Paint.Align.CENTER);
        canvas.drawText(s,x,y,text);return text.measureText(s);
    }
    @Override public float measure(String s,float size,boolean bold) { font(size,bold);return text.measureText(s); }
}
