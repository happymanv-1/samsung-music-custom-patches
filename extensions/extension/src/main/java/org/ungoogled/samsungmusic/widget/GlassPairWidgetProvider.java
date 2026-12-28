package org.ungoogled.samsungmusic.widget;

import app.template.extension.HomeScreenWidgetsExtension;

/** Independent 4x1 / 4x2 Samsung Glass Pair home-screen widget. */
public final class GlassPairWidgetProvider extends BaseMusicWidgetProvider {
    @Override protected int getWidgetType() {
        return HomeScreenWidgetsExtension.TYPE_PAIR;
    }
}
