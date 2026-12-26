package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which addresses may open inside the app, next to the hub's sign-in. Plain Java. */
public class HubUrlTest {
    private static final String HUB = "https://hub.example.com";

    @Test
    public void theHubsOwnPagesOpenInside() {
        for (String u : new String[]{HUB, HUB + "/", HUB + "/login?next=%2F", HUB + ":443/app/shelf/", "https://HUB.example.com/#/settings",
                HUB + "?x=1", HUB + "#/home"})
            assertTrue(u, HubUrl.inside(HUB, u));
        assertTrue(HubUrl.inside("http://192.168.1.10:8080", "http://192.168.1.10:8080/app/flowchat/"));
        assertTrue(HubUrl.inside("http://[fd00::10]:8080", "http://[fd00::10]:8080/"));
        assertTrue(HubUrl.inside("https://bücher.example", "https://xn--bcher-kva.example/"));
    }

    @Test
    public void lookalikesOpenInTheBrowser() {
        for (String u : new String[]{
                "https://hub.example.com.evil.example/", "https://evil.example/https://hub.example.com/", "https://hub.example.com@evil.example/",
                "https://hub.example.com:443@evil.example/", "https://evil.example\\@hub.example.com/", "https://hub.example.com:8443/",
                "http://hub.example.com/", "https://sub.hub.example.com/", "https://hub.example.com%2eevil.example/", "https://hub.example.com:0/",
                "https://hub.example.com:99999/", "https:///hub.example.com/", "//hub.example.com/", "", "about:blank",
                "file:///data/data/app.shelf.sync/shared_prefs/clip.xml", "content://app.shelf.sync.clipimages/x", "javascript:alert(1)",
                "data:text/html,hi", "blob:https://hub.example.com/1", "intent://hub.example.com/#Intent;end", " https://hub.example.com/"})
            assertFalse(u, HubUrl.inside(HUB, u));
        assertFalse(HubUrl.inside(HUB, null));
        assertFalse(HubUrl.inside("", ""));
        assertFalse(HubUrl.inside(null, null));
    }

    @Test
    public void aShelfAddressKeepsToItsFolder() {
        String shelf = HUB + "/app/shelf";
        assertTrue(HubUrl.inside(shelf, shelf));
        assertTrue(HubUrl.inside(shelf, shelf + "/files/a.mp4"));
        assertTrue(HubUrl.inside(shelf + "/", shelf + "?p=1"));
        assertFalse(HubUrl.inside(shelf, HUB + "/"));
        assertFalse(HubUrl.inside(shelf, HUB + "/app/shelfish/"));
        assertFalse(HubUrl.inside(shelf, HUB + "/#/app/shelf/"));
    }

    @Test
    public void originsAndPages() {
        assertEquals("https://hub.example.com:443", HubUrl.origin(HUB + "/x"));
        assertEquals("http://192.168.1.10:80", HubUrl.origin("HTTP://192.168.1.10"));
        assertNull(HubUrl.origin("https://a b/"));
        assertEquals("/login", HubUrl.path(HUB + "/login?next=/#x"));
        assertEquals("/", HubUrl.path(HUB + "#/a/b"));
        assertEquals("#/home", HubUrl.page(HUB + "/"));
        assertEquals("#/home", HubUrl.page(HUB + "/#/"));
        assertEquals("#/settings", HubUrl.page(HUB + "/#/settings/gateway"));
        assertEquals("app:shelf", HubUrl.page(HUB + "/#/app/shelf"));
    }

    @Test
    public void downloadNamesStayInDownloads() {
        assertEquals("Résumé +1.pdf", HubUrl.named("attachment; filename=\"x.pdf\"; filename*=UTF-8''R%C3%A9sum%C3%A9%20+1.pdf", null));
        assertEquals("S71Hub.exe", HubUrl.named("attachment; filename=\"S71Hub.exe\"", "https://hub.example.com/api/clip/download/windows"));
        assertEquals("my set.ps1", HubUrl.named("attachment; filename=\"my set.ps1\"", null));
        assertEquals("plain.zip", HubUrl.named("attachment;filename=plain.zip", null));
        assertEquals("a; _b_.txt", HubUrl.named("attachment; filename=\"a; \\\"b\\\".txt\"", null));
        assertEquals("x.txt", HubUrl.named("attachment; filename*=UTF-8''%zz; filename=x.txt", null));
        assertEquals("s71-panic.plg", HubUrl.named(null, "https://hub.example.com/files/s71-panic.plg?v=2"));
        assertEquals("a b.exe", HubUrl.named("attachment", "https://hub.example.com/x/a%20b.exe"));
        assertNull(HubUrl.named(null, "https://hub.example.com/api/clip/download/windows"));
        assertNull(HubUrl.named(null, null));
        assertEquals("_etc_passwd", HubUrl.named("attachment; filename*=UTF-8''..%2F..%2Fetc%2Fpasswd", null).replaceFirst("^_\\.\\.", ""));
        assertEquals("a_b.txt", HubUrl.fileName("a/b.txt"));
        assertEquals("hidden", HubUrl.fileName(".hidden"));
        assertEquals("download", HubUrl.fileName("  "));
        String longName = HubUrl.fileName("x".repeat(300) + ".opml");
        assertEquals(120, longName.length());
        assertTrue(longName.endsWith(".opml"));
    }

