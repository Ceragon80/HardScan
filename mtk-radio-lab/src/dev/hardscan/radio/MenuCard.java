package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The menu behind ☰: what is used all the time on top, then the settings by subject, each with a word on what it does. */
final class MenuCard {
    static final int GO=0,SWITCH=1,PICK=2;
    /** Icons, drawn on a square of 20. */
    static final int PLUG=0,TAKE=1,NIGHT=2,ROWS=3,SUN=4,LETTER=5,PIN=6,SOUND=7,SHAKE=8,IMPORT=9,LOCK=10,PAGE=11,WAVE=12,ROUTE=13,UPLOAD=14,CLOUD=15,CHIP=16,PULSE=17,TOOL=18,INFO=19,MAP=20,CAR=21,GAUGE=22;

    static final class Item {
        final int kind,icon,color;final String title,hint;boolean on,enabled=true;String[] options={};int chosen;
        /** Of the switch, 0 to 1: the view moves it. */
        float at;
        final Runnable[] act;
        Item(int kind,int icon,int color,String title,String hint,Runnable... act) { this.kind=kind;this.icon=icon;this.color=color;this.title=title;this.hint=hint;this.act=act; }
        Item on(boolean on) { this.on=on;at=on?1:0;return this; }
        Item enabled(boolean enabled) { this.enabled=enabled;return this; }
        Item pick(int chosen,String... options) { this.chosen=chosen;this.options=options;return this; }
    }
    static final class Group { final String title;final List<Item> items;Group(String title,Item... items) { this.title=title;this.items=Arrays.asList(items); } }
    static final class Zone { final float l,t,r,b;final Runnable act;Zone(float l,float t,float r,float b,Runnable act) { this.l=l;this.t=t;this.r=r;this.b=b;this.act=act; } }
    static final class Model {
        String version="",status="";int lamp=GREY;
        Item start,record,exit,sims;Item[] quick={};
        final List<Group> groups=new ArrayList<>();
    }

    static final int CYAN=0xff35c3df,GREEN=0xff3fbf6b,RED=0xffe5575b,AMBER=0xffffb74d,BLUE=0xff4b8fe8,VIOLET=0xff9b7ae0,GREY=0xff7b8694;
    // The menu has colours of its own for the light look: turned ones would make the knobs black.
    private final int TEXT=of(0xfff2f4f7,0xff1b222b),SOFT=of(0xffa4adb9,0xff5b6673),FAINT=of(0xff737d8a,0xff8f99a5),HEAD=of(CYAN,0xff0f7f99),CARD=of(0xff2a313b,0xffffffff),WELL=of(0xff181c22,0xffdde2e8),
        EDGE=of(0xff3b4552,0xffdfe4ea),PANE=of(0xff20262e,0xfff7f9fb),PICKED=0xff2389a3;
    private static int of(int dark,int light) { return Look.light?light:dark; }
    /** A plate a little lighter on top, with a shadow. */
    private void card(float l,float t,float r,float b,float radius,int c) {
        p.shade(l+1*d,b-2*radius,r-1*d,b+(Look.light?2:3)*d,radius,Look.light?0x30405060:0x90000000,Look.light?0x18405060:0x20000000,true);
        boolean plain=Look.light&&c==CARD;
        p.shade(l,t,r,b,radius,plain?c:Relief.lit(c,.10f),plain?c:Relief.dim(c,.16f),true);
    }

    private final GraphPainter p;private final float w,d;private final List<Zone> zones;private final Zone held;
    private float y;
    private MenuCard(GraphPainter p,float w,float d,List<Zone> zones,Zone held) { this.p=p;this.w=w;this.d=d;this.zones=zones;this.held=held; }

    /** Returns the height; zones gets what can be tapped, held is under the finger now. */
    static float draw(GraphPainter p,Model m,float w,float d,List<Zone> zones,Zone held) { return new MenuCard(p,w,d,zones,held).all(m); }

