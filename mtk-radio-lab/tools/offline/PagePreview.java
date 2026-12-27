package dev.hardscan.radio;
import java.awt.*;import java.awt.image.*;import java.io.*;import java.util.*;
/** Pages as "С прочерком" shows them after so many seconds of a recording: PagePreview raw.bin out.png 100 graph,ca_dl [light]. Run from mtk-radio-lab. */
public final class PagePreview { public static void main(String[] a) throws Exception {
 try(DataInputStream in=new DataInputStream(new FileInputStream("assets/places.bin"))){Steady.load(in,0,1000000);}
 OverviewHistory h=new OverviewHistory();String[] want=a[3].split(",");long at=Long.parseLong(a[2])*1000;Look.light=a.length>4;
 BufferedImage[] im=new BufferedImage[want.length];Steady[] st=new Steady[want.length];
 new Feed(a[0],1000,(z,s)->{h.update(s);if(z<at-60000&&at>0)return;try{
  boolean five=s.nrNative[0]!=null&&s.nrNative[0].active;String[] keys=five?ExpertNr.NSA_KEYS:ExpertLte.KEYS;
  for(int i=0;i<want.length;i++){BufferedImage b=new BufferedImage(784,2400,1);Graphics2D q=b.createGraphics();q.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);q.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
   GraphPainter p=GraphPreview.on(q);if(st[i]==null)st[i]=new Steady(p);st[i].to=p;int n=Arrays.asList(keys).indexOf(want[i]);
   st[i].begin((five?4:0)+"/"+want[i]+"/0",784,2,1000001+z);Steady.owners(st[i],s,0);float y=five?ExpertNr.draw(st[i],s,h,0,true,n,784,2,1500):ExpertLte.draw(st[i],s,h,0,n,784,2,1500);st[i].end(y);im[i]=b;}
  if(z<at)return;BufferedImage out=new BufferedImage(want.length*800,2400,1);Graphics2D o=out.createGraphics();for(int i=0;i<want.length;i++)o.drawImage(im[i],i*800,0,null);
  javax.imageio.ImageIO.write(out,"png",new File(a[1]));System.exit(0);}catch(IOException e){throw new RuntimeException(e);}});}}
