package dev.hardscan.radio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

/**
 * Keeps the app process in the foreground while a live capture runs. Without it Android 11+ freezes the
 * process about 10 s after another app (the dialer during a call) comes to the front; the capture helper then
 * cannot hand its output over and ends with output_timeout. The capture itself still runs in LiveSession.
 */
public final class CaptureService extends Service {
    private static final String CHANNEL = "capture";
    private static final int ID = 1;
    /** For the session report: whether the service went to the foreground and the CPU wake lock was taken. */
    static volatile String state = "не запускался";
    private static volatile boolean ended;
    private static final String STOP = "stop", EXIT = "exit";
    static final String PREFS = "ui", SOUND = "alert_sound", VIBRATE = "alert_vibrate";
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Alerts alerts = new Alerts();
    private String shown = "";
    private android.os.PowerManager.WakeLock wake;

    static void start(Context context) {
        ended = false;
        try {
            state = "запуск";
            context.startForegroundService(new Intent(context, CaptureService.class));
        } catch (RuntimeException e) {
            state = "не разрешён: " + e.getClass().getSimpleName();
            // Not allowed from the background: the capture goes on without it.
        }
    }

    static void stop(Context context) {
        ended = true;
        // Android kills an app that stops the service before it has shown its notification; it stops itself then.
        if (!"запуск".equals(state)) context.stopService(new Intent(context, CaptureService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            LiveSession session = LiveSession.current;
            if (session != null) session.requestStop("notification");
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && EXIT.equals(intent.getAction())) {
            exit();
            return START_NOT_STICKY;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Замер модема", NotificationManager.IMPORTANCE_LOW));
        Notification n = notification("Радиолаб · модем подключён", "Ждём первые данные модема", null);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, n);
            state = "foreground";
        } catch (RuntimeException e) {
            state = "startForeground: " + e.getClass().getSimpleName();
            stopSelf();
            return START_NOT_STICKY;
        }
        // With the screen off the CPU may sleep and the capture stalls (output_timeout): hold it awake until the capture ends.
        try {
            if (wake == null) {
                wake = getSystemService(android.os.PowerManager.class).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "RadioLab:capture");
                wake.setReferenceCounted(false);
            }
            wake.acquire();
            state = "foreground, wakelock";
        } catch (RuntimeException e) {
            state = "foreground, wakelock: " + e.getClass().getSimpleName();
        }
        if (ended) stopSelf();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1000);
        return START_NOT_STICKY;
    }

    private PendingIntent own(int code, String action) {
        return PendingIntent.getService(this, code, new Intent(this, CaptureService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification(String title, String text, String more) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, RadioActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(new Notification.Action.Builder(null, "Стоп", own(1, STOP)).build())
            .addAction(new Notification.Action.Builder(null, "Выйти", own(2, EXIT)).build());
        if (more != null) b.setStyle(new Notification.BigTextStyle().bigText(more));
        // Otherwise Android 12+ keeps it back for ten seconds.
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    /** The readings in the shade and the signals live here, not in the activity: they go on with the screen off. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            LiveSession session = LiveSession.current;
            if (ended || session == null) return;
            ui.postDelayed(this, 1000);
            try { second(session); }
            catch (RuntimeException e) { android.util.Log.e("RadioLab", "notification", e); }
        }
    };

    private void second(LiveSession session) {
        RadioState.Snap s = session.snapshot(true);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean live = s != null && s.nowMs > 0 && now - s.nowMs <= RadioState.STREAM_TIMEOUT;
        if (live) signal(alerts.update(s));
        // Nobody reads it with the screen off.
        if (!getSystemService(android.os.PowerManager.class).isInteractive()) return;
        String title = session.stopping() ? "Радиолаб · останавливаем модем" : session.recording() ? "Радиолаб · идёт запись" : "Радиолаб · модем подключён";
        String text = "Нет свежих данных модема", more = null;
        if (live) {
            int first = s.dataSlot == 1 || s.dataSlot != 0 && s.sims[0].empty() && !s.sims[1].empty() ? 1 : 0;
            text = "SIM " + (first + 1) + " · " + DriveScreen.line(s, first);
            if (!s.sims[1 - first].empty()) more = text + "\nSIM " + (2 - first) + " · " + DriveScreen.line(s, 1 - first);
        }
        String all = title + "\n" + text + "\n" + more;
        if (all.equals(shown)) return;
        shown = all;
        getSystemService(NotificationManager.class).notify(ID, notification(title, text, more));
    }

    /** Short signals that are told apart without looking: a drop is long, the loss of 5G is one short, 2G is two. */
    private void signal(int what) {
        if (what == Alerts.NONE) return;
        android.content.SharedPreferences p = getSharedPreferences(PREFS, 0);
        if (p.getBoolean(VIBRATE, false)) vibrate(this, what);
        if (p.getBoolean(SOUND, false)) sound(what);
    }

    static void vibrate(Context c, int what) {
        long[] pattern = what == Alerts.DROP ? new long[]{0, 700} : what == Alerts.NO_FIVE ? new long[]{0, 180} : new long[]{0, 180, 160, 180};
        android.os.Vibrator v = c.getSystemService(android.os.Vibrator.class);
        // As an alarm of a kind: a plain vibration is refused to an app in the background.
        if (v != null && v.hasVibrator()) v.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1),
            new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
    }

    static void sound(int what) {
        try {
            android.media.ToneGenerator t = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 90);
            t.startTone(what == Alerts.DROP ? android.media.ToneGenerator.TONE_CDMA_ABBR_ALERT
                : what == Alerts.NO_FIVE ? android.media.ToneGenerator.TONE_PROP_BEEP : android.media.ToneGenerator.TONE_PROP_BEEP2, what == Alerts.DROP ? 700 : 400);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(t::release, 1200);
        } catch (RuntimeException e) { android.util.Log.w("RadioLab", "tone", e); } // No free audio track.
    }

    /** «Выйти»: the modem is given back, the recording is kept and the application leaves the list of recent ones. */
    private void exit() {
        LiveSession session = LiveSession.current;
        if (RadioActivity.leaveNow()) return;
        for (android.app.ActivityManager.AppTask t : getSystemService(android.app.ActivityManager.class).getAppTasks()) t.finishAndRemoveTask();
        if (session != null) session.requestStop("exit");
        else stopSelf();
    }

    @Override
    public void onDestroy() {
        ui.removeCallbacks(tick);
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
