package dev.hardscan.radio;
import java.io.*;import java.lang.reflect.*;import java.util.*;
/** Every row of every page, second by second: dashes, stale values, ranges, and one label with two values. */
public class RowAudit {
  static class Row { int n,dash,stale,active,activeStale;int most;double lo=1e18,hi=-1e18;Set<String> seen=new LinkedHashSet<>(); }
  static Map<String,Row> rows=new TreeMap<>();static Map<String,int[]> clash=new TreeMap<>();static Map<String,String> sample=new HashMap<>();
  public static void main(String[] a) throws Exception {
    RrcTree.shared=new RrcTree(new FileInputStream("assets/lte_rrc.bin"));RrcTree.nr=new RrcTree(new FileInputStream("assets/nr_rrc.bin"));
    DmfTrace t=new DmfTrace(new StringWriter(){public void write(String s){}public void write(char[] c,int o,int l){}},false);
    long[] f={-1},q={-1};long until=System.currentTimeMillis()+Integer.parseInt(a[1])*1000L;OverviewHistory h=new OverviewHistory();
    java.util.function.LongSupplier now=()->{long k=t.cells.ota.tick;if(k<0)return 0;if(f[0]<0)f[0]=k;return Math.max(0,Math.round((k-f[0])/15.625));};
    try(InputStream in=new BufferedInputStream(new FileInputStream(a[0]),1<<20)) { t.live(in,now::getAsLong,(x,p,l,cc,ca,av,cm,ul,pp,cf,id,s2)->{
      long z=now.getAsLong();if(z/1000==q[0])return;q[0]=z/1000;RadioState.Snap s=RadioState.merge(RadioState.update(t.cells,null,0,z),null,0,z);
      if(System.currentTimeMillis()>until)throw new RuntimeException("time");
      for(int slot=0;slot<2;slot++) { RadioState.Sim m=s.sims[slot];if(m==null||m.empty())continue;
        boolean five=s.nrNative[slot]!=null&&s.nrNative[slot].active,busy=m.dlMbps>1||m.ulMbps>1;Map<String,String> once=new HashMap<>();
        if(m.lte())for(int g=0;g<ExpertLte.KEYS.length;g++) { if(ExpertLte.KEYS[g].matches("signaling|events|flow|faults"))continue;page("L "+ExpertLte.KEYS[g],s,h,slot,g,false,busy,z,once); }
        if(five) for(int g=0;g<ExpertNr.NSA_KEYS.length;g++) { if(ExpertNr.NSA_KEYS[g].matches("signaling|events|flow|faults|volte|eutra"))continue;page("N "+ExpertNr.NSA_KEYS[g],s,h,slot,g,true,busy,z,once); }
        if(m.gsm())for(int g=0;g<ExpertGsm.KEYS.length;g++) { if(ExpertGsm.KEYS[g].matches("signaling|events|flow|faults"))continue;page("G "+ExpertGsm.KEYS[g],s,h,slot,g,false,busy,z,once); }
        if(m.umts())for(int g=0;g<ExpertUmts.KEYS.length;g++) { if(ExpertUmts.KEYS[g].matches("signaling|events|flow|faults"))continue;page("U "+ExpertUmts.KEYS[g],s,h,slot,g,false,busy,z,once); }
      } }); } catch(EOFException|RuntimeException e) { System.err.println("end "+e+" at "+q[0]+"s"); if(!(""+e).contains("time"))e.printStackTrace(); }
    for(Map.Entry<String,Row> e:rows.entrySet()) { Row r=e.getValue();if(r.n<5)continue;StringBuilder s=new StringBuilder();int k=0;for(String v:r.seen)if(k++<5)s.append(v).append(" ; ");
      System.out.printf(Locale.ROOT,"%s|n%d|dash%d%%|stale%d%%|busyStale%d%%|max%dс|%s|%s%n",e.getKey(),r.n,100*r.dash/r.n,100*r.stale/r.n,r.active==0?0:100*r.activeStale/r.active,r.most,r.lo>r.hi?"":r.lo+".."+r.hi,s); }
    for(Map.Entry<String,int[]> e:clash.entrySet())System.out.println("CLASH "+e.getKey()+" "+e.getValue()[1]+"/"+e.getValue()[0]+" "+sample.get(e.getKey()));
    System.exit(0);
  }
  static void page(String page,RadioState.Snap s,OverviewHistory h,int slot,int g,boolean nsa,boolean busy,long z,Map<String,String> once) {
    TreeMap<Integer,TreeMap<Float,String>> ink=new TreeMap<>();
    GraphPainter p=(GraphPainter)Proxy.newProxyInstance(RowAudit.class.getClassLoader(),new Class[]{GraphPainter.class},(o,me,ar)->{
      if(me.getName().equals("text")&&ar!=null&&ar[0] instanceof String) { float x=(Float)ar[1],y=(Float)ar[2];ink.computeIfAbsent(Math.round(y/4),k->new TreeMap<>()).put(x+ink.size()*1e-3f,(String)ar[0]); }
      if(me.getName().equals("measure"))return ((String)ar[0]).length()*((Float)ar[1])*.55f;
      if(me.isDefault())return InvocationHandler.invokeDefault(o,me,ar);
      Class<?> c=me.getReturnType();return c==float.class?(Object)0f:c==boolean.class?(Object)false:c==int.class?(Object)0:null; });
    try { if(page.startsWith("L"))ExpertLte.draw(p,s,h,slot,g,784,2);else if(page.startsWith("N"))ExpertNr.draw(p,s,h,slot,nsa,g,784,2,1500);else if(page.startsWith("G"))ExpertGsm.draw(p,s,slot,g,784,2,1500);else ExpertUmts.draw(p,s,slot,g,784,2,1500); }
    catch(RuntimeException e) { Row r=rows.computeIfAbsent(page+"|!!! "+e+" "+e.getStackTrace()[0],k->new Row());r.n+=5;return; }
    for(TreeMap<Float,String> line:ink.values()) { if(line.size()<2)continue;
      List<String> w=new ArrayList<>(line.values());String label=w.get(0);if(label.matches("[-−\\d ./%+].*")||label.length()>34)continue;
      String v=String.join(" # ",w.subList(1,w.size()));Row r=rows.computeIfAbsent(page+"|"+label,k->new Row());r.n++;boolean dash=true;for(String i:w.subList(1,w.size()))if(!i.matches("[-—–]"))dash=false;
      if(dash)r.dash++;java.util.regex.Matcher m=java.util.regex.Pattern.compile("↺(\\d+)([cсм]?)").matcher(v);boolean old=m.find();if(old) { r.stale++;int sec=Integer.parseInt(m.group(1))*(m.group(2).equals("м")?60:1);r.most=Math.max(r.most,sec); }
      if(busy) { r.active++;if(old)r.activeStale++; }
      if(r.seen.size()<200&&!dash)r.seen.add(v);
      for(String i:w.subList(1,w.size())) { m=java.util.regex.Pattern.compile("^[-−]?\\d+(\\.\\d+)?").matcher(i);if(m.find()) { double d=Double.parseDouble(m.group().replace('−','-'));r.lo=Math.min(r.lo,d);r.hi=Math.max(r.hi,d); } }
      if(w.size()==2&&!dash) { String key=page.charAt(0)+" "+label,b=once.putIfAbsent(key,page+" "+v);if(b!=null&&!b.startsWith(page+" ")) { int[] c=clash.computeIfAbsent(key,k->new int[2]);c[0]++;if(!b.substring(b.indexOf(' ',2)+1).equals(v)) { c[1]++;sample.put(key,z/1000+"с "+b+" / "+page+" "+v); } } }
    } }
}
