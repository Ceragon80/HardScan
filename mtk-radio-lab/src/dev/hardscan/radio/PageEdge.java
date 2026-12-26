package dev.hardscan.radio;

import java.util.List;

/** Where a page meets the edge of the glass: nothing is shown cut in half. */
final class PageEdge {
    private PageEdge() {}

    /** How much lower the only chart of a page must be for the page to end on the glass; 0 when it does, or when the chart would become too small. */
    static float give(float height,float port,float chart,float least) {
        float over=height-port;
        return port<=0||over<=0||chart-over<least?0:over;
    }

    /** things: {top, bottom} of the texts and bars. The height above the lower edge from which everything is whole; not more than most. */
    static float lower(float edge,List<float[]> things,float most) {
        float cut=edge;
        for(boolean again=true;again;) {
            again=false;
            for(float[] t:things)if(t[0]<cut-1&&t[1]>cut+1&&edge-t[0]<=most) { cut=t[0];again=true; }
        }
        return cut;
    }
    /** The same under the upper edge. */
    static float upper(float edge,List<float[]> things,float most) {
        float cut=edge;
        for(boolean again=true;again;) {
            again=false;
            for(float[] t:things)if(t[0]<cut-1&&t[1]>cut+1&&t[1]-edge<=most) { cut=t[1];again=true; }
        }
        return cut;
    }
}
