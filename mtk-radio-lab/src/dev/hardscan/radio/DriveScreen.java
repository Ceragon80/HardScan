package dev.hardscan.radio;

import java.util.List;
import java.util.Locale;

/** «За рулём»: one screen read at a glance. The colour behind the figures is the worse of the level and the noise. */
final class DriveScreen {
    private static final int[] BACK={0xff0c4a20,0xff14521a,0xff57500a,0xff6b3508,0xff701416};
    private static final int CALM=0xff24282e,INK=0xffffffff,SOFT=0xffd0d6dc;

    private DriveScreen() {}

    static DriveLog.Point now(RadioState.Snap snap,int slot) { return snap==null?null:DriveLog.of(snap.sims[slot],slot,0,0,0); }
    static double level(DriveLog.Point q) { return q==null?Double.NaN:q.v[DriveLog.LEVEL]; }
    static double noise(DriveLog.Point q) { return q==null?Double.NaN:q.v[DriveLog.SINR]; }
    static String whole(double v) { return Double.isNaN(v)?"—":(Math.round(v)<0?"−":"")+Math.abs(Math.round(v)); }
    private static String mbps(double v) { return Double.isNaN(v)||v<0?"—":String.format(Locale.ROOT,v<10?"%.1f":"%.0f",v); }
    static String net(RadioState.Snap snap,int slot) { return snap==null?Timeline.FULL[0]:Timeline.FULL[Timeline.net(snap.sims[slot])]; }

    /** The line of the notification: «4G B3 · −88 дБм · SINR 9 · 5G передаёт». */
    static String line(RadioState.Snap snap,int slot) {
        DriveLog.Point q=now(snap,slot);
        if(q==null)return "нет сети";
        int net=Timeline.net(snap.sims[slot]);
        StringBuilder b=new StringBuilder(net==Timeline.SA?"5G SA":net>=Timeline.G4?"4G":Timeline.SHORT[net]);
        if(!q.band.isEmpty())b.append(' ').append(q.band.startsWith("GSM")?q.band.substring(3):q.band);
        if(!Double.isNaN(level(q)))b.append(" · ").append(whole(level(q))).append(" дБм");
        if(!Double.isNaN(noise(q)))b.append(net==Timeline.G2?" · C/I ":" · SINR ").append(whole(noise(q)));
        if(net==Timeline.REAL)b.append(" · 5G передаёт");
        else if(net==Timeline.JOINED)b.append(" · 5G без данных");
        else if(net==Timeline.ICON)b.append(" · только значок 5G");
        return b.toString();
    }

