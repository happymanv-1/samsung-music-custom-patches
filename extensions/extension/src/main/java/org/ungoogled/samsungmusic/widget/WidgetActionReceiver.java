package org.ungoogled.samsungmusic.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import app.template.extension.HomeScreenWidgetsExtension;

/** Handles only explicit, same-package PendingIntents created by custom widgets. */
public final class WidgetActionReceiver extends BroadcastReceiver {
    private static final String TAG = "HappyManWidgets";

    public static final String EXTRA_WIDGET_ACTION =
        "org.ungoogled.samsungmusic.widget.extra.ACTION";
    public static final String EXTRA_WIDGET_TYPE =
        "org.ungoogled.samsungmusic.widget.extra.TYPE";

    public static final String ACTION_PREVIOUS = "PREVIOUS";
    public static final String ACTION_PLAY_PAUSE = "PLAY_PAUSE";
    public static final String ACTION_NEXT = "NEXT";
    public static final String ACTION_SEEK_BACK = "SEEK_BACK";
    public static final String ACTION_SEEK_FORWARD = "SEEK_FORWARD";
    public static final String ACTION_OPEN_PLAYER = "OPEN_PLAYER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;

        String action = intent.getStringExtra(EXTRA_WIDGET_ACTION);
        if (action == null) {
            // Compatibility with already-pinned widgets created by earlier dev builds.
            String legacy = intent.getAction();
            String prefix = "org.ungoogled.samsungmusic.widget.";
            if (legacy == null || !legacy.startsWith(prefix)) return;
            action = legacy.substring(prefix.length());
            if (action.startsWith("ACTION.")) {
                int separator = action.lastIndexOf('.');
                if (separator >= 0 && separator + 1 < action.length()) {
                    action = action.substring(separator + 1);
                }
            }
        }

        if (!ACTION_PREVIOUS.equals(action)
            && !ACTION_PLAY_PAUSE.equals(action)
            && !ACTION_NEXT.equals(action)
            && !ACTION_SEEK_BACK.equals(action)
            && !ACTION_SEEK_FORWARD.equals(action)
            && !ACTION_OPEN_PLAYER.equals(action)) {
            Log.w(TAG, "Ignoring unknown widget action=" + action);
            return;
        }

        int widgetId = intent.getIntExtra(
            android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID,
            android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID);
        int widgetType = intent.getIntExtra(EXTRA_WIDGET_TYPE, 0);
        Log.i(TAG, "ACTION_RECEIVED action=" + action
            + " widgetId=" + widgetId + " widgetType=" + widgetType);

        // Do not run preview/settings initialization before dispatching a user tap.
        // handleWidgetAction reconnects to the media session or uses the system media-key path.
        HomeScreenWidgetsExtension.handleWidgetAction(
            context.getApplicationContext(), action);
    }
}
