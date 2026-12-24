package dev.hardscan.radio;

import java.util.*;

/** Everything over the tiles of the map: track, sites, the line to the serving sector, legend. Pixels of a w × h view. */
final class MapDraw {
    static final int NONE=RadioState.NONE;
    static final int LINE=0xff13c5dd,SECOND=0xffffbc41;
    private static final int PLATE=0xd0121417,TEXT=0xfff0f0f0,DIM=0xffb0b0b0;
    /** Centre in world coordinates; zoom: 2^zoom × 256 dp around the globe. */
    double cx=MapGeo.x(90),cy=MapGeo.y(60),zoom=3;
    float w,h,d;
    int metric,slot;
    boolean showSites=true;
    /** Parts of the sites that may be left out; the dots stay, and so does the serving sector with its line. */
    boolean showNames=true,showSectors=true;
    /** Free height at the bottom under the buttons. */
    float bottom;
    double lat=Double.NaN,lon=Double.NaN;float acc=-1,heading=Float.NaN;
    DriveLog.Point now;
    SiteBase sites=new SiteBase();
    List<DriveLog.Point> track=Collections.emptyList();
    /** station is known without a place too; serving is what can be drawn from the place. */
    SiteBase.Match serving,station;
    final List<SiteBase.Match> others=new ArrayList<>();
    String notice;
    /** Failures with a place, oldest first. */
    Collection<FaultLog.Fault> faults=Collections.emptyList();
    boolean showFaults=true;

    double world() { return 256*d*Math.pow(2,zoom); }
    float sx(double x) { return (float)((x-cx)*world()+w/2); }
    float sy(double y) { return (float)((y-cy)*world()+h/2); }
    float px(double lon) { return sx(MapGeo.x(lon)); }
    float py(double lat) { return sy(MapGeo.y(lat)); }
    void move(float dx,float dy) { cx-=dx/world();cy-=dy/world();clamp(); }
    /** The place under the fingers stays there. */
    void zoom(double by,float fx,float fy) {
        double x=cx+(fx-w/2)/world(),y=cy+(fy-h/2)/world();
        zoom=Math.max(2,Math.min(20,zoom+by));
        cx=x-(fx-w/2)/world();cy=y-(fy-h/2)/world();clamp();
    }
    private void clamp() { cx=cx-Math.floor(cx);cy=Math.max(0,Math.min(1,cy)); }
    void centre(double lat,double lon) { cx=MapGeo.x(lon);cy=MapGeo.y(lat); }

    /** Finds the sectors of the serving cell and of the added carriers for the last point. */
    void locate(RadioState.Sim s) {
        serving=station=null;others.clear();
        if(now==null||sites.size()==0)return;
        station=sites.find(now.tech,now.cell,now.area,now.channel,now.pci,lat,lon);
        if(Double.isNaN(lat))return;
        serving=station;
        if(s==null||!s.lte())return;
        for(RadioState.Carrier c:s.carriers) {
            if(c.primary||!c.active||c.channel==NONE||c.pci==NONE||c.channel==now.channel&&c.pci==now.pci)continue;
            // The added carrier has no number of its own; it stands with the PCell more often than not.
            double la=serving==null?lat:serving.sector.lat,lo=serving==null?lon:serving.sector.lon;
            SiteBase.Match m=sites.find("LTE",-1,NONE,c.channel,c.pci,la,lo);
            if(m!=null) { m.metres=MapGeo.metres(lat,lon,m.sector.lat,m.sector.lon);others.add(m); }
        }
    }