    private float all(Model m) {
        float side=14*d,in=w-2*side;
        p.rect(w/2-18*d,8*d,w/2+18*d,12*d,2*d,of(0xff566170,0xffb4bcc6));
        text("Радиолаб",side,40*d,21,true,TEXT,GraphPainter.LEFT,.6f*w);
        text(m.version,w-side,40*d,12,false,FAINT,GraphPainter.RIGHT,.35f*w);
        y=52*d;
        p.rect(side,y+4*d,side+8*d,y+12*d,4*d,m.lamp);
        int n=0;
        for(String s:DriveBook.wrap(p,m.status,12.5f*d,in-16*d)) { if(n++==3)break;text(s,side+16*d,y+12*d,12.5f,false,SOFT,GraphPainter.LEFT,in-16*d);y+=16*d; }
        y=Math.max(y,68*d)+10*d;
        // Connection and recording.
        float half=(in-8*d)/2;
        big(m.start,side,half,true);big(m.record,side+half+8*d,half,false);
        y+=50*d+10*d;
        options(m.sims,side,y,in,36*d);y+=36*d+12*d;
        float gap=8*d,one=(in-gap*(m.quick.length-1))/m.quick.length;
        for(int i=0;i<m.quick.length;i++)tile(m.quick[i],side+i*(one+gap),one);
        y+=70*d;
        for(Group g:m.groups) {
            y+=18*d;text(g.title,side+4*d,y+10*d,13,true,HEAD,GraphPainter.LEFT,in-8*d);y+=18*d;
            float top=y,high=0;for(Item i:g.items)high+=height(i);
            card(side,top,w-side,top+high,14*d,CARD);
            for(int i=0;i<g.items.size();i++) {
                row(g.items.get(i),side,in);
                if(i+1<g.items.size())p.line(side+56*d,y,w-side-12*d,y,.8f*d,EDGE);
            }
        }
        y+=16*d;
        Zone z=zone(side,y,w-side,y+46*d,m.exit,0);
        p.rect(side,y,w-side,y+46*d,14*d,RED);p.rect(side+1.2f*d,y+1.2f*d,w-side-1.2f*d,y+44.8f*d,13*d,pressed(z)?of(0xff4a2a2e,0xffffdcdc):of(0xff2a1f24,0xfffff4f4));
        text(m.exit.title,w/2,y+28*d,15,true,of(0xffff9a9d,0xffc0383d),GraphPainter.CENTER,in-24*d);
        return y+62*d;
    }
    private float height(Item i) { return i.kind==PICK?104*d:58*d; }

    private void big(Item i,float x,float wide,boolean filled) {
        Zone z=zone(x,y,x+wide,y+50*d,i,0);
        int c=i.enabled?i.color:of(0xff3a424d,0xffc9d0d8);
        if(filled&&i.enabled)card(x,y,x+wide,y+50*d,14*d,Relief.dim(c,pressed(z)?.45f:.22f));
        else { p.rect(x,y,x+wide,y+50*d,14*d,c);p.rect(x+1.2f*d,y+1.2f*d,x+wide-1.2f*d,y+48.8f*d,13*d,pressed(z)?EDGE:PANE); }
        text(i.title,x+wide/2,y+30*d,15,true,i.enabled?filled?0xffffffff:TEXT:FAINT,GraphPainter.CENTER,wide-16*d);
    }
    /** One of several, side by side in a well. */
    private void options(Item i,float x,float top,float wide,float high) {
        p.rect(x,top,x+wide,top+high,high/2,WELL);
        float one=wide/i.options.length;
        for(int k=0;k<i.options.length;k++) {
            float l=x+k*one;
            zone(l,top,l+one,top+high,i,k);
            if(k==i.chosen)p.shade(l+3*d,top+3*d,l+one-3*d,top+high-3*d,(high-6*d)/2,0xff2c9ab6,0xff1c768e,true);
            text(i.options[k],l+one/2,top+high/2+4.8f*d,13.5f,k==i.chosen,k==i.chosen?0xffffffff:SOFT,GraphPainter.CENTER,one-14*d);
        }
    }
    private void tile(Item i,float x,float wide) {
        Zone z=zone(x,y,x+wide,y+70*d,i,0);
        card(x,y,x+wide,y+70*d,14*d,pressed(z)?EDGE:i.on?of(0xff1f5563,0xffcdeaf1):CARD);
        icon(i.icon,x+wide/2-12*d,y+11*d,1.2f*d,of(i.color,Relief.dim(i.color,.15f)));
        text(i.title,x+wide/2,y+56*d,12,false,TEXT,GraphPainter.CENTER,wide-8*d);
    }
    private void row(Item i,float side,float in) {
        float high=height(i),right=w-side-14*d,left=side+56*d;
        Zone z=i.kind==PICK?null:zone(side,y,w-side,y+high,i,0);
        if(pressed(z))p.rect(side+3*d,y+3*d,w-side-3*d,y+high-3*d,11*d,EDGE);
        float c=y+29*d;
        // The plate of the icon: its colour, much darker.
        p.rect(side+12*d,c-17*d,side+46*d,c+17*d,10*d,of(Relief.dim(i.color,.62f),Relief.lit(i.color,.80f)));
        icon(i.icon,side+19*d,c-10*d,d,of(Relief.lit(i.color,.25f),Relief.dim(i.color,.25f)));
        float end=right-(i.kind==SWITCH?52*d:i.kind==GO?16*d:0);
        text(i.title,left,i.hint.isEmpty()?c+5*d:c-3*d,15,false,i.enabled?TEXT:FAINT,GraphPainter.LEFT,end-left);
        if(!i.hint.isEmpty())text(i.hint,left,c+14*d,12,false,i.enabled?SOFT:FAINT,GraphPainter.LEFT,end-left);
        if(i.kind==SWITCH) {
            float l=right-44*d,t=c-12*d,k=l+3*d+20*d*i.at;
            p.rect(l,t,right,t+24*d,12*d,Relief.mix(of(0xff4a5462,0xffb9c2cc),PICKED,i.at));
            p.rect(k,t+3*d,k+18*d,t+21*d,9*d,0xffffffff);
        } else if(i.kind==GO)p.polyline(new float[]{right-6*d,c-5*d,right-1*d,c,right-6*d,c+5*d},3,1.8f*d,FAINT);
        else options(i,side+12*d,y+58*d,in-24*d,36*d);
        y+=high;
    }

