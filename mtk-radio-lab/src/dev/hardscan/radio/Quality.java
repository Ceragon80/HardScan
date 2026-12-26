package dev.hardscan.radio;

/** One scale of colours for the pages, the map and the report. The steps depend on the network: −90 dBm is weak in 2G and good in LTE. */
final class Quality {
    static final int LEVEL=0,RSRQ=1,NOISE=2;
    static final int STRONG=0xff1f9e3e,GOOD=0xff1fdc22,FAIR=0xffdcdc2e,WEAK=0xffee7c1e,BAD=0xffc02a2c;
    /** From the best to the worst. */
    static final int[] COLORS={STRONG,GOOD,FAIR,WEAK,BAD};
    // LTE and 5G; 2G; 3G. The bounds of LTE and 2G are those of NSG.
    private static final double[][][] STEPS={
        {{-85,-95,-105,-115},{-8,-10,-15,-20},{20,15,10,0}},
        {{-70,-80,-90,-100},null,{25,15,9,0}},
        {{-75,-85,-95,-105},{-6,-8,-12,-15.5},{20,15,10,0}}};

    private Quality() {}

    static double[] steps(String tech,int kind) {
        double[] s=STEPS["2G".equals(tech)?1:"3G".equals(tech)?2:0][kind];
        return s==null?STEPS[0][kind]:s;
    }
    /** 0 the best … 4 the worst, −1 without a value. */
    static int grade(String tech,int kind,double v) {
        if(Double.isNaN(v))return -1;
        double[] s=steps(tech,kind);
        for(int i=0;i<s.length;i++)if(v>=s[i])return i;
        return s.length;
    }
    static int color(String tech,int kind,double v) { int g=grade(tech,kind,v);return g<0?0xff5a5a5a:COLORS[g]; }
}
