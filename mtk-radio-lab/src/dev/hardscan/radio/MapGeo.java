package dev.hardscan.radio;

/** Web Mercator and short distances on a sphere. World coordinates run 0..1 from the north-west corner. */
final class MapGeo {
    private static final double R=6371008.8;
    private MapGeo() {}
    static double x(double lon) { return (lon+180)/360; }
    static double y(double lat) {
        double s=Math.sin(Math.toRadians(Math.max(-85.05,Math.min(85.05,lat))));
        return .5-Math.log((1+s)/(1-s))/(4*Math.PI);
    }
    static double lon(double x) { return x*360-180; }
    static double lat(double y) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI*(1-2*y)))); }

    static double metres(double lat1,double lon1,double lat2,double lon2) {
        double a=Math.toRadians(lat1),b=Math.toRadians(lat2);
        double u=Math.sin((b-a)/2),v=Math.sin(Math.toRadians(lon2-lon1)/2);
        return 2*R*Math.asin(Math.min(1,Math.sqrt(u*u+Math.cos(a)*Math.cos(b)*v*v)));
    }
    /** Direction from the first point to the second, 0..360 from the north clockwise. */
    static double bearing(double lat1,double lon1,double lat2,double lon2) {
        double a=Math.toRadians(lat1),b=Math.toRadians(lat2),l=Math.toRadians(lon2-lon1);
        double t=Math.toDegrees(Math.atan2(Math.sin(l)*Math.cos(b),Math.cos(a)*Math.sin(b)-Math.sin(a)*Math.cos(b)*Math.cos(l)));
        return (t+360)%360;
    }
    /** Signed turn from one direction to another, −180..180. */
    static double turn(double from,double to) { double t=((to-from)%360+540)%360-180;return t; }
    /** {lat, lon} at the distance in the direction. */
    static double[] away(double lat,double lon,double bearing,double metres) {
        double a=Math.toRadians(lat),t=Math.toRadians(bearing),r=metres/R;
        double b=Math.asin(Math.sin(a)*Math.cos(r)+Math.cos(a)*Math.sin(r)*Math.cos(t));
        double l=Math.toRadians(lon)+Math.atan2(Math.sin(t)*Math.sin(r)*Math.cos(a),Math.cos(r)-Math.sin(a)*Math.sin(b));
        return new double[]{Math.toDegrees(b),Math.toDegrees(l)};
    }
    /** GPS and TA tell different ways when they differ by more than a step of TA, the way made meanwhile and a third of the distance. */
    static boolean apart(double gps,double ta,double step) { return Math.abs(gps-ta)>Math.max(250+2*step,gps*.3); }
    static String length(double m) {
        return m<1000?String.format(java.util.Locale.ROOT,"%.0f м",m):String.format(java.util.Locale.ROOT,m<10000?"%.2f км":"%.1f км",m/1000);
    }
}
