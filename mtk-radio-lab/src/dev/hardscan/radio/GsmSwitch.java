package dev.hardscan.radio;

/**
 * Which SIM and which set of pages to show by itself: the 2G, 3G or 5G pages while the shown SIM is there, and the SIM of a
 * 2G call even when the other one was on the screen. All goes back when the SIM is in LTE again. Pages of
 * another network are not offered at all. A 5G leg of an LTE anchor (NSA) brings its own set and leaves the LTE pages in the panel.
 */
final class GsmSwitch {
    static final int LTE=0,GSM=1,NR=2,UMTS=3,NSA=4,SETS=5;
    /** The leg goes and comes back in half a second at every handover of the anchor: the pages wait before they leave. */
    static final long HOLD_MS=10000;
    /** The set of pages that is due. */
    int set;
    /** The SIM to show. */
    int slot;
    private final int[] in=new int[2];
    private final boolean[] leg=new boolean[2];
    private final long[] legAt=new long[2];
    private int back=-1,called=-1;
    private boolean byHand;

    static String[] titles(int set) { return set==GSM?ExpertGsm.TITLES:set==NR?ExpertNr.TITLES:set==NSA?ExpertNr.NSA_TITLES:set==UMTS?ExpertUmts.TITLES:ExpertLte.TITLES; }

    static String title(int set,int page) { return page==-2?"Обзор":page==-1?"Несущие":titles(set)[page]; }

    /** Is there anything on this page? Without the modem only the pages Android can fill; −2 is the overview, −1 the carriers. */
    static boolean open(int set,int page,boolean androidOnly) {
        if(!androidOnly||set==LTE&&page==-2)return true;
        for(int x:set==GSM?ExpertGsm.ANDROID:set==NR?ExpertNr.ANDROID:set==NSA?ExpertNr.NSA_ANDROID:set==UMTS?ExpertUmts.ANDROID:ExpertLte.ANDROID)if(x==page)return true;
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

    /** Are the pages of this set of any use in the network where the shown SIM is? */
    boolean offers(int set) { return set==in[slot]||set==LTE&&in[slot]==NSA; }

    /** The user picked a page of this set. */
    void pages(int set) { if(offers(set)) { this.set=set;byHand=set!=in[slot]; } }

    private void leg(int i,boolean lte,RadioState.Snap snap) {
        NrNative.View v=snap.nrNative[i];
        boolean on=lte&&(v!=null&&v.known?v.active&&v.nsa:snap.nr[i]!=null&&snap.nr[i].known()||snap.nrModem[i]!=null&&snap.nrModem[i].scg!=null);
        if(on) { leg[i]=true;legAt[i]=snap.nowMs; }
        else if(!lte||snap.nowMs-legAt[i]>=HOLD_MS||snap.nowMs<legAt[i])leg[i]=false;
    }

    /** True when the SIM or the set of pages has to change. An empty SIM is a pause in the data, not a new network. */
    boolean update(RadioState.Snap snap) {
        int was=slot,before=set;
        for(int i=0;i<2;i++) {
            RadioState.Sim s=snap.sims[i];
            if(!s.empty())leg(i,s.lte(),snap);
            int now=s.gsm()?GSM:s.umts()?UMTS:s.nr()?NR:leg[i]?NSA:LTE;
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
        if(!byHand||!offers(set)) { byHand=false;set=in[slot]; }
        return slot!=was||set!=before;
    }
}
