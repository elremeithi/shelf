package app.shelf.sync;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.*;

/**
 * Drives the app's casting code against simulated TVs (src/test/fakes/fake_tvs.py):
 *   python3 src/test/fakes/fake_tvs.py /tmp/x &   then   FAKE_TVS=1 ./gradlew testDebugUnitTest
 */
public class TvProtocolsTest {
    static final String SHELF = "http://192.168.1.5:8080";
    final TvPlayer.Wait fast = ms -> Thread.sleep(50);

    @Before
    public void setUp() throws Exception {
        Assume.assumeTrue("start fake_tvs.py and set FAKE_TVS=1", "1".equals(System.getenv("FAKE_TVS")));
        get("http://127.0.0.1:18300/reset");
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        return ShelfClient.readAll(c.getInputStream());
    }

    static JSONArray log(String dev) throws Exception { return new JSONObject(get("http://127.0.0.1:18300/log")).getJSONArray(dev); }

    /** A cast link as the server returns it. */
    static JSONObject link(String name, String kind, String mime) throws Exception {
        String p = "%2FMovies%2F" + name.replace(" ", "%20");
        JSONObject l = new JSONObject().put("name", name).put("kind", kind).put("mime", mime)
                .put("file", "/files/Movies/" + name.replace(" ", "%20") + "?ct=1799.sig%2Bx")
                .put("thumb", "/api/thumb?p=" + p + "&s=l&ct=1799.sig%2Bx");
        if (!kind.equals("i")) {
            l.put("hls", "/api/hls/index.m3u8?p=" + p + "&q=src&ct=1799.sig%2Bx");
            l.put("stream", (kind.equals("a") ? "/api/stream.mp3?p=" : "/api/stream.ts?p=") + p + "&ct=1799.sig%2Bx");
        }
        return l;
    }

    @Test
    public void ssdpFindsDlnaAndRoku() throws Exception {
        Map<String, String> found = new ConcurrentHashMap<>();
        TvSsdp.search(InetAddress.getByName("127.0.0.1"), 11900, 1500, (st, loc) -> found.put(st, loc));
        assertEquals("http://127.0.0.1:18200/desc.xml", found.get(TvSsdp.RENDERER));
        assertEquals("http://127.0.0.1:18060/", found.get(TvSsdp.ROKU));
    }

    @Test
    public void dlnaPlaysControlsAndFallsBack() throws Exception {
        TvDlna tv = new TvDlna("http://127.0.0.1:18200/desc.xml");
        tv.connect();
        assertEquals("Living Room TV", tv.name());
        assertEquals("dlna:uuid:fake-dlna-1", tv.id());

        TvPlayer.Played p = TvPlayer.play(tv, SHELF, link("Holiday & Co.mkv", "v", "video/x-matroska"), "Holiday & Co.mkv", false, fast);
        assertFalse(p.converted); // DLNA TVs get the original first
        JSONArray l = log("dlna");
        JSONObject set = find(l, "SetAVTransportURI");
        // The "&" in the URL survives the XML escaping of the SOAP call and the DIDL inside it.
        assertEquals(SHELF + "/files/Movies/Holiday%20&%20Co.mkv?ct=1799.sig%2Bx", set.getJSONObject("args").getString("CurrentURI"));
        assertEquals("object.item.videoItem", set.getString("class"));
        assertEquals("Holiday & Co.mkv", set.getString("title"));
        assertTrue(set.getString("protocolInfo").startsWith("http-get:*:video/x-matroska:DLNA.ORG_OP=01"));
        assertEquals("PLAYING", tv.status().state);

        tv.pause();
        assertEquals("PAUSED", tv.status().state);
        tv.seek(65_000);
        assertEquals("0:01:05", find(log("dlna"), "Seek").getJSONObject("args").getString("Target"));
        TvRenderer.Status s = tv.status();
        assertEquals(65_000, s.positionMs);
        assertEquals(120_000, s.durationMs);
        tv.volume(+1);
        assertEquals("22", find(log("dlna"), "SetVolume").getJSONObject("args").getString("DesiredVolume"));

        // The TV refuses the original: the converted stream is sent instead.
        p = TvPlayer.play(tv, SHELF, link("fail-me.wmv", "v", "video/x-ms-wmv"), "fail-me.wmv", false, fast);
        assertTrue(p.converted);
        assertTrue(p.note, p.note.contains("Illegal MIME-type"));
        JSONObject last = lastOf(log("dlna"), "SetAVTransportURI");
        assertTrue(last.getJSONObject("args").getString("CurrentURI").startsWith(SHELF + "/api/stream.ts?p="));
        assertTrue(last.getString("protocolInfo").contains("video/mp2t:DLNA.ORG_OP=00;DLNA.ORG_CI=1"));
    }

