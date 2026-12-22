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

/**
 * Keeps an agent/AI run alive while the user opens other Kaimux screens,
 * backgrounds the app, or turns the screen off. The ongoing notification
 * opens AiActivity and carries a Stop action. Its text updates when the
 * agent is waiting for a tool approval.
 */
public final class AgentForegroundService extends Service {

    public static final String ACTION_STOP = "com.kaimux.agent.STOP";
    public static final String ACTION_UPDATE = "com.kaimux.agent.UPDATE";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_TEXT = "text";
    private static final String CHANNEL = "kaimux-agent-run";
    private static final int NOTIFICATION_ID = 4711;
    private static final String DEFAULT_TITLE = "Agent lagi kerja";
    private static final String DEFAULT_TEXT = "Ketuk untuk membuka, atau berhenti dari sini.";

    private static volatile boolean sRunning = false;
    private static volatile String sTitle = DEFAULT_TITLE;
    private static volatile String sText = DEFAULT_TEXT;

    public static void start(Context context) {
        start(context, DEFAULT_TITLE, DEFAULT_TEXT);
    }

    public static void start(Context context, String title, String text) {
        Context app = context.getApplicationContext();
        sTitle = title == null ? DEFAULT_TITLE : title;
        sText = text == null ? DEFAULT_TEXT : text;
        Intent intent = new Intent(app, AgentForegroundService.class);
        intent.putExtra(EXTRA_TITLE, sTitle);
        intent.putExtra(EXTRA_TEXT, sText);
        try {
            sRunning = true;
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent);
            else app.startService(intent);
        } catch (Exception e) {
            sRunning = false;
        }
    }

    /** Update the ongoing notification text while a run is active. */
    public static void update(Context context, String title, String text) {
        if (!sRunning) return;
        Context app = context.getApplicationContext();
        sTitle = title == null ? DEFAULT_TITLE : title;
        sText = text == null ? DEFAULT_TEXT : text;
        Intent intent = new Intent(app, AgentForegroundService.class);
        intent.setAction(ACTION_UPDATE);
        intent.putExtra(EXTRA_TITLE, sTitle);
        intent.putExtra(EXTRA_TEXT, sText);
        try {
            app.startService(intent);
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        sRunning = false;
        Context app = context.getApplicationContext();
        try {
            app.stopService(new Intent(app, AgentForegroundService.class));
        } catch (Exception ignored) {
        }
        cancelNotification(app);
    }

    private static void cancelNotification(Context context) {
        try {
            NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(NOTIFICATION_ID);
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            sRunning = false;
            // Stop cancels only an active Agent run; stopping the service
            // without a run must not leave a stale global cancel flag that
            // would break standalone AI requests.
            AgentRunManager manager = AgentRunManager.get(this);
            if (manager.isRunning()) manager.cancel();
            else AgnesAgent.cancelRequested = false;
            try {
                stopForeground(true);
            } catch (Exception ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        // Stopped before the start was delivered or OS restarted a sticky
        // service after process death: nothing to keep.
        if (!sRunning) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String title = intent != null && intent.hasExtra(EXTRA_TITLE)
            ? intent.getStringExtra(EXTRA_TITLE) : sTitle;
        String text = intent != null && intent.hasExtra(EXTRA_TEXT)
            ? intent.getStringExtra(EXTRA_TEXT) : sText;
        if (title == null || title.isEmpty()) title = DEFAULT_TITLE;
        if (text == null || text.isEmpty()) text = DEFAULT_TEXT;
        NotificationManager manager = (NotificationManager)
            getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && manager != null) {
            manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Agent bekerja", NotificationManager.IMPORTANCE_LOW));
        }
        Intent stopIntent = new Intent(this, AgentForegroundService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent openIntent = new Intent(this, AiActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(this, 2, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL)
            : new Notification.Builder(this);
        Notification notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openPending)
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Berhenti", stopPending).build())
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
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        cancelNotification(this);
        if (!AgentRunManager.get(getApplicationContext()).isRunning()) {
            AgnesAgent.cancelRequested = false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
