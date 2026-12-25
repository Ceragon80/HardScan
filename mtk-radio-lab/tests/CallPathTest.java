package dev.hardscan.radio;

import java.util.*;

/** Calls that leave LTE: steps, causes, the way back. Times and areas are invented. */
public final class CallPathTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static String paint(List<CallPath.Call> all) {
        StringBuilder b=new StringBuilder();
        CallPath.draw(new GraphPainter() {
            public void rect(float l,float t,float r,float o,float x,int c) {}
            public void line(float a,float o,float c,float e,float w,int k) {}
            public void polyline(float[] xy,int n,float w,int c) {}
            public void polygon(float[] xy,int n,int c) {}
            public float text(String t,float x,float y,float size,boolean bold,int color,int align) { b.append(t).append(align==GraphPainter.LEFT&&size<13&&t.length()>30?" ":"|");return 0; }
            public float measure(String t,float size,boolean bold) { return t.length()*size*.55f; }
        },all,360,1,0);
        return b.toString();
    }
    private static void say(CallPath p,String net,String name,String extra,double ms) { p.message(0,net,name,extra,ms,(long)ms); }
    private static void outgoing(CallPath p,double t) {
        p.call(0,0x82,-1,t,1);
        say(p,"EPS","Extended Service Request",null,t+500);say(p,"4G","RRC Connection Release",null,t+2500);
        say(p,"MM","Location Updating Request",",\"oldLac\":100",t+3000);say(p,"2G","Channel Request",null,t+3010);
        say(p,"MM","Location Updating Accept",",\"lac\":200",t+4100);say(p,"MM","CM Service Request",null,t+4110);
        p.call(0,3,-1,t+5000,1);p.call(0,2,-1,t+8000,1);p.call(0,6,-1,t+9000,1);
        p.call(0,1,16,t+30000,1);p.call(0,0x85,16,t+30100,1);
    }
    public static void main(String[] args) {
        CallPath p=new CallPath();
        p.leg=(slot,now)->true;
        check(paint(p.view(0)).isEmpty(),"no calls, no place");
        say(p,"EPS","TAU Accept",",\"imsVoPs\":false",1000);
        outgoing(p,10000);
        say(p,"4G","RRC Connection Request",null,41000);
        check(paint(p.view(0)).contains("После звонка 5G ещё не вернулась"),"waiting for 5G");
        say(p,"EPS","TAU Accept",",\"imsVoPs\":false",41300);say(p,"5G","RRC Reconfiguration Complete",null,43000);
        CallPath.Call c=p.view(0).get(0);
        check(c.span(CallPath.DIAL,CallPath.ALERT)==8000&&c.span(CallPath.AREA,CallPath.AREA_OK)==1100&&c.span(CallPath.END,CallPath.FIVE)==3000&&c.net==2&&!c.incoming&&c.five,"steps");
        String t=paint(p.view(0)),j=p.journal();
        for(String s:new String[]{"из 5G в 2G","до гудков 8.0 с","разговор 21.0 с","Location Update|1.1 с","Отбой → LTE|1.0 с","Отбой → 5G|3.0 с","Всего без 5G|30.5 с","IMS VoPS: нет","LAC 100"})check(t.contains(s),s+" in "+t);
        check(j.contains("\"alertingMs\":8000")&&j.contains("\"nrMs\":33000")&&!j.contains("Lac")&&!j.contains(":200")&&j.contains("\"areaChanged\":true"),j);

        p.leg=(slot,now)->false;
        // From the network: the wish to leave comes before the call; the same area; the network allows VoLTE.
        say(p,"EPS","TAU Accept",",\"imsVoPs\":true",100000);
        say(p,"EPS","Extended Service Request",null,110000);say(p,"4G","RRC Connection Release",null,110200);say(p,"3G","RRC Connection Request",null,110900);
        p.call(0,0,-1,112000,1);p.call(0,2,-1,112100,1);p.call(0,0x85,16,115000,1);
        c=p.view(0).get(0);t=paint(p.view(0));
        check(p.view(0).size()==2&&c.incoming&&c.net==3&&t.contains("входящий")&&t.contains("разрешает, но телефон ушёл в 3G")&&!t.contains("Лишние"),t);

        // The attempt before: none, then VoLTE with a cause.
        p.call(0,0x82,-1,150000,1);p.domain(0,0,0,65535);say(p,"EPS","Extended Service Request",null,150400);
        check(p.view(0).get(0).tried==-1,"dialling tells nothing");
        p.domain(0,1,0,65535);check(paint(p.view(0)).contains("попытки через VoLTE не было"),"no attempt");
        p.domain(0,1,3,503);check(paint(p.view(0)).contains("пробовал VoLTE, не вышло: причина 503"),"an attempt");
        p.call(0,0x85,16,160000,1);

        // VoLTE and a call begun in 2G are no fallback; a refusal is told; a new clock of the modem breaks nothing.
        p.call(0,0x82,-1,200000,1);p.call(0,6,-1,203000,1);p.call(0,0x85,16,210000,1);
        check(p.view(0).size()==3,"VoLTE");
        p.call(0,0x82,-1,300000,1);say(p,"EPS","Extended Service Request",null,300400);say(p,"EPS","Service Reject",null,300900);p.call(0,0x85,-1,301000,1);
        check(paint(p.view(0)).contains("Service Reject"),"refused");
        say(p,"4G","RRC Connection Request",null,5);outgoing(p,50);
        check(p.view(0).size()==5&&p.view(1).isEmpty(),"after a restart "+p.view(0).size());
        for(int i=0;i<9;i++)outgoing(p,1000000+100000*i);
        check(p.view(0).size()==5,"kept calls");
        check(MipcScan.lte(0x4000)&&MipcScan.act(0x4000).equals("LTE+5G")&&!MipcScan.lte(2),"the anchor of 5G is LTE");
        System.out.println("CallPathTest OK");
    }
}
