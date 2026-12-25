package dev.hardscan.radio;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** SIP of a call in ICD 0x2000 and the voice packets of 0x2224. Every record is invented. */
public final class ImsCallTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static final StringBuilder LOG=new StringBuilder();
    private static final List<LteSignal> SEEN=new ArrayList<>();
    private static void put(byte[] r,int o,String s) { byte[] b=s.getBytes(StandardCharsets.US_ASCII);System.arraycopy(b,0,r,o,b.length); }
    private static void sip(ImsCall c,double ms,boolean up,int method,int code,String id,String reason) {
        byte[] r=new byte[1430];r[0]=2;int b=1;
        r[b]=(byte)(up?0:1);r[b+2]=2;r[b+3]=(byte)(code>0?1:0);r[b+4]=(byte)method;r[b+5]=(byte)code;r[b+6]=(byte)(code>>8);
        put(r,b+7,"INVITE tel:SECRET");put(r,b+519,"fd00:0:0:1");put(r,b+647,id);r[b+775]=1;put(r,b+777,reason);put(r,b+1161,"96;3,98;2,97;42");
        c.message(0,r,b,1430,ms,(long)ms,LOG);
    }
    private static String paint(List<ImsCall.Call> all) {
        StringBuilder b=new StringBuilder();
        ImsCall.draw(new GraphPainter() {
            public void rect(float l,float t,float r,float o,float x,int c) {}
            public void line(float a,float o,float c,float e,float w,int k) {}
            public void polyline(float[] xy,int n,float w,int c) {}
            public void polygon(float[] xy,int n,int c) {}
            public float text(String t,float x,float y,float size,boolean bold,int color,int align) { b.append(t).append("|");return 0; }
            public float measure(String t,float size,boolean bold) { return t.length()*size*.55f; }
        },all,360,1,0);
        return b.toString();
    }
    public static void main(String[] args) {
        ImsCall c=new ImsCall();c.signals=(slot,m)->SEEN.add(m);c.events=new LteEvents();
        sip(c,500,true,0,0,"reg","");
        check(paint(c.view(0)).isEmpty()&&SEEN.size()==1,"a registration is no call");
        double t=1000;
        sip(c,t,true,1,0,"a1","");sip(c,t+60,false,1,100,"a1","");sip(c,t+2060,false,1,183,"a1","");sip(c,t+2070,true,13,0,"a1","");sip(c,t+2500,false,13,200,"a1","");
        sip(c,t+2800,false,1,180,"a1","");sip(c,t+10000,false,1,200,"a1","");sip(c,t+10010,true,6,0,"a1","");
        // 200 packets of 20 ms: two are lost, one comes 150 ms late, ten are of silence.
        int n=65500;
        for(int i=0;i<200;i++) { if(i==50||i==51)continue;c.packet(0,0,(n+i)&0xffff,320L*i,5,i>=190?6:61,t+11000+20*i+(i==120?150:0)); }
        c.packet(0,1,7,0,5,61,t+11000);
        ImsCall.Call v=c.view(0).get(0);
        check(v.voice[0].lost==2&&v.voice[0].packets==198&&v.voice[0].silence==10&&v.voice[0].pauses==1&&Math.round(v.voice[0].longest)==150,"packets "+v.voice[0].lost+" "+v.voice[0].longest);
        check(v.outcome().equals("идёт разговор")&&c.header(0)==60,"in the call");
        sip(c,t+40000,false,7,0,"a1","X.int;add-info=1,Q.850;cause=16");sip(c,t+40004,true,7,200,"a1","");
        c.packet(0,0,1,0,5,61,t+41000);
        v=c.view(0).get(0);String s=paint(c.view(0));
        for(String x:new String[]{"Ход звонка VoLTE","исходящий · завершила другая сторона или сеть · причина 16","INVITE → сеть приняла|60 мс","Поиск абонента|2.0 с","гудки|740 мс","Гудки → ответ|7.2 с","Всего до гудков|2.8 с","Разговор|30.0 с","2 из 200 · 1.00 %","183 Session Progress","200 OK · PRACK","BYE"})check(s.contains(x),x+" in "+s);
        check(v.voice[0].packets==198&&v.lines.size()==10,"after the end "+v.lines.size());
        String j=LOG.toString();
        check(j.contains("ims_call_analysis")&&j.contains("\"ringingMs\":2800")&&j.contains("\"cause\":16")&&j.contains("\"lost\":2")&&j.indexOf("ims_call_analysis")==j.lastIndexOf("ims_call_analysis"),j);
        check(!j.contains("SECRET")&&!j.contains("a1")&&!j.contains("fd00")&&!s.contains("SECRET"),"no identities in the journal");
        LteSignal m=SEEN.get(1);
        check(m.tag().equals("SIP")&&m.name.equals("SIP INVITE")&&m.uplink&&m.details(null).contains("SDP: EVS, AMR-WB, DTMF")&&!m.details(null).contains("SECRET"),m.details(null));

        // A refusal, a cancelled call, an incoming one; broken records and a late packet.
        sip(c,60000,true,1,0,"b2","");sip(c,60500,false,1,486,"b2","");
        check(paint(c.view(0)).contains("отказ 486 Busy Here"),"busy");
        sip(c,70000,false,1,0,"c3","");sip(c,70100,true,1,180,"c3","");sip(c,75000,false,4,0,"c3","");sip(c,75010,true,1,487,"c3","");
        check(paint(c.view(0)).contains("входящий · отменён до ответа")||paint(c.view(0)).contains("входящий · отказ 487"),paint(c.view(0)));
        int size=SEEN.size();
        sip(c,80000,true,20,0,"d","");sip(c,80000,true,1,99,"d","");c.message(0,new byte[100],1,100,1,1,LOG);c.message(2,new byte[1430],1,1430,1,1,LOG);
        check(SEEN.size()==size&&c.view(0).size()==3&&c.view(1).isEmpty(),"broken records");
        ImsCall.Stream q=new ImsCall.Stream();q.packet(1,0,0,16,false);q.packet(3,640,40,16,false);q.packet(2,320,45,16,false);
        check(q.lost==0&&q.late==1,"an old number is late, not lost");
        for(int i=0;i<9;i++)sip(c,100000+i*1000,true,1,0,"e"+i,"");
        check(c.view(0).size()==5,"kept");
        System.out.println("ImsCallTest OK");
    }
}
