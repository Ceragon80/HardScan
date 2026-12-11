package dev.hardscan.radio;

import android.os.SystemClock;
import android.telephony.SubscriptionManager;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;

/**
 * Android telephony queries of a live capture on their own thread. getAllCellInfo, ServiceState and the subscription
 * calls are binder calls into the phone process; while a VoLTE call is set up they blocked the stream reader for 26 s
 * (capture 1797011552512), the helper saw no reading for 3 s and ended the capture with output_timeout. Here the reader
 * thread only takes the latest results and the log rows the poller produced.
 */
final class AndroidPoller extends Thread {
    private final AndroidLteTa lteTa;
    private final AndroidGsmCell gsm;
    private final AndroidDataCell dataCell;
    private final AndroidLteBandwidth bandwidth;
    private final StringBuffer rows = new StringBuffer();
    volatile ServingCellHistory.Identity primary;
    volatile int dataSlot = -2;
    volatile String dataText = "", dataHistory = "", gsmText = "";
    volatile AndroidLteBandwidth.Sample sample;
    volatile long lastRunMs, slowestMs;
    private volatile boolean stop;

    AndroidPoller(AndroidLteTa lteTa, AndroidGsmCell gsm, AndroidDataCell dataCell, AndroidLteBandwidth bandwidth) {
        super("android-poller");
        setDaemon(true);
        this.lteTa = lteTa; this.gsm = gsm; this.dataCell = dataCell; this.bandwidth = bandwidth;
    }

    @Override public void run() {
        while (!stop) {
            long t0 = SystemClock.elapsedRealtime();
            StringWriter w = new StringWriter();
            try {
                int slot = SubscriptionManager.getSlotIndex(SubscriptionManager.getDefaultDataSubscriptionId());
                dataSlot = slot >= 0 ? slot : -1;
                long now = SystemClock.elapsedRealtime();
                lteTa.update(now, w);
                gsm.update(now, w);
                gsmText = gsm.summaryText();
                dataText = dataCell.update(now, w);
                dataHistory = dataCell.historySummary();
                sample = bandwidth.get(primary, now);
            } catch (IOException | RuntimeException e) {
                w.write("{\"source\":\"android.live.poller_error\",\"error\":\"" + e.getClass().getSimpleName() + "\",\"elapsedMs\":" + t0 + "}\n");
            }
            long took = SystemClock.elapsedRealtime() - t0;
            if (took > slowestMs) slowestMs = took;
            if (took > 2000) w.write("{\"source\":\"android.live.poller_slow\",\"ms\":" + took + ",\"elapsedMs\":" + t0 + "}\n");
            lastRunMs = t0;
            if (w.getBuffer().length() > 0) rows.append(w.getBuffer());
            try { Thread.sleep(500); } catch (InterruptedException e) { return; }
        }
    }

    /** Log rows produced since the last call (reader thread). */
    void drain(Writer log) throws IOException {
        if (rows.length() == 0) return;
        String s;
        synchronized (rows) { s = rows.toString(); rows.setLength(0); }
        log.write(s);
    }

    void finish() { stop = true; interrupt(); }
}
