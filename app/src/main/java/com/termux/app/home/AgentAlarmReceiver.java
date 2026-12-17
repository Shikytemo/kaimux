package com.termux.app.home;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Fires scheduled agent reminders as notifications. */
public final class AgentAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        NotificationManager manager = (NotificationManager)
            context.getSystemService(Context.NOTIFICATION_SERVICE);
        String channel = "kaimux-agent";
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                channel, "Agnes Agent", NotificationManager.IMPORTANCE_DEFAULT));
        }
        String text = intent.getStringExtra("text");
        manager.notify((int) (System.currentTimeMillis() % 100000),
            new Notification.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Agnes")
                .setContentText(text == null ? "Pengingat" : text)
                .setAutoCancel(true)
                .build());
    }
}
