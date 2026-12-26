package dev.hardscan.radio;
import java.io.*;import java.util.function.*;
/** Replays a recording and shows its state every step ms of the recording. The screen of the app is limited by the real clock, a fast replay would skip most seconds. */
final class Feed {
  final DmfTrace trace=new DmfTrace(new StringWriter(){public void write(String s){}public void write(char[] c,int o,int l){}},false);
  private long first=-1,shown=-1;private final LongSupplier end;
  long now() { long k=trace.cells.ota.tick;if(k<0)return 0;if(first<0)first=k;return Math.max(0,Math.round((k-first)/15.625)); }
  interface Seen { void at(long ms,RadioState.Snap s); }
  Feed(String file,int step,Seen seen) throws IOException {
    end=this::now;RrcTree.shared=new RrcTree(new FileInputStream("assets/lte_rrc.bin"));RrcTree.nr=new RrcTree(new FileInputStream("assets/nr_rrc.bin"));
    try(InputStream in=new FilterInputStream(new BufferedInputStream(new FileInputStream(file),1<<20)) {
      public int read(byte[] b,int o,int l) throws IOException {
        long z=now();if(z>0&&z/step!=shown) { shown=z/step;seen.at(z,RadioState.merge(RadioState.update(trace.cells,null,0,z),null,0,z)); }
        return super.read(b,o,Math.min(l,16384)); } }) { trace.live(in,end,(x,p,l,cc,ca,av,cm,ul,pp,cf,id,s2)->{}); } catch(EOFException e) {}
  }
}
