package dev.hardscan.radio;
import java.io.*;import java.lang.reflect.*;import java.util.*;
/** assets/places.bin: the rows the pages show, learned from recordings. Args: out, seconds for each recording, recordings. Prints the labels for a check by eye. */
public class PlacesMaker {
  public static void main(String[] a) throws Exception {
    GraphPainter ink=(GraphPainter)Proxy.newProxyInstance(PlacesMaker.class.getClassLoader(),new Class[]{GraphPainter.class},(o,m,v)->{
      if(m.getName().equals("text"))return ((String)v[0]).length()*((Float)v[3])*.55f;
      if(m.getName().equals("measure"))return ((String)v[0]).length()*((Float)v[1])*.55f;
      return m.isDefault()?InvocationHandler.invokeDefault(o,m,v):null; });
    Steady k=new Steady(ink);long[] at={1000000};
    for(int i=2;i<a.length;i++) { long until=System.currentTimeMillis()+Integer.parseInt(a[1])*1000L;OverviewHistory h=new OverviewHistory();
      try { new Feed(a[i],1000,(z,s)->{ if(System.currentTimeMillis()>until)throw new RuntimeException("time");h.update(s);at[0]++;
        for(int slot=0;slot<2;slot++) { RadioState.Sim m=s.sims[slot];if(m==null||m.empty())continue;
          boolean five=s.nrNative[slot]!=null&&s.nrNative[slot].active;
          int set=five?m.lte()?GsmSwitch.NSA:GsmSwitch.NR:m.lte()?GsmSwitch.LTE:m.gsm()?GsmSwitch.GSM:m.umts()?GsmSwitch.UMTS:-1;if(set<0)continue;
          String[] keys=set==GsmSwitch.NSA?ExpertNr.NSA_KEYS:set==GsmSwitch.NR?ExpertNr.KEYS:set==GsmSwitch.LTE?ExpertLte.KEYS:set==GsmSwitch.GSM?ExpertGsm.KEYS:ExpertUmts.KEYS;
          for(int g=0;g<keys.length;g++) { if(keys[g].matches("signaling|events|faults"))continue;
            k.begin(set+"/"+keys[g]+"/0",784,2,at[0]);
            k.end(set==GsmSwitch.NSA||set==GsmSwitch.NR?ExpertNr.draw(k,s,h,slot,set==GsmSwitch.NSA,g,784,2,1500):set==GsmSwitch.LTE?ExpertLte.draw(k,s,h,slot,g,784,2,1500):set==GsmSwitch.GSM?ExpertGsm.draw(k,s,slot,g,784,2,1500):ExpertUmts.draw(k,s,slot,g,784,2,1500)); }
        } }); } catch(RuntimeException e) { if(!"time".equals(e.getMessage()))throw e; } }
    Steady.common();Steady.both();
    try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[0])))) { Steady.save(out,0); }
    for(String s:Steady.labels())if(!s.matches("\\d/\\w+/1 .*"))System.out.println(s);
    System.exit(0);
  }
}
