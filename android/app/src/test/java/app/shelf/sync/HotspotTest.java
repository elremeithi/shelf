package app.shelf.sync;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Keeping the hotspot connected: what Android's answers mean, and what a try does. */
public class HotspotTest {
    private static final String KNOWN = "Network Id      SSID                         Security type\n"
            + "0            Home                             wpa2-psk\n0            Home                             wpa3-sae^\n"
            + "3            Example\u2019s iPhone                 wpa2-psk\n7            Spare Phone                      wpa3-sae\n";

    private static String line(String ssid, String signal, String age) {
        return String.format("  %17s  %9d  %18s   %7s    %-32s  %s\n", "02:11:22:33:44:55", 5180, signal, age, ssid, "[WPA2-PSK-CCMP-128][RSN-PSK+SAE-CCMP-128][ESS]");
    }

    /** A phone with Wi-Fi around it. */
    private static final class Fake implements Hotspot.Phone {
        String on = "";            // the network it's on; null: Wi-Fi off
        String around = "";
        int refuses;               // how many times the hotspot doesn't let it in
        final List<String> did = new ArrayList<>();

        @Override public void sleep(long ms) { }
        @Override public String join(int id) {
            did.add("join " + id);
            if (refuses-- <= 0) on = id == 3 ? "Example\u2019s iPhone" : id == 7 ? "Spare Phone" : "Home";
            return "joining";
        }
        @Override public String run(String cmd) {
            String c = cmd.replace("cmd wifi ", "");
            if (!c.equals("status") && !c.startsWith("list")) did.add(c);
            if (c.equals("set-wifi-enabled enabled") && on == null) on = "";
            if (c.equals("set-wifi-enabled disabled")) on = null;
            if (c.equals("status")) return on == null ? "Wifi is disabled\nWifi scanning is always available\n"
                    : "Wifi is enabled\nWifi scanning is always available\n==== Primary ClientModeManager instance ====\n" + (on.isEmpty() ? "Wifi is not connected\n" : "Wifi is connected to \"" + on + "\"\nWifiInfo: SSID: \"" + on + "\", BSSID: 02:00\n");
            return c.equals("list-networks") ? KNOWN : c.equals("list-scan-results") ? around : "";
        }
    }

    private static final List<String> BOTH = List.of("Example's iPhone", "Spare Phone"), NONE = List.of();

    private static Hotspot.Result go(Fake f, List<String> names, List<String> unticked, boolean leaves) throws Exception { return Hotspot.attempt(f, names, unticked, leaves, false); }

    @Test
    public void readsAndroidsAnswers() {
        Map<String, Integer> k = Hotspot.known(KNOWN);
        assertEquals(3, k.size());
        assertEquals(Integer.valueOf(7), k.get("Spare Phone"));
        assertTrue(Hotspot.known("No networks\n").isEmpty());
        Map<String, Double> a = Hotspot.around("    BSSID              Frequency      RSSI           Age(sec)     SSID                                 Flags\n"
                + line("Example\u2019s iPhone", "  -50(0:-52/1:-55)", "2.114") + line("My [old] phone", "  -61(0:-61)       ", "14.200") + line("Home", "      -70         ", ">1000.0")
                + line("", "      -70         ", "1.000") + line("A name of thirty-two letters 123", "      -70         ", "1.000"));
        assertEquals(a.toString(), 4, a.size());
        assertEquals(2.114, a.get("Example\u2019s iPhone"), 0);
        assertEquals(14.2, a.get("My [old] phone"), 0);
        assertEquals(1000, a.get("Home"), 0);
        assertTrue(a.containsKey("A name of thirty-two letters 123"));
        assertNull(Hotspot.connected("Wifi is disabled\n"));
        assertEquals("", Hotspot.connected("Wifi is enabled\nWifi is not connected\n"));
        assertEquals("Spare Phone", Hotspot.connected("Wifi is enabled\nWifi is connected to \"Spare Phone\"\nWifiInfo: x"));
        assertTrue("the iPhone's own apostrophe", Hotspot.same("Example's iPhone ", "Example\u2019s iPhone"));
        assertFalse(Hotspot.same("example", "Example"));
    }

