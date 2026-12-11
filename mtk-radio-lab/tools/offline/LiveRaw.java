package dev.hardscan.radio;
import java.io.*;
public class LiveRaw {
    public static void main(String[] a) throws Exception {
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(a[1]), "UTF-8"));
             InputStream in = new BufferedInputStream(new java.util.zip.GZIPInputStream(new FileInputStream(a[0])))) {
            DmfTrace t = new DmfTrace(w, false);
            t.dataPs = Integer.getInteger("ps", 1);
            final String[] last = {""};
            final long[] clock = {0};
            t.live(in, () -> clock[0] += 3, (bytes, fields, l, changes, carriers, avg, carrierMcs, ul, primary, cfg, ident, sec) -> {
                ServingCellHistory.Identity id = ident == null ? null : ident.primary;
                last[0] = t.cells.summary(clock[0], id == null ? -1 : id.earfcn, id == null ? -1 : id.pci);
            });
            System.out.println(RadioOverview.render(t.cells,null,Integer.getInteger("ps",1),clock[0]));NsgPages.update(t.cells,null,Integer.getInteger("ps",1),t.powerMcs,clock[0]);for(int pi=1;pi<NsgPages.NAMES.length;pi++)System.out.println("=== PAGE "+NsgPages.NAMES[pi]+"\n"+NsgPages.latest[pi]);System.out.println(last[0]+t.cells.dsp.summary(clock[0],1));System.out.println(t.cells.meas.summary(clock[0],1)+"meas messages="+t.cells.meas.messages+" cells="+t.cells.meas.cellsDecoded);System.out.println(t.cells.mipc.summary(clock[0],1));System.out.println(t.cells.icd.summary(clock[0],1)+"icd messages="+t.cells.icd.messages+" cc="+t.cells.icd.decoded);System.out.println("mipc messages="+t.cells.mipc.messages+" decoded="+t.cells.mipc.decoded);System.out.println("dsp records="+t.cells.dsp.records+" decoded="+t.cells.dsp.decoded);
            System.out.println("blocks=" + t.cells.blocks + " records=" + t.cells.records + " cells=" + t.cells.cellRecords + " rejected=" + t.cells.rejected);
        }
    }
}
