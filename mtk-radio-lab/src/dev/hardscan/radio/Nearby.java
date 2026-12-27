package dev.hardscan.radio;

/** Whose a cell of a table is: a small line under its row with the station, the sector and the address from the imported base. */
final class Nearby {
    static final float HIGH=15;
    private static final int NAME=0xff62a9bd,FAINT=0xff858585;
    private final SiteBase base;private final double lat,lon;private final SiteBase.Sector home;
    /** The place of the phone, or without one that of its own station: the same channel and PCI are used again far away. */
    Nearby(SiteBase base,double lat,double lon,SiteBase.Match own) {
        this.base=base;home=own==null?null:own.sector;
        boolean here=!Double.isNaN(lat);
        this.lat=here||home==null?lat:home.lat;this.lon=here||home==null?lon:home.lon;measured=here;
    }
    private final boolean measured;

    /** Station with the number of the sector, address, distance; null when the base does not have the cell near. */
    String[] of(String tech,int channel,int pci,long cell) {
        if(Double.isNaN(lat)||cell<0&&(channel<0||pci<0||channel==RadioState.NONE||pci==RadioState.NONE))return null;
        SiteBase.Match m=base.find(tech,cell,RadioState.NONE,channel,pci,lat,lon);
        if(m==null||m.siteOnly||m.metres>SiteBase.FAR)return null;
        SiteBase.Sector s=m.sector;String n=SiteBase.sectorNumber(s),where=SiteBase.shortAddress(s.address);
        // The town of our own station is known.
        int cut=where.indexOf(", ");
        if(cut>0&&home!=null&&SiteBase.shortAddress(home.address).startsWith(where.substring(0,cut+2)))where=where.substring(cut+2);
        if(home!=null&&MapGeo.metres(home.lat,home.lon,s.lat,s.lon)<=30)where="наша станция";
        boolean doubt=m.by.contains("ближайшая")&&base.twin(m,lat,lon);
        return new String[]{(doubt?"≈ ":"")+s.site+(n.isEmpty()?"":" · "+n),where,measured||m.metres>30?MapGeo.length(m.metres):""};
    }

    /** Draws the line with its top at y and returns its height; 0 when there is nothing to tell. */
    static float line(GraphPainter p,RadioState.Snap snap,String tech,int channel,int pci,long cell,float w,float d,float y) {
        String[] t=snap==null||snap.near==null?null:snap.near.of(tech,channel,pci,cell);
        if(t==null)return 0;
        float size=10.5f*d,left=.075f*w,right=w-9*d,base=y+10*d;
        if(!t[2].isEmpty()) { p.text(t[2],right,base,size,false,FAINT,GraphPainter.RIGHT);right-=p.measure(t[2],size,false)+8*d; }
        String name=t[0],where=t[1].isEmpty()?"":" · "+t[1];
        // The number of the station, the sector and the house stay when the line is short of room.
        if(p.measure(name+where,size,false)>right-left)name=brief(name);
        int tail=name.lastIndexOf(" · ");
        name=fit(p,name,size,where.isEmpty()?right-left:.55f*(right-left),tail<0?0:name.length()-tail);
        p.text(name,left,base,size,false,NAME,GraphPainter.LEFT);
        left+=p.measure(name,size,false);
        int house=where.lastIndexOf(", ");
        if(!where.isEmpty())p.text(fit(p,where,size,right-left,house<0||where.length()-house>12?0:where.length()-house),left,base,size,false,FAINT,GraphPainter.LEFT);
        return HIGH*d;
    }
    /** The long number of the station's name instead of the whole of it: "BTS_00_00123_X · 2" is "00123 · 2". */
    static String brief(String name) {
        int cut=name.lastIndexOf(" · ");
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?<!\\d)\\d{4,}(?!\\d)").matcher(cut<0?name:name.substring(0,cut));
        return m.find()?(name.startsWith("≈")?"≈ ":"")+m.group()+(cut<0?"":name.substring(cut)):name;
    }
    /** Cut before its last characters to keep, never made smaller: all the lines are of one size. */
    private static String fit(GraphPainter p,String s,float size,float wide,int keep) {
        if(p.measure(s,size,false)<=wide)return s;
        String tail=s.substring(s.length()-keep);int n=s.length()-keep;
        while(n>1&&p.measure(s.substring(0,n).trim()+"…"+tail,size,false)>wide)n--;
        return s.substring(0,n).trim()+"…"+tail;
    }
}
