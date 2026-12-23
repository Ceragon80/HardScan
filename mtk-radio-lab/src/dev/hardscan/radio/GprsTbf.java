package dev.hardscan.radio;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * The phone's own temporary block flows (TS 44.060 11.2) of one SIM. The control channel is shared: assignments and
 * acknowledgements of other phones arrive too, so a flow counts as own only by a chain of proof. The downlink TFI is in the
 * phone's own EGPRS Packet Downlink Ack/Nack; the uplink one comes from an assignment addressed to a flow already known,
 * to the phone's TLLI, or from the assignment that has given it the downlink TFI it now acknowledges.
 */
final class GprsTbf {
    private static final long LINK_MS=5000, RATE_MS=2000, ERROR_MS=10000;
    /** Payload octets of one RLC block, MCS-1 … 9 (TS 44.060 table 10.0a.1.1). */
    private static final int[] OCTETS={22,28,37,44,56,74,56,68,74};

    static final class Flow {
        int tfi=-1,window=-1,slots;
        long seenMs=-1;
        /** End of the blocks already reported, −1 until the first report. */
        private int top=-1;
        /** {ms, new blocks, blocks missing at their first report, octets} and {ms, LLC octets}. */
        private final ArrayDeque<long[]> reports=new ArrayDeque<>(),llc=new ArrayDeque<>();
    }
    private static final class Offer { long at;int dl=-1,ul=-1,dlWindow=-1,ulWindow=-1,dlSlots,ulSlots,ta=-1,mcs=-1; }

    final Flow dl=new Flow(),ul=new Flow();
    /** Coding of the uplink: MCS index from 0, or the CS index with {@link #egprs} false; −1 unknown. */
    int coding=-1,ta=-1;
    boolean egprs;
    /** In memory only, never written anywhere. */
    private int tlli;
    private boolean named;
    private final ArrayDeque<Offer> offers=new ArrayDeque<>();

    /** Downlink blocks delivered in order: {ms, blocks, octets}; the size comes from the blocks the modem prints after the count. */
    private final ArrayDeque<long[]> received=new ArrayDeque<>();
    /** LLC frames of the downlink by N(U): {ms, numbers passed, numbers never seen}. */
    private final ArrayDeque<long[]> numbers=new ArrayDeque<>();
    private int sizes,sizeSum,size;
    private long sizeAt=-1;
    private final int[] number=new int[16];
    { java.util.Arrays.fill(number,-1); }

    void delivered(int blocks,long now) {
        sizes=sizeSum=0;
        received.addLast(new long[]{now,blocks,(long)blocks*size});
        trim(received,now);
    }
    /** One block of the last count; of several sizes the mean is taken. */
    void block(int octets,long now) {
        size=octets;sizeAt=now;sizes++;sizeSum+=octets;
        long[] last=received.peekLast();
        if(last!=null)last[2]=last[1]*sizeSum/sizes;
    }
    /** Coding of the last downlink block for {@link GsmAccess#mcs}: 56 and 74 octets fit two schemes each; −1 unknown. */
    int dlCoding(long now) {
        if(sizeAt<0||now<sizeAt||now-sizeAt>ERROR_MS)return -1;
        switch(size) { case 22:return 0;case 28:return 1;case 37:return 2;case 44:return 3;case 56:return 9;case 68:return 7;case 74:return 10;default:return -1; }
    }
    double receivedKbps(long now) { return size==0?Double.NaN:rate(received,2,now); }
    /** Unacknowledged LLC frames are numbered modulo 512 per SAPI; a longer jump is a new start, not a loss. */
    void number(int sapi,int n,long now) {
        int step=number[sapi]<0?0:n-number[sapi]&511;
        number[sapi]=n;
        if(step<1||step>64)return;
        numbers.addLast(new long[]{now,step,step-1});
        trim(numbers,now);
    }
    double lostFrames(long now) { return share(numbers,now); }

