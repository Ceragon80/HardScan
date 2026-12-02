package dev.hardscan.radio;

import java.util.Locale;

final class MobileTraffic {
    private long previousMs = -1;
    private long previousRx;
    private long previousTx;

    boolean due(long elapsedMs) {
        return previousMs < 0 || elapsedMs - previousMs >= 1000;
    }

    Sample accept(long elapsedMs, long rxBytes, long txBytes) {
        Sample result = previousMs < 0 ? null :
            new Sample(elapsedMs - previousMs, delta(previousRx, rxBytes), delta(previousTx, txBytes));
        previousMs = elapsedMs;
        previousRx = rxBytes;
        previousTx = txBytes;
        return result;
    }

    private static Long delta(long before, long after) {
        return before >= 0 && after >= before ? after - before : null;
    }

    static final class Sample {
        final long intervalMs;
        final Long rxBytes, txBytes;

        Sample(long intervalMs, Long rxBytes, Long txBytes) {
            this.intervalMs = intervalMs;
            this.rxBytes = rxBytes;
            this.txBytes = txBytes;
        }

        Double mbps(Long bytes) {
            return bytes == null || intervalMs <= 0 ? null : bytes * 0.008 / intervalMs;
        }

        private String rate(Long bytes) {
            Double value = mbps(bytes);
            return value == null ? "—" : String.format(Locale.ROOT, "%.3f Мбит/с", value);
        }

        String display() {
            return "DL " + rate(rxBytes) + "   ·   UL " + rate(txBytes);
        }
    }
}
