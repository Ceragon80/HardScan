package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Locks of the modem by its own AT commands: technology (+ERAT), bands (+EPBSEH), channel and cell (+EMMCHLCK), carrier
 * aggregation (+ECASW). Commands and answers only; they are sent by native/session.c ("at"). See docs/modem-lock-279.md.
 */
final class ModemLock {
    static final int GSM = 0, UMTS = 1, LTE = 2, NR = 3, NSA = 4;
    static final String[] NETWORK = {"2G", "3G", "4G", "5G", "5G NSA"};
    /** The technology in +EMMCHLCK. */
    private static final int[] ACT = {0, 2, 7, 11};
    /** Choices of the technology: label, first number of +ERAT (sum of 1 2G, 2 3G, 4 4G, 16 5G, minus one), preferred. */
    static final Object[][] RATS = {{"4G", 3, 0}, {"3G", 1, 0}, {"2G", 0, 0}, {"5G SA", 15, 0}, {"4G+5G", 19, 128}, {"Авто", 22, 128}};
    private static final int[][] GSM_BITS = {{850, 0x80}, {900, 0x02}, {1800, 0x08}, {1900, 0x10}};
    static final String[] READ = {"AT+ERAT?", "AT+EPBSEH=?", "AT+EPBSEH?", "AT+EMMCHLCK?", "AT+ECASW?"};

    /** One command of an answer of the helper. */
    static final class Reply {
        final String command; final List<String> lines = new ArrayList<>(); boolean ok;
        Reply(String c) { command = c; }
        String line(String tag) { for (String l : lines) if (l.startsWith(tag)) return l.substring(tag.length()).trim(); return null; }
    }

    static final class State {
        /** What the modem said, null where it did not. */
        int[] rat, lock;
        List<String> hardware, bands;
        Boolean aggregation;
        /** Channels held by Android (RadioTool), as in channels(); null when not asked. */
        String channels;
        /** Why there is no state at all. */
        String error;

        boolean cell() { return lock != null && lock[0] == 1; }
        int fields() { return bands == null || hardware == null ? 0 : Math.min(bands.size(), hardware.size()); }

        String text() {
            if (error != null) return error;
            StringBuilder b = new StringBuilder("Сеть: ").append(rat == null ? "модем не ответил" : ratText(rat[0]));
            for (int f = 0; f < fields() && f < NETWORK.length; f++) {
                Set<Integer> now = bandsOf(f, bands.get(f)), all = bandsOf(f, hardware.get(f));
                if (all.isEmpty()) continue;
                b.append('\n').append(NETWORK[f]).append(": ").append(now.containsAll(all) ? "все диапазоны" : now.isEmpty() ? "нет" : names(f, now));
            }
            if (fields() == 0) b.append("\nДиапазоны: модем не ответил");
            else if (bands.size() > NSA && fields() == NSA) b.append("\n5G NSA: ").append(names(NSA, bandsOf(NSA, bands.get(NSA)))).append(" (только чтение)");
            b.append("\nЧастота и сота: ").append(lock == null ? "модем не ответил" : cell() ? cellText(lock) : "не заблокированы");
            if (channels != null && !channels.isEmpty()) b.append("\nНесколько частот: ").append(channelsText(channels));
            if (aggregation != null) b.append("\nАгрегация 4G: ").append(aggregation ? "включена" : "выключена");
            return b.toString();
        }

        /** Short, for the menu; empty when nothing is held. */
        String brief(State before) {
            List<String> l = new ArrayList<>();
            if (rat != null && (before == null || before.rat == null || before.rat[0] != rat[0])) l.add(ratText(rat[0]));
            for (int f = 0; f < fields() && f < NETWORK.length; f++) {
                Set<Integer> now = bandsOf(f, bands.get(f));
                if (before != null && f < before.fields() && now.equals(bandsOf(f, before.bands.get(f)))) continue;
                l.add(NETWORK[f] + " " + names(f, now));
            }
            if (cell()) l.add(cellText(lock));
            if (channels != null && !channels.isEmpty()) l.add(channelsText(channels));
            if (aggregation != null && before != null && before.aggregation != null && !aggregation.equals(before.aggregation)) l.add(aggregation ? "CA вкл." : "без CA");
            return String.join(" · ", l);
        }
    }

    private ModemLock() {}

