package com.usama.drivevault;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;

/** Pick files that are already on Drive and delete them from the phone. */
public class FreeUpActivity extends Activity {

    private Pair p;
    private List<Db.FileRow> rows;
    private boolean[] checked;
    private TextView summary;
    private BaseAdapter adapter;
    private volatile boolean cancel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = Db.get(this).pair(getIntent().getLongExtra("pair", 0));
        if (p == null) { finish(); return; }
        rows = Db.get(this).uploadedOnPhone(p.id);
        checked = new boolean[rows.size()];

        LinearLayout col = Ui.screen(this, "Free up space", true);
        // The screen helper puts a ScrollView around col; a list needs the space directly instead.
        View scroll = (View) col.getParent();
        LinearLayout root = (LinearLayout) scroll.getParent();
        root.removeView(scroll);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        root.addView(col, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout head = Ui.card(this);
        head.addView(Ui.text(this, p.name, 16, Ui.TEXT, true));
        head.addView(Ui.text(this, rows.isEmpty()
                ? "No uploaded files are on the phone right now. Sync first, then come back."
                : "These files are already on Google Drive. Select the ones you don't need on the phone. "
                + "Each one is checked against Drive before it's deleted.", 13, Ui.SUB, false));
        summary = Ui.text(this, "", 14, Ui.BLUE, true);
        Ui.margins(summary, 8);
        head.addView(summary);
        Button all = Ui.button(this, "Select all", false);
        all.setOnClickListener(v -> {
            boolean any = false;
            for (boolean c : checked) any |= !c;
            for (int i = 0; i < checked.length; i++) checked[i] = any;
            refresh();
        });
        Button del = Ui.button(this, "Delete from phone", true);
        del.setOnClickListener(v -> confirm());
        head.addView(Ui.row(this, all, del));
        col.addView(head);

        ListView lv = new ListView(this);
        lv.setDivider(null);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return rows.get(i).id; }

            @Override
            public View getView(int i, View v, ViewGroup parent) {
                LinearLayout r;
                CheckBox cb;
                TextView name, info;
                if (v == null) {
                    r = new LinearLayout(FreeUpActivity.this);
                    r.setOrientation(LinearLayout.HORIZONTAL);
                    r.setPadding(Ui.dp(FreeUpActivity.this, 8), Ui.dp(FreeUpActivity.this, 8),
                            Ui.dp(FreeUpActivity.this, 8), Ui.dp(FreeUpActivity.this, 8));
                    r.setBackgroundColor(Ui.CARD);
                    cb = new CheckBox(FreeUpActivity.this);
                    cb.setClickable(false);
                    cb.setFocusable(false);
                    LinearLayout texts = new LinearLayout(FreeUpActivity.this);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    name = Ui.text(FreeUpActivity.this, "", 14, Ui.TEXT, false);
                    info = Ui.text(FreeUpActivity.this, "", 12, Ui.SUB, false);
                    texts.addView(name);
                    texts.addView(info);
                    r.addView(cb);
                    r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
                    r.setTag(new Object[]{cb, name, info});
                } else {
                    r = (LinearLayout) v;
                }
                Object[] t = (Object[]) r.getTag();
                cb = (CheckBox) t[0];
                name = (TextView) t[1];
                info = (TextView) t[2];
                Db.FileRow f = rows.get(i);
                cb.setChecked(checked[i]);
                name.setText(f.rel);
                info.setText(Ui.size(f.size) + "  •  on Drive since " + Ui.when(FreeUpActivity.this, f.uploadedAt));
                r.setOnClickListener(x -> {
                    checked[i] = !checked[i];
                    refresh();
                });
                return r;
            }
        };
        lv.setAdapter(adapter);
        col.addView(lv, new LinearLayout.LayoutParams(-1, 0, 1));
        refresh();
    }

    private void refresh() {
        int n = 0;
        long bytes = 0;
        for (int i = 0; i < rows.size(); i++) if (checked[i]) { n++; bytes += rows.get(i).size; }
        summary.setText(n == 0 ? rows.size() + " files on phone and Drive"
                : n + " selected  •  frees " + Ui.size(bytes));
        adapter.notifyDataSetChanged();
    }

    private void confirm() {
        int n = 0;
        long bytes = 0;
        for (int i = 0; i < rows.size(); i++) if (checked[i]) { n++; bytes += rows.get(i).size; }
        if (n == 0) { Ui.toast(this, "Select files first."); return; }
        if (SyncEngine.running) { Ui.toast(this, "Please wait until the current sync finishes."); return; }
        new AlertDialog.Builder(this)
                .setTitle("Delete " + n + " files from the phone?")
                .setMessage("They stay on Google Drive. Frees " + Ui.size(bytes) + " on the phone.")
                .setPositiveButton("Delete", (d, w) -> delete())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void delete() {
        cancel = false;
        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Checking and deleting…")
                .setMessage("Starting…")
                .setCancelable(false)
                .setNegativeButton("Stop", (d, w) -> cancel = true)
                .show();
        new Thread(() -> {
            Db db = Db.get(this);
            Drive drive = new Drive(this);
            Uri tree = Uri.parse(p.localUri);
            int ok = 0, kept = 0, done = 0, total = 0;
            long freed = 0;
            String error = null;
            for (boolean c : checked) if (c) total++;
            for (int i = 0; i < rows.size() && !cancel; i++) {
                if (!checked[i]) continue;
                Db.FileRow f = rows.get(i);
                done++;
                final String msg = done + " of " + total + "\n" + f.rel;
                runOnUiThread(() -> progress.setMessage(msg));
                try {
                    if (f.driveId != null && SyncEngine.verifyAndDelete(this, drive, tree, f.docId, f.driveId,
                            () -> cancel)) {
                        db.markDeleted(f.id);
                        ok++;
                        freed += f.size;
                    } else {
                        kept++;
                        db.log(p.name + ": kept " + f.rel + " (Drive copy missing or different)");
                    }
                } catch (Auth.NeedSignIn e) {
                    error = "Please sign in to Google again first.";
                    break;
                } catch (Exception e) {
                    error = e.getMessage();
                    break;
                }
            }
            if (ok > 0) db.log(p.name + ": freed " + Ui.size(freed) + " (" + ok + " files deleted from phone)");
            final String result = ok + " files deleted from the phone (" + Ui.size(freed) + " freed)."
                    + (kept > 0 ? "\n" + kept + " kept because their Drive copy is missing or different — "
                    + "sync again to fix them." : "")
                    + (error != null ? "\n\nStopped: " + error : "");
            runOnUiThread(() -> {
                progress.dismiss();
                new AlertDialog.Builder(this).setTitle("Done").setMessage(result)
                        .setPositiveButton("OK", (d, w) -> recreate()).setCancelable(false).show();
            });
        }).start();
    }
}