    static double beam(SiteBase.Sector s) { return Double.isNaN(s.beam)?65:s.beam; }
    static String title(SiteBase.Sector s) { return s.site+(s.name.isEmpty()||s.name.equals(s.site)?"":" · "+s.name); }
    static String describe(SiteBase.Sector s) {
        StringBuilder b=new StringBuilder(s.tech);
        if(!s.band.isEmpty())b.append(" · ").append(s.band);
        if(!Double.isNaN(s.azimuth))b.append(String.format(Locale.ROOT," · азимут %.0f°",s.azimuth));
        if(!Double.isNaN(s.beam))b.append(String.format(Locale.ROOT," · луч %.0f°",s.beam));
        if(!Double.isNaN(s.height))b.append(String.format(Locale.ROOT," · высота %.0f м",s.height));
        if(s.channel!=NONE)b.append(s.tech.equals("2G")?"\nARFCN ":"\nКанал ").append(s.channel);
        if(s.pci!=NONE)b.append(s.tech.equals("2G")?" · BSIC "+Integer.toString(s.pci,8):(s.tech.equals("3G")?" · PSC ":" · PCI ")+s.pci);
        if(s.cell>=0)b.append("\nСота ").append(s.tech.equals("LTE")?(s.cell>>8)+"-"+(s.cell&255):s.tech.equals("3G")&&s.cell>65535?(s.cell>>16)+"-"+(s.cell&0xffff):""+s.cell);
        else if(s.enb>=0)b.append("\neNB ").append(s.enb);
        if(s.area!=NONE)b.append(s.tech.equals("2G")||s.tech.equals("3G")?" · LAC ":" · TAC ").append(s.area);
        if(s.off)b.append("\nВыключен");
        if(!s.address.isEmpty())b.append("\n").append(s.address);
        return b.toString();
    }

    void draw(GraphPainter p) {
        points(p);
        if(showSites)sectors(p);
        lines(p);
        if(showSites&&showNames)names(p);
        if(showFaults)faults(p);
        me(p);
        header(p);
        legend(p);
    }

    private void points(GraphPainter p) {
        DriveLog.Palette palette=new DriveLog.Palette(metric);
        float r=(zoom>=15?5:zoom>=12?4:3)*d,lx=Float.NaN,ly=0;int color=0;
        for(DriveLog.Point q:track) {
            if(q.slot!=slot)continue;
            int c=palette.color(q); // before the cut: the colours of names keep their order
            float x=px(q.lon),y=py(q.lat);
            if(x<-r||y<-r||x>w+r||y>h+r)continue;
            if(c==color&&Math.abs(x-lx)<r*.7f&&Math.abs(y-ly)<r*.7f)continue;
            p.rect(x-r-d,y-r-d,x+r+d,y+r+d,r+d,0x90000000);
            p.rect(x-r,y-r,x+r,y+r,r,c);
            lx=x;ly=y;color=c;
        }
        shown=palette;
    }
    private DriveLog.Palette shown=new DriveLog.Palette(0);

    float radius() { return (float)Math.max(10,Math.min(46,10+(zoom-11)*7))*d; }
    List<SiteBase.Sector> visible() {
        double mx=60*d/world(),my=mx;
        return sites.within(MapGeo.lat(Math.min(1,cy+h/2/world()+my)),MapGeo.lat(Math.max(0,cy-h/2/world()-my)),MapGeo.lon(cx-w/2/world()-mx),MapGeo.lon(cx+w/2/world()+mx));
    }
    private void sectors(GraphPainter p) {
        List<SiteBase.Sector> list=visible();
        if(list.isEmpty())return;
        boolean wedges=zoom>=11&&list.size()<=1500;
        Set<Long> dots=new HashSet<>();
        for(SiteBase.Sector s:list) {
            float x=px(s.lon),y=py(s.lat);
            if(wedges&&showSectors&&!Double.isNaN(s.azimuth))wedge(p,s,x,y,radius()*scale(s),tint(s.tech),0x50);
            // One mark for all the sites under it.
            if(!dots.add(((long)(x/(3*d))<<32)^(long)(y/(3*d))&0xffffffffL))continue;
            float r=(wedges?3:2.5f)*d;
            p.rect(x-r-d,y-r-d,x+r+d,y+r+d,r+d,0xff000000);
            p.rect(x-r,y-r,x+r,y+r,r,tint(s.tech));
        }
    }
    private void names(GraphPainter p) {
        List<SiteBase.Sector> list=visible();Set<String> named=new HashSet<>();
        if(zoom>=13.5&&list.size()<=400)for(SiteBase.Sector s:list) {
            if(!named.add(s.site+s.lat+s.lon))continue;
            label(p,s.site,px(s.lon),py(s.lat)+16*d,11,TEXT);
        }
    }
    /** Lower bands under the higher ones: all the sectors of one azimuth stay visible. */
    private static float scale(SiteBase.Sector s) {
        double f=s.channel==NONE?0:RadioState.dlMHz(s.tech.isEmpty()?"LTE":s.tech,s.channel);
        return !(f>0)?1:f<1000?1.2f:f<2000?1:f<2300?.85f:.7f;
    }
    private static int tint(String tech) { return "2G".equals(tech)?0xffff9d3c:"NR".equals(tech)?0xffc07cff:"3G".equals(tech)?0xff7ddc6a:0xff4aa8ff; }
    private void wedge(GraphPainter p,SiteBase.Sector s,float x,float y,float r,int color,int alpha) {
        double half=beam(s)/2;int n=8;
        float[] a=new float[2*(n+3)];a[0]=x;a[1]=y;
        for(int i=0;i<=n;i++) {
            double t=Math.toRadians(s.azimuth-half+2*half*i/n);
            a[2+2*i]=x+(float)(Math.sin(t)*r);a[3+2*i]=y-(float)(Math.cos(t)*r);
        }
        a[2*(n+2)]=x;a[2*(n+2)+1]=y;
        p.polygon(a,n+2,color&0xffffff|alpha<<24);
        p.polyline(a,n+3,Math.max(1,d),color);
    }