    void tlli(int v) { tlli=v;named=true; }
    void llc(boolean uplink,int octets,long now) {
        ArrayDeque<long[]> q=(uplink?ul:dl).llc;
        q.addLast(new long[]{now,octets});
        trim(q,now);
    }
    private static void trim(ArrayDeque<long[]> q,long now) { while(!q.isEmpty()&&(now-q.peekFirst()[0]>ERROR_MS||now<q.peekFirst()[0]))q.removeFirst(); }

    /** Downlink control block, reader after the message type; true when it is about this phone. Throws at the end of a short block. */
    boolean down(int type,OtaScan.Bits b,long now) {
        switch(type) {
            case 2: return downlinkAssignment(b,now);
            case 7: return reconfigure(b,now);
            case 8: return release(b);
            case 9: return uplinkAck(b,now);
            case 10: return uplinkAssignment(b,now);
            default: return false;
        }
    }

    /** Address of an assignment: matches a flow or the TLLI of the phone. */
    private int toUl,toDl;
    private boolean toOwn;
    private void flow(OtaScan.Bits b) {
        boolean down=b.flag();int v=b.read(5);
        toUl=down?-1:v;toDl=down?v:-1;
        toOwn=down?v==dl.tfi:v==ul.tfi;
    }
    private void address(OtaScan.Bits b) {
        if(!b.flag()) { flow(b);return; }
        if(b.flag())throw new IndexOutOfBoundsException();
        int v=b.read(32);
        toUl=toDl=-1;toOwn=named&&v==tlli;
    }
    private static int advance(OtaScan.Bits b) { int v=b.flag()?b.read(6):-1;if(b.flag())b.read(7);return v; }
    private static int window(OtaScan.Bits b) { return 64+32*b.read(5); }
    private static void frequency(OtaScan.Bits b) {
        b.read(3);
        switch(b.read(2)) {
            case 0: b.read(10);break;
            case 1: b.read(10);if(b.flag()) { b.read(2);if(b.flag())b.read(2); }break;
            case 2:
                b.read(12);
                while(b.flag())b.read(4);
                if(!b.flag())b.skip(b.read(6)+1);else while(b.flag())b.read(6);
                break;
            default: b.read(12);b.skip(8*(b.read(4)+3));
        }
    }

