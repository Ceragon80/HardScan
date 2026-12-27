package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

/** Without the modem the screens hold only what Android gives: no dashes, no pages without contents. */
public final class AndroidOnlyTest {
    private static final class Page implements GraphPainter {
        final List<String> texts=new ArrayList<>();
        public void rect(float l,float t,float r,float b,float radius,int argb) {}
        public void line(float x0,float y0,float x1,float y1,float width,int argb) {}
        public void polyline(float[] xy,int n,float width,int argb) {}
        public void polygon(float[] xy,int n,int argb) {}
        public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
        public float text(String s,float x,float y,float size,boolean bold,int argb,int align) { texts.add(s);return measure(s,size,bold); }
        boolean empty() { for(String s:texts)if(s.trim().matches("-|—|n/a|.*[—] /.*|.*/ —.*|.*— МГц.*|.* n/a"))return true;return false; }
    }
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }

    private static RadioState.Sim lte(boolean full) {
        RadioState.Sim s=new RadioState.Sim();
        s.tech="LTE";s.android=true;s.earfcn=1300;s.pci=301;s.band=3;s.bwMHz=20;s.networkCode="001 02";s.plmn="Test";s.eci=12345678;s.tac=1234;s.rsrp=-90;
        if(!full)return s;
        s.data=true;s.rsrq=-11;s.sinr=12;s.rssi=-62;s.dlMbps=5;s.ulMbps=1;s.rrc="CONNECTED";
        RadioState.Neighbour n=new RadioState.Neighbour();n.label="1300/310";n.level=-100;n.quality=-14;s.neighbours.add(n);
        return s;
    }
    private static RadioState.Sim gsm() {
        RadioState.Sim s=new RadioState.Sim();
        s.tech="2G";s.slot=1;s.android=true;s.earfcn=77;s.pci=12;s.plmn="Test";s.cell="LAC 12 · CID 345";s.rxlev=-71;s.rxqual=1;s.ta="2";
        return s;
    }
    private static RadioState.Sim nr() {
        RadioState.Sim s=new RadioState.Sim();
        s.tech="NR";s.android=true;s.nr=new RadioState.NrCell();s.nr.sa=true;s.nr.arfcn=640000;s.nr.pci=321;s.nr.band=78;s.nr.ss[0]=-90;
        return s;
    }
    private static RadioState.Snap snap(RadioState.Sim a,RadioState.Sim b) {
        RadioState.Snap s=null;
        for(int t=0;t<5;t++)s=RadioState.merge(null,new RadioState.Sim[]{a,b},0,1000000+1000*t);
        s.androidOnly=true;
        return s;
    }

    private static String page(RadioState.Snap s,int n) { Page p=new Page();ExpertLte.draw(p,s,null,0,n,320,1,640);return String.join("|",p.texts); }
    /** What only the overview had is on the numbered pages now. */
    private static void moved() {
        RadioState.Snap s=snap(lte(false),gsm());s.androidOnly=false;s.gps="GPS 1.0, 2.0";
        RadioState.Sim m=s.sims[0];
        m.android=false;m.registration="001 01";m.registrationUntil=s.nowMs+1;
        m.broadcast=java.util.Arrays.asList("001-01","001-02");m.broadcastUntil=s.nowMs+1;
        m.bsr=new IcdScan.Bsr(s.nowMs,1,0,false,1<<22|5<<16);m.rlcUl="Новые 10 Б\nЗа 100 мс";
        m.txDbm=7;m.handovers=3;m.releases=2;
        if(s.metadata[0]!=null) { s.metadata[0].roam="роуминг";s.metadata[0].service="нет сети"; }
        else { m.roam="роуминг";m.service="нет сети"; }
        String c=page(s,8);
        for(String v:new String[]{"001 01 (MIPC)","001 01, 001 02","роуминг","нет сети","GPS 1.0, 2.0"})check(c.contains(v),v+" in "+c);
        check(page(s,7).contains("7 dBm"),"PHR power");
        check(page(s,1).contains("3 / 2"),"handovers");
        String t=page(s,9);
        check(t.contains("1: 5 · короткий")&&t.contains("Новые 10 Б"),"BSR "+t);
    }

    public static void main(String[] args) {
        for(int full=0;full<2;full++) {
            RadioState.Snap s=snap(lte(full==1),gsm());
            for(int page:ExpertLte.ANDROID) {
                Page p=new Page();ExpertLte.draw(p,s,null,0,page,320,1,640);
                check(!p.empty(),"LTE page "+page+" "+p.texts);
                check(p.texts.contains("1300"),"cell on page "+page);
            }
            for(int slot=0;slot<2;slot++) {
                Page p=new Page();RadioGraph.draw(p,s,320,1,null,slot);
                check(!p.empty(),"overview "+p.texts);
                check(!String.join("|",p.texts).contains("BSR"),"modem counters");
            }
            for(int page:ExpertGsm.ANDROID) {
                Page p=new Page();ExpertGsm.draw(p,s,1,page,320,1,640);
                check(!p.empty()&&p.texts.contains("345")&&p.texts.contains("12"),"2G page "+page+" "+p.texts);
            }
        }
        RadioState.Snap five=snap(nr(),new RadioState.Sim());
        for(int page:ExpertNr.ANDROID) {
            Page p=new Page();ExpertNr.draw(p,five,null,0,false,page,320,1,640);
            check(!p.empty()&&p.texts.contains("640000"),"5G page "+page+" "+p.texts);
        }
        // An empty SIM, and the full grid as soon as the modem is wanted.
        Page none=new Page();RadioGraph.draw(none,five,320,1,"Нет разрешений",1);
        check(!none.empty()&&none.texts.contains("Нет разрешений"),"empty SIM "+none.texts);
        RadioState.Snap modem=snap(lte(false),gsm());modem.androidOnly=false;
        Page all=new Page();ExpertLte.draw(all,modem,null,0,8,320,1,640);
        check(all.texts.contains("APN")&&all.empty(),"the full page is as it was");

        check(GsmSwitch.fit(GsmSwitch.LTE,13,true)==0&&GsmSwitch.fit(GsmSwitch.LTE,13,false)==13,"hidden page");
        check(GsmSwitch.fit(GsmSwitch.LTE,-1,true)==0&&GsmSwitch.fit(GsmSwitch.LTE,-2,false)==0,"a page of the old numbering");
        check(GsmSwitch.step(GsmSwitch.LTE,0,1,true)==7&&GsmSwitch.step(GsmSwitch.LTE,7,-1,true)==0&&GsmSwitch.step(GsmSwitch.LTE,9,1,true)==17&&GsmSwitch.step(GsmSwitch.LTE,17,1,true)==18&&GsmSwitch.step(GsmSwitch.LTE,18,1,true)==18,"swipe over hidden pages");
        check(GsmSwitch.step(GsmSwitch.LTE,0,1,false)==7&&GsmSwitch.step(GsmSwitch.LTE,7,1,false)==1&&GsmSwitch.step(GsmSwitch.LTE,6,1,false)==8&&GsmSwitch.step(GsmSwitch.LTE,0,-1,false)==0&&GsmSwitch.step(GsmSwitch.LTE,-1,1,true)==0&&GsmSwitch.step(GsmSwitch.GSM,0,-1,false)==0,"swipe with the modem");
        moved();
        System.out.println("AndroidOnlyTest OK");
    }
}
