package app.shelf.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

/** The phone's answers here are laid out as Android 14 and 17 gave them (Google's own images, December 2026). */
public class PrivacyAuditTest {
    private static final long NOW = 1798224000000L; // 2026-12-25 18:40 UTC

    private static Map<String, String> phone() {
        Map<String, String> m = new HashMap<>();
        m.put("getprop", "[ro.build.version.release]: [17]\n[ro.build.version.security_patch]: [2026-08-05]\n[ro.product.manufacturer]: [Google]\n[ro.product.model]: [Pixel 9]\n");
        m.put("pm list packages", "package:/product/priv-app/PrebuiltGmsCore/PrebuiltGmsCore.apk=com.google.android.gms  installer=null uid:10128\n"
                + "package:/system_ext/priv-app/GoogleServicesFramework/GoogleServicesFramework.apk=com.google.android.gsf  installer=null uid:10128\n"
                + "package:/data/app/~~Zx1==/com.google.android.apps.maps-A==/base.apk=com.google.android.apps.maps  installer=com.android.vending uid:10178,1010178\n"
                + "package:/product/overlay/GmsConfigOverlay/GmsConfigOverlay.apk=com.google.android.overlay.gmsconfig  installer=null uid:10011\n"
                + "package:/apex/com.android.tethering/priv-app/TetheringNextGoogle/TetheringNextGoogle.apk=com.google.android.networkstack.tethering  installer=null uid:1073\n"
                + "package:/data/app/~~a==/org.example.bank-b==/base.apk=org.example.bank  installer=com.android.vending uid:10200\n");
        m.put("dumpsys package com.google.android.gms ", "Packages:\n  Package [com.google.android.gms] (1a11dab):\n    appId=10128\n    sharedUser=SharedUserSetting{559f47f com.google.uid.shared/10128}\n"
                + "    versionName=26.11.36 (260800-892401869)\n    flags=[ SYSTEM HAS_CODE UPDATED_SYSTEM_APP ]\n    privateFlags=[ HAS_DOMAIN_URLS PRIVILEGED PRODUCT ]\n    installerPackageName=null\n"
                + "    requested permissions:\n      android.permission.READ_SMS\n    install permissions:\n      com.google.android.c2dm.permission.RECEIVE: granted=true\n      android.permission.READ_LOGS: granted=true\n"
                + "      android.permission.INTERNET: granted=true\n      android.permission.MANAGE_ROLLBACKS: granted=false\n    User 0: ceDataInode=344510 installed=true hidden=false suspended=false stopped=false enabled=0 instant=false\n      gids=[3002, 3003]\n"
                + "Hidden system packages:\n  Package [com.google.android.gms] (5555):\n    appId=10128\n    versionName=1.0\n    install permissions:\n      android.permission.MASTER_CLEAR: granted=true\n"
                + "Shared users:\n  SharedUser [com.google.uid.shared] (559f47f):\n    appId=10128\n    Packages\n      PackageSetting{52e1f38 com.google.android.gms/10128}\n    install permissions:\n      android.permission.REAL_GET_TASKS: granted=true\n"
                + "    User 0: \n      gids=[3002]\n      runtime permissions:\n        android.permission.READ_SMS: granted=true, flags=[ GRANTED_BY_DEFAULT|RESTRICTION_SYSTEM_EXEMPT]\n"
                + "        android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ SYSTEM_FIXED|GRANTED_BY_DEFAULT]\n        android.permission.CAMERA: granted=false, flags=[ USER_SET]\n        android.permission.BODY_SENSORS: granted=false\n"
                + "Queries:\n    User 0:\n      android.permission.REBOOT: granted=true\n");
        m.put("dumpsys package com.google.android.gsf ", "Packages:\n  Package [com.google.android.gsf] (d54a693):\n    appId=10128\n    sharedUser=SharedUserSetting{559f47f com.google.uid.shared/10128}\n    versionName=14\n"
                + "    flags=[ SYSTEM HAS_CODE ]\n    privateFlags=[ PRIVILEGED ]\n    User 0: installed=true enabled=0 instant=false\n");
        m.put("dumpsys package com.google.android.apps.maps ", "Packages:\n  Package [com.google.android.apps.maps] (77):\n    appId=10178\n    versionName=11.5\n    flags=[ HAS_CODE ]\n    privateFlags=[ ]\n    install permissions:\n      android.permission.WAKE_LOCK: granted=true\n"
                + "    User 0: installed=true hidden=false enabled=3 instant=false\n      runtime permissions:\n        android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ USER_SET|USER_SENSITIVE_WHEN_GRANTED]\n        android.permission.INTERNET: granted=false, flags=[ USER_SET]\n"
                + "    User 10: installed=true hidden=false enabled=0 instant=false\n      runtime permissions:\n        android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ ONE_TIME|USER_SET]\n    User 11: installed=false hidden=false enabled=0 instant=false\n");
        m.put("dumpsys appops", "AppOps Uid Op State\n  Uid 1000:\n    Package android:\n      FINE_LOCATION (allow): \n        x=[\n          Access: [fg-s] 2026-12-25 18:25:52.578 (-33s116ms)\n        ]\n"
                + "  Uid u0a128:\n    state=fg\n      CAMERA: mode=foreground\n    Package com.google.android.gms:\n      COARSE_LOCATION (allow): \n      FINE_LOCATION (allow / switch COARSE_LOCATION=allow): \n        com.google.android.gms.gcm=[\n"
                + "          Access: [fg-s] 2026-12-25 18:25:33.649 (-52s45ms)\n        ]\n        nearby_connections=[\n          Access: [fg-s] 2026-12-25 18:25:52.578 (-33s116ms) duration=+1s28ms\n        ]\n"
                + "      WAKE_LOCK (allow): \n        null=[\n          Access: [fg-s] 2026-12-25 18:25:52.578 (-33s116ms)\n        ]\n      GET_USAGE_STATS (default): \n        null=[\n          Reject: [fg-s]2026-12-25 18:37:58.823 (-5s242ms)\n        ]\n"
                + "  Uid u10a178:\n    Package com.google.android.apps.maps:\n      FINE_LOCATION (allow): \n        null=[\n          Access: [top-s] 2026-12-25 18:00:00.000 (-1h)\n          Access: [bg-tp] 2026-12-24 18:00:00.000 (-1d)\n        ]\n");
        m.put("dumpsys netstats", "Dev stats:\n  Complete history:\n  ident=[{type=1, wifiNetworkKey=\"Secret Wi-Fi\"wpa2-psk, metered=false}] uid=-1 set=ALL tag=0x0\n    NetworkStatsHistory: bucketDuration=3600\n      st=1798221600 rb=9 rp=6 tb=9 tp=8 op=0\n"
                + "UID stats:\n  Pending bytes: 15533399\n  Complete history:\n"
                + "  ident=[{type=1, wifiNetworkKey=\"Secret Wi-Fi\"wpa2-psk, metered=false}] uid=10128 set=DEFAULT tag=0x0\n    NetworkStatsHistory: bucketDuration=7200\n      st=1790000000 rb=70000 rp=6 tb=70000 tp=8 op=0\n      st=1798214400 rb=100 rp=6 tb=30 tp=8 op=0\n      st=1798221600 rb=200 rp=6 tb=40 tp=8 op=0\n"
                + "  ident=[{type=1, wifiNetworkKey=\"Secret Wi-Fi\"wpa2-psk, metered=false}] uid=10128 set=FOREGROUND tag=0x0\n    NetworkStatsHistory: bucketDuration=7200\n      st=1798221600 rb=1 rp=6 tb=5 tp=8 op=0\n"
                + "  ident=[{type=1, wifiNetworkKey=\"Secret Wi-Fi\"wpa2-psk, metered=false}] uid=10128 set=DEFAULT tag=0x5000\n    NetworkStatsHistory: bucketDuration=7200\n      st=1798221600 rb=200 rp=6 tb=40 tp=8 op=0\n"
                + "UID tag stats:\n  ident=[{type=1}] uid=10128 set=DEFAULT tag=0x0\n      st=1798221600 rb=200 rp=6 tb=40 tp=8 op=0\n");
        m.put("pm list users", "Users:\n\tUserInfo{0:Somebody:4c13} running\n\tUserInfo{10:Work profile:1030} running\n\tUserInfo{11:Private space:1090} running\n\tUserInfo{12:Guest: me:400}\n");
        m.put("settings list secure", "assistant=com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService\ndefault_input_method=org.example.keyboard/.Keyboard\nautofill_service=org.example.bitwarden/.Autofill\n"
                + "credential_service=com.google.android.gms/.auth.Creds:org.example.bitwarden/.Creds\nenabled_notification_listeners=com.google.android.as/x.Y:org.example.watch/.Z\nlocation_mode=3\nbluetooth_name=Somebody's phone\n");
        m.put("settings list global", "wifi_scan_always_enabled=1\nprivate_dns_mode=hostname\nprivate_dns_specifier=abc123.dns.example.com\n");
        m.put("dumpsys role", "  user_states={\n    user_id=0\n    roles=[\n        name=android.app.role.SYSTEM_CONTACTS\n        holders=com.google.android.contacts\n        name=android.app.role.SMS\n        holders=org.example.sms\n        name=android.app.role.BROWSER\n"
                + "        holders=com.android.chrome\n    user_id=10\n        name=android.app.role.SMS\n        holders=com.google.android.apps.messaging\n");
        m.put("dumpsys location", "  Location Providers:\n    passive provider:\n      identity=1000/android[LocationService]\n    network provider:\n      service: ProviderRequest[OFF]\n      last location=null\n      identity=10128/com.google.android.gms[network_location_provider]\n");
        m.put("bmgr", "Backup Manager currently enabled\n    com.android.localtransport/.LocalTransport\n  * com.google.android.gms/.backup.BackupTransportService\n");
        m.put("dumpsys account", "2\n");
        m.put("dumpsys network_time", "  getNtpConfig()=NtpConnectionInfo{mServerUris=[ntp://time.android.com], mTimeout=PT5S}\n");
        m.put("dumpsys deviceidle", "system-excidle,com.google.android.gsf,10128\nsystem,com.google.android.gms,10128\nuser,org.example.bank,10200\n");
        m.put("dumpsys package packages", "  Package [com.google.android.gms] (1):\n      com.google.android.c2dm.permission.RECEIVE: granted=true\n  Package [com.android.imsserviceentitlement] (3):\n      com.google.android.c2dm.permission.RECEIVE: granted=true\n  Package [org.example.bank] (2):\n      com.google.android.c2dm.permission.RECEIVE: granted=true\n      com.google.android.gms.permission.AD_ID: granted=true\n");
        return m;
    }

