package com.usama.drivevault;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The "Stop" button on the sync notification. */
public class ActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        SyncService.stop(c);
    }
}
