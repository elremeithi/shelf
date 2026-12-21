package app.shelf.sync;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;

/**
 * A see-through screen that sends something to your other devices and closes:
 * Share → "Send to my PC" (text or a picture), or the Quick Settings tile (whatever is on the
 * clipboard; Android lets only the app in front read it, so it reads once it has the focus).
 */
public class ClipSendActivity extends Activity {
    private boolean done;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!ClipClient.signedIn(this)) {
            Toast.makeText(this, "Sign in to the hub first: Shelf → Clipboard sync", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, ClipActivity.class));
            finish();
            return;
        }
        Intent in = getIntent();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            done = true;
            String type = in.getType() == null ? "" : in.getType();
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (type.startsWith("image/") && u != null) sendImage(u, "share");
            else {
                CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (t == null || t.toString().trim().isEmpty()) finishWith("Nothing to send");
                else sendText(t.toString(), "share");
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || done) return;
        done = true;
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        ClipData cd = cm.getPrimaryClip();
        if (cd == null || cd.getItemCount() == 0) { finishWith("The clipboard is empty"); return; }
        // At most one picture (or one text) is synced: a copy of several items is left alone.
        if (cd.getItemCount() > 1) { finishWith("Several items are copied: only one picture or text is sent"); return; }
        ClipData.Item it = cd.getItemAt(0);
        Uri u = it.getUri();
        String type = u == null ? null : getContentResolver().getType(u);
        if (u != null && type != null && type.startsWith("image/")) {
            if (("image:" + u.getLastPathSegment()).equals(ClipService.applied)) { finishWith("That came from your other device"); return; }
            sendImage(u, "copy");
            return;
        }
        CharSequence t = it.coerceToText(this);
        if (t == null || t.toString().trim().isEmpty()) { finishWith("The clipboard holds nothing to send"); return; }
        if (t.toString().equals(ClipService.applied)) { finishWith("That came from your other device"); return; }
        sendText(t.toString(), "copy");
    }

    private void sendText(String text, String source) {
        if (Otp.blocked(text, ClipClient.block(this))) { finishWith("Not sent: it matches a never-sync rule"); return; }
        Ui.IO.execute(() -> {
            try {
                JSONObject out = ClipClient.of(this).send(text, source, null);
                String skipped = out.optString("skipped");
                JSONObject item = out.optJSONObject("item");
                finishWith(!skipped.isEmpty() && !"already sent".equals(skipped) ? "Not sent: " + skipped
                        : item != null && "otp".equals(item.optString("kind")) ? "Code sent to your PC" : "Sent to your PC");
            } catch (Exception e) {
                finishWith("Not sent: " + e.getMessage());
            }
        });
    }

    private void sendImage(Uri u, String source) {
        if (ClipClient.imagesOff(this)) { finishWith("Picture sync is turned off on the hub"); return; }
        Ui.IO.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null) throw new Exception("can't open the picture");
                byte[] b = ClipClient.readAll(in, ClipClient.MAX_IMAGE);
                JSONObject out = ClipClient.of(this).sendImage(b, source);
                String skipped = out.optString("skipped");
                finishWith(!skipped.isEmpty() && !"already sent".equals(skipped) ? "Not sent: " + skipped : "Picture sent to your PC");
            } catch (Exception e) {
                finishWith("Not sent: " + e.getMessage());
            }
        });
    }

    private void finishWith(String msg) {
        runOnUiThread(() -> {
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
            finish();
        });
    }
}