    private boolean downlinkAssignment(OtaScan.Bits b,long now) {
        b.read(2);if(b.flag())b.read(16);
        address(b);
        boolean own=toOwn;
        if(b.flag())return false;
        b.read(4);
        Offer o=new Offer();o.at=now;
        o.dlSlots=slots(b.read(8));o.ta=advance(b);o.ul=toUl;
        if(b.flag())b.read(6);
        if(b.flag())frequency(b);
        o.dl=b.flag()?b.read(5):own?dl.tfi:toDl;
        if(b.flag())power(b);
        try {
            if(b.flag())start(b);
            if(!b.flag()&&b.flag()&&b.flag())o.dlWindow=window(b);
        } catch(IndexOutOfBoundsException e) { /* The window is optional and at the very end. */ }
        return offer(o,own);
    }
    private boolean reconfigure(OtaScan.Bits b,long now) {
        b.read(2);
        if(b.flag())return false;
        flow(b);
        boolean own=toOwn;int fromDl=toDl,fromUl=toUl;
        if(!b.flag()||b.read(2)!=0||b.flag())return false;
        Offer o=new Offer();o.at=now;
        o.mcs=b.read(4);b.read(1);
        if(b.flag())o.dlWindow=window(b);
        if(b.flag())o.ulWindow=window(b);
        b.read(2);
        o.ta=advance(b);if(b.flag())b.read(7);
        if(b.flag())b.read(2);
        b.read(2);
        o.dl=b.flag()?b.read(5):own?dl.tfi:fromDl;
        o.ul=b.flag()?b.read(5):own?ul.tfi:fromUl;
        o.dlSlots=slots(b.read(8));
        if(b.flag())frequency(b);
        if(!b.flag())o.ulSlots=dynamic(b,false,o);
        return offer(o,own);
    }
    private boolean uplinkAssignment(OtaScan.Bits b,long now) {
        b.read(2);if(b.flag())b.read(16);
        address(b);
        boolean own=toOwn;
        Offer o=new Offer();o.at=now;o.dl=toDl;
        boolean edge=b.flag();
        if(edge) {
            if(b.read(2)!=0)return false;
            if(b.flag()) { int v=b.read(32);own|=named&&v==tlli; }
            if(b.flag())return false;
            o.mcs=b.read(4);b.read(1);o.ulWindow=window(b);
            if(b.flag())while(b.flag())b.read(4);
            b.read(2);if(b.flag())b.read(4);
            o.ta=advance(b);if(b.flag())b.read(2);
        } else { b.read(3);o.ta=advance(b); }
        if(b.flag())frequency(b);
        if(b.read(2)!=1)return false;
        o.ulSlots=dynamic(b,true,o);
        if(o.ul<0)o.ul=toUl;
        if(!edge&&!own)return false; // A flow without EDGE of another phone.
        return offer(o,own);
    }
    private static int dynamic(OtaScan.Bits b,boolean assignment,Offer o) {
        b.read(1);if(b.flag())b.read(5);
        b.read(1);
        if(assignment&&b.flag())o.ul=b.read(5);
        if(b.flag())b.read(8);
        if(b.flag())start(b);
        int slots=0;boolean power=b.flag();
        if(power)b.read(4);
        for(int i=0;i<8;i++)if(b.flag()) { slots|=1<<i;b.read(power?8:3); }
        return slots;
    }
    private static void start(OtaScan.Bits b) { b.read(b.flag()?13:16); }
    private static void power(OtaScan.Bits b) { b.read(4);for(int i=0;i<8;i++)if(b.flag())b.read(5); }
    /** The allocation bitmap starts with timeslot 0; here bit n stands for timeslot n. */
    private static int slots(int map) { return Integer.reverse(map)>>>24; }

    private boolean offer(Offer o,boolean own) {
        if(own) { take(o);return true; }
        offers.addLast(o);
        while(offers.size()>40||!offers.isEmpty()&&o.at-offers.peekFirst().at>LINK_MS)offers.removeFirst();
        return false;
    }
    private void take(Offer o) {
        if(o.dl>=0)tfi(dl,o.dl,o.at);
        if(o.ul>=0)tfi(ul,o.ul,o.at);
        if(o.dlSlots!=0)dl.slots=o.dlSlots;
        if(o.ulSlots!=0)ul.slots=o.ulSlots;
        if(o.dlWindow>0)dl.window=o.dlWindow;
        if(o.ulWindow>0)ul.window=o.ulWindow;
        if(o.ta>=0)ta=o.ta;
        if(o.mcs>=0) { coding=o.mcs;egprs=true; }
    }
    private static void tfi(Flow f,int v,long now) { f.tfi=v;f.seenMs=now; }

    private boolean release(OtaScan.Bits b) {
        b.read(2);
        if(b.flag())return false;
        flow(b);
        if(!toOwn)return false;
        boolean up=b.flag(),down=b.flag();
        if(up)forget(ul);
        if(down)forget(dl);
        return true;
    }
    private static void forget(Flow f) { f.tfi=f.window=f.top=-1;f.slots=0; }

    private boolean uplinkAck(OtaScan.Bits b,long now) {
        b.read(2);
        if(b.read(2)!=0)return false;
        int tfi=b.read(5);
        boolean own=tfi==ul.tfi&&now-ul.seenMs<=ERROR_MS;
        if(!b.flag()) {
            if(!own||egprs)return false;
            coding=b.read(2);ul.seenMs=now;
            return true;
        }
        if(b.read(2)!=0)return false;
        int mcs=b.read(4);b.read(4);
        if(b.flag()) {
            own=named&&b.read(32)==tlli;
            if(own)ul.tfi=tfi;
        }
        if(!own)return false;
        int was=coding>=0&&egprs?coding:mcs;
        coding=mcs;egprs=true;ul.seenMs=now;
        try {
            b.read(1);
            if(b.flag()) { int v=advance(b);if(v>=0)ta=v; }
            if(b.flag())b.read(2);
            if(b.flag())power(b);
            if(b.flag())b.skip(b.read(6)+1);
            blocks(ul,b,was<OCTETS.length?OCTETS[was]:0,now);
        } catch(IndexOutOfBoundsException e) { /* Everything before is good without the bitmap. */ }
        return true;
    }

