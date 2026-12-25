package dev.hardscan.radio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Asks the modem what it tells on request: only reading forms of the commands ("?", "=?" and those that take nothing), so that
 * nothing changes in it. The answers go to a file: the source for what the stream does not have. See docs/modem-probe-297.md.
 */
final class ModemProbe {
    /** Names of the handlers of the firmware and of open programs; which of them answer is what the probe is for. */
    static final String[] COMMANDS = {
        "AT+CGMR", "AT+CLAC",
        // Cells, level, aggregation
        "AT+CESQ", "AT+ECSQ", "AT+ECELL", "AT+ECELLMEAS?", "AT+ENBR?", "AT+EEUTRACELLS?", "AT+ECAINFO?", "AT+ECAINFO=?", "AT+ESCELLINFO?", "AT+ECACOMB?",
        "AT+ENRCABAND?", "AT+ELTEBWINFO?", "AT+ECBDINFO?", "AT+EPLMNFREQ=?", "AT+ERFSCAN=?",
        // Radio link, power, antennas
        "AT+ERLM?", "AT+ERLM=?", "AT+ETXPWRSTUS?", "AT+ETXPWR?", "AT+ERXRSSI?", "AT+ERXPATH?", "AT+ETXANT?", "AT+ERFTASAR?", "AT+EPHYCONFIG?", "AT+EPHYCONFIG=?", "AT+ETHERMAL?",
        // Network: refusals, barring, registration
        "AT+EBARRING?", "AT+CEER", "AT+ECCAUSE?", "AT+EPNWCAUSE?", "AT+EREJINFO?", "AT+CREG?", "AT+CGREG?", "AT+CEREG?", "AT+C5GREG?", "AT+CEMODE?", "AT+E5GOPT?", "AT+ECAPABILITY?",
        // Quality of the bearers (AMBR, QCI, 5QI), sleep
        "AT+CGEQOSRDP", "AT+C5GQOSRDP", "AT+CEDRXRDP", "AT+EPSCONFIG?",
        // Voice over IMS
        "AT+CIREP?", "AT+CASIMS?", "AT+EIMSCAI?",
    };

    /** The output of the helper for these commands. */
    interface Sender { String send(List<String> commands) throws IOException; }
    interface Progress { void at(int done, int all); }

    /** What a command that stays silent takes with it is asked again without it. */
    static String run(Sender sender, Progress progress) throws IOException {
        List<String> left = new ArrayList<>(Arrays.asList(COMMANDS));
        StringBuilder out = new StringBuilder();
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
                for (String l : r.lines) out.append(clean(l)).append('\n');
                out.append(last ? "= молчит" : r.ok ? "= OK" : "= ERROR").append('\n');
                if (r.ok) answered++;
            }
            if (error[0] == null) { if (replies.isEmpty()) throw new IOException("нет ответа"); continue; }
            // Without a single answer the channel itself is closed; two silent in a row mean it has stopped.
            if (replies.isEmpty()) { if (out.length() == 0) throw new IOException(error[0]); out.append("Опрос прерван: ").append(error[0]).append('\n'); break; }
            silent = replies.size() == 1 ? silent + 1 : 0;
            if (silent == 2) { out.append("Опрос прерван: модем перестал отвечать\n"); break; }
        }
        return "Ответили: " + answered + " из " + COMMANDS.length + "\n" + out;
    }

    /** Numbers of the subscriber, the SIM and the device, phone numbers and addresses do not leave the phone. */
    static String clean(String line) {
        return line.replaceAll("(?<![0-9A-Za-z])\\d{14,20}(?![0-9A-Za-z])", "<скрыто>").replaceAll("\\+\\d{9,15}(?!\\d)", "<скрыто>")
            .replaceAll("(?<![0-9.])\\d{1,3}(\\.\\d{1,3}){3,}(?![0-9.])", "<адрес>").replaceAll("(?i)(?<![0-9a-f:])[0-9a-f]{1,4}(:[0-9a-f]{0,4}){3,7}", "<адрес>");
    }
    private ModemProbe() {}
}
