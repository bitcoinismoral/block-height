import app.blockheight.ElectrumClient;
import java.util.HashMap;
import java.util.Map;

/** Desktop harness: connects, waits for the first tip, prints it, exits. */
public class ElectrumTest {
    public static void main(String[] a) throws Exception {
        String host = a[0];
        int port = Integer.parseInt(a[1]);
        boolean ssl = a[2].equals("s");
        Integer socks = a.length > 3 ? Integer.valueOf(a[3]) : null;
        Map<String, String> pins = new HashMap<>();
        final ElectrumClient[] ref = new ElectrumClient[1];
        ElectrumClient c = new ElectrumClient(host, port, ssl, socks, new ElectrumClient.PinStore() {
            public String get(String k) { return pins.get(k); }
            public void put(String k, String v) { pins.put(k, v); }
        }, new ElectrumClient.Listener() {
            public void onStatus(String m) { System.out.println("status: " + m); }
            public void onTip(int h, long t, String s) {
                System.out.println("TIP height=" + h + " time=" + new java.util.Date(t * 1000) + " server=" + s);
                ref[0].close();
            }
        });
        ref[0] = c;
        try { c.run(); } catch (Exception e) { System.out.println("ended: " + e); }
        System.out.println("pins: " + pins);
    }
}
