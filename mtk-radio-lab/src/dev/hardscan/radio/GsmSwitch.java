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

    /** Is there anything on this page? Without the modem only the pages Android can fill; −2 is the overview, −1 the carriers. */
    static boolean open(int set,int page,boolean androidOnly) {
        if(!androidOnly||set==LTE&&page==-2)return true;
        for(int x:set==GSM?ExpertGsm.ANDROID:set==NR?ExpertNr.ANDROID:ExpertLte.ANDROID)if(x==page)return true;
        return false;
    }
    /** The page to show for the wanted one; the wish itself is kept for the return of the modem. */
    static int fit(int set,int page,boolean androidOnly) { return open(set,page,androidOnly)?page:set==LTE&&page<0?-2:0; }
    /** Before the numbered LTE pages stand the overview (−2) and the carriers (−1). */
    static int first(int set) { return set==LTE?-2:0; }
    /** The next page to the side that has something, or this one at the edge. */
    static int step(int set,int page,int way,boolean androidOnly) {
        for(int i=page+way;i>=first(set)&&i<titles(set).length;i+=way)if(open(set,i,androidOnly))return i;
        return page;
    }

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
