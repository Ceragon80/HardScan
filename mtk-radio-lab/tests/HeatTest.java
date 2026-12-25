package dev.hardscan.radio;

import java.util.*;

/** Temperatures and antennas: names of the zones, values of the kernel, what the page shows. */
public final class HeatTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static String paint(RadioState.Snap s,int set,int page) {
        StringBuilder b=new StringBuilder();
        GraphPainter p=new GraphPainter() {
            public void rect(float l,float t,float r,float o,float x,int c) {}
            public void line(float a,float o,float c,float e,float w,int k) {}
            public void polyline(float[] xy,int n,float w,int c) { b.append("~|"); }
            public void polygon(float[] xy,int n,int c) {}
            public float text(String t,float x,float y,float size,boolean bold,int color,int align) { b.append(t).append("|");return 0; }
            public float measure(String t,float size,boolean bold) { return t.length()*size*.55f; }
        };
        if(set==0)ExpertLte.draw(p,s,null,0,page,360,1,700);
        else if(set==3)ExpertGsm.draw(p,s,1,page,360,1,700);
        else ExpertNr.draw(p,s,null,0,set==2,page,360,1,700);
        return b.toString();
    }
    public static void main(String[] args) {
        check(Heat.zone("cpu-big-core0 61234").celsius==61.234&&Heat.zone("battery 31").celsius==31,"units");
        for(String bad:new String[]{"","x","x ","tsx -274000","idle 0","x 9999999","x y"})check(Heat.zone(bad)==null,"broken: "+bad);
        String[] names={"cpu-big-core0","gpu1","md2","nrpa_ntc","ap_ntc","battery","apu","pmic6363_vio18","ltepa_ntc","soc_max","mtktsbtsnrpa","mtktsbtsmdpa","quiet_therm","md1","cpu-dsu2","pmic6368-vpa"};
        int[] kinds={0,1,2,3,4,-1,-1,-1,3,-1,3,3,4,2,0,-1};
        for(int i=0;i<names.length;i++)check(Heat.kind(names[i])==kinds[i],names[i]+" "+Heat.kind(names[i]));

        Heat.reset();
        long now=0;
        for(int i=0;i<5;i++) {
            now=100000+3000*i;
            Heat.radio(0,48+i,now);Heat.phone(33.4,1,now);
            Heat.zones(Arrays.asList(Heat.zone("cpu-little 50000"),Heat.zone("cpu-big "+(70000-1000*i)),Heat.zone("odd_zone 41200")),now);
        }
        Heat.View v=Heat.view(now);
        check(v.top[Heat.CPU]==67&&v.cpuMost==70&&v.rf[0]==52&&v.rfMost==52&&v.history.size()==5,"hottest "+v.top[0]+" "+v.history.size());
        check(Heat.json(v,true).contains("\"cpu\":67.0")&&Heat.json(v,true).contains("[\"odd_zone\",41.2]")&&!Heat.json(v,false).contains("zones"),Heat.json(v,true));
        RadioState.Snap s=new RadioState.Snap();s.nowMs=now;s.heat=v;s.sims[0].tech="LTE";
        IcdNative.Radio r=s.sims[0].icdRadio=new L1CellScan().icdNative.radio(0);
        r.txAntenna=2;r.txAt=now;r.txLevels=new int[]{-90,-104,RadioState.NONE,RadioState.NONE};
        int last=ExpertLte.TITLES.length-1;
        String t=paint(s,0,last);
        check(t.contains("67 °C")&&t.contains("52 °C|")&&t.contains("33 °C")&&t.contains("лёгкое")&&t.contains("odd_zone")&&t.contains("~"),t);
        check(t.contains("Антенна 2 · Tx")&&t.contains("-104 dBm")&&t.contains("14 dB")&&!t.contains("Антенна 3"),t);
        check(!t.contains("Радиочасть 5G"),"nothing without a reading");
        r.paths[0]=new int[][]{{-90,-104,RadioState.NONE,RadioState.NONE},{-70,-80,RadioState.NONE,RadioState.NONE},{12,3,RadioState.NONE,RadioState.NONE},{-9,-14,RadioState.NONE,RadioState.NONE}};
        r.pathsAt[0]=now;r.overheating=new int[]{1,0,0,0};t=paint(s,0,last);
        check(t.contains("Приём LTE · PCell|Rx0|Rx1|RSRP|-90|-104|")&&!t.contains("Rx2")&&t.contains("сеть ждёт"),"paths "+t);
        s.sims[1].tech="2G";s.sims[1].gsm=new GsmView();s.sims[1].gsm.antennas=new int[]{-68,-71};
        check(paint(s,3,ExpertGsm.TITLES.length-1).contains("Антенны 2G|Антенна 1|-68 dBm|Антенна 2|-71 dBm|Разница антенн|3 dB"),"2G "+paint(s,3,ExpertGsm.TITLES.length-1));
        s.sims[1].gsm.antennas=null;check(paint(s,3,ExpertGsm.TITLES.length-1).contains("во время звонка"),"2G at rest");
        // The modem clock runs a little behind and the GPU sensor sleeps: nothing may leave the page.
        Heat.zones(Arrays.asList(Heat.zone("gpu1 50000"),Heat.zone("cpu-big 66000"),Heat.zone("odd_zone 41200")),now+3000);
        Heat.radio(0,53,now+2400);
        Heat.zones(Arrays.asList(Heat.zone("odd_zone 41300"),Heat.zone("cpu-big 66000")),now+20000);
        v=Heat.view(now+20000);
        check(v.history.size()==7&&v.zones.size()==4&&v.zones.get(1).name.equals("cpu-big"),"the history and the order stay "+v.history.size()+" "+v.zones.size());
        s.heat=v;s.nowMs=now+20000;t=paint(s,0,last);
        check(t.contains("50 °C ↺17 с")&&t.contains("Приём LTE · PCell")==false,"a sleeping sensor "+t);
        s.nowMs=now+14000;check(paint(s,0,last).contains("Приём LTE · PCell"),"antennas stay for a while");
        s.heat=Heat.view(now+60000);s.nowMs=now+60000;t=paint(s,0,last);
        check(!t.contains("50 °C")&&!t.contains("67 °C")&&t.contains("53 °C ↺57 с")&&!t.contains("Антенны LTE"),"old readings "+t);
        check(paint(s,2,ExpertNr.NSA_TITLES.length-1).contains("Радиочасть LTE"),"same page in 5G");
        check(paint(s,2,ExpertNr.NSA_TITLES.length-2).contains("SIP Call ID"),"voice of NSA");
        for(int[] a:new int[][]{ExpertLte.ANDROID,ExpertNr.ANDROID,ExpertNr.NSA_ANDROID,ExpertUmts.ANDROID,ExpertGsm.ANDROID}) {
            int n=a==ExpertLte.ANDROID?ExpertLte.KEYS.length:a==ExpertNr.ANDROID?ExpertNr.KEYS.length:a==ExpertNr.NSA_ANDROID?ExpertNr.NSA_KEYS.length:a==ExpertUmts.ANDROID?ExpertUmts.KEYS.length:ExpertGsm.KEYS.length;
            check(a[a.length-1]==n-1,"offered without a modem");
        }
        check(ExpertNr.NSA_KEYS.length==ExpertNr.NSA_TITLES.length&&ExpertLte.KEYS.length==ExpertLte.TITLES.length,"names");
        Heat.reset();
        System.out.println("HeatTest OK");
    }
}
