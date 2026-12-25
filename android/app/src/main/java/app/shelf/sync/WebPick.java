package app.shelf.sync;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import android.webkit.WebChromeClient;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Picking files for a page that asks for some. */
final class WebPick {
    private WebPick() { }

    static Intent ask(WebChromeClient.FileChooserParams p) {
        Set<String> types = new LinkedHashSet<>();
        for (String t : p.getAcceptTypes()) for (String x : t.split(",")) {
            x = x.trim();
            if (x.startsWith(".")) x = String.valueOf(MimeTypeMap.getSingleton().getMimeTypeFromExtension(x.substring(1).toLowerCase(Locale.ROOT)));
            if (!x.isEmpty()) types.add(x.contains("/") ? x : "*/*"); // a kind Android has no name for: show every file
        }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.size() == 1 ? types.iterator().next() : "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() != WebChromeClient.FileChooserParams.MODE_OPEN);
        if (types.size() > 1 && !types.contains("*/*")) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
        return i;
    }

    /** What was picked, or null for nothing. */
    static Uri[] picked(Context c, int res, Intent data) {
        List<Uri> out = new ArrayList<>();
        if (res == Activity.RESULT_OK && data != null) {
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) out.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) out.add(data.getData());
        }
        // The app that answers picks the address: it mustn't point at this app's own files.
        out.removeIf(u -> u == null || !"content".equals(u.getScheme()) || String.valueOf(u.getAuthority()).contains(c.getPackageName()));
        return out.isEmpty() ? null : out.toArray(new Uri[0]);
    }
}