    /** The output of the helper as answers; an "error=" line goes to error[0]. */
    static List<Reply> replies(String output, String[] error) {
        List<Reply> out = new ArrayList<>();
        Reply now = null;
        for (String l : output.split("\n")) {
            l = l.trim();
            if (l.startsWith("> ")) out.add(now = new Reply(l.substring(2)));
            else if (l.startsWith("error=")) error[0] = why(l.substring(6));
            else if (now != null && l.startsWith("= ")) { now.ok = l.equals("= OK"); now = null; }
            else if (now != null && !l.isEmpty()) now.lines.add(l);
        }
        if (out.isEmpty() && error[0] == null) error[0] = output.contains("requires_root_mt6897") ? "Нужен root и модем MT6897" : "Нет ответа программы-помощника. Проверьте root";
        return out;
    }

    private static String why(String e) {
        if (e.startsWith("socket")) return "Служба команд модема не открылась (" + e + ")";
        if (e.startsWith("no_answer")) return "Модем не ответил. Канал команд мог занять NSG, Cellular-Pro или «запрос скрытых данных»";
        if (e.startsWith("other_sim")) return "Канал команд отвечает не за эту SIM: команда не отправлена";
        return "Ошибка: " + e;
    }

    static State state(List<Reply> replies) {
        State s = new State();
        for (Reply r : replies) {
            if (!r.ok) continue;
            String l;
            if (r.command.equals("AT+ERAT?") && (l = r.line("+ERAT:")) != null) {
                int[] n = numbers(l);
                if (n.length >= 4) s.rat = new int[]{n[2], n[3]}; else if (n.length > 0) s.rat = new int[]{n[0], 0};
            } else if (r.command.startsWith("AT+EPBSEH") && (l = r.line("+EPBSEH:")) != null) {
                List<String> f = new ArrayList<>();
                Matcher m = Pattern.compile("\"([0-9A-Fa-f]*)\"").matcher(l);
                while (m.find()) f.add(m.group(1));
                if (f.size() < 3) continue;
                if (r.command.endsWith("=?")) s.hardware = f; else if (r.command.endsWith("?")) s.bands = f;
            } else if (r.command.equals("AT+EMMCHLCK?") && (l = r.line("+EMMCHLCK:")) != null) {
                int[] n = numbers(l);
                if (n.length > 0 && (n[0] != 1 || n.length >= 4)) s.lock = n;
            } else if (r.command.equals("AT+ECASW?") && (l = r.line("+ECASW:")) != null) {
                int[] n = numbers(l);
                if (n.length > 0) s.aggregation = n[0] == 1;
            }
        }
        return s;
    }

    private static int[] numbers(String l) {
        List<Integer> n = new ArrayList<>();
        Matcher m = Pattern.compile("-?\\d{1,9}").matcher(l);
        while (m.find()) n.add(Integer.parseInt(m.group()));
        return n.stream().mapToInt(i -> i).toArray();
    }

    static String ratText(int rat) {
        for (Object[] r : RATS) if ((Integer) r[1] == rat) return rat == 22 ? "2G+3G+4G+5G" : "только " + r[0];
        StringBuilder b = new StringBuilder();
        int[] bit = {1, 2, 4, 16};
        for (int i = 0; i < 4; i++) if ((rat + 1 & bit[i]) != 0) b.append(b.length() == 0 ? "" : "+").append(NETWORK[i]);
        return b.length() == 0 ? "код " + rat : b.toString();
    }

    static String cellText(int[] lock) {
        int net = -1;
        for (int i = 0; i < ACT.length; i++) if (ACT[i] == lock[1]) net = i;
        String channel = net == GSM ? "ARFCN " : net == UMTS ? "UARFCN " : net == LTE ? "EARFCN " : "ARFCN ";
        // A lock of the whole channel comes back with a cell that cannot be.
        boolean cell = net != GSM && lock.length > 4 && lock[4] >= 0 && lock[4] <= (net == NR ? 1007 : net == LTE ? 503 : 511);
        return (net < 0 ? "сеть " + lock[1] + " " : NETWORK[net] + " ") + channel + lock[3] + (cell ? (net == UMTS ? " PSC " : " PCI ") + lock[4] : "")
            + ((net == LTE || net == NR) && lock.length > 5 && lock[5] == 0 ? " (только в ожидании)" : "");
    }

