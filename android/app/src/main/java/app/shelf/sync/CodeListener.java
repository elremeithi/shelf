package app.shelf.sync;

import android.app.Notification;
import android.content.ComponentName;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Reads new notifications (text messages, bank and app sign-in alerts) for one-time codes and
 * sends just those to the hub, so they pop up on the PC at once. Notifications without a code
 * never leave the phone. When Vela Maps' own one goes away, a drive ended (VelaTrips). It runs only after you allow notification access for Shelf.
 */
public class CodeListener extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        String text = textOf(n);
        if (!text.isEmpty()) CodeSender.offer(this, text, "notification");
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !VelaTrips.VELA.equals(sbn.getPackageName()) || sbn.getNotification() == null) return;
        if ((sbn.getNotification().flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) != 0) VelaTrips.ended(this);
    }

    @Override
    public void onListenerDisconnected() {
        // Android can unbind a listener (after an update, or to save memory): ask to come back.
        requestRebind(new ComponentName(this, CodeListener.class));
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
