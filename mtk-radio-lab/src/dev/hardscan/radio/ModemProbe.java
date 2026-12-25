package dev.hardscan.radio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Asks the modem what it tells on request: only questions ("?", those that take nothing and those with the number of a table
 * or of a context), so that nothing changes in it. The answers go to a file: the source for what the stream does not have. See docs/modem-probe-297.md.
 */
final class ModemProbe {
    /** What answered on the phone of the owner in 2.97, and the questions that need a number: see docs/modem-probe-297.md. */
    static final String[] COMMANDS = {
        "AT+CGMR",
        // Carriers, antennas and other tables of the modem's own monitor
        "AT+EDMFAPP=6,1", "AT+EDMFAPP=6,2", "AT+EDMFAPP=6,3", "AT+EDMFAPP=6,4", "AT+EDMFAPP=6,5", "AT+EDMFAPP=6,6", "AT+EDMFAPP=6,7",
        // Cells, level, aggregation
        "AT+ECSQ", "AT+ECELL", "AT+ECAINFO?", "AT+ESCELLINFO?", "AT+ENRCABAND?", "AT+ECBDINFO?",
        // Power, antennas
        "AT+ERXPATH?", "AT+ERFTASAR?", "AT+ETHERMAL?",
        // Network: refusals, registration
        "AT+CEER", "AT+EREJINFO?", "AT+CEREG?", "AT+C5GREG?", "AT+E5GOPT?",
        // Quality of a bearer by the number of its context: QCI, GBR, AMBR
        "AT+CGEQOSRDP=0", "AT+CGEQOSRDP=1", "AT+CGEQOSRDP=2", "AT+CGEQOSRDP=3", "AT+CGEQOSRDP=4", "AT+CGEQOSRDP=5", "AT+CGEQOSRDP=6", "AT+CGEQOSRDP=7",
        "AT+C5GQOSRDP=0", "AT+C5GQOSRDP=1",
        "AT+CIREP?",
    };

    /** The output of the helper for these commands. */
    interface Sender { String send(List<String> commands) throws IOException; }
    interface Progress { void at(int done, int all); }

    /** What a command that stays silent takes with it is asked again without it. */
    static String run(Sender sender, Progress progress) throws IOException {
        List<String> left = new ArrayList<>(Arrays.asList(COMMANDS));
        StringBuilder out = new StringBuilder();
        List<String> known = new ArrayList<>();
        int answered = 0, silent = 0;
        while (!left.isEmpty()) {
            progress.at(COMMANDS.length - left.size(), COMMANDS.length);
            // Few at a time: the progress is seen and a silent one costs little.
            List<String> part = new ArrayList<>(left.subList(0, Math.min(8, left.size())));
            String[] error = new String[1];
            List<ModemLock.Reply> replies = ModemLock.replies(sender.send(part), error);
            for (ModemLock.Reply r : replies) {
                left.remove(r.command);
                boolean last = error[0] != null && r == replies.get(replies.size() - 1);
                out.append("> ").append(r.command).append('\n');
                for (String l : r.lines) {
                    out.append(clean(l)).append('\n');
                    if (r.ok) known.addAll(read(l));
                }
                out.append(last ? "= молчит" : r.ok ? "= OK" : "= ERROR").append('\n');
                if (r.ok) answered++;
            }
            if (error[0] == null) { if (replies.isEmpty()) throw new IOException("нет ответа"); continue; }
            // Without a single answer the channel itself is closed; two silent in a row mean it has stopped.
            if (replies.isEmpty()) { if (out.length() == 0) throw new IOException(error[0]); out.append("Опрос прерван: ").append(error[0]).append('\n'); break; }
            silent = replies.size() == 1 ? silent + 1 : 0;
            if (silent == 2) { out.append("Опрос прерван: модем перестал отвечать\n"); break; }
        }
        return "Ответили: " + answered + " из " + COMMANDS.length + "\n" + (known.isEmpty() ? "" : "\n" + String.join("\n", known) + "\n\n") + out;
    }

    private static final String[] CA = {"настроена", "не настроена", "работает", "выключена"};