    private static JSONObject run(Map<String, String> m) throws Exception {
        TimeZone was = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            return PrivacyAudit.run((cmd, line) -> {
                String best = "";
                for (String k : m.keySet()) if (cmd.startsWith(k) && k.length() > best.length()) best = k;
                if (!best.isEmpty()) for (String s : m.get(best).split("\n")) line.on(s);
            }, p -> p.endsWith("maps") ? "Maps" : "", NOW, (d, n) -> assertTrue(d <= n));
        } finally {
            TimeZone.setDefault(was);
        }
    }

    private static JSONObject app(JSONObject r, String id) throws Exception {
        for (int i = 0; i < r.getJSONArray("apps").length(); i++) if (r.getJSONArray("apps").getJSONObject(i).getString("id").equals(id)) return r.getJSONArray("apps").getJSONObject(i);
        return null;
    }

    @Test
    public void whatGooglesAppsMayDo() throws Exception {
        JSONObject r = run(phone()), gms = app(r, "com.google.android.gms"), me = gms.getJSONObject("users").getJSONObject("0");
        assertEquals("26.11.36", gms.getString("version"));
        assertTrue(gms.getBoolean("system") && gms.getBoolean("privileged"));
        assertFalse(gms.getBoolean("part"));
        // not what was refused, nor what the version from the factory had, nor a list further down
        assertEquals("[\"INTERNET\",\"READ_LOGS\",\"REAL_GET_TASKS\"]", gms.getJSONArray("rights").toString());
        JSONObject asked = me.getJSONObject("asked");
        assertEquals("default", asked.getString("READ_SMS"));
        assertEquals("fixed", asked.getString("ACCESS_FINE_LOCATION"));
        assertEquals("refused", asked.getString("CAMERA"));
        assertEquals("no", asked.getString("BODY_SENSORS"));
        assertEquals("[0,1798223152000]", me.getJSONObject("used").getJSONArray("FINE_LOCATION").toString());
        assertEquals(1, me.getJSONObject("used").length()); // a refused use is none, and wake locks don't matter
        assertEquals("last seven days", 301, me.getLong("got"));
        assertEquals(75, me.getLong("sent"));
        assertEquals(70, me.getLong("sentAlone"));
        assertEquals("the rights of two apps that are one", gms.getJSONArray("rights").toString(), app(r, "com.google.android.gsf").getJSONArray("rights").toString());
        assertTrue(app(r, "com.google.android.networkstack.tethering").getBoolean("part"));
        assertEquals(null, app(r, "com.google.android.overlay.gmsconfig"));
    }

    @Test
    public void eachProfileHasItsOwn() throws Exception {
        JSONObject r = run(phone()), maps = app(r, "com.google.android.apps.maps"), u = maps.getJSONObject("users");
        assertEquals("Maps", maps.getString("name"));
        assertEquals(10178, maps.getInt("uid"));
        assertTrue(u.getJSONObject("0").getBoolean("off"));
        assertEquals("GrapheneOS's network switch", "refused", u.getJSONObject("0").getJSONObject("asked").getString("INTERNET"));
        assertEquals("once", u.getJSONObject("10").getJSONObject("asked").getString("ACCESS_FINE_LOCATION"));
        assertEquals("[1798221600000,1798135200000]", u.getJSONObject("10").getJSONObject("used").getJSONArray("FINE_LOCATION").toString());
        assertFalse(u.has("11"));
        assertEquals("[owner, work, profile, user]", kinds(r));
    }

    private static String kinds(JSONObject r) throws Exception {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (int i = 0; i < r.getJSONArray("users").length(); i++) l.add(r.getJSONArray("users").getJSONObject(i).getString("kind"));
        return l.toString();
    }

    @Test
    public void whoDoesThePhonesJobs() throws Exception {
        JSONObject r = run(phone()), j = r.getJSONObject("jobs");
        assertEquals("com.google.android.googlequicksearchbox", j.getString("assistant"));
        assertEquals("other", j.getString("keyboard"));
        assertEquals("other", j.getString("autofill"));
        assertEquals("[\"com.google.android.gms\",\"other\"]", j.getJSONArray("passwords").toString());
        assertEquals("[\"com.google.android.as\",\"other\"]", j.getJSONArray("notifications").toString());
        assertEquals("com.google.android.gms", j.getJSONObject("location").getString("network"));
        assertTrue(j.getJSONObject("backup").getBoolean("on"));
        assertEquals("com.google.android.gms", j.getJSONObject("backup").getString("by"));
        assertEquals("time.android.com", j.getString("clock"));
        assertEquals("other", j.getString("dns"));
        assertEquals("other", j.getJSONObject("roles").getString("SMS"));
        assertEquals("com.android.chrome", j.getJSONObject("roles").getString("BROWSER"));
        assertFalse(j.getJSONObject("roles").has("SYSTEM_CONTACTS"));
        assertEquals(2, r.getInt("accounts"));
        assertEquals("[\"com.google.android.gms\"]", r.getJSONArray("awake").toString());
        assertTrue(r.getJSONObject("switches").getBoolean("wifiScan"));
        JSONObject o = r.getJSONObject("others");
        assertEquals("1 1 1", o.getInt("apps") + " " + o.getInt("push") + " " + o.getInt("advertId"));
        assertEquals("android", r.getJSONObject("phone").getString("os"));
        assertEquals(0, r.getJSONArray("missing").length() - 1); // the network's part of Android has no answer here
    }

    /** Nothing that names you, your networks or your other apps leaves the phone. */
    @Test
    public void whatStaysOnThePhone() throws Exception {
        String all = run(phone()).toString();
        for (String s : new String[]{"example", "Secret", "Somebody", "Work profile", "Private space", "abc123", "wpa2"}) assertFalse(s, all.contains(s));
    }

    @Test
    public void grapheneOs() throws Exception {
        Map<String, String> m = phone();
        m.put("pm list packages", "package:/system/priv-app/Info/Info.apk=app.grapheneos.info  installer=null uid:10050\n");
        m.put("dumpsys network_time", "  mServerUris=[https://time.grapheneos.org/generate_204]\n");
        m.put("settings list secure", "default_input_method=com.android.inputmethod.latin/.LatinIME\n");
        m.put("dumpsys appops", "");
        JSONObject r = run(m);
        assertEquals("grapheneos", r.getJSONObject("phone").getString("os"));
        assertEquals(0, r.getJSONArray("apps").length());
        assertEquals("time.grapheneos.org", r.getJSONObject("jobs").getString("clock"));
        assertEquals("system", r.getJSONObject("jobs").getString("keyboard"));
        assertEquals("[\"uses\"]", r.getJSONArray("missing").toString());
    }
}
