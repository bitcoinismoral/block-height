package org.torproject.jni;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/**
 * Compile-time stub only (never packaged). tor-android 0.4.9.x ships Java 24
 * bytecode that JDK 17's javac can't read; the real class is dexed from the AAR.
 * Constants must match org.torproject.jni.TorService exactly (they get inlined).
 */
public class TorService extends Service {
    public static final String ACTION_STATUS = "org.torproject.android.intent.action.STATUS";
    public static final String EXTRA_STATUS = "org.torproject.android.intent.extra.STATUS";
    public static final String STATUS_OFF = "OFF";
    public static final String STATUS_ON = "ON";
    public static final String STATUS_STARTING = "STARTING";
    public static final String STATUS_STOPPING = "STOPPING";

    public class LocalBinder extends Binder {
        public TorService getService() { throw new RuntimeException("stub"); }
    }

    @Override public IBinder onBind(Intent intent) { throw new RuntimeException("stub"); }
    public int getSocksPort() { throw new RuntimeException("stub"); }
    public String getInfo(String key) { throw new RuntimeException("stub"); }
}