    /** EGPRS Packet Downlink Ack/Nack of the phone itself: its TFI. */
    void downlinkAck(int tfi,long now) {
        if(tfi!=dl.tfi||now-dl.seenMs>ERROR_MS) {
            for(Iterator<Offer> i=offers.descendingIterator();i.hasNext();) {
                Offer o=i.next();
                if(o.dl!=tfi||now-o.at>LINK_MS)continue;
                take(o);offers.remove(o);
                break;
            }
            if(tfi!=dl.tfi) { forget(dl); }
        }
        tfi(dl,tfi,now);
    }
    /** The rest of that message after the channel quality. */
    void downlinkBlocks(OtaScan.Bits b,long now) {
        if(b.flag())b.skip(24);
        if(b.flag())b.read(7);
        if(b.flag())b.skip(b.read(6)+1);
        blocks(dl,b,0,now);
    }

    /** EGPRS Ack/Nack Description (12.3.1): a block missing below the end of the window is counted once, when first reported. */
    private static void blocks(Flow f,OtaScan.Bits b,int octets,long now) {
        int left=b.flag()?b.read(8):b.left(),before=b.left();
        b.read(2);boolean end=b.flag();
        int ssn=b.read(11);
        if(b.flag()) { f.top=-1;return; } // Compressed bitmap: the next plain report starts anew.
        left-=before-b.left();
        int last=-1;
        java.util.BitSet got=new java.util.BitSet();
        for(int i=0;i<left;i++)if(b.flag()) { got.set(i);last=i; }
        int top=ssn+last+1&2047;
        if(!end||f.top<0||(top-f.top&2047)>=1024) { f.top=top;return; }
        int fresh=top-f.top&2047,missing=0;
        if(fresh==0)return;
        if(last>=0)for(int i=-1;i<last;i++)if((i<0||!got.get(i))&&last-i<fresh)missing++;
        f.top=top;
        f.reports.addLast(new long[]{now,fresh,missing,(long)fresh*octets});
        trim(f.reports,now);
    }

    boolean active(Flow f,long now) { return f.tfi>=0&&now>=f.seenMs&&now-f.seenMs<=ERROR_MS; }
    /** kbit/s over the last two seconds; NaN without a report in ten. */
    static double rate(ArrayDeque<long[]> q,int at,long now) {
        long sum=0;boolean any=false;
        for(long[] v:q)if(now>=v[0]&&now-v[0]<=ERROR_MS) { any=true;if(now-v[0]<RATE_MS)sum+=v[at]; }
        return any?sum*8.0/RATE_MS:Double.NaN;
    }
    double rlcKbps(long now) { return rate(ul.reports,3,now); }
    double llcKbps(Flow f,long now) { return rate(f.llc,1,now); }
    /** Percent of blocks missing at their first report, ten seconds. */
    double errors(Flow f,long now) { return share(f.reports,now); }
    private static double share(ArrayDeque<long[]> q,long now) {
        long all=0,bad=0;
        for(long[] v:q)if(now>=v[0]&&now-v[0]<=ERROR_MS) { all+=v[1];bad+=v[2]; }
        return all==0?Double.NaN:100.0*bad/all;
    }
    static String slotText(int slots) {
        StringBuilder t=new StringBuilder();
        for(int i=0;i<8;i++)if((slots>>i&1)!=0)t.append(t.length()==0?"":", ").append(i);
        return t.toString();
    }
}
