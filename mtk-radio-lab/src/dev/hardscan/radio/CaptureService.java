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

    static void start(Context context) {
        try {
            context.startForegroundService(new Intent(context, CaptureService.class));
        } catch (RuntimeException e) {
            // Not allowed from the background: the capture goes on without it.
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, CaptureService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Замер модема", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, RadioActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Radio Lab · идёт замер")
            .setContentText("Захват потока модема продолжается в фоне")
            .setContentIntent(open)
            .setOngoing(true)
            .build();
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, n);
        } catch (RuntimeException e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
