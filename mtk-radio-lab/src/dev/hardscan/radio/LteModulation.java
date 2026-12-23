package dev.hardscan.radio;

/**
 * Transport blocks per modulation, second and carrier of one SIM, from two DSP records that name the SIM and the carrier:
 * 0x1c0e (one per received PDSCH: MCS and size) and 0x19f8, in TDD 0x19f7 (one per uplink grant: MCS, size and RB).
 * Repetitions (MCS 29-31) say nothing about their modulation and are counted apart.
 */
final class LteModulation {
    static final int CARRIERS=5, SECONDS=60;
    /** [carrier][second % SECONDS][0 downlink, 1 uplink][LteTbs code]. */
    private final int[][][][] count=new int[CARRIERS][SECONDS][2][5];
    private final long[] stamp=new long[SECONDS];
    /** RI of the reception records, one per subframe: [carrier][second % SECONDS][RI - 1]. */
    private final int[][][] ranks=new int[CARRIERS][SECONDS][4];
    private final long[] rankMs=new long[CARRIERS];
    private final long[][] lastMs=new long[CARRIERS][2];
    /** Blocks whose size fits only one MCS table: [carrier][direction][0 = 64QAM, 1 = 256QAM]. */
    private final int[][][] proof=new int[CARRIERS][2][2];

    private final int sim;
    private final StringBuilder journal;
    private long open=-1;

    LteModulation(int sim,StringBuilder journal) { this.sim=sim;this.journal=journal;java.util.Arrays.fill(stamp,-1); }

    /** One line per carrier for a finished second: blocks as [repetitions, QPSK, 16QAM, 64QAM, 256QAM]. */
    private void close(long now) {
        int k=(int)(open%SECONDS);
        if(open>=0&&stamp[k]==open)for(int c=0;c<CARRIERS;c++) {
            int[][] v=count[c][k];
            int dl=java.util.Arrays.stream(v[0]).sum(),ul=java.util.Arrays.stream(v[1]).sum();
            if(dl+ul==0)continue;
            journal.append("{\"source\":\"%SRC%.lte_modulation\",\"sim\":").append(sim).append(",\"%TIME%\":").append(now)
                .append(",\"cellIndex\":").append(c);
            if(dl>0)journal.append(",\"dlBlocks\":").append(java.util.Arrays.toString(v[0]));
            if(ul>0)journal.append(",\"ulBlocks\":").append(java.util.Arrays.toString(v[1]));
            journal.append("}\n");
        }
    }

    synchronized void add(boolean ul,int carrier,int mcs,int bits,int rb,long now) {
        if(carrier<0||carrier>=CARRIERS||now<0)return;
        int way=ul?1:0,code;
        if(mcs>=29&&mcs<=31)code=LteTbs.RETX;
        else {
            boolean low=LteTbs.fits(ul,false,mcs,bits,rb),high=LteTbs.fits(ul,true,mcs,bits,rb);
            if(!low&&!high)return;
            int a=LteTbs.named(ul,false,mcs),b=LteTbs.named(ul,true,mcs);
            if(low!=high) { proof[carrier][way][high?1:0]++;code=high?b:a; }
            else if(a==b)code=a;
            // One size in both tables: the table this carrier has shown. DCI 1A uses the 64QAM table even next to 256QAM.
            // Three captures: 2444 to 0, 3 to 615, 0 to 601 and 0 to 240 blocks, so a stray match does not decide.
            else {
                int[] v=proof[carrier][way];
                if(v[1]>=3&&v[1]>10*v[0])code=b;
                else if(v[0]>=3&&v[0]>10*v[1])code=a;
                else return;
            }
        }
        int k=turn(now);
        count[carrier][k][way][code]++;
        lastMs[carrier][way]=now;
    }

    private int turn(long now) {
        long second=now/1000;int k=(int)(second%SECONDS);
        if(second!=open) { close(now);open=second; }
        if(stamp[k]!=second) {
            for(int[][][] c:count)for(int[] w:c[k])java.util.Arrays.fill(w,0);
            for(int[][] c:ranks)java.util.Arrays.fill(c[k],0);
            stamp[k]=second;
        }
        return k;
    }

