package dev.hardscan.radio;
import java.io.*;import java.lang.reflect.*;import java.util.*;
/**
 * How often the rows of the pages move. A recording second by second; a jump is a second in which a name that was on the page a second
 * before stands at another height. Once as drawn, once with Steady. Args: recording, seconds of work at most.
 */
public class JumpAudit {
  static class Sum { int n,jumps,late;float height;Map<String,Integer> why=new TreeMap<>(); }
  static final Map<String,Sum[]> sums=new TreeMap<>();static final Map<String,Map<String,Float>> was=new HashMap<>();static final Map<String,Steady> steady=new HashMap<>();static final Map<String,Long> first=new HashMap<>();
  public static void main(String[] a) throws Exception {
    try(DataInputStream in=new DataInputStream(new FileInputStream("assets/places.bin"))) { System.out.println("places "+Steady.load(in,0,1000000)); }
    Steady.DEBUG=new TreeMap<>();long until=System.currentTimeMillis()+Integer.parseInt(a[1])*1000L;OverviewHistory h=new OverviewHistory();long[] last={0};
    try { new Feed(a[0],1000,(z,s)->{ last[0]=z/1000;if(System.currentTimeMillis()>until)throw new RuntimeException("time");
      h.update(s);
      for(int slot=0;slot<2;slot++) { RadioState.Sim m=s.sims[slot];if(m==null||m.empty())continue;
        boolean five=s.nrNative[slot]!=null&&s.nrNative[slot].active;
        String[] keys=five?ExpertNr.NSA_KEYS:m.lte()?ExpertLte.KEYS:m.gsm()?ExpertGsm.KEYS:m.umts()?ExpertUmts.KEYS:new String[0];
        String net=five?"N ":m.lte()?"L ":m.gsm()?"G ":"U ";
        for(int g=0;g<keys.length;g++) { if(keys[g].matches("signaling|events|faults"))continue;for(int mode=0;mode<2;mode++)page(net+keys[g]+" "+slot,s,h,slot,g,z,mode); }
      } }); } catch(RuntimeException e) { if(!"time".equals(e.getMessage()))e.printStackTrace(); }
    int[] all=new int[4];
    for(Map.Entry<String,Sum[]> e:sums.entrySet()) { Sum x=e.getValue()[0],y=e.getValue()[1];all[0]+=x.jumps;all[1]+=y.jumps;all[2]+=y.late;all[3]+=x.n;
      System.out.printf(Locale.ROOT,"%s|sec%d|jumps %d -> %d, after 60 s %d|height %.0f -> %.0f|%s%n",e.getKey(),x.n,x.jumps,y.jumps,y.late,x.height/x.n,y.height/y.n,y.why); }
    for(Map.Entry<String,Integer> e:Steady.DEBUG.entrySet())if(e.getValue()>1)System.out.println("  "+e.getValue()+" "+e.getKey());
    System.out.println("ALL page-seconds "+all[3]+" jumps "+all[0]+" -> "+all[1]+", after the first minute "+all[2]+" at "+last[0]+" s");System.exit(0);
  }
  static void page(String page,RadioState.Snap s,OverviewHistory h,int slot,int g,long z,int mode) {
    Map<String,Float> at=new LinkedHashMap<>();Map<String,Integer> seen=new HashMap<>();
    GraphPainter ink=(GraphPainter)Proxy.newProxyInstance(JumpAudit.class.getClassLoader(),new Class[]{GraphPainter.class},(o,me,ar)->{
      if(me.getName().equals("text")) { String t=Steady.plain((String)ar[0]);int c=(Integer)ar[5];if((c==ExpertLte.DIM||(Float)ar[3]>=34)&&t.matches(".*\\p{L}{2}.*")&&(Float)ar[3]>21)at.put(t+"~"+seen.merge(t,1,Integer::sum),(Float)ar[2]);return ((String)ar[0]).length()*((Float)ar[3])*.55f; }
      if(me.getName().equals("measure"))return ((String)ar[0]).length()*((Float)ar[1])*.55f;
      if(me.isDefault())return InvocationHandler.invokeDefault(o,me,ar);
      return null; });
    // The screen measures the page before it draws it.
    if(mode==1) { Steady k=steady.computeIfAbsent(page,x->new Steady(ink0));k.to=ink;k.begin(name(page),784,2,1000000+z);k.end(draw(k,page,s,h,slot,g));at.clear();seen.clear(); }
    GraphPainter p=ink;Steady k=null;String key=page+" "+mode;
    if(mode==1) { k=steady.computeIfAbsent(page,x->new Steady(ink0));k.to=ink;k.begin(name(page),784,2,1000000+z);p=k; }
    float y;
    y=draw(p,page,s,h,slot,g);
    done(k,y,page,mode,at,z);
  }
  static float draw(GraphPainter p,String page,RadioState.Snap s,OverviewHistory h,int slot,int g) {
    return page.startsWith("L")?ExpertLte.draw(p,s,h,slot,g,784,2,1500):page.startsWith("N")?ExpertNr.draw(p,s,h,slot,true,g,784,2,1500):page.startsWith("G")?ExpertGsm.draw(p,s,slot,g,784,2,1500):ExpertUmts.draw(p,s,slot,g,784,2,1500);
  }
  static void done(Steady k,float y,String page,int mode,Map<String,Float> at,long z) {
    String key=page+" "+mode;
    if(k!=null)y=k.end(y);
    Sum[] both=sums.computeIfAbsent(page,x->new Sum[]{new Sum(),new Sum()});Sum u=both[mode];u.n++;u.height+=y/2;
    first.putIfAbsent(page,z);
    Map<String,Float> before=was.put(key,at);
    if(before!=null)for(Map.Entry<String,Float> e:at.entrySet()) { Float b=before.get(e.getKey());if(b!=null&&Math.abs(b-e.getValue())>2) { u.jumps++;if(z-first.get(page)>60000) { u.late++;if(mode==1&&u.why.size()<6)u.why.merge(e.getKey()+Math.round(e.getValue()-b),1,Integer::sum); }break; } }
  }
  static String name(String page) { String[] t=page.split(" ");return (t[0].equals("L")?0:t[0].equals("G")?1:t[0].equals("U")?3:4)+"/"+t[1]+"/"+t[2]; }
  static final GraphPainter ink0=null;
}
