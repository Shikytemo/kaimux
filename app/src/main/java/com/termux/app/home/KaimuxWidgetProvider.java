package com.termux.app.home;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import com.termux.R;
import com.termux.app.TermuxActivity;

/** Home-screen widget: one tap to Terminal, Musik, or the Agent. */
public class KaimuxWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_kaimux);
            views.setOnClickPendingIntent(R.id.widget_terminal,
                pending(context, new Intent(context, TermuxActivity.class), 1));
            views.setOnClickPendingIntent(R.id.widget_music,
                pending(context, openIntent(context, "music"), 2));
            views.setOnClickPendingIntent(R.id.widget_ai,
                pending(context, openIntent(context, "ai"), 3));
            manager.updateAppWidget(id, views);
        }
    }

    private Intent openIntent(Context context, String open) {
        Intent intent = new Intent(context, KaimuxHomeActivity.class);
        intent.putExtra("kaimux_open", open);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return intent;
    }

    private PendingIntent pending(Context context, Intent intent, int requestCode) {
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
