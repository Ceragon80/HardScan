package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

public final class CarrierLayoutTest {
    private static final class Painter implements GraphPainter {
        final List<Float> tops=new ArrayList<>();
        final List<Float> baselines=new ArrayList<>();
        final List<String> labels=new ArrayList<>();
        float bottom;
        public void rect(float l,float t,float r,float b,float radius,int color) { tops.add(t); }
        public void line(float x,float y,float a,float b,float w,int c) { }
        public void polyline(float[] xy,int n,float w,int c) { }
        public void polygon(float[] xy,int n,int c) { }
        public float text(String s,float x,float y,float size,boolean bold,int c,int align) {
            labels.add(s); baselines.add(y); return 0;
        }
        public float measure(String s,float size,boolean bold) { return s.length()*size/2; }
        boolean contains(String s) { return labels.contains(s); }
    }

    private static Painter page(RadioState.Snap snap, int slot) {
        Painter p=new Painter();
        p.bottom=RadioGraph.draw(p,snap,360,1,null,slot,true);
        return p;
    }

    private static void sameLayout(Painter a,Painter b) {
        if(a.bottom!=b.bottom || !a.tops.equals(b.tops) || !a.baselines.equals(b.baselines))
            throw new AssertionError("Carrier layout shifted between snapshots");
    }

    public static void main(String[] args) {
        Painter empty=page(null,0);
        RadioState.Snap s=new RadioState.Snap();
        s.nowMs=20000;
        RadioState.Sim sim=s.sims[0];
        sim.tech="LTE"; sim.earfcn=525; sim.pci=123;
        sameLayout(empty,page(s,0)); // Android fallback.

        RadioState.Carrier last=new RadioState.Carrier();
        last.observed=1000; last.measuredUntil=11000;
        last.rxPower="-87 / -88 / — / —";
        last.rsrp=-87;
        last.ulReportedAt=1000; last.reportedUl=18525;
        last.remember(null);
        RadioState.Carrier pc=new RadioState.Carrier(), sc=new RadioState.Carrier();
        pc.label="PCell B1 525/123"; pc.primary=true; pc.index=0;
        pc.remember(last);
        sc.label="SCell7 B3 1724/202"; sc.index=7; sc.bwMHz=20;
        sim.carriers.add(sc); sim.carriers.add(pc); // Input order is not display order.
        sim.unassignedDl[15]=new RadioState.DlRow(1000,0,50,12,0,false);
        s.fromModem=true;
        Painter full=page(s,0);
        sameLayout(empty,full);
        if(!full.contains("SCell7 B3 1724/202") || !full.contains("20 МГц")
                || !full.contains("-87 ↺19с") || !full.contains("-87 / -88 / — / — ↺19с")
                || !full.contains("UL EARFCN 18525 · модем ↺19с") || !full.contains("SIM 1 · CC7 · CW1 ↺19с")
                || !full.contains("0 бит/с · BLER —"))
            throw new AssertionError("Missing or mislabeled carrier values: "+full.labels);
        Painter other=page(s,1);
        sameLayout(empty,other);
        if(other.contains("-87 ↺19с") || other.contains("SIM 1 · CC7 · CW1 ↺19с"))
            throw new AssertionError("Carrier rows leaked between SIMs");
        sim.carriers.clear();
        Painter released=page(s,0);
        sameLayout(empty,released);
        if(released.contains("-87 ↺19с") || released.contains("SCell7 B3 1724/202"))
            throw new AssertionError("Rendered outdated carrier without decoder confirmation");
        System.out.println("PASS fixed carrier layout and age");
    }
}
