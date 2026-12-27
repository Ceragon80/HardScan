package dev.hardscan.radio;

/** The depth of the pages: cards with light from above, bars and lines that fade. Only fills; nothing here takes or moves a place. */
final class Relief {
    private Relief() {}
    /** On the light page the greys are turned over by Look: these two stay what they are called. */
    static int white(int alpha) { return Look.light?alpha<<24:alpha<<24|0xffffff; }
    static int black(int alpha) { return Look.light?alpha<<24|0xffffff:alpha<<24; }
    static int mix(int a,int b,float k) {
        int out=a&0xff000000;
        for(int s=0;s<24;s+=8)out|=Math.round((a>>s&255)*(1-k)+(b>>s&255)*k)<<s;
        return out;
    }
    static int lit(int c,float k) { return mix(c,0xffffff,k); }
    static int dim(int c,float k) { return mix(c,0,k); }

    /** A plate with an edge of light above and a shadow under it. */
    static void card(GraphPainter p,float d,float l,float t,float r,float b,float radius,int color) {
        if(!Look.light)p.shade(l+1*d,b-2*radius,r-1*d,b+3*d,radius,0x90000000,0x20000000,true);
        plate(p,l,t,r,b,radius,color);
        float in=l+radius,mid=(l+r)/2,out=r-radius;
        p.shade(in,t,mid,t+.8f*d,0,white(0),white(0x60),false);p.shade(mid,t,out,t+.8f*d,0,white(0x60),white(0),false);
    }
    static void plate(GraphPainter p,float l,float t,float r,float b,float radius,int color) { p.shade(l,t,r,b,radius,lit(color,.12f),dim(color,.28f),true); }

    /** A line that is lost at both ends. */
    static void rule(GraphPainter p,float l,float r,float y,float thick,int color) {
        float in=.18f*(r-l),t=y-thick/2,b=y+thick/2;
        p.shade(l,t,l+in,b,0,color&0xffffff,color,false);p.line(l+in,y,r-in,y,thick,color);p.shade(r-in,t,r,b,0,color,color&0xffffff,false);
    }

    /** A rounded bar in its groove. from is at the left end of the filled part, to at the right one. */
    static void bar(GraphPainter p,float d,float x,float y,float width,float height,float full,int from,int to) {
        float r=Math.min(4*d,height/2),b=y+height;
        p.shade(x,y,x+width,b,r,0xff0c0d0f,0xff24262a,true);
        if(full<=0)return;
        float own=Math.min(r,full/2);
        p.shade(x,y,x+full,b,own,from,to,false);
        p.shade(x,y,x+full,y+.5f*height,own,white(0x4c),white(0x0a),true);
        p.shade(x,y+.55f*height,x+full,b,own,black(0),black(0x4a),true);
    }

    /** The name of a page or of a part of it between two fading lines. */
    static void title(GraphPainter p,float d,String name,float w,float base,float size) {
        float n=Math.min(w-12*d,p.measure(name,size,false))/2+10*d,mid=w/2,y=base-6*d;
        if(mid-n<30*d)return;
        int c=0xff2ea9c4;
        p.shade(12*d,y,mid-n,y+1.4f*d,.7f*d,c&0xffffff,c,false);p.shade(mid+n,y,w-12*d,y+1.4f*d,.7f*d,c,c&0xffffff,false);
    }
}