    /** Only the fields whose meaning has a source; an answer of another shape gives nothing. */
    static List<String> read(String line) {
        List<String> out = new ArrayList<>();
        int cut = line.indexOf(':');
        if (cut < 0) return out;
        String name = line.substring(0, cut).trim();
        String[] part = line.substring(cut + 1).trim().split("\\s*,\\s*", -1);
        int[] v = new int[part.length];
        for (int i = 0; i < v.length; i++) {
            if (part[i].isEmpty()) { v[i] = -1; continue; }
            try { v[i] = Integer.parseInt(part[i]); } catch (NumberFormatException e) { return out; }
        }
        if (name.equals("+ECAINFO") && v.length == 6 && v[0] >= 0 && v[0] < CA.length) {
            StringBuilder w = new StringBuilder();
            for (int i = 1; i < 6; i++) if (v[i] > 0) w.append(w.length() == 0 ? "" : " + ").append(v[i] % 10 == 0 ? "" + v[i] / 10 : v[i] / 10 + "." + v[i] % 10);
            out.add("Агрегация LTE: " + CA[v[0]] + (w.length() == 0 ? "" : " · " + w + " МГц"));
        } else if (name.equals("+CGEQOSRDP") && v.length >= 2 && v[1] > 0) {
            out.add("Подключение " + v[0] + ": QCI " + v[1] + rate(" · GBR", v, 2) + rate(" · MBR", v, 4) + rate(" · AMBR", v, 6));
        } else if (name.equals("+C5GQOSRDP") && v.length >= 2 && v[1] > 0) {
            out.add("Подключение 5G " + v[0] + ": 5QI " + v[1]);
        } else if (name.equals("+EDMFAPP") && v.length > 2 && v[0] == 6 && v[1] == 3) {
            // Down and up of LTE, then of 5G; the rows of up have no width.
            int at = 2;
            for (int group = 0; group < 4; group++) {
                if (at >= v.length) return group == 0 ? new ArrayList<>() : out;
                int count = v[at++], size = group % 2 == 0 ? 8 : 6;
                if (count < 0 || count > 8 || at + count * size > v.length) return new ArrayList<>();
                for (int i = 0; i < count; i++, at += size)
                    out.add((group < 2 ? "LTE " : "5G ") + (group % 2 == 0 ? "DL " : "UL ") + (i + 1) + ": " + (group < 2 ? "B" : "n") + v[at + 2] + " · " + (group < 2 ? "EARFCN " : "NR-ARFCN ") + v[at + size - 1] + " · PCI " + v[at + size - 2]);
            }
        } else if (name.equals("+EDMFAPP") && (v.length == 7 || v.length == 11) && v[0] == 6 && v[1] == 6) {
            for (int k = 3; k < v.length; k += 4) {
                StringBuilder w = new StringBuilder();
                for (int i = k; i < k + 4; i++) w.append(i == k ? "" : " / ").append(v[i] < -20 && v[i] > -160 ? "" + v[i] : "–");
                out.add("Антенны " + (k == 3 ? "LTE" : "5G") + ": " + w + " дБм");
            }
        }
        return out;
    }

    /** kbit/s, down and up; nothing for what the network did not set. */
    private static String rate(String name, int[] v, int at) {
        return v.length < at + 2 || v[at] <= 0 && v[at + 1] <= 0 ? "" : name + " " + mega(v[at]) + "/" + mega(v[at + 1]) + " Мбит/с";
    }
    private static String mega(int kbit) { return kbit < 0 ? "–" : kbit % 1000 == 0 ? "" + kbit / 1000 : "" + kbit / 1000.; }

    /** Numbers of the subscriber, the SIM and the device, phone numbers and addresses do not leave the phone. */
    static String clean(String line) {
        return line.replaceAll("(?<![0-9A-Za-z])\\d{14,20}(?![0-9A-Za-z])", "<скрыто>").replaceAll("\\+\\d{9,15}(?!\\d)", "<скрыто>")
            .replaceAll("(?<![0-9.])\\d{1,3}(\\.\\d{1,3}){3,}(?![0-9.])", "<адрес>").replaceAll("(?i)(?<![0-9a-f:])[0-9a-f]{1,4}(:[0-9a-f]{0,4}){3,7}", "<адрес>");
    }
    private ModemProbe() {}
}
