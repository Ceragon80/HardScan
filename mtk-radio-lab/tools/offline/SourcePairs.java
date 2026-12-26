package dev.hardscan.radio;
import java.io.*;import java.util.*;
/** Pairs of independent sources of one value: difference of the shown and the native. */
public class SourcePairs { static Map<String,List<Double>> m=new TreeMap<>();static Map<String,String> far=new TreeMap<>();
  static void add(String k,double shown,double other,String at) { if(Math.abs(shown)>1e8||Math.abs(other)>1e8||Double.isNaN(shown)||Double.isNaN(other))return;double d=shown-other;m.computeIfAbsent(k,q->new ArrayList<>()).add(d);if(!far.containsKey(k)||Math.abs(d)>Double.parseDouble(far.get(k).split(" ")[0]))far.put(k,String.format(Locale.ROOT,"%.1f %s %.1f/%.1f",Math.abs(d),at,shown,other)); }
  public static void main(String[] a) throws Exception {
  RrcTree.shared=new RrcTree(new FileInputStream("assets/lte_rrc.bin"));RrcTree.nr=new RrcTree(new FileInputStream("assets/nr_rrc.bin"));
  DmfTrace t=new DmfTrace(new StringWriter(){public void write(String s){}public void write(char[] c,int o,int l){}},false);
  long[] f={-1},q={-1};java.util.function.LongSupplier now=()->{long k=t.cells.ota.tick;if(k<0)return 0;if(f[0]<0)f[0]=k;return Math.max(0,Math.round((k-f[0])/15.625));};
  try(InputStream in=new BufferedInputStream(new FileInputStream(a[0]),1<<20)) { t.live(in,now::getAsLong,(x,p,l,cc,ca,av,cm,ul,pp,cf,id,s2)->{
    long z=now.getAsLong();if(z/1000==q[0])return;q[0]=z/1000;RadioState.Snap s=RadioState.merge(RadioState.update(t.cells,null,0,z),null,0,z);
    for(int i=0;i<2;i++) { RadioState.Sim v=s.sims[i];if(v==null||!v.lte())continue;IcdNative.Radio r=v.icdRadio;String at=z/1000+"с S"+(i+1);
      IcdNative.Cc g=v.icd==null?null:v.icd[0];boolean ulNow=g!=null&&z-g.ulAt<1500,dlNow=g!=null&&z-g.dlAt<1500;
      if(g!=null) { if(dlNow) { add("MCS DL cw0",v.mcsDl,g.mcs[0],at); } if(z-g.cqiAt<1500) { add("CQI",v.cqi,g.cqi0,at);add("RI",v.ri,g.ri,at); } if(ulNow&&g.need.fresh(z)&&v.phr!=RadioState.NONE)add("PHR-(pcmax-need)",v.phr,g.pcmax-g.need.asked,at);
        if(dlNow&&g.dlBlocks>50)add("BLER DL-ICD",v.blerDl,100.*g.dlFailed/g.dlBlocks,at);if(ulNow&&g.ulBlocks>50)add("BLER UL-ICD",v.blerUl,100.*g.ulRetx/g.ulBlocks,at); if(ulNow)add("PL sim-icd",v.pathLoss,g.pathLoss,at); }
      double dl=0,uu=0;if(v.icd!=null)for(IcdNative.Cc c:v.icd)if(c!=null) { if(z-c.dlRateAt<1500&&c.dlRate>0)dl+=c.dlRate/1e6;if(z-c.ulRateAt<1500&&c.ulRate>0)uu+=c.ulRate/1e6; }
      double sd=v.lteMbps[0]>=0?v.lteMbps[0]:v.dlMbps,su=v.lteMbps[1]>=0?v.lteMbps[1]:v.ulMbps;if(dl>2&&sd>2)add("DL % shown/MAC",100*sd/dl,100,at);if(uu>1&&su>1)add("UL % shown/MAC",100*su/uu,100,at);
      if(v.rsrp<0&&v.rsrp>-140&&v.rsrq!=RadioState.NONE&&v.rssi<0&&v.bwMHz>0)add("RSRQ-calc",v.rsrq,v.rsrp-v.rssi+10*Math.log10(v.bwMHz<2?6:5*v.bwMHz),at);
      for(RadioState.Carrier c:v.carriers) { if(!c.active)continue;int k=c.index;int[][] w=r==null||k<0||k>2||r.paths[k]==null||z-r.pathsAt[k]>1000?null:r.paths[k];
        if(w!=null) { int b=-999,sn=-999;for(int j=0;j<4;j++) { if(w[0][j]>-150)b=Math.max(b,w[0][j]);if(w[2][j]>-30&&w[0][j]>-150)sn=Math.max(sn,w[2][j]); } String who=k==0?"PCell":"SCell";if(k==0&&c.pci!=v.pci)who="PCell?";add("RSRP "+who+"-antennas",c.rsrp,b,at+" c"+k);add("SINR "+who+"-antennas",c.sinr,sn,at+" c"+k); }
        EmLteScan.Cc e=null;try { e=v.emPhy==null?null:v.emPhy.cc[k]; } catch(Throwable y) {}
        if(e!=null&&e.pathLoss!=RadioState.NONE&&z-e.pathLossAt<2000)add("PL+RSRP c"+(k==0?"0":"n"),e.pathLoss+c.rsrp,0,at+" c"+k+" pl"+e.pathLoss+" rsrp "+c.rsrp); }
      if(g!=null&&ulNow)add("PL+RSRP icd",g.pathLoss+v.rsrp,0,at);
    } }); } catch(EOFException e) {}
  System.out.println("## "+a[0].replaceAll(".*/",""));for(Map.Entry<String,List<Double>> e:m.entrySet()) { List<Double> l=e.getValue();Collections.sort(l);int n=l.size();System.out.printf(Locale.ROOT,"%-24s n%-4d 5%%:%.1f  50%%:%.1f  95%%:%.1f  худшее %s%n",e.getKey(),n,l.get(n/20),l.get(n/2),l.get(Math.min(n-1,n*19/20)),far.get(e.getKey())); }
  System.exit(0); } }
