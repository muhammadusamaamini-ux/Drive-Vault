package com.usama.drivevault;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

final class Notifier {
    private Notifier() {}

    static final int ID_PROGRESS = 1, ID_DONE = 2, ID_SIGNIN = 3, ID_UPDATE = 4;
    private static final String CH_SYNC = "sync", CH_DONE = "done", CH_UPDATE = "update";

    private static NotificationManager nm(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH_SYNC) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH_SYNC, "Sync progress",
                    NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel(CH_DONE, "Sync results",
                    NotificationManager.IMPORTANCE_DEFAULT));
            nm.createNotificationChannel(new NotificationChannel(CH_UPDATE, "App updates",
                    NotificationManager.IMPORTANCE_HIGH));
        }
        return nm;
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context c, String channel) {
        nm(c);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, channel) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_stat).setColor(0xFF1A73E8).setContentIntent(openApp(c, null));
        return b;
    }

    static PendingIntent openApp(Context c, String extra) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (extra != null) i.putExtra(extra, true);
        return PendingIntent.getActivity(c, extra == null ? 0 : extra.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static Notification progress(Context c, String title, String text, int max, int value, boolean indeterminate) {
        Intent stop = new Intent(c, ActionReceiver.class);
        PendingIntent stopPi = PendingIntent.getBroadcast(c, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return builder(c, CH_SYNC)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(max, value, indeterminate)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_stat), "Stop", stopPi).build())
                .build();
    }

    static void showProgress(Context c) {
        String title, text;
        int max = 1000, value = 0;
        boolean ind = true;
        if (!SyncEngine.running) {
            title = "Finishing…";
            text = "";
        } else if ("Uploading".equals(SyncEngine.phase) && SyncEngine.count > 0) {
            title = SyncEngine.pairName + " — file " + SyncEngine.index + " of " + SyncEngine.count;
            long done = SyncEngine.doneBytes + SyncEngine.fileSent;
            text = SyncEngine.fileName + "\n" + Ui.size(done) + " of " + Ui.size(SyncEngine.totalBytes)
                    + (SyncEngine.speed > 0 ? " • " + Ui.size((long) SyncEngine.speed) + "/s" : "");
            if (SyncEngine.totalBytes > 0) {
                value = (int) Math.min(1000, done * 1000 / SyncEngine.totalBytes);
                ind = false;
            }
        } else {
            title = SyncEngine.pairName.isEmpty() ? "DriveVault" : SyncEngine.pairName;
            text = SyncEngine.phase;
        }
        nm(c).notify(ID_PROGRESS, progress(c, title, text, max, value, ind));
    }

    static void done(Context c, String title, String text) {
        nm(c).notify(ID_DONE, builder(c, CH_DONE)
                .setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true).build());
    }

    static void waiting(Context c) {
        done(c, Net.waitingText(c), "The sync will continue by itself when you're connected.");
    }

    static void needSignIn(Context c) {
        nm(c).notify(ID_SIGNIN, builder(c, CH_DONE)
                .setContentTitle("DriveVault needs you to sign in")
                .setContentText("Tap to open the app and sign in to Google again.")
                .setAutoCancel(true).build());
    }

    static void updateAvailable(Context c, int build, String notes) {
        String text = notes == null || notes.isEmpty() ? "Tap to update." : "What's new:\n" + notes;
        nm(c).notify(ID_UPDATE, builder(c, CH_UPDATE)
                .setContentTitle("DriveVault update available (build " + build + ")")
                .setContentText(notes == null || notes.isEmpty() ? "Tap to update." : notes)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp(c, "check_update"))
                .setAutoCancel(true).build());
    }

    static void cancel(Context c, int id) {
        nm(c).cancel(id);
    }
}
