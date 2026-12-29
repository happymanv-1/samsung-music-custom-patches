package org.ungoogled.samsungmusic.widget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;

import app.template.extension.HomeScreenWidgetsExtension;

/**
 * Minimal launcher-compatible configuration completion activity.
 * Individual appearance settings live in Happy Man Settings -> Home Screen Widgets.
 */
public final class HomeWidgetConfigureActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        HomeScreenWidgetsExtension.registerContext(getApplicationContext());

        int widgetId = getIntent() == null ? AppWidgetManager.INVALID_APPWIDGET_ID
            : getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID);
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }

        Intent result = new Intent();
        result.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        setResult(Activity.RESULT_OK, result);
        finish();
    }
}
