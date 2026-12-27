package dev.hardscan.radio;

/**
 * When a broken link to the modem is opened again. A connection lasts until the user ends it: the capture helper may
 * stop, the modem logger may restart, the data may dry up — the session waits a little and starts the helper again.
 */
final class Relink {
    /** Seconds without a byte after which the logger has lost our request. An idle modem still writes every second. */
    static final int SILENCE_S = 30;
    static final int LONGEST_PAUSE_S = 30;
    private static final long STABLE_MS = 60_000;

    private int pause;
    int breaks;

    /** Seconds to wait after an attempt that lasted so long: 1, 2, 4 … 30, and 1 again after a good minute. */
    int pauseAfter(long lastedMs) {
        breaks++;
        pause = lastedMs >= STABLE_MS || pause == 0 ? 1 : Math.min(LONGEST_PAUSE_S, pause * 2);
        return pause;
    }

    /** The cause in words for the screen, from the report of the helper and the error of the reader. */
    static String reason(String report, String error, boolean silent) {
        if (silent) return "модем " + SILENCE_S + " с не присылал данных";
        if (report.contains("capture_end=output_timeout")) return "приложение надолго остановилось";
        if (report.contains("stock_route_reason=") || report.contains("stock_route_unconfirmed") || report.contains("status_unconfirmed"))
            return "порт модема занят или логгер перезапускается";
        if (report.contains("session_locked_or_unavailable")) return "прежний захват ещё не закончился";
        if (report.contains("connect_logger")) return "логгер модема не отвечает";
        if (report.contains("worker_signal=")) return "помощник захвата остановлен системой";
        if (error != null) return "ошибка чтения";
        return "захват закончился сам";
    }

    private static final int[] FIRST = {2, 3, 5};
    static final int FIRST_TRIES = FIRST.length + 1;

    /** Seconds before the next try of a start that has not worked yet, or -1: only a cause that may pass by itself is waited out. */
    static int startPause(int failed, String report) {
        return failed < 1 || failed > FIRST.length || !passing(report) ? -1 : FIRST[failed - 1];
    }

    private static boolean passing(String r) {
        return r.contains("stock_route_") || r.contains("status_unconfirmed") || r.contains("session_locked_or_unavailable") || r.contains("connect_logger");
    }

    /** The start after which the modem is taken from another program: one that was only restarting is ready by then. */
    static boolean takeNow(int failed, String report) { return failed == 2 && passing(report); }

    /** What came of it, from the lines of the helper. */
    static String taken(String r) {
        return r.contains("free=paused") ? "take_over=paused" : r.contains("free=restarted") ? "take_over=restarted" : "take_over=failed";
    }

    /** Why the capture has not started: the cause, what to do, and the code of the helper for a report. */
    static String[] startFailure(String report) {
        String r = report == null ? "" : report, why, todo;
        String again = "Нажмите «Повторить». Не поможет — перезагрузите телефон.";
        if (r.contains("logger_holds_tty") || r.contains("logger_holds_pty") || r.contains("tty_node_symlink") || r.contains("unexpected_logger_status")) {
            why = "поток модема уже занят";
            todo = "Его держит другая программа (NSG, системная запись журналов MTK) или остаток прерванного захвата. Остановите замер в NSG и закройте его, затем нажмите «Повторить». Не поможет — перезагрузите телефон.";
        } else if (r.contains("tty_node_")) {
            why = "порт журнала модема не найден";
            todo = "Телефон не создал порт, через который модем отдаёт данные. " + again;
        } else if (r.contains("connect_logger")) {
            why = "служба журнала модема не отвечает";
            todo = "Системная служба emdlogger не запущена или зависла. " + again;
        } else if (r.contains("stock_route_") || r.contains("status_unconfirmed") || r.contains("start_unconfirmed")) {
            why = "служба журнала модема не готова";
            todo = "Она перезапускается или не подтвердила запуск. " + again;
        } else if (r.contains("session_locked_or_unavailable")) {
            why = "прежний захват ещё не закончился";
            todo = "Подождите несколько секунд и нажмите «Повторить».";
        } else if (r.contains("recovery_conflict") || r.contains("route_setup_failed")) {
            why = "порт модема остался в чужом состоянии";
            todo = "Программа его не трогает, чтобы не навредить. Перезагрузите телефон.";
        } else if (r.contains("requires_root_mt6897")) {
            why = "нет root или другой процессор";
            todo = "Захват проверен с root и на процессоре MT6897. Проверьте разрешение в менеджере root. На другом MediaTek включите ☰ → «Режим разработчика» → «Любой процессор MediaTek».";
        } else if (r.contains("Нет ARM64")) {
            why = "в приложении нет части для захвата";
            todo = "Установите приложение заново.";
        } else {
            why = "помощник захвата закончился сам";
            todo = "Проверьте, что менеджер root разрешает доступ этому приложению. " + again;
        }
        if (r.contains("take_over=") && !why.startsWith("порт модема остался"))
            todo = "Программа пробовала забрать модем сама, но не получилось. Закройте NSG и нажмите «Повторить». Не поможет — перезагрузите телефон.";
        return new String[]{why, todo, code(r) + (r.contains("take_over=") ? " · take_over" : "")};
    }

    /** The first line of the helper that names the cause. */
    private static String code(String r) {
        String exit = "нет ответа помощника";
        for (String l : r.split("\n")) {
            l = l.trim();
            if (l.startsWith("stock_route_reason=") || l.startsWith("connect_logger") || l.startsWith("Ошибка") || l.startsWith("worker_signal=")
                || l.matches("[a-z0-9_]*(unconfirmed|conflict|failed|unavailable|requires_root)[a-z0-9_]*")) return l.length() > 160 ? l.substring(0, 160) : l;
            if (l.startsWith("exit=")) exit = l.split(" ")[0];
        }
        return exit;
    }

    /** Class and place of an error; the text of a parser error could quote modem data, so only input errors keep theirs. */
    static String describe(Throwable e) {
        StringBuilder b = new StringBuilder(e.getClass().getSimpleName());
        if (e instanceof java.io.IOException && e.getMessage() != null) b.append(": ").append(e.getMessage());
        for (StackTraceElement s : e.getStackTrace())
            if (s.getClassName().startsWith("dev.hardscan.")) {
                b.append(" @ ").append(s.getFileName()).append(':').append(s.getLineNumber());
                break;
            }
        return b.toString();
    }
}
