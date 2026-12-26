package dev.hardscan.radio;

import java.util.Arrays;

/**
 * Tells a measurement from a leftover. While a receiver is off (an idle SIM, a carrier that is not active) the modem goes
 * on writing its last values with every record. Live levels of the antennas never stood for more than a second and a half
 * in the recordings, leftovers stand for minutes.
 */
final class Still {
    private static final long LONG=3000;private static final int MANY=5;
    private int[] last;private long since;private int times;
    /** False when the row has been the same for too long. */
    boolean live(int[] row,long now) {
        if(last==null||now<since||!Arrays.equals(row,last)) { last=row.clone();since=now;times=0; }
        return ++times<MANY||now-since<LONG;
    }
}