    // ---------- bands: 32-bit words, band n is bit n−1; 2G has bits of its own ----------
    static Set<Integer> bandsOf(int field, String hex) {
        Set<Integer> out = new TreeSet<>();
        if (field == GSM) {
            long v = hex.isEmpty() ? 0 : Long.parseLong(hex, 16);
            for (int[] g : GSM_BITS) if ((v & g[1]) != 0) out.add(g[0]);
            return out;
        }
        for (int w = 0; w * 8 < hex.length(); w++) {
            long v = Long.parseLong(hex.substring(w * 8, Math.min(hex.length(), w * 8 + 8)), 16);
            for (int b = 0; b < 32; b++) if ((v >> b & 1) != 0) out.add(w * 32 + b + 1);
        }
        return out;
    }

    /** As many words as the modem writes itself; bits of 2G unknown here are left out. */
    static String hex(int field, Set<Integer> bands, int length) {
        long[] words = new long[Math.max(1, (length + 7) / 8)];
        if (field == GSM) { for (int[] g : GSM_BITS) if (bands.contains(g[0])) words[0] |= g[1]; }
        else for (int b : bands) {
            if ((b - 1) / 32 >= words.length) words = java.util.Arrays.copyOf(words, (b - 1) / 32 + 1);
            words[(b - 1) / 32] |= 1L << (b - 1) % 32;
        }
        StringBuilder s = new StringBuilder();
        for (long w : words) s.append(String.format(java.util.Locale.US, "%08X", w));
        return s.toString();
    }

    static String name(int field, int band) {
        if (field == GSM) return String.valueOf(band);
        if (field >= NR) return "n" + band;
        return "B" + band;
    }

    private static final String MHZ = " 1:2100 2:1900 3:1800 4:1700 5:850 7:2600 8:900 12:700 13:700 17:700 18:850 19:850 20:800 25:1900 26:850 28:700 "
        + "32:1500 34:2000 38:2600 39:1900 40:2300 41:2500 42:3500 48:3500 66:1700 71:600 75:1500 77:3700 78:3500 79:4700 ";
    /** With its frequency, for the choice. */
    static String title(int field, int band) {
        int at = field == GSM ? -1 : MHZ.indexOf(" " + band + ":");
        return name(field, band) + (at < 0 ? field == GSM ? " МГц" : "" : " / " + MHZ.substring(MHZ.indexOf(':', at) + 1, MHZ.indexOf(' ', at + 1)));
    }

    private static String names(int field, Set<Integer> bands) {
        StringBuilder b = new StringBuilder();
        for (int n : bands) b.append(b.length() == 0 ? "" : ", ").append(name(field, n));
        return b.toString();
    }

    // ---------- commands ----------
    static String rat(int rat, int preferred) { return "AT+ERAT=" + rat + "," + preferred; }

    /** The other networks keep what the modem has now. */
    static String bands(List<String> now, int field, Set<Integer> bands) {
        if (bands.isEmpty()) throw new IllegalArgumentException("no bands");
        List<String> f = new ArrayList<>(now);
        f.set(field, hex(field, bands, now.get(field).length()));
        return bands(f);
    }
    /** The modem tells a fifth field, 5G beside 4G, but refuses a command with it (seen on the phone of the owner). */
    static String bands(List<String> fields) { return "AT+EPBSEH=\"" + String.join("\",\"", fields.subList(0, Math.min(4, fields.size()))) + "\""; }

    /**
     * The forms to try in turn. 4G and 5G: held in a connection too (3), else as the modem takes it. 2G is held by the channel
     * alone; 3G by the channel and the code, or by the channel. cell −1: the whole channel.
     */
    static String[] cell(int network, int channel, int cell) {
        String head = "AT+EMMCHLCK=1," + ACT[network] + ",0," + channel;
        if (network == GSM) return new String[]{head};
        if (network == UMTS) return new String[]{cell < 0 ? head : head + "," + cell};
        return new String[]{head + "," + cell + ",3", cell < 0 ? head : head + "," + cell};
    }
    static final String FREE_CELL = "AT+EMMCHLCK=0";
    static String aggregation(boolean on) { return "AT+ECASW=" + (on ? 1 : 0); }

    /** Channel and cell within what the network can have; null or what is wrong. */
    static String wrong(int network, int channel, int cell) {
        int top = network == GSM ? 1023 : network == UMTS ? 16383 : network == LTE ? 262143 : 3279165;
        if (channel < 0 || channel > top) return "Частота: от 0 до " + top;
        int code = network == NR ? 1007 : network == LTE ? 503 : 511;
        if (cell > code) return (network == UMTS ? "PSC" : "PCI") + ": от 0 до " + code;
        return null;
    }

