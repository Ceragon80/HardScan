package dev.hardscan.radio;

/**
 * Which SIM and which set of pages to show by itself: the 2G pages while the shown SIM is in 2G, and the SIM of a
 * 2G call even when the other one was on the screen. All goes back when the SIM leaves 2G. A choice made by hand
 * holds until the next change of the network.
 */
final class GsmSwitch {
    /** The 2G pages are due. */
    boolean gsm;
    /** The SIM to show. */
    int slot;
    private final boolean[] in2g=new boolean[2];
    private int back=-1,called=-1;
    private boolean byHand;

    /** The user picked a SIM: it stays although the call is on the other one. */
    void choose(int slot) { this.slot=slot;back=-1;byHand=false;gsm=in2g[slot]; }

    /** The user picked a page of this set. */
    void pages(boolean gsm) { this.gsm=gsm;byHand=gsm!=in2g[slot]; }

    /** True when the SIM or the set of pages has to change. An empty SIM is a pause in the data, not a new network. */
    boolean update(RadioState.Snap snap) {
        int was=slot;
        boolean before=gsm;
        for(int i=0;i<2;i++) {
            RadioState.Sim s=snap.sims[i];
            if(s.empty()||s.gsm()==in2g[i])continue;
            in2g[i]=s.gsm();
            if(i==slot)byHand=false;
            if(!in2g[i]&&called==i)called=-1;
        }
        for(int i=0;i<2;i++)if(called<0&&in2g[i]&&snap.sims[i].gsm!=null&&snap.sims[i].gsm.call) {
            called=i;
            if(i!=slot) { back=slot;slot=i;byHand=false; }
        }
        if(called<0&&back>=0) { slot=back;back=-1;byHand=false; }
        if(!byHand)gsm=in2g[slot];
        return slot!=was||gsm!=before;
    }
}
