package app.shelf.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts clipboard sync again after the phone restarts or the app is updated. */
public class ClipBoot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (ClipClient.signedIn(c) && ClipClient.on(c)) ClipService.sync(c);
    }
}
