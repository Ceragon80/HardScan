package dev.hardscan.radio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * GPS track of a live capture (NSG map): Android location fixes, each tied to the data SIM's serving LTE cell
 * at that moment (EARFCN/PCI, RSRP, RSRQ, SINR from ICD, TA from Android). Rows android.live.gps go into the log;
 * at the end the points are written as KML (coloured by RSRP) and CSV next to the log. Location is the user's own,
 * written only to local files.
 */
final class LiveTrack implements LocationListener {
    static final class Point {
        long wallMs; double lat, lon, alt; float acc, speed, bearing; String provider;
        int slot = -1, earfcn = -1, pci = -1, rsrp = Integer.MIN_VALUE, rsrq, sinr; String ta;
    }

    private final LocationManager manager;
    private final ConcurrentLinkedQueue<Location> fixes = new ConcurrentLinkedQueue<>();
    final List<Point> points = new ArrayList<>();
    private boolean started;
    private volatile long lastFixMs;
    String status = "GPS: нет разрешения";
    private Point last;

    LiveTrack(Context context) {
        manager = context.getSystemService(LocationManager.class);
        if (manager == null) { status = "GPS: недоступен"; return; }
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            boolean any = false;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (!manager.getAllProviders().contains(p)) continue;
                manager.requestLocationUpdates(p, 1000, 0, this, Looper.getMainLooper());
                any = true;
            }
            started = any;
            status = any ? "GPS: ждём координаты" : "GPS: нет источника";
        } catch (RuntimeException e) {
            status = "GPS: " + e.getClass().getSimpleName();
        }
    }

    @Override public void onLocationChanged(Location l) {
        // network fixes only while GPS is silent
        if (LocationManager.NETWORK_PROVIDER.equals(l.getProvider()) && SystemClock.elapsedRealtime() - lastFixMs < 5000) return;
        if (LocationManager.GPS_PROVIDER.equals(l.getProvider())) lastFixMs = SystemClock.elapsedRealtime();
        fixes.add(l);
    }
    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}

    /** Reader thread: ties new fixes to the current serving cell of the data SIM and logs them. */
    void drain(L1CellScan cells, int dataSlot, long nowMs, Writer log) throws IOException {
        Location l;
        while ((l = fixes.poll()) != null) {
            Point p = new Point();
            p.wallMs = l.getTime(); p.lat = l.getLatitude(); p.lon = l.getLongitude(); p.alt = l.hasAltitude() ? l.getAltitude() : Double.NaN;
            p.acc = l.hasAccuracy() ? l.getAccuracy() : -1; p.speed = l.hasSpeed() ? l.getSpeed() : -1; p.bearing = l.hasBearing() ? l.getBearing() : -1;
            p.provider = l.getProvider();
            if (dataSlot >= 0 && dataSlot < 2) {
                p.slot = dataSlot;
                IcdScan.Cc pc = cells.icd.pcell(dataSlot);
                if (pc != null) { p.earfcn = pc.earfcn; p.pci = pc.pci; p.rsrp = pc.rsrp; p.rsrq = pc.rsrq; p.sinr = pc.sinr; }
                p.ta = AndroidLteTa.line(dataSlot, nowMs);
            }
            // keep a point per second of movement; standing still, one every 10 s
            if (last != null && p.wallMs - last.wallMs < 10000 && distance(last, p) < 3 && last.earfcn == p.earfcn && last.pci == p.pci) continue;
            synchronized (points) { points.add(p); }
            last = p;
            StringBuilder r = new StringBuilder("{\"source\":\"android.live.gps\",\"timeMs\":").append(p.wallMs)
                .append(String.format(Locale.ROOT, ",\"lat\":%.6f,\"lon\":%.6f", p.lat, p.lon));
            if (!Double.isNaN(p.alt)) r.append(String.format(Locale.ROOT, ",\"alt\":%.0f", p.alt));
            if (p.acc >= 0) r.append(String.format(Locale.ROOT, ",\"accM\":%.0f", p.acc));
            if (p.speed >= 0) r.append(String.format(Locale.ROOT, ",\"speedKmh\":%.1f", p.speed * 3.6));
            r.append(",\"provider\":\"").append(p.provider).append('"');
            if (p.slot >= 0) r.append(",\"sim\":").append(p.slot + 1);
            if (p.earfcn >= 0) r.append(",\"earfcn\":").append(p.earfcn).append(",\"pci\":").append(p.pci).append(",\"rsrp\":").append(p.rsrp)
                .append(",\"rsrq\":").append(p.rsrq).append(",\"sinr\":").append(p.sinr);
            log.write(r.append(",\"elapsedMs\":").append(nowMs).append("}\n").toString());
            status = String.format(Locale.ROOT, "GPS: %.5f, %.5f%s%s · точек %d", p.lat, p.lon,
                p.acc >= 0 ? String.format(Locale.ROOT, " ±%.0f м", p.acc) : "", p.speed >= 0 ? String.format(Locale.ROOT, " · %.0f км/ч", p.speed * 3.6) : "", points.size());
        }
    }

    void stop() {
        if (started && manager != null) try { manager.removeUpdates(this); } catch (RuntimeException ignored) {}
        started = false;
    }

    static File kmlFor(File log) { return new File(log.getParentFile(), log.getName().replaceFirst("^live-", "track-").replaceFirst("\\.jsonl$", ".kml")); }
    static File csvFor(File log) { return new File(log.getParentFile(), log.getName().replaceFirst("^live-", "track-").replaceFirst("\\.jsonl$", ".csv")); }

    /** Writes KML and CSV next to the log; nothing when there are no points. */
    void save(File log, long sinceWallMs) throws IOException {
        List<Point> points = new ArrayList<>();
        synchronized (this.points) { for (Point p : this.points) if (p.wallMs >= sinceWallMs) points.add(p); }
        File k = kmlFor(log), c = csvFor(log);
        k.delete(); c.delete();
        if (points.isEmpty()) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(k), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>"
                + log.getName() + "</name>\n");
            String[][] st = {{"g", "ff00c000"}, {"lg", "ff00ff99"}, {"y", "ff00ffff"}, {"o", "ff0080ff"}, {"r", "ff0000ff"}, {"n", "ff999999"}};
            for (String[] s : st) w.write("<Style id=\"" + s[0] + "\"><IconStyle><color>" + s[1] + "</color><scale>0.6</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/shaded_dot.png</href></Icon></IconStyle></Style>\n");
            w.write("<Placemark><name>Трек</name><LineString><tessellate>1</tessellate><coordinates>");
            for (Point p : points) w.write(String.format(Locale.ROOT, "%.6f,%.6f ", p.lon, p.lat));
            w.write("</coordinates></LineString></Placemark>\n<Folder><name>RSRP</name>\n");
            for (Point p : points) {
                String style = p.rsrp == Integer.MIN_VALUE ? "n" : p.rsrp >= -80 ? "g" : p.rsrp >= -90 ? "lg" : p.rsrp >= -100 ? "y" : p.rsrp >= -110 ? "o" : "r";
                w.write("<Placemark><styleUrl>#" + style + "</styleUrl><description>" + describe(p) + "</description><Point><coordinates>"
                    + String.format(Locale.ROOT, "%.6f,%.6f", p.lon, p.lat) + "</coordinates></Point></Placemark>\n");
            }
            w.write("</Folder></Document></kml>\n");
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(c), StandardCharsets.UTF_8)) {
            w.write("time_ms,lat,lon,alt_m,acc_m,speed_kmh,provider,sim,earfcn,pci,rsrp,rsrq,sinr,ta\n");
            for (Point p : points) w.write(String.format(Locale.ROOT, "%d,%.6f,%.6f,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s\n", p.wallMs, p.lat, p.lon,
                Double.isNaN(p.alt) ? "" : String.format(Locale.ROOT, "%.0f", p.alt), p.acc >= 0 ? String.format(Locale.ROOT, "%.0f", p.acc) : "",
                p.speed >= 0 ? String.format(Locale.ROOT, "%.1f", p.speed * 3.6) : "", p.provider, p.slot >= 0 ? "" + (p.slot + 1) : "",
                p.earfcn >= 0 ? "" + p.earfcn : "", p.earfcn >= 0 ? "" + p.pci : "", p.earfcn >= 0 ? "" + p.rsrp : "",
                p.earfcn >= 0 ? "" + p.rsrq : "", p.earfcn >= 0 ? "" + p.sinr : "", p.ta == null ? "" : p.ta.replaceAll("^TA (\\d+).*", "$1")));
        }
    }

    private static String describe(Point p) {
        StringBuilder d = new StringBuilder(new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date(p.wallMs)));
        if (p.slot >= 0) d.append(" SIM").append(p.slot + 1);
        if (p.earfcn >= 0) d.append(" ").append(p.earfcn).append('/').append(p.pci).append(" RSRP ").append(p.rsrp).append(" RSRQ ").append(p.rsrq).append(" SINR ").append(p.sinr);
        if (p.ta != null) d.append(" ").append(p.ta);
        if (p.speed >= 0) d.append(String.format(Locale.ROOT, " %.0f км/ч", p.speed * 3.6));
        return d.toString().replace("&", "&amp;").replace("<", "&lt;");
    }

    private static double distance(Point a, Point b) {
        float[] r = new float[1];
        Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, r);
        return r[0];
    }
}
