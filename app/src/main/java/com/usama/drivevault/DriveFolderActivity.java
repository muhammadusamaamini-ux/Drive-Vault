package com.usama.drivevault;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;

import java.util.ArrayList;
import java.util.List;

/**
 * Pick the Drive folder: browse My Drive (or "Shared with me"), or search by name. Every folder has
 * its own Select button; tapping its name opens it to see the folders inside.
 */
public class DriveFolderActivity extends Activity {

    private static final int REQ_AUTH = 21;
    private boolean askedPermission;
    private static final String SHARED = "\u0000shared", SEARCH = "\u0000search";

    private final ArrayList<String> ids = new ArrayList<>();
    private final ArrayList<String> names = new ArrayList<>();
    private String searchText = "";
    private LinearLayout list;
    private TextView pathText;
    private Button useHere, create;
    private EditText search;
    private int loadSeq;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ids.add("root");
        names.add("My Drive");
        LinearLayout col = Ui.screen(this, "Choose Drive folder", true);

        // Search
        LinearLayout sc = Ui.card(this);
        LinearLayout sr = new LinearLayout(this);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        search = new EditText(this);
        search.setHint("Search your folders by name");
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });
        Button go = Ui.button(this, "Search", true);
        go.setOnClickListener(v -> doSearch());
        sr.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-2, -2);
        gp.leftMargin = Ui.dp(this, 8);
        sr.addView(go, gp);
        sc.addView(sr);
        String acc = Prefs.account(this);
        if (acc != null) sc.addView(Ui.text(this, "Drive of " + acc, 12, Ui.SUB, false));
        col.addView(sc);

        // Where we are
        LinearLayout top = Ui.card(this);
        pathText = Ui.text(this, "", 15, Ui.TEXT, true);
        top.addView(pathText);
        useHere = Ui.button(this, "Use this folder", false);
        useHere.setOnClickListener(v -> select(current(), TextUtils.join("/", names)));
        create = Ui.button(this, "New folder here", false);
        create.setOnClickListener(v -> newFolder());
        top.addView(Ui.row(this, useHere, create));
        col.addView(top);

        TextView hint = Ui.text(this, "Your Drive folders are below. Tap a folder's name to open it, or Select to use it.",
                12, Ui.SUB, false);
        hint.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 8));
        col.addView(hint);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        load();
    }

    private String current() {
        return ids.get(ids.size() - 1);
    }

    private boolean isVirtual(String id) {
        return SHARED.equals(id) || SEARCH.equals(id);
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

    private void doSearch() {
        String t = search.getText().toString().trim();
        if (t.isEmpty()) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        searchText = t;
        ids.clear();
        names.clear();
        ids.add("root");
        names.add("My Drive");
        ids.add(SEARCH);
        names.add("Search: \"" + t + "\"");
        load();
    }

    private void load() {
        final String folder = current();
        boolean virtual = isVirtual(folder);
        pathText.setText((virtual ? "" : "📂 ") + TextUtils.join(" / ", names));
        useHere.setVisibility(virtual ? View.GONE : View.VISIBLE);
        create.setVisibility(virtual ? View.GONE : View.VISIBLE);
        list.removeAllViews();
        list.addView(Ui.text(this, "Loading…", 14, Ui.SUB, false));
        final int seq = ++loadSeq;
        final String q = searchText;
        new Thread(() -> {
            List<Drive.Item> kids = null;
            String err = null;
            try {
                Drive d = new Drive(this);
                if (SEARCH.equals(folder)) kids = d.searchFolders(q);
                else if (SHARED.equals(folder)) kids = d.sharedFolders();
                else kids = d.children(folder, true);
            } catch (Auth.NeedSignIn e) {
                err = NEED_PERMISSION;
            } catch (Exception e) {
                err = "Couldn't load folders: " + e.getMessage();
            }
            final List<Drive.Item> k = kids;
            final String er = err;
            runOnUiThread(() -> {
                if (seq != loadSeq) return;
                if (NEED_PERMISSION.equals(er) && !askedPermission) {
                    askedPermission = true;
                    askPermission();
                    return;
                }
                show(folder, k, er);
            });
        }).start();
    }

    private static final String NEED_PERMISSION = "DriveVault doesn't have permission to see your Drive yet.";

    /** Shows Google's "Allow DriveVault to see your Drive" screen, then loads the folders. */
    private void askPermission() {
        list.removeAllViews();
        list.addView(Ui.text(this, "Asking Google for permission…", 14, Ui.SUB, false));
        Identity.getAuthorizationClient(this).authorize(Auth.request(this))
                .addOnSuccessListener(r -> {
                    if (r.hasResolution()) {
                        try {
                            startIntentSenderForResult(r.getPendingIntent().getIntentSender(), REQ_AUTH,
                                    null, 0, 0, 0);
                        } catch (IntentSender.SendIntentException e) {
                            permissionFailed(e.getMessage());
                        }
                    } else if (r.getAccessToken() != null) {
                        Auth.remember(r.getAccessToken());
                        load();
                    } else {
                        permissionFailed("Google gave no permission");
                    }
                })
                .addOnFailureListener(e -> permissionFailed(e.getMessage()));
    }

    private void permissionFailed(String why) {
        Db.get(this).log("Drive permission failed: " + why);
        String msg = "Google didn't give DriveVault permission" + (why == null ? "." : ":\n" + why);
        if (why != null && (why.contains("10:") || why.contains("DEVELOPER_ERROR"))) {
            msg += "\n\nThe Google Cloud setup isn't finished: check the Android client uses package "
                    + "com.usama.drivevault and the SHA-1 from the setup guide.";
        } else if (why != null && (why.contains("access_denied") || why.contains("403"))) {
            msg += "\n\nAdd " + Prefs.account(this) + " as a Test user on the Google Cloud consent screen "
                    + "(or tap Publish app there).";
        }
        list.removeAllViews();
        TextView t = Ui.text(this, msg, 14, Ui.RED, false);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), 0, 0);
        list.addView(t);
        Button retry = Ui.button(this, "Try again", true);
        retry.setOnClickListener(v -> askPermission());
        list.addView(Ui.row(this, retry));
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_AUTH) return;
        if (res != RESULT_OK) {
            permissionFailed("You didn't allow access (or Google closed the screen).");
            return;
        }
        try {
            AuthorizationResult r = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            if (r.getAccessToken() == null) {
                permissionFailed("Google gave no permission");
                return;
            }
            Auth.remember(r.getAccessToken());
            load();
        } catch (ApiException e) {
            permissionFailed(e.getStatusCode() + ": " + e.getMessage());
        }
    }

    private void show(String folder, List<Drive.Item> kids, String err) {
        list.removeAllViews();
        if (ids.size() > 1) list.addView(simpleRow("⬆️  Back", this::onBackPressed));
        if (err != null) {
            TextView t = Ui.text(this, err, 14, Ui.RED, false);
            t.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), 0, 0);
            list.addView(t);
            return;
        }
        if (kids.isEmpty()) {
            String msg = SEARCH.equals(folder) ? "No folder with that name."
                    : SHARED.equals(folder) ? "Nothing is shared with this account."
                    : "No folders inside. Select this folder, or make a new one.";
            TextView t = Ui.text(this, msg, 14, Ui.SUB, false);
            t.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), 0, 0);
            list.addView(t);
        }
        for (Drive.Item it : kids) list.addView(folderRow(it));
        if ("root".equals(folder) && ids.size() == 1) {
            list.addView(simpleRow("👥  Shared with me", () -> {
                ids.add(SHARED);
                names.add("Shared with me");
                load();
            }));
        }
    }

    /** "📁 Name ›" (tap to open) with a Select button on the right. */
    private View folderRow(Drive.Item it) {
        LinearLayout r = Ui.card(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        ((LinearLayout.LayoutParams) r.getLayoutParams()).bottomMargin = Ui.dp(this, 6);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, "📁  " + it.name, 15, Ui.TEXT, false));
        texts.addView(Ui.text(this, "Open ›", 12, Ui.SUB, false));
        texts.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        texts.setOnClickListener(v -> {
            ids.add(it.id);
            names.add(it.name);
            load();
        });
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        Button sel = Ui.button(this, "Select", true);
        sel.setOnClickListener(v -> {
            String guess = isVirtual(current()) ? it.name : TextUtils.join("/", names) + "/" + it.name;
            select(it.id, guess);
        });
        r.addView(sel, new LinearLayout.LayoutParams(-2, -2));
        return r;
    }

    private View simpleRow(String text, Runnable onTap) {
        LinearLayout r = Ui.card(this);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        ((LinearLayout.LayoutParams) r.getLayoutParams()).bottomMargin = Ui.dp(this, 6);
        r.addView(Ui.text(this, text, 15, Ui.TEXT, false));
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    /** Looks up the folder's full path on Drive, then returns it to the folder settings. */
    @SuppressWarnings("deprecation")
    private void select(String id, String fallbackPath) {
        if (isVirtual(id)) return;
        ProgressDialog wait = ProgressDialog.show(this, null, "Selecting…", true, false);
        new Thread(() -> {
            String path;
            try {
                path = "root".equals(id) ? "My Drive" : new Drive(this).pathOf(id);
            } catch (Exception e) {
                path = fallbackPath;
            }
            final String p = path;
            runOnUiThread(() -> {
                wait.dismiss();
                setResult(RESULT_OK, new Intent().putExtra("id", id).putExtra("path", p));
                finish();
            });
        }).start();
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
                    final String parent = current();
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
