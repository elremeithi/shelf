package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.service.notification.StatusBarNotification;
import android.telephony.TelephonyManager;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;

/** Vacation mode: no question while it's on, the hub hears of it, and countries change it by themselves. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AwayTest {
    private static final long MIN = 60_000, HOUR = 60 * MIN, DAY = 24 * HOUR;

    private Context c;
    private FakeHub hub;

    @Before
    public void start() throws IOException {
        c = RuntimeEnvironment.getApplication();
        hub = new FakeHub(c);
        network("");
    }

    @After
    public void stop() throws IOException { hub.close(); }

    private void network(String country) {
        TelephonyManager tm = c.getSystemService(TelephonyManager.class);
        shadowOf(tm).setNetworkCountryIso(country);
        shadowOf(tm).setSimCountryIso("ae");
    }

    /** The phone is on this network from one time to another, looked at once a minute. */
    private void in(String country, long from, long to) {
        network(country);
        for (long t = from; t <= to; t += MIN) Away.look(c, t);
    }

    private Notification notice() {
        for (StatusBarNotification n : c.getSystemService(NotificationManager.class).getActiveNotifications())
            if (Away.TAG.equals(n.getTag())) return n.getNotification();
        return null;
    }

    @Test
    public void followsTheCountry() {
        Away.Track k = new Away.Track();
        assertFalse(k.see("", 0));
        assertFalse("the first one is where it is", k.see("AE", MIN));
        assertFalse(k.see("OM", 10 * MIN));
        assertFalse("a moment near a border", k.see("AE", 20 * MIN));
        assertFalse(k.see("OM", 45 * MIN));
        assertFalse(k.see("", 60 * MIN));
        k = Away.Track.of(k.text()); // the app was started again
        assertFalse(k.see("OM", 74 * MIN));
        assertTrue(k.see("OM", 75 * MIN));
        assertEquals("OM", k.now);
        assertEquals("since it was first seen", 45 * MIN, k.since);
        assertFalse(k.see("OM", 200 * MIN));
        assertEquals("", Away.Track.of("nonsense").now);
        assertEquals("", Away.Track.of("AE|x||0").now);
    }

    @Test
    public void onWithoutAConnection() throws Exception {
        hub.status = 503;
        Away.set(c, true, "JP", "Kyoto", 1000);
        assertTrue("it holds at once", Away.on(c));
        assertEquals("Kyoto, Japan", Away.where(c));
        assertFalse(Away.sendNow(c));
        Away.set(c, false, "", "", 2000);
        assertEquals(2, Away.waiting(c));
        Away.fromHub(c, true, System.currentTimeMillis() + 1000);
        assertFalse("the hub doesn't know the latest yet", Away.on(c));

        hub.got.clear();
        hub.status = 200;
        assertTrue(Away.sendNow(c));
        assertEquals(0, Away.waiting(c));
        assertEquals(2, hub.got.size());
        assertTrue(hub.got.get(0).startsWith("/api/timeline/away "));
        JSONObject a = hub.said(0), b = hub.said(1);
        assertTrue(a.getBoolean("on") && !b.getBoolean("on"));
        assertEquals("JP", a.getString("country"));
        assertEquals("Kyoto", a.getString("place"));
        assertEquals(1000, a.getLong("at"));
        assertEquals("", Away.where(c));

        hub.status = 404; // a hub from before this: the phone still doesn't ask
        Away.set(c, true, "", "", 3000);
        assertTrue(Away.sendNow(c));
        assertTrue(Away.on(c) && Away.waiting(c) == 0);
        assertTrue(TimelineService.sp(c).getBoolean("awayOldHub", false));
    }

    @Test
    public void switchedOnThePage() throws Exception {
        in("ae", HOUR, HOUR);
        long now = System.currentTimeMillis();
        Away.fromHub(c, false, now);
        assertEquals(0, Away.waiting(c));
        Away.fromHub(c, true, now);
        assertTrue(Away.on(c));
        assertTrue(Away.sendNow(c));
        assertTrue("only for when the page didn't say", hub.said(0).getBoolean("fill"));
        assertEquals("AE", hub.said(0).getString("country"));
        Away.fromHub(c, true, now + 1);
        assertEquals("said once", 0, Away.waiting(c));

        Away.set(c, false, "", "", now);
        assertTrue(Away.sendNow(c));
        Away.fromHub(c, true, now - 1000);
        assertFalse("that answer is from before it was switched off here", Away.on(c));
        Away.fromHub(c, true, System.currentTimeMillis() + 1000);
        assertTrue(Away.on(c));
        assertTrue(Away.sendNow(c));
        Away.fromHub(c, false, System.currentTimeMillis() + 1000);
        assertFalse(Away.on(c));
    }

    @Test
    public void toAnotherCountryAndBack() throws Exception {
        in("ae", 0, HOUR);
        Away.set(c, true, "JP", "Kyoto", HOUR);
        in("jp", 12 * HOUR, 13 * HOUR);
        assertEquals("where you said you'd be", "Kyoto, Japan", Away.where(c));
        in("kr", 5 * DAY, 5 * DAY + HOUR);
        assertEquals("the town isn't there", Away.name("KR"), Away.where(c));
        assertTrue(Away.sendNow(c));
        assertEquals(3, hub.got.size());
        assertFalse(hub.said(0).has("moved"));
        assertTrue(hub.said(1).getBoolean("moved") && hub.said(2).getBoolean("moved"));
        assertEquals("KR", hub.said(2).getString("country"));
        assertEquals(5 * DAY, hub.said(2).getLong("at"));
        assertNull(notice());

        in("ae", 9 * DAY, 9 * DAY + 10 * MIN);
        assertTrue("not yet", Away.on(c));
        in("ae", 9 * DAY + 11 * MIN, 9 * DAY + HOUR);
        assertFalse("back home", Away.on(c));
        assertNotNull(notice());
        assertEquals("Welcome back", notice().extras.getString(Notification.EXTRA_TITLE));
        assertTrue(Away.sendNow(c));
        assertFalse(hub.said(3).getBoolean("on"));
        assertEquals(9 * DAY, hub.said(3).getLong("at"));

        new Away.Keep().onReceive(c, new Intent());
        assertTrue(Away.on(c));
        assertNull(notice());
        in("om", 10 * DAY, 10 * DAY + HOUR);
        in("ae", 11 * DAY, 11 * DAY + HOUR);
        assertTrue("it was told to stay on", Away.on(c));
    }

    @Test
    public void aNewHome() {
        in("ae", 0, HOUR);
        network("de");
        for (long t = DAY; t < 20 * DAY; t += HOUR) Away.look(c, t); // moved there
        Away.set(c, true, "FR", "", 20 * DAY);
        in("fr", 21 * DAY, 21 * DAY + HOUR);
        assertTrue(Away.on(c));
        in("ae", 23 * DAY, 23 * DAY + HOUR);
        assertTrue("that was home once", Away.on(c));
        in("de", 25 * DAY, 25 * DAY + HOUR);
        assertFalse(Away.on(c));
    }

    @Test
    public void noQuestions() throws Exception {
        long now = System.currentTimeMillis();
        String names = "\"names\":[{\"name\":\"The Bean\",\"kind\":\"coffee shop\",\"m\":11}],\"likely\":true}";
        PlaceAsk.Stay s = new PlaceAsk.Stay(now - 12 * MIN, 25.1, 55.2, 20);
        hub.says.put("/api/timeline/near", "{\"away\":false," + names);
        assertTrue(PlaceAsk.ask(c, s, now));
        assertEquals(1, c.getSystemService(NotificationManager.class).getActiveNotifications().length);
        Away.set(c, true, "", "", now);
        assertEquals("a question that was still there", 0, c.getSystemService(NotificationManager.class).getActiveNotifications().length);
        assertTrue(PlaceAsk.ask(c, s, now));
        assertEquals(0, c.getSystemService(NotificationManager.class).getActiveNotifications().length);

        Away.set(c, false, "", "", now);
        assertTrue(Away.sendNow(c));
        hub.says.put("/api/timeline/near", "{\"away\":true,\"names\":[],\"likely\":false}"); // switched on the page just now
        Thread.sleep(5);
        assertTrue(PlaceAsk.ask(c, s, now));
        assertTrue(Away.on(c));
    }
}
