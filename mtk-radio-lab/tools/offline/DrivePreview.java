package dev.hardscan.radio;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** Draws the map in its views and the pages of the report from the made up drive of DriveTest: DrivePreview <folder>. */
public final class DrivePreview {
    private static final class Paper implements DriveBook.Paper {
        final Graphics2D g;final GraphPreview p;
        Paper(Graphics2D g) { this.g=g;p=GraphPreview.on(g); }
        public void rect(float l,float t,float r,float b,float q,int c) { p.rect(l,t,r,b,q,c); }
        public void line(float a,float b,float c,float d,float w,int k) { p.line(a,b,c,d,w,k); }
        public void polyline(float[] xy,int n,float w,int c) { p.polyline(xy,n,w,c); }
        public void polygon(float[] xy,int n,int c) { p.polygon(xy,n,c); }
        public float text(String s,float x,float y,float z,boolean b,int c,int a) { return p.text(s,x,y,z,b,c,a); }
        public float measure(String s,float z,boolean b) { return p.measure(s,z,b); }
        public void map(MapDraw m,float l,float t,float r,float b) {
            Shape clip=g.getClip();java.awt.geom.AffineTransform at=g.getTransform();
            g.clip(new java.awt.geom.Rectangle2D.Float(l,t,r-l,b-t));g.translate(l,t);rect(0,0,m.w,m.h,0,0xffe8ebee);m.draw(this);
            g.setTransform(at);g.setClip(clip);
        }
    }
    private static BufferedImage image(int w,int h,double k,int color) {
        BufferedImage i=new BufferedImage((int)(w*k),(int)(h*k),BufferedImage.TYPE_INT_RGB);Graphics2D g=i.createGraphics();g.setColor(new Color(color));g.fillRect(0,0,i.getWidth(),i.getHeight());return i;
    }
    private static Paper paper(BufferedImage i,double k) {
        Graphics2D g=i.createGraphics();g.scale(k,k);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return new Paper(g);
    }
    public static void main(String[] a) throws Exception {
        for(int m=0;m<4;m++) {
            BufferedImage i=image(720,1300,1,0xdcdcdc);DriveTest.view(Math.min(m,2),m==3?DriveLog.BEST:DriveLog.LEVEL).draw(paper(i,1));
            javax.imageio.ImageIO.write(i,"png",new File(a[0],"map-"+m+".png"));
        }
        DriveBook b=DriveTest.book(paper(image(1,1,1,0),1));
        for(int n=0;n<b.size();n++) { BufferedImage i=image(DriveBook.WIDE,DriveBook.HIGH,1.4,0xffffff);b.draw(n,paper(i,1.4));javax.imageio.ImageIO.write(i,"png",new File(a[0],String.format("page-%02d.png",n+1))); }
        System.out.println("pages "+b.size());
    }
}
