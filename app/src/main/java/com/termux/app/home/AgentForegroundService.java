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
 * Keeps an agent run alive with the screen off or the app backgrounded,
 * with a Stop action in the ongoing notification.
 */
public final class AgentForegroundService extends Service {

    public static final String ACTION_STOP = "com.kaimux.agent.STOP";
    private static final String CHANNEL = "kaimux-agent-run";

    public static void start(Context context) {
        Intent intent = new Intent(context, AgentForegroundService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, AgentForegroundService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            AgnesAgent.cancelRequested = true;
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager manager = (NotificationManager)
            getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Agent bekerja", NotificationManager.IMPORTANCE_LOW));
        }
        Intent stopIntent = new Intent(this, AgentForegroundService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent openIntent = new Intent(this, AiActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 2, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Agent lagi kerja")
            .setContentText("Ketuk untuk membuka, atau berhenti dari sini.")
            .setContentIntent(openPending)
            .addAction(new Notification.Action.Builder(
                null, "Berhenti", stopPending).build())
            .setOngoing(true)
            .build();
        startForeground(4711, notification);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
