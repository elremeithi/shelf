package app.shelf.sync;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * Reads new notifications (text messages, bank and app sign-in alerts) for one-time codes and
 * sends just those to the hub, so they pop up on the PC at once. Notifications without a code
 * never leave the phone. It runs only after you allow notification access for Shelf.
 */
public class CodeListener extends NotificationListenerService {
    private static String lastCode = "";
    private static long lastAt;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        if (!ClipClient.signedIn(this) || !ClipClient.on(this) || !ClipClient.sendCodes(this)) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        String text = textOf(n);
        if (text.isEmpty()) return;
        String code = Otp.detect(text, ClipClient.keywords(this));
        if (code.isEmpty() || Otp.blocked(text, ClipClient.block(this))) return;
        synchronized (CodeListener.class) {
            // The same code again (an update of the same notification, or SMS app plus its bubble).
            if (code.equals(lastCode) && System.currentTimeMillis() - lastAt < 120_000) return;
            lastCode = code;
            lastAt = System.currentTimeMillis();
        }
        Ui.IO.execute(() -> {
            try {
                ClipClient.of(this).send(text, "notification", "otp");
            } catch (Exception e) {
                Log.w(ClipService.TAG, "sending a code: " + e);
            }
        });
    }

    /** The notification's title and text, as one message. */
    static String textOf(Notification n) {
        Bundle x = n.extras;
        if (x == null) return "";
        StringBuilder b = new StringBuilder();
        for (String k : new String[]{Notification.EXTRA_TITLE, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_TEXT}) {
            CharSequence v = x.getCharSequence(k);
            if (v == null) continue;
            String s = v.toString().trim();
            if (s.isEmpty() || b.indexOf(s) >= 0) continue;
            if (b.length() > 0) b.append('\n');
            b.append(s);
        }
        CharSequence[] lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES); // an inbox-style message list: the newest line
        if (lines != null && lines.length > 0 && lines[lines.length - 1] != null) {
            String s = lines[lines.length - 1].toString().trim();
            if (!s.isEmpty() && b.indexOf(s) < 0) b.append('\n').append(s);
        }
        String s = b.toString();
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}