    /**
     * Everything open: every network and every band the modem can have. Not what was before the first lock: that may have been
     * a lock too, of this program or of another. The state before serves only where the modem does not name its bands.
     */
    static List<String[]> free(State before, State now) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{FREE_CELL});
        out.add(new String[]{rat(22, 128)});
        List<String> bands = now.hardware != null ? now.hardware : before != null ? before.bands : null;
        if (bands != null) out.add(new String[]{bands(bands)});
        if (Boolean.FALSE.equals(now.aggregation)) out.add(new String[]{aggregation(true)});
        return out;
    }

    /** Whether the technologies let in now include the network; null when the modem does not tell. */
    static Boolean lets(State s, int network) { return s == null || s.rat == null ? null : (s.rat[0] + 1 & new int[]{1, 2, 4, 16, 16}[network]) != 0; }

    /** The command that leaves only this network; 5G is left with 4G, without which it does not work in NSA. */
    static String only(int network) { return network == GSM ? rat(0, 0) : network == UMTS ? rat(1, 0) : network == LTE ? rat(3, 0) : rat(19, 128); }

    static int band(int network, int channel) {
        if (network == GSM) return channel >= 512 && channel <= 885 ? 1800 : channel >= 0 && channel <= 124 || channel >= 955 && channel <= 1023 ? 900 : -1;
        return network == LTE ? lteBand(channel) : network == NR ? nrBand(channel) : UmtsView.band(channel) == RadioState.NONE ? -1 : UmtsView.band(channel);
    }

    /** The phone is on a network or a band that is closed: it has not obeyed yet. */
    static boolean outside(State s, int network, int channel) {
        if (Boolean.FALSE.equals(lets(s, network))) return true;
        int band = band(network, channel);
        return band > 0 && s.bands != null && network < s.bands.size() && !bandsOf(network, s.bands.get(network)).contains(band);
    }

    /** Whether the command of bands lets in any that were closed: the phone looks at those only after its radio has started anew. */
    static boolean widens(String command, State was) {
        if (!command.startsWith("AT+EPBSEH=") || was.bands == null) return false;
        List<String> f = java.util.Arrays.asList(command.substring(11, command.length() - 1).split("\",\"", -1));
        for (int i = 0; i < Math.min(f.size(), was.bands.size()); i++) if (!bandsOf(i, was.bands.get(i)).containsAll(bandsOf(i, f.get(i)))) return true;
        return false;
    }

    /** Whether the state read back is what the command asked; null when the modem does not tell. */
    static Boolean holds(String command, State s) {
        if (command.startsWith("AT+ERAT=")) return s.rat == null ? null : s.rat[0] == numbers(command.substring(8))[0];
        if (command.startsWith("AT+EPBSEH=")) {
            if (s.bands == null) return null;
            List<String> f = java.util.Arrays.asList(command.substring(11, command.length() - 1).split("\",\"", -1));
            for (int i = 0; i < Math.min(f.size(), s.bands.size()); i++) if (!bandsOf(i, f.get(i)).equals(bandsOf(i, s.bands.get(i)))) return false;
            return true;
        }
        if (command.startsWith("AT+ECASW=")) return s.aggregation == null ? null : s.aggregation == command.endsWith("1");
        if (s.lock == null) return null;
        if (command.equals(FREE_CELL)) return s.lock[0] == 0;
        int[] want = numbers(command.substring(12));
        if (s.lock[0] != 1 || s.lock[1] != want[1] || s.lock[3] != want[3]) return false;
        return want.length < 5 || want[4] < 0 || s.lock.length > 4 && s.lock[4] == want[4];
    }

    // ---------- the state before the first lock, kept in the settings ----------
    static String keep(State s) {
        return (s.rat == null ? "" : s.rat[0] + "," + s.rat[1]) + ";" + (s.bands == null ? "" : String.join(",", s.bands)) + ";" + (s.aggregation == null ? "" : s.aggregation ? "1" : "0");
    }
    static State kept(String text) {
        if (text == null) return null;
        String[] p = text.split(";", -1);
        if (p.length != 3) return null;
        State s = new State();
        if (!p[0].isEmpty()) s.rat = numbers(p[0]);
        if (!p[1].isEmpty()) { s.bands = new ArrayList<>(java.util.Arrays.asList(p[1].split(",", -1))); s.hardware = s.bands; }
        if (!p[2].isEmpty()) s.aggregation = p[2].equals("1");
        return s;
    }

    // ---------- several channels at once: Android's own request to the radio, see RadioTool ----------
    /** "network:bands:channels" with the network in the numbers of Android; null when a channel is of no known band. */
    static String channels(int network, List<Integer> channels) {
        Set<Integer> bands = new TreeSet<>();
        StringBuilder c = new StringBuilder(), b = new StringBuilder();
        for (int n : channels) {
            int band = network == NR ? nrBand(n) : lteBand(n);
            if (band < 0) return null;
            bands.add(band);
            c.append(c.length() == 0 ? "" : ",").append(n);
        }
        for (int n : bands) b.append(b.length() == 0 ? "" : ",").append(n);
        return (network == NR ? 6 : 3) + ":" + b + ":" + c;
    }
    static int lteBand(int channel) { double[] b = RadioState.lteBand(channel); return b == null ? -1 : (int) b[0]; }
    private static final int[][] NR_BANDS = {{1, 422000, 434000}, {3, 361000, 376000}, {5, 173800, 178800}, {7, 524000, 538000}, {8, 185000, 192000}, {20, 158200, 164200},
        {28, 151600, 160600}, {38, 514000, 524000}, {40, 460000, 480000}, {41, 499200, 537999}, {78, 620000, 653333}, {77, 620000, 680000}, {79, 693334, 733333}};
    static int nrBand(int channel) { for (int[] b : NR_BANDS) if (channel >= b[1] && channel <= b[2]) return b[0]; return -1; }

    /** "3:7:3250,1300" → "4G 3250, 1300". */
    static String channelsText(String text) {
        StringBuilder b = new StringBuilder();
        for (String part : text.split(";")) {
            String[] p = part.split(":", -1);
            if (p.length == 3) b.append(b.length() == 0 ? "" : "; ").append(p[0].equals("6") ? "5G " : p[0].equals("3") ? "4G " : "сеть " + p[0] + " ").append(p[2].replace(",", ", "));
        }
        return b.toString();
    }

    /** Whether the cell the phone is on is one the locks allow; null when they say nothing about its network. */
    static Boolean allowed(State s, int network, int channel, int code) {
        if (s.cell()) {
            // 5G beside 4G: the phone is registered on 4G, and that says nothing about a lock of 5G.
            if (s.lock[1] == ACT[NR] && network == LTE) return null;
            if (s.lock[1] != ACT[network] || s.lock[3] != channel) return false;
            String text = cellText(s.lock);
            return code < 0 || !text.contains(" PCI ") && !text.contains(" PSC ") || s.lock[4] == code;
        }
        if (s.channels == null || s.channels.isEmpty()) return null;
        for (String part : s.channels.split(";")) {
            String[] p = part.split(":", -1);
            if (p.length == 3 && p[0].equals(network == NR ? "6" : network == LTE ? "3" : "")) return ("," + p[2] + ",").contains("," + channel + ",");
        }
        return null;
    }

    // ---------- the cells one SIM hears now, for the choice ----------
    /** code: PCI or PSC, −1 when not told or for 2G. rank: 0 serving, 1 added carrier, 2 neighbour. */
    static final class Heard {
        final int network, channel, code, level; int rank;
        /** When it was heard last, for recall(). */
        long at;
        Heard(int network, int channel, int code, int level, int rank) { this.network = network; this.channel = channel; this.code = code; this.level = level; this.rank = rank; }
        String text() { return (rank == 0 ? "● " : "") + cellNow(network, channel, code, level) + (rank == 0 ? " · рабочая" : rank == 1 ? network == NR ? " · 5G в паре с 4G" : " · вторая несущая" : ""); }
        boolean same(Heard o) { return network == o.network && channel == o.channel && code == o.code; }
        boolean locked(State s) { return s != null && Boolean.TRUE.equals(allowed(s, network, channel, code)); }
    }

    /** What the modem answers to AT+ECELL: the cell it is on and its 4G neighbours, 15 fields each, the level in quarters of a dB. */
    static List<Heard> cells(String answer) {
        List<Heard> out = new ArrayList<>();
        if (answer == null) return out;
        String[] f = answer.trim().split(",", -1);
        if ((f.length - 1) % 15 != 0 || !f[0].trim().equals(String.valueOf((f.length - 1) / 15))) return out;
        for (int at = 1; at < f.length; at += 15) {
            if (!f[at].equals("7")) continue; // Only 4G was compared with the screen.
            try { add(out, LTE, Integer.parseInt(f[at + 14]), Integer.parseInt(f[at + 5]), Math.round(Integer.parseInt(f[at + 8]) / 4f), 2); }
            catch (NumberFormatException e) { /* Not measured. */ }
        }
        return out;
    }

    private static final long REMEMBER = 600000;
    /** In 3G and 2G the phone does not name the 4G and 5G cells it left: those of the last ten minutes stay for the choice, last. */
    static List<Heard> recall(List<Heard> all, List<Heard> seen, long nowMs) {
        boolean high = false;
        for (Heard h : all) if (h.network == LTE || h.network == NR) {
            high = true;
            seen.removeIf(h::same);
            Heard copy = new Heard(h.network, h.channel, h.code, h.level, 3);
            copy.at = nowMs;
            seen.add(copy);
        }
        seen.removeIf(h -> nowMs - h.at > REMEMBER);
        if (high || all.isEmpty()) return all;
        List<Heard> out = new ArrayList<>(all), old = new ArrayList<>(seen);
        old.sort((a, b) -> b.level - a.level);
        out.addAll(old);
        return out;
    }

    private static final int LOUDER = 6, FAINT = -115;
    /** Why the phone may not take this cell, null when nothing speaks against it. */
    static String doubt(List<Heard> all, State s, int network, int channel, int code) {
        if (network == GSM) {
            boolean any = false;
            for (Heard h : all) if (h.network == GSM) { if (h.channel == channel) return null; any = true; }
            return any && (s == null || !s.cell()) ? "Телефон сейчас не слышит частоту " + channel + " в 2G" : null;
        }
        if (code < 0 || network != LTE && network != NR) return null;
        Heard own = null, loud = null;
        for (Heard h : all) {
            if (h.network != network || h.channel != channel || h.code < 0 || h.level == RadioState.NONE) continue;
            if (h.code == code) own = h; else if (loud == null || h.level > loud.level) loud = h;
        }
        // Under a lock the phone hears only what it is let to.
        if (own == null) return s != null && s.cell() || all.isEmpty() || all.get(0).network != network ? null : "Телефон сейчас не слышит PCI " + code + " на частоте " + channel;
        if (loud != null && loud.level - own.level >= LOUDER) return "На этой же частоте PCI " + loud.code + " сильнее на " + (loud.level - own.level) + " дБ (" + loud.level + " против " + own.level + " дБм) и глушит PCI " + code;
        return own.level <= FAINT ? "Сота слышна слабо: " + own.level + " дБм" : null;
    }

    private static final String[] STAT = {"не ищет сеть", "зарегистрирован", "ищет сеть", "сеть отказала", "нет сигнала", "зарегистрирован в роуминге"};
    /** Why there is no network after a lock: what the modem hears of the cell, its registration, the last refusal. */
    static String lost(State s, List<Heard> cells, String registration, String refusal) {
        List<String> l = new ArrayList<>();
        if (s != null && s.cell() && s.lock.length > 3 && s.lock[1] == ACT[LTE]) {
            int code = s.lock.length > 4 && s.lock[4] >= 0 && s.lock[4] <= 503 ? s.lock[4] : -1;
            Heard own = null;
            for (Heard h : cells) if (h.channel == s.lock[3] && (code < 0 || h.code == code)) { own = h; break; }
            l.add(own == null ? "модем не называет заданную соту среди слышимых" : "модем слышит заданную: PCI " + own.code + (own.level < 0 && own.level > -200 ? ", " + own.level + " дБм" : ""));
        }
        String[] r = registration == null ? new String[0] : registration.trim().split(",");
        if (r.length > 1 && r[1].trim().matches("[0-5]")) l.add("4G: " + STAT[Integer.parseInt(r[1].trim())]);
        if (refusal != null && refusal.trim().matches("[1-9]\\d*(,.*)?")) l.add("код последнего отказа " + refusal.trim().split(",")[0]);
        return String.join(" · ", l);
    }

    /** What the modem measures on this SIM and what Android tells of it, each cell once: the modem first, it is fresher. */
    static List<Heard> heard(RadioState.Snap snap, int slot, List<Heard> android, long nowMs) {
        List<Heard> out = new ArrayList<>();
        if (snap != null && !snap.androidOnly && nowMs - snap.nowMs <= 10000) {
            RadioState.Sim m = snap.sims[slot];
            int net = m.lte() ? LTE : m.umts() ? UMTS : m.gsm() ? GSM : -1;
            if (net == LTE) {
                add(out, LTE, m.earfcn, m.pci, m.rsrp, 0);
                for (RadioState.Carrier c : m.carriers) if (c.active && !c.primary) add(out, LTE, c.channel, c.pci, c.rsrp, 1);
            } else if (net == UMTS && m.umts != null && m.umts.cell != null) {
                EmUmtsScan.Cell c = m.umts.cell;
                add(out, UMTS, c.uarfcn, c.psc, round(c.rscp), 0);
                for (EmUmtsScan.Near n : c.cells) add(out, UMTS, n.uarfcn, n.psc, round(n.rscp), 2);
            } else if (net == GSM && m.gsm != null && m.gsm.bcch >= 0) {
                add(out, GSM, m.gsm.bcch, -1, round(m.gsm.rxlev), 0);
                for (EmGsmScan.Cell c : m.gsm.cells) add(out, GSM, c.arfcn, -1, round(c.dbm), 2);
            }
            if (net == LTE || net == GSM) for (RadioState.Neighbour n : m.neighbours) {
                Matcher id = Pattern.compile("(\\d{1,7})/(\\d{1,4})").matcher(n.label == null ? "" : n.label);
                if (id.matches()) add(out, net, Integer.parseInt(id.group(1)), net == GSM ? -1 : Integer.parseInt(id.group(2)), n.level, 2);
            }
            RadioState.NrCell five = snap.nr[slot];
            if (five != null) {
                add(out, NR, five.arfcn, five.pci, five.ss[0], five.sa ? 0 : 1);
                for (NrScan.Measured n : five.neighbours) add(out, NR, n.arfcn, n.pci, round(n.rsrp), 2);
            }
        }
        for (Heard h : android) add(out, h.network, h.channel, h.code, h.level, h.rank);
        // One cell serves: when the modem and Android disagree for a moment, the modem's is kept.
        boolean first = true;
        for (Heard h : out) if (h.rank == 0) { if (!first) h.rank = 2; first = false; }
        out.sort((a, b) -> a.rank != b.rank ? a.rank - b.rank : a.network != b.network ? order(a.network) - order(b.network) : b.level - a.level);
        return out;
    }
    private static int order(int network) { return network == LTE ? 0 : network == NR ? 1 : network == UMTS ? 2 : 3; }
    private static int round(double v) { return Double.isNaN(v) ? RadioState.NONE : (int) Math.round(v); }
    /** A cell without its channel cannot be locked and is left out. */
    private static void add(List<Heard> out, int network, int channel, int code, int level, int rank) {
        if (channel <= 0 && network != GSM || wrong(network, channel, -1) != null) return;
        if (code < 0 || wrong(network, channel, code) != null) code = -1;
        Heard h = new Heard(network, channel, network == GSM ? -1 : code, level < 0 && level > -200 ? level : RadioState.NONE, rank);
        for (Heard o : out) if (o.same(h)) return;
        out.add(h);
    }

    static String cellNow(int network, int channel, int code, int level) {
        int band = band(network, channel);
        // −44 dBm is the top of the scale of Android: it gives that before the first measurement.
        if ((network == LTE || network == NR) && level >= -44) level = 0;
        return NETWORK[network] + (band < 0 || network == GSM ? "" : " " + name(network, band)) + " · " + (network == LTE ? "EARFCN " : network == UMTS ? "UARFCN " : "ARFCN ") + channel
            + (network == GSM || code < 0 ? "" : (network == UMTS ? " · PSC " : " · PCI ") + code) + (level < 0 && level > -200 ? " · " + level + " дБм" : "");
    }

    static final String SPY_NAMES = "ERAT|EPBSEH?|EMMCHLCK|ECASW|ECELCK|ENRCABAND|EGRAT|E5GOPT|EGMC";
    /** Lock commands of any program found in the system log, each once, in their order. */
    static String spied(String log) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        Matcher m = Pattern.compile("AT\\+(?:" + SPY_NAMES + ")[=?][^\\s\\]};]*").matcher(log);
        while (m.find()) out.add(m.group());
        return String.join("\n", out);
    }
}
