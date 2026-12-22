package com.termux.app.home;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.termux.app.activities.SettingsActivity;

/**
 * Keeps background sessions and tunnels alive independently from agent runs.
 * The ongoing notification opens Settings and carries a Stop action.
 */
public final class BackgroundSessionService extends Service {

    private static final String CHANNEL = "kaimux-background-session";
    private static final String CHANNEL_NAME = "Sesi latar Kaimux";
    private static final int NOTIFICATION_ID = 4712;
    private static final String ACTION_STOP = "com.kaimux.background.STOP";
    private static volatile boolean sRunning = false;

    public static void start(Context context) {
        Context app = context.getApplicationContext();
        Intent intent = new Intent(app, BackgroundSessionService.class);
        if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent);
        else app.startService(intent);
    }

    public static void stop(Context context) {
        Context app = context.getApplicationContext();
        sRunning = false;
        try {
            SettingsExtras.prefs(app).edit()
                .putBoolean(SettingsExtras.KEY_BACKGROUND, false).apply();
        } catch (Exception ignored) {
        }
        app.stopService(new Intent(app, BackgroundSessionService.class));
    }

    public static boolean isRunning() {
        return sRunning;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            try {
                SettingsExtras.prefs(this).edit()
                    .putBoolean(SettingsExtras.KEY_BACKGROUND, false).apply();
            } catch (Exception ignored) {
            }
            sRunning = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        sRunning = true;
        NotificationManager manager = (NotificationManager)
            getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && manager != null) {
            manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW));
        }
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        Intent stopIntent = new Intent(this, BackgroundSessionService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
            this, 4712, stopIntent, pendingFlags);
        Intent openIntent = new Intent(this, SettingsActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
            this, 4713, openIntent, pendingFlags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL)
            : new Notification.Builder(this);
        Notification notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Sesi latar aktif")
            .setContentText("Sesi & tunnel tetap hidup")
            .setContentIntent(openPending)
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Hentikan", stopPending).build())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build();
        startForeground(NOTIFICATION_ID, notification);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        sRunning = false;
        NotificationManager manager = (NotificationManager)
            getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.cancel(NOTIFICATION_ID);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
