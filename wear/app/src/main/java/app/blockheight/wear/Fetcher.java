package app.blockheight.wear;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Asks the Block Height phone app for the latest tip over Bluetooth (secure RFCOMM to the
 * already-paired phone). The watch itself never goes on the internet.
 */
final class Fetcher {
    static final UUID SERVICE_UUID = UUID.fromString("6d2f0c1e-3b0a-4c7e-9a52-8f1e2b7c4d10");
    private static final long MIN_GAP_MS = 60_000L;
    private static final AtomicBoolean running = new AtomicBoolean();

    interface Done { void done(boolean ok, boolean changed); }

    private Fetcher() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tip", Context.MODE_PRIVATE);
    }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    /** Background fetch. force=false skips it if we synced less than a minute ago. */
    static void fetchAsync(Context ctx, boolean force, Done done) {
        final Context app = ctx.getApplicationContext();
        long last = prefs(app).getLong("tried", 0);
        if ((!force && System.currentTimeMillis() - last < MIN_GAP_MS) || !running.compareAndSet(false, true)) {
            if (done != null) done.done(false, false);
            return;
        }
        new Thread(() -> {
            int before = prefs(app).getInt("h", -1);
            boolean ok = false;
            try { ok = fetch(app); } finally { running.set(false); }
            boolean changed = ok && prefs(app).getInt("h", -1) != before;
            if (changed) {
                ComplicationDataSourceUpdateRequester.create(app, new ComponentName(app, HeightSource.class))
                        .requestUpdateAll();
            }
            if (done != null) done.done(ok, changed);
        }, "bh-fetch").start();
    }

    private static boolean fetch(Context c) {
        SharedPreferences p = prefs(c);
        p.edit().putLong("tried", System.currentTimeMillis()).apply();
        if (!hasPermission(c)) { status(c, "Open the app to allow Bluetooth"); return false; }
        BluetoothManager bm = c.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = bm != null ? bm.getAdapter() : null;
        if (a == null || !a.isEnabled()) { status(c, "Bluetooth is off"); return false; }

        try {
            for (BluetoothDevice d : candidates(a, p.getString("phone", ""))) {
                String line = ask(d);
                if (line == null) continue;
                String[] f = line.trim().split(" ");
                if (f.length < 4 || !"BH1".equals(f[0])) continue;
                int h = Integer.parseInt(f[1]);
                long t = Long.parseLong(f[2]);
                long u = Long.parseLong(f[3]);
                p.edit().putInt("h", h).putLong("t", t).putLong("u", u)
                        .putLong("synced", System.currentTimeMillis())
                        .putString("phone", d.getAddress()).putString("status", "").apply();
                return true;
            }
        } catch (SecurityException e) {
            status(c, "Open the app to allow Bluetooth");
            return false;
        }
        status(c, "Phone not reachable · is Block Height running?");
        return false;
    }

    /** Paired phones first (the last one that answered at the very front), then anything else paired. */
    private static List<BluetoothDevice> candidates(BluetoothAdapter a, String lastGood) {
        List<BluetoothDevice> first = new ArrayList<>(), phones = new ArrayList<>(), rest = new ArrayList<>();
        Set<BluetoothDevice> bonded = a.getBondedDevices();
        if (bonded == null) return rest;
        for (BluetoothDevice d : bonded) {
            BluetoothClass bc = d.getBluetoothClass();
            if (d.getAddress().equals(lastGood)) first.add(d);
            else if (bc != null && bc.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) phones.add(d);
            else rest.add(d);
        }
        first.addAll(phones);
        first.addAll(rest);
        return first;
    }

    /** One short connection: connect, read one line, close. Gives up after 20 s. */
    private static String ask(BluetoothDevice d) {
        BluetoothSocket s = null;
        Thread guard = null;
        try {
            s = d.createRfcommSocketToServiceRecord(SERVICE_UUID);
            final BluetoothSocket sock = s;
            guard = new Thread(() -> {
                try { Thread.sleep(20_000); sock.close(); } catch (Exception ignored) {}
            });
            guard.setDaemon(true);
            guard.start();
            s.connect();
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            return r.readLine();
        } catch (Exception e) {
            return null;
        } finally {
            if (guard != null) guard.interrupt();
            if (s != null) try { s.close(); } catch (Exception ignored) {}
        }
    }

    private static void status(Context c, String msg) {
        prefs(c).edit().putString("status", msg).apply();
    }

    static String format(int h) {
        return h >= 0 ? String.format(Locale.US, "%,d", h) : "—";
    }
}
