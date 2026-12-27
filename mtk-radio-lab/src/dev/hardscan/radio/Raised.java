package dev.hardscan.radio;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

/** Buttons and sheets with light from above; a pressed button answers with a wave. */
final class Raised {
    private static final int PLAIN=0xff3a424e;
    private Raised() {}
    static GradientDrawable button(float dp,int color,boolean page) {
        GradientDrawable g=new GradientDrawable();g.setCornerRadius(12*dp);tint(g,dp,color,page);return g;
    }
    /** color: of the edge; a tint of it goes over the plate. page: turned over with the light look. */
    static void tint(GradientDrawable g,float dp,int color,boolean page) {
        boolean plain=color==PLAIN||color==RadioGraph.TEXT;
        int top=plain?0xff333b46:Relief.mix(0xff2b323c,color,.30f),bottom=plain?0xff1b2027:Relief.mix(0xff171b21,color,.12f),edge=plain?0xff4a5462:color;
        g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        g.setColors(page?new int[]{Look.fill(top),Look.fill(bottom)}:new int[]{top,bottom});
        g.setStroke(Math.max(1,(int)dp),page?Look.ink(edge):edge);
    }
    static void wave(View v,float dp) {
        GradientDrawable mask=new GradientDrawable();mask.setCornerRadius(12*dp);mask.setColor(0xffffffff);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x5035c3df),null,mask));v.setElevation(2*dp);
    }
    /** The back of a sheet from below. */
    static GradientDrawable sheet(float dp) {
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{Look.fill(0xff2b323d),Look.fill(0xff14181d)});
        float r=22*dp;g.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});g.setStroke(Math.max(1,(int)dp),Look.fill(0xff3d4754));return g;
    }
}
