package dev.hardscan.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** «О приложении»: the name, the version and who made it. */
final class About {
    static final String NAME="Радиолаб",AUTHOR="Алисултанов Магомед";
    private About() {}

    static void show(Activity a,String version) {
        if(a.isFinishing()||a.isDestroyed())return;
        float dp=a.getResources().getDisplayMetrics().density;
        LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackgroundColor(RadioGraph.CARD);box.setPadding((int)(24*dp),(int)(28*dp),(int)(24*dp),(int)(20*dp));
        ImageView icon=new ImageView(a);icon.setImageDrawable(a.getApplicationInfo().loadIcon(a.getPackageManager()));
        box.addView(icon,new LinearLayout.LayoutParams((int)(96*dp),(int)(96*dp)));
        line(box,NAME,26,RadioGraph.TEXT,14*dp).setTypeface(null,Typeface.BOLD);
        line(box,"Версия "+version,14,RadioGraph.DIM,2*dp);
        line(box,"Анализ радиосети 2G, 3G, 4G и 5G по данным модема MediaTek",14,RadioGraph.TEXT,16*dp);
        line(box,"Разработчик",12,RadioGraph.DIM,18*dp);
        line(box,AUTHOR,17,RadioGraph.TEXT,2*dp);
        ScrollView scroll=new ScrollView(a);scroll.addView(box);
        new AlertDialog.Builder(a).setView(scroll).setPositiveButton("Закрыть",null).show();
    }

    private static TextView line(LinearLayout box,String text,int size,int color,float top) {
        TextView t=new TextView(box.getContext());t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.CENTER);t.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=(int)top;box.addView(t,lp);
        return t;
    }
}