    /** RI held by the phone for this carrier; 125 of 130 equal rank_indicator of the DMF text at the same moment. */
    synchronized void rank(int carrier,int ri,long now) {
        if(carrier<0||carrier>=CARRIERS||ri<1||ri>4||now<0)return;
        ranks[carrier][turn(now)][ri-1]++;
        rankMs[carrier]=now;
    }

    /** Another cell may use another table and its blocks say nothing about this one. */
    synchronized void clear() {
        for(int[][][] c:count)for(int[][] s:c)for(int[] w:s)java.util.Arrays.fill(w,0);
        for(int[][] c:proof)for(int[] w:c)java.util.Arrays.fill(w,0);
        for(long[] c:lastMs)java.util.Arrays.fill(c,0);
        for(int[][] c:ranks)for(int[] v:c)java.util.Arrays.fill(v,0);
        java.util.Arrays.fill(rankMs,0);
    }

    /** Copy for the screen; blocks before since are left out. */
    synchronized Shares shares(long since,long now) {
        Shares s=new Shares();
        for(int c=0;c<CARRIERS;c++)for(int w=0;w<2;w++)if(lastMs[c][w]>=since)s.at[c][w]=lastMs[c][w];
        for(int back=0;back<SECONDS;back++) {
            long second=now/1000-back;int k=(int)(second%SECONDS);
            if(second<0||stamp[k]!=second||second*1000<since)continue;
            for(int c=0;c<CARRIERS;c++)if(rankMs[c]>=since) { s.rankAt[c]=rankMs[c];s.ranks[c][SECONDS-1-back]=ranks[c][k].clone(); }
            for(int c=0;c<CARRIERS;c++)for(int w=0;w<2;w++)s.blocks[c][w][SECONDS-1-back]=count[c][k][w].clone();
        }
        return s;
    }

    static final class Shares {
        /** Last block: [carrier][direction]. */
        final long[][] at=new long[CARRIERS][2];
        /** [carrier][direction][second, the newest last][code], null without blocks. */
        final int[][][][] blocks=new int[CARRIERS][2][SECONDS][];

        final long[] rankAt=new long[CARRIERS];
        final int[][][] ranks=new int[CARRIERS][SECONDS][4];
        int[][] rankSeconds(int carrier) { return ranks[carrier]; }
        /** Percent of RI i+1 in the ten seconds that end with the last record; NaN without one. */
        double rank(int carrier,int i,long now) {
            if(rankAt[carrier]<=0)return Double.NaN;
            int all=0,own=0,end=SECONDS-1-(int)(now/1000-rankAt[carrier]/1000);
            for(int t=Math.max(0,end-9);t<=Math.min(SECONDS-1,end);t++) { for(int v:ranks[carrier][t])all+=v;own+=ranks[carrier][t][i]; }
            return all==0?Double.NaN:100.0*own/all;
        }

        long at(int carrier,boolean ul) {
            if(carrier>=0)return at[carrier][ul?1:0];
            long v=0;
            for(long[] c:at)v=Math.max(v,c[ul?1:0]);
            return v;
        }
        /** Percent of new blocks with this modulation in the seconds from..to; NaN without blocks. carrier -1: all. */
        double percent(int carrier,boolean ul,int code,int from,int to) {
            int all=0,own=0;
            for(int c=0;c<CARRIERS;c++) {
                if(carrier>=0&&c!=carrier)continue;
                for(int t=Math.max(0,from);t<=Math.min(SECONDS-1,to);t++) {
                    int[] v=blocks[c][ul?1:0][t];
                    if(v==null)continue;
                    for(int m=1;m<5;m++)all+=v[m];
                    own+=v[code];
                }
            }
            return all==0?Double.NaN:100.0*own/all;
        }
        /** The five seconds that end with the last block. */
        double recent(int carrier,boolean ul,int code,long now) {
            long at=at(carrier,ul);
            if(at<=0)return Double.NaN;
            int end=SECONDS-1-(int)(now/1000-at/1000);
            return percent(carrier,ul,code,end-4,end);
        }
    }
}
