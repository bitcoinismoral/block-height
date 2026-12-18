package app.blockheight;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {
    private EditText host, port;
    private CheckBox ssl, tor, live, fullIcon;
    private TextView pinInfo;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_settings);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        host = findViewById(R.id.host);
        port = findViewById(R.id.port);
        ssl = findViewById(R.id.ssl);
        tor = findViewById(R.id.tor);
        live = findViewById(R.id.live);
        live.setChecked(BlockService.liveEnabled(this));
        fullIcon = findViewById(R.id.full_icon);
        fullIcon.setChecked(BlockService.fullIcon(this));
        pinInfo = findViewById(R.id.pin_info);

        ServerConfig cfg = ServerConfig.load(this);
        host.setText(cfg.host);
        port.setText(String.valueOf(cfg.port));
        ssl.setChecked(cfg.ssl);
        tor.setChecked(cfg.useTor);
        renderPin();

        TextWatcher w = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { renderPin(); }
        };
        host.addTextChangedListener(w);
        port.addTextChangedListener(w);

        findViewById(R.id.save).setOnClickListener(v -> save());
        setupWidgetControls();
        findViewById(R.id.battery).setOnClickListener(v -> {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Toast.makeText(this, "Already unrestricted", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        findViewById(R.id.reset_pin).setOnClickListener(v -> {
            ServerConfig.pins(this).edit().remove(currentKey()).apply();
            renderPin();
            Toast.makeText(this, "Pin cleared", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.use_default).setOnClickListener(v -> {
            host.setText(ServerConfig.DEFAULT_HOST);
            port.setText(String.valueOf(ServerConfig.DEFAULT_PORT));
            ssl.setChecked(true);
        });
    }

    /** Accepts "host", "host:port", or Electrum-style "host:port:s" / "host:port:t". */
    private String[] parseHost() {
        String raw = host.getText().toString().trim();
        for (String p : new String[]{"tcp://", "ssl://", "http://", "https://"})
            if (raw.startsWith(p)) raw = raw.substring(p.length());
        if (raw.endsWith("/")) raw = raw.substring(0, raw.length() - 1);
        String[] parts = raw.split(":");
        return new String[]{
                parts[0],
                parts.length > 1 ? parts[1] : null,
                parts.length > 2 ? parts[2] : null};
    }

    private String currentKey() {
        String[] p = parseHost();
        return p[0] + ":" + (p[1] != null ? p[1] : port.getText().toString().trim());
    }

    private void renderPin() {
        String pin = ServerConfig.pins(this).getString(currentKey(), null);
        if (pin == null) {
            pinInfo.setText("No pinned certificate for this server.");
        } else {
            StringBuilder sb = new StringBuilder("Pinned certificate (SHA-256):\n");
            for (int i = 0; i < pin.length(); i += 4) {
                sb.append(pin, i, Math.min(i + 4, pin.length())).append(' ');
            }
            pinInfo.setText(sb.toString().trim());
        }
    }

    private void save() {
        String[] p = parseHost();
        int portNum;
        try {
            portNum = Integer.parseInt(p[1] != null ? p[1] : port.getText().toString().trim());
        } catch (NumberFormatException e) {
            portNum = -1;
        }
        if (p[0].isEmpty() || portNum < 1 || portNum > 65535) {
            Toast.makeText(this, "Enter a valid host and port", Toast.LENGTH_LONG).show();
            return;
        }
        boolean useSsl = "s".equals(p[2]) || (!"t".equals(p[2]) && ssl.isChecked());
        new ServerConfig(p[0], portNum, useSsl, tor.isChecked()).save(this);
        boolean wasLive = BlockService.liveEnabled(this);
        BlockService.setLiveEnabled(this, live.isChecked());
        BlockService.setFullIcon(this, fullIcon.isChecked());
        if (wasLive && !live.isChecked()) BlockService.stop(this);   // removes the notification
        else BlockService.reconnect(this);                           // apply the new server now
        HeightWidget.updateAll(this);
        finish();
    }

    private void setupWidgetControls() {
        final android.widget.SeekBar size = findViewById(R.id.g_size);
        final TextView label = findViewById(R.id.g_size_label);
        final CheckBox center = findViewById(R.id.g_center);
        final CheckBox orange = findViewById(R.id.g_orange);
        final int min = 12;
        size.setProgress(HeightWidget.glanceSize(this) - min);
        center.setChecked(HeightWidget.glanceCenter(this));
        orange.setChecked(HeightWidget.glanceOrange(this));
        label.setText("Text size: " + HeightWidget.glanceSize(this) + " sp (date on most Pixels ≈ 22–28)");
        Runnable apply = () -> {
            int sp = min + size.getProgress();
            label.setText("Text size: " + sp + " sp (date on most Pixels ≈ 22–28)");
            HeightWidget.setGlance(this, sp, center.isChecked(), orange.isChecked());
            HeightWidget.updateAll(this);
        };
        size.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) { if (user) apply.run(); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        center.setOnCheckedChangeListener((b, c) -> apply.run());
        orange.setOnCheckedChangeListener((b, c) -> apply.run());
        findViewById(R.id.add_glance).setOnClickListener(v -> pin(GlanceWidget.class));
        findViewById(R.id.add_card).setOnClickListener(v -> pin(HeightWidget.class));
    }

    private void pin(Class<?> cls) {
        if (!HeightWidget.requestPin(this, cls)) {
            Toast.makeText(this, "Long-press your home screen → Widgets → Block Height", Toast.LENGTH_LONG).show();
        }
    }

    @Override public boolean onNavigateUp() { finish(); return true; }
}
