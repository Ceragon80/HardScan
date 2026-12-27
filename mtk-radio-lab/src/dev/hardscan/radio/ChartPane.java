package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

/** One field of a chart with its own stretch of time: the large one, or the history beside it. */
final class ChartPane {
    /** Many lines on one chart: only the lines, the light under them would hide each other. */
    boolean bare;
    final float left,top,right,bottom;
    /** The stretch, the clock of the points. */
    final long from,to;
    /** Readings further apart than this are not joined. */
    final long join;

    ChartPane(float left,float top,float right,float bottom,long from,long to,long join) {
        this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.from=from;this.to=to;this.join=join;
    }
    float x(double at) { return (float)(right-(to-at)*(right-left)/(to-from)); }
    private float y(double v,double low,double high) { return (float)(top+(bottom-top)*(high-Math.max(low,Math.min(high,v)))/(high-low)); }

    /** {time, value of each line}: one for each second, or the mean of each step of the time. */
    List<double[]> samples(List<RadioState.Point> points,ExpertLte.Sample v,int lines,long step) {
        List<double[]> out=new ArrayList<>();
        double[] sum=null;int[] n=new int[lines];long slot=Long.MIN_VALUE;
        for(RadioState.Point q:points) {
            if(q.ms<from-join||q.ms>to+join)continue;
            long s=step<=0?q.ms:Math.floorDiv(q.ms,step);
            if(sum==null||s!=slot) {
                if(sum!=null)out.add(mean(sum,n));
                sum=new double[lines+1];n=new int[lines];slot=s;
                sum[0]=step<=0?q.ms:s*step+step/2.;
            }
            for(int k=0;k<lines;k++) { double x=v.of(q,k);if(!Double.isNaN(x)) { sum[k+1]+=x;n[k]++; } }
        }
        if(sum!=null)out.add(mean(sum,n));
        return out;
    }
    private static double[] mean(double[] sum,int[] n) { for(int k=0;k<n.length;k++)sum[k+1]=n[k]==0?Double.NaN:sum[k+1]/n[k];return sum; }

    /** Mean of a line over the stretch; NaN without readings. */
    double average(List<RadioState.Point> points,ExpertLte.Sample v,int k) {
        double sum=0;int n=0;
        for(RadioState.Point q:points)if(q.ms>=from&&q.ms<=to) { double x=v.of(q,k);if(!Double.isNaN(x)) { sum+=x;n++; } }
        return n==0?Double.NaN:sum/n;
    }

    /** A smooth line that goes through every reading and never beyond two neighbouring ones. until: the last reading holds up to here. */
    void curve(GraphPainter p,List<double[]> samples,int k,double low,double high,long until,float width,int color) {
        List<double[]> run=new ArrayList<>();
        for(double[] s:samples) {
            if(Double.isNaN(s[k+1]))continue;
            if(!run.isEmpty()&&s[0]-run.get(run.size()-1)[0]>join) { stroke(p,run,low,high,width,color);run.clear(); }
            run.add(new double[]{s[0],s[k+1]});
        }
        if(run.isEmpty())return;
        double[] last=run.get(run.size()-1);
        if(until>last[0])run.add(new double[]{Math.min(until,last[0]+join),last[1]});
        stroke(p,run,low,high,width,color);
    }
    private void stroke(GraphPainter p,List<double[]> run,double low,double high,float width,int color) {
        int n=run.size();
        if(n==1) {
            float x=x(run.get(0)[0]),yy=y(run.get(0)[1],low,high);
            if(x>=left&&x<=right)p.rect(x-width/2,yy-width/2,x+width/2,yy+width/2,width/2,color); // A reading alone is a dot.
            return;
        }
        double[] slope=new double[n];
        for(int i=1;i<n-1;i++) {
            double a=rise(run,i-1),b=rise(run,i);
            slope[i]=a*b<=0?0:2*a*b/(a+b);
        }
        slope[0]=rise(run,0);slope[n-1]=rise(run,n-2);
        final int parts=5;
        float[] xy=new float[2*(parts*(n-1)+1)];int m=0;
        double px=0,py=0;boolean had=false;
        for(int i=0;i<n-1;i++) {
            double[] a=run.get(i),b=run.get(i+1);double h=b[0]-a[0];
            for(int j=i==0?0:1;j<=parts;j++) {
                double t=j/(double)parts,t2=t*t,t3=t2*t;
                double x=x(a[0]+t*h),yy=y((2*t3-3*t2+1)*a[1]+(t3-2*t2+t)*h*slope[i]+(3*t2-2*t3)*b[1]+(t3-t2)*h*slope[i+1],low,high);
                boolean in=x>=left&&x<=right;
                if(had&&px<left&&x>left) { xy[m++]=left;xy[m++]=(float)(py+(yy-py)*(left-px)/(x-px)); }
                if(in) { xy[m++]=(float)x;xy[m++]=(float)yy; }
                else if(had&&px<right&&x>right&&m+2<=xy.length) { xy[m++]=right;xy[m++]=(float)(py+(yy-py)*(right-px)/(x-px)); }
                px=x;py=yy;had=true;
            }
        }
        if(m>=4)if(bare)p.polyline(xy,m/2,width,color);else p.curve(xy,m/2,width,color,bottom);
    }
    private static double rise(List<double[]> r,int i) { return (r.get(i+1)[1]-r.get(i)[1])/(r.get(i+1)[0]-r.get(i)[0]); }

