package com.usama.drivevault;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Shared look: white cards on a soft grey background, Google-blue accents. */
final class Ui {
    private Ui() {}

    static final int BLUE = 0xFF1A73E8, BG = 0xFFF1F3F6, CARD = 0xFFFFFFFF, TEXT = 0xFF1F1F1F,
            SUB = 0xFF5F6368, LINE = 0xFFDADCE0, RED = 0xFFD93025, GREEN = 0xFF188038, AMBER = 0xFFE37400,
            BLUE_SOFT = 0xFFE8F0FE;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Screen with a blue title bar and a scrolling column; returns the column. */
    static LinearLayout screen(Activity a, String title, boolean back) {
        a.getWindow().setStatusBarColor(BLUE);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout bar = new LinearLayout(a);
        bar.setBackgroundColor(BLUE);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, back ? 4 : 18), dp(a, 14), dp(a, 18), dp(a, 14));
        if (back) {
            TextView b = new TextView(a);
            b.setText("←");
            b.setTextColor(Color.WHITE);
            b.setTextSize(24);
            b.setPadding(dp(a, 12), 0, dp(a, 12), 0);
            b.setOnClickListener(v -> a.finish());
            bar.addView(b);
        }
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(t);
        root.addView(bar);

        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 24));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        a.setContentView(root);
        return col;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(c, 14));
        g.setStroke(1, LINE);
        l.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(c, 10);
        l.setLayoutParams(lp);
        return l;
    }

    static TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, SUB, true);
        t.setPadding(dp(c, 4), dp(c, 12), 0, dp(c, 6));
        return t;
    }

    static Button button(Context c, String s, boolean filled) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(filled ? Color.WHITE : BLUE);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 22));
        g.setColor(filled ? BLUE : Color.WHITE);
        if (!filled) g.setStroke(dp(c, 1), LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), g, null));
        b.setStateListAnimator(null);
        return b;
    }

    static Button danger(Context c, String s) {
        Button b = button(c, s, false);
        b.setTextColor(RED);
        return b;
    }

    /** Buttons side by side, equal width. */
    static LinearLayout row(Context c, View... views) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(c, 8);
            r.addView(views[i], lp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 10);
        r.setLayoutParams(lp);
        return r;
    }

    static View gap(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dp)));
        return v;
    }

    static void margins(View v, int top) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        LinearLayout.LayoutParams lp = p instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) p : new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(v.getContext(), top);
        v.setLayoutParams(lp);
    }

    static String size(long b) {
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        do {
            v /= 1024;
            i++;
        } while (v >= 1024 && i < u.length - 1);
        return String.format(Locale.US, v >= 100 ? "%.0f %s" : "%.1f %s", v, u[i]);
    }

    static String time(int minuteOfDay) {
        int h = minuteOfDay / 60, m = minuteOfDay % 60;
        String ap = h < 12 ? "AM" : "PM";
        int h12 = h % 12 == 0 ? 12 : h % 12;
        return String.format(Locale.US, "%d:%02d %s", h12, m, ap);
    }

    static String when(Context c, long ms) {
        if (ms <= 0) return "never";
        return DateUtils.getRelativeDateTimeString(c, ms, DateUtils.MINUTE_IN_MILLIS,
                DateUtils.WEEK_IN_MILLIS, DateUtils.FORMAT_SHOW_TIME).toString();
    }

    static void toast(Context c, String s) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show());
    }
}
