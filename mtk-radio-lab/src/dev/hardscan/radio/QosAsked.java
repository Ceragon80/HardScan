package dev.hardscan.radio;

import android.content.Context;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * What the network names only when the phone attaches or opens a connection, asked from the modem at any time by the commands of
 * 3GPP TS 27.007: QCI and AMBR, APN, addresses, MTU, voice over LTE; from the files of the SIM (TS 31.102) GUTI and forbidden networks.
 * The answers have identities: they go to the screen only. See docs/modem-asked-304.md.
 */
final class QosAsked {
    static final class Bearer {
        int cid = -1, qci, ebi, mtu;
        long[] ambr;
        String apn, ip;
        final List<String> dns = new ArrayList<>(), pcscf = new ArrayList<>();
    }
    static final class Told {
        Bearer data, ims;
        /** Voice over LTE in the registered network, null when not told. */
        Boolean voice;
        /** Of the SIM file: the modem may write it later than the network gives a new one. */
        NasIds.Guti guti;
        String forbidden;
        /** Bands of 4G in the hardware: the same list as the capability of the phone in the RRC message. */
        String bands;
        /** For the journal: which fields of each connection were filled, 1 or 0, without the values. */
        String shape = "";
        /** Antenna and band of the last record of the SAR limiter, as the modem names them; the time is that of the whole program. */
        int antenna, antennaBand;
        long antennaMs;
        long at;
    }
    private static final long FIRST = 6_000_000_000L, AGAIN = 20_000_000_000L, PERIOD = 300_000_000_000L;
    /** The antenna changes often: two commands of their own. */
    private static final long ANTENNA = 60_000_000_000L;
    private static final String[] TX = {"AT+ERFTASAR?", "AT+ETHERMAL?"};
    private static volatile int failed;
    private static volatile long txAsked;
    /** The number of a connection changes when it is opened again: after a restart of the data it was 2 and not 0. */
    static final String[] ASK = new String[13];
    static {
        for (int i = 0; i < 8; i++) ASK[i] = "AT+CGEQOSRDP=" + i;
        ASK[8] = "AT+CGCONTRDP"; ASK[9] = "AT+CIREP?"; ASK[10] = "AT+EPBSEH=?";
        // READ BINARY of EF EPSLOCI (6FE3) and EF FPLMN (6F7B); nothing is written.
        ASK[11] = "AT+CRSM=176,28643,0,0,18"; ASK[12] = "AT+CRSM=176,28539,0,0,12";
    }
    /** For the journal: whether each SIM answered. */
    static final java.util.Queue<String> NOTES = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /** The question is asked at the start of the capture, a recording may begin later. */
    static final String[] LAST = new String[2];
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