    @Test
    public void joinsTheFirstOneAround() throws Exception {
        Fake f = new Fake();
        f.around = line("Spare Phone", "-50", "1.0") + line("Example\u2019s iPhone", "-60", "1.0");
        Hotspot.Result r = go(f, BOTH, NONE, false);
        assertEquals(Hotspot.End.CONNECTED, r.end);
        assertEquals(List.of("start-scan", "join 3"), f.did);
        f = new Fake();
        f.around = line("Spare Phone", "-50", "1.0") + line("Example\u2019s iPhone", "-60", "95.0"); // seen long ago: gone
        assertEquals("Spare Phone", go(f, BOTH, NONE, false).name);
        f = new Fake();
        f.on = null;
        f.around = line("Spare Phone", "-50", "1.0");
        assertEquals(Hotspot.End.CONNECTED, go(f, BOTH, NONE, false).end);
        assertEquals("Wi-Fi goes on first", "set-wifi-enabled enabled", f.did.get(0));
    }

    @Test
    public void staysOnAnotherWifi() throws Exception {
        Fake f = new Fake();
        f.on = "Home";
        f.around = line("Spare Phone", "-50", "1.0");
        Hotspot.Result r = go(f, BOTH, NONE, false);
        assertEquals(Hotspot.End.OTHER_WIFI, r.end);
        assertEquals("Home", r.name);
        assertTrue("it doesn't even look", f.did.isEmpty());
        assertEquals("allowed to leave", Hotspot.End.CONNECTED, go(f, BOTH, NONE, true).end);
        f.on = "Example\u2019s iPhone";
        assertEquals("from one hotspot to another", "Spare Phone", go(f, List.of("Spare Phone"), List.of("Example's iPhone"), false).name);
        f = new Fake();
        f.on = "Home";
        f.around = line("Spare Phone", "-50", "1.0");
        f.refuses = 99;
        assertEquals(Hotspot.End.FAILED, go(f, BOTH, NONE, true).end);
        assertFalse("never takes the Wi-Fi away that works", f.did.contains("set-wifi-enabled disabled"));
    }

    @Test
    public void whenItDoesntWork() throws Exception {
        Fake f = new Fake();
        assertEquals(Hotspot.End.NOT_THERE, go(f, BOTH, NONE, false).end);
        assertEquals("looks twice", List.of("start-scan", "start-scan"), f.did);
        f.around = line("New Phone", "-50", "1.0");
        assertEquals("no password yet", Hotspot.End.UNKNOWN, go(f, List.of("New Phone"), NONE, false).end);
        assertEquals(Hotspot.End.NO_NAMES, go(f, NONE, NONE, false).end);
        f = new Fake();
        f.around = line("Spare Phone", "-50", "1.0");
        f.refuses = 1; // Android gave up on it: Wi-Fi off and on helps
        assertEquals(Hotspot.End.CONNECTED, go(f, BOTH, NONE, false).end);
        assertTrue(f.did.contains("set-wifi-enabled disabled"));
    }

    @Test
    public void says() {
        assertEquals("Every minute", Hotspot.everySays(1));
        assertEquals("Every 1 hour 30 minutes", Hotspot.everySays(90));
        assertEquals("Every 12 hours", Hotspot.everySays(720));
        assertEquals("Until I switch it off", Hotspot.lastsSays(0));
        assertEquals("For 1 hour", Hotspot.lastsSays(60));
        List<Hotspot.Name> l = Hotspot.read(Hotspot.write(List.of(new Hotspot.Name("A \"b\" \u2019", true), new Hotspot.Name("C", false))));
        assertEquals("A \"b\" \u2019", l.get(0).ssid);
        assertFalse(l.get(1).use);
        assertTrue(Hotspot.read("nonsense").isEmpty());
    }

    @Test
    public void eachAndroidsOwnCall() {
        assertArrayEquals(new Object[]{null, 7, null, "com.android.shell"}, WifiJoin.arguments(new Class<?>[]{Object.class, int.class, Object.class, String.class}, 7, null));
        assertArrayEquals("the second number isn't the network", new Object[]{7, 0}, WifiJoin.arguments(new Class<?>[]{int.class, int.class}, 7, null));
    }
}
