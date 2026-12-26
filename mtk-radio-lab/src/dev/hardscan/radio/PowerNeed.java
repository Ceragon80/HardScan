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
    /** The correction the commands of the base station have added up to, f(i) of TS 36.213, the mean of the second, dB; plus asks to be louder. */
    int loop=NONE;
    private int loops,loopSum;
    long at;
    private long from=-1;private int blocks,cut;private final int[] lacks=new int[101];
    /** With f(i): the ranges of the dictionary of the modem. */
    void add(int need,int most,int loop,long now) {
        if(loop>=-141&&loop<=141&&(from<0||now>=from&&now-from<=GAP)) { loops++;loopSum+=loop; }
        add(need,most,now);
    }
    void add(int need,int most,long now) {
        if(need<-60||need>90||most<-10||most>33)return;
        if(from<0||now<from||now-from>GAP) { start(now); }
        asked=need;blocks++;
        if(need>most) { cut++;lacks[need-most]++; }
        if(now-from<SECOND||blocks<FEW)return;
        loop=loops==0?NONE:Math.round((float)loopSum/loops);limited=Math.round(100f*cut/blocks);lack=0;at=now;
        for(int seen=0;cut>0&&2*(seen+=lacks[lack])<cut;)lack++;
        start(now);
    }
    private void start(long now) { from=now;blocks=cut=loops=loopSum=0;java.util.Arrays.fill(lacks,0); }
    boolean fresh(long now) { return limited!=NONE&&now>=at&&now-at<=5000; }
    /** «+5 дБ»; null when it is not told. */
    static String loopText(int loop) { return loop==NONE?null:(loop>0?"+":loop<0?"−":"")+Math.abs(loop)+" дБ"; }
    /** «64 % · −5 dB». */
    String text() { return limited+" %"+(limited==0?"":" · −"+lack+" dB"); }
    /** «64 % блоков, обычно 5 дБ». */
    String words() { return words(limited,lack); }
    static String words(int limited,int lack) { return limited==0?"нет":limited+" % блоков, обычно "+lack+" дБ"; }
}
