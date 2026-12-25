package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/** What map apps share and save, and the drives Vela Maps hands over. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MapPlacesTest {
    private static void place(String text, String name, double lat, double lon) {
        MapPlaces.Place p = MapPlaces.shared(text, null);
        assertEquals(text, name, p.name);
        assertEquals(text, lat, p.lat, 2e-5);
        assertEquals(text, lon, p.lon, 2e-5);
    }

    @Test
    public void sharedTexts() {
        // Vela Maps: the name, the address and a link that searches for it
        place("The Bean\n12 Palm St, Dubai\nhttps://www.google.com/maps/search/?api=1&query=The%20Bean%2025.1001%2C55.2002", "The Bean", 25.1001, 55.2002);
        // the place itself comes before the middle of the screen
        place("Crumbs\nhttps://www.google.com/maps/place/Crumbs/@25.2,55.3,17z/data=!3m1!4b1!4m6!8m2!3d25.10005!4d-55.19999", "Crumbs", 25.10005, -55.19999);
        place("https://www.google.co.uk/maps/place/Big+Ben/@51.5007,-0.1246,17z", "Big Ben", 51.5007, -0.1246);
        place("geo:25.1,55.2?z=16&q=25.1,55.2(The%20Bean)", "The Bean", 25.1, 55.2);
        place("مقهى الحبة\nhttps://maps.google.com/?q=25.1001,55.2002", "مقهى الحبة", 25.1001, 55.2002);
        place("https://www.openstreetmap.org/?mlat=25.1&mlon=55.2#map=17/25.1/55.2", "", 25.1, 55.2);
        // Organic Maps, with the hub's own link for the same place (organicLink in hub/timeline.go)
        place("Have a look at this place: https://omaps.app/wzB-aCNyN-/The_Bean", "The Bean", 25.1001, 55.2002);
        assertEquals(-33.86, MapPlaces.point("https://omaps.app/wMPvze_tbc")[0], 2e-5);
        assertEquals(-70.5, MapPlaces.point("https://omaps.app/wMPvze_tbc")[1], 2e-5);
        // Waze: a sentence with the name in it, and a short code (a geohash) or the point itself
        place("Use Waze to drive to The Bean: https://waze.com/ul/hthrqb17d9v", "The Bean", 25.1001, 55.2002);
        place("https://waze.com/ul/hr3gx2ux9gg", "", -33.8568, 151.2153);
        place("The Bean\nhttps://ul.waze.com/ul?place=ChIJx.4&ll=25.10010000%2C55.20020000&navigate=yes&utm_source=waze_app", "The Bean", 25.1001, 55.2002);
        place("https://www.waze.com/en-GB/live-map/directions?navigate=yes&to=ll.25.1001%2C-55.2002", "", 25.1001, -55.2002);
        place("https://www.waze.com/livemap/directions?latlng=25.1001%2C55.2002", "", 25.1001, 55.2002);
        assertFalse(MapPlaces.shared("Use Waze to drive to The Bean: https://waze.com/ul/hthrr0123", null).sure);
        assertTrue(MapPlaces.shared("The Bean\nhttps://maps.google.com/?q=25.1001,55.2002", null).sure);
        assertFalse(MapPlaces.shared("https://www.waze.com/live-map/directions/ae/dubai/the-bean?to=place.ChIJabc", null).located());
        // Ungoogled Maps is Google Maps changed, and shares the same way
        assertEquals("The Bean", MapPlaces.shared("The Bean\n12 Palm St - Dubai\nhttps://maps.app.goo.gl/AbCd123?g_st=ac", null).name);
        // only a name: where it is has to be asked
        MapPlaces.Place p = MapPlaces.shared("The Bean\nhttps://maps.app.goo.gl/AbCd123", null);
        assertEquals("The Bean", p.name);
        assertFalse(p.located());
        assertFalse(MapPlaces.shared("The Bean\nhttps://www.google.com/maps?cid=123456789", null).located());
        for (String s : new String[]{"hello", "https://example.com/maps/@25.1,55.2", "https://www.google.com/search?q=25.1,55.2", "https://google.com.evil.example/maps/@25.1,55.2", "https://notwaze.com/ul/hthrr0123", "https://www.waze.com/company?ll=25.1,55.2", "", null})
            assertNull(s, MapPlaces.shared(s, null));
    }

    @Test
    public void files() {
        assertEquals("[Home 25.1,55.2]", MapPlaces.file("\uFEFF[{\"id\":\"a\",\"name\":\"Home\",\"lat\":25.1,\"lng\":55.2,\"pinned\":true},{\"id\":\"b\",\"name\":\"\",\"lat\":1,\"lng\":1}]").toString());
        assertEquals("[A 1.0,2.0, B 3.0,4.0]", MapPlaces.file("[{\"id\":\"l\",\"name\":\"List\",\"places\":[{\"name\":\"A\",\"lat\":1,\"lng\":2},{\"name\":\"B\",\"lat\":3,\"lng\":4}]}]").toString());
        assertEquals("[Q 3.0,4.0]", MapPlaces.file("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[4,3]},\"properties\":{\"name\":\"Q\"}},{\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[1,2]]},\"properties\":{\"name\":\"R\"}}]}").toString());
        assertEquals("[A & B 1.5,2.5]", MapPlaces.file("<?xml version=\"1.0\"?><gpx><wpt lon='2.5' lat='1.5'>\n<name>A &amp; B</name></wpt></gpx>").toString());
        assertEquals("[<X> 1.5,2.5]", MapPlaces.file("<kml><Placemark id=\"1\"><name><![CDATA[<X>]]></name><Point><coordinates>2.5,1.5,0</coordinates></Point></Placemark><Placemark><name>Way</name><LineString><coordinates>1,2 3,4</coordinates></LineString></Placemark></kml>").toString());
        for (String s : new String[]{"", "{", "[1,2", "<html>", "name,lat"}) assertTrue(s, MapPlaces.file(s).isEmpty());
        assertTrue(MapPlaces.isFile("vela-lists.json") && MapPlaces.isFile("A.GPX") && !MapPlaces.isFile("a.pdf") && !MapPlaces.isFile(null));
    }

    private static final String TRIP = "META,The Bean,1766600000000,25.1001,55.2002,900\nRP,abc\n"
            + "25.0,55.0,1766600001000,90.0,12.5,0,4.0,gps,0\n25.0001,55.0,1766600002000,90.0,12.5,0,4.0,gps,0\nS,1766600003000,Turn left, then right\n25.01,55.01,1766600012000,90.0,0.0,0,6.0,gps,0\n1,2\n";

    @Test
    public void aDrive() throws Exception {
        VelaTrips.Trip t = VelaTrips.parse(TRIP);
        assertEquals("The Bean", t.name);
        assertEquals(25.1001, t.lat, 0);
        assertEquals(2, t.points.size()); // one in ten seconds
        assertEquals(1766600012000L, new JSONObject(t.points.get(1)).getLong("t"));
        assertEquals(6.0, new JSONObject(t.points.get(1)).getDouble("acc"), 0);
        assertEquals("Vela Maps", new JSONObject(t.points.get(1)).getString("via"));
        assertTrue(new JSONObject(t.points.get(1)).getBoolean("fill"));
        assertEquals("", VelaTrips.parse("META,Trip,1766600000000,25.1,55.2,900").name);
        assertEquals("", VelaTrips.parse("META,25.10010 55.20020,1766600000000,25.1,55.2,900").name);
        assertNull(VelaTrips.parse("something else"));
    }

    /** A Vela Maps that answers as its own code does (SPEC.md, "Developer commands"). */
    private static final class FakeVela implements VelaTrips.Shell {
        final List<String> did = new ArrayList<>();
        String on = "", state = "mode=browse";
        long[] trips = {1766700000000L, 1766600000000L, 1766500000000L}; // the newest first
        boolean open = true;

        @Override
        public String run(String... c) {
            did.add(String.join(" ", c));
            if (c[0].equals("getprop")) return on + "\n";
            if (c[0].equals("setprop")) { on = c[2]; return ""; }
            if (c[0].equals("cat")) return TRIP.replace("1766600000000", c[1].substring(c[1].lastIndexOf('_') + 1, c[1].length() - 4));
            if (c[0].equals("rm")) return "";
            String say = "";
            if (on.equals("1")) {
                if (!open) say = "error: the map is not open; open Vela first";
                else if (c[8].equals("state")) say = state + " travel=drive";
                else {
                    int n = Integer.parseInt(c[11]);
                    say = trips.length == 0 ? "error: no recorded trips (Settings > Diagnostics, record trips)" : n > trips.length ? "error: " + trips.length + " trip(s) recorded; n is 1 to " + trips.length
                            : "ok: /storage/emulated/0/Android/data/app.vela/files/dev/trip-trip_" + trips[n - 1] + ".csv (3 fixes, 1.0 km); remove it when done";
                }
            }
            return "Broadcasting: Intent { act=app.vela.DEV pkg=app.vela (has extras) }\nBroadcast completed: result=0" + (say.isEmpty() ? "" : ", data=\"" + say + "\"") + "\n";
        }
    }

    @Test
    public void drivesFromVela() throws Exception {
        FakeVela v = new FakeVela();
        List<VelaTrips.Trip> got = VelaTrips.fetch(v, 1766500000000L);
        assertEquals(2, got.size());
        assertEquals(1766600000000L, got.get(0).start);
        assertEquals(1766700000000L, got.get(1).start);
        assertEquals("0", v.on); // the switch is off again
        assertEquals(3, v.did.stream().filter(s -> s.startsWith("rm -f /storage/")).count()); // and every copy is gone
        assertEquals(2, v.did.stream().filter(s -> s.startsWith("cat ")).count());

        v.on = "1"; // someone who uses it leaves it on
        v.state = "mode=drive";
        assertEquals(1, VelaTrips.fetch(v, 1766500000000L).size()); // the drive that's still going waits
        assertEquals("1", v.on);

        v.trips = new long[0];
        assertTrue(VelaTrips.fetch(v, 0).isEmpty());
        v.open = false;
        v.on = "";
        try { VelaTrips.fetch(v, 0); fail(); } catch (VelaTrips.NotOpen e) { assertEquals("0", v.on); }
        try { VelaTrips.fetch(c -> "", 0); fail(); } catch (Exception e) { assertTrue(e.getMessage(), e.getMessage().contains("doesn't answer")); }
        // a path that isn't Vela's own is never read or removed
        List<String> did = new ArrayList<>();
        try { VelaTrips.fetch(c -> { did.add(c[0]); return "data=\"ok: /storage/emulated/0/DCIM/trip-trip_1.csv\""; }, 0); fail(); } catch (Exception e) { assertFalse(did.contains("cat") || did.contains("rm")); }
    }
}