    private void lines(GraphPainter p) {
        if(Double.isNaN(lat))return;
        float x=px(lon),y=py(lat);
        for(SiteBase.Match m:others) {
            float a=px(m.sector.lon),b=py(m.sector.lat);
            if(!Double.isNaN(m.sector.azimuth))wedge(p,m.sector,a,b,radius()*scale(m.sector),SECOND,0x90);
            if(serving==null||m.sector.lat!=serving.sector.lat||m.sector.lon!=serving.sector.lon)p.line(x,y,a,b,1.5f*d,SECOND);
        }
        if(serving==null)return;
        SiteBase.Sector s=serving.sector;
        float a=px(s.lon),b=py(s.lat);
        if(!serving.siteOnly&&!Double.isNaN(s.azimuth))wedge(p,s,a,b,radius()*1.3f,LINE,0xb0);
        p.line(x,y,a,b,4.5f*d,0xa0000000);
        p.line(x,y,a,b,2.5f*d,LINE);
        p.rect(a-5*d,b-5*d,a+5*d,b+5*d,5*d,0xffffffff);
        p.rect(a-3.5f*d,b-3.5f*d,a+3.5f*d,b+3.5f*d,3.5f*d,LINE);
        // The distance stands on the part of the line that is on the screen.
        float t=.5f;
        if(a<0||b<0||a>w||b>h) { double far=Math.hypot(a-x,b-y);t=(float)Math.min(.5,Math.min(w,h)*.28/far); }
        double ta=now.v[DriveLog.DISTANCE];
        label(p,"GPS "+MapGeo.length(serving.metres)+(Double.isNaN(ta)?"":" · TA "+MapGeo.length(ta)),x+(a-x)*t,y+(b-y)*t,13,apart()?WARN:TEXT);
    }
    private static final int WARN=0xffffb02e;
    /** The signal comes by another way than the straight one, or the site is not that one. */
    private boolean apart() {
        double ta=now.v[DriveLog.DISTANCE];
        return !Double.isNaN(ta)&&MapGeo.apart(serving.metres,ta,now.tech.equals("2G")?DriveLog.GSM_TA:DriveLog.LTE_TA);
    }
    private void label(GraphPainter p,String s,float x,float y,float size,int color) {
        float n=p.measure(s,size*d,false)/2+4*d;
        p.rect(x-n,y-size*d*.8f,x+n,y+size*d*.55f,4*d,PLATE);
        p.text(s,x,y+size*d*.3f,size*d,false,color,GraphPainter.CENTER);
    }

