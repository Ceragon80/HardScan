package dev.hardscan.radio;

/**
 * Does the transmitter have enough power? The modem tells the power each block asks for by the formula of the standard
 * and the most it may give now; it sends the smaller of the two. Counted over a second.
 */
final class PowerNeed {
    private static final int NONE=RadioState.NONE,FEW=10;
    private static final long SECOND=1000,GAP=3000;
    /** Blocks cut to the limit, %; what they lacked, the median, dB; the power asked by the last block, dBm. */
    int limited=NONE,lack=NONE,asked=NONE;
    long at;
    private long from=-1;private int blocks,cut;private final int[] lacks=new int[101];
    void add(int need,int most,long now) {
        if(need<-60||need>90||most<-10||most>33)return;
        if(from<0||now<from||now-from>GAP) { start(now); }
        asked=need;blocks++;
        if(need>most) { cut++;lacks[need-most]++; }
        if(now-from<SECOND||blocks<FEW)return;
        limited=Math.round(100f*cut/blocks);lack=0;at=now;
        for(int seen=0;cut>0&&2*(seen+=lacks[lack])<cut;)lack++;
        start(now);
    }
    private void start(long now) { from=now;blocks=cut=0;java.util.Arrays.fill(lacks,0); }
    boolean fresh(long now) { return limited!=NONE&&now>=at&&now-at<=5000; }
    /** «64 % · −5 dB». */
    String text() { return limited+" %"+(limited==0?"":" · −"+lack+" dB"); }
    /** «64 % блоков, обычно 5 дБ». */
    String words() { return words(limited,lack); }
    static String words(int limited,int lack) { return limited==0?"нет":limited+" % блоков, обычно "+lack+" дБ"; }
}
