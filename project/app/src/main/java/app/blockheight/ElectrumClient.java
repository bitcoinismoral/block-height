package app.blockheight;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Minimal Electrum protocol client: subscribes to block headers and reports
 * every new chain tip until the connection drops or {@link #close()} is called.
 */
public final class ElectrumClient {
    public interface Listener {
        void onStatus(String msg);
        void onTip(int height, long blockTime, String server);
        /** Any message received from the server (including ping replies). */
        default void onAlive() {}
    }

    /** Storage for trust-on-first-use certificate pins (host:port -> sha256). */
    public interface PinStore {
        String get(String key);
        void put(String key, String fingerprint);
    }

    private final String host;
    private final int port;
    private final boolean ssl;
    private final Integer socksPort;   // null = direct connection
    private final PinStore pins;
    private final Listener listener;
    private volatile Socket socket;
    private int nextId = 0;

    public ElectrumClient(String host, int port, boolean ssl, Integer socksPort,
                          PinStore pins, Listener listener) {
        this.host = host;
        this.port = port;
        this.ssl = ssl;
        this.socksPort = socksPort;
        this.pins = pins;
        this.listener = listener;
    }

    private String key() { return host + ":" + port; }

    public void close() {
        Socket s = socket;
        if (s != null) try { s.close(); } catch (Exception ignored) {}
    }

    /** Blocks; only returns by throwing. */
    public void run() throws IOException, JSONException {
        boolean viaTor = socksPort != null;
        Socket raw = viaTor
                ? new Socket(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", socksPort)))
                : new Socket();
        socket = raw;
        listener.onStatus("Connecting to " + key() + (viaTor ? " via Tor…" : "…"));
        // Unresolved address => hostname is resolved by Tor (required for .onion, avoids DNS leaks)
        InetSocketAddress addr = viaTor
                ? InetSocketAddress.createUnresolved(host, port)
                : new InetSocketAddress(host, port);
        raw.connect(addr, viaTor ? 120_000 : 20_000);

        Socket s = ssl ? wrapTls(raw) : raw;
        socket = s;
        s.setSoTimeout(45_000);   // ping after 45 s of silence, give up after 90 s
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));

        int verId = send(out, "server.version", new JSONArray().put("BlockHeight 1.0").put("1.4"));
        int subId = send(out, "blockchain.headers.subscribe", new JSONArray());
        String serverName = key();
        int idle = 0;
        while (true) {
            String line;
            try {
                line = in.readLine();
            } catch (SocketTimeoutException e) {
                if (++idle >= 2) throw new IOException("Server not responding");
                send(out, "server.ping", new JSONArray());
                continue;
            }
            if (line == null) throw new IOException("Server closed the connection");
            idle = 0;
            listener.onAlive();
            if (line.trim().isEmpty()) continue;
            JSONObject msg = new JSONObject(line);
            int id = (msg.has("id") && !msg.isNull("id")) ? msg.optInt("id", -1) : -1;
            if (msg.has("error") && !msg.isNull("error") && (id == verId || id == subId))
                throw new IOException("Server error: " + msg.get("error"));
            if (id == verId) {
                JSONArray r = msg.optJSONArray("result");
                String v = r != null ? r.optString(0, "") : "";
                if (!v.isEmpty()) serverName = key() + " (" + v + ")";
            } else if (id == subId) {
                handleHeader(msg.getJSONObject("result"), serverName);
            } else if ("blockchain.headers.subscribe".equals(msg.optString("method"))) {
                handleHeader(msg.getJSONArray("params").getJSONObject(0), serverName);
            }
        }
    }

    private int send(BufferedWriter out, String method, JSONArray params) throws IOException, JSONException {
        int id = nextId++;
        JSONObject req = new JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("method", method).put("params", params);
        out.write(req.toString());
        out.write("\n");
        out.flush();
        return id;
    }

    private void handleHeader(JSONObject h, String server) throws JSONException {
        int height = h.getInt("height");
        listener.onTip(height, headerTime(h.optString("hex", "")), server);
    }

    /** Block header: version(4) prev(32) merkle(32) time(4, little-endian) bits(4) nonce(4). */
    static long headerTime(String hex) {
        if (hex.length() < 160) return 0;
        long t = 0;
        for (int i = 3; i >= 0; i--) {
            t = (t << 8) | Long.parseLong(hex.substring(136 + i * 2, 138 + i * 2), 16);
        }
        return t;
    }

    private SSLSocket wrapTls(Socket raw) throws IOException {
        TofuTrustManager tm;
        SSLSocket s;
        try {
            tm = new TofuTrustManager();
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, null);
            s = (SSLSocket) ctx.getSocketFactory().createSocket(raw, host, port, true);
        } catch (Exception e) {
            throw new IOException("TLS setup failed: " + e.getMessage(), e);
        }
        s.startHandshake();
        boolean hostOk = HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession());
        if (!(tm.systemTrusted && hostOk)) {
            // Self-signed (typical for personal nodes): trust on first use, then pin.
            try {
                X509Certificate leaf = (X509Certificate) s.getSession().getPeerCertificates()[0];
                checkPin(sha256(leaf.getEncoded()));
            } catch (IOException e) {
                s.close();
                throw e;
            } catch (Exception e) {
                s.close();
                throw new IOException(e.getMessage(), e);
            }
        }
        return s;
    }

    private void checkPin(String fp) throws IOException {
        String pinned = pins.get(key());
        if (pinned == null) {
            pins.put(key(), fp);
            listener.onStatus("Pinned server certificate " + fp.substring(0, 16) + "…");
        } else if (!pinned.equals(fp)) {
            throw new IOException("Server certificate CHANGED (pinned " + pinned.substring(0, 16)
                    + "…, got " + fp.substring(0, 16) + "…). If expected, reset the pin in Settings.");
        }
    }

    static String sha256(byte[] b) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Records whether the system CAs trust the chain; untrusted chains are pinned after the handshake. */
    private static final class TofuTrustManager implements X509TrustManager {
        private final X509TrustManager system;
        volatile boolean systemTrusted;

        TofuTrustManager() throws Exception {
            TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            f.init((KeyStore) null);
            X509TrustManager found = null;
            for (TrustManager t : f.getTrustManagers())
                if (t instanceof X509TrustManager) { found = (X509TrustManager) t; break; }
            system = found;
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {
            try {
                system.checkServerTrusted(chain, authType);
                systemTrusted = true;
            } catch (Exception e) {
                systemTrusted = false;
            }
        }

        @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            throw new CertificateException("not supported");
        }

        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
