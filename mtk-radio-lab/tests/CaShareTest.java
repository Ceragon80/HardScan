package dev.hardscan.radio;
import java.util.List;
/** What the carriers of the aggregation gave. */
public class CaShareTest {
    static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    static EmLteScan.Cc cc(int earfcn,long bps,long at) { EmLteScan.Cc c=new EmLteScan.Cc();c.earfcn=earfcn;c.at=at;c.bps[0]=bps;return c; }
    public static void main(String[] a) {
        CaShare s=new CaShare();
        for(int k=1;k<=10;k++)s.add(k*1000,new EmLteScan.Cc[]{cc(1300,8000000,k*1000),null},new int[8]);
        check(s.shown().isEmpty(),"one carrier is no aggregation");
        for(int k=11;k<=50;k++)s.add(k*1000,new EmLteScan.Cc[]{cc(1300,8000000,k*1000),cc(100,0,k*1000),cc(3000,24000000,k*1000)},new int[]{-1,1,k%2,-1,-1,-1,-1,-1});
        List<CaShare.Part> l=s.shown();double all=CaShare.total(l);
        check(l.size()==3&&l.get(0).earfcn==3000&&CaShare.percent(l.get(0),all).equals("71 %")&&CaShare.percent(l.get(1),all).equals("29 %"),"parts "+all);
        check(l.get(0).working()==50&&!l.get(1).second&&l.get(2).working()==100&&CaShare.size(l.get(1).bytes).equals("50.0 МБ"),"time and size");
        check("B1 включена 100 % времени, данных 0 %".equals(CaShare.idle(l)),"idle "+CaShare.idle(l));
        // An old block of a carrier and a long gap are not counted as data.
        double was=CaShare.total(s.shown());
        s.add(200000,new EmLteScan.Cc[]{cc(1300,8000000,50000)},new int[8]);check(CaShare.total(s.shown())==was,"old report");
        s.add(300000,new EmLteScan.Cc[]{cc(1300,8000000,300000)},new int[8]);check(CaShare.total(s.shown())-was==2000000,"gap");
        // The point of the charts: levels of S2 and further, speed of every carrier; nothing without them.
        RadioState.Sim m=new RadioState.Sim();m.tech="LTE";m.earfcn=1300;m.pci=100;m.emPhy=new EmLteScan.Phy(1300,100,0,50,5,0,1000,1000,1000);m.emPhy.cc[0]=cc(1300,8000000,1000);
        RadioState.Point one=new RadioState.Point();one.expert(m,1000);check(one.each==null&&one.more==null,"alone");
        m.emPhy.cc[2]=cc(3000,24000000,1000);
        RadioState.Carrier c=new RadioState.Carrier();c.index=2;c.active=true;c.rsrp=-101;c.sinr=7;m.carriers.add(c);
        RadioState.Point p=new RadioState.Point();p.expert(m,1000);
        check(p.each.length==3&&p.each[0]==8&&p.each[1]==-1&&p.each[2]==24&&p.more[0]==-101&&p.more[1]==7&&p.more[2]==Short.MIN_VALUE,"point");
        System.out.println("CaShareTest OK");
    }
}
