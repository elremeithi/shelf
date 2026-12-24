package app.shelf.sync;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.pm.PackageManager;
import android.view.Menu;
import android.view.MenuItem;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.app.AlertDialog;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

/** The Shelf web interface (gallery, player, file manager) inside the app, already signed in. */
public class BrowseActivity extends Activity implements TvManager.Listener {
    private static final int PICK_FILES = 2;
    private WebView web;
    private FrameLayout root;
    private TvManager tvs;
    private LinearLayout tvBar;
    private TextView tvTitle, tvNote;
    private SeekBar tvSeek;
    private Button tvPlay;
    private boolean seeking;
    private String pendingPath, pendingName;
    private boolean pendingConvert;
    private boolean lastActive;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (ClipClient.signedIn(this) && ClipClient.on(this)) ClipService.sync(this); // clipboard sync, if set up
        if (!Prefs.configured(this)) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        setTitle("Shelf");
        if (getActionBar() != null) {
            // Logo, "Shelf", and the open server as a dropdown to switch servers.
            getActionBar().setDisplayShowTitleEnabled(false);
            getActionBar().setDisplayShowCustomEnabled(true);
            getActionBar().setCustomView(buildTitle(), new android.app.ActionBar.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL));
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        Scheduler.scheduleAll(this);
        tvs = TvManager.get(this);
        root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        web = new WebView(this);
        // The page fills the screen; the TV remote sits under it while casting.
        LinearLayout content = Ui.column(this);
        content.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        content.addView(buildTvBar(), new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        web.addJavascriptInterface(new Bridge(), "ShelfApp");

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);

