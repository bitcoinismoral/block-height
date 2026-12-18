package app.blockheight;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.RemoteViews;

import java.text.DateFormat;
import java.util.Date;

/** Card widget (height + "mined X ago"). Also renders the glance widget. */
public class HeightWidget extends AppWidgetProvider {

    @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        updateAll(ctx);
    }

    // ----- glance widget appearance (set in Settings) -----
    public static final int DEFAULT_GLANCE_SP = 24;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }
    public static int glanceSize(Context c) { return sp(c).getInt("g_size", DEFAULT_GLANCE_SP); }
    public static boolean glanceCenter(Context c) { return sp(c).getBoolean("g_center", false); }
    public static boolean glanceOrange(Context c) { return sp(c).getBoolean("g_orange", false); }
    public static void setGlance(Context c, int size, boolean center, boolean orange) {
        sp(c).edit().putInt("g_size", size).putBoolean("g_center", center).putBoolean("g_orange", orange).apply();
    }

    public static boolean hasWidget(Context c, Class<?> cls) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, cls)).length > 0;
    }

    /** Asks the launcher to place a widget (the launcher shows its own "Add to home screen" prompt). */
    public static boolean requestPin(Context c, Class<?> cls) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        if (!mgr.isRequestPinAppWidgetSupported()) return false;
        return mgr.requestPinAppWidget(new ComponentName(c, cls), null, null);
    }

    public static void updateAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        TipState.load(ctx);
        PendingIntent open = PendingIntent.getActivity(ctx, 0,
                new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        long chronoBase = SystemClock.elapsedRealtime()
                - (System.currentTimeMillis() - TipState.blockTime * 1000);

        ComponentName card = new ComponentName(ctx, HeightWidget.class);
        if (mgr.getAppWidgetIds(card).length > 0) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget);
            rv.setTextViewText(R.id.w_height, TipState.formatHeight(TipState.height));
            if (TipState.blockTime > 0) {
                rv.setChronometer(R.id.w_age, chronoBase, "mined %s ago", true);
                rv.setViewVisibility(R.id.w_age, View.VISIBLE);
            } else {
                rv.setViewVisibility(R.id.w_age, View.GONE);
            }
            rv.setTextViewText(R.id.w_foot, footer(ctx));
            rv.setOnClickPendingIntent(R.id.w_root, open);
            mgr.updateAppWidget(card, rv);
        }

        ComponentName glance = new ComponentName(ctx, GlanceWidget.class);
        if (mgr.getAppWidgetIds(glance).length > 0) {
            int size = glanceSize(ctx);
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_glance);
            rv.setTextViewText(R.id.g_height, TipState.formatHeight(TipState.height));
            rv.setTextViewTextSize(R.id.g_height, TypedValue.COMPLEX_UNIT_SP, size);
            rv.setTextColor(R.id.g_height, glanceOrange(ctx) ? 0xFFF7931A : 0xFFFFFFFF);
            rv.setTextViewTextSize(R.id.g_age, TypedValue.COMPLEX_UNIT_SP, Math.max(12, Math.round(size * 0.55f)));
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setViewLayoutWidth(R.id.g_icon, size, TypedValue.COMPLEX_UNIT_SP);
                rv.setViewLayoutHeight(R.id.g_icon, size, TypedValue.COMPLEX_UNIT_SP);
            }
            rv.setInt(R.id.g_root, "setGravity",
                    Gravity.CENTER_VERTICAL | (glanceCenter(ctx) ? Gravity.CENTER_HORIZONTAL : Gravity.START));
            if (TipState.blockTime > 0) {
                rv.setChronometer(R.id.g_age, chronoBase, "· %s ago", true);
                rv.setViewVisibility(R.id.g_age, View.VISIBLE);
            } else {
                rv.setViewVisibility(R.id.g_age, View.GONE);
            }
            rv.setOnClickPendingIntent(R.id.g_root, open);
            mgr.updateAppWidget(glance, rv);
        }
    }

    private static String footer(Context ctx) {
        if (TipState.updatedAt == 0) return "Tap to connect";
        long age = System.currentTimeMillis() - TipState.updatedAt;
        boolean liveRunning = BlockService.liveEnabled(ctx) && age < 15 * 60_000L && !TipState.error;
        return liveRunning ? "● live"
                : "checked " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(TipState.updatedAt));
    }
}
