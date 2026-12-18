package app.blockheight;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;

public class MainActivity extends Activity implements TipState.Observer {
    private TextView heightView, ageView, statusView, serverView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int defaultStatusColor;

    private final Runnable ticker = new Runnable() {
        @Override public void run() { renderAge(); ui.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        heightView = findViewById(R.id.height);
        ageView = findViewById(R.id.age);
        statusView = findViewById(R.id.status);
        serverView = findViewById(R.id.server);
        defaultStatusColor = statusView.getCurrentTextColor();
        TipState.load(this);

        findViewById(R.id.refresh).setOnClickListener(v -> BlockService.reconnect(this));
        findViewById(R.id.settings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        heightView.setOnLongClickListener(v -> {
            if (TipState.height >= 0) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("block height", String.valueOf(TipState.height)));
                Toast.makeText(this, "Copied " + TipState.height, Toast.LENGTH_SHORT).show();
            }
            return true;
        });

    }

    // ---------- first-run setup: one prompt at a time ----------
    private boolean prompting;

    @Override protected void onResume() {
        super.onResume();
        ui.postDelayed(this::nextSetupStep, 600);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        prompting = false;
        BlockService.start(this);   // re-post the notification now that it may be allowed
        ui.postDelayed(this::nextSetupStep, 400);
    }

    private boolean askedOnce(String key) {
        SharedPreferences p = getSharedPreferences("setup", MODE_PRIVATE);
        if (p.getBoolean(key, false)) return true;
        p.edit().putBoolean(key, true).apply();
        return false;
    }

    private void nextSetupStep() {
        if (prompting || isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 33 && BlockService.liveEnabled(this)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !askedOnce("notif")) {
            prompting = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                && !askedOnce("bt_watch")) {
            prompting = true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 2);
            return;
        }
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        if (BlockService.liveEnabled(this) && !pm.isIgnoringBatteryOptimizations(getPackageName())
                && !askedOnce("battery")) {
            prompting = true;
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Stay connected while the phone sleeps")
                    .setMessage("Allow Block Height to run without battery restrictions so it reconnects to your node automatically and the height stays current on your lock screen.")
                    .setPositiveButton("Allow", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:" + getPackageName())));
                        } catch (Exception ignored) {}
                    })
                    .setNegativeButton("Not now", null)
                    .setOnDismissListener(d -> prompting = false)
                    .show();
            return;
        }
        if (!HeightWidget.hasWidget(this, GlanceWidget.class) && !askedOnce("widget")) {
            prompting = true;
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Put the height on your home screen?")
                    .setMessage("Adds a line with the block height that you can place right under the date, at the same size. You can fine-tune the size in Settings.")
                    .setPositiveButton("Add to home screen", (d, w) -> {
                        if (!HeightWidget.requestPin(this, GlanceWidget.class)) {
                            Toast.makeText(this, "Long-press your home screen → Widgets → Block Height", Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton("Not now", null)
                    .setOnDismissListener(d -> prompting = false)
                    .show();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        TipState.observe(this);
        ServerConfig cfg = ServerConfig.load(this);
        serverView.setText(cfg.key() + (cfg.viaTor() ? "  ·  Tor" : "  ·  clearnet"));
        BlockService.start(this);
        render();
        ui.post(ticker);
    }

    @Override protected void onStop() {
        super.onStop();
        TipState.unobserve(this);
        ui.removeCallbacks(ticker);
        // Without live mode, only stay connected while the app is on screen.
        if (!BlockService.liveEnabled(this) && !isChangingConfigurations()) BlockService.stop(this);
    }

    static ElectrumClient.PinStore pinStore(Context c) {
        final SharedPreferences sp = ServerConfig.pins(c);
        return new ElectrumClient.PinStore() {
            @Override public String get(String key) { return sp.getString(key, null); }
            @Override public void put(String key, String fp) { sp.edit().putString(key, fp).apply(); }
        };
    }

    @Override public void changed() { render(); }

    private void render() {
        heightView.setText(TipState.formatHeight(TipState.height));
        statusView.setText(TipState.status.isEmpty() ? "Starting…" : TipState.status);
        statusView.setTextColor(TipState.error ? Color.rgb(0xE5, 0x48, 0x4D) : defaultStatusColor);
        renderAge();
    }

    private void renderAge() {
        if (TipState.height < 0 || TipState.blockTime == 0L) { ageView.setText(""); return; }
        long secs = Math.max(0, System.currentTimeMillis() / 1000 - TipState.blockTime);
        String ago;
        if (secs < 60) ago = "just now";
        else if (secs < 3600) ago = (secs / 60) + " min ago";
        else ago = (secs / 3600) + " h " + ((secs % 3600) / 60) + " min ago";
        String upd = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date(TipState.updatedAt));
        ageView.setText("Block mined " + ago + "\nChecked " + upd);
    }
}
