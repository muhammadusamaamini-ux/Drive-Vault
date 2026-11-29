package com.usama.drivevault;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Runs the sync with a notification, so Android doesn't stop it halfway and it keeps going with
 * the screen off.
 */
public class SyncService extends Service {

    static final String ACTION_STOP = "com.usama.drivevault.STOP";

    private static volatile boolean stopRequested;
    private Thread worker;

    /** Asks for a sync (pairId or SyncEngine.ALL) and starts the service. */
    static void start(Context c, long pairId) {
        SyncEngine.request(c, pairId);
        startService(c);
    }

    /** Starts the service for whatever is already requested. */
    static void startService(Context c) {
        Intent i = new Intent(c, SyncService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            // Android didn't allow starting from the background right now: let the job do it.
            Scheduler.networkJob(c, 0);
        }
    }

    static void stop(Context c) {
        stopRequested = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = Notifier.progress(this, "Starting…", "", 0, 0, true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(Notifier.ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(Notifier.ID_PROGRESS, n);
        }
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopRequested = true;
            return START_NOT_STICKY;
        }
        if (worker == null || !worker.isAlive()) {
            stopRequested = false;
            worker = new Thread(this::work, "DriveVault-sync");
            worker.start();
        }
        return START_NOT_STICKY;
    }

    private void work() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DriveVault:sync");
        wl.setReferenceCounted(false);
        SyncEngine.Outcome total = null;
        try {
            wl.acquire(24L * 3600_000L);
            final long[] last = {0};
            SyncEngine.Listener l = () -> {
                long t = System.currentTimeMillis();
                if (t - last[0] < 1000 && SyncEngine.running) return;
                last[0] = t;
                Notifier.showProgress(this);
            };
            // Keep going while new requests arrive during a run.
            do {
                SyncEngine.Outcome o = SyncEngine.run(this, () -> stopRequested, l);
                total = merge(total, o);
                if (o.waitingNetwork || o.needSignIn || o.driveFull || o.stopped) break;
            } while (SyncEngine.hasRequests(this) && !stopRequested);
        } finally {
            if (wl.isHeld()) wl.release();
        }
        finish(this, total);
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        stopSelf();
    }

    /** What happens after a run, wherever it ran (service or job). */
    static void finish(Context c, SyncEngine.Outcome o) {
        if (o == null) return;
        if (o.waitingNetwork) {
            Scheduler.networkJob(c, 0);
            Notifier.waiting(c);
        } else if (o.needSignIn) {
            Notifier.needSignIn(c);
        } else if (o.driveFull) {
            Notifier.done(c, "Stopped: Google Drive is full", "Free some space on Drive, then tap Sync now.");
        } else if (!o.stopped && (o.uploaded > 0 || o.failed > 0 || o.deleted > 0)) {
            String text = o.summary();
            if (!o.problems.isEmpty()) text += "\n" + o.problems.get(0);
            Notifier.done(c, o.failed > 0 ? "Sync finished with problems" : "Sync finished", text);
        }
    }

    private static SyncEngine.Outcome merge(SyncEngine.Outcome a, SyncEngine.Outcome b) {
        if (a == null) return b;
        b.uploaded += a.uploaded;
        b.alreadyThere += a.alreadyThere;
        b.failed += a.failed;
        b.deleted += a.deleted;
        b.bytes += a.bytes;
        b.freed += a.freed;
        b.problems.addAll(0, a.problems);
        return b;
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
