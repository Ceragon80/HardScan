package dev.hardscan.radio;

/** The look the user picked: a light page for the sun, larger letters. The pages are drawn for the dark one; the colours are turned here. */
final class Look {
    static volatile boolean light,large;
    static final float LARGE=1.15f;
    private Look() {}

    /** Of a fill: greys and dark shades change places with the light ones, colours stay. */
    static int fill(int c) { return light?turned(c,1):c; }
    /** Of a line or a letter: a colour is darkened so that it is seen on white. */
    static int ink(int c) { return light?turned(c,.40f):c; }

    private static int turned(int c,float most) {
        float r=(c>>16&255)/255f,g=(c>>8&255)/255f,b=(c&255)/255f,hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b)),l=(hi+lo)/2;
        float strong=hi-lo;
        float to=strong<.16f||l<.2f?1-l:Math.min(l,most);
        // The card is a step darker than the page, as it is a step lighter in the dark.
        if(strong<.16f)to=l<.5f?1-l*.55f:.6f*(1-l);
        if(to==l)return c;
        // The hue is kept: the parts are drawn towards black or white by the same share.
        float k=to<l?to/l:1,w=to>l?(to-l)/(1-l):0;
        return c&0xff000000|part(r,k,w)<<16|part(g,k,w)<<8|part(b,k,w);
    }
    private static int part(float v,float k,float w) { v=v*k;return Math.max(0,Math.min(255,Math.round(255*(v+(1-v)*w)))); }
}