        String base = Prefs.client(this).baseUrl();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // Stay inside Shelf; anything else opens in the browser.
                if (r.getUrl().toString().startsWith(base)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) {}
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(Intent.createChooser(i, "Upload to Shelf"), PICK_FILES); }
                catch (Exception e) { fileCallback = null; return false; }
                return true;
            }

            // Fullscreen video and the viewer's fullscreen button.
            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                if (fullscreen != null) { cb.onCustomViewHidden(); return; }
                fullscreen = view;
                fullscreenDone = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                tvBar.setVisibility(View.GONE);
                if (getActionBar() != null) getActionBar().hide();
                systemBars(false);
            }

            @Override
            public void onHideCustomView() {
                if (fullscreen == null) return;
                root.removeView(fullscreen);
                fullscreen = null;
                web.setVisibility(View.VISIBLE);
                onTvChanged();
                if (getActionBar() != null) getActionBar().show();
                systemBars(true);
                if (fullscreenDone != null) fullscreenDone.onCustomViewHidden();
            }
        });
        web.setDownloadListener((url, ua, disposition, mime, length) -> {
            try {
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) r.addRequestHeader("Cookie", cookie);
                String name = URLUtil.guessFileName(url, disposition, mime);
                r.setTitle(name);
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                getSystemService(DownloadManager.class).enqueue(r);
                Toast.makeText(this, "Downloading " + name, Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        // Refresh the login, hand it to the web view as Shelf's session cookie, then open the page.
        Ui.IO.execute(() -> {
            ShelfClient c = Prefs.client(this);
            try { c.connect(); } catch (Exception ignored) {} // the page shows its own login if this fails
            runOnUiThread(() -> {
                String t = c.token();
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                if (t != null && !t.isEmpty()) cm.setCookie(base, "shelf=" + t + "; path=/");
                cm.flush();
                web.loadUrl(base + "/");
            });
        });
    }

    @SuppressWarnings("deprecation")
    private void systemBars(boolean show) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (show) c.show(WindowInsets.Type.systemBars());
            else {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(show ? 0 : View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_FILES || fileCallback == null) return;
        Uri[] out = null;
        if (res == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                out = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < out.length; i++) out[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) out = new Uri[]{data.getData()};
        }
        fileCallback.onReceiveValue(out);
        fileCallback = null;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        boolean casting = tvs != null && tvs.active();
        menu.add(0, 5, 0, casting ? "Casting to " + tvs.tv.name() : "Play on a TV")
                .setIcon(casting ? R.drawable.ic_cast_on : R.drawable.ic_cast).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 1, 0, "Sync folders").setIcon(R.drawable.ic_sync).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 2, 0, "Sync folders");
        menu.add(0, 3, 0, "Server and login");
        menu.add(0, 7, 0, "Clipboard sync");
        menu.add(0, 8, 0, "Timeline");
        menu.add(0, 6, 0, "Mirror whole screen");
        menu.add(0, 4, 0, "Reload");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1: case 2:
                startActivity(new Intent(this, MainActivity.class));
                return true;
            case 7:
                startActivity(new Intent(this, ClipActivity.class));
                return true;
            case 8:
                startActivity(new Intent(this, TimelineActivity.class));
                return true;
            case 3:
                startActivity(new Intent(this, LoginActivity.class));
                return true;
            case 5:
                showPicker();
                return true;
            case 6:
                mirrorScreen();
                return true;
            case 4:
                web.reload();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (fullscreen != null) web.getWebChromeClient().onHideCustomView();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tvs != null) { tvs.addListener(this); onTvChanged(); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (tvs != null) tvs.removeListener(this);
    }

    // ---- servers ---------------------------------------------------------------

    private View buildTitle() {
        LinearLayout row = Ui.row(this);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.setContentDescription("Shelf");
        int s = Ui.dp(this, 30);
        row.addView(logo, new LinearLayout.LayoutParams(s, s));
        TextView name = Ui.text(this, "Shelf", 18, R.color.text, true);
        name.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 10), 0);
        row.addView(name);
        Prefs.Server cur = Prefs.current(this);
        TextView pick = Ui.text(this, (cur == null ? "Server" : cur.label()) + "  ▾", 14, R.color.text, false);
        pick.setSingleLine(true);
        pick.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pick.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 2 / 5);
        pick.setBackground(Ui.rounded(this, R.color.panel, R.color.line, 16));
        pick.setPadding(Ui.dp(this, 12), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        pick.setContentDescription("Server: " + (cur == null ? "" : cur.label()) + ". Tap to switch servers");
        pick.setOnClickListener(this::showServerMenu);
        row.addView(pick);
        return row;
    }

    private void showServerMenu(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, anchor);
        List<Prefs.Server> all = Prefs.servers(this);
        Prefs.Server cur = Prefs.current(this);
        for (int i = 0; i < all.size(); i++) {
            Prefs.Server s = all.get(i);
            pm.getMenu().add(1, 100 + i, i, s.label()).setChecked(cur != null && s.id == cur.id);
        }
        pm.getMenu().setGroupCheckable(1, true, true);
        pm.getMenu().add(2, 1, 100, "Add a server…");
        if (cur != null) {
            pm.getMenu().add(2, 2, 101, "Edit this server…");
            pm.getMenu().add(2, 3, 102, "Remove this server…");
        }
        pm.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id >= 100) {
                Prefs.Server s = all.get(id - 100);
                if (cur == null || s.id != cur.id) Servers.open(this, s.id);
            } else if (id == 1) Servers.add(this);
            else if (id == 2) Servers.edit(this);
            else if (id == 3) Servers.confirmRemove(this, cur);
            return true;
        });
        pm.show();
    }

    // ---- TV casting ------------------------------------------------------------

    /** Called by the Shelf web page (see castApp in app.js). */
    private class Bridge {
        @JavascriptInterface
        public String state() { return tvs.stateJson(); }

        @JavascriptInterface
        public void cast(String json) {
            runOnUiThread(() -> {
                try {
                    JSONObject j = new JSONObject(json);
                    String path = j.getString("path"), name = j.optString("name", path);
                    boolean convert = j.optBoolean("convert");
                    if (tvs.active()) tvs.cast(path, name, convert);
                    else { pendingPath = path; pendingName = name; pendingConvert = convert; showPicker(); }
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public void pick() { runOnUiThread(BrowseActivity.this::showPicker); }
    }

    private View buildTvBar() {
        tvBar = Ui.column(this);
        tvBar.setBackgroundColor(Ui.color(this, R.color.panel));
        int p = Ui.dp(this, 12);
        tvBar.setPadding(p, p / 2, p, p / 2);
        tvTitle = Ui.text(this, "", 14, R.color.text, true);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvBar.addView(tvTitle);
        tvNote = Ui.text(this, "", 12, R.color.dim, false);
        tvBar.addView(tvNote);
        tvSeek = new SeekBar(this);
        tvSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {}
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { seeking = false; tvs.seek(s.getProgress() * 1000L); }
        });
        tvBar.addView(tvSeek, new LinearLayout.LayoutParams(-1, Ui.dp(this, 36)));
        LinearLayout row = Ui.row(this);
        tvPlay = small("Pause", true);
        tvPlay.setOnClickListener(v -> tvs.playPause());
        Button stop = small("Stop", false);
        stop.setOnClickListener(v -> tvs.stop());
        Button down = small("Vol −", false);
        down.setOnClickListener(v -> tvs.volume(-1));
        Button up = small("Vol +", false);
        up.setOnClickListener(v -> tvs.volume(+1));
        Button change = small("TV", false);
        change.setOnClickListener(v -> showPicker());
        for (Button b : new Button[]{tvPlay, stop, down, up, change}) row.addView(b, Ui.weight(this, b == tvPlay ? 0 : 6));
        tvBar.addView(row);
        tvBar.setVisibility(View.GONE);
        return tvBar;
    }

    private Button small(String label, boolean primary) {
        Button b = Ui.button(this, label, primary);
        b.setMinHeight(Ui.dp(this, 40));
        b.setMinimumHeight(Ui.dp(this, 40));
        b.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        b.setTextSize(13);
        return b;
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    @Override
    public void onTvChanged() {
        if (tvBar == null) return;
        boolean active = tvs.active() || !tvs.busy.isEmpty();
        if (fullscreen == null) tvBar.setVisibility(active || !tvs.note.isEmpty() ? View.VISIBLE : View.GONE);
        TvRenderer t = tvs.tv;
        TvRenderer.Status s = tvs.status;
        String head = !tvs.busy.isEmpty() ? tvs.busy
                : t == null ? "Not casting"
                : (tvs.title.isEmpty() ? "Connected to " + t.name() + ": open a photo, video or song" : tvs.title + "  ·  " + t.name());
        tvTitle.setText(head);
        String line = tvs.note;
        if (line.isEmpty() && t != null && !tvs.title.isEmpty()) {
            line = (s.state.equals("PLAYING") ? "Playing" : s.state.equals("PAUSED") ? "Paused" : s.state.equals("BUFFERING") ? "Loading" : "Stopped")
                    + (s.durationMs > 0 ? "  " + clock(s.positionMs) + " / " + clock(s.durationMs) : "")
                    + (tvs.converted ? "  ·  converted for the TV" : "");
        }
        tvNote.setText(line);
        tvNote.setTextColor(Ui.color(this, tvs.note.isEmpty() ? R.color.dim : R.color.danger));
        boolean canSeek = t != null && t.canSeek() && s.durationMs > 0;
        tvSeek.setVisibility(canSeek ? View.VISIBLE : View.GONE);
        if (canSeek && !seeking) {
            tvSeek.setMax((int) (s.durationMs / 1000));
            tvSeek.setProgress((int) (s.positionMs / 1000));
        }
        tvPlay.setText("PLAYING".equals(s.state) ? "Pause" : "Play");
        boolean nowActive = tvs.active();
        if (nowActive != lastActive) {
            lastActive = nowActive;
            invalidateOptionsMenu(); // the top-bar TV button shows whether a TV is connected
            web.evaluateJavascript("window.shelfCastChanged && shelfCastChanged(" + tvs.stateJson() + ")", null);
        }
    }

    /** Lists TVs as they are found on the Wi-Fi. */
    private void showPicker() {
        List<TvRenderer> found = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows);
        Runnable refresh = () -> {
            rows.clear();
            for (TvRenderer t : found) rows.add(t.name() + "   ·   " + t.kind());
            rows.add("Mirror the whole screen (Android's own casting)");
            if (tvs.active()) rows.add("Stop casting to " + tvs.tv.name());
            adapter.notifyDataSetChanged();
        };
        refresh.run();
        LinearLayout box = Ui.column(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p / 2, p, 0);
        TextView hint = Ui.text(this, "Searching this Wi-Fi for Chromecasts, Google and Android TVs, DLNA TVs (Samsung, LG, Sony, Panasonic, Philips…) and Rokus.", 13, R.color.dim, false);
        box.addView(hint);
        ProgressBar spin = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        spin.setIndeterminate(true);
        box.addView(spin);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        box.addView(list, new LinearLayout.LayoutParams(-1, Ui.dp(this, 320)));
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Play on a TV").setView(box)
                .setNegativeButton("Close", null).create();
        TvDiscovery disc = new TvDiscovery(this, tv -> runOnUiThread(() -> {
            for (TvRenderer t : found) if (t.id().equals(tv.id())) return;
            found.add(tv);
            refresh.run();
        }));
        list.setOnItemClickListener((a, v, i, id) -> {
            dlg.dismiss();
            if (i < found.size()) {
                tvs.connect(found.get(i), pendingPath, pendingName, pendingConvert);
                pendingPath = null;
            } else if (i == found.size()) {
                mirrorScreen();
            } else {
                tvs.stop();
            }
        });
        dlg.setOnDismissListener(d -> disc.stop());
        dlg.show();
        disc.start();
        // Say so if nothing turns up.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!dlg.isShowing()) return;
            spin.setVisibility(View.GONE);
            if (found.isEmpty()) hint.setText("No TVs found yet. The TV must be on and on the same Wi-Fi as this phone. AirPlay-only TVs and Fire TV cannot be reached from Android; use screen mirroring or the Shelf web page in Safari instead.");
        }, 9000);
    }

    /** Opens Android's own screen casting (Miracast, Smart View, Google Cast screen). */
    private void mirrorScreen() {
        String[] actions = {android.provider.Settings.ACTION_CAST_SETTINGS, "android.settings.WIFI_DISPLAY_SETTINGS"};
        for (String a : actions) {
            try { startActivity(new Intent(a)); return; } catch (Exception ignored) {}
        }
        Intent smartView = getPackageManager().getLaunchIntentForPackage("com.samsung.android.smartmirroring");
        if (smartView != null) { startActivity(smartView); return; }
        Toast.makeText(this, "Open Quick Settings and tap Screen cast, Smart View or Screen mirroring", Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
