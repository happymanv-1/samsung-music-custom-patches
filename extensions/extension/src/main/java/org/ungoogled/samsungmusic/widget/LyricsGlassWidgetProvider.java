package org.ungoogled.samsungmusic.widget;

import app.template.extension.HomeScreenWidgetsExtension;

/** Independent 4x3 / 4x4 synchronized Lyrics Glass home-screen widget. */
public final class LyricsGlassWidgetProvider extends BaseMusicWidgetProvider {
    @Override protected int getWidgetType() {
        return HomeScreenWidgetsExtension.TYPE_LYRICS;
    }
}
