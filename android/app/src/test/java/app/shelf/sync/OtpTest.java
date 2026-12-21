package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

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
        assertEquals("", Otp.detect("Kod: 991122", null));
        assertEquals("991122", Otp.detect("Kod: 991122", List.of("kod")));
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