    @Test
    public void googleCastPlaysControlsAndFallsBack() throws Exception {
        TvCast tv = new TvCast("127.0.0.1", 18009, "Kitchen Chromecast", "abc");
        try {
            TvPlayer.Played p = TvPlayer.play(tv, SHELF, link("clip.mp4", "v", "video/mp4"), "clip.mp4", false, fast);
            assertFalse(p.converted);
            TvRenderer.Status s = tv.status();
            assertEquals("PLAYING", s.state);
            assertEquals(120_500, s.durationMs);
            tv.pause();
            assertEquals("PAUSED", tv.status().state);
            tv.seek(30_000);
            s = tv.status();
            assertEquals(30_000, s.positionMs);
            assertEquals("duration is remembered when later statuses omit it", 120_500, s.durationMs);
            tv.volume(+1);

            // A format the Default Media Receiver cannot play goes straight to HLS.
            p = TvPlayer.play(tv, SHELF, link("old.avi", "v", "video/x-msvideo"), "old.avi", false, fast);
            assertTrue(p.converted);
            // An MP4 the TV refuses falls back to HLS too.
            p = TvPlayer.play(tv, SHELF, link("fail-me.mp4", "v", "video/mp4"), "fail-me.mp4", false, fast);
            assertTrue(p.converted);
            assertTrue(p.note, p.note.contains("load failed"));
            tv.stop();
        } finally {
            tv.close();
        }
        Thread.sleep(300);
        JSONArray l = log("cast");
        List<String> types = new ArrayList<>();
        for (int i = 0; i < l.length(); i++) types.add(l.getJSONObject(i).getJSONObject("payload").optString("type"));
        assertEquals("CONNECT", types.get(0));
        assertTrue("answers the receiver's PING", types.contains("PONG"));
        assertTrue(types.contains("LAUNCH"));
        JSONObject launch = lastType(l, "LAUNCH");
        assertEquals("CC1AD845", launch.getJSONObject("payload").getString("appId"));
        assertEquals("receiver-0", launch.getString("dst"));

        List<JSONObject> loads = allType(l, "LOAD");
        assertEquals(4, loads.size());
        JSONObject first = loads.get(0).getJSONObject("payload").getJSONObject("media");
        assertEquals("web-5", loads.get(0).getString("dst")); // sent to the launched app, not the receiver
        assertEquals(SHELF + "/files/Movies/clip.mp4?ct=1799.sig%2Bx", first.getString("contentId"));
        assertEquals("video/mp4", first.getString("contentType"));
        assertEquals(SHELF + "/api/thumb?p=%2FMovies%2Fclip.mp4&s=l&ct=1799.sig%2Bx", first.getJSONObject("metadata").getJSONArray("images").getJSONObject(0).getString("url"));
        JSONObject avi = loads.get(1).getJSONObject("payload").getJSONObject("media");
        assertEquals("application/x-mpegURL", avi.getString("contentType"));
        assertTrue(avi.getString("contentId").startsWith(SHELF + "/api/hls/index.m3u8?"));
        assertTrue(loads.get(3).getJSONObject("payload").getJSONObject("media").getString("contentId").contains("/api/hls/"));

        assertEquals(0.55, lastType(l, "SET_VOLUME").getJSONObject("payload").getJSONObject("volume").getDouble("level"), 1e-9);
        assertEquals(30.0, lastType(l, "SEEK").getJSONObject("payload").getDouble("currentTime"), 1e-9);
        assertEquals("sess-1", lastType(l, "STOP").getJSONObject("payload").getString("sessionId"));
    }

    @Test
    public void rokuPlaysAndControls() throws Exception {
        TvRoku tv = new TvRoku("http://127.0.0.1:18060/");
        tv.connect();
        assertEquals("Bedroom Roku", tv.name());
        assertEquals("roku:X123", tv.id());
        TvPlayer.play(tv, SHELF, link("trip.mp4", "v", "video/mp4"), "trip.mp4", false, fast);
        JSONObject in = log("roku").getJSONObject(0);
        assertEquals("/input/15985", in.getString("path"));
        JSONObject q = in.getJSONObject("query");
        assertEquals("v", q.getString("t"));
        assertEquals(SHELF + "/files/Movies/trip.mp4?ct=1799.sig%2Bx", q.getString("u"));
        assertEquals("mp4", q.getString("videoFormat"));
        assertEquals("trip.mp4", q.getString("videoName"));
        TvRenderer.Status s = tv.status();
        assertEquals("PLAYING", s.state);
        assertEquals(15_000, s.positionMs);
        tv.pause();
        assertEquals("PAUSED", tv.status().state);
        assertFalse(tv.canSeek());
        // A HEIC photo goes as the server's JPEG version.
        TvPlayer.play(tv, SHELF, link("IMG_1.heic", "i", "image/heic"), "IMG_1.heic", false, fast);
        JSONObject photo = lastPath(log("roku"), "/input/15985").getJSONObject("query");
        assertEquals("p", photo.getString("t"));
        assertTrue(photo.getString("u").startsWith(SHELF + "/api/thumb?"));
    }

    // ---- helpers -----------------------------------------------------------------

    static JSONObject find(JSONArray a, String action) throws Exception {
        for (int i = 0; i < a.length(); i++) if (action.equals(a.getJSONObject(i).optString("action"))) return a.getJSONObject(i);
        throw new AssertionError("no " + action + " in " + a);
    }

    static JSONObject lastOf(JSONArray a, String action) throws Exception {
        for (int i = a.length() - 1; i >= 0; i--) if (action.equals(a.getJSONObject(i).optString("action"))) return a.getJSONObject(i);
        throw new AssertionError("no " + action);
    }

    static JSONObject lastPath(JSONArray a, String path) throws Exception {
        for (int i = a.length() - 1; i >= 0; i--) if (path.equals(a.getJSONObject(i).optString("path"))) return a.getJSONObject(i);
        throw new AssertionError("no " + path);
    }

    static List<JSONObject> allType(JSONArray a, String type) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) if (type.equals(a.getJSONObject(i).getJSONObject("payload").optString("type"))) out.add(a.getJSONObject(i));
        return out;
    }

    static JSONObject lastType(JSONArray a, String type) throws Exception {
        List<JSONObject> all = allType(a, type);
        if (all.isEmpty()) throw new AssertionError("no " + type);
        return all.get(all.size() - 1);
    }
}
