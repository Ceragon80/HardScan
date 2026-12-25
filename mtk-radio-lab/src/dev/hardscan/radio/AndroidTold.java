package dev.hardscan.radio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the modem told Android and Android keeps in its telephony registry: barring, estimated capacity, QoS of the bearers,
 * quality of the call. The meaning of the fields is that of the Android sources; which of them this modem fills is not known
 * beforehand, so an empty one gives no row. See docs/android-registry-301.md.
 */
final class AndroidTold {
    static final class Told {
        /** {name, value} for the pages. */
        final List<String[]> network = new ArrayList<>(), call = new ArrayList<>();

    }
    private static final String COMMAND = "dumpsys -t 5 telephony.registry | grep -aE '^ *(Phone Id=|mBarringInfo=|mLinkCapacityEstimateList=|mCallQuality=|mPreciseDataConnectionStates=)'";
    private static final long PERIOD = 10_000_000_000L, OLD = 45_000_000_000L;
    private static volatile Told[] last = {null, null};
    private static volatile long at;
    private static final java.util.concurrent.atomic.AtomicBoolean READING = new java.util.concurrent.atomic.AtomicBoolean();

    /** Off the recording thread; the text itself has the APN and addresses and is not kept or logged. */
    static void refresh() {
        if (at != 0 && System.nanoTime() - at < PERIOD || !READING.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try { last = parse(dump()); } catch (IOException | RuntimeException e) { last = new Told[]{null, null}; }
            finally { at = System.nanoTime(); READING.set(false); }
        }, "registry");
        t.setDaemon(true); t.start();
    }
    static String dump() throws IOException { return ModemFilter.su(COMMAND, 12, 262144); }
    /** Quality of the call for the journal, null when nothing new was told. */
    static String callNote() {
        long read = at;
        if (read == noted) return null;
        noted = read;
        StringBuilder b = new StringBuilder();
        for (int s = 0; s < 2; s++) if (last[s] != null) for (String[] r : last[s].call) b.append(b.length() == 0 ? "" : "; ").append("SIM").append(s + 1).append(' ').append(r[0]).append(": ").append(r[1]);
        return b.length() == 0 ? null : b.toString();
    }
    private static long noted;
    static Told of(int slot) { return System.nanoTime() - at > OLD ? null : last[slot]; }

    static Told[] parse(String text) {
        Told[] out = {null, null};
        int slot = -1;
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            int cut = l.indexOf('=');
            if (cut < 0) continue;
            String name = l.substring(0, cut), v = l.substring(cut + 1);
            if (name.equals("Phone Id")) { slot = v.trim().equals("0") ? 0 : v.trim().equals("1") ? 1 : -1; if (slot >= 0) out[slot] = new Told(); continue; }
            if (slot < 0) continue;
            Told t = out[slot];
            switch (name) {
                case "mBarringInfo": { String b = barring(v); if (b != null) t.network.add(new String[]{"Запрет доступа", b}); break; }
                case "mLinkCapacityEstimateList": capacity(v, t); break;
                case "mPreciseDataConnectionStates": bearers(v, t); break;
                case "mCallQuality": call(v, t); break;
                default:
            }
        }
        return out;
    }

    private static final String[] SERVICE = {"CS", "PS", "голос CS", "сигнализация", "данные", "CSFB", "VoLTE", "видеозвонок", "экстренный", "SMS"};
    private static final Pattern BARRED = Pattern.compile("(\\d+)=BarringServiceInfo \\{mBarringType=(\\w+), mIsConditionallyBarred=(\\w+), mConditionalBarringFactor=(-?\\d+), mConditionalBarringTimeSeconds=(-?\\d+)");
    /** Null when the modem told nothing of it. */
    static String barring(String v) {
        Matcher m = BARRED.matcher(v);
        List<String> l = new ArrayList<>();
        boolean known = false;
        while (m.find()) {
            int id = m.group(1).length() > 2 ? 99 : Integer.parseInt(m.group(1));
            String name = id < SERVICE.length ? SERVICE[id] : "служба " + m.group(1);
            switch (m.group(2)) {
                case "NONE": known = true; break;
                case "UNCONDITIONAL": known = true; l.add(name + ": закрыт"); break;
                case "CONDITIONAL": known = true; l.add(name + ": отказ в " + m.group(4) + " % попыток, пауза " + m.group(5) + " с" + (m.group(3).equals("true") ? ", сейчас действует" : "")); break;
                default:
            }
        }
        return !known ? null : l.isEmpty() ? "нет" : String.join("; ", l);
    }

    private static final Pattern CAPACITY = Pattern.compile("mType=(\\d), mDownlinkCapacityKbps=(-?\\d+), mUplinkCapacityKbps=(-?\\d+)");
    private static void capacity(String v, Told t) {
        Matcher m = CAPACITY.matcher(v);
        while (m.find()) {
            String down = mega(m.group(2)), up = mega(m.group(3));
            if (down == null && up == null) continue;
            String name = m.group(1).equals("0") ? "Оценка канала DL/UL" : m.group(1).equals("1") ? "Оценка канала DL/UL · вторая сеть" : "Оценка канала DL/UL · всего";
            t.network.add(new String[]{name, (down == null ? "–" : down) + " / " + (up == null ? "–" : up) + " Мбит/с"});
        }
    }
    /** Below 0.1 Mbit/s is no estimate of 4G: one phone repeated the same 14 / 15 kbit/s on EDGE and on 4G with three carriers. */
    private static String mega(String kbit) {
        long n = kbit.length() > 11 ? -1 : Long.parseLong(kbit);
        return n < 100 || n >= Integer.MAX_VALUE ? null : n >= 10000 ? "" + Math.round(n / 1000.) : String.format(Locale.ROOT, "%.1f", n / 1000.);
    }

    private static final String WIDTH = "\\{ maxBitrateKbps=(-?\\d+) guaranteedBitrateKbps=(-?\\d+)\\}";
    private static final Pattern QOS = Pattern.compile("(?:EpsQos \\{ qosClassId|NrQos \\{ fiveQi)=(\\d+) downlink=Bandwidth " + WIDTH + " uplink=Bandwidth " + WIDTH);
    private static final Pattern FAIL = Pattern.compile("fail cause: ([A-Z][A-Z0-9_]*)\\((0x[0-9a-fA-F]+)\\)");
    private static void bearers(String v, Told t) {
        // Each connection starts with its state; what stands before the first one is the key of the map.
        String[] all = v.split("\\bstate: ");
        for (int i = 1; i < all.length; i++) {
            String b = all[i];
            int links = b.indexOf("link properties:");
            String apn = links < 0 ? b : b.substring(0, links);
            boolean ims = Pattern.compile("\\bims\\b", Pattern.CASE_INSENSITIVE).matcher(apn).find() && !Pattern.compile("\\bdefault\\b").matcher(apn).find();
            String who = ims ? "IMS" : "данные";
            Matcher q = QOS.matcher(b);
            if (b.startsWith("CONNECTED") && q.find() && Integer.parseInt(q.group(1).length() > 3 ? "0" : q.group(1)) > 0) {
                StringBuilder s = new StringBuilder(q.group().startsWith("Nr") ? "5QI " : "QCI ").append(q.group(1));
                pair(s, "макс.", mega(q.group(2)), mega(q.group(4)));
                pair(s, "гарант.", mega(q.group(3)), mega(q.group(5)));
                t.network.add(new String[]{"QoS · " + who, s.toString()});
            }
            Matcher f = FAIL.matcher(b);
            if (f.find() && !f.group(1).equals("NONE") && !f.group(2).matches("0x0+"))
                t.network.add(new String[]{"Отказ в подключении · " + who, f.group(1) + " (" + Integer.decode(f.group(2)) + ")"});
        }
    }
    private static void pair(StringBuilder s, String name, String down, String up) {
        if (down != null || up != null) s.append(" · ").append(name).append(' ').append(down == null ? "–" : down).append('/').append(up == null ? "–" : up).append(" Мбит/с");
    }

    private static final String[] LEVEL = {"отлично", "хорошо", "средне", "плохо", "очень плохо"};
    private static void call(String v, Told t) {
        // The empty object of Android has zeros, and zero is "excellent": without a call nothing is shown.
        if (number(v, "callDuration") <= 0 || number(v, "numRtpPacketsReceived") + number(v, "numRtpPacketsTransmitted") <= 0) return;
        int down = number(v, "downlinkCallQualityLevel"), up = number(v, "uplinkCallQualityLevel");
        if (down >= 0 && down < 5 || up >= 0 && up < 5) t.call.add(new String[]{"Оценка DL / UL", (down >= 0 && down < 5 ? LEVEL[down] : "–") + " / " + (up >= 0 && up < 5 ? LEVEL[up] : "–")});
        t.call.add(new String[]{"RTP принято / потеряно", number(v, "numRtpPacketsReceived") + " / " + Math.max(0, number(v, "numRtpPacketsNotReceived"))});
        t.call.add(new String[]{"RTP передано / потеряно", number(v, "numRtpPacketsTransmitted") + " / " + Math.max(0, number(v, "numRtpPacketsTransmittedLost"))});
        two(v, t, "Джиттер средний / макс.", "averageRelativeJitter", "maxRelativeJitter");
        two(v, t, "Буфер речи мин. / макс.", "minPlayoutDelayMillis", "maxPlayoutDelayMillis");
        if (number(v, "averageRoundTripTime") > 0) t.call.add(new String[]{"Задержка туда-обратно", number(v, "averageRoundTripTime") + " мс"});
    }
    private static void two(String v, Told t, String name, String a, String b) {
        int x = number(v, a), y = number(v, b);
        if (y > 0) t.call.add(new String[]{name, Math.max(0, x) + " / " + y + " мс"});
    }
    private static int number(String v, String name) {
        Matcher m = Pattern.compile("\\b" + name + "=(-?\\d{1,9})\\b").matcher(v);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** For the file of the probe: the same fields as Android wrote them, without the APN, the addresses and the cell. */
    static List<String> raw(String text, int slot) {
        List<String> out = new ArrayList<>();
        int phone = -1;
        for (String line : text.split("\n")) {
            String l = line.trim();
            if (l.startsWith("Phone Id=")) phone = l.equals("Phone Id=" + slot) ? slot : -1;
            else if (phone < 0) continue;
            else if (l.startsWith("mBarringInfo=")) { List<String> f = all(BARRED, l); out.add("mBarringInfo: " + (f.isEmpty() ? "пусто" : String.join("; ", f))); }
            else if (l.startsWith("mLinkCapacityEstimateList=")) { List<String> f = all(CAPACITY, l); out.add("mLinkCapacityEstimateList: " + (f.isEmpty() ? "пусто" : String.join("; ", f))); }
            else if (l.startsWith("mCallQuality=")) out.add(l);
            else if (l.startsWith("mPreciseDataConnectionStates=")) {
                String[] parts = l.split("\\bstate: ");
                for (int i = 1; i < parts.length; i++) {
                    List<String> f = all(Pattern.compile("^[A-Z]+|network type: \\w+|default QoS: null|" + QOS.pattern() + "|" + FAIL.pattern()), parts[i]);
                    out.add("подключение " + i + ": " + String.join("; ", f));
                }
            }
        }
        return out;
    }
    private static List<String> all(Pattern p, String s) {
        List<String> l = new ArrayList<>();
        for (Matcher m = p.matcher(s); m.find(); ) l.add(m.group());
        return l.isEmpty() ? Collections.emptyList() : l;
    }
    private AndroidTold() {}
}
