package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

/** What happened to the link on the axis of a chart: a ribbon of the networks and marks of the events. */
final class Timeline {
    private static final int NONE=RadioState.NONE;
    static final int NO=0,G2=1,G3=2,G4=3,ICON=4,JOINED=5,REAL=6,SA=7;
    static final int[] COLORS={0,0xffff9d3c,0xff7ddc6a,0xff2f6db5,0xff8d939c,0xff29b6f6,0xffc07cff,0xffc07cff};
    static final String[] SHORT={"","2G","3G","4G","4G · значок 5G","5G без данных","5G передаёт","5G SA"};
    static final String[] FULL={"Нет сети","2G","3G","4G","4G · только значок 5G","4G + 5G без данных","4G + 5G передаёт","5G SA"};

    static final int CELL=0,HANDOVER=1,DROP=2,FIVE_ON=3,FIVE_OFF=4,NET=5;
    private static final int[] INK={0xff8a8a8a,0xff59bdd7,0xffff3d3d,0xffc07cff,0xff8d6bb0,0xffff9d3c};
    static final class Mark {
        final long at;final int kind;final String text;
        Mark(long at,int kind,String text) { this.at=at;this.kind=kind;this.text=text; }
    }
    /** 5G leaves for a moment at every handover of the anchor: only an absence this long is one. */
    static final long FLAP_MS=3000;

    private Timeline() {}

    static int net(RadioState.Sim s) {
        if(s.empty())return NO;
        if(s.gsm())return G2;
        if(s.umts())return G3;
        if(s.nr()||s.five==NrCheck.SA)return SA;
        switch(s.five) {
            case NrCheck.PART: case NrCheck.MOST:return REAL;
            case NrCheck.VIA_LTE: case NrCheck.IDLE:return JOINED;
            case NrCheck.ICON: case NrCheck.ICON_IDLE:return ICON;
            default:return G4;
        }
    }
    static boolean five(int net) { return net>=JOINED; }

    static void stamp(RadioState.Point p,RadioState.Sim s) {
        p.net=(byte)net(s);p.channel=s.earfcn;p.pci=s.pci;
        if(s.gsm()&&s.gsm!=null&&s.gsm.bcch>=0) { p.channel=s.gsm.bcch;if(s.gsm.bsic>=0)p.pci=s.gsm.bsic; }
    }

    /** Oldest first. */
    static List<Mark> marks(List<RadioState.Point> points,List<LteEvents.Event> events) {
        List<Mark> out=new ArrayList<>();
        RadioState.Point was=null,cell=null;
        int five=0;long since=0;boolean on=false;
        for(RadioState.Point q:points) {
            if(q.net==NO)continue;
            boolean same=was!=null&&kin(q.net)==kin(was.net);
            if(was!=null&&!same)out.add(new Mark(q.ms,NET,"→"+(q.net==SA?"5G":q.net>=G4?"4G":SHORT[q.net])));
            if(q.channel!=NONE&&q.pci!=NONE) {
                if(same&&cell!=null&&(cell.channel!=q.channel||cell.pci!=q.pci))
                    out.add(done(events,q.ms)?new Mark(q.ms,HANDOVER,"HO"):new Mark(q.ms,CELL,"сота"));
                cell=q;
            } else if(!same)cell=null;
            // 5G beside LTE; the change of the network speaks for itself otherwise.
            if(kin(q.net)==G4) {
                int now=five(q.net)?1:-1;
                if(five==0) { five=now;on=now>0; }
                else if(now!=five) { five=now;since=q.ms; }
                if((five>0)!=on&&q.ms-since>=(on?FLAP_MS:0)) { on=five>0;out.add(new Mark(since,on?FIVE_ON:FIVE_OFF,on?"+5G":"−5G")); }
            } else { five=0;on=false; }
            was=q;
        }
        long last=Long.MIN_VALUE/2;
        for(int i=events.size()-1;i>=0;i--) { // Newest first there.
            LteEvents.Event e=events.get(i);
            if(points.isEmpty()||e.at<points.get(0).ms||e.at-last<5000||!drop(e))continue;
            last=e.at;out.add(new Mark(e.at,DROP,"обрыв"));
        }
        out.sort((a,b)->Long.compare(a.at,b.at));
        return out;
    }
    /** The full check costs a dozen expressions, and the list is long. */
    static boolean drop(LteEvents.Event e) {
        return (e.name.contains("Failure")||e.name.endsWith("Timeout")||e.name.endsWith("Release")||e.name.endsWith("Cell_Update"))&&FaultLog.kind(e.name,e.detail)==FaultLog.DROP;
    }
    private static int kin(int net) { return net>=G4&&net<=REAL?G4:net; }
    /** The point is up to a second or two behind the event. */
    private static boolean done(List<LteEvents.Event> events,long at) {
        for(LteEvents.Event e:events)if(e.at<=at+1500&&e.at>=at-4000&&(e.name.endsWith("Handover_Complete")||e.name.endsWith("Handover Complete")))return true;
        return false;
    }

