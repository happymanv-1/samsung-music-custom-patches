package org.ungoogled.samsungmusic.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import app.template.extension.HomeScreenWidgetsExtension;

/** Handles only explicit PendingIntents created by the custom widget RemoteViews. */
public final class WidgetActionReceiver extends BroadcastReceiver {
    public static final String ACTION_PREVIOUS = "PREVIOUS";
    public static final String ACTION_PLAY_PAUSE = "PLAY_PAUSE";
    public static final String ACTION_NEXT = "NEXT";
    public static final String ACTION_OPEN_PLAYER = "OPEN_PLAYER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        HomeScreenWidgetsExtension.registerContext(context);
        String action = intent.getAction();
        if (action == null) return;
        String prefix = "org.ungoogled.samsungmusic.widget.";
        if (!action.startsWith(prefix)) return;
        HomeScreenWidgetsExtension.handleWidgetAction(context, action.substring(prefix.length()));
    }
}
