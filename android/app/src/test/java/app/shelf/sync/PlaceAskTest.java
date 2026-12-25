package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** "Are you at The Bean?": when it's asked, what it says, and that an answer reaches the hub. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlaceAskTest {
    private static final long MIN = 60_000, DAY = 24 * 60 * MIN;
    private static final double LAT = 25.1, LON = 55.2, M = 1 / 111_195.0; // a metre north

    private final List<String> got = Collections.synchronizedList(new ArrayList<>());
    private volatile int status = 200;
    private volatile String near = "{\"names\":[{\"name\":\"The Bean\",\"kind\":\"coffee shop\",\"lat\":25.1001,\"lon\":55.2,\"m\":11},{\"name\":\"Crumbs\",\"kind\":\"bakery\",\"lat\":25.1,\"lon\":55.2002,\"m\":20}],\"likely\":true}";
    private ServerSocket hub;
    private Context c;

    @Before
    public void start() throws IOException {
        c = RuntimeEnvironment.getApplication();
        hub = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!hub.isClosed()) {
                try (Socket s = hub.accept()) { answer(s); } catch (IOException ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
        ClipClient.sp(c).edit().putString("hub", "http://127.0.0.1:" + hub.getLocalPort()).putString("token", "t").commit();
    }

    @After
    public void stop() throws IOException { hub.close(); }

    /** A hub that writes down what it's asked. */
    private void answer(Socket s) throws IOException {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream(), body = new ByteArrayOutputStream();
        for (int b; !head.toString("UTF-8").endsWith("\r\n\r\n") && (b = in.read()) >= 0; ) head.write(b);
        String h = head.toString("UTF-8");
        if (h.isEmpty()) return;
        java.util.regex.Matcher len = java.util.regex.Pattern.compile("(?i)content-length: *(\\d+)").matcher(h);
        for (int left = len.find() ? Integer.parseInt(len.group(1)) : 0, b; left > 0 && (b = in.read()) >= 0; left--) body.write(b);
        String path = h.split(" ")[1];
        got.add(path + " " + body.toString("UTF-8"));
        byte[] out = (status != 200 ? "{\"error\":\"no\"}" : path.endsWith("near") ? near : "{\"ok\":true}").getBytes(StandardCharsets.UTF_8);
        s.getOutputStream().write(("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().write(out);
        s.getOutputStream().flush();
    }

    private Notification shown() {
        for (android.service.notification.StatusBarNotification n : c.getSystemService(NotificationManager.class).getActiveNotifications())
            if (PlaceAsk.TAG.equals(n.getTag())) return n.getNotification();
        return null;
    }

    private static PlaceAsk.Stay stay(long now) {
        PlaceAsk.Stay s = new PlaceAsk.Stay(now - 12 * MIN, LAT, LON, 20);
        assertTrue(s.take(now - MIN, LAT, LON, 10));
        return s;
    }

    @Test
    public void aStay() {
        PlaceAsk.Stay s = new PlaceAsk.Stay(1000, LAT, LON, 50);
        assertTrue(s.take(2000, LAT + 40 * M, LON, 5));
        assertEquals("the exact point counts more", LAT + 40 * M, s.lat, 2 * M);
        assertTrue("a point that may be anywhere says nothing", s.take(3000, LAT + 900 * M, LON, 1500));
        assertEquals(2000, s.to);
        assertTrue("as far off as it is rough", s.take(4000, LAT + 180 * M, LON, 190));
        assertTrue(s.acc() >= 5 && s.acc() < 50);
        assertEquals(2500, s.at());
        assertFalse(s.take(5000, LAT + 200 * M, LON, 10));
        assertEquals("the way off doesn't change where it was", 4000, s.to);
        assertEquals(111_195, PlaceAsk.metres(25, 55, 26, 55), 100);
        assertEquals(100_800, PlaceAsk.metres(25, 55, 25, 56), 300);
    }

    @Test
    public void theHour() {
        TimeZone dubai = TimeZone.getTimeZone("Asia/Dubai"); // 4 hours ahead
        long midnight = 1_798_156_800_000L; // 2026-12-25, UTC
        assertTrue(PlaceAsk.night(midnight, dubai));                 // 4:00
        assertFalse(PlaceAsk.night(midnight + 3 * 60 * MIN, dubai)); // 7:00
        assertFalse(PlaceAsk.night(midnight - 5 * 60 * MIN, dubai)); // 23:00
        assertTrue(PlaceAsk.night(midnight - 4 * 60 * MIN, dubai));  // 0:00
    }

    @Test
    public void whereItStaysQuiet() {
        long now = 1_798_200_000_000L;
        assertFalse(PlaceAsk.quiet(c, LAT, LON, now));
        PlaceAsk.remember(c, LAT, LON, PlaceAsk.ASKED, now);
        assertTrue(PlaceAsk.quiet(c, LAT + 40 * M, LON, now + 60 * MIN));
        assertFalse("another spot", PlaceAsk.quiet(c, LAT + 80 * M, LON, now + 60 * MIN));
        assertFalse("the next day", PlaceAsk.quiet(c, LAT, LON, now + DAY));

        PlaceAsk.remember(c, LAT, LON, PlaceAsk.SAID, now);
        assertEquals("one line for a spot", 1, PlaceAsk.spots(c));
        assertTrue(PlaceAsk.quiet(c, LAT, LON, now + 29 * DAY));
        assertFalse(PlaceAsk.quiet(c, LAT, LON, now + 31 * DAY));

        PlaceAsk.remember(c, LAT, LON, PlaceAsk.GONE, now);
        assertTrue(PlaceAsk.quiet(c, LAT, LON, now + 60 * MIN));
        assertFalse("cleared once: asked again another day", PlaceAsk.quiet(c, LAT, LON, now + 2 * DAY));
        PlaceAsk.remember(c, LAT, LON, PlaceAsk.ASKED, now + 2 * DAY);
        PlaceAsk.remember(c, LAT, LON, PlaceAsk.GONE, now + 2 * DAY);
        assertTrue("cleared twice", PlaceAsk.quiet(c, LAT, LON, now + 60 * DAY));

        PlaceAsk.remember(c, LAT, LON, PlaceAsk.NEVER, now);
        assertTrue(PlaceAsk.quiet(c, LAT + 80 * M, LON, now + 5000 * DAY));
        PlaceAsk.forget(c);
        assertFalse(PlaceAsk.quiet(c, LAT, LON, now));

        for (int i = 0; i < 520; i++) PlaceAsk.remember(c, i / 10.0 - 25, LON, PlaceAsk.NEVER, now);
        assertEquals("the list doesn't grow for ever", 500, PlaceAsk.spots(c));
    }

    @Test
    public void theQuestion() throws Exception {
        long now = System.currentTimeMillis();
        assertTrue(PlaceAsk.ask(c, stay(now), now));
        JSONObject sent = new JSONObject(got.get(0).substring(got.get(0).indexOf(' ')));
        assertTrue(got.get(0), got.get(0).startsWith("/api/timeline/near "));
        assertEquals(LAT, sent.getDouble("lat"), 1e-6);
        assertEquals(now - 12 * MIN, sent.getLong("from"));
        assertEquals(now, sent.getLong("to"));
        assertFalse(sent.getString("tz").isEmpty());

        Notification n = shown();
        assertNotNull(n);
        assertEquals("Are you at The Bean?", n.extras.getString(Notification.EXTRA_TITLE));
        assertTrue(n.extras.getString(Notification.EXTRA_TEXT).startsWith("Coffee shop. Could also be Crumbs. Without an answer"));
        assertEquals(3, n.actions.length);
        assertEquals("Yes", n.actions[0].title.toString());
        assertEquals("Somewhere else", n.actions[1].title.toString());
        assertEquals("the locked screen doesn't say where", "Which place are you at?", n.publicVersion.extras.getString(Notification.EXTRA_TITLE));
        assertTrue("not twice", PlaceAsk.quiet(c, LAT, LON, now));
    }

    @Test
    public void nothingLikely() throws Exception {
        long now = System.currentTimeMillis();
        near = "{\"names\":[{\"name\":\"Far\",\"m\":90}],\"likely\":false}";
        assertTrue(PlaceAsk.ask(c, stay(now), now));
        near = "{\"names\":[],\"likely\":false}";
        assertTrue(PlaceAsk.ask(c, stay(now), now));
        assertNull(shown());
        assertEquals(0, PlaceAsk.spots(c));
    }

    @Test
    public void aHubFromBeforeAndOneThatIsAway() throws Exception {
        long now = System.currentTimeMillis();
        status = 403;
        assertTrue(PlaceAsk.ask(c, stay(now), now));
        assertTrue(TimelineService.sp(c).getBoolean("askOldHub", false));
        status = 429;
        try { PlaceAsk.ask(c, stay(now), now); throw new AssertionError("tried again later"); } catch (IOException ok) { }
        status = 200;
        assertTrue(PlaceAsk.ask(c, stay(now), now));
        assertFalse(TimelineService.sp(c).getBoolean("askOldHub", false));
        assertNotNull(shown());
    }

    @Test
    public void answers() throws Exception {
        JSONObject ask = new JSONObject().put("at", 1234L).put("lat", LAT).put("lon", LON).put("names", new JSONObject(near).getJSONArray("names"));
        PlaceAsk.show(c, ask);
        PlaceAsk.say(c, ask, ask.getJSONArray("names").getJSONObject(0));
        assertNull("answered", shown());
        PlaceAsk.say(c, ask, new JSONObject().put("name", "Dad's office"));
        PlaceAsk.say(c, ask, null);
        assertEquals(3, PlaceAsk.waiting(c));

        status = 503; // away: they wait
        assertNotNull(PlaceAsk.sendNow(c));
        assertEquals(3, PlaceAsk.waiting(c));
        got.clear();
        status = 200;
        assertNull(PlaceAsk.sendNow(c));
        assertEquals(0, PlaceAsk.waiting(c));
        assertEquals(3, got.size());
        JSONObject[] a = new JSONObject[3];
        for (int i = 0; i < 3; i++) {
            assertTrue(got.get(i).startsWith("/api/timeline/answers "));
            a[i] = new JSONObject(got.get(i).substring(got.get(i).indexOf(' ')));
            assertEquals(1234, a[i].getLong("at"));
            assertEquals(LAT, a[i].getDouble("lat"), 1e-9);
        }
        assertEquals("The Bean", a[0].getString("name"));
        assertEquals("coffee shop", a[0].getString("kind"));
        assertEquals(25.1001, a[0].getDouble("plat"), 1e-9);
        assertEquals("Dad's office", a[1].getString("name"));
        assertFalse(a[1].has("plat") || a[1].has("none"));
        assertTrue(a[2].getBoolean("none") && !a[2].has("name"));

        status = 400; // never taken: not kept for ever
        PlaceAsk.say(c, ask, null);
        assertTrue(PlaceAsk.sendNow(c).contains("didn't take"));
        assertEquals(0, PlaceAsk.waiting(c));
    }

    @Test
    public void clearedAndNotHere() throws Exception {
        JSONObject ask = new JSONObject().put("at", 1L).put("lat", LAT).put("lon", LON).put("names", new JSONArray().put(new JSONObject().put("name", "X")));
        long now = System.currentTimeMillis();
        new PlaceAsk.Tapped().onReceive(c, new Intent().putExtra("ask", ask.toString()).putExtra("what", PlaceAsk.GONE));
        assertTrue(PlaceAsk.quiet(c, LAT, LON, now));
        assertFalse(PlaceAsk.quiet(c, LAT, LON, now + 2 * DAY));
        PlaceAsk.show(c, ask);
        new PlaceAsk.Tapped().onReceive(c, new Intent().putExtra("ask", ask.toString()).putExtra("what", PlaceAsk.NEVER));
        assertNull(shown());
        assertTrue(PlaceAsk.quiet(c, LAT, LON, now + 2000 * DAY));
        assertEquals("nothing goes to the hub", 0, got.size() + PlaceAsk.waiting(c));
        new PlaceAsk.Tapped().onReceive(c, new Intent()); // nothing in it
    }
}
