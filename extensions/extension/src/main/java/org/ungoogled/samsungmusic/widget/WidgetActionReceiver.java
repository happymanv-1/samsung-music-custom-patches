package org.ungoogled.samsungmusic.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import app.template.extension.HomeScreenWidgetsExtension;

/** Handles only explicit, same-package PendingIntents created by custom widgets. */
public final class WidgetActionReceiver extends BroadcastReceiver {
    private static final String TAG = "HappyManWidgets";
    public static final String ACTION_PREVIOUS = "PREVIOUS";
    public static final String ACTION_PLAY_PAUSE = "PLAY_PAUSE";
    public static final String ACTION_NEXT = "NEXT";
    public static final String ACTION_OPEN_PLAYER = "OPEN_PLAYER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;
        String prefix = "org.ungoogled.samsungmusic.widget.";
        if (!action.startsWith(prefix)) return;
        HomeScreenWidgetsExtension.registerContext(context);
        Log.i(TAG, "ACTION_RECEIVED action=" + action.substring(prefix.length())
            + " widgetId=" + intent.getIntExtra(
                android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID,
                android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID));
        HomeScreenWidgetsExtension.handleWidgetAction(context, action.substring(prefix.length()));
    }
}