    static void draw(GraphPainter p,RadioState.Snap snap,int slot,String place,boolean recording,float w,float h,float d) {
        DriveLog.Point q=now(snap,slot);
        double level=level(q),noise=noise(q);
        String tech=q==null?"LTE":q.tech;
        int grade=Math.max(Quality.grade(tech,Quality.LEVEL,level),Quality.grade(tech,Quality.NOISE,noise));
        p.rect(0,0,w,h,0,grade<0?CALM:BACK[grade]);
        List<RadioState.Point> points=snap==null?null:snap.history[slot];
        long at=snap==null?0:snap.nowMs;
        boolean gsm="2G".equals(tech),wide=w>h;
        String net=net(snap,slot),band=q==null?"":(q.operator==null||q.operator.isEmpty()?"":q.operator+" · ")+(q.band.isEmpty()?"":q.band+" · ")+"SIM "+(slot+1);
        String five=five(snap,slot),word=grade<0?" · нет измерений":verdict(snap,slot);
        String levelName=(gsm?"RxLev":"3G".equals(tech)?"RSCP":"5G".equals(tech)?"SS-RSRP":"RSRP")+", дБм",noiseName=gsm?"C/I, дБ":"3G".equals(tech)?"Ec/N0, дБ":"SINR, дБ";
        double second="3G".equals(tech)&&Double.isNaN(noise)&&q!=null?q.v[DriveLog.QUALITY]:noise;
        int up=points==null?0:gsm?Timeline.trend(points,at,(z,k)->z.gsm[0],0,3):Timeline.trend(points,at,(z,k)->z.rsrp==RadioState.NONE?Double.NaN:z.rsrp,0,3);
        int clear=points==null?0:gsm?Timeline.trend(points,at,(z,k)->z.gsm[1],0,3):Timeline.trend(points,at,(z,k)->z.sinr==RadioState.NONE?Double.NaN:z.sinr,0,3);
        String dl=mbps(q==null?Double.NaN:q.v[DriveLog.DL]),ul=mbps(q==null?Double.NaN:q.v[DriveLog.UL]);
        float m=12*d;
        if(wide) {
            float half=w/2;
            fit(p,net,w/2,h*.15f,h*.13f,true,INK,w-2*m);
            fit(p,band+(five==null?"":" · "+five)+word,w/2,h*.245f,h*.062f,false,SOFT,w-2*m);
            figure(p,levelName,whole(level),up,half/2,h*.31f,h*.33f,half-2*m);
            figure(p,noiseName,whole(second),clear,half*1.5f,h*.31f,h*.33f,half-2*m);
            fit(p,"↓ "+dl+"   ↑ "+ul+" Мбит/с",w/2,h*.81f,h*.095f,true,INK,w-2*m);
        } else {
            fit(p,net,w/2,h*.10f,h*.062f,true,INK,w-2*m);
            fit(p,band+word,w/2,h*.145f,h*.026f,false,SOFT,w-2*m);
            if(five!=null)fit(p,five,w/2,h*.18f,h*.024f,false,SOFT,w-2*m);
            figure(p,levelName,whole(level),up,w/2,h*.205f,h*.26f,w-2*m);
            figure(p,noiseName,whole(second),clear,w/2,h*.475f,h*.19f,w-2*m);
            figure(p,"↓ Мбит/с",dl,0,w*.27f,h*.68f,h*.115f,w*.46f-m);
            figure(p,"↑ Мбит/с",ul,0,w*.73f,h*.68f,h*.115f,w*.46f-m);
        }
        String[] rows=place==null||place.isEmpty()?new String[0]:place.split("\n");
        float size=wide?h*.055f:h*.026f,y=(wide?.89f:.875f)*h;
        for(String r:rows)size=Math.min(size,size*(w-2*m)/Math.max(1,p.measure(r,size,true)));
        for(int i=0;i<Math.min(2,rows.length);i++)fit(p,rows[i],w/2,y+i*size*1.3f,size,i==0,i==0?INK:SOFT,w-2*m);
        if(recording)p.rect(w-m-10*d,m,w-m,m+10*d,5*d,0xffff4a4a);
        p.text("касание — закрыть",m,m+9*d,10*d,false,0x90ffffff,GraphPainter.LEFT);
    }
    /** The same words as on the strip over the charts. */
    private static String verdict(RadioState.Snap snap,int slot) {
        LinkCheck.View v=snap.link[slot];
        return v==null||v.code<0||v.code>=LinkCheck.SHORT.length?"":" · "+LinkCheck.SHORT[v.code];
    }
    private static String five(RadioState.Snap snap,int slot) {
        RadioState.NrCell c=snap==null||!Timeline.five(Timeline.net(snap.sims[slot]))?null:snap.nr[slot];
        if(c==null||c.sa||c.ss[0]==RadioState.NONE)return null;
        return "5G"+(c.band==RadioState.NONE?"":" n"+c.band)+": "+whole(c.ss[0])+" дБм"+(c.ss[2]==RadioState.NONE?"":" · SINR "+whole(c.ss[2]));
    }
    /** The name and under it the value as tall as the box allows. */
    private static void figure(GraphPainter p,String name,String v,int way,float x,float top,float high,float wide) {
        float small=Math.min(high*.16f,wide*.09f);
        p.text(name,x,top+small,small,false,SOFT,GraphPainter.CENTER);
        float size=(high-small)*1.05f,n=p.measure(v,size,true);
        if(n>wide*.76f) { size*=wide*.76f/n;n=wide*.76f; } // The arrow stands beside it.
        p.text(v,x,top+small*1.35f+(high-small*1.35f)/2+size*.37f,size,true,INK,GraphPainter.CENTER);
        Timeline.arrow(p,way,x+n/2+size*.16f,top+small*1.35f+(high-small*1.35f)/2,size*.12f);
    }
    private static void fit(GraphPainter p,String s,float x,float y,float size,boolean bold,int color,float wide) {
        float n=p.measure(s,size,bold);
        p.text(s,x,y,n>wide?size*wide/n:size,bold,color,GraphPainter.CENTER);
    }
}
