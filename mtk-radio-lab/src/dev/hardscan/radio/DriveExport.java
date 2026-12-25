package dev.hardscan.radio;

import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Writes the report of a drive: a PDF, or an archive with it, the workbook, the track for Google Earth and the table. */
final class DriveExport {
    final List<DriveLog.Point> points;final Collection<FaultLog.Fault> faults;final SiteBase base;final DriveReport report;final DriveStats stats;

    DriveExport(List<DriveLog.Point> points,List<DriveReport.Proc> procs,Collection<FaultLog.Fault> faults,SiteBase base) {
        this.points=points;this.faults=faults;this.base=base;
        stats=new DriveStats(points,procs,faults,base);
        report=new DriveReport(points,procs,faults,base);
        List<String> n=new ArrayList<>();for(DriveStats.Note x:stats.notes)n.add(x.text);
        report.notes=n;report.bands=stats.bandRows();report.added=stats.addedRows();
    }
    void csv(Writer w) throws IOException { w.write(DriveLog.HEADER+"\n");for(DriveLog.Point x:points)w.write(DriveLog.line(x)+"\n"); }
    void kml(Writer w,int metric,int most) throws IOException { DriveLog.kml(w,points,base.near(points,5000),faults,metric,most); }

    void pdf(OutputStream o,MapTiles tiles,MapSource source,String version) throws IOException {
        PdfDocument doc=new PdfDocument();
        try {
            Page p=new Page(tiles,source);
            DriveBook book=new DriveBook(stats,report,points,base,p,version);
            for(int i=0;i<book.size();i++) {
                PdfDocument.Page page=doc.startPage(new PdfDocument.PageInfo.Builder(DriveBook.WIDE,DriveBook.HIGH,i+1).create());
                p.canvas=page.getCanvas();
                try { book.draw(i,p); } finally { doc.finishPage(page); }
            }
            doc.writeTo(o);
        } finally { doc.close(); }
    }
    void zip(OutputStream o,MapTiles tiles,MapSource source,String version,int metric,String stamp) throws IOException {
        // The writers inside close what they are given: each file is made apart and then put in.
        ZipOutputStream z=new ZipOutputStream(o);
        ByteArrayOutputStream b=new ByteArrayOutputStream();pdf(b,tiles,source,version);put(z,"report-"+stamp+".pdf",b);
        b=new ByteArrayOutputStream();report.xlsx(b);put(z,"report-"+stamp+".xlsx",b);
        for(int i=0;i<2;i++) {
            z.putNextEntry(new ZipEntry("drive-"+stamp+(i==0?".kml":".csv")));
            Writer w=new BufferedWriter(new OutputStreamWriter(z,StandardCharsets.UTF_8));
            if(i==0)kml(w,metric==DriveLog.BEST?DriveLog.LEVEL:metric,0);else csv(w);
            w.flush();z.closeEntry();
        }
        z.finish();
    }
    private static void put(ZipOutputStream z,String name,ByteArrayOutputStream b) throws IOException { z.putNextEntry(new ZipEntry(name));b.writeTo(z);z.closeEntry(); }

    private static final class Page extends CanvasPainter implements DriveBook.Paper {
        private final MapTiles tiles;private final MapSource source;
        private final Paint image=new Paint(Paint.FILTER_BITMAP_FLAG);private final RectF box=new RectF();
        /** All the maps of the report have one view: a tile is asked for once. */
        private final Map<String,Bitmap> have=new HashMap<>();private int failed;
        Page(MapTiles tiles,MapSource source) { this.tiles=tiles;this.source=source; }

        @Override public void map(MapDraw m,float l,float t,float r,float b) {
            Canvas c=canvas;int saved=c.save();
            c.clipRect(l,t,r,b);c.translate(l,t);
            rect(0,0,m.w,m.h,0,0xffe8ebee);
            boolean any=false;
            if(source!=MapSource.NONE) {
                int z=source.level(m.zoom,1.6f),n=1<<z;double world=m.world(),side=world/n;
                int x0=(int)Math.floor((m.cx-m.w/2/world)*n),x1=(int)Math.floor((m.cx+m.w/2/world)*n);
                int y0=Math.max(0,(int)Math.floor((m.cy-m.h/2/world)*n)),y1=Math.min(n-1,(int)Math.floor((m.cy+m.h/2/world)*n));
                for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++) {
                    Bitmap i=tile(z,Math.floorMod(x,n),y);
                    if(i==null)continue;
                    float a=m.sx((double)x/n),d=m.sy((double)y/n);box.set(a,d,a+(float)side+.2f,d+(float)side+.2f);
                    c.drawBitmap(i,null,box,image);any=true;
                }
                if(any)rect(0,0,m.w,m.h,0,0x38ffffff); // Paler: the track is the matter here.
            }
            m.draw(this);
            String s=any?source.credit:source==MapSource.NONE?"":"подложка не загрузилась";
            if(!s.isEmpty()) { float n=measure(s,7,false);rect(m.w-n-8,m.h-12,m.w,m.h,0,0xd0ffffff);text(s,m.w-4,m.h-3.5f,7,false,0xff202020,RIGHT); }
            c.restoreToCount(saved);
        }
        private Bitmap tile(int z,int x,int y) {
            String k=z+"/"+x+"/"+y;
            Bitmap b=have.get(k);
            // Without a connection every tile would wait for its time to run out.
            if(b!=null||failed>=3||have.containsKey(k))return b;
            b=tiles.fetch(z,x,y);have.put(k,b);
            if(b==null)failed++;
            return b;
        }
    }
}
