package dev.hardscan.radio;

import android.content.Context;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.util.List;

/**
 * QCI and AMBR of the 4G connections by AT+CGEQOSRDP (3GPP TS 27.007): the network names them only when a connection is opened, the
 * modem tells them at any time. Four connections of two SIMs gave the numbers of the NAS messages: docs/modem-probe-297.md.
 */
final class QosAsked {
    static final class Bearer { int qci; long[] ambr; }
    static final class Told { Bearer data, ims; long at; }
    private static final long FIRST = 12_000_000_000L, PERIOD = 300_000_000_000L;
    private static final Told[] last = {null, null};
    private static final Object MODEM = new Object();
    private static volatile long begun, asked;
    private static final java.util.concurrent.atomic.AtomicBoolean READING = new java.util.concurrent.atomic.AtomicBoolean();

    /** Commands to the modem of one SIM. One at a time in the whole program: the helper turns the port to the SIM and back. */
    static String send(Context c, int sim, String operator, int seconds, int most, String... commands) throws IOException {
        StringBuilder b = new StringBuilder("exec '").append(c.getApplicationInfo().nativeLibraryDir).append("/libmtkcapture.so' at ").append(sim).append(' ').append(operator);
        for (String s : commands) b.append(" '").append(s).append('\'');
        synchronized (MODEM) { return ModemFilter.su(b.toString(), seconds, most); }
    }
    static TelephonyManager telephony(Context c, int sim) {
        SubscriptionInfo info = c.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoForSimSlotIndex(sim);
        return info == null ? null : c.getSystemService(TelephonyManager.class).createForSubscriptionId(info.getSubscriptionId());
    }
    /** MCC and MNC of the SIM itself: the helper checks by them that the right SIM answers. */
    static String operator(Context c, int sim) {
        try {
            TelephonyManager tm = telephony(c, sim);
            String o = tm == null ? null : tm.getSimOperator();
            return o != null && o.matches("\\d{5,6}") ? o : null;
        } catch (RuntimeException e) { return null; }
    }

    static void begin() { begun = System.nanoTime(); asked = 0; synchronized (last) { last[0] = last[1] = null; } }
    /** During a capture, off its thread: soon after the start and every five minutes. */
    static void refresh(Context c) {
        long now = System.nanoTime();
        // The request of hidden messages holds the same port for the whole capture.
        if (c == null || now - begun < FIRST || asked != 0 && now - asked < PERIOD || c.getSharedPreferences(ModemFilter.PREFS, 0).getBoolean(EmAsked.PREF, false)
            || !READING.compareAndSet(false, true)) return;
        asked = now;
        Thread t = new Thread(() -> {
            try {
                for (int sim = 0; sim < 2; sim++) {
                    String o = operator(c, sim);
                    if (o == null) continue;
                    Told told = null;
                    try { told = read(ModemLock.replies(send(c, sim, o, 40, 8192, "AT+CGEQOSRDP=0", "AT+CGEQOSRDP=1"), new String[1])); }
                    catch (IOException | RuntimeException e) { /* Then only what the messages say. */ }
                    synchronized (last) { last[sim] = told; }
                }
            } finally { READING.set(false); }
        }, "qos");
        t.setDaemon(true); t.start();
    }
    static Told of(int slot) {
        synchronized (last) { return last[slot] == null || System.nanoTime() - last[slot].at > 2 * PERIOD ? null : last[slot]; }
    }

    /** Null when no connection was named. */
    static Told read(List<ModemLock.Reply> replies) {
        Told t = new Told();
        for (ModemLock.Reply r : replies) {
            String l = r.ok ? r.line("+CGEQOSRDP:") : null;
            if (l == null) continue;
            String[] f = l.split(",", -1);
            if (f.length < 8) continue;
            Bearer b = new Bearer();
            try {
                b.qci = Integer.parseInt(f[1].trim());
                if (!f[6].trim().isEmpty() && !f[7].trim().isEmpty()) b.ambr = new long[]{Long.parseLong(f[6].trim()), Long.parseLong(f[7].trim())};
            } catch (NumberFormatException e) { continue; }
            if (b.ambr != null && (b.ambr[0] <= 0 || b.ambr[1] <= 0)) b.ambr = null;
            if (b.qci < 1 || b.qci > 254) continue;
            if (b.qci == 5) { if (t.ims == null) t.ims = b; } else if (t.data == null) t.data = b;
        }
        t.at = System.nanoTime();
        return t.data == null && t.ims == null ? null : t;
    }
    /** What a message of this capture named stays; an unknown or an old, dated value gives way. */
    static String better(String known, Bearer b) {
        return b == null || b.ambr == null || known != null && !known.isEmpty() && !known.equals("n/a") && !known.equals("-") && !known.contains("↺") ? known : LteNas.ambrText(b.ambr);
    }
    /** Into the table of the sessions: 0 kind, 1 QCI, 3 state, 5 AMBR. A connection that the capture has not seen takes a free row. */
    static void fill(String[][] rows, Told t) {
        if (t == null) return;
        for (Bearer b : new Bearer[]{t.data, t.ims}) {
            if (b == null) continue;
            String[] row = null;
            for (String[] r : rows) if (row == null && "Default".equals(r[0]) && "5".equals(r[1]) == (b.qci == 5) && !"n/a".equals(r[1])) row = r;
            for (String[] r : rows) if (row == null && "Default".equals(r[0]) && "n/a".equals(r[1])) row = r;
            for (String[] r : rows) if (row == null && "n/a".equals(r[0])) { row = r; r[0] = "Default"; r[3] = "Active"; }
            if (row == null) continue;
            String v = better(row[5], b);
            if (!v.equals(row[5]) || "n/a".equals(row[1])) { row[1] = Integer.toString(b.qci); row[5] = v; }
        }
    }
    private QosAsked() {}
}
