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
        assertEquals("Résumé +1.pdf", HubUrl.named("attachment; filename=\"x.pdf\"; filename*=UTF-8''R%C3%A9sum%C3%A9%20+1.pdf"));
        assertNull(HubUrl.named("attachment; filename=\"x.pdf\""));
        assertNull(HubUrl.named(null));
        assertEquals("_etc_passwd", HubUrl.named("attachment; filename*=UTF-8''..%2F..%2Fetc%2Fpasswd").replaceFirst("^_\\.\\.", ""));
        assertEquals("a_b.txt", HubUrl.fileName("a/b.txt"));
        assertEquals("hidden", HubUrl.fileName(".hidden"));
        assertEquals("download", HubUrl.fileName("  "));
        String longName = HubUrl.fileName("x".repeat(300) + ".opml");
        assertEquals(120, longName.length());
        assertTrue(longName.endsWith(".opml"));
    }
}