    @Test
    public void linksGoToTheirSection() {
        java.util.Map<String, String> apps = new java.util.LinkedHashMap<>();
        apps.put("app:shelf", "/app/shelf/");
        apps.put("app:fastdav", "/app/fastdav/.fastdav/");
        String h = "https://hub.example.com";
        // the sign-in page belongs to the hub's own web view, from anywhere else
        assertEquals("login", HubUrl.section(h + "/login?next=%2F", "app:shelf", apps));
        assertEquals("login", HubUrl.section(h + "/login", "win:1", apps));
        assertNull(HubUrl.section(h + "/login", "hub", apps));
        assertNull(HubUrl.section(h + "/login/approve#x", "hub", apps));
        // hub pages
        assertEquals("#/settings", HubUrl.section(h + "/#/settings/gateway", "app:shelf", apps));
        assertEquals("#/home", HubUrl.section(h, "app:shelf", apps));
        assertEquals("app:shelf", HubUrl.section(h + "/#/app/shelf", "app:fastdav", apps));
        assertNull(HubUrl.section(h + "/#/settings", "hub", apps));
        assertEquals("open", HubUrl.section(h + "/open#https://example.org/", "app:shelf", apps));
        // apps
        assertEquals("app:shelf", HubUrl.section(h + "/app/shelf", "hub", apps));
        assertEquals("app:shelf", HubUrl.section(h + "/app/shelf/#/Photos", "app:fastdav", apps));
        assertNull(HubUrl.section(h + "/app/shelf/files/a.jpg", "app:shelf", apps));
        assertNull(HubUrl.section(h + "/app/shelfish/", "hub", apps));
        assertNull(HubUrl.section(h + "/api/downloads/windows", "hub", apps));
        // a photo in a window of its own stays there; the app's front page doesn't
        assertNull(HubUrl.section(h + "/app/shelf/files/a.jpg", "win:2", apps));
        assertEquals("app:shelf", HubUrl.section(h + "/app/shelf/", "win:2", apps));
    }

    @Test
    public void onlyAFewKindsOfLinksLeaveTheApp() {
        assertTrue(HubUrl.leaves("https://example.org/", false));
        for (String u : new String[]{"davx5://hub.example.com/dav/", "caldav://hub.example.com/dav/", "DAVX5://x", "mailto:a@example.com", "magnet:?xt=urn:btih:0"}) {
            assertTrue(u, HubUrl.leaves(u, true));
            assertFalse(u + " without a tap", HubUrl.leaves(u, false));
        }
        for (String u : new String[]{"intent://x#Intent;scheme=https;end", "file:///sdcard/a", "content://app.shelf.sync.clipimages/1", "javascript:alert(1)", "data:text/html,x",
                "blob:https://hub.example.com/1", "about:blank", "s71hub:approve?request=1", "android-app://x", "market://x", "caldavs://x", "xdavx5://x", ""})
            assertFalse(u, HubUrl.leaves(u, true));
    }

    @Test public void onlyTheHubsOwnPageIsThatPage() {
        for (String u : new String[]{"https://hub.example.com/#/places", "https://hub.example.com/?x=1#/places", "https://hub.example.com/#/places/12", "https://hub.example.com:443/#/places"})
            assertTrue(u, HubUrl.isPage("https://hub.example.com", u, "places"));
        assertTrue(HubUrl.isPage("http://10.0.2.2:8080", "http://10.0.2.2:8080/#/places", "places"));
        for (String u : new String[]{"https://hub.example.com/app/flowchat/#/places", "https://evil.example/#/places", "https://hub.example.com@evil.example/#/places", "https://hub.example.com/#/placesx", "https://hub.example.com/#/clip?x=#/places", "https://hub.example.com/", "about:blank", null})
            assertFalse(String.valueOf(u), HubUrl.isPage("https://hub.example.com", u, "places"));
    }

    @Test public void aPageInsideAnAppIsNotThatApp() {
        java.util.Map<String, String> apps = new java.util.LinkedHashMap<>();
        apps.put("app:flowchat", "/app/flowchat/");
        apps.put("app:notes", "/app/flowchat/notes/");
        apps.put("app:shelf", "/app/shelf/");
        String h = "https://hub.example.com/app/";
        assertEquals("app:notes", HubUrl.section(h + "flowchat/notes/#a.md", "app:flowchat", apps));
        assertEquals("app:notes", HubUrl.section(h + "flowchat/notes/", "hub", apps));
        assertNull(HubUrl.section(h + "flowchat/notes/#b.md", "app:notes", apps));
        assertNull(HubUrl.section(h + "flowchat/api/notefiles/export", "app:notes", apps));
        assertEquals("app:flowchat", HubUrl.section(h + "flowchat/", "app:notes", apps));
        assertEquals("app:shelf", HubUrl.section(h + "shelf/?p=/x", "app:notes", apps));
        assertNull(HubUrl.section(h + "flowchat/api/file/1", "app:flowchat", apps));
        assertEquals("app:flowchat", HubUrl.section(h + "flowchat/api/file/1", "hub", apps));
        assertNull(HubUrl.section(h + "flowchat/api/file/1", "win:1", apps));
        assertEquals("app:notes", HubUrl.section(h + "flowchat/notes", "win:1", apps));
        assertNull(HubUrl.section(h + "flowchatty/", "hub", apps));
    }
}
