package dev.hardscan.radio;

import java.util.*;

/** The order in which the pages follow one another, of every set its own. The numbers of the pages stay: the drawing and the settings go by them. */
final class PageOrder {
    private PageOrder() {}
    private static final int[][] orders=new int[GsmSwitch.SETS][];

    static String[] keys(int set) { return set==GsmSwitch.GSM?ExpertGsm.KEYS:set==GsmSwitch.NR?ExpertNr.KEYS:set==GsmSwitch.NSA?ExpertNr.NSA_KEYS:set==GsmSwitch.UMTS?ExpertUmts.KEYS:ExpertLte.KEYS; }
    /** As the pages are numbered, only the table of the cell right after the graph. */
    static int[] usual(int set) {
        List<Integer> l=new ArrayList<>();
        for(int i=0;i<keys(set).length;i++)l.add(i);
        Integer cells=Arrays.asList(keys(set)).indexOf("cells");
        l.remove(cells);l.add(1,cells);
        return ints(l);
    }
    static synchronized int[] of(int set) { if(orders[set]==null)orders[set]=usual(set);return orders[set]; }
    static synchronized void reset(int set) { orders[set]=usual(set); }

    /** Kept by names: a later version may have other pages. A page the text does not know comes after the one it usually follows. */
    static synchronized void load(int set,String text) {
        List<String> names=Arrays.asList(keys(set));
        List<Integer> l=new ArrayList<>();
        for(String s:text==null?new String[0]:text.split(",")) { int i=names.indexOf(s);if(i>=0&&!l.contains(i))l.add(i); }
        if(l.isEmpty()) { reset(set);return; }
        int before=-1;
        for(int page:usual(set)) { if(!l.contains(page))l.add(l.indexOf(before)+1,page);before=page; }
        orders[set]=ints(l);
    }
    static String save(int set) {
        StringBuilder b=new StringBuilder();
        for(int i:of(set))b.append(b.length()==0?"":",").append(keys(set)[i]);
        return b.toString();
    }
    /** The pages that have something to show, in their order. */
    static List<Integer> shown(int set,boolean androidOnly) {
        List<Integer> l=new ArrayList<>();
        for(int i:of(set))if(GsmSwitch.open(set,i,androidOnly))l.add(i);
        return l;
    }
    /** A new order of the shown pages; the hidden ones keep their places. */
    static synchronized void put(int set,List<Integer> shown) {
        int[] a=of(set).clone();
        Iterator<Integer> next=shown.iterator();
        for(int i=0;i<a.length;i++)if(shown.contains(a[i]))a[i]=next.next();
        orders[set]=a;
    }
    private static int[] ints(List<Integer> l) { int[] a=new int[l.size()];for(int i=0;i<a.length;i++)a[i]=l.get(i);return a; }

    /** Tiles of all the pages on one screen, as large as they fit. */
    static final class Grid {
        /** Height of a picture to its width. */
        static final float SHAPE=1.6f;
        final int columns,rows;
        final float cellW,cellH,tileW,tileH,left,top;
        /** name: room for the name under a tile. */
        Grid(int n,float l,float t,float r,float b,float gap,float name) {
            float best=0;int c=1;
            for(int i=1;i<=Math.max(1,n);i++) {
                int k=(n+i-1)/i;
                float q=Math.min((r-l)/i-gap,((b-t)/k-gap-name)/SHAPE);
                if(q>best) { best=q;c=i; }
            }
            columns=c;rows=Math.max(1,(n+c-1)/c);tileW=Math.max(1,best);tileH=tileW*SHAPE;
            cellW=(r-l)/columns;cellH=Math.min((b-t)/rows,(tileH+gap+name)*1.25f);
            left=l;top=t+(b-t-cellH*rows)/2;
        }
        float x(int i) { return left+cellW*(i%columns)+(cellW-tileW)/2; }
        float y(int i) { return top+cellH*(i/columns); }
        /** The place under a point, or the nearest one. */
        int at(float x,float y,int n) {
            int c=Math.max(0,Math.min(columns-1,(int)Math.floor((x-left)/cellW))),r=Math.max(0,Math.min(rows-1,(int)Math.floor((y-top)/cellH)));
            return Math.min(n-1,r*columns+c);
        }
    }
}
