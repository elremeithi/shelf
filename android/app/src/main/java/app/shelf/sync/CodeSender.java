package app.shelf.sync;

import android.content.Context;
import android.util.Log;

/**
 * Sends a one-time code found on the phone (a text message or a notification) to the hub at
 * once, so it pops up on the PC with no tap on the phone. The same code from both places is
 * sent once. If the hub can't be reached it tries again for about a minute: a code is only
 * useful for a few minutes.
 */
final class CodeSender {
    private CodeSender() {}

    private static String lastCode = "";
    private static long lastAt;
    private static final long[] RETRY_MS = {0, 2_000, 5_000, 10_000, 20_000, 30_000};

    /** Returns true when text holds a code that is now on its way. */
    static boolean offer(Context c, String text, String source) {
        Context app = c.getApplicationContext();
        if (text == null || !ClipClient.signedIn(app) || !ClipClient.on(app) || !ClipClient.sendCodes(app)) return false;
        String code = Otp.detect(text, ClipClient.keywords(app));
        if (code.isEmpty() || Otp.blocked(text, ClipClient.block(app))) return false;
        synchronized (CodeSender.class) {
            // The same code again: the SMS and its notification, or an updated notification.
            if (code.equals(lastCode) && System.currentTimeMillis() - lastAt < 120_000) return true;
            lastCode = code;
            lastAt = System.currentTimeMillis();
        }
        Ui.IO.execute(() -> {
            for (long wait : RETRY_MS) {
                try {
                    if (wait > 0) Thread.sleep(wait);
                    ClipClient.of(app).send(text, "notification", "otp");
                    return;
                } catch (ClipClient.SignedOut e) {
                    return;
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    Log.w(ClipService.TAG, "sending a code (" + source + "): " + e);
                }
            }
        });
        return true;
    }
}
