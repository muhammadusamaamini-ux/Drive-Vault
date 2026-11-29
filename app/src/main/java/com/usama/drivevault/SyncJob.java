package com.usama.drivevault;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Android starts this when the internet (or Wi-Fi) is back, so a sync that was waiting continues
 * on its own. It hands over to SyncService, or does the work itself if Android won't allow that.
 */
public class SyncJob extends JobService {

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(JobParameters params) {
        if (SyncEngine.running) return false;
        if (!SyncEngine.hasRequests(this)) {
            for (Long id : Db.get(this).pairsWithWork()) SyncEngine.request(this, id);
            if (!SyncEngine.hasRequests(this)) return false;
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                startForegroundService(new android.content.Intent(this, SyncService.class));
            } else {
                startService(new android.content.Intent(this, SyncService.class));
            }
            return false;
        } catch (Exception notAllowed) {
            stopped = false;
            new Thread(() -> {
                SyncEngine.Outcome o = SyncEngine.run(this, () -> stopped, null);
                SyncService.finish(this, o);
                jobFinished(params, false);
            }, "DriveVault-job").start();
            return true;
        }
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        Scheduler.networkJob(this, 60_000);
        return false;
    }
}
