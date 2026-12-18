package app.blockheight;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import java.text.DateFormat;
import java.util.Date;

/**
 * Owns the Electrum connection (and Tor). In "live" mode it runs as a foreground
 * service whose notification shows the height in the status bar and on the lock screen.
 */
public class BlockService extends Service implements ElectrumClient.Listener, TipState.Observer {
    private static final String CHANNEL = "live_height";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_RECONNECT = "app.blockheight.RECONNECT";
    private static final String ACTION_CHECK = "app.blockheight.CHECK";
    private static final long INITIAL_BACKOFF = 3_000L;
    private static final long MAX_BACKOFF = 30_000L;
    private static final long SILENT_MS = 100_000L;        // no reply for this long => connection is dead
    private static final long HUNG_MS = 5 * 60_000L;       // worker made no progress for this long => restart
    private static final long WATCHDOG_MS = 10 * 60_000L;  // wake-up check interval (works in Doze)

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Thread worker;
    private volatile ElectrumClient client;
    private volatile long backoffMs = INITIAL_BACKOFF;
    private volatile long lastAlive;
    private volatile long workerStartedAt;
    private volatile int failures;
    private ConnectivityManager.NetworkCallback netCallback;
    private Network currentNetwork;
    private boolean live;
    private BroadcastReceiver wakeReceiver;
    private int iconHeight = Integer.MIN_VALUE;
    private Icon icon;

    // ---------- control from the rest of the app ----------

    public static boolean liveEnabled(Context c) {
        return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("live", true);
    }

    public static boolean fullIcon(Context c) {
        return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("full_icon", false);
    }

    public static void setFullIcon(Context c, boolean on) {
        c.getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("full_icon", on).apply();
    }

    public static void setLiveEnabled(Context c, boolean on) {
        c.getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("live", on).apply();
    }

    /** Call from the foreground (activity) or from boot. */
    public static void start(Context c) {
        Intent i = new Intent(c, BlockService.class);
        if (liveEnabled(c)) c.startForegroundService(i); else c.startService(i);
    }

