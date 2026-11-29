package com.usama.drivevault;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After the phone restarts (or the app updates): put alarms back and continue unfinished uploads. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Scheduler.scheduleAll(c);
        for (Long id : Db.get(c).pairsWithWork()) SyncEngine.request(c, id);
        if (SyncEngine.hasRequests(c)) {
            Db.get(c).log("Phone restarted — continuing unfinished uploads");
            if (Net.ok(c)) SyncService.startService(c);
            else Scheduler.networkJob(c, 0);
        }
    }
}