    /** Parts of a whole, one upon another: the height of a colour is its share. */
    void stack(GraphPainter p,List<double[]> samples,int lines,double high,long until,int[] colors) {
        List<double[]> run=new ArrayList<>();
        for(double[] s:samples) {
            double[] up=new double[lines+1];up[0]=s[0];
            boolean any=false;double sum=0;
            for(int k=0;k<lines;k++) { if(!Double.isNaN(s[k+1])) { any=true;sum+=s[k+1]; }up[k+1]=sum; }
            if(!any)continue;
            if(!run.isEmpty()&&up[0]-run.get(run.size()-1)[0]>join) { fill(p,run,lines,high,colors);run.clear(); }
            run.add(up);
        }
        if(run.isEmpty())return;
        double[] last=run.get(run.size()-1);
        if(until>last[0]||run.size()==1) { double[] end=last.clone();end[0]=Math.max(last[0]+1000,Math.min(until,last[0]+join));run.add(end); }
        fill(p,run,lines,high,colors);
    }
    private void fill(GraphPainter p,List<double[]> run,int lines,double high,int[] colors) {
        List<double[]> in=new ArrayList<>();
        for(int i=0;i<run.size();i++) {
            double[] a=run.get(i),b=i+1<run.size()?run.get(i+1):null;
            if(a[0]>=from&&a[0]<=to)in.add(a);
            if(b==null)continue;
            if(a[0]<from&&b[0]>from)in.add(between(a,b,from));
            if(a[0]<to&&b[0]>to)in.add(between(a,b,to));
        }
        int n=in.size();
        if(n<2)return;
        // The whole first, each smaller sum over it: no seams between the colours.
        for(int k=lines;k>=1;k--) {
            boolean more=false;
            float[] xy=new float[2*n+4];
            for(int i=0;i<n;i++) { double[] a=in.get(i);xy[2*i]=x(a[0]);xy[2*i+1]=y(a[k],0,high);more|=a[k]-(k==1?0:a[k-1])>.05; }
            if(!more)continue;
            xy[2*n]=xy[2*n-2];xy[2*n+1]=bottom;xy[2*n+2]=xy[0];xy[2*n+3]=bottom;
            p.body(xy,n+2,top,bottom,colors[k-1]);
        }
    }
    private static double[] between(double[] a,double[] b,double at) {
        double[] c=new double[a.length];double t=(at-a[0])/(b[0]-a[0]);
        for(int i=0;i<c.length;i++)c[i]=a[i]+(b[i]-a[i])*t;
        c[0]=at;return c;
    }
}
