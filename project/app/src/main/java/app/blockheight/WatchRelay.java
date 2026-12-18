package app.blockheight;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Answers the Block Height watch app over Bluetooth.
 * Uses a secure RFCOMM socket, so only devices already paired with this phone can connect.
 * Nothing is advertised: the watch finds the phone through its existing pairing.
 * Reply (one line): "BH1 <height> <blockTimeSec> <updatedAtMillis>\n"
 */
final class WatchRelay {
    static final UUID SERVICE_UUID = UUID.fromString("6d2f0c1e-3b0a-4c7e-9a52-8f1e2b7c4d10");
    private static Thread thread;
    private static volatile BluetoothServerSocket server;

    private WatchRelay() {}

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 31
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context ctx) {
        if (thread != null || !allowed(ctx)) return;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(() -> loop(app), "watch-relay");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    static synchronized void stop() {
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
        closeServer();
    }

    private static void closeServer() {
        BluetoothServerSocket s = server;
        server = null;
        if (s != null) try { s.close(); } catch (Exception ignored) {}
    }

    private static void loop(Context app) {
        Thread me = Thread.currentThread();
        while (!me.isInterrupted() && thread == me) {
            try {
                BluetoothManager bm = app.getSystemService(BluetoothManager.class);
                BluetoothAdapter a = bm != null ? bm.getAdapter() : null;
                if (a == null || !a.isEnabled()) { Thread.sleep(30_000); continue; }
                server = a.listenUsingRfcommWithServiceRecord("Block Height", SERVICE_UUID);
                while (!me.isInterrupted() && thread == me) {
                    BluetoothSocket s = server.accept();
                    reply(app, s);
                }
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                // Bluetooth turned off, permission revoked, socket closed... wait and retry.
                closeServer();
                try { Thread.sleep(30_000); } catch (InterruptedException ie) { break; }
            }
        }
        closeServer();
    }

    private static void reply(Context app, BluetoothSocket s) {
        try {
            SharedPreferences p = app.getSharedPreferences("tip", Context.MODE_PRIVATE);
            String line = "BH1 " + p.getInt("h", -1) + " " + p.getLong("t", 0) + " " + p.getLong("u", 0) + "\n";
            OutputStream out = s.getOutputStream();
            out.write(line.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(300);   // let the bytes leave before closing
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }
}
