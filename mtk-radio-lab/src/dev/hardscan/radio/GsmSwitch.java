package dev.hardscan.radio;

/**
 * Which SIM and which set of pages to show by itself: the 2G or 5G pages while the shown SIM is there, and the SIM of a
 * 2G call even when the other one was on the screen. All goes back when the SIM is in LTE again. A choice made by hand
 * holds until the next change of the network. A 5G leg of an LTE anchor (NSA) leaves the LTE pages.
 */
final class GsmSwitch {
    static final int LTE=0,GSM=1,NR=2;
    /** The set of pages that is due. */
    int set;
    /** The SIM to show. */
    int slot;
    private final int[] in=new int[2];
    private int back=-1,called=-1;
    private boolean byHand;

    static String[] titles(int set) { return set==GSM?ExpertGsm.TITLES:set==NR?ExpertNr.TITLES:ExpertLte.TITLES; }

    /** The user picked a SIM: it stays although the call is on the other one. */
    void choose(int slot) { this.slot=slot;back=-1;byHand=false;set=in[slot]; }

    /** The user picked a page of this set. */
    void pages(int set) { this.set=set;byHand=set!=in[slot]; }

    /** True when the SIM or the set of pages has to change. An empty SIM is a pause in the data, not a new network. */
    boolean update(RadioState.Snap snap) {
        int was=slot,before=set;
        for(int i=0;i<2;i++) {
            RadioState.Sim s=snap.sims[i];
            int now=s.gsm()?GSM:s.nr()?NR:LTE;
            if(s.empty()||now==in[i])continue;
            in[i]=now;
            if(i==slot)byHand=false;
            if(now!=GSM&&called==i)called=-1;
        }
        for(int i=0;i<2;i++)if(called<0&&in[i]==GSM&&snap.sims[i].gsm!=null&&snap.sims[i].gsm.call) {
            called=i;
            if(i!=slot) { back=slot;slot=i;byHand=false; }
        }
        if(called<0&&back>=0) { slot=back;back=-1;byHand=false; }
        if(!byHand)set=in[slot];
        return slot!=was||set!=before;
    }
}
