package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Which addresses Fastmail's own screen shows, and on which devices. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FastmailTest {
    private static Uri u(String s) { return Uri.parse(s); }

    @Test
    public void addresses() {
        for (String s : new String[]{"https://app.fastmail.com/", "https://www.fastmail.com/login", "https://APP.Fastmail.com:443/mail/Inbox"}) assertTrue(s, FastmailActivity.own(u(s)));
        for (String s : new String[]{"http://app.fastmail.com/", "https://evilfastmail.com/", "https://app.fastmail.com.example.com/", "https://app.fastmail.com@example.com/", "https://x@app.fastmail.com/",
                "https://app.fastmail.com:8443/", "https://www.fastmail.help/", "https://a.fastmailusercontent.com/", "javascript:alert(1)", "about:blank"}) assertFalse(s, FastmailActivity.own(u(s)));
        assertTrue(FastmailActivity.attachment(u("https://www.fastmailusercontent.com/jmap/download/a.pdf")));
        assertFalse(FastmailActivity.attachment(u("https://fastmailusercontent.com.example.com/a.pdf")));
        assertEquals("https://app.fastmail.com/?ui=desktop", FastmailActivity.wide(u("https://app.fastmail.com/?ui=desktop")));
        assertEquals("https://app.fastmail.com/mail/Inbox/?u=1&ui=desktop", FastmailActivity.wide(u("https://app.fastmail.com/mail/Inbox/?u=1")));
        assertEquals(FastmailActivity.HOME, FastmailActivity.wide(u("https://example.com/")));
        assertEquals(FastmailActivity.HOME, FastmailActivity.wide(null));
    }

    @Test
    public void looksLikeAComputer() {
        String want = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
        assertEquals(want, FastmailActivity.computer("Mozilla/5.0 (Linux; Android 15; Pixel Tablet Build/AP4A.250105.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Safari/537.36"));
        assertEquals(want, FastmailActivity.computer("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"));
        assertEquals(want, FastmailActivity.computer(want));
    }

    @Test
    @Config(sdk = 34, qualifiers = "sw800dp")
    public void onATablet() {
        Context c = RuntimeEnvironment.getApplication();
        assertTrue(FastmailActivity.takes(c, u(FastmailActivity.HOME)));
        assertFalse(FastmailActivity.takes(c, u("https://example.com/")));
        assertFalse(FastmailActivity.takes(c, u("https://www.fastmail.com/")));
    }

    @Test
    @Config(sdk = 34, qualifiers = "sw360dp")
    public void aPhoneHasFastmailsApp() { assertFalse(FastmailActivity.takes(RuntimeEnvironment.getApplication(), u(FastmailActivity.HOME))); }
}
