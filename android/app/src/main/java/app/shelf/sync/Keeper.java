package app.shelf.sync;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/** Every quarter of an hour: are codes still seen, and are the chosen apps still kept awake, and is the hotspot still looked after? Takes a second or two. */
public class Keeper extends Worker {
    public Keeper(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    @NonNull
    @Override
    public Result doWork() {
        Context c = getApplicationContext();
        Codes.check(c);
        try { Awake.check(c); } catch (Exception e) { Log.w("awake", "check: " + e); }
        if (Hotspot.on(c) && !HotspotService.running) HotspotService.sync(c);
        if (Wireguard.on(c) && !WireguardService.running) WireguardService.sync(c);
        return Result.success();
    }

    static void plan(Context ctx) {
        Context c = ctx.getApplicationContext();
        WorkManager wm = WorkManager.getInstance(c);
        if (!Codes.wanted(c) && Awake.chosen(c).isEmpty() && !Hotspot.on(c) && !Wireguard.on(c)) { wm.cancelUniqueWork("keeper"); return; }
        wm.enqueueUniquePeriodicWork("keeper", ExistingPeriodicWorkPolicy.KEEP, new PeriodicWorkRequest.Builder(Keeper.class, 15, TimeUnit.MINUTES).build());
    }
}