    public static void reconnect(Context c) {
        Intent i = new Intent(c, BlockService.class).setAction(ACTION_RECONNECT);
        if (liveEnabled(c)) c.startForegroundService(i); else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, BlockService.class));
    }

    // ---------- lifecycle ----------

    @Override public void onCreate() {
        super.onCreate();
        TipState.load(this);
        createChannel();
        TipState.observe(this);
        WatchRelay.start(this);
        // Refresh right away when the phone wakes up if the data might be stale.
        wakeReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (connectionLooksDead() || TipState.error) startWorker();
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(wakeReceiver, f);

        // Reconnect immediately when the phone switches network (Wi-Fi <-> mobile, network comes back).
        netCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                ui.post(() -> {
                    boolean changed = currentNetwork != null && !currentNetwork.equals(n);
                    boolean wasDown = currentNetwork == null && worker != null && TipState.error;
                    currentNetwork = n;
                    if (changed || wasDown) {
                        TipState.setStatus(BlockService.this, "Network changed · reconnecting…", false);
                        startWorker();
                    }
                });
            }
            @Override public void onLost(Network n) {
                ui.post(() -> {
                    if (n.equals(currentNetwork)) currentNetwork = null;
                    TipState.setStatus(BlockService.this, "No network · will reconnect automatically", true);
                });
            }
        };
        try {
            getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(netCallback);
        } catch (Exception ignored) {}
    }

    private boolean connectionLooksDead() {
        long now = System.currentTimeMillis();
        return worker == null || now - Math.max(lastAlive, workerStartedAt) > SILENT_MS;
    }

    private void scheduleWatchdog() {
        AlarmManager am = getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getService(this, 2,
                new Intent(this, BlockService.class).setAction(ACTION_CHECK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + WATCHDOG_MS, pi);
    }

    private void cancelWatchdog() {
        PendingIntent pi = PendingIntent.getService(this, 2,
                new Intent(this, BlockService.class).setAction(ACTION_CHECK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE);
        if (pi != null) getSystemService(AlarmManager.class).cancel(pi);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        live = liveEnabled(this);
        if (live) {
            try {
                goForeground();
            } catch (Exception e) {
                // e.g. the system restarted us in the background where a foreground start isn't allowed;
                // the app/boot receiver will start us again properly.
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_RECONNECT.equals(action)) {
            startWorker();
        } else if (ACTION_CHECK.equals(action)) {
            long now = System.currentTimeMillis();
            if (worker == null || now - Math.max(lastAlive, workerStartedAt) > HUNG_MS
                    || (TipState.error && now - workerStartedAt > 60_000L)) startWorker();
        } else if (worker == null) {
            startWorker();
        }
        WatchRelay.start(this);   // no-op if already running or not allowed yet
        if (live) scheduleWatchdog();
        return live ? START_STICKY : START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        super.onDestroy();
        stopWorker();
        TipState.unobserve(this);
        try { unregisterReceiver(wakeReceiver); } catch (Exception ignored) {}
        try { getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback); } catch (Exception ignored) {}
        cancelWatchdog();
        WatchRelay.stop();
        TorManager.stop(this);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // ---------- worker ----------

    private void startWorker() {
        stopWorker();
        backoffMs = INITIAL_BACKOFF;
        workerStartedAt = System.currentTimeMillis();
        final ServerConfig cfg = ServerConfig.load(this);
        final Context app = getApplicationContext();
        Thread t = new Thread(() -> {
            Thread me = Thread.currentThread();
            while (!me.isInterrupted()) {
                try {
                    Integer port = null;
                    if (cfg.viaTor()) {
                        port = TorManager.awaitSocksPort(app, 180_000, msg -> onStatus(msg));
                    } else {
                        TorManager.stop(app);
                    }
                    if (me.isInterrupted()) break;
                    ElectrumClient c = new ElectrumClient(cfg.host, cfg.port, cfg.ssl, port,
                            MainActivity.pinStore(app), this);
                    client = c;
                    if (me.isInterrupted()) break;
                    c.run();
                } catch (InterruptedException e) {
                    break;
                } catch (Exception e) {
                    if (me.isInterrupted()) break;
                    long wait = backoffMs;
                    int n = ++failures;
                    String m = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    if (cfg.viaTor() && n % 3 == 0) {
                        // Repeated failures over Tor: restart Tor itself for fresh circuits.
                        TorManager.stop(app);
                        m += " · restarting Tor";
                    }
                    final String msg = "⚠ " + m + " · retrying in " + (wait / 1000) + "s";
                    ui.post(() -> TipState.setStatus(app, msg, true));
                    try { Thread.sleep(wait); } catch (InterruptedException ie) { break; }
                    backoffMs = Math.min(wait * 2, MAX_BACKOFF);
                    workerStartedAt = System.currentTimeMillis();
                }
            }
        }, "electrum-worker");
        t.setDaemon(true);
        worker = t;
        t.start();
    }

    private void stopWorker() {
        Thread w = worker;
        ElectrumClient c = client;
        if (w != null) w.interrupt();
        if (c != null) c.close();
        worker = null;
        client = null;
    }

    @Override public void onStatus(String msg) {
        ui.post(() -> TipState.setStatus(this, msg, false));
    }

    @Override public void onAlive() {
        lastAlive = System.currentTimeMillis();
        failures = 0;
        backoffMs = INITIAL_BACKOFF;
    }

    @Override public void onTip(int height, long blockTime, String server) {
        backoffMs = INITIAL_BACKOFF;
        ui.post(() -> TipState.setTip(this, height, blockTime, server));
    }

    /** TipState changed (main thread): refresh notification + widgets. */
    @Override public void changed() {
        if (live) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(NOTIFICATION_ID, buildNotification());
        }
        HeightWidget.updateAll(this);
    }

    // ---------- notification ----------

    private void goForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Live block height",
                NotificationManager.IMPORTANCE_DEFAULT);   // DEFAULT so the icon shows in the status bar
        ch.setDescription("Shows the current Bitcoin block height in the status bar and on the lock screen");
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent refresh = PendingIntent.getService(this, 1,
                new Intent(this, BlockService.class).setAction(ACTION_RECONNECT),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String text;
        if (TipState.error || TipState.height < 0) {
            text = TipState.status;
        } else {
            String upd = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(TipState.updatedAt));
            ServerConfig cfg = ServerConfig.load(this);
            text = "Live" + (cfg.viaTor() ? " via Tor" : "") + " · checked " + upd;
        }

        RemoteViews small = contentViews(R.layout.notif_small, text);
        RemoteViews big = contentViews(R.layout.notif_big, text);

        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(statusIcon())
                .setContentTitle(TipState.height >= 0 ? "Block " + TipState.formatHeight(TipState.height) : "Block height")
                .setContentText(text)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(small)
                .setCustomBigContentView(big)
                .setShowWhen(false)
                .setColor(0xFFF7931A)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Refresh", refresh).build());
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    /** Large-number layout shown in the shade and right under the clock on the lock screen. */
    private RemoteViews contentViews(int layout, String status) {
        RemoteViews rv = new RemoteViews(getPackageName(), layout);
        rv.setTextViewText(R.id.n_height, TipState.formatHeight(TipState.height));
        rv.setTextViewText(R.id.n_status, status);
        if (TipState.blockTime > 0) {
            long sinceBlockMs = System.currentTimeMillis() - TipState.blockTime * 1000;
            rv.setChronometer(R.id.n_age, SystemClock.elapsedRealtime() - sinceBlockMs, "mined %s ago", true);
            rv.setViewVisibility(R.id.n_age, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.n_age, View.GONE);
        }
        return rv;
    }

    /** Status-bar icon: by default the last 3 digits, as large as fits (e.g. "747"). */
    private Icon statusIcon() {
        int h = TipState.height;
        if (h < 0) return Icon.createWithResource(this, R.drawable.ic_stat);
        boolean full = fullIcon(this);
        int key = full ? -h - 1 : h;
        if (key == iconHeight && icon != null) return icon;
        String s = String.valueOf(h);

        int size = 96;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        if (!full) {
            // One row, last three digits, squeezed horizontally so they can be as tall as possible
            String last = s.length() > 3 ? s.substring(s.length() - 3) : s;
            p.setTextScaleX(0.78f);
            p.setTextSize(100f);
            float w = p.measureText(last);
            Rect r = new Rect();
            p.getTextBounds(last, 0, last.length(), r);
            float scale = Math.min((size - 2) / w, (size - 4) / (float) r.height());
            p.setTextSize(100f * scale);
            p.getTextBounds(last, 0, last.length(), r);
            cv.drawText(last, size / 2f, size / 2f + r.height() / 2f - r.bottom, p);
        } else {
            int split = Math.max(1, s.length() - 3);
            String top = s.substring(0, split), bottom = s.substring(split);
            p.setTextSize(60f);
            float w = Math.max(p.measureText(top), p.measureText(bottom));
            float ts = Math.min(60f * (size - 2) / w, size / 2f * 1.18f);
            p.setTextSize(ts);
            Paint.FontMetrics fm = p.getFontMetrics();
            float capH = -fm.ascent * 0.72f;
            float gap = (size - 2 * capH) / 3f;
            cv.drawText(top, size / 2f, gap + capH, p);
            cv.drawText(bottom, size / 2f, 2 * gap + 2 * capH, p);
        }
        icon = Icon.createWithBitmap(bmp);
        iconHeight = key;
        return icon;
    }
}
