package dev.hardscan.radio;

/** Which moves turn the page and which belong to the page or the map. */
public final class PageSwipeTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    public static void main(String[] args) {
        float slop=20;
        check(PageSwipe.decide(10,5,30,false,slop)==0,"too short to tell");
        check(PageSwipe.decide(-30,5,30,false,slop)==1&&PageSwipe.decide(-30,5,900,false,slop)==1,"sideways on a page, also slowly");
        check(PageSwipe.decide(10,40,30,false,slop)==-1&&PageSwipe.decide(30,25,30,false,slop)==-1,"up and aslant is scrolling");
        check(PageSwipe.decide(30,5,60,true,slop)==1,"flick over the map");
        check(PageSwipe.decide(30,5,400,true,slop)==-1&&PageSwipe.decide(3,0,400,true,slop)==-1,"a held finger moves the map");
        check(PageSwipe.decide(5,30,60,true,slop)==-1,"the map goes up at once");
        check(PageSwipe.turns(-500,0,1000,1,900)&&PageSwipe.turns(500,0,1000,-1,900),"far enough");
        check(!PageSwipe.turns(-300,0,1000,1,900)&&PageSwipe.turns(-100,-1500,1000,1,900),"quick is enough");
        check(!PageSwipe.turns(-600,1500,1000,1,900)&&!PageSwipe.turns(-100,1500,1000,1,900),"thrown back");
        System.out.println("PageSwipeTest OK");
    }
}
