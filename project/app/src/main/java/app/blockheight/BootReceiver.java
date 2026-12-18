package app.blockheight;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the live status-bar display after a reboot or an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            HeightWidget.updateAll(ctx);
            if (BlockService.liveEnabled(ctx)) {
                try { BlockService.start(ctx); } catch (Exception ignored) {}
            }
        }
    }
}
