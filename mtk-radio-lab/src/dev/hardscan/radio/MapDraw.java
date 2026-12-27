package dev.hardscan.radio;

import java.util.*;

/**
 * Everything over the tiles of the map: tracks, sites, the line to the serving sector, legend. Pixels of a w × h view.
 * The colour tells the value, the shape the network or the kind of a failure, the edge and the side of the way the SIM.
 */
final class MapDraw {
    static final int NONE=RadioState.NONE;
    static final int LINE=0xff13c5dd,SECOND=0xffffbc41;
    private static final int PLATE=0xd0121417,TEXT=0xfff0f0f0,DIM=0xffb0b0b0;
    /** Centre in world coordinates; zoom: 2^zoom × 256 dp around the globe. */
    double cx=MapGeo.x(90),cy=MapGeo.y(60),zoom=3;
    float w,h,d;
    int metric;
    /** Whose measurements are shown: 0, 1 or both. */
    static final int BOTH=2;
    int mode;
    boolean shows(int slot) { return mode==BOTH||mode==slot; }
    /** Colours of the SIMs in the lines, the plate on top and the comparison. */
    static final int[] SIMS={0xff13c5dd,0xffff5fa2};
    static final int ALIKE=0xffc9ced6;
    static final String[] MODES={"SIM 1","SIM 2","SIM 1+2"};
    boolean showSites=true;
    /** Parts of the sites that may be left out; the dots stay, and so does the serving sector with its line. */
    boolean showNames=true,showSectors=true;
    /** Free height at the bottom under the buttons. */
    float bottom;
    double lat=Double.NaN,lon=Double.NaN;float acc=-1,heading=Float.NaN;
    /** One SIM now. station is known without a place too; serving is what can be drawn from the place. */
    static final class Now {
        DriveLog.Point point;SiteBase.Match serving,station;final List<SiteBase.Match> others=new ArrayList<>();
        /** The last point with a TA. */
        private DriveLog.Point told;private long nowMs;
        /** Without a transmission there is no TA; the last one holds in the same cell until the phone has gone two steps of it. */
        void set(DriveLog.Point p,long now) {
            point=p;nowMs=now;
            if(p==null)return;
            if(!Double.isNaN(p.v[DriveLog.DISTANCE])) { told=p;return; }
            if(told==null)return;
            boolean here=told.tech.equals(p.tech)&&told.channel==p.channel&&told.pci==p.pci&&(told.cell<0||p.cell<0||told.cell==p.cell);
            boolean placed=!Double.isNaN(p.lat)&&!Double.isNaN(told.lat);
            if(!here||now<told.timeMs||now-told.timeMs>(placed?TA_KEPT:60000)||placed&&MapGeo.metres(p.lat,p.lon,told.lat,told.lon)>TA_MOVED)told=null;
        }
        /** Distance by TA, metres. */
        double far() { return point==null?Double.NaN:!Double.isNaN(point.v[DriveLog.DISTANCE])||told==null?point.v[DriveLog.DISTANCE]:told.v[DriveLog.DISTANCE]; }
        /** " · TA 1.90 км", with its age when it is not of now; a dash where TA exists but is not known. */
        String ta() {
            double m=far();
            if(Double.isNaN(m))return point==null||!point.tech.equals("LTE")&&!point.tech.equals("2G")?"":" · TA —";
            long s=Double.isNaN(point.v[DriveLog.DISTANCE])?(nowMs-told.timeMs)/1000:0;
            return " · TA "+MapGeo.length(m)+(s<3?"":s<60?" ↺"+s+"с":" ↺"+s/60+"мин");
        }
    }
    static final long TA_KEPT=600000;static final double TA_MOVED=150;
    final Now[] now={new Now(),new Now()};
    SiteBase sites=new SiteBase();
    List<DriveLog.Point> track=Collections.emptyList();
    String notice;
    /** Failures with a place, oldest first. */
    Collection<FaultLog.Fault> faults=Collections.emptyList();
    boolean showFaults=true;
    /** The legend may be folded to its title by a tap. */
    boolean showLegend=true;
    /** For the printed report: no plate on top, no place of the phone. */
    boolean print;
    /** Troubled stretches with their numbers, only in the report. */
    List<DriveStats.Zone> zones=Collections.emptyList();

    double world() { return 256*d*Math.pow(2,zoom); }
    /** The direction that is up, degrees from the north, and how far down the screen the centre is: ahead there is more to see. */
    double up,down=.5;
    private double sin,cos=1;
    void up(double degrees) { up=MapHeading.round(degrees);sin=up==0?0:Math.sin(Math.toRadians(up));cos=up==0?1:Math.cos(Math.toRadians(up)); }
    float anchor() { return (float)(h*down); }
    /** Before the turn: the tiles are laid so and turned together. */
    float sx(double x) { return (float)((x-cx)*world()+w/2); }
    float sy(double y) { return (float)((y-cy)*world()+anchor()); }
    float px(double lat,double lon) { double k=world(),x=(MapGeo.x(lon)-cx)*k;return (float)((up==0?x:x*cos+(MapGeo.y(lat)-cy)*k*sin)+w/2); }
    float py(double lat,double lon) { double k=world(),y=(MapGeo.y(lat)-cy)*k;return (float)((up==0?y:y*cos-(MapGeo.x(lon)-cx)*k*sin)+anchor()); }
    void move(float dx,float dy) { cx-=(dx*cos-dy*sin)/world();cy-=(dx*sin+dy*cos)/world();clamp(); }
    /** Half of the width, and the height over and under the centre, that the turned screen can reach. */
    double[] reach() {
        double a=anchor();
        if(up==0)return new double[]{w/2,a,h-a};
        double r=Math.hypot(w/2,Math.max(a,h-a));return new double[]{r,r,r};
    }
    /** The place under the fingers stays there. */
    void zoom(double by,float fx,float fy) {
        double a=fx-w/2,b=fy-anchor(),e=a*cos-b*sin,f=a*sin+b*cos,x=cx+e/world(),y=cy+f/world();
        zoom=Math.max(2,Math.min(20,zoom+by));
        cx=x-e/world();cy=y-f/world();clamp();
    }
    private void clamp() { cx=cx-Math.floor(cx);cy=Math.max(0,Math.min(1,cy)); }
    void centre(double lat,double lon) { cx=MapGeo.x(lon);cy=MapGeo.y(lat); }