    private void me(GraphPainter p) {
        if(Double.isNaN(lat))return;
        float x=px(lon),y=py(lat);
        if(acc>0) {
            float r=(float)(acc/(40075016.7*Math.cos(Math.toRadians(lat)))*world());
            if(r>9*d&&r<2*Math.max(w,h))p.rect(x-r,y-r,x+r,y+r,r,0x2838a0ff);
        }
        if(!Float.isNaN(heading)) {
            double t=Math.toRadians(heading);
            float[] a=new float[6];
            for(int i=0;i<3;i++) { double k=t+(i==0?0:i==1?2.5:-2.5),r=(i==0?18:9)*d;a[2*i]=x+(float)(Math.sin(k)*r);a[2*i+1]=y-(float)(Math.cos(k)*r); }
            p.polygon(a,3,0xffffffff);
        }
        p.rect(x-8*d,y-8*d,x+8*d,y+8*d,8*d,0xffffffff);
        p.rect(x-6*d,y-6*d,x+6*d,y+6*d,6*d,0xff2979ff);
    }

    /** What the SIM is on and where that stands. Only what is known. */
    List<String> lines() {
        List<String> l=new ArrayList<>();
        if(now==null)l.add("SIM "+(slot+1)+" · нет сети");
        else {
            StringBuilder b=new StringBuilder("SIM "+(slot+1)+" · "+now.tech);
            if(!now.band.isEmpty())b.append(" ").append(now.band);
            if(now.channel!=NONE)b.append(" · ").append(now.channel);
            if(now.pci!=NONE)b.append(now.tech.equals("2G")?" · ":" · PCI ").append(DriveLog.name(now,DriveLog.PCI));
            if(now.cell>=0)b.append(" · ").append(now.cellName());
            l.add(b.toString());
            b=new StringBuilder();
            int[] order={DriveLog.LEVEL,DriveLog.QUALITY,DriveLog.SINR,DriveLog.DL,DriveLog.UL};
            for(int i:order)if(!Double.isNaN(now.v[i])) {
                if(b.length()>0)b.append(" · ");
                if(i==DriveLog.QUALITY)b.append("RSRQ ");
                if(i==DriveLog.SINR)b.append(now.tech.equals("2G")?"C/I ":"SINR ");
                if(i==DriveLog.DL)b.append("↓");
                if(i==DriveLog.UL)b.append("↑");
                b.append(DriveLog.text(now,i).replace(" Мбит/с",i==DriveLog.UL||Double.isNaN(now.v[DriveLog.UL])?" Мбит/с":""));
            }
            if(b.length()>0)l.add(b.toString());
        }
        if(serving!=null) {
            SiteBase.Sector s=serving.sector;
            l.add("▶ "+(serving.siteOnly?s.site:title(s))+(serving.siteOnly||Double.isNaN(s.azimuth)?"":String.format(Locale.ROOT," · азимут %.0f°",s.azimuth))+" · GPS "+MapGeo.length(serving.metres)+(Double.isNaN(now.v[DriveLog.DISTANCE])?"":" · TA "+MapGeo.length(now.v[DriveLog.DISTANCE])));
            StringBuilder b=new StringBuilder(serving.by);
            if(!serving.siteOnly&&!Double.isNaN(s.azimuth)&&serving.metres>30) {
                double off=MapGeo.turn(s.azimuth,MapGeo.bearing(s.lat,s.lon,lat,lon));
                b.append(String.format(Locale.ROOT," · мы %+.0f° от оси",off)).append(Math.abs(off)<=beam(s)/2?"":" (вне луча)");
            }
            l.add(b.toString());
            if(apart())l.add("GPS и TA расходятся: отражение, репитер или не та станция");
        } else if(now!=null) {
            if(!Double.isNaN(now.v[DriveLog.DISTANCE]))l.add("До станции по TA ≈ "+MapGeo.length(now.v[DriveLog.DISTANCE]));
            if(sites.size()>0&&!Double.isNaN(lat))l.add("Этой соты нет в базе площадок");
        }
        if(Double.isNaN(lat))l.add("Ждём координаты GPS");
        if(notice!=null)l.add(notice);
        return l;
    }
    private void header(GraphPainter p) {
        List<String> l=lines();
        float y=8*d+l.size()*18*d;
        p.rect(6*d,4*d,w-6*d,y+4*d,8*d,PLATE);
        for(int i=0;i<l.size();i++) {
            String s=l.get(i);float size=(i==0?14:13)*d,wide=p.measure(s,size,i==0);
            if(wide>w-28*d)size*=(w-28*d)/wide;
            p.text(s,14*d,20*d+i*18*d,size,i==0,s.startsWith("▶")?LINE:i==0?TEXT:DIM,GraphPainter.LEFT);
        }
    }

