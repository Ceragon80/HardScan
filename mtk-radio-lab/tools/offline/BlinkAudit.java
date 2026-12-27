package dev.hardscan.radio;
import java.io.*;import java.lang.reflect.*;import java.util.*;
/**
 * Values that go out and come back: a row with a value, then dashes, then a value again. Args: recording, seconds of work at most, "steady" for the page as it is kept on the screen.
 * Prints for each row: seconds, times it went out and came back, share of dashes, the longest gap, the last value before the first gap and the first after.
 */
public class BlinkAudit {
  static final class Row { int n,dash,blinks,longest,gone,same;String last,sample=""; }
  static boolean steady;static final Map<String,Steady> keeps=new HashMap<>();static final Map<String,Row> rows=new TreeMap<>();
  public static void main(String[] a) throws Exception {
    long until=System.currentTimeMillis()+Integer.parseInt(a[1])*1000L;steady=a.length>2;OverviewHistory h=new OverviewHistory();long[] at={0};
    try { new Feed(a[0],1000,(z,s)->{ if(System.currentTimeMillis()>until)throw new RuntimeException("time");at[0]=z/1000;h.update(s);
      for(int slot=0;slot<2;slot++) { RadioState.Sim m=s.sims[slot];if(m==null||m.empty())continue;
        boolean five=s.nrNative[slot]!=null&&s.nrNative[slot].active;
        String[] keys=five?ExpertNr.NSA_KEYS:m.lte()?ExpertLte.KEYS:m.gsm()?ExpertGsm.KEYS:m.umts()?ExpertUmts.KEYS:new String[0];
        for(int g=0;g<keys.length;g++) { if(keys[g].matches("signaling|events|flow|faults"))continue;page((five?"N ":m.lte()?"L ":m.gsm()?"G ":"U ")+slot+" "+keys[g],s,h,slot,g,z); }
      } }); } catch(RuntimeException e) { if(!"time".equals(e.getMessage()))throw e; }
    System.out.println("recording "+at[0]+" s");
    List<Map.Entry<String,Row>> l=new ArrayList<>(rows.entrySet());l.sort((x,y)->y.getValue().blinks-x.getValue().blinks);
    for(Map.Entry<String,Row> e:l) { Row r=e.getValue();if(r.blinks>0)System.out.printf("%s|n%d|blinks %d, came back the same %d|dash %d%%|longest %d s|%s%n",e.getKey(),r.n,r.blinks,r.same,100*r.dash/r.n,r.longest,r.sample); }
    System.exit(0);
  }
  static final class Mark { String label;float y;final List<Object[]> texts=new ArrayList<>(); }
  static void kept(String page,RadioState.Snap s,OverviewHistory h,int slot,int g,long z) {
    List<Object[]> texts=new ArrayList<>();
    GraphPainter p=(GraphPainter)Proxy.newProxyInstance(BlinkAudit.class.getClassLoader(),new Class[]{GraphPainter.class},(o,me,ar)->{
      if(me.getName().equals("text")) { texts.add(ar);return ((String)ar[0]).length()*((Float)ar[3])*.55f; }
      if(me.getName().equals("measure"))return ((String)ar[0]).length()*((Float)ar[1])*.55f;
      if(me.isDefault())return InvocationHandler.invokeDefault(o,me,ar);
      return null; });
    Steady k=keeps.computeIfAbsent(page,x->new Steady(p));k.to=p;k.begin(page,784,2,1000000+z);Steady.owners(k,s,slot);k.end(draw(k,page,s,h,slot,g));
    Map<Float,String> names=new HashMap<>();Set<String> here=new HashSet<>();
    for(Object[] t:texts) { String v=(String)t[0];float y=(Float)t[2];
      if(((Integer)t[5]&0xffffff)==(ExpertLte.DIM&0xffffff)&&v.matches("(?s).*\\p{L}.*")) { names.merge(y,v,(q,r)->q+" "+r);continue; }
      if((Float)t[3]<19f||v.isEmpty())continue;
      value(page+"|"+names.getOrDefault(y,"")+"|y"+Math.round(y)+" x"+Math.round((Float)t[1]),v,z,here); }
    for(Map.Entry<String,Row> e:rows.entrySet())if(e.getKey().startsWith(page+"|")&&!here.contains(e.getKey()))count(e.getValue(),null,z);
  }
  static float draw(GraphPainter p,String page,RadioState.Snap s,OverviewHistory h,int slot,int g) {
    return page.startsWith("L")?ExpertLte.draw(p,s,h,slot,g,784,2,1500):page.startsWith("N")?ExpertNr.draw(p,s,h,slot,true,g,784,2,1500):page.startsWith("G")?ExpertGsm.draw(p,s,slot,g,784,2,1500):ExpertUmts.draw(p,s,slot,g,784,2,1500);
  }
  static void page(String page,RadioState.Snap s,OverviewHistory h,int slot,int g,long z) {
    if(steady) { kept(page,s,h,slot,g,z);return; }
    List<Mark> all=new ArrayList<>();
    GraphPainter p=(GraphPainter)Proxy.newProxyInstance(BlinkAudit.class.getClassLoader(),new Class[]{GraphPainter.class},(o,me,ar)->{
      if(me.getName().equals("place")) { Mark m=new Mark();m.label=ar[0]+" "+ar[1];all.add(m);return ar[2]; }
      if(me.getName().equals("text")) { if(!all.isEmpty())all.get(all.size()-1).texts.add(ar);else { Mark m=new Mark();m.label="top";all.add(m);m.texts.add(ar); }return ((String)ar[0]).length()*((Float)ar[3])*.55f; }
      if(me.getName().equals("measure"))return ((String)ar[0]).length()*((Float)ar[1])*.55f;
      if(me.isDefault())return InvocationHandler.invokeDefault(o,me,ar);
      return null; });
    draw(p,page,s,h,slot,g);
    Map<String,Integer> count=new HashMap<>();Set<String> here=new HashSet<>();String section="";
    for(Mark m:all) {
      if(m.label.startsWith("title")) { section=Steady.plain(m.label.substring(6));continue; }
      if(m.label.matches("(head|legend|note|chart|gap|card).*"))continue;
      String key=page+"|"+section+"|"+Steady.plain(m.label);int c=count.merge(key,1,Integer::sum);if(c>1)key+="#"+c;
      Map<Float,String> names=new HashMap<>();int k=0;
      for(Object[] t:m.texts) { String v=(String)t[0];boolean label=(Integer)t[5]==ExpertLte.DIM&&v.matches("(?s).*\\p{L}.*");if(label) { names.put((Float)t[1],v);continue; }
        if((Float)t[3]<21.6f||v.isEmpty())continue;
        value(key+"|"+(names.containsKey((Float)t[1])?names.get((Float)t[1]):"")+k++,v,z,here); }
    }
    // A row that is not drawn at all has gone out as well.
    for(Map.Entry<String,Row> e:rows.entrySet())if(e.getKey().startsWith(page+"|")&&!here.contains(e.getKey()))count(e.getValue(),null,z);
  }
  static void value(String key,String v,long z,Set<String> here) { here.add(key);count(rows.computeIfAbsent(key,k->new Row()),v.matches("[-—–x/ ]*|n/a")?null:v,z); }
  static void count(Row r,String v,long z) {
    r.n++;
    if(v==null) { r.dash++;if(r.last!=null)r.gone++;return; }
    if(r.gone>0) { r.blinks++;r.longest=Math.max(r.longest,r.gone);if(plain(r.last).equals(plain(v)))r.same++;if(r.sample.length()<90)r.sample+=z/1000+"с: "+r.last+" → -("+r.gone+") → "+v+"; ";r.gone=0; }
    r.last=v;
  }
  static String plain(String v) { return v.replaceAll(" ?↺.*",""); }
}
