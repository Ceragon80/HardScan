package dev.hardscan.radio;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Trial mode of the developer: the capture on any MediaTek chip. The phone is asked where its modem logger listens and which
 * port it writes to; the helper gets both by the variable RADIOLAB_ANY and then does not ask for MT6897. Everything the helper
 * undoes at the end it undoes here as well. The locks and the requests to the modem stay closed on other chips.
 */
final class AnyModem {
    /** The setting, of the preferences "ui"; off unless switched on. */
    static final String PREF = "any_modem";
    static final String OWN = "mt6897";

    String platform = "", baseband = "", model = "", android = "", started = "", hardware = "", uid = "";
    final List<String> sockets = new ArrayList<>(), ports = new ArrayList<>(), named = new ArrayList<>(), loggers = new ArrayList<>();
    String error;

    /** Only reads, but for one thing: a logger that has no socket because it does not run is started. */
    static final String PROBE = "for q in platform:ro.board.platform hardware:ro.hardware model:ro.product.model android:ro.build.version.release baseband:gsm.version.baseband; do "
        + "echo \"${q%%:*}=$(getprop ${q#*:})\"; done; echo uid=$(id -u); "
        + "s() { grep -ao '@com\\.mediatek\\.mdlogger[A-Za-z0-9._]*' /proc/net/unix | sort -u; }; "
        + "if [ -z \"$(s)\" ]; then for v in $(getprop | grep -o 'init\\.svc\\.[A-Za-z0-9._-]*mdlogger[A-Za-z0-9_-]*' | sort -u); do n=${v#init.svc.}; "
        + "[ \"$(getprop $v)\" = running ] && continue; setprop ctl.start $n; sleep 2; "
        + "if [ -n \"$(s)\" ]; then echo started=$n; break; fi; setprop ctl.stop $n; done; fi; "
        + "for x in $(s); do echo socket=${x#@}; done; for n in /dev/ttyGS*; do [ -e $n ] && echo port=$n; done; "
        + "for c in $(grep -l mdlogger /proc/[0-9]*/comm 2>/dev/null); do echo logger=$(cat $c); "
        + "grep -ao '/dev/ttyGS[0-9]*' ${c%/comm}/exe | sort -u | while read n; do echo named=$n; done; done; true";

    static AnyModem probe() {
        try { return parse(ModemFilter.su(PROBE, 25, 8000)); }
        catch (IOException | RuntimeException e) { AnyModem a = new AnyModem(); a.error = Relink.describe(e); return a; }
    }

    static AnyModem parse(String text) {
        AnyModem a = new AnyModem();
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            int cut = l.indexOf('=');
            if (cut < 1) continue;
            String v = l.substring(cut + 1).trim();
            if (v.isEmpty()) continue;
            switch (l.substring(0, cut)) {
                case "platform": a.platform = v; break;
                case "hardware": a.hardware = v; break;
                case "model": a.model = v; break;
                case "android": a.android = v; break;
                case "baseband": a.baseband = v; break;
                case "uid": a.uid = v; break;
                case "started": if (v.matches("[A-Za-z0-9._-]+")) a.started = v; break;
                case "socket": add(a.sockets, v); break;
                case "port": add(a.ports, v); break;
                case "named": add(a.named, v); break;
                case "logger": add(a.loggers, v); break;
                default:
            }
        }
        Collections.sort(a.ports);
        return a;
    }
    private static void add(List<String> l, String v) { if (!l.contains(v)) l.add(v); }

    /** Another chip than the one the application is checked on; false also when the phone has not told. */
    boolean foreign() { return !platform.isEmpty() && !platform.equalsIgnoreCase(OWN); }

    /** The port the logger names itself and the phone has; then the usual one; then the last one of the phone. */
    String port() {
        String best = "";
        for (String p : ports) if (named.contains(p) && valid(p) && !best.equals("/dev/ttyGS3")) best = p;
        if (!best.isEmpty()) return best;
        if (ports.contains("/dev/ttyGS3")) return "/dev/ttyGS3";
        for (String p : ports) if (valid(p)) best = p;
        return best.isEmpty() ? "/dev/ttyGS3" : best;
    }
    private static boolean valid(String p) { return p.matches("/dev/ttyGS[0-9]"); }

    String socket() {
        for (String s : sockets) if (s.endsWith("socket1")) return s;
        for (String s : sockets) if (s.matches("com\\.mediatek\\.mdlogger[A-Za-z0-9._]{0,40}")) return s;
        return "com.mediatek.mdlogger.socket1";
    }

    /** Before the command of the helper; empty on the own chip, where nothing changes. */
    String prefix() { return foreign() ? "export RADIOLAB_ANY='" + port() + " " + socket() + "'; " : ""; }

    /** Why there is no sense in trying, or null. */
    String hopeless() {
        if (error != null) return "root не ответил: " + error;
        if (!uid.isEmpty() && !uid.equals("0")) return "нет root";
        if (!sockets.isEmpty()) return null;
        if (!mediatek()) return "процессор не MediaTek";
        return loggers.isEmpty() ? "на телефоне нет службы журнала модема (emdlogger)" : "служба журнала модема не принимает команды";
    }
    private boolean mediatek() { return (platform + " " + hardware).toLowerCase(java.util.Locale.ROOT).matches("(.* )?mt[0-9k].*"); }

    /** The service that was started for us goes back to rest. */
    void rest() {
        if (started.isEmpty()) return;
        try { ModemFilter.su("setprop ctl.stop " + started, 5, 200); } catch (IOException ignored) { }
        started = "";
    }

    String text() {
        StringBuilder b = new StringBuilder();
        if (error != null) return "Телефон не ответил: " + error + "\n";
        b.append("Телефон: ").append(or(model)).append(" · Android ").append(or(android)).append('\n')
            .append("Процессор: ").append(or(platform)).append(foreign() ? " (не проверен)" : "").append('\n')
            .append("Прошивка модема: ").append(or(baseband)).append('\n')
            .append("Служба журнала: ").append(list(loggers)).append(" · каналы: ").append(list(sockets)).append('\n')
            .append("Порты: ").append(list(ports)).append(" · названы службой: ").append(list(named)).append(" · берём ").append(port()).append('\n');
        String no = hopeless();
        if (no != null) b.append("Поток недоступен: ").append(no).append('\n');
        return b.toString();
    }
    private static String or(String s) { return s.isEmpty() ? "неизвестно" : s; }
    private static String list(List<String> l) { return l.isEmpty() ? "нет" : String.join(", ", l); }
}
