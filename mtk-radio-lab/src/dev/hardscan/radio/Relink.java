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
