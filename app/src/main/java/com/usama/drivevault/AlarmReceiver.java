package com.usama.drivevault;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The daily sync time arrived for a pair. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        long id = i.getLongExtra("pair", 0);
        Pair p = Db.get(c).pair(id);
        if (p == null) return;
        Scheduler.schedule(c, p);   // tomorrow's alarm
        if (p.enabled) {
            Db.get(c).log(p.name + ": daily sync started");
            SyncService.start(c, id);
        }
        Updater.backgroundCheck(c);
    }
}
