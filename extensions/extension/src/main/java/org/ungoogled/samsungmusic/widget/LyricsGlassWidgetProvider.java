package org.ungoogled.samsungmusic.widget;

import app.template.extension.HomeScreenWidgetsExtension;

/** Independent 4x2 synchronized Lyrics Glass home-screen widget. */
public final class LyricsGlassWidgetProvider extends BaseMusicWidgetProvider {
    @Override protected int getWidgetType() {
        return HomeScreenWidgetsExtension.TYPE_LYRICS;
    }
}
