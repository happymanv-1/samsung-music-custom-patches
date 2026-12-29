package org.ungoogled.samsungmusic.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import app.template.extension.HomeScreenWidgetsExtension;

abstract class BaseMusicWidgetProvider extends AppWidgetProvider {
    private static final String TAG = "HappyManWidgets";
    protected abstract int getWidgetType();

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        HomeScreenWidgetsExtension.registerContext(context);
        Log.i(TAG, "PROVIDER_ON_UPDATE type=" + getWidgetType() + " count="
            + (ids == null ? 0 : ids.length));
        HomeScreenWidgetsExtension.updateAll(context);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
        int appWidgetId, Bundle newOptions) {
        HomeScreenWidgetsExtension.registerContext(context);
        Log.i(TAG, "PROVIDER_OPTIONS_CHANGED type=" + getWidgetType()
            + " id=" + appWidgetId + " options=" + newOptions);
        HomeScreenWidgetsExtension.updateOne(context, manager, appWidgetId, getWidgetType());
    }

    @Override
    public void onEnabled(Context context) {
        HomeScreenWidgetsExtension.registerContext(context);
        Log.i(TAG, "PROVIDER_ENABLED type=" + getWidgetType());
        HomeScreenWidgetsExtension.updateType(context, getWidgetType());
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        Log.i(TAG, "PROVIDER_DELETED type=" + getWidgetType()
            + " count=" + (appWidgetIds == null ? 0 : appWidgetIds.length));
        HomeScreenWidgetsExtension.updateAll(context);
    }

    @Override
    public void onRestored(Context context, int[] oldWidgetIds, int[] newWidgetIds) {
        HomeScreenWidgetsExtension.registerContext(context);
        Log.i(TAG, "PROVIDER_RESTORED type=" + getWidgetType()
            + " count=" + (newWidgetIds == null ? 0 : newWidgetIds.length));
        HomeScreenWidgetsExtension.updateAll(context);
    }
}
