package app.blockheight;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** "At a glance"-style widget: transparent line with the height, sized to match the home-screen date. */
public class GlanceWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        HeightWidget.updateAll(ctx);
    }
}