    /** Finds the sectors of the serving cell and of the added carriers for the last point. */
    void locate(int slot,RadioState.Sim s) {
        Now q=this.now[slot];DriveLog.Point now=q.point;
        q.serving=q.station=null;q.others.clear();
        if(now==null||sites.size()==0)return;
        q.station=sites.find(now.tech,now.cell,now.area,now.channel,now.pci,lat,lon);
        if(Double.isNaN(lat))return;
        SiteBase.Match serving=q.serving=q.station;
        for(DriveLog.Leg c:now.legs)if(c.five()&&c.channel!=NONE&&c.pci!=NONE) {
            SiteBase.Match m=sites.find("NR",-1,NONE,c.channel,c.pci,serving==null?lat:serving.sector.lat,serving==null?lon:serving.sector.lon);
            if(m!=null) { m.metres=MapGeo.metres(lat,lon,m.sector.lat,m.sector.lon);q.others.add(m); }
        }
        if(s==null||!s.lte())return;
        for(RadioState.Carrier c:s.carriers) {
            if(c.primary||!c.active||c.channel==NONE||c.pci==NONE||c.channel==now.channel&&c.pci==now.pci)continue;
            // The added carrier has no number of its own; it stands with the PCell more often than not.
            double la=serving==null?lat:serving.sector.lat,lo=serving==null?lon:serving.sector.lon;
            SiteBase.Match m=sites.find("LTE",-1,NONE,c.channel,c.pci,la,lo);
            if(m!=null) { m.metres=MapGeo.metres(lat,lon,m.sector.lat,m.sector.lon);q.others.add(m); }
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
        if(s.channel!=NONE)b.append(s.tech.equals("2G")?"\nARFCN ":s.tech.equals("3G")?"\nUARFCN ":"\nКанал ").append(s.channel);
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
        sectorNets.clear();
        if(showSites)sectors(p);
        for(DriveStats.Zone z:zones)zone(p,z);
        if(!print)for(int i=1;i>=0;i--)if(shows(i))lines(p,i);
        if(showSites&&showNames)names(p);
        if(showSites)five(p);
        if(showFaults)faults(p);
        for(DriveStats.Zone z:zones)badge(p,z);
        if(!print) { me(p);header(p); }
        legend(p);
    }

    /** Shapes of the networks. */
    static final int CIRCLE=0,SQUARE=1,TRIANGLE=2,DIAMOND=3,OCTAGON=4,PENTAGON=5;
    /** Added to the shape of the anchor while a 5G cell works beside it: a violet ring. */
    private static final int WITH_FIVE=16;
    static int shape(String tech) { return tech.equals("2G")?TRIANGLE:tech.equals("3G")?SQUARE:tech.equals("NR")?DIAMOND:CIRCLE; }
    static final int[] FAULTS={OCTAGON,TRIANGLE,SQUARE,PENTAGON};
    /** All the shapes have about the same area. */
    static void mark(GraphPainter p,int shape,float x,float y,float r,int color) {
        if(shape==CIRCLE) { p.rect(x-r,y-r,x+r,y+r,r,color);return; }
        if(shape==SQUARE) { r*=.9f;p.rect(x-r,y-r,x+r,y+r,0,color);return; }
        int n=shape==TRIANGLE?3:shape==OCTAGON?8:shape==PENTAGON?5:4;
        double k=shape==TRIANGLE?1.4:shape==DIAMOND?1.25:1.08,turn=shape==OCTAGON?Math.PI/8:0;
        if(shape==TRIANGLE)y+=r*.25f;
        float[] a=new float[2*n];
        for(int i=0;i<n;i++) { double t=turn+2*Math.PI*i/n;a[2*i]=x+(float)(Math.sin(t)*r*k);a[2*i+1]=y-(float)(Math.cos(t)*r*k); }
        p.polygon(a,n,color);
    }
    private static final int[] EDGES={0xc0000000,0xffffffff};
    private void dot(GraphPainter p,int shape,int slot,float x,float y,float r,int color) { mark(p,shape,x,y,r+1.3f*d,EDGES[slot]);mark(p,shape,x,y,r,color); }

    /** Both tracks are there to be compared: then they go side by side, the first SIM on the left of the way. */
    private boolean apart2() {
        if(mode!=BOTH||metric==DriveLog.BEST)return false;
        if(counted!=track||countedSize!=track.size()) { counted=track;countedSize=track.size();both=false;boolean a=false,b=false;for(DriveLog.Point q:track) { if(q.slot==0)a=true;else b=true;if(a&&b) { both=true;break; } } }
        return both;
    }
    private List<DriveLog.Point> counted;private int countedSize;private boolean both;
    private float dotSize() { return (zoom>=15?5:zoom>=12?4:3)*d; }
    private final Set<Integer> shapes=new TreeSet<>();
    private void points(GraphPainter p) {
        shapes.clear();
        if(metric==DriveLog.BEST) { best(p);return; }
        DriveLog.Palette palette=new DriveLog.Palette(metric);
        boolean side=apart2();float r=dotSize();
        // By turns, as measured: the names get one colour for both SIMs.
        float[] lx={Float.NaN,Float.NaN},ly=new float[2],ux={0,0},uy={-1,-1},wx={Float.NaN,Float.NaN},wy=new float[2];int[] color=new int[2],form={-1,-1};
        for(DriveLog.Point q:track) {
            if(!shows(q.slot))continue;
            int c=palette.color(q),s=q.slot,five=ring(q),k=shape(q.tech)+five*WITH_FIVE; // before the cut: the colours of names keep their order
            shapes.add(k); // the whole track, as the steps of the colours: what is off the screen now is explained too
            float x=px(q.lat,q.lon),y=py(q.lat,q.lon);
            if(side) {
                if(Float.isNaN(wx[s])) { wx[s]=x;wy[s]=y; }
                float dx=x-wx[s],dy=y-wy[s],n=(float)Math.hypot(dx,dy);
                if(n>=5*d) { ux[s]=dx/n;uy[s]=dy/n;wx[s]=x;wy[s]=y; }
                float o=(s==0?1:-1)*(r+1.2f*d);x+=uy[s]*o;y-=ux[s]*o;
            }
            if(x<-r||y<-r||x>w+r||y>h+r)continue;
            // Apart enough for the shape to be seen; a change of the colour comes sooner.
            if(Math.hypot(x-lx[s],y-ly[s])<r*(c==color[s]&&k==form[s]?2.3f:1.3f))continue;
            if(five>0) { int f=k%WITH_FIVE;mark(p,f,x,y,r+3.4f*d,RINGS[five]);mark(p,f,x,y,r+1.3f*d,EDGES[s]);mark(p,f,x,y,r,c); }
            else dot(p,k,s,x,y,r,c);
            lx[s]=x;ly[s]=y;color[s]=c;form[s]=k;
        }
        shown=palette;
    }
    /** Which SIM is better at each place. */
    private void best(GraphPainter p) {
        if(paired!=track||pairedSize!=track.size()) { pairs=DriveStats.compare(track);paired=track;pairedSize=track.size(); }
        float r=dotSize()+d,lx=Float.NaN,ly=0;int last=-1;
        for(DriveStats.Pair q:pairs) {
            float x=px(q.lat,q.lon),y=py(q.lat,q.lon);
            if(x<-r||y<-r||x>w+r||y>h+r)continue;
            if(Math.hypot(x-lx,y-ly)<r*(q.win==last?2.3f:1.3f))continue;
            dot(p,q.win==0?CIRCLE:q.win==1?SQUARE:DIAMOND,0,x,y,q.win==2?r*.7f:r,q.win==2?ALIKE:SIMS[q.win]);
            lx=x;ly=y;last=q.win;
        }
    }
    private List<DriveLog.Point> paired;private int pairedSize;private List<DriveStats.Pair> pairs=Collections.emptyList();
    private DriveLog.Palette shown=new DriveLog.Palette(0);

    private void zone(GraphPainter p,DriveStats.Zone z) {
        if(!shows(z.slot))return;
        float[] a=new float[2*z.path.size()];int n=0;
        for(double[] q:z.path) { float x=px(q[0],q[1]),y=py(q[0],q[1]);if(n>0&&Math.hypot(x-a[2*n-2],y-a[2*n-1])<2*d)continue;a[2*n]=x;a[2*n+1]=y;n++; }
        if(n==1) { float r=7*d;p.rect(a[0]-r,a[1]-r,a[0]+r,a[1]+r,r,DriveStats.ZONE_COLORS[z.kind]); }
        else p.polyline(a,n,7*d,DriveStats.ZONE_COLORS[z.kind]);
    }
    private void badge(GraphPainter p,DriveStats.Zone z) {
        if(!shows(z.slot))return;
        double[] q=z.middle();String s=""+z.number;
        float x=px(q[0],q[1]),y=py(q[0],q[1]),n=Math.max(7*d,p.measure(s,11*d,true)/2+4*d);
        p.rect(x-n-d,y-8*d,x+n+d,y+8*d,8*d,SIMS[z.slot]);p.rect(x-n,y-7*d,x+n,y+7*d,7*d,0xff20242a);
        p.text(s,x,y+4*d,11*d,true,0xffffffff,GraphPainter.CENTER);
    }

    float radius() { return (float)Math.max(10,Math.min(46,10+(zoom-11)*7))*d; }
    List<SiteBase.Sector> visible() {
        double k=world(),m=60*d;double[] r=reach();
        return sites.within(MapGeo.lat(Math.min(1,cy+(r[2]+m)/k)),MapGeo.lat(Math.max(0,cy-(r[1]+m)/k)),MapGeo.lon(cx-(r[0]+m)/k),MapGeo.lon(cx+(r[0]+m)/k));
    }
    private boolean wedges(List<SiteBase.Sector> list) { return zoom>=11&&list.size()<=1500; }
    private void sectors(GraphPainter p) {
        List<SiteBase.Sector> list=visible();
        if(list.isEmpty())return;
        boolean wedges=wedges(list);
        // The large beams first, or they hide the small ones.
        if(wedges)list.sort((a,b)->Float.compare(scale(b),scale(a)));
        Set<Long> dots=new HashSet<>();
        for(SiteBase.Sector s:list) {
            sectorNets.add(s.tech.isEmpty()?"LTE":s.tech);
            float x=px(s.lat,s.lon),y=py(s.lat,s.lon);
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
            label(p,s.site,px(s.lat,s.lon),py(s.lat,s.lon)+16*d,11,TEXT);
        }
    }
    /** A site where the phone was on 5G: by the 5G sector of the table, or by the anchor when the table has no such sector. */
    static final class Five { double lat,lon;boolean guess;/** A 5G cell was connected there, not only the icon shown. */boolean cell;int how;final Map<String,String> cells=new LinkedHashMap<>(); }
    private final List<Five> fives=new ArrayList<>();private final Set<String> asked=new HashSet<>();
    private List<DriveLog.Point> fiveOf;private SiteBase fiveIn;private int fiveAt,fiveSites;
    private static final int FIVE=0xffc07cff,RINGS[]={0,0xff8d939c,0xff29b6f6,FIVE};
    private static final String[] RING={"",", только значок 5G"," + 5G без данных"," + 5G передаёт"};
    /** 1 only the icon, 2 a 5G cell that carries nothing, 3 one that carries data. */
    private static int ring(DriveLog.Point p) { int k=DriveLog.nsa(p);return k==DriveLog.REAL?3:k>=DriveLog.JOINED?2:k; }
    List<Five> fives() {
        if(fiveOf!=track||fiveIn!=sites||fiveSites!=sites.size()||fiveAt>track.size()) { fives.clear();asked.clear();fiveOf=track;fiveIn=sites;fiveSites=sites.size();fiveAt=0; }
        for(;fiveAt<track.size();fiveAt++) {
            DriveLog.Point p=track.get(fiveAt);DriveLog.Leg q=DriveLog.five(p);
            int how=DriveLog.nsa(p);
            if(how==0||fiveSites==0||!asked.add(p.cell+"|"+p.channel+"|"+p.pci+"|"+how+(q==null?"":"|"+q.channel+"|"+q.pci)))continue;
            SiteBase.Match anchor=sites.find(p.tech,p.cell,p.area,p.channel,p.pci,p.lat,p.lon);
            SiteBase.Match m=q==null?null:sites.find("NR",-1,NONE,q.channel,q.pci,anchor==null?p.lat:anchor.sector.lat,anchor==null?p.lon:anchor.sector.lon);
            boolean guess=m==null;
            if(guess)m=anchor;
            // By its PCI alone a far cell may be taken for the anchor.
            if(m==null||guess&&m.by.contains("ближайшая")&&m.metres>5000)continue;
            Five at=null;
            for(Five f:fives)if(f.guess==guess&&MapGeo.metres(f.lat,f.lon,m.sector.lat,m.sector.lon)<=30)at=f;
            if(at==null) { fives.add(at=new Five());at.lat=m.sector.lat;at.lon=m.sector.lon;at.guess=guess; }
            at.cell|=how>=DriveLog.JOINED;at.how=Math.max(at.how,how);
            at.cells.putIfAbsent(q!=null?q.band+" · "+q.channel+"/"+q.pci:how>=DriveLog.JOINED?"5G NSA, сота не названа":"только значок 5G",m.siteOnly?m.sector.site:title(m.sector));
        }
        return fives;
    }
    private void five(GraphPainter p) {
        if(zoom<11)return;
        Set<String> done=new HashSet<>();
        for(Five f:fives())sign(p,f.lat,f.lon,!f.guess?"5G":f.cell?"≈5G":"5G?",done);
        List<SiteBase.Sector> list=visible();
        if(list.size()<=1500)for(SiteBase.Sector s:list)if(s.tech.equals("NR"))sign(p,s.lat,s.lon,"5G",done);
    }
    /** ≈ stands where only the anchor tells the site, ? where nothing but the icon was seen. */
    private void sign(GraphPainter p,double lat,double lon,String t,Set<String> done) {
        float x=px(lat,lon),y=py(lat,lon);
        if(x<0||y<0||x>w||y>h||!done.add(Math.round(x/(6*d))+"/"+Math.round(y/(6*d))))return;
        float n=p.measure(t,11*d,true)/2+3.5f*d;x+=n+5*d;y-=10*d;
        p.rect(x-n-d,y-8*d,x+n+d,y+8*d,5*d,0xff101214);p.rect(x-n,y-7*d,x+n,y+7*d,4*d,FIVE);
        p.text(t,x,y+4*d,11*d,true,0xff101214,GraphPainter.CENTER);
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
            double t=Math.toRadians(s.azimuth-half+2*half*i/n-up);
            a[2+2*i]=x+(float)(Math.sin(t)*r);a[3+2*i]=y-(float)(Math.cos(t)*r);
        }
        a[2*(n+2)]=x;a[2*(n+2)+1]=y;
        p.polygon(a,n+2,color&0xffffff|alpha<<24);
        p.polyline(a,n+3,Math.max(1,d),color);
    }

