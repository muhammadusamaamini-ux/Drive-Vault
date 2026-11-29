package com.usama.drivevault;

import android.Manifest;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;

import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_ACCOUNT = 10, REQ_AUTH = 11;

    private LinearLayout col;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean wasRunning;

    // live card
    private LinearLayout live;
    private TextView liveTitle, liveFile, liveStats;
    private ProgressBar liveBar;

    // account card
    private TextView accountText, storageText;
    private Button signInButton;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateLive();
            if (wasRunning && !SyncEngine.running) build();   // a run just ended: refresh numbers
            wasRunning = SyncEngine.running;
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    private void handleIntent(Intent i) {
        if (i != null && i.getBooleanExtra("check_update", false)) {
            i.removeExtra("check_update");
            h.post(() -> Updater.check(this));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
        wasRunning = SyncEngine.running;
        h.post(tick);
        Updater.backgroundCheck(this);
        Notifier.cancel(this, Notifier.ID_SIGNIN);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    // ------------------------------------------------------------------ screen

    private void build() {
        col = Ui.screen(this, "DriveVault", false);

        // Account
        LinearLayout acc = Ui.card(this);
        accountText = Ui.text(this, "", 15, Ui.TEXT, true);
        storageText = Ui.text(this, "", 13, Ui.SUB, false);
        signInButton = Ui.button(this, "Sign in with Google", true);
        signInButton.setOnClickListener(v -> chooseAccount());
        acc.addView(accountText);
        acc.addView(storageText);
        acc.addView(Ui.row(this, signInButton));
        col.addView(acc);
        refreshAccount();

        // Background-running warning
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            LinearLayout warn = Ui.card(this);
            warn.addView(Ui.text(this, "Allow background running", 15, Ui.AMBER, true));
            warn.addView(Ui.text(this, "So daily syncs start on time and uploads continue with the screen off.",
                    13, Ui.SUB, false));
            Button allow = Ui.button(this, "Allow", true);
            allow.setOnClickListener(v -> askBatteryExemption());
            warn.addView(Ui.row(this, allow));
            col.addView(warn);
        }

        // Live progress
        live = Ui.card(this);
        liveTitle = Ui.text(this, "", 15, Ui.BLUE, true);
        liveFile = Ui.text(this, "", 13, Ui.TEXT, false);
        liveBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        liveBar.setMax(1000);
        liveStats = Ui.text(this, "", 13, Ui.SUB, false);
        Button stop = Ui.danger(this, "Stop");
        stop.setOnClickListener(v -> SyncService.stop(this));
        live.addView(liveTitle);
        live.addView(liveFile);
        live.addView(liveBar);
        live.addView(liveStats);
        live.addView(Ui.row(this, stop));
        col.addView(live);
        updateLive();

        // Folder pairs
        List<Pair> pairs = Db.get(this).pairs();
        col.addView(Ui.label(this, "FOLDERS"));
        if (pairs.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "No folders yet", 15, Ui.TEXT, true));
            empty.addView(Ui.text(this, "Add a phone folder and choose where it should go on your Google Drive. "
                    + "You can add as many as you like.", 13, Ui.SUB, false));
            col.addView(empty);
        }
        for (Pair p : pairs) col.addView(pairCard(p));

        Button add = Ui.button(this, "+  Add folder", true);
        add.setOnClickListener(v -> startActivity(new Intent(this, PairActivity.class)));
        Button all = Ui.button(this, "Sync all now", false);
        all.setOnClickListener(v -> syncNow(SyncEngine.ALL));
        col.addView(pairs.isEmpty() ? Ui.row(this, add) : Ui.row(this, add, all));

        // Settings
        col.addView(Ui.label(this, "SETTINGS"));
        LinearLayout s = Ui.card(this);
        Switch wifi = new Switch(this);
        wifi.setText("Upload on Wi-Fi only");
        wifi.setTextSize(15);
        wifi.setTextColor(Ui.TEXT);
        wifi.setChecked(Prefs.wifiOnly(this));
        wifi.setOnCheckedChangeListener((v, on) -> Prefs.setWifiOnly(this, on));
        s.addView(wifi);
        s.addView(Ui.text(this, "When off, mobile data is used too.", 12, Ui.SUB, false));
        Button upd = Ui.button(this, "Check for updates", false);
        upd.setOnClickListener(v -> Updater.check(this));
        Button log = Ui.button(this, "Activity log", false);
        log.setOnClickListener(v -> startActivity(new Intent(this, LogActivity.class)));
        s.addView(Ui.row(this, upd, log));
        TextView ver = Ui.text(this, "DriveVault build " + Updater.installedBuild(this), 12, Ui.SUB, false);
        Ui.margins(ver, 10);
        s.addView(ver);
        col.addView(s);
    }

    private View pairCard(Pair p) {
        LinearLayout card = Ui.card(this);
        TextView name = Ui.text(this, p.name + (p.enabled ? "" : "  (paused)"), 17, Ui.TEXT, true);
        card.addView(name);
        TextView route = Ui.text(this, "📱 " + p.localPath + "\n☁️ " + p.drivePath, 13, Ui.TEXT, false);
        Ui.margins(route, 4);
        card.addView(route);
        String opts = p.scheduleText() + "  •  "
                + (p.mode == Pair.DELETE_AFTER ? "Removes from phone after upload" : "Keeps files on phone");
        card.addView(Ui.text(this, opts, 12, Ui.SUB, false));

        int[] n = Db.get(this).counts(p.id);
        StringBuilder sb = new StringBuilder();
        sb.append("On Drive: ").append(n[0]);
        if (n[1] > 0) sb.append("   Waiting: ").append(n[1]);
        if (n[2] > 0) sb.append("   Failed: ").append(n[2]);
        if (n[3] > 0) sb.append("   Removed from phone: ").append(n[3]);
        TextView counts = Ui.text(this, sb.toString(), 13, n[2] > 0 ? Ui.RED : Ui.GREEN, true);
        Ui.margins(counts, 8);
        card.addView(counts);
        String last = "Last sync: " + Ui.when(this, p.lastSync)
                + (p.lastResult == null || p.lastResult.isEmpty() ? "" : " — " + p.lastResult);
        card.addView(Ui.text(this, last, 12, Ui.SUB, false));

        Button sync = Ui.button(this, "Sync now", true);
        sync.setOnClickListener(v -> syncNow(p.id));
        Button free = Ui.button(this, "Free up space", false);
        free.setOnClickListener(v -> startActivity(new Intent(this, FreeUpActivity.class).putExtra("pair", p.id)));
        Button edit = Ui.button(this, "Edit", false);
        edit.setOnClickListener(v -> startActivity(new Intent(this, PairActivity.class).putExtra("pair", p.id)));
        card.addView(Ui.row(this, sync, free, edit));
        return card;
    }

    private void updateLive() {
        if (live == null) return;
        boolean on = SyncEngine.running;
        live.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;
        if ("Uploading".equals(SyncEngine.phase) && SyncEngine.count > 0) {
            liveTitle.setText(SyncEngine.pairName + " — file " + SyncEngine.index + " of " + SyncEngine.count);
            int pct = SyncEngine.fileSize > 0 ? (int) (SyncEngine.fileSent * 100 / SyncEngine.fileSize) : 100;
            liveFile.setText(SyncEngine.fileName + "  (" + pct + "% of " + Ui.size(SyncEngine.fileSize) + ")");
            long done = SyncEngine.doneBytes + SyncEngine.fileSent;
            liveBar.setIndeterminate(SyncEngine.totalBytes <= 0);
            if (SyncEngine.totalBytes > 0) liveBar.setProgress((int) Math.min(1000, done * 1000 / SyncEngine.totalBytes));
            String speed = SyncEngine.speed > 0 ? "  •  " + Ui.size((long) SyncEngine.speed) + "/s" : "";
            String left = "";
            if (SyncEngine.speed > 0 && SyncEngine.totalBytes > done) {
                long sec = (long) ((SyncEngine.totalBytes - done) / SyncEngine.speed);
                left = "  •  about " + (sec >= 3600 ? (sec / 3600) + " h " + (sec % 3600 / 60) + " min"
                        : sec >= 60 ? (sec / 60) + " min" : sec + " s") + " left";
            }
            liveStats.setText(Ui.size(done) + " of " + Ui.size(SyncEngine.totalBytes) + speed + left);
        } else {
            liveTitle.setText(SyncEngine.pairName.isEmpty() ? "Syncing" : SyncEngine.pairName);
            liveFile.setText(SyncEngine.phase);
            liveBar.setIndeterminate(true);
            liveStats.setText("");
        }
    }

    private void syncNow(long pairId) {
        if (Prefs.account(this) == null) {
            Ui.toast(this, "Sign in with Google first.");
            return;
        }
        if (!Net.ok(this)) {
            Ui.toast(this, Net.waitingText(this) + " — the sync will start when you're connected.");
            SyncEngine.request(this, pairId);
            Scheduler.networkJob(this, 0);
            return;
        }
        SyncService.start(this, pairId);
        h.postDelayed(this::updateLive, 300);
    }

    private void askBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    // ------------------------------------------------------------------ Google account

    private void refreshAccount() {
        String acc = Prefs.account(this);
        if (acc == null) {
            accountText.setText("Not signed in");
            storageText.setText("Sign in with the Google account whose Drive you want to use.");
            signInButton.setText("Sign in with Google");
            return;
        }
        accountText.setText("☁️ " + acc);
        storageText.setText("Checking Drive…");
        signInButton.setText("Switch account");
        new Thread(() -> {
            String msg;
            boolean needSignIn = false;
            try {
                String[] a = new Drive(this).about();
                long used = Long.parseLong(a[1]), limit = Long.parseLong(a[2]);
                msg = "Drive storage: " + Ui.size(used) + (limit > 0 ? " of " + Ui.size(limit) + " used"
                        + "  (" + Ui.size(Math.max(0, limit - used)) + " free)" : " used");
            } catch (Auth.NeedSignIn e) {
                msg = "Please sign in again to give DriveVault access to Drive.";
                needSignIn = true;
            } catch (Exception e) {
                msg = "Couldn't reach Drive: " + e.getMessage();
            }
            final String m = msg;
            final boolean again = needSignIn;
            runOnUiThread(() -> {
                if (storageText == null) return;
                storageText.setText(m);
                if (again) signInButton.setText("Sign in again");
            });
        }).start();
    }

    private void chooseAccount() {
        if (Prefs.account(this) != null && !"Sign in again".contentEquals(signInButton.getText())) {
            new AlertDialog.Builder(this)
                    .setTitle("Switch Google account?")
                    .setMessage("Your folders stay set up, but they point to Drive folders in the current account. "
                            + "After switching, edit each folder and choose its Drive folder again.")
                    .setPositiveButton("Switch", (d, w) -> pickAccount())
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        if (Prefs.account(this) != null) authorize();
        else pickAccount();
    }

    private void pickAccount() {
        Intent i = AccountManager.newChooseAccountIntent(null, null, new String[]{"com.google"},
                null, null, null, null);
        startActivityForResult(i, REQ_ACCOUNT);
    }

    private void authorize() {
        Identity.getAuthorizationClient(this).authorize(Auth.request(this))
                .addOnSuccessListener(r -> {
                    if (r.hasResolution()) {
                        try {
                            startIntentSenderForResult(r.getPendingIntent().getIntentSender(), REQ_AUTH,
                                    null, 0, 0, 0);
                        } catch (IntentSender.SendIntentException e) {
                            signInFailed(e.getMessage());
                        }
                    } else {
                        signedIn(r);
                    }
                })
                .addOnFailureListener(e -> signInFailed(e.getMessage()));
    }

    private void signedIn(AuthorizationResult r) {
        if (r.getAccessToken() == null) {
            signInFailed("Google didn't give permission");
            return;
        }
        Auth.remember(r.getAccessToken());
        Db.get(this).log("Signed in as " + Prefs.account(this));
        Ui.toast(this, "Signed in. DriveVault can now use your Drive.");
        build();
        // Continue anything that was waiting for sign-in.
        for (Long id : Db.get(this).pairsWithWork()) SyncEngine.request(this, id);
        if (SyncEngine.hasRequests(this) && Net.ok(this)) SyncService.startService(this);
    }

    private void signInFailed(String why) {
        String msg = "Google sign-in didn't work" + (why == null ? "." : ":\n" + why);
        if (why != null && (why.contains("10:") || why.contains("DEVELOPER_ERROR") || why.contains("16:"))) {
            msg += "\n\nThis usually means the Google Cloud setup isn't finished: the Android OAuth client must "
                    + "use package name com.usama.drivevault and the SHA-1 shown in the setup guide.";
        }
        new AlertDialog.Builder(this).setTitle("Sign-in problem").setMessage(msg)
                .setPositiveButton("OK", null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ACCOUNT) {
            if (res != RESULT_OK || data == null) return;
            String name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
            if (name == null) return;
            String old = Prefs.account(this);
            if (old != null && !old.equals(name)) Auth.signOut(this);
            Prefs.setAccount(this, name);
            authorize();
        } else if (req == REQ_AUTH) {
            if (res != RESULT_OK) {
                signInFailed(Auth.cancelReason(this, data));
                return;
            }
            try {
                signedIn(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data));
            } catch (ApiException e) {
                signInFailed(e.getStatusCode() + ": " + e.getMessage());
            }
        }
    }
}
