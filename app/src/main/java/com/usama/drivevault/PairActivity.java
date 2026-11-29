package com.usama.drivevault;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

/** Add or edit one phone-folder → Drive-folder link. */
public class PairActivity extends Activity {

    private static final int REQ_LOCAL = 1, REQ_DRIVE = 2;

    private Pair p;
    private boolean isNew;
    private String origLocal, origDrive;
    private EditText name;
    private TextView localText, driveText, timeText;
    private Switch daily;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        long id = getIntent().getLongExtra("pair", 0);
        p = id == 0 ? null : Db.get(this).pair(id);
        isNew = p == null;
        if (isNew) {
            p = new Pair();
            p.schedule = 2 * 60;   // 2:00 AM by default
        }
        origLocal = isNew ? null : p.localUri;
        origDrive = isNew ? null : p.driveId;
        if (b != null) restore(b);
        build();
    }

    private void build() {
        LinearLayout col = Ui.screen(this, isNew ? "Add folder" : "Edit folder", true);

        col.addView(Ui.label(this, "NAME"));
        LinearLayout c0 = Ui.card(this);
        name = new EditText(this);
        name.setHint("e.g. Camera photos");
        name.setText(p.name);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        c0.addView(name);
        col.addView(c0);

        col.addView(Ui.label(this, "PHONE FOLDER"));
        LinearLayout c1 = Ui.card(this);
        localText = Ui.text(this, p.localUri == null ? "Not chosen" : "📱 " + p.localPath, 15, Ui.TEXT, false);
        c1.addView(localText);
        Button pickLocal = Ui.button(this, p.localUri == null ? "Choose phone folder" : "Change", false);
        pickLocal.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_LOCAL);
        });
        c1.addView(Ui.row(this, pickLocal));
        Switch subs = new Switch(this);
        subs.setText("Include sub-folders");
        subs.setTextSize(15);
        subs.setChecked(p.subfolders);
        subs.setOnCheckedChangeListener((v, on) -> p.subfolders = on);
        Ui.margins(subs, 10);
        c1.addView(subs);
        col.addView(c1);

        col.addView(Ui.label(this, "GOOGLE DRIVE FOLDER"));
        LinearLayout c2 = Ui.card(this);
        driveText = Ui.text(this, p.driveId == null ? "Not chosen" : "☁️ " + p.drivePath, 15, Ui.TEXT, false);
        c2.addView(driveText);
        Button pickDrive = Ui.button(this, p.driveId == null ? "Choose Drive folder" : "Change", false);
        pickDrive.setOnClickListener(v -> {
            if (Prefs.account(this) == null) {
                Ui.toast(this, "Sign in with Google first (on the main screen).");
                return;
            }
            startActivityForResult(new Intent(this, DriveFolderActivity.class), REQ_DRIVE);
        });
        c2.addView(Ui.row(this, pickDrive));
        col.addView(c2);

        col.addView(Ui.label(this, "AFTER A FILE IS ON DRIVE"));
        LinearLayout c3 = Ui.card(this);
        RadioGroup rg = new RadioGroup(this);
        RadioButton keep = new RadioButton(this);
        keep.setText("Keep it on the phone");
        keep.setTextSize(15);
        keep.setId(100);
        RadioButton del = new RadioButton(this);
        del.setText("Delete it from the phone (frees space)");
        del.setTextSize(15);
        del.setId(101);
        rg.addView(keep);
        rg.addView(del);
        rg.check(p.mode == Pair.DELETE_AFTER ? 101 : 100);
        rg.setOnCheckedChangeListener((g, idChecked) -> {
            if (idChecked == 101 && p.mode != Pair.DELETE_AFTER) {
                new AlertDialog.Builder(this)
                        .setTitle("Delete from phone after upload?")
                        .setMessage("Each file is deleted from the phone only after DriveVault confirms Drive has an "
                                + "identical copy (same size and fingerprint). The files stay on Google Drive.")
                        .setPositiveButton("Yes, delete after upload", (d, w) -> p.mode = Pair.DELETE_AFTER)
                        .setNegativeButton("Cancel", (d, w) -> g.check(100))
                        .setOnCancelListener(d -> g.check(100))
                        .show();
            } else if (idChecked == 100) {
                p.mode = Pair.KEEP;
            }
        });
        c3.addView(rg);
        c3.addView(Ui.text(this, "You can also delete uploaded files any time with \"Free up space\".",
                12, Ui.SUB, false));
        col.addView(c3);

        col.addView(Ui.label(this, "DAILY SYNC"));
        LinearLayout c4 = Ui.card(this);
        daily = new Switch(this);
        daily.setText("Sync automatically every day");
        daily.setTextSize(15);
        daily.setChecked(p.schedule >= 0);
        c4.addView(daily);
        int shown = p.schedule >= 0 ? p.schedule : 2 * 60;
        timeText = Ui.text(this, "At " + Ui.time(shown), 15, Ui.BLUE, true);
        Ui.margins(timeText, 8);
        c4.addView(timeText);
        final int[] minute = {shown};
        Button change = Ui.button(this, "Change time", false);
        change.setOnClickListener(v -> new TimePickerDialog(this, (tp, hh, mm) -> {
            minute[0] = hh * 60 + mm;
            timeText.setText("At " + Ui.time(minute[0]));
            daily.setChecked(true);
            p.schedule = minute[0];
        }, minute[0] / 60, minute[0] % 60, false).show());
        c4.addView(Ui.row(this, change));
        daily.setOnCheckedChangeListener((v, on) -> p.schedule = on ? minute[0] : -1);
        col.addView(c4);

        LinearLayout c5 = Ui.card(this);
        Switch enabled = new Switch(this);
        enabled.setText("Folder active (turn off to pause it)");
        enabled.setTextSize(15);
        enabled.setChecked(p.enabled);
        enabled.setOnCheckedChangeListener((v, on) -> p.enabled = on);
        c5.addView(enabled);
        col.addView(c5);

        Button save = Ui.button(this, "Save", true);
        save.setOnClickListener(v -> save());
        col.addView(Ui.row(this, save));
        if (!isNew) {
            Button remove = Ui.danger(this, "Remove this folder from DriveVault");
            remove.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Remove \"" + p.name + "\"?")
                    .setMessage("DriveVault stops syncing this folder. No files are deleted, on the phone or on Drive.")
                    .setPositiveButton("Remove", (d, w) -> {
                        Scheduler.cancel(this, p.id);
                        Db.get(this).deletePair(p.id);
                        finish();
                    })
                    .setNegativeButton("Cancel", null)
                    .show());
            col.addView(Ui.row(this, remove));
        }
    }

    private void save() {
        p.name = name.getText().toString().trim();
        if (p.localUri == null) { Ui.toast(this, "Choose the phone folder."); return; }
        if (p.driveId == null) { Ui.toast(this, "Choose the Google Drive folder."); return; }
        if (p.name.isEmpty()) {
            String path = p.localPath;
            p.name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        }
        Db db = Db.get(this);
        boolean changedFolders = !isNew && (!p.localUri.equals(origLocal) || !p.driveId.equals(origDrive));
        db.savePair(p);
        if (changedFolders) db.resetPairFiles(p.id);
        Scheduler.schedule(this, p);
        db.log(p.name + ": saved (" + p.localPath + " → " + p.drivePath + ", " + p.scheduleText() + ")");
        if (isNew) {
            new AlertDialog.Builder(this)
                    .setTitle("Saved")
                    .setMessage("Start the first sync of \"" + p.name + "\" now?")
                    .setPositiveButton("Sync now", (d, w) -> {
                        SyncService.start(this, p.id);
                        finish();
                    })
                    .setNegativeButton("Later", (d, w) -> finish())
                    .setOnCancelListener(d -> finish())
                    .show();
        } else {
            finish();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        p.name = name.getText().toString();
        if (req == REQ_LOCAL) {
            Uri tree = data.getData();
            if (tree == null) return;
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) {
                Ui.toast(this, "Android didn't give permission for that folder. Try another one.");
                return;
            }
            p.localUri = tree.toString();
            p.localPath = LocalTree.prettyPath(tree);
        } else if (req == REQ_DRIVE) {
            p.driveId = data.getStringExtra("id");
            p.drivePath = data.getStringExtra("path");
        }
        build();
    }

    // Keep choices if Android recreates the screen (e.g. after the folder picker).
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (name != null) p.name = name.getText().toString();
        out.putString("name", p.name);
        out.putString("localUri", p.localUri);
        out.putString("localPath", p.localPath);
        out.putString("driveId", p.driveId);
        out.putString("drivePath", p.drivePath);
        out.putInt("mode", p.mode);
        out.putBoolean("subs", p.subfolders);
        out.putInt("schedule", p.schedule);
        out.putBoolean("enabled", p.enabled);
    }

    private void restore(Bundle b) {
        if (!b.containsKey("name")) return;
        p.name = b.getString("name");
        p.localUri = b.getString("localUri");
        p.localPath = b.getString("localPath");
        p.driveId = b.getString("driveId");
        p.drivePath = b.getString("drivePath");
        p.mode = b.getInt("mode");
        p.subfolders = b.getBoolean("subs");
        p.schedule = b.getInt("schedule");
        p.enabled = b.getBoolean("enabled");
    }
}
