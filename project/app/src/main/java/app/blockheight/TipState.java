package app.blockheight;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Latest chain tip + connection status, shared by the service, the app screen and the widget. Main thread only. */
public final class TipState {
    public interface Observer { void changed(); }

    public static int height = -1;
    public static long blockTime;      // seconds since epoch (from block header)
    public static long updatedAt;      // millis, when we last heard from the server
    public static String status = "";
    public static boolean error;
    public static String server = "";

    private static boolean loaded;
    private static final List<Observer> observers = new ArrayList<>();

    private TipState() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("tip", Context.MODE_PRIVATE);
    }

    public static void load(Context c) {
        if (loaded) return;
        SharedPreferences p = sp(c);
        height = p.getInt("h", -1);
        blockTime = p.getLong("t", 0);
        updatedAt = p.getLong("u", 0);
        server = p.getString("s", "");
        loaded = true;
    }

    public static void setTip(Context c, int h, long t, String srv) {
        load(c);
        height = h;
        blockTime = t;
        updatedAt = System.currentTimeMillis();
        server = srv;
        status = "Connected · live";
        error = false;
        sp(c).edit().putInt("h", h).putLong("t", t).putLong("u", updatedAt).putString("s", srv).apply();
        fire();
    }

    public static void setStatus(Context c, String msg, boolean isError) {
        load(c);
        status = msg;
        error = isError;
        fire();
    }

    public static void observe(Observer o) { observers.add(o); }
    public static void unobserve(Observer o) { observers.remove(o); }

    private static void fire() {
        for (Observer o : new ArrayList<>(observers)) o.changed();
    }

    public static String formatHeight(int h) {
        return h >= 0 ? String.format(Locale.US, "%,d", h) : "—";
    }
}