    static void begin() { begun = System.nanoTime(); asked = 0; failed = 0; txAsked = 0; LAST[0] = LAST[1] = null; synchronized (last) { last[0] = last[1] = null; } }
    /** During a capture, off its thread: soon after the start and every five minutes. */
    static void refresh(Context c) {
        long now = System.nanoTime();
        if (c == null || now - begun < FIRST) return;
        boolean all = asked == 0 || now - asked >= (failed > 0 && failed < 4 ? AGAIN : PERIOD);
        if (!all && now - txAsked < ANTENNA || !READING.compareAndSet(false, true)) return;
        txAsked = now;
        if (!all) { antennas(c); return; }
        asked = now;
        Thread t = new Thread(() -> {
            boolean lost = false;
            try {
                for (int sim = 0; sim < 2; sim++) {
                    String o = operator(c, sim);
                    if (o == null) continue;
                    Told told = null;
                    String[] error = new String[1];
                    try { told = read(ModemLock.replies(send(c, sim, o, 40, 8192, ASK), error)); }
                    catch (IOException | RuntimeException e) { error[0] = e.getClass().getSimpleName(); }
                    lost |= told == null;
                    String note = "\"sim\":" + (sim + 1) + ",\"data\":" + (told != null && told.data != null) + ",\"ims\":" + (told != null && told.ims != null)
                        + (told == null ? "" : ",\"apn\":" + (told.data != null && told.data.apn != null) + ",\"voice\":" + told.voice + ",\"guti\":" + (told.guti != null) + ",\"fplmn\":" + (told.forbidden != null) + ",\"bands\":" + (told.bands != null) + ",\"contexts\":\"" + told.shape + "\"")
                        + (error[0] == null ? "" : ",\"error\":" + org.json.JSONObject.quote(error[0]));
                    NOTES.add(note); LAST[sim] = note;
                    if (told != null) synchronized (last) { last[sim] = told; txAsked = 0; }
                }
            } finally { failed = lost ? failed + 1 : 0; READING.set(false); }
        }, "qos");
        t.setDaemon(true); t.start();
    }
    private static void antennas(Context c) {
        Thread t = new Thread(() -> {
            try {
                for (int sim = 0; sim < 2; sim++) {
                    String o = operator(c, sim);
                    if (o == null) continue;
                    try {
                        List<ModemLock.Reply> l = ModemLock.replies(send(c, sim, o, 20, 4096, TX), new String[1]);
                        long at = android.os.SystemClock.elapsedRealtime();
                        // For a comparison with the power in the stream: the last number of ERFTASAR and the third of ETHERMAL have no source.
                        for (ModemLock.Reply r : l) for (String x : r.lines) if (x.matches("\\+(ERFTASAR|ETHERMAL): [-A-Z0-9_\", ]{1,150}"))
                            NOTES.add("\"sim\":" + (sim + 1) + ",\"tx\":" + org.json.JSONObject.quote(x));
                        synchronized (last) { if (last[sim] != null) antenna(last[sim], sim, l, at); }
                    } catch (IOException | RuntimeException e) { /* The next time. */ }
                }
            } finally { READING.set(false); }
        }, "antennas");
        t.setDaemon(true); t.start();
    }
    private static final java.util.regex.Pattern ANTENNA_OF = java.util.regex.Pattern.compile("\"MML1_SIM([12])\",\"TA_SAR_LTE\",\"MMRF_UNI_BAND(\\d{1,3})\",\"MMRFD_ANT_INDEX_(\\d{1,2})\"");
    static void antenna(Told t, int sim, List<ModemLock.Reply> replies, long at) {
        for (ModemLock.Reply r : replies) for (String l : r.lines) {
            java.util.regex.Matcher m = ANTENNA_OF.matcher(l);
            // The record is of the SIM that transmitted last, whichever was asked.
            if (m.find() && m.group(1).equals("" + (sim + 1))) { t.antennaBand = Integer.parseInt(m.group(2)); t.antenna = Integer.parseInt(m.group(3)); t.antennaMs = at; return; }
        }
    }
    static Told of(int slot) {
        synchronized (last) { return last[slot] == null || System.nanoTime() - last[slot].at > 2 * PERIOD ? null : last[slot]; }
    }

