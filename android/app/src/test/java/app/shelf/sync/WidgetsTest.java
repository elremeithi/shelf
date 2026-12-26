package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What the widgets show, which addresses they may ask by themselves, and the shortcuts' names and icons. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WidgetsTest {
    private Context c;

    @Before
    public void setUp() throws Exception {
        c = RuntimeEnvironment.getApplication();
        Hub.saveAddresses(c, "https://hub.example.com", "http://192.168.1.5:8480");
        Hub.saveMe(c, new JSONObject().put("user", "admin").put("menu", new JSONArray()
                .put(new JSONObject().put("id", "shelf").put("name", "Shelf").put("path", "/app/shelf/"))
                .put(new JSONObject().put("id", "pihole").put("name", "Pi-hole").put("path", ""))
                .put(new JSONObject().put("id", "brandnew").put("name", "Brand new").put("path", "/app/brandnew/"))));
    }

    private void figures(long at, String why, String json) throws Exception {
        Widgets.sp(c).edit().putString("glance", new JSONObject(json).put("at", at).put("why", why).toString()).commit();
    }

    private View show(RemoteViews v) { return v.apply(c, new FrameLayout(c)); }

    private static String text(View v, int id) { return String.valueOf(((TextView) v.findViewById(id)).getText()); }

    @Test
    public void aWidgetByItselfAsksOnlyOverHttps() {
        List<String> all = Arrays.asList("https://hub.example.com", "http://192.168.1.5:8480", "HTTPS://hub2.example.com/", "https://a@evil.example");
        assertEquals(Arrays.asList("https://hub.example.com", "HTTPS://hub2.example.com/"), Widgets.addresses(all, false));
        assertEquals(Arrays.asList("https://hub.example.com", "http://192.168.1.5:8480", "HTTPS://hub2.example.com/"), Widgets.addresses(all, true));
        assertTrue(Widgets.addresses(Collections.singletonList("http://10.0.2.2:8080"), false).isEmpty());
    }

    @Test
    public void server() throws Exception {
        long now = System.currentTimeMillis();
        figures(now, "", "{server:{level:'warn',text:'Parity check running',used:62,total:100,hot:46,cpu:17.6,mem:41.2,running:52,containers:54,alerts:2},torrents:{down:12300000,up:0,active:1}}");
        View v = show(Widgets.server(c, true));
        assertEquals("Parity check running", text(v, R.id.title));
        assertEquals("18%", text(v, R.id.cpu_text));
        assertEquals(41, ((ProgressBar) v.findViewById(R.id.mem_bar)).getProgress());
        assertEquals("62%", text(v, R.id.sto_text));
        assertEquals("2 alerts · 52 of 54 containers running · 46° disks · ↓ 12 MB/s", text(v, R.id.foot));
        assertEquals("2 alerts · CPU 18% · memory 41% · storage 62%", text(show(Widgets.server(c, false)), R.id.foot));
        // Without the processor's figure its line goes, and old figures say when they're from.
        figures(now - 3 * 3600_000, "", "{server:{level:'ok',text:'All systems normal',mem:41.2}}");
        v = show(Widgets.server(c, true));
        assertEquals(View.GONE, v.findViewById(R.id.cpu_row).getVisibility());
        assertTrue(text(v, R.id.foot), text(v, R.id.foot).startsWith("At "));
    }

    @Test
    public void whatItSaysWithoutFigures() throws Exception {
        long now = System.currentTimeMillis();
        figures(now, "", "{server:{error:'connect the hub to Unraid first'}}");
        assertEquals("Connect the hub to Unraid first", text(show(Widgets.server(c, true)), R.id.foot));
        figures(now, "out", "{server:{level:'ok',text:'All systems normal'}}");
        assertEquals("Tap to sign in to your hub", text(show(Widgets.server(c, false)), R.id.foot));
        figures(now, "old", "{}");
        assertEquals("Update the hub container to see this", text(show(Widgets.pihole(c)), R.id.foot));
        figures(now, "away", "{}");
        assertEquals("Your hub isn't answering", text(show(Widgets.pihole(c)), R.id.foot));
        assertEquals("Try again", text(show(Widgets.pihole(c)), R.id.act));
    }

    @Test
    public void pihole() throws Exception {
        long now = System.currentTimeMillis();
        figures(now, "", "{pihole:{on:true,queries:7497,blocked:2586,percent:34.49}}");
        View v = show(Widgets.pihole(c));
        assertEquals("34.5% blocked", text(v, R.id.title));
        assertEquals("2,586 of 7,497 lookups, 24 h", text(v, R.id.foot));
        assertEquals("Pause 5 min", text(v, R.id.act));
        figures(now, "", "{pihole:{on:false,queries:7497,blocked:2586,percent:34.49,timer:240}}");
        v = show(Widgets.pihole(c));
        assertEquals("Not blocking", text(v, R.id.title));
        assertTrue(text(v, R.id.foot).startsWith("On again at "));
        assertEquals("Turn on", text(v, R.id.act));
        // The pause is over by now, although the hub hasn't been asked since.
        figures(now - 300_000, "", "{pihole:{on:false,queries:7497,blocked:2586,percent:34.49,timer:240}}");
        assertEquals("Pause 5 min", text(show(Widgets.pihole(c)), R.id.act));
    }

    @Test
    public void copiesShowButCodesDoNot() throws Exception {
        ClipClient.sp(c).edit().putString("hub", "https://hub.example.com").putString("token", "t").putBoolean("on", true).commit();
        assertTrue(Widgets.clipOn(c));
        synchronized (ClipService.items) {
            ClipService.items.clear();
            ClipService.items.add(new JSONObject().put("id", "0123456789abcdef").put("kind", "text").put("text", "hello\n  there").put("from", "PC").put("fromId", "x"));
            ClipService.items.add(new JSONObject().put("id", "1123456789abcdef").put("kind", "otp").put("text", "Your code is 123456").put("code", "123456").put("from", "PC").put("fromId", "x"));
        }
        List<RemoteViews> l = WidgetList.lines(c, "clip", 1);
        assertEquals("hello there", text(show(l.get(0)), R.id.name));
        assertEquals("One-time code", text(show(l.get(1)), R.id.name));
        assertFalse(text(show(l.get(1)), R.id.more).contains("123456"));
    }

    @Test
    public void appsAndTheirChoice() {
        assertEquals(3, WidgetList.lines(c, "apps", 7).size());
        assertEquals("Shelf", text(show(WidgetList.lines(c, "apps", 7).get(0)), R.id.name));
        Widgets.sp(c).edit().putString("pick:7", new JSONArray(Arrays.asList("app:shelf", "do:send", "#/settings", "app:gone")).toString()).commit();
        assertEquals(3, WidgetList.lines(c, "apps", 7).size()); // the one that's gone leaves no gap
    }

    @Test
    public void everyTargetHasItsOwnNameAndIcon() {
        Set<String> ids = new HashSet<>();
        for (Go.Target t : Go.all(c)) {
            assertTrue(t.id() + " twice", ids.add(t.id()));
            assertNotNull(c.getDrawable(t.icon));
            Bitmap b = Go.picture(c, t);
            assertEquals(b.getWidth(), b.getHeight());
            assertEquals(t.key, Go.intent(c, t.key).getStringExtra("go"));
        }
        assertEquals("go-shelf", Go.find(c, "app:shelf").id());
        assertEquals("go-pihole", Go.find(c, "#/pihole").id());
        assertEquals("go-do-send", Go.find(c, "do:send").id());
        assertNull(Go.find(c, "app:gone"));
        for (Go.Target t : Go.all(c)) {
            if (t.key.equals("do:sync")) continue; // opens nothing
            Go.run(c, t.key);
            assertNotNull(t.key + " opens nothing", Shadows.shadowOf((Application) c).getNextStartedActivity());
        }
    }

    /** Signed in for the clipboard, Places has a screen of its own on the phone; it's among the apps either way, once. */
    @Test
    public void placesIsAmongTheApps() throws Exception {
        assertEquals(Go.Kind.PHONE, Go.find(c, "do:places").kind); // a hub without it
        Hub.saveMe(c, new JSONObject().put("menu", new JSONArray()
                .put(new JSONObject().put("id", "shelf").put("name", "Shelf").put("path", "/app/shelf/"))
                .put(new JSONObject().put("id", "places").put("name", "Places").put("path", ""))));
        Widgets.sp(c).edit().putString("pick:7", "[\"#/places\"]").commit(); // chosen before the phone signed in
        for (String key : new String[]{"#/places", "do:places"}) {
            if (key.equals("do:places")) ClipClient.sp(c).edit().putString("hub", "https://hub.example.com").putString("token", "t").commit();
            int n = 0;
            for (Go.Target t : Go.all(c)) if (t.name.equals("Places")) { n++; assertEquals(key, t.key); assertEquals(Go.Kind.APP, t.kind); }
            assertEquals(1, n);
            assertEquals("go-places", Go.find(c, "#/places").id()); // held in the menu, or from the page's own menu
            assertEquals(key, Go.find(c, "#/places").key);
            assertEquals(2, Widgets.apps(c, 1).size());
            assertEquals(key, Widgets.apps(c, 7).get(0).key);
        }
    }

    @Test
    public void signingOutTakesTheFiguresAway() throws Exception {
        figures(1, "", "{server:{level:'ok'}}");
        Hub.forget(c);
        assertEquals(0, Widgets.glance(c).length());
        assertTrue(Widgets.apps(c, 7).isEmpty());
        assertTrue(ViewGroup.class.isInstance(show(Widgets.server(c, true))));
    }
}
