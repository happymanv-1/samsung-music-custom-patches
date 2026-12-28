package org.ungoogled.samsungmusic.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

import app.template.extension.HomeScreenWidgetsExtension;

abstract class BaseMusicWidgetProvider extends AppWidgetProvider {
    protected abstract int getWidgetType();

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        HomeScreenWidgetsExtension.registerContext(context);
        HomeScreenWidgetsExtension.updateAll(context);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
        int appWidgetId, Bundle newOptions) {
        HomeScreenWidgetsExtension.registerContext(context);
        HomeScreenWidgetsExtension.updateOne(context, manager, appWidgetId, getWidgetType());
    }

    @Override
    public void onEnabled(Context context) {
        HomeScreenWidgetsExtension.registerContext(context);
        HomeScreenWidgetsExtension.updateType(context, getWidgetType());
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        HomeScreenWidgetsExtension.updateAll(context);
    }
}