    /** Null when nothing was told. */
    static Told read(List<ModemLock.Reply> replies) {
        Told t = new Told();
        List<Bearer> contexts = new ArrayList<>();
        for (ModemLock.Reply r : replies) {
            if (r.ok) rest(t, r, contexts);
            String l = r.ok ? r.line("+CGEQOSRDP:") : null;
            if (l == null) continue;
            String[] f = l.split(",", -1);
            if (f.length < 8) continue;
            Bearer b = new Bearer();
            try {
                b.cid = Integer.parseInt(f[0].trim());
                b.qci = Integer.parseInt(f[1].trim());
                if (!f[6].trim().isEmpty() && !f[7].trim().isEmpty()) b.ambr = new long[]{Long.parseLong(f[6].trim()), Long.parseLong(f[7].trim())};
            } catch (NumberFormatException e) { continue; }
            if (b.ambr != null && (b.ambr[0] <= 0 || b.ambr[1] <= 0)) b.ambr = null;
            if (b.qci < 1 || b.qci > 254) continue;
            if (b.qci == 5) { if (t.ims == null) t.ims = b; } else if (t.data == null) t.data = b;
        }
        for (Bearer b : new Bearer[]{t.data, t.ims}) if (b != null) for (Bearer c : contexts) if (c.cid == b.cid) {
            b.ebi = c.ebi; b.mtu = c.mtu; b.apn = c.apn; b.ip = c.ip; b.dns.addAll(c.dns); b.pcscf.addAll(c.pcscf);
        }
        t.at = System.nanoTime();
        return t.data == null && t.ims == null && t.voice == null && t.guti == null && t.forbidden == null && t.bands == null ? null : t;
    }
    private static void rest(Told t, ModemLock.Reply r, List<Bearer> contexts) {
        for (String l : r.lines) try {
            if (l.startsWith("+CGCONTRDP:")) {
                StringBuilder s = new StringBuilder(t.shape.isEmpty() ? "" : " ");
                for (String f : l.substring(11).split(",", -1)) s.append(f.replace("\"", "").trim().isEmpty() ? '0' : '1');
                t.shape += s;
                context(l.substring(11).trim(), contexts);
            } else if (l.startsWith("+EPBSEH:")) {
                List<String> f = ModemLock.state(java.util.Collections.singletonList(r)).hardware;
                java.util.Set<Integer> all = f == null ? null : ModemLock.bandsOf(ModemLock.LTE, f.get(ModemLock.LTE));
                if (all != null && !all.isEmpty()) t.bands = all.toString().replaceAll("[\\[\\] ]", "");
            }
            else if (l.startsWith("+CIREP:")) {
                String[] f = l.substring(7).trim().split("\\s*,\\s*");
                if (f.length >= 2 && f[1].matches("[01]")) t.voice = f[1].equals("1");
            } else if (l.startsWith("+CRSM:")) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(144|145)\\s*,\\s*\\d+\\s*,\\s*\"?([0-9A-Fa-f]+)\"?").matcher(l.substring(6).trim());
                if (!m.matches() || m.group(2).length() % 2 != 0) continue;
                byte[] b = new byte[m.group(2).length() / 2];
                for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(m.group(2).substring(2 * i, 2 * i + 2), 16);
                if (r.command.contains("=176,28643,") && b.length == 18) {
                    // GUTI with its length, the last TAI, the status: 0 is "updated", with another one the GUTI is not in use.
                    NasIds.Guti g = b[17] == 0 ? NasIds.guti(b, 1, b[0] & 255, 12) : null;
                    if (g != null && g.tmsi != 0xffffffffL) { g.wallMs = System.currentTimeMillis(); t.guti = g; }
                } else if (r.command.contains("=176,28539,") && b.length >= 12) t.forbidden = networks(b);
            }
        } catch (NumberFormatException e) { /* Another shape: not told. */ }
    }
    /** Codes of three bytes, FF FF FF is an empty place. Null when something else is there. */
    private static String networks(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (int o = 0; o + 3 <= b.length; o += 3) {
            int x = b[o] & 255, y = b[o + 1] & 255, z = b[o + 2] & 255;
            if (x == 255 && y == 255 && z == 255) continue;
            String p = Integer.toHexString(x & 15) + Integer.toHexString(x >> 4) + Integer.toHexString(y & 15) + " " + Integer.toHexString(z & 15) + Integer.toHexString(z >> 4) + (y >> 4 == 15 ? "" : Integer.toHexString(y >> 4));
            if (!p.matches("\\d{3} \\d{2,3}")) return null;
            s.append(s.length() == 0 ? "" : ", ").append(p);
        }
        return s.toString();
    }
    /** cid, bearer, APN, address and mask, gateway, two DNS, two P-CSCF, IM CN flag, LIPA, MTU; IPv4 and IPv6 may take a line each. */
    private static void context(String l, List<Bearer> all) {
        String[] f = l.split(",", -1);
        for (int i = 0; i < f.length; i++) f[i] = f[i].trim().replace("\"", "");
        if (f.length < 3) return;
        int cid = Integer.parseInt(f[0]);
        Bearer b = null;
        for (Bearer x : all) if (x.cid == cid) b = x;
        if (b == null) { all.add(b = new Bearer()); b.cid = cid; b.ebi = f[1].isEmpty() ? 0 : Integer.parseInt(f[1]); }
        if (!f[2].isEmpty()) b.apn = f[2].replaceFirst("(?i)\\.mnc\\d{3}\\.mcc\\d{3}\\.gprs$", "");
        String ip = f.length > 3 ? address(f[3], true) : null;
        if (ip != null && (b.ip == null || !b.ip.contains(ip))) b.ip = b.ip == null ? ip : b.ip + " · " + ip;
        for (int i = 5; i < 9 && i < f.length; i++) {
            String a = address(f[i], false);
            List<String> to = i < 7 ? b.dns : b.pcscf;
            if (a != null && !to.contains(a)) to.add(a);
        }
        if (f.length > 11 && f[11].matches("\\d{3,5}")) b.mtu = Integer.parseInt(f[11]);
    }
    /** Numbers with dots: 4 for IPv4, 16 for IPv6, twice as many with the mask. Null for zeros. */
    static String address(String s, boolean mask) {
        String[] p = s.split("\\.");
        int n = p.length == 4 || mask && p.length == 8 ? 4 : p.length == 16 || mask && p.length == 32 ? 16 : 0;
        if (n == 0) {
            String plain = s.replaceFirst("/\\d+$", "");
            return plain.matches("[0-9a-fA-F:]{3,39}") && plain.contains(":") && !plain.matches("[0:]+") && !plain.toLowerCase(java.util.Locale.ROOT).startsWith("fe80") ? plain : null;
        }
        byte[] b = new byte[n];
        boolean any = false;
        for (int i = 0; i < n; i++) {
            if (!p[i].matches("\\d{1,3}") || Integer.parseInt(p[i]) > 255) return null;
            b[i] = (byte) Integer.parseInt(p[i]); any |= b[i] != 0;
        }
        if (!any || n == 16 && (b[0] & 255) == 0xfe && (b[1] & 0xc0) == 0x80) return null;
        try { return java.net.InetAddress.getByAddress(b).getHostAddress().replaceFirst("(^|:)0(:0)+(:|$)", "::"); }
        catch (java.net.UnknownHostException e) { return null; }
    }

    /** Identities for the screen: messages of this capture stay, what is only saved from an earlier one gives way. */
    static void ids(OtaScan.Ids own, Told t) {
        if (t == null || own.detached) return;
        boolean now = own.guti != null && own.gutiDate.isEmpty();
        if (t.guti != null) {
            boolean same = own.guti != null && own.guti.code == t.guti.code && own.guti.tmsi == t.guti.tmsi;
            // Another number is saved with its date: which of the two is newer is not known, so the saved one stays.
            if (own.guti == null || same && (!now || own.guti.group < 0)) { own.guti = t.guti; if (!now) own.gutiDate = " · SIM"; }
        }
        if (t.data != null && t.data.apn != null) {
            boolean seen = false;
            for (NasIds.Pdn p : own.pdns.values()) seen |= p.qci != 5;
            if (!seen) own.data = put(own, t.data);
        }
        if (t.ims != null && !t.ims.pcscf.isEmpty()) {
            boolean seen = false;
            for (NasIds.Pdn p : own.pdns.values()) seen |= p.qci == 5;
            if (!seen) own.ims = put(own, t.ims);
        }
    }
    private static NasIds.Pdn put(OtaScan.Ids own, Bearer b) {
        NasIds.Pdn p = new NasIds.Pdn();
        p.ebi = b.ebi; p.qci = b.qci; p.apn = b.apn; p.ip = b.ip; p.pcscf.addAll(b.pcscf);
        p.ambr = b.ambr == null ? null : LteNas.ambrText(b.ambr); p.wallMs = System.currentTimeMillis();
        own.pdns.put(b.ebi > 0 ? b.ebi : 100 + b.cid, p);
        return p;
    }
    private static boolean old(String v) { return "n/a".equals(v) || v.contains("↺"); }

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
            if (row.length < 7) continue;
            if (b.apn != null && old(row[4])) row[4] = b.apn;
            if (b.ip != null && old(row[6])) row[6] = b.ip;
            // The number of a bearer changes with every connection: the asked one goes where the state is not from a message.
            if (b.ebi > 0 && (old(row[2]) || row[3].matches("\\d\\d\\.\\d\\d|.*↺.*"))) { row[2] = Integer.toString(b.ebi); row[3] = "Active"; }
        }
    }
    private QosAsked() {}
}
