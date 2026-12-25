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
    private static final String STOP = "stop";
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
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Замер модема", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, RadioActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Radio Lab · модем подключён")
            .setContentText("Захват и запись идут до отключения, экран можно закрыть")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Отключиться", PendingIntent.getService(this, 1,
                new Intent(this, CaptureService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build();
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
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
