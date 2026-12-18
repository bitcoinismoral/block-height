package app.blockheight;

import android.content.Context;
import android.content.SharedPreferences;

/** Server settings + persistence. */
public final class ServerConfig {
    public static final String DEFAULT_HOST = "electrum.blockstream.info";
    public static final int DEFAULT_PORT = 50002;

    public final String host;
    public final int port;
    public final boolean ssl;
    public final boolean useTor;

    public ServerConfig(String host, int port, boolean ssl, boolean useTor) {
        this.host = host;
        this.port = port;
        this.ssl = ssl;
        this.useTor = useTor;
    }

    public boolean isOnion() { return host.toLowerCase().endsWith(".onion"); }

    /** .onion addresses always go through Tor regardless of the toggle. */
    public boolean viaTor() { return useTor || isOnion(); }

    public String key() { return host + ":" + port; }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    public static ServerConfig load(Context c) {
        SharedPreferences p = sp(c);
        return new ServerConfig(
                p.getString("host", DEFAULT_HOST),
                p.getInt("port", DEFAULT_PORT),
                p.getBoolean("ssl", true),
                p.getBoolean("tor", true));
    }

    public void save(Context c) {
        sp(c).edit()
                .putString("host", host)
                .putInt("port", port)
                .putBoolean("ssl", ssl)
                .putBoolean("tor", useTor)
                .apply();
    }

    /** host:port -> SHA-256 fingerprint of a trusted-on-first-use certificate. */
    public static SharedPreferences pins(Context c) {
        return c.getSharedPreferences("pins", Context.MODE_PRIVATE);
    }
}