    /** Vertical lines over the chart, the name at the top where there is room. */
    static void lines(GraphPainter p,List<Mark> marks,long now,float scale,float left,float right,float top,float bottom,float d) {
        float[] free={left,left};
        for(int order=0;order<2;order++)for(Mark m:marks) {
            // The drops take the room for the names first.
            if((m.kind==DROP)!=(order==0))continue;
            float x=right-(now-m.at)*scale;
            if(x<left||x>right)continue;
            int c=INK[m.kind];
            if(m.kind==DROP)p.line(x,top,x,bottom,1.6f*d,c);
            else for(float y=top;y<bottom;y+=7*d)p.line(x,y,x,Math.min(bottom,y+3.5f*d),1.1f*d,c);
            float n=p.measure(m.text,9*d,m.kind==DROP),at=x+n+3*d>right?x-n-3*d:x+2*d;
            for(int row=0;row<2;row++)if(at>=free[row]) {
                p.rect(at-d,top+(1+11*row)*d,at+n+d,top+(12+11*row)*d,2*d,0xb0141414);
                p.text(m.text,at,top+(10+11*row)*d,9*d,m.kind==DROP,c,GraphPainter.LEFT);free[row]=at+n+3*d;break;
            }
        }
    }

    /** Is there a network to show at all: the charts of the temperatures have none. */
    static boolean known(List<RadioState.Point> points) { for(RadioState.Point q:points)if(q.net!=NO)return true;return false; }

    /** The ribbon and its names; a second without a point is a gap. */
    static void ribbon(GraphPainter p,List<RadioState.Point> points,long now,long join,float scale,float left,float right,float y,float d) {
        p.rect(left,y,right,y+12*d,2*d,0xff1f1f1f);
        int n=points.size();
        for(int i=0;i<n;) {
            RadioState.Point a=points.get(i);
            int k=i+1;
            while(k<n&&points.get(k).net==a.net&&points.get(k).ms-points.get(k-1).ms<=join)k++;
            long end=Math.min(now,k<n?Math.min(points.get(k).ms,points.get(k-1).ms+join):points.get(k-1).ms+join);
            float x=Math.max(left,right-(now-a.ms)*scale),to=Math.min(right,right-(now-end)*scale);
            if(a.net!=NO&&to>x) {
                p.shade(x,y,to,y+12*d,0,Relief.lit(COLORS[a.net],.2f),Relief.dim(COLORS[a.net],.25f),true);
                String t=SHORT[a.net];
                if(p.measure(t,9*d,true)>to-x-4*d)t=a.net==ICON?"значок":a.net>=JOINED?"5G":t;
                if(p.measure(t,9*d,true)<=to-x-4*d)p.text(t,(x+to)/2,y+9.2f*d,9*d,true,a.net==G4!=Look.light?0xffffffff:0xff101214,GraphPainter.CENTER);
            }
            i=k;
        }
    }

    /** Which way a reading goes: the last three seconds against the ones before; 0 steady or not known. */
    static int trend(List<RadioState.Point> points,long now,ExpertLte.Sample v,int k,double least) {
        double a=0,b=0;int n=0,m=0;
        for(int i=points.size()-1;i>=0;i--) {
            RadioState.Point q=points.get(i);long age=now-q.ms;
            if(age>11000)break;
            double x=v.of(q,k);
            if(age<0||Double.isNaN(x))continue;
            if(age<3000) { a+=x;n++; } else if(age>=4000) { b+=x;m++; }
        }
        if(n==0||m<2)return 0;
        double way=a/n-b/m;
        return way>=least?1:way<=-least?-1:0;
    }
    static void arrow(GraphPainter p,int way,float x,float y,float r) {
        if(way==0)return;
        p.polygon(new float[]{x,y-way*r,x-r,y+way*r*.8f,x+r,y+way*r*.8f},3,way>0?0xff1fdc22:0xffff6a5e);
    }
}
