package com.usama.drivevault;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** What DriveVault did, newest first. */
public class LogActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
    }

    private void build() {
        LinearLayout col = Ui.screen(this, "Activity log", true);
        Button clear = Ui.button(this, "Clear log", false);
        clear.setOnClickListener(v -> {
            Db.get(this).clearLog();
            build();
        });
        col.addView(Ui.row(this, clear));
        LinearLayout card = Ui.card(this);
        Ui.margins(card, 10);
        TextView t = Ui.text(this, Db.get(this).logText(), 12, Ui.TEXT, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        card.addView(t);
        col.addView(card);
    }
}