    private void lines(GraphPainter p,int slot) {
        if(Double.isNaN(lat))return;
        Now q=now[slot];SiteBase.Match serving=q.serving;
        int line=mode==BOTH?SIMS[slot]:LINE;
        float x=px(lat,lon),y=py(lat,lon);
        if(mode!=BOTH)for(SiteBase.Match m:q.others) {
            float a=px(m.sector.lat,m.sector.lon),b=py(m.sector.lat,m.sector.lon);
            if(!Double.isNaN(m.sector.azimuth))wedge(p,m.sector,a,b,radius()*scale(m.sector),SECOND,0x90);
            if(serving==null||m.sector.lat!=serving.sector.lat||m.sector.lon!=serving.sector.lon)p.line(x,y,a,b,1.5f*d,SECOND);
        }
        if(serving==null)return;
        SiteBase.Sector s=serving.sector;
        float a=px(s.lat,s.lon),b=py(s.lat,s.lon);
        if(!serving.siteOnly&&!Double.isNaN(s.azimuth))wedge(p,s,a,b,radius()*1.3f,line,0xb0);
        p.line(x,y,a,b,4.5f*d,0xa0000000);
        p.line(x,y,a,b,2.5f*d,line);
        p.rect(a-5*d,b-5*d,a+5*d,b+5*d,5*d,0xffffffff);
        p.rect(a-3.5f*d,b-3.5f*d,a+3.5f*d,b+3.5f*d,3.5f*d,line);
        // The distance stands on the part of the line that is on the screen.
        float t=mode==BOTH&&slot==1?.35f:.5f;
        if(a<0||b<0||a>w||b>h) { double far=Math.hypot(a-x,b-y);t=(float)Math.min(t,Math.min(w,h)*(slot==0?.28:.2)/far); }
        label(p,"GPS "+MapGeo.length(serving.metres)+q.ta(),x+(a-x)*t,y+(b-y)*t,13,apart(q)?WARN:TEXT);
    }
    private static final int WARN=0xffffb02e;
    /** The signal comes by another way than the straight one, or the site is not that one. */
    private static boolean apart(Now q) {
        double ta=q.far();
        return !Double.isNaN(ta)&&MapGeo.apart(q.serving.metres,ta,q.point.tech.equals("2G")?DriveLog.GSM_TA:DriveLog.LTE_TA);
    }
    private void label(GraphPainter p,String s,float x,float y,float size,int color) {
        float n=p.measure(s,size*d,false)/2+4*d;
        p.rect(x-n,y-size*d*.8f,x+n,y+size*d*.55f,4*d,PLATE);
        p.text(s,x,y+size*d*.3f,size*d,false,color,GraphPainter.CENTER);
    }

