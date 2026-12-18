package app.blockheight.wear;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small screen: the height, when it was mined, when the phone last answered, and a Refresh button. */
public class MainActivity extends Activity {
    private TextView heightView, detailView;
    private Button refresh;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView label = new TextView(this);
        label.setText("BITCOIN BLOCK");
        label.setTextSize(12);
        label.setTextColor(0xFFF7931A);
        label.setGravity(Gravity.CENTER);

        heightView = new TextView(this);
        heightView.setTextSize(30);
        heightView.setTypeface(Typeface.DEFAULT_BOLD);
        heightView.setGravity(Gravity.CENTER);

        detailView = new TextView(this);
        detailView.setTextSize(12);
        detailView.setGravity(Gravity.CENTER);

        refresh = new Button(this);
        refresh.setText("Refresh");
        refresh.setOnClickListener(v -> fetch(true));

        root.addView(label);
        root.addView(heightView);
        root.addView(detailView);
        root.addView(refresh);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        show();
        if (!Fetcher.hasPermission(this)) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        } else {
            fetch(false);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (Fetcher.hasPermission(this)) fetch(true); else show();
    }

    private void fetch(boolean force) {
        refresh.setEnabled(false);
        detailView.setText("Asking your phone…");
        Fetcher.fetchAsync(this, force, (ok, changed) -> runOnUiThread(() -> {
            refresh.setEnabled(true);
            show();
        }));
    }

    private void show() {
        SharedPreferences p = Fetcher.prefs(this);
        int h = p.getInt("h", -1);
        long t = p.getLong("t", 0), synced = p.getLong("synced", 0);
        heightView.setText(Fetcher.format(h));
        StringBuilder sb = new StringBuilder();
        long now = System.currentTimeMillis();
        if (t > 0) sb.append("mined ").append(DateUtils.getRelativeTimeSpanString(t * 1000, now, DateUtils.MINUTE_IN_MILLIS));
        if (synced > 0) sb.append(sb.length() > 0 ? "\n" : "").append("from phone ")
                .append(DateUtils.getRelativeTimeSpanString(synced, now, DateUtils.MINUTE_IN_MILLIS));
        String status = p.getString("status", "");
        if (!status.isEmpty()) sb.append(sb.length() > 0 ? "\n" : "").append(status);
        if (!Fetcher.hasPermission(this)) sb.append(sb.length() > 0 ? "\n" : "").append("Allow Bluetooth to reach your phone");
        detailView.setText(sb.length() > 0 ? sb : "Waiting for your phone");
    }
}
