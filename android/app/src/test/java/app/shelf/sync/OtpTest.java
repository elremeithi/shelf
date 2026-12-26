package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The same cases as the hub's TestDetectOTP (hub/clip_test.go): phone and hub must agree. */
public class OtpTest {
    @Test
    public void detectsLikeTheHub() {
        String[][] cases = {
                {"Your verification code is 482913. Don't share it.", "482913"},
                {"G-583021 is your Google verification code.", "583021"},
                {"Use 123-456 to sign in to Contoso", "123456"},
                {"رمز التحقق الخاص بك هو 7391", "7391"},
                {"Your OTP for the payment of AED 1250 is 884421", "884421"},
                {"Your login code: 5521 (valid until 2026)", "5521"},
                {"Your code is 004417", "004417"},
                {"Payment of AED 4500 received", ""},
                {"Call me on +971501234567 about the code", ""},
                {"Meeting at 1530 tomorrow", ""},
                {"Order 12345678901 shipped, tracking code inside", ""},
                {"Your bank PIN was changed at 14:32", ""},
                {"AD-ADCBAL\nYour ADCB verification code is 663201", "663201"},
        };
        for (String[] c : cases) assertEquals(c[0], c[1], Otp.detect(c[0], null));
        assertEquals("", Otp.detect("Zylo: 991122", null));
        assertEquals("991122", Otp.detect("Zylo: 991122", List.of("zylo")));
    }

    /** Every message of the hub's own list (hub/otp_cases.json): texts, emails and notifications in some 30 languages. */
    @Test
    public void everyMessageOfTheHubsList() throws Exception {
        String json;
        try (InputStream in = OtpTest.class.getResourceAsStream("/otp_cases.json")) { json = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        JSONArray all = new JSONArray(json);
        assertTrue(all.length() > 300);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            assertEquals(o.getString("text"), o.optString("code"), Otp.detect(o.getString("text"), null));
        }
    }

    @Test
    public void buttonThatOffersTheCode() {
        assertEquals("482913", CodeSender.hinted("Contoso\n482913 ist dein Freigabecode", List.of("Antworten", "482913 kopieren")));
        assertEquals("482913", CodeSender.hinted("Contoso: 482-913", List.of("Copy \"482913\"")));
        assertEquals("482913", CodeSender.hinted("Here you go: 482913", List.of("482913")));
        assertEquals("", CodeSender.hinted("Here you go: 482913", List.of("Reply", "Copy 111222", "Call 482913")));
        assertEquals("", CodeSender.hinted("Order 482913 shipped", List.of("Track order 482913")));
    }

    @Test
    public void whatToLeaveAlone() {
        assertEquals("", Codes.prepared("Lottery! Your code is 482913", List.of("LOTTERY"), List.of()));
        assertEquals("Your code is 482913.  ", Codes.prepared("Your code is 482913. Ref 5521 ref 5521", List.of("bingo"), List.of(" Ref 5521")).replaceAll(" +$", "  "));
        JSONArray l = new JSONArray(List.of(new JSONObject(java.util.Map.of("pkg", "sms", "sender", "Shop")), new JSONObject(java.util.Map.of("pkg", "com.example.game", "sender", ""))));
        assertTrue(Codes.isIgnored(l, "sms", "shop"));
        assertFalse(Codes.isIgnored(l, "sms", "Bank"));
        assertFalse(Codes.isIgnored(l, "sms", ""));
        assertTrue(Codes.isIgnored(l, "com.example.game", "anyone"));
        assertTrue(CodeListener.words("AD-BANK"));
        assertFalse(CodeListener.words("+971 50 123 4567"));
    }

    /** How Android 15's own dump writes notifications. */
    @Test
    public void readsAHiddenNotification() {
        String dump = "  Notification List:\n"
                + "    NotificationRecord(0x0a1: pkg=com.example.shop user=UserHandle{0} id=3 tag=null importance=3 key=0|com.example.shop|3|null|10201: Notification(channel=x))\n"
                + "      uid=10201 userId=0\n      key=0|com.example.shop|3|null|10201\n"
                + "      extras={\n        android.title=String (Shop)\n        android.text=String (Your order (2) is here)\n      }\n"
                + "    NotificationRecord(0x0a2: pkg=com.example.bank user=UserHandle{0} id=7 tag=null importance=4 key=0|com.example.bank|7|null|10202: Notification(channel=y))\n"
                + "      key=0|com.example.bank|7|null|10202\n"
                + "      extras={\n        android.title=String (Example Bank)\n        android.reduced.images=Boolean (true)\n        android.text=String (Your code\nis 482913)\n        android.bigText=SpannableString (Your code\nis 482913)\n      }\n";
        CodeListener.Message m = NotificationDump.find(dump, "0|com.example.bank|7|null|10202");
        assertEquals("Example Bank\nYour code\nis 482913", m.text);
        assertEquals("Example Bank", m.sender);
        assertEquals("Shop\nYour order (2) is here", NotificationDump.find(dump, "0|com.example.shop|3|null|10201").text);
        assertNull(NotificationDump.find(dump, "0|com.example.none|1|null|1"));
    }

    @Test
    public void keepsAppsAwake() throws Exception {
        String list = "system-excidle,com.android.shell,2000\nsystem,com.example.system,10010\nuser,com.example.mail,10123\n";
        assertEquals(java.util.Set.of("com.example.system", "com.example.mail"), Awake.exempt(list));
        assertTrue(Awake.denied("Uid mode: COARSE_LOCATION: ignore\nRUN_ANY_IN_BACKGROUND: ignore; time=+3d2h ago", "RUN_ANY_IN_BACKGROUND"));
        assertFalse(Awake.denied("RUN_ANY_IN_BACKGROUND: allow; rejectTime=+3d", "RUN_ANY_IN_BACKGROUND"));
        assertFalse(Awake.denied("No operations.", "RUN_IN_BACKGROUND"));
        java.util.Map<String, String> phone = new java.util.HashMap<>(java.util.Map.of("appops get com.example.chat", "RUN_IN_BACKGROUND: ignore", "am get-standby-bucket com.example.chat", "40\n"));
        Awake.State s = Awake.look(c -> phone.getOrDefault(c, ""), "com.example.chat", Awake.exempt(list));
        assertEquals(3, s.problems.size());
        phone.put("am get-standby-bucket com.example.mail", "10\n");
        assertTrue(Awake.look(c -> phone.getOrDefault(c, ""), "com.example.mail", Awake.exempt(list)).problems.isEmpty());
        assertTrue(Awake.commands("com.example.mail", 10123, "samsung").contains("dumpsys deviceidle whitelist +com.example.mail"));
        assertTrue(Awake.undo("com.example.mail", 10123).contains("dumpsys deviceidle whitelist -com.example.mail"));
    }

    @Test
    public void blockRules() {
        assertTrue(Otp.blocked("my Password is x", List.of("password")));
        assertTrue(Otp.blocked("card 4111111111111111", List.of("/\\b\\d{16}\\b/")));
        assertFalse(Otp.blocked("hello", List.of("password", "/\\d{16}/", "/[bad/")));
    }

    @Test
    public void hubAddressFromShelf() {
        assertEquals("https://hub.example.com", ClipClient.hubFromShelf("https://hub.example.com/app/shelf/"));
        assertEquals("http://192.168.1.10:8080", ClipClient.hubFromShelf("http://192.168.1.10:8080"));
    }
}