    /** The needle of the button: red to the north. */
    static void compass(GraphPainter p,float x,float y,float d,double up,boolean on) {
        double t=Math.toRadians(-up),a=Math.sin(t),b=Math.cos(t);float r=12*d,n=4.5f*d;
        float sx=(float)(b*n),sy=(float)(a*n),tx=(float)(a*r),ty=(float)(-b*r);
        p.polygon(new float[]{x+tx,y+ty,x+sx,y+sy,x-sx,y-sy},3,0xffff4d4d);
        p.polygon(new float[]{x-tx,y-ty,x+sx,y+sy,x-sx,y-sy},3,on?LINE:0xffd8dce2);
    }
    private void me(GraphPainter p) {
        if(Double.isNaN(lat))return;
        float x=px(lat,lon),y=py(lat,lon);
        if(acc>0) {
            float r=(float)(acc/(40075016.7*Math.cos(Math.toRadians(lat)))*world());
            if(r>9*d&&r<2*Math.max(w,h))p.rect(x-r,y-r,x+r,y+r,r,0x2838a0ff);
        }
        if(!Float.isNaN(heading)) {
            double t=Math.toRadians(heading-up);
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
        for(int i=0;i<2;i++)if(shows(i))about(l,i);
        if(Double.isNaN(lat))l.add("Ждём координаты GPS");
        if(notice!=null)l.add(notice);
        return l;
    }
    private void about(List<String> l,int slot) {
        Now q=this.now[slot];DriveLog.Point now=q.point;SiteBase.Match serving=q.serving;boolean brief=mode==BOTH;
        if(now==null)l.add("SIM "+(slot+1)+" · нет сети");
        else {
            StringBuilder b=new StringBuilder("SIM "+(slot+1)+" · "+(now.operator.isEmpty()?"":now.operator+" · ")+now.tech);
            if(!now.band.isEmpty())b.append(" ").append(now.band);
            if(now.channel!=NONE)b.append(" · ").append(now.channel);
            if(now.pci!=NONE)b.append(now.tech.equals("2G")?" · ":now.tech.equals("3G")?" · PSC ":" · PCI ").append(DriveLog.name(now,DriveLog.PCI));
            if(now.cell>=0)b.append(" · ").append(now.cellName());
            l.add(b.toString());
            b=new StringBuilder();
            int[] order={DriveLog.LEVEL,DriveLog.QUALITY,DriveLog.SINR,DriveLog.DL,DriveLog.UL};
            for(int i:order)if(!Double.isNaN(now.v[i])) {
                if(b.length()>0)b.append(" · ");
                if(i==DriveLog.QUALITY)b.append(now.tech.equals("3G")?"Ec/N0 ":"RSRQ ");
                if(i==DriveLog.SINR)b.append(now.tech.equals("2G")?"C/I ":"SINR ");
                if(i==DriveLog.DL)b.append("↓");
                if(i==DriveLog.UL)b.append("↑");
                b.append(DriveLog.text(now,i).replace(" Мбит/с",i==DriveLog.UL||Double.isNaN(now.v[DriveLog.UL])?" Мбит/с":""));
            }
            if(b.length()>0)l.add(b.toString());
            String five=DriveLog.nsaText(now);
            if(five!=null)l.add((DriveLog.nsa(now)==DriveLog.FAKE?"":"+ ")+five);
            if(DriveLog.whyText(now)!=null&&(metric==DriveLog.WHY||DriveLog.speaks(now)&&now.why!=NrCheck.REST))l.add(DriveLog.whyText(now));
            if(DriveLog.powerText(now)!=null&&(metric==DriveLog.POWER||DriveLog.value(now,DriveLog.POWER)>=DriveLog.AT_LIMIT))l.add(DriveLog.powerText(now));
            if(DriveLog.five(now)!=null)l.add("+ 5G NSA · "+DriveLog.text(DriveLog.five(now)));
        }
        if(serving!=null) {
            SiteBase.Sector s=serving.sector;
            l.add("▶ "+(serving.siteOnly?s.site:title(s))+(serving.siteOnly||Double.isNaN(s.azimuth)?"":String.format(Locale.ROOT," · азимут %.0f°",s.azimuth))+" · GPS "+MapGeo.length(serving.metres)+q.ta());
            if(brief)return;
            StringBuilder b=new StringBuilder(serving.by);
            if(!serving.siteOnly&&!Double.isNaN(s.azimuth)&&serving.metres>30) {
                double off=MapGeo.turn(s.azimuth,MapGeo.bearing(s.lat,s.lon,lat,lon));
                b.append(String.format(Locale.ROOT," · мы %+.0f° от оси",off)).append(Math.abs(off)<=beam(s)/2?"":" (вне луча)");
            }
            l.add(b.toString());
            if(apart(q))l.add("GPS и TA расходятся: отражение, репитер или не та станция");
        } else if(now!=null&&!brief) {
            if(!Double.isNaN(q.far()))l.add("До станции"+q.ta().replace(" · TA"," по TA ≈"));
            if(sites.size()>0&&!Double.isNaN(lat))l.add("Этой соты нет в базе площадок");
        }
    }
    private void header(GraphPainter p) {
        List<String> l=lines();
        float y=8*d+l.size()*18*d;
        p.shade(6*d,4*d,w-6*d,y+4*d,12*d,0xe62a313b,0xe612151a,true);
        for(int i=0;i<l.size();i++) {
            String s=l.get(i);float size=(s.startsWith("SIM ")?14:13)*d,wide=p.measure(s,size,s.startsWith("SIM "));
            if(wide>w-28*d)size*=(w-28*d)/wide;
            boolean head=s.startsWith("SIM ");
            p.text(s,14*d,20*d+i*18*d,size,head,s.startsWith("▶")?LINE:s.startsWith("+ ")?FIVE:head?mode==BOTH?SIMS[s.startsWith("SIM 2")?1:0]:TEXT:DIM,GraphPainter.LEFT);
        }
    }

    /** One row: {text, shape or -1 for a plain colour, colour, edge or 0, sign or null}. */
    private List<Object[]> shapeRows() {
        List<Object[]> l=new ArrayList<>();
        String[] net={"4G","3G","2G","5G"};
        if(metric!=DriveLog.BEST)for(int k:shapes)l.add(k<WITH_FIVE?new Object[]{net[k],k,ALIKE,EDGES[0],null}:new Object[]{net[k%WITH_FIVE]+RING[k/WITH_FIVE],k%WITH_FIVE,ALIKE,RINGS[k/WITH_FIVE],null});
        // The colours of the sectors: a square of the colour of each network that is drawn.
        for(String t:new String[]{"LTE","3G","2G","NR"})if(sectorNets.contains(t))l.add(new Object[]{"Сектор "+(t.equals("LTE")?"4G":t.equals("NR")?"5G":t),SQUARE,tint(t),0xff000000,null});
        if(apart2()) { l.add(new Object[]{"SIM 1 · слева",CIRCLE,ALIKE,EDGES[0],null});l.add(new Object[]{"SIM 2 · справа",CIRCLE,0xff5c6570,EDGES[1],null}); }
        if(showFaults) {
            boolean[] have=new boolean[FAULTS.length];
            for(FaultLog.Fault f:faults)if(shows(f.slot)&&!Double.isNaN(f.lat))have[f.kind]=true;
            for(int i=0;i<have.length;i++)if(have[i])l.add(new Object[]{FaultLog.KINDS[i],FAULTS[i],FaultLog.COLORS[i],0xffffffff,FaultLog.SIGNS[i]});
        }
        return l;
    }
    private final Set<String> sectorNets=new HashSet<>();
    private final float[] plate=new float[4];
    boolean onLegend(float x,float y) { return x>=plate[0]&&y>=plate[1]&&x<=plate[2]&&y<=plate[3]; }
    private void legend(GraphPainter p) {
        Arrays.fill(plate,0);
        if(track.isEmpty()&&sectorNets.isEmpty())return;
        LinkedHashMap<String,Integer> l;
        if(track.isEmpty())l=new LinkedHashMap<>();
        else if(metric==DriveLog.BEST) { l=new LinkedHashMap<>();l.put("Лучше SIM 1",SIMS[0]);l.put("Лучше SIM 2",SIMS[1]);l.put("Одинаково",ALIKE); }
        else l=shown.legend();
        List<Object[]> forms=shapeRows();
        if(l.isEmpty()&&forms.isEmpty())return;
        int n=Math.min(l.size(),8);boolean more=l.size()>n;
        String nets=metric==DriveLog.BEST?"":shown.nets();
        String title=track.isEmpty()?"Обозначения"+(showLegend?" ▾":" ▸"):(metric==DriveLog.QUALITY&&nets.equals("3G")||metric==DriveLog.SINR&&nets.equals("3G")?"Ec/N0":DriveLog.SHORT[metric])+(nets.isEmpty()?"":" · "+nets)+(print?"":showLegend?" ▾":" ▸");
        float wide=p.measure(title,12*d,true),second=0;
        int i=0;
        if(showLegend) {
            for(String s:l.keySet())if(i++<n)wide=Math.max(wide,p.measure(s,11*d,false)+14*d);
            for(Object[] q:forms)second=Math.max(second,p.measure((String)q[0],11*d,false)+18*d);
        }
        int rows=showLegend?Math.max(n+1+(more?1:0),forms.size()):1;
        float top=h-bottom-rows*15*d-12*d,right=6*d+wide+14*d+(second>0?second+10*d:0);
        plate[0]=6*d;plate[1]=top;plate[2]=right;plate[3]=h-bottom-6*d;
        p.shade(plate[0],plate[1],plate[2],plate[3],10*d,0xe62a313b,0xe612151a,true);
        p.text(title,13*d,top+14*d,12*d,true,TEXT,GraphPainter.LEFT);
        if(!showLegend)return;
        i=0;
        for(Map.Entry<String,Integer> e:l.entrySet()) {
            if(i++>=n)break;
            float y=top+14*d+i*15*d;
            mark(p,metric==DriveLog.BEST?i==1?CIRCLE:i==2?SQUARE:DIAMOND:CIRCLE,17*d,y-4*d,4*d,e.getValue());
            p.text(e.getKey(),27*d,y,11*d,false,TEXT,GraphPainter.LEFT);
        }
        if(more)p.text("и ещё "+(l.size()-n),13*d,top+14*d+(n+1)*15*d,11*d,false,DIM,GraphPainter.LEFT);
        i=0;
        for(Object[] q:forms) {
            float x=6*d+wide+24*d,y=top+14*d+i++*15*d;
            mark(p,(Integer)q[1],x,y-4*d,5.5f*d,(Integer)q[3]);mark(p,(Integer)q[1],x,y-4*d,4.3f*d,(Integer)q[2]);
            p.text((String)q[0],x+10*d,y,11*d,false,TEXT,GraphPainter.LEFT);
        }
    }

    /** The same place gives failures of both SIMs: they stand on their sides. */
    private float side(FaultLog.Fault f) { return mode==BOTH?(f.slot==0?-9:9)*d:0; }
    private void faults(GraphPainter p) {
        float r=9*d;
        for(FaultLog.Fault f:faults) {
            if(!shows(f.slot)||Double.isNaN(f.lat))continue;
            float x=px(f.lat,f.lon)+side(f),y=py(f.lat,f.lon);
            if(x<-r||y<-r||x>w+r||y>h+r)continue;
            int k=FAULTS[f.kind];
            mark(p,k,x,y,r+1.8f*d,0xffffffff);mark(p,k,x,y,r,FaultLog.COLORS[f.kind]);
            p.text(FaultLog.SIGNS[f.kind],x,y+(k==TRIANGLE?5.5f:4.5f)*d,(k==TRIANGLE?11:13)*d,true,0xffffffff,GraphPainter.CENTER);
            if(mode==BOTH) {
                float a=x+8*d,b=y-9*d;
                p.rect(a-5.5f*d,b-5.5f*d,a+5.5f*d,b+5.5f*d,5.5f*d,SIMS[f.slot]);p.text(""+(f.slot+1),a,b+3.3f*d,9*d,true,0xff101214,GraphPainter.CENTER);
            }
        }
    }
    /** Failures under the finger, newest first: at one place there may be several. */
    List<FaultLog.Fault> faultsAt(float x,float y) {
        List<FaultLog.Fault> l=new ArrayList<>();
        if(showFaults)for(FaultLog.Fault f:faults)if(shows(f.slot)&&Math.hypot(px(f.lat,f.lon)+side(f)-x,py(f.lat,f.lon)-y)<18*d)l.add(0,f);
        return l;
    }
    /** Which sector an item of the last touch is of. */
    final Map<String[],SiteBase.Sector> touched=new IdentityHashMap<>();
    /** Everything under the finger as {line of a list, full text}: sectors of all the networks, then the points of the track. */
    List<String[]> at(float x,float y) {
        List<String[]> out=new ArrayList<>();touched.clear();
        Set<SiteBase.Sector> told=new HashSet<>();
        for(int i=0;i<2;i++)if(shows(i)) {
            Now q=now[i];
            List<SiteBase.Match> l=new ArrayList<>();
            if(q.serving!=null)l.add(q.serving);
            if(mode!=BOTH)l.addAll(q.others);
            for(SiteBase.Match m:l)if(!Double.isNaN(lat)&&q.point!=null&&onLine(x,y,px(lat,lon),py(lat,lon),px(m.sector.lat,m.sector.lon),py(m.sector.lat,m.sector.lon))) {
                boolean own=m==q.serving;
                String head=(own?"Наша сота":"Доп. несущая")+" · SIM "+(i+1);
                out.add(new String[]{head+" · "+(own?DriveLog.net(q.point):net(m.sector))+(m.sector.band.isEmpty()?"":" · "+m.sector.band)+"\n"+title(m.sector),
                    head+"\n"+title(m.sector)+"\n"+m.by+" · GPS "+MapGeo.length(m.metres)+(own?q.ta():"")+(own&&q.ta().endsWith("—")?"\nTA нет: телефон ничего не передаёт или только сменил соту. Появится при передаче данных.":"")+(m.siteOnly?"\nСектора нет в таблице, известна только площадка":"\n"+describe(m.sector))
                        +(own?"\n\nЗамер\n"+DriveLog.describe(q.point):"")});
                if(!m.siteOnly) { told.add(m.sector);touched.put(out.get(out.size()-1),m.sector); }
            }
        }
        for(SiteBase.Sector s:sectorsAt(x,y)) {
            if(told.contains(s))continue;
            StringBuilder t=new StringBuilder(net(s));
            if(!s.band.isEmpty())t.append(" · ").append(s.band);
            if(s.channel!=NONE)t.append(" · ").append(s.channel);
            if(s.pci!=NONE)t.append(s.tech.equals("2G")?" · BSIC "+ExpertGsm.bsic(s.pci):(s.tech.equals("3G")?" · PSC ":" · PCI ")+s.pci);
            if(!Double.isNaN(s.azimuth))t.append(String.format(Locale.ROOT," · %.0f°",s.azimuth));
            StringBuilder b=new StringBuilder(title(s));
            if(!Double.isNaN(lat))b.append(" · ").append(MapGeo.length(MapGeo.metres(lat,lon,s.lat,s.lon)));
            b.append(String.format(Locale.ROOT,"\n%.6f, %.6f\n\n",s.lat,s.lon)).append(describe(s));
            out.add(new String[]{t+"\n"+title(s),b.toString()});touched.put(out.get(out.size()-1),s);
        }
        if(showSites)for(Five f:fives())if(Math.hypot(px(f.lat,f.lon)-x,py(f.lat,f.lon)-y)<24*d) {
            StringBuilder t=new StringBuilder();
            for(Map.Entry<String,String> e:f.cells.entrySet())t.append("\n").append(e.getKey()).append(f.guess?"\n   якорь LTE: ":"\n   ").append(e.getValue());
            out.add(new String[]{"5G по замерам"+(f.guess?" · сектора 5G нет в таблице":"")+t.toString().split("\n   ")[0],
                "5G по замерам"+t+(f.how==DriveLog.REAL?"\n\n5G здесь передавала данные.":f.cell?"\n\n5G подключалась, но данных по ней не было видно.":"")+(f.guess?"\n\nСектора 5G в таблице нет. Площадка названа по соте-якорю LTE: обычно 5G стоит там же, но это не доказано."+(f.cell?"":"\nСота 5G к телефону не подключалась, был только значок: сеть обещает 5G. Для проверки нужна нагрузка, например замер скорости."):"")});
        }
        DriveLog.Point[] near=new DriveLog.Point[2];double[] best={22*d,22*d};
        for(DriveLog.Point q:track)if(shows(q.slot)) { double r=Math.hypot(px(q.lat,q.lon)-x,py(q.lat,q.lon)-y);if(r<best[q.slot]) { best[q.slot]=r;near[q.slot]=q; } }
        // On one spot lie many points: the last of them tells what is there now, and the last one with 5G is not lost under it.
        DriveLog.Point[] spot=near.clone(),five=new DriveLog.Point[2];
        for(DriveLog.Point q:track)if(spot[q.slot]!=null&&Math.hypot(px(q.lat,q.lon)-px(spot[q.slot].lat,spot[q.slot].lon),py(q.lat,q.lon)-py(spot[q.slot].lat,spot[q.slot].lon))<=3*d) {
            if(q.timeMs>near[q.slot].timeMs)near[q.slot]=q;
            if(DriveLog.nsa(q)>0&&(five[q.slot]==null||DriveLog.nsa(q)>=DriveLog.nsa(five[q.slot])&&q.timeMs>five[q.slot].timeMs||DriveLog.nsa(q)>DriveLog.nsa(five[q.slot])))five[q.slot]=q;
        }
        for(DriveLog.Point q:new DriveLog.Point[]{near[0],five[0]==near[0]?null:five[0],near[1],five[1]==near[1]?null:five[1]})if(q!=null)out.add(new String[]{"Замер · SIM "+(q.slot+1)+" · "+DriveLog.net(q)+new java.text.SimpleDateFormat(" · HH:mm",Locale.ROOT).format(new Date(q.timeMs)),DriveLog.describe(q)});
        return out;
    }
    /** Near the line between the phone and the site, its ends too. */
    private boolean onLine(float x,float y,float a,float b,float u,float v) {
        double l=Math.hypot(u-a,v-b),t=l<1?0:Math.max(0,Math.min(1,((x-a)*(u-a)+(y-b)*(v-b))/(l*l)));
        return Math.hypot(a+(u-a)*t-x,b+(v-b)*t-y)<16*d;
    }
    private static String net(SiteBase.Sector s) { return s.tech.equals("LTE")?"4G":s.tech.equals("NR")?"5G":s.tech.isEmpty()?"Сота":s.tech; }
    /** At the dot of a site all the sectors of the place, whatever the name of the site in each network; aside of it those whose beam is under the finger. */
    private List<SiteBase.Sector> sectorsAt(float x,float y) {
        List<SiteBase.Sector> out=new ArrayList<>();
        if(!showSites)return out;
        List<SiteBase.Sector> list=visible();
        boolean wedges=showSectors&&wedges(list);
        SiteBase.Sector near=null;double best=(wedges?14:24)*d;
        for(SiteBase.Sector s:list) { double r=Math.hypot(px(s.lat,s.lon)-x,py(s.lat,s.lon)-y);if(r<best) { best=r;near=s; } }
        for(SiteBase.Sector s:list) {
            if(near!=null) { if(MapGeo.metres(near.lat,near.lon,s.lat,s.lon)<=30)out.add(s);continue; }
            if(!wedges||Double.isNaN(s.azimuth))continue;
            double a=x-px(s.lat,s.lon),b=py(s.lat,s.lon)-y;
            // The serving sector is drawn larger; a finger is no needle either.
            if(Math.hypot(a,b)>radius()*1.3)continue;
            double turn=Math.abs(MapGeo.turn(s.azimuth,Math.toDegrees(Math.atan2(a,b))+up));
            if(turn<=beam(s)/2+5)out.add(s);
        }
        out.sort((a,b)->{ int c=net(b).compareTo(net(a));if(c!=0)return c;c=a.band.compareTo(b.band);return c!=0?c:Double.compare(a.azimuth,b.azimuth); });
        return out;
    }
}
