package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/** RaidPilot's alerts on the phone, the button that wakes a computer, and sharing to Documents and Notes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AlertsTest {
    private FakeHub hub;
    private Context c;

    @Before public void start() throws Exception { c = RuntimeEnvironment.getApplication(); hub = new FakeHub(c); }
    @After public void stop() throws Exception { hub.close(); }

    private static JSONObject alert(String id, long at, String level, String page) throws Exception {
        return new JSONObject().put("id", id).put("at", at).put("level", level).put("page", page).put("title", "Title " + id).put("text", "Text " + id);
    }

    private void says(JSONObject... newestFirst) throws Exception {
        JSONArray a = new JSONArray();
        for (JSONObject x : newestFirst) a.put(x);
        hub.says.put("/api/notices", new JSONObject().put("notices", a).toString());
    }

    private List<String> shown() {
        List<String> out = new ArrayList<>();
        for (android.service.notification.StatusBarNotification n : c.getSystemService(NotificationManager.class).getActiveNotifications())
            if ("alert".equals(n.getTag())) out.add(n.getNotification().extras.getString(Notification.EXTRA_TITLE));
        return out;
    }

    @Test
    public void onlyNewOnesOnce() throws Exception {
        says(alert("a", 100, "ALERT", "homenet"));
        Alerts.check(c);
        assertTrue("one from before the app was here", shown().isEmpty());
        assertEquals("but it's in the list", 1, Alerts.list(c).size());
        says(alert("b", 200, "ALERT", "homenet"), alert("a", 100, "ALERT", "homenet"));
        Alerts.check(c);
        assertEquals("[Title b]", shown().toString());
        c.getSystemService(NotificationManager.class).cancelAll();
        Alerts.check(c);
        assertTrue("shown once", shown().isEmpty());
    }

    @Test
    public void manyAfterATimeAway() throws Exception {
        says();
        Alerts.check(c);
        JSONObject[] many = new JSONObject[9];
        for (int i = 0; i < 9; i++) many[i] = alert("n" + i, 1000 - i, "WARNING", "home");
        says(many);
        Alerts.check(c);
        assertEquals(6, shown().size());
        assertTrue(shown().contains("4 more alerts from RaidPilot") && shown().contains("Title n0") && !shown().contains("Title n5"));
    }

    @Test
    public void whichOnes() throws Exception {
        List<JSONObject> l = new ArrayList<>();
        l.add(alert("small", 300, "INFO", "homenet"));
        l.add(alert("asked", 200, "ALERT", "home").put("prompted", true));
        assertEquals(2, Alerts.fresh(l, 100, true, false).size());
        assertEquals("small", Alerts.fresh(l, 100, true, true).get(0).optString("id"));
        assertTrue(Alerts.fresh(l, 100, false, true).isEmpty());
        assertTrue(Alerts.fresh(l, 0, true, false).isEmpty());
        assertEquals("#/settings/checkup", Alerts.page(alert("x", 1, "INFO", "settings/checkup")));
        assertEquals("#/home", Alerts.page(alert("x", 1, "INFO", "javascript:alert(1)")));
    }

    @Test
    public void offOrRefused() throws Exception {
        Alerts.sp(c).edit().putBoolean("on", false).commit();
        Alerts.check(c);
        assertTrue(hub.got.isEmpty());
        Alerts.sp(c).edit().putBoolean("on", true).commit();
        hub.status = 404;
        Alerts.check(c);
        assertEquals("RaidPilot on the server needs an update for this", Alerts.trouble(c));
        hub.status = 200;
        says();
        Alerts.check(c);
        assertEquals("", Alerts.trouble(c));
    }

    @Test
    public void papersAndNotes() throws Exception {
        assertTrue(ClipClient.of(c).addDocument("Bill 1.pdf", Transfer.of(new byte[]{1, 2}), 2, "application/pdf"));
        assertTrue(hub.got.get(0), hub.got.get(0).startsWith("/api/documents?name=Bill+1.pdf "));
        hub.says.put("/api/documents?name=b.pdf", "{\"ok\":true,\"had\":true}");
        assertFalse(ClipClient.of(c).addDocument("b.pdf", Transfer.of(new byte[]{1}), 1, "application/pdf"));
        ClipClient.of(c).shareNote(null, "https://example.com", true);
        assertEquals("https://example.com", hub.said(2).getString("text"));
        assertTrue(hub.said(2).getBoolean("add"));
    }

    @Test
    public void severalFilesToDocuments() throws Exception {
        hub.says.put("/api/share/targets", "{\"documents\":true,\"notes\":true,\"shelf\":true,\"flowchat\":true}");
        ArrayList<Uri> l = new ArrayList<>();
        for (String n : new String[]{"a.pdf", "b.pdf", "c.pdf"}) {
            Uri u = Uri.parse("content://papers/" + n);
            Shadows.shadowOf(c.getContentResolver()).registerInputStreamSupplier(u, () -> new ByteArrayInputStream(n.getBytes())); // a phone gives a new one each time
            l.add(u);
        }
        hub.says.put("/api/documents?name=b.pdf", "{\"ok\":true,\"had\":true}");
        ClipSendActivity a = Robolectric.buildActivity(ClipSendActivity.class, new Intent(c, ClipSendActivity.class).setAction(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf").putParcelableArrayListExtra(Intent.EXTRA_STREAM, l)).setup().get();
        android.app.AlertDialog d = null;
        for (int i = 0; i < 200 && d == null; i++) { Thread.sleep(20); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog(); }
        assertEquals("Share 3 files", Shadows.shadowOf(d).getTitle().toString());
        CharSequence[] items = Shadows.shadowOf(d).getItems();
        assertEquals("Flowchat takes one at a time", 2, items.length);
        assertEquals("Documents: keep it with your papers", items[0].toString());
        Shadows.shadowOf(d).clickOnItem(0);
        for (int i = 0; i < 200 && !a.isFinishing(); i++) { Thread.sleep(20); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); }
        assertEquals("2 added to Documents, 1 already there", ShadowToast.getTextOfLatestToast());
        assertTrue(hub.got.toString(), hub.got.toString().contains("/api/documents?name=a.pdf a.pdf") && hub.got.toString().contains("/api/documents?name=c.pdf c.pdf"));
    }

    @Test
    public void wakesTheOnlyOne() throws Exception {
        hub.says.put("/api/wake", "{\"computers\":[{\"id\":\"1c:69:7a:aa:bb:cc\",\"name\":\"Office PC\"}]}");
        hub.says.put("/api/wake/1c%3A69%3A7a%3Aaa%3Abb%3Acc", "{\"ok\":true,\"text\":\"The signal is on its way to Office PC.\"}");
        WakeActivity a = Robolectric.buildActivity(WakeActivity.class).setup().get();
        for (int i = 0; i < 200 && !a.isFinishing(); i++) { Thread.sleep(20); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); }
        assertEquals("The signal is on its way to Office PC.", ShadowToast.getTextOfLatestToast());
        assertEquals("Office PC  ·  seems to be on", WakeActivity.label(new JSONObject().put("name", "Office PC").put("here", true)));
    }

    @Test
    public void scanOpensTheScanner() throws Exception {
        assertNull("a hub without Documents", Go.find(c, "do:scan"));
        Hub.saveMe(c, new JSONObject().put("menu", new JSONArray()
                .put(new JSONObject().put("id", "documents").put("name", "Documents").put("path", ""))
                .put(new JSONObject().put("id", "homenet").put("name", "Home network").put("path", ""))));
        assertEquals("Scan a paper", Go.find(c, "do:scan").name);
        assertEquals("Wake a PC", Go.find(c, "do:wake").name);
        Go.run(c, "do:scan");
        Intent i = Shadows.shadowOf((Application) c).getNextStartedActivity();
        assertEquals("#/documents/scan", i.getStringExtra("go"));
        assertTrue("#/documents/scan".matches(BrowseActivity.PAGE) && !"#/a/b/c".matches(BrowseActivity.PAGE) && !"#/a/../b".matches(BrowseActivity.PAGE));
        assertNull(Uri.parse("#/documents/scan").getScheme());
    }
}
