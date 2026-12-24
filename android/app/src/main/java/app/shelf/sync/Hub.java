package app.shelf.sync;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The hub as this app shows it: its addresses, its menu, and small requests made as the web
 * view's own sign-in (its cookie). The phone's other sign-in, the token that clipboard sync uses,
 * is good for less and stays out of here: it never reaches a page, and never becomes a sign-in.
 */
final class Hub {
    private Hub() {}

    /** One line of the hub's menu. */
    static final class Item {
        String id, name, path, state = "";
        /** Apps get a web view of their own; the hub's own pages share one, by their #/name. */
        String key() { return path.isEmpty() ? "#/" + id : "app:" + id; }
    }

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("hubapp", Context.MODE_PRIVATE); }

    // ---------- addresses ----------

    /** The usual address: as set here, else the one clipboard sync or a Shelf server behind the hub uses. */
    static String usual(Context c) {
        String u = sp(c).getString("url", "");
        if (u.isEmpty()) u = ClipClient.hub(c);
        for (Prefs.Server s : Prefs.servers(c)) if (u.isEmpty() && s.url.contains("/app/")) u = ClipClient.hubFromShelf(s.url);
        return HubUrl.origin(u) == null ? "" : u;
    }

    /** The one at home or over a VPN: the same setting that unlocking the server tries second. */
    static String home(Context c) { return HubUrl.origin(Unlocker.alt(c)) == null ? "" : Unlocker.alt(c); }

    /** The addresses to open the hub at, the usual one first. Empty without a hub. */
    static List<String> addresses(Context c) {
        List<String> out = new ArrayList<>();
        for (String u : new String[]{usual(c), home(c)})
            if (!u.isEmpty() && (out.isEmpty() || !HubUrl.origin(u).equals(HubUrl.origin(out.get(0))))) out.add(u);
        return out;
    }

    static void saveAddresses(Context c, String usual, String home) {
        sp(c).edit().putString("url", usual).apply();
        Unlocker.sp(c).edit().putString("unlockAlt", home).apply();
    }

    /** Whether a saved Shelf server is this hub's own Shelf, which is in the hub's menu already. */
    static boolean isHubShelf(Context c, Prefs.Server s) {
        for (String a : addresses(c)) if (HubUrl.inside(a, s.url) && HubUrl.path(s.url).startsWith("/app/shelf")) return true;
        return false;
    }

    // ---------- requests as the web view ----------

    static JSONObject call(String base, String method, String path, JSONObject body) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            con.setRequestMethod(method);
            con.setInstanceFollowRedirects(false); // the cookie goes to this address only
            con.setConnectTimeout(6_000);
            con.setReadTimeout(15_000);
            con.setRequestProperty("X-S71", "1");
            String cookie = CookieManager.getInstance().getCookie(base);
            if (cookie != null) con.setRequestProperty("Cookie", cookie);
            if (body != null) {
                byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = con.getOutputStream()) { o.write(b); }
            }
            int st = con.getResponseCode();
            if (st == 401) throw new ClipClient.SignedOut();
            InputStream in = st >= 400 ? con.getErrorStream() : con.getInputStream();
            JSONObject out;
            try { out = new JSONObject(in == null ? "{}" : new String(ClipClient.readAll(in, 4 << 20), StandardCharsets.UTF_8)); }
            catch (org.json.JSONException e) { throw new IOException("This address is not an S71 Hub"); }
            if (st != 200) throw new IOException(out.optString("error", "The hub answered HTTP " + st));
            return out;
        } finally {
            con.disconnect();
        }
    }

    /** Checks that an S71 Hub answers at this address. */
    static void check(String base) throws IOException {
        if (!call(base, "GET", "/api/config", null).has("ways")) throw new IOException("This address is not an S71 Hub, or the hub is too old for this app");
    }

    /** Signs the web view out: on the hub, then here. */
    static void signOut(String base) {
        try { call(base, "POST", "/api/logout", null); } catch (Exception ignored) { } // gone already, or offline: forget it here anyway
        CookieManager cm = CookieManager.getInstance();
        cm.setCookie(base, "s71_session=; Max-Age=0; path=/");
        cm.flush();
    }

    // ---------- the menu, kept for the next start ----------

    static void saveMe(Context c, JSONObject me) {
        try {
            JSONObject keep = new JSONObject().put("user", me.optString("user")).put("menu", me.optJSONArray("menu"))
                    .put("assistant", me.optJSONObject("assistant") != null && me.optJSONObject("assistant").optBoolean("on"));
            JSONObject st = new JSONObject();
            JSONArray apps = me.optJSONArray("apps");
            for (int i = 0; apps != null && i < apps.length(); i++) st.put(apps.getJSONObject(i).optString("id"), apps.getJSONObject(i).optString("state"));
            sp(c).edit().putString("me", keep.put("state", st).toString()).apply();
        } catch (org.json.JSONException ignored) { }
    }

    static JSONObject me(Context c) {
        try { return new JSONObject(sp(c).getString("me", "{}")); } catch (org.json.JSONException e) { return new JSONObject(); }
    }

    static List<Item> menu(Context c) {
        List<Item> out = new ArrayList<>();
        JSONObject me = me(c), st = me.optJSONObject("state");
        JSONArray a = me.optJSONArray("menu");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject j = a.optJSONObject(i);
            if (j == null || !j.optString("id").matches("[a-z0-9_-]{1,40}")) continue;
            Item it = new Item();
            it.id = j.optString("id");
            it.name = j.optString("name", it.id);
            it.path = j.optString("path");
            if (!it.path.isEmpty() && !it.path.startsWith("/app/")) continue;
            if (st != null) it.state = st.optString(it.id);
            out.add(it);
        }
        return out;
    }

    /** The hub's icon for a menu entry; an app newer than this one gets the plain square. */
    static int icon(Context c, String id) {
        int r = c.getResources().getIdentifier("hub_" + id.replace('-', '_'), "drawable", c.getPackageName());
        return r == 0 ? R.drawable.hub_app : r;
    }

    // ---------- shortcuts on the app's icon ----------

    /** Counts an opened app and keeps the four most used as shortcuts (hold the app's icon). */
    static void used(Context c, String key) {
        List<Item> all = menu(c);
        SharedPreferences sp = sp(c);
        if (key != null) sp.edit().putInt("n:" + key, sp.getInt("n:" + key, 0) + 1).apply();
        all.sort((x, y) -> sp.getInt("n:" + y.key(), 0) - sp.getInt("n:" + x.key(), 0)); // ties keep the menu's order
        List<ShortcutInfo> list = new ArrayList<>();
        StringBuilder sig = new StringBuilder();
        for (Item it : all.subList(0, Math.min(4, all.size()))) {
            sig.append(it.key()).append(it.name).append('\n');
            list.add(new ShortcutInfo.Builder(c, "go-" + it.id).setShortLabel(it.name).setIcon(shortcutIcon(c, icon(c, it.id)))
                    .setIntent(BrowseActivity.at(c, it.key())).setRank(list.size()).build());
        }
        if (sig.toString().equals(sp.getString("shortcuts", ""))) return;
        try {
            if (c.getSystemService(ShortcutManager.class).setDynamicShortcuts(list)) sp.edit().putString("shortcuts", sig.toString()).apply();
        } catch (Exception ignored) { } // some launchers have none
    }

    private static Icon shortcutIcon(Context c, int res) {
        int s = Ui.dp(c, 108), in = s * 33 / 100;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(c.getColor(R.color.bg));
        Drawable d = c.getDrawable(res).mutate();
        d.setTint(c.getColor(R.color.accent));
        d.setBounds(in, in, s - in, s - in);
        d.draw(cv);
        return Icon.createWithAdaptiveBitmap(b);
    }

    /** Forgets the menu and the shortcuts: signed out, or another hub. */
    static void forget(Context c) {
        sp(c).edit().remove("me").remove("shortcuts").apply();
        try { c.getSystemService(ShortcutManager.class).removeAllDynamicShortcuts(); } catch (Exception ignored) { }
    }
}
