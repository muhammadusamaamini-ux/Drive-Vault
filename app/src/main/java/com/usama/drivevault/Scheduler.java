package com.usama.drivevault;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** Daily sync alarms and the "continue when internet is back" job. */
final class Scheduler {
    private Scheduler() {}

    private static final int JOB_ID = 7001;

    static void scheduleAll(Context c) {
        for (Pair p : Db.get(c).pairs()) schedule(c, p);
    }

    private static PendingIntent alarmIntent(Context c, long pairId) {
        Intent i = new Intent(c, AlarmReceiver.class).putExtra("pair", pairId);
        return PendingIntent.getBroadcast(c, (int) pairId, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c, Pair p) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = alarmIntent(c, p.id);
        am.cancel(pi);
        if (p.schedule < 0 || !p.enabled) return;
        long when = nextTime(p.schedule);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        }
    }

    static void cancel(Context c, long pairId) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(alarmIntent(c, pairId));
    }

    static long nextTime(int minuteOfDay) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
        cal.set(Calendar.MINUTE, minuteOfDay % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 5000) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** Runs SyncJob once a suitable connection is available (survives restarts). */
    static void networkJob(Context c, long minDelayMs) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(c, SyncJob.class))
                .setRequiredNetworkType(Prefs.wifiOnly(c) ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true);
        if (minDelayMs > 0) b.setMinimumLatency(minDelayMs);
        try {
            js.schedule(b.build());
        } catch (Exception ignored) {
        }
    }
}
