package dev.hardscan.radio;

/** What is worth a sound on the way: a drop, 5G gone while the connection lasts, the way down to 2G. */
final class Alerts {
    static final int NONE=0,DROP=1,NO_FIVE=2,TO_2G=3;
    /** 5G leaves for half a second at every handover, and with the end of the traffic: neither is a loss. */
    private static final long LOST_MS=5000,RECENT_MS=15000,STAY_MS=2000,PAUSE_MS=8000;
    private static final class Sim { long real=-1,off=-1,low=-1,drop=-1,high=-1;boolean told; }
    private final Sim[] sims={new Sim(),new Sim()};
    private long last=-1;

    int update(RadioState.Snap s) {
        long now=s.nowMs;
        if(last>=0&&now<last) { sims[0]=new Sim();sims[1]=new Sim(); }
        boolean first=last<0||now<last;
        last=now;
        int out=NONE;
        for(int i=0;i<2;i++) { int a=one(s,i,now,first);if(a!=NONE&&(out==NONE||a==DROP))out=a; }
        return out;
    }
    private int one(RadioState.Snap s,int slot,long now,boolean first) {
        Sim m=sims[slot];int out=NONE;
        long drop=-1;
        if(s.expertEvents!=null)for(LteEvents.Event e:s.expertEvents.events(slot)) {
            if(e.at<now-20000)break;
            if(e.at<=now&&Timeline.drop(e)) { drop=e.at;break; }
        }
        // The first look only learns what was before.
        if(first)m.drop=drop;
        else if(drop>m.drop) { if(m.drop<0||drop-m.drop>PAUSE_MS)out=DROP;m.drop=drop; }
        int net=Timeline.net(s.sims[slot]);
        if(net==Timeline.NO)return out;
        if(net==Timeline.G2) {
            if(m.low<0) { m.low=now;m.told=m.high<0; }
            if(!m.told&&now-m.low>=STAY_MS) { m.told=true;if(out==NONE)out=TO_2G; }
            m.real=m.off=-1;
            return out;
        }
        m.low=-1;m.high=now;
        if(net==Timeline.REAL) { m.real=now;m.off=-1; }
        else if(Timeline.five(net)) { if(m.off>=0)m.off=-1; }
        else if(m.real>=0) {
            if(m.off<0)m.off=now;
            if(m.off-m.real>RECENT_MS||!connected(s.sims[slot]))m.real=m.off=-1;
            else if(now-m.off>=LOST_MS) { m.real=m.off=-1;if(out==NONE)out=NO_FIVE; }
        }
        return out;
    }
    private static boolean connected(RadioState.Sim s) { return s.rrc!=null&&s.rrc.startsWith("соединение"); }
}