    private void legend(GraphPainter p) {
        if(track.isEmpty())return;
        LinkedHashMap<String,Integer> l=shown.legend();
        if(l.isEmpty())return;
        int n=Math.min(l.size(),8);boolean more=l.size()>n;
        String title=DriveLog.SHORT[metric];
        float wide=p.measure(title,12*d,true);
        int i=0;
        for(String s:l.keySet())if(i++<n)wide=Math.max(wide,p.measure(s,11*d,false)+14*d);
        float top=h-bottom-(n+1+(more?1:0))*15*d-12*d;
        p.rect(6*d,top,6*d+wide+14*d,h-bottom-6*d,6*d,PLATE);
        p.text(title,13*d,top+14*d,12*d,true,TEXT,GraphPainter.LEFT);
        i=0;
        for(Map.Entry<String,Integer> e:l.entrySet()) {
            if(i++>=n)break;
            float y=top+14*d+i*15*d;
            p.rect(13*d,y-8*d,21*d,y,4*d,e.getValue());
            p.text(e.getKey(),27*d,y,11*d,false,TEXT,GraphPainter.LEFT);
        }
        if(more)p.text("и ещё "+(l.size()-n),13*d,top+14*d+(n+1)*15*d,11*d,false,DIM,GraphPainter.LEFT);
    }

    /** Sectors of the site or the point of the track under the finger; null for none. */
    private void faults(GraphPainter p) {
        float r=9*d;
        for(FaultLog.Fault f:faults) {
            if(f.slot!=slot||Double.isNaN(f.lat))continue;
            float x=px(f.lon),y=py(f.lat);
            if(x<-r||y<-r||x>w+r||y>h+r)continue;
            p.rect(x-r-1.5f*d,y-r-1.5f*d,x+r+1.5f*d,y+r+1.5f*d,r+1.5f*d,0xffffffff);
            p.rect(x-r,y-r,x+r,y+r,r,FaultLog.COLORS[f.kind]);
            p.text(FaultLog.SIGNS[f.kind],x,y+4.5f*d,13*d,true,0xffffffff,GraphPainter.CENTER);
        }
    }
    /** Failures under the finger, newest first: at one place there may be several. */
    List<FaultLog.Fault> faultsAt(float x,float y) {
        List<FaultLog.Fault> l=new ArrayList<>();
        if(showFaults)for(FaultLog.Fault f:faults)if(f.slot==slot&&Math.hypot(px(f.lon)-x,py(f.lat)-y)<18*d)l.add(0,f);
        return l;
    }
    String at(float x,float y) {
        if(showSites) {
            SiteBase.Sector near=null;double best=24*d;
            for(SiteBase.Sector s:visible()) { double r=Math.hypot(px(s.lon)-x,py(s.lat)-y);if(r<best) { best=r;near=s; } }
            if(near!=null) {
                StringBuilder b=new StringBuilder(near.site);
                if(!Double.isNaN(lat))b.append(" · ").append(MapGeo.length(MapGeo.metres(lat,lon,near.lat,near.lon)));
                b.append(String.format(Locale.ROOT,"\n%.6f, %.6f",near.lat,near.lon));
                for(SiteBase.Sector s:sites.within(near.lat,near.lat,near.lon,near.lon))if(s.site.equals(near.site))
                    b.append("\n\n").append(s.name.isEmpty()?"":s.name+" · ").append(describe(s));
                return b.toString();
            }
        }
        DriveLog.Point near=null;double best=20*d;
        for(DriveLog.Point q:track)if(q.slot==slot) { double r=Math.hypot(px(q.lon)-x,py(q.lat)-y);if(r<best) { best=r;near=q; } }
        return near==null?null:DriveLog.describe(near);
    }
}
