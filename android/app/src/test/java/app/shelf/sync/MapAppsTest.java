package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.location.Location;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Which map app leads the way, and what's kept of a drive with one. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MapAppsTest {
    private static Set<String> set(String... s) { return new LinkedHashSet<>(Arrays.asList(s)); }

    // laid out as Android 14 prints it
    private static final String NOW = "Location Manager State:\n  User Info:\n    current users: 0\n  Location Providers:\n"
            + "    passive provider:\n      service: ProviderRequest[@+0ms]\n      listeners:\n        10170/com.here.app.maps/AA11 Request[PASSIVE, minUpdateInterval=0s]\n"
            + "    network provider:\n      service: ProviderRequest[OFF]\n      listeners:\n        10171/net.osmand/AA12 Request[@+1m0s0ms BALANCED]\n"
            + "    gps provider:\n      service: ProviderRequest[@+1s0ms, HIGH_ACCURACY, WorkSource{10190 app.shelf.sync, 10201 com.waze}]\n      listeners:\n"
            + "        10190/app.shelf.sync/BB01 Request[@+1m0s0ms HIGH_ACCURACY, minUpdateDistance=20.0]\n"
            + "        10201/com.waze[nav]/BB02 (fg) Request[@+1s0ms HIGH_ACCURACY]\n"
            + "        10188/com.google.android.apps.maps/BB03 Request[@+1s0ms HIGH_ACCURACY] (inactive)\n"
            + "    fused provider:\n      service: ProviderRequest[OFF]\n"
            + "  Historical Aggregate Location Provider Data:\n    gps:\n      10170/app.organicmaps: min/max interval = 1s/1s\n"
            + "  Event Log:\n    12-25 08:00:00.000: gps provider +registration 10170/app.organicmaps/BB04 -> Request[@+1s0ms HIGH_ACCURACY]\n";
    private static final String OLD = "Current Location Manager state:\n  Location Listeners:\n  Active Records by Provider:\n    gps:\n"
            + "      UpdateRecord[gps org.ungoogled.android.apps.maps(10123 foreground) Request[ACCURACY_FINE gps requested=+1s0ms fastest=+1s0ms]]\n";

    // Android 15, as it printed it during a drive with Vela Maps (android/e2e/maps.py)
    private static final String REAL = "    gps provider:\n      service: ProviderRequest[@+1s0ms, HIGH_ACCURACY, WorkSource{10211 app.vela}]\n      listeners:\n"
            + "        10211/app.vela/955B284F Request[@+1s0ms HIGH_ACCURACY, WorkSource{10211 app.vela}]\n"
            + "      last location=Location[gps 37.765000,-122.430750 hAcc=5.0 et=+7m42s731ms alt=20.0 vAcc=0.5 vel=15.43332 sAcc=0.5 bear=0.0 bAcc=30.0]\n      identity=1000/android[GnssService]\n";

    @Test
    public void whoUsesGps() {
        assertEquals(set("app.vela"), MapApps.users(REAL));
        assertEquals(set("app.shelf.sync", "com.waze"), MapApps.users(NOW));
        assertEquals(set("org.ungoogled.android.apps.maps"), MapApps.users(OLD));
        assertTrue(MapApps.users("").isEmpty());
    }

    @Test
    public void whichAppLeads() {
        assertEquals("Waze", MapApps.pick(MapApps.users(NOW), Collections.emptySet()));
        assertEquals("Ungoogled Maps", MapApps.pick(MapApps.users(OLD), Collections.emptySet()));
        assertEquals("Vela Maps", MapApps.pick(set("com.waze", "app.vela"), set("app.vela"))); // Waze is open too, without a drive
        assertEquals("Waze", MapApps.pick(set("com.waze"), set("app.vela")));
        assertEquals("OsmAnd", MapApps.pick(set(), set("net.osmand.plus"))); // notification access alone
        assertEquals("", MapApps.pick(set("com.example.fitness"), set()));
    }

    @Test
    public void aTurn() {
        Location a = new Location("gps"), b = new Location("gps");
        assertFalse(TimelineService.turned(a, b));
        a.setBearing(350);
        b.setBearing(5);
        assertFalse(TimelineService.turned(a, b));
        b.setBearing(15);
        assertTrue(TimelineService.turned(a, b));
    }

    @Test
    public void aPointSaysTheApp() throws Exception {
        JSONObject p = new JSONObject(TimelineStore.line(1, 2, 3, 4, 5, 6, 7, "A \"map\"", false));
        assertEquals("A \"map\"", p.getString("via"));
        assertFalse(p.has("fill"));
        assertFalse(new JSONObject(TimelineStore.line(1, 2, 3, 4, 5, 6, 7)).has("via"));
    }
}
