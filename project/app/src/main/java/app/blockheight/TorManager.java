package app.blockheight;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.IBinder;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.torproject.jni.TorService;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs the embedded Tor daemon (tor-android) and hands out its SOCKS port. */
public final class TorManager {
    public interface Progress { void update(String msg); }

    private static final Object lock = new Object();
    private static volatile TorService service;
    private static volatile String status = TorService.STATUS_OFF;
    private static boolean bound;

    private static final Pattern PROGRESS = Pattern.compile("PROGRESS=(\\d+)");
    private static final Pattern SUMMARY = Pattern.compile("SUMMARY=\"([^\"]*)\"");

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((TorService.LocalBinder) binder).getService();
            synchronized (lock) { lock.notifyAll(); }
        }
        @Override public void onServiceDisconnected(ComponentName name) { service = null; }
    };

    private static final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String s = intent.getStringExtra(TorService.EXTRA_STATUS);
            if (s == null) return;
            status = s;
            synchronized (lock) { lock.notifyAll(); }
        }
    };

    private TorManager() {}

    public static void start(Context ctx) {
        synchronized (lock) {
            if (bound) return;
            Context app = ctx.getApplicationContext();
            LocalBroadcastManager.getInstance(app)
                    .registerReceiver(receiver, new IntentFilter(TorService.ACTION_STATUS));
            app.bindService(new Intent(app, TorService.class), conn, Context.BIND_AUTO_CREATE);
            bound = true;
        }
    }

    public static void stop(Context ctx) {
        synchronized (lock) {
            if (!bound) return;
            Context app = ctx.getApplicationContext();
            try { app.unbindService(conn); } catch (Exception ignored) {}
            LocalBroadcastManager.getInstance(app).unregisterReceiver(receiver);
            bound = false;
            service = null;
            status = TorService.STATUS_OFF;
        }
    }

    /** Blocks the calling background thread until Tor has a circuit; returns the SOCKS port. */
    public static int awaitSocksPort(Context ctx, long timeoutMs, Progress progress)
            throws IOException, InterruptedException {
        start(ctx);
        long deadline = System.currentTimeMillis() + timeoutMs;
        String last = "";
        while (true) {
            if (Thread.interrupted()) throw new InterruptedException();
            TorService s = service;
            String phase = null;
            if (s != null) {
                try { phase = s.getInfo("status/bootstrap-phase"); } catch (Exception ignored) {}
            }
            Integer pct = null;
            String summary = null;
            if (phase != null) {
                Matcher m = PROGRESS.matcher(phase);
                if (m.find()) pct = Integer.parseInt(m.group(1));
                Matcher m2 = SUMMARY.matcher(phase);
                if (m2.find()) summary = m2.group(1);
            }
            if (s != null && (TorService.STATUS_ON.equals(status) || (pct != null && pct == 100))) {
                int port = s.getSocksPort();
                if (port > 0) return port;
            }
            String msg = pct != null
                    ? "Tor bootstrapping " + pct + "%" + (summary != null ? " – " + summary : "")
                    : "Starting Tor…";
            if (!msg.equals(last)) { progress.update(msg); last = msg; }
            if (System.currentTimeMillis() > deadline)
                throw new IOException("Tor did not connect within " + (timeoutMs / 1000) + "s");
            synchronized (lock) { lock.wait(1000); }
        }
    }
}