    private Zone zone(float l,float t,float r,float b,Item i,int k) {
        if(!i.enabled||k>=i.act.length)return null;
        Zone z=new Zone(l,t,r,b,i.act[k]);zones.add(z);return z;
    }
    private boolean pressed(Zone z) { return z!=null&&held!=null&&held.l==z.l&&held.t==z.t; }
    /** Behind the menu, from above down. */
    static int[] back() { return new int[]{of(0xff2b323d,0xfff1f4f7),of(0xff14181d,0xffe6eaef)}; }
    static Zone find(List<Zone> zones,float x,float y) { for(Zone z:zones)if(x>=z.l&&x<z.r&&y>=z.t&&y<z.b)return z;return null; }

    /** Smaller first, cut only then. */
    private void text(String s,float x,float base,float size,boolean bold,int c,int align,float room) {
        float q=size*d;
        while(q>.8f*size*d&&p.measure(s,q,bold)>room)q-=.5f*d;
        if(p.measure(s,q,bold)>room) { while(s.length()>1&&p.measure(s+"…",q,bold)>room)s=s.substring(0,s.length()-1).trim();s+="…"; }
        p.text(s,x,base,q,bold,c,align);
    }

    // ---------- icons ----------
    private float ix,iy,u;private int ink;
    private void icon(int k,float x,float top,float unit,int color) {
        ix=x;iy=top;u=unit;ink=color;
        switch(k) {
            case PLUG: path(7,2,7,7);path(13,2,13,7);path(4,7,16,7,16,10,13,14,7,14,4,10,4,7);path(10,14,10,18);break;
            case TAKE: path(3,8,3,4,17,4,17,8);path(3,12,3,16,17,16,17,12);path(6,10,14,10);path(11,7,14,10,11,13);break;
            case NIGHT: round(5,1.5f,15,18.5f,2.5f);path(8.5f,15.5f,11.5f,15.5f);path(10,5,10,9,12.5f,10.5f);break;
            case ROWS: dot(3.5f,4.5f,1.4f);dot(3.5f,10,1.4f);dot(3.5f,15.5f,1.4f);path(8,4.5f,17,4.5f);path(8,10,17,10);path(8,15.5f,17,15.5f);break;
            case SUN: ring(10,10,3.6f);for(int i=0;i<8;i++) { double a=i*Math.PI/4;path(10+6*(float)Math.cos(a),10+6*(float)Math.sin(a),10+8.4f*(float)Math.cos(a),10+8.4f*(float)Math.sin(a)); }break;
            case LETTER: path(2,16.5f,7.5f,3,13,16.5f);path(4,12,11,12);path(14,16.5f,16.5f,9.5f,19,16.5f);path(15,14,18,14);break;
            case PIN: arc(10,7.8f,5.6f,150,390);path(5.2f,10.6f,10,18.4f,14.8f,10.6f);dot(10,7.8f,1.9f);break;
            case SOUND: path(2.5f,7.5f,6,7.5f,10.5f,3.5f,10.5f,16.5f,6,12.5f,2.5f,12.5f,2.5f,7.5f);arc(10.5f,10,4,-50,50);arc(10.5f,10,7.5f,-50,50);break;
            case SHAKE: round(6.5f,3,13.5f,17,2);path(3.5f,7,3.5f,13);path(16.5f,7,16.5f,13);path(1,8.5f,1,11.5f);path(19,8.5f,19,11.5f);break;
            case IMPORT: path(10,2,10,12.5f);path(6,8.5f,10,12.5f,14,8.5f);path(3,13,3,17.5f,17,17.5f,17,13);break;
            case LOCK: round(4,9,16,18,2);arc(10,7.2f,4,180,360);path(6,7.2f,6,9);path(14,7.2f,14,9);dot(10,13.4f,1.4f);break;
            case PAGE: path(4.5f,2,12,2,15.5f,5.5f,15.5f,18,4.5f,18,4.5f,2);path(7.5f,9,12.5f,9);path(7.5f,13,12.5f,13);break;
            case WAVE: path(1.5f,10,4,10,6,4,9,16,12,6,14,13,15.5f,10,18.5f,10);break;
            case ROUTE: ring(4.5f,15.5f,2.2f);ring(15.5f,4.5f,2.2f);path(6.7f,15.5f,13,15.5f,15,13.5f,13,10.5f,7,9.5f,5,6.5f,7,4.5f,13.3f,4.5f);break;
            case UPLOAD: path(10,13,10,2.5f);path(6,6.5f,10,2.5f,14,6.5f);path(3,13,3,17.5f,17,17.5f,17,13);break;
            case CLOUD: arc(6,12,3.6f,90,265);arc(10.4f,8.6f,4.6f,190,335);arc(14.8f,12.2f,3.4f,-80,90);path(6,15.6f,14.8f,15.6f);break;
            case CHIP: round(5,5,15,15,1.5f);round(8,8,12,12,.5f);for(float a:new float[]{7.5f,12.5f}) { path(a,2,a,5);path(a,15,a,18);path(2,a,5,a);path(15,a,18,a); }break;
            case PULSE: ring(10,10,8);path(10,5,10,10,13.5f,12);break;
            case TOOL: path(6,5.5f,1.8f,10,6,14.5f);path(14,5.5f,18.2f,10,14,14.5f);path(11.5f,4,8.5f,16);break;
            case INFO: ring(10,10,8);dot(10,6.2f,1.2f);path(10,9.5f,10,14.2f);break;
            case MAP: path(2,5,7.3f,3,12.7f,5,18,3,18,15,12.7f,17,7.3f,15,2,17,2,5);path(7.3f,3,7.3f,15);path(12.7f,5,12.7f,17);break;
            case CAR: path(2,14.5f,2,10.5f,4,9.5f,6,5,14,5,16,9.5f,18,10.5f,18,14.5f,2,14.5f);path(4,9.5f,16,9.5f);dot(5.5f,15,1.9f);dot(14.5f,15,1.9f);break;
            case GAUGE: arc(10,12,8,160,380);path(10,12,14,7);dot(10,12,1.5f);break;
        }
    }
    private void path(float... v) {
        float[] c=new float[v.length];for(int i=0;i<v.length;i+=2) { c[i]=ix+v[i]*u;c[i+1]=iy+v[i+1]*u; }
        p.polyline(c,c.length/2,1.6f*u,ink);
    }
    private void dot(float x,float y,float r) { p.rect(ix+(x-r)*u,iy+(y-r)*u,ix+(x+r)*u,iy+(y+r)*u,r*u,ink); }
    private void arc(float x,float y,float r,float from,float to) {
        int n=16;float[] v=new float[2*n+2];
        for(int i=0;i<=n;i++) { double a=Math.toRadians(from+(to-from)*i/n);v[2*i]=x+r*(float)Math.cos(a);v[2*i+1]=y+r*(float)Math.sin(a); }
        path(v);
    }
    private void ring(float x,float y,float r) { arc(x,y,r,0,360); }
    private void round(float l,float t,float r,float b,float c) { path(l+c,t,r-c,t,r,t+c,r,b-c,r-c,b,l+c,b,l,b-c,l,t+c,l+c,t); }
}
