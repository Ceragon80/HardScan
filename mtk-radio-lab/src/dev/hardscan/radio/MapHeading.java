package dev.hardscan.radio;

/**
 * Where the phone goes or looks, degrees from the true north. On the move it is the course by GPS. At a stop GPS has none:
 * the compass turns the last course on, so metal of the car around the magnet does not swing the map at every traffic light.
 */
final class MapHeading {
    /** Course is trusted from this speed, m/s. */
    static final double MOVING=1.5;
    /** After so long at one place the phone may have been taken in the hand: the compass alone, ms. */
    static final long STOPPED=300000;
    private double compass=Double.NaN,course=Double.NaN,compassThen=Double.NaN;
    private long courseAt;

    /** −180 … 180: the short way from one direction to another. */
    static double way(double from,double to) { double a=(to-from)%360;return a>180?a-360:a<=-180?a+360:a; }
    static double round(double a) { a%=360;return a<0?a+360:a; }

    /** r: rotation matrix of the phone against the east, the north and the sky. Works for a phone that lies and for one in a holder. */
    static double azimuth(float[] r,int quarter) {
        // The top of the screen, by quarters of a turn of the picture, and the back of the phone.
        double e=quarter==0?r[1]:quarter==1?r[0]:quarter==2?-r[1]:-r[0],n=quarter==0?r[4]:quarter==1?r[3]:quarter==2?-r[4]:-r[3];
        e-=r[2];n-=r[5];
        return Math.hypot(e,n)<.2?Double.NaN:round(Math.toDegrees(Math.atan2(e,n)));
    }
    void compass(double degrees) {
        if(Double.isNaN(degrees))return;
        // The needle trembles: a part of the way at a time.
        compass=Double.isNaN(compass)?degrees:round(compass+way(compass,degrees)*.25);
        if(Double.isNaN(compassThen))compassThen=compass;
    }
    void course(double degrees,double speed,long now) {
        if(Double.isNaN(degrees)||speed<MOVING)return;
        course=round(degrees);compassThen=compass;courseAt=now;
    }
    /** NaN when neither is known. */
    double get(long now) {
        if(Double.isNaN(course)||now-courseAt>STOPPED)return compass;
        if(now-courseAt<2500||Double.isNaN(compass)||Double.isNaN(compassThen))return course;
        return round(course+way(compassThen,compass));
    }
}
