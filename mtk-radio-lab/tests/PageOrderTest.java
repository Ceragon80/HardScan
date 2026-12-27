package dev.hardscan.radio;
import java.util.*;

/** The order of the pages: every page once, kept by name, moved with the finger. */
public final class PageOrderTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void whole(int set) { Set<Integer> s=new TreeSet<>();for(int i:PageOrder.of(set))s.add(i);check(s.size()==PageOrder.keys(set).length&&PageOrder.of(set).length==s.size(),"each page once "+set); }
    public static void main(String[] args) {
        for(int set=0;set<GsmSwitch.SETS;set++) {
            check(PageOrder.keys(set).length==GsmSwitch.titles(set).length,"names "+set);
            whole(set);check(PageOrder.save(set).startsWith("graph,cells,"),"the cell comes second "+PageOrder.save(set));
            // Round by swipes, there and back.
            int n=0,p=-1;for(int q;(q=GsmSwitch.step(set,p,1,false))!=p;p=q)n++;
            check(n==PageOrder.keys(set).length,"all pages by swipes");
            p=n;int back=0;for(int q;(q=GsmSwitch.step(set,p,-1,false))!=p;p=q)back++;check(back==n&&p==0,"and back");
            for(int i=0;i<n;i++)check(!PageBoard.name(set,i).isEmpty(),"name");
        }
        int s=GsmSwitch.LTE;
        List<Integer> l=PageOrder.shown(s,false);l.remove((Integer)17);l.add(0,17);PageOrder.put(s,l);
        whole(s);check(PageOrder.of(s)[0]==17&&GsmSwitch.step(s,-1,1,false)==17&&GsmSwitch.step(s,17,1,false)==0,"Link Check first");
        String kept=PageOrder.save(s);PageOrder.reset(s);check(PageOrder.of(s)[0]==0,"as it was");
        PageOrder.load(s,kept);check(PageOrder.save(s).equals(kept),"kept");
        // Without the modem six pages are shown: the others stay where they were.
        PageOrder.reset(s);l=PageOrder.shown(s,true);check(l.equals(Arrays.asList(0,7,8,9,17,18)),"shown "+l);
        Collections.swap(l,1,5);PageOrder.put(s,l);whole(s);check(PageOrder.shown(s,true).equals(l)&&PageOrder.of(s)[2]==1,"hidden pages keep their places");
        // Of another version: an unknown page is dropped, a new one stands after its usual neighbour.
        PageOrder.load(s,"check,graph,gone,cells,graph");whole(s);
        check(PageOrder.of(s)[0]==17&&PageOrder.save(s).startsWith("check,")&&PageOrder.save(s).contains("graph,cells,rach,sessions"),PageOrder.save(s));
        PageOrder.load(s,"");check(PageOrder.of(s)[1]==7,"empty text");PageOrder.reset(s);

        for(float[] size:new float[][]{{360,640},{392,850},{850,392},{800,1200}})for(int n=1;n<=20;n++) {
            PageOrder.Grid g=new PageOrder.Grid(n,4,56,size[0]-4,size[1]-60,10,16);
            for(int i=0;i<n;i++) {
                check(g.x(i)>=4&&g.x(i)+g.tileW<=size[0]-4&&g.y(i)>=55&&g.y(i)+g.tileH+16<=size[1]-59,"tile outside "+n+" "+i);
                check(g.at(g.x(i)+g.tileW/2,g.y(i)+g.tileH/2,n)==i,"place under the finger");
            }
            check(g.at(-50,-50,n)==0&&g.at(5000,5000,n)==n-1,"beyond the edge");
            check(n<20||g.tileW>=40,"large enough "+g.tileW);
        }
        System.out.println("PageOrderTest OK");
    }
}
