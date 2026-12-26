package dev.hardscan.radio;
import java.io.*;import java.util.*;
/** What the app holds for LTE at every second of a recording, one line per value: ms, SIM, name, value. The input of lte_pairs.py. */
public class ShownDump {
  static final double NO=RadioState.NONE;
  static void put(PrintStream o,long z,int i,String k,double v) { if(v==NO||Double.isNaN(v)||v==-255||v==255)return;o.println(z+"\t"+i+"\t"+k+"\t"+v); }
  public static void main(String[] a) throws Exception {
        PrintStream o=new PrintStream(new BufferedOutputStream(System.out,1<<16));
    new Feed(a[0],500,(z,s)->{
      for(int i=0;i<2;i++) { RadioState.Sim v=s.sims[i];if(v==null||!v.lte())continue;
        put(o,z,i,"earfcn",v.earfcn);put(o,z,i,"pci",v.pci);put(o,z,i,"rsrp",v.rsrp);put(o,z,i,"rsrq",v.rsrq);put(o,z,i,"sinr",v.sinr);put(o,z,i,"rssi",v.rssi);put(o,z,i,"cqi",v.cqi);put(o,z,i,"ri",v.ri);
        put(o,z,i,"blerDl",v.blerDl);put(o,z,i,"blerUl",v.blerUl);put(o,z,i,"iblerUl",v.iblerUl);if(v.dlMbps>=0)put(o,z,i,"dl",v.dlMbps);if(v.ulMbps>=0)put(o,z,i,"ul",v.ulMbps);
        put(o,z,i,"pathLoss",v.pathLoss);put(o,z,i,"mcsDl",v.mcsDl);put(o,z,i,"phr",v.phr);put(o,z,i,"bw",v.bwMHz);
        IcdNative.Radio r=v.icdRadio;if(r!=null) { put(o,z,i,"txAntenna",r.txAntenna); }
        if(v.icd!=null)for(int k=0;k<v.icd.length;k++) { IcdNative.Cc c=v.icd[k];if(c==null)continue;String e=k+"";
          if(z-c.dlAt<1500) { put(o,z,i,"dlRb"+e,c.dlRb);put(o,z,i,"mcs"+e,c.mcs[0]);if(c.dlBlocks>0)put(o,z,i,"nbler"+e,100.*c.dlFailed/c.dlBlocks);put(o,z,i,"dlBlocks"+e,c.dlBlocks); }
          if(z-c.cqiAt<1500) { put(o,z,i,"cqiN"+e,c.cqi0);put(o,z,i,"riN"+e,c.ri); }
          if(z-c.ulAt<1500) { put(o,z,i,"nblerUl"+e,c.ulBlocks>0?100.*c.ulRetx/c.ulBlocks:NO);put(o,z,i,"ulBlocks"+e,c.ulBlocks);put(o,z,i,"pusch"+e,c.pusch);put(o,z,i,"plN"+e,c.pathLoss); }
          if(z-c.pucchAt<1500)put(o,z,i,"pucch"+e,c.pucch); }
        for(RadioState.Carrier c:v.carriers) { String e="@"+c.channel+"/"+c.pci;put(o,z,i,"crsrp"+e,c.rsrp);put(o,z,i,"csinr"+e,c.sinr);put(o,z,i,"cactive"+e,c.active?1:0); }
        for(RadioState.Neighbour n:v.neighbours) { put(o,z,i,"n@"+n.label.replace('\t',' '),n.level);put(o,z,i,"nq@"+n.label.replace('\t',' '),n.quality); }
      } });
    o.flush();System.exit(0); } }
