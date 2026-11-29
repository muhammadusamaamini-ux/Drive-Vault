package com.usama.drivevault;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Browse your Google Drive and pick (or create) the destination folder. */
public class DriveFolderActivity extends Activity {

    private final ArrayList<String> ids = new ArrayList<>();
    private final ArrayList<String> names = new ArrayList<>();
    private LinearLayout col, list;
    private TextView pathText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ids.add("root");
        names.add("My Drive");
        col = Ui.screen(this, "Choose Drive folder", true);

        LinearLayout top = Ui.card(this);
        pathText = Ui.text(this, "", 15, Ui.TEXT, true);
        top.addView(pathText);
        Button choose = Ui.button(this, "Use this folder", true);
        choose.setOnClickListener(v -> {
            setResult(RESULT_OK, new Intent().putExtra("id", ids.get(ids.size() - 1)).putExtra("path", path()));
            finish();
        });
        Button create = Ui.button(this, "New folder here", false);
        create.setOnClickListener(v -> newFolder());
        top.addView(Ui.row(this, choose, create));
        col.addView(top);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        load();
    }

    private String path() {
        return android.text.TextUtils.join("/", names);
    }

    @Override
    public void onBackPressed() {
        if (ids.size() > 1) {
            ids.remove(ids.size() - 1);
            names.remove(names.size() - 1);
            load();
        } else {
            super.onBackPressed();
        }
    }

    private void load() {
        pathText.setText("☁️ " + path());
        list.removeAllViews();
        list.addView(Ui.text(this, "Loading…", 14, Ui.SUB, false));
        final String folder = ids.get(ids.size() - 1);
        new Thread(() -> {
            List<Drive.Item> kids = null;
            String err = null;
            try {
                kids = new Drive(this).children(folder, true);
            } catch (Auth.NeedSignIn e) {
                err = "Please go back and sign in to Google again.";
            } catch (Exception e) {
                err = "Couldn't load folders: " + e.getMessage();
            }
            final List<Drive.Item> k = kids;
            final String er = err;
            runOnUiThread(() -> show(folder, k, er));
        }).start();
    }

    private void show(String folder, List<Drive.Item> kids, String err) {
        if (!folder.equals(ids.get(ids.size() - 1))) return;
        list.removeAllViews();
        if (ids.size() > 1) list.addView(row("⬆️  Up one level", () -> onBackPressed()));
        if (err != null) {
            list.addView(Ui.text(this, err, 14, Ui.RED, false));
            return;
        }
        if (kids.isEmpty()) {
            TextView t = Ui.text(this, "No folders inside. Use this folder, or make a new one.", 14, Ui.SUB, false);
            t.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), 0, 0);
            list.addView(t);
        }
        for (Drive.Item it : kids) {
            list.addView(row("📁  " + it.name, () -> {
                ids.add(it.id);
                names.add(it.name);
                load();
            }));
        }
    }

    private LinearLayout row(String text, Runnable onTap) {
        LinearLayout r = Ui.card(this);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        ((LinearLayout.LayoutParams) r.getLayoutParams()).bottomMargin = Ui.dp(this, 6);
        r.addView(Ui.text(this, text, 15, Ui.TEXT, false));
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    private void newFolder() {
        EditText e = new EditText(this);
        e.setHint("Folder name");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        new AlertDialog.Builder(this)
                .setTitle("New folder in " + names.get(names.size() - 1))
                .setView(e)
                .setPositiveButton("Create", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    final String parent = ids.get(ids.size() - 1);
                    new Thread(() -> {
                        try {
                            String id = new Drive(this).createFolder(n, parent);
                            runOnUiThread(() -> {
                                ids.add(id);
                                names.add(n);
                                load();
                            });
                        } catch (Exception ex) {
                            Ui.toast(this, "Couldn't create folder: " + ex.getMessage());
                        }
                    }).start();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
