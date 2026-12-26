package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class PhoneAppsTest {
    private static final String[] PIXEL = {"arm64-v8a", "armeabi-v7a", "armeabi"}, NEW_PIXEL = {"arm64-v8a"};

    private static PhoneApps.App app(long code, String signer, String... parts) {
        PhoneApps.App a = new PhoneApps.App();
        a.pkg = "com.example.reader";
        a.code = code;
        a.signer = signer.repeat(64);
        a.minSdk = 26;
        for (int i = 0; i < parts.length; i++) a.parts.add(new PhoneApps.Part(parts[i], 1000 + i, "", ""));
        return a;
    }

    /** The same number as in the hub's TestPhoneAppsNumber (hub/phoneapps_test.go): both must agree on what's there already. */
    @Test
    public void numberLikeTheHubs() {
        assertEquals("1b05d01f824830e9386b", PhoneApps.id(app(30, "b", "split_config.xxhdpi.apk", "base.apk", "split_config.arm64_v8a.apk")));
    }

    @Test
    public void whatFits() {
        PhoneApps.App a = app(30, "b", "base.apk", "split_config.arm64_v8a.apk", "split_config.xxhdpi.apk"), old = app(29, "b", "base.apk"), other = app(29, "c", "base.apk");
        assertEquals(PhoneApps.Fit.NEW, PhoneApps.fit(a, null, 36, NEW_PIXEL));
        assertEquals(PhoneApps.Fit.UPDATE, PhoneApps.fit(a, old, 36, NEW_PIXEL));
        assertEquals(PhoneApps.Fit.OTHER_MAKER, PhoneApps.fit(a, other, 36, NEW_PIXEL));
        assertEquals(PhoneApps.Fit.SAME, PhoneApps.fit(a, a, 36, NEW_PIXEL));
        assertEquals(PhoneApps.Fit.NEWER, PhoneApps.fit(old, a, 36, NEW_PIXEL));
        assertEquals(PhoneApps.Fit.NO, PhoneApps.fit(a, null, 25, NEW_PIXEL));
        assertEquals("it's for another kind of processor", PhoneApps.why(a, 36, new String[]{"x86_64", "x86"}));
        assertEquals("", PhoneApps.why(app(1, "a", "base.apk", "split_config.armeabi_v7a.apk"), 36, PIXEL));
        assertFalse(PhoneApps.why(app(1, "a", "base.apk", "split_config.armeabi_v7a.apk"), 36, NEW_PIXEL).isEmpty());
        assertEquals("", PhoneApps.why(app(1, "a", "base.apk", "split_config.ar.apk", "split_feature.x86_reader.apk"), 36, NEW_PIXEL)); // a language and a feature aren't a processor
    }

    @Test
    public void androidsReasonsInWords() {
        assertTrue(PhoneApps.refused("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.example signatures do not match]").contains("signed by somebody else"));
        assertTrue(PhoneApps.refused("Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries, res=-113]").contains("processor"));
        assertEquals("Android refused it (INSTALL_FAILED_SOMETHING_NEW)", PhoneApps.refused("Failure [INSTALL_FAILED_SOMETHING_NEW: x]"));
        assertEquals("Shizuku didn't answer", PhoneApps.refused(""));
    }

    @Test
    public void readsTheBackup() throws Exception {
        JSONObject v = new JSONObject("{\"apps\":[{\"id\":\"0123456789abcdef0123\",\"pkg\":\"com.example.reader\",\"label\":\"Reader\",\"version\":\"3.0\",\"code\":30,\"minSdk\":26,\"signer\":\"bb\",\"icon\":true,"
                + "\"parts\":[{\"name\":\"base.apk\",\"size\":5000000000,\"sha256\":\"aa\"}]},{\"id\":\"../x\",\"parts\":[{\"name\":\"base.apk\"}]},{\"id\":\"0123456789abcdef0124\",\"parts\":[]}]}");
        java.util.List<PhoneApps.App> l = PhoneApps.backup(v);
        assertEquals(1, l.size());
        assertEquals(5_000_000_000L, l.get(0).size());
        assertEquals("aa", l.get(0).parts.get(0).sha256);
    }
}
