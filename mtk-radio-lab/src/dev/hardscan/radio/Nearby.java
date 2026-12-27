package dev.hardscan.radio;

/** Whose a cell of a table is: a small line under its row with the address and the sector from the imported base. */
final class Nearby {
    static final float HIGH=15;
    /** Of a running line: points a second, the gap before its beginning comes again, the stand in ms. */
    static final float SPEED=30,GAP=32;
    static final long STAND=1500;
    private static final int NAME=0xff62a9bd,FAINT=0xff858585;
    private final SiteBase base;private final double lat,lon;private final SiteBase.Sector home;
    /** The place of the phone, or without one that of its own station: the same channel and PCI are used again far away. */
    Nearby(SiteBase base,double lat,double lon,SiteBase.Match own) {
        this.base=base;home=own==null?null:own.sector;
        boolean here=!Double.isNaN(lat);
        this.lat=here||home==null?lat:home.lat;this.lon=here||home==null?lon:home.lon;measured=here;
    }
    private final boolean measured;

    /** Address, or the name of the station when the base has no address; sector and distance; null when the base does not have the cell near. */
    String[] of(String tech,int channel,int pci,long cell) {
        if(Double.isNaN(lat)||cell<0&&(channel<0||pci<0||channel==RadioState.NONE||pci==RadioState.NONE))return null;
        SiteBase.Match m=base.find(tech,cell,RadioState.NONE,channel,pci,lat,lon);
        if(m==null||m.siteOnly||m.metres>SiteBase.FAR)return null;
        SiteBase.Sector s=m.sector;String n=SiteBase.sectorNumber(s),where=SiteBase.shortAddress(s.address);
        // The town of our own station is known.
        int cut=where.indexOf(", ");
        if(cut>0&&home!=null&&SiteBase.shortAddress(home.address).startsWith(where.substring(0,cut+2)))where=where.substring(cut+2);
        boolean doubt=m.by.contains("ближайшая")&&base.twin(m,lat,lon);
        String far=measured||m.metres>30?MapGeo.length(m.metres):"";
        return new String[]{(doubt?"≈ ":"")+(where.isEmpty()?s.site:where),(n.isEmpty()?"":"сектор "+n)+(n.isEmpty()||far.isEmpty()?"":" · ")+far};
    }

    /** Draws the line with its top at y and returns its height; 0 when there is nothing to tell. */
    static float line(GraphPainter p,RadioState.Snap snap,String tech,int channel,int pci,long cell,float w,float d,float y) {
        String[] t=snap==null||snap.near==null?null:snap.near.of(tech,channel,pci,cell);
        if(t==null)return 0;
        float size=10.5f*d,left=.075f*w,right=w-9*d,base=y+10*d;
        if(!t[1].isEmpty()) { p.text(t[1],right,base,size,false,FAINT,GraphPainter.RIGHT);right-=p.measure(t[1],size,false)+8*d; }
        if(p.measure(t[0],size,false)<=right-left)p.text(t[0],left,base,size,false,NAME,GraphPainter.LEFT);
        else p.running(t[0],left,right,base,size,NAME);
        return HIGH*d;
    }

    /** How far a running line of this width has gone: it stands at its beginning, runs once around and stands again. */
    static float gone(long ms,float around,float d) {
        long run=(long)(around/(SPEED*d)*1000),t=ms%(STAND+run);
        return t<STAND?0:Math.min(around,(t-STAND)*SPEED*d/1000);
    }
}
