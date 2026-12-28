package org.ungoogled.samsungmusic.widget;

import app.template.extension.HomeScreenWidgetsExtension;

/** Independent 3x3 / 4x3 Vinyl Retro Glass home-screen widget. */
public final class VinylGlassWidgetProvider extends BaseMusicWidgetProvider {
    @Override protected int getWidgetType() {
        return HomeScreenWidgetsExtension.TYPE_VINYL;
    }
}
