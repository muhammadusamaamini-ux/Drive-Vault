package com.usama.drivevault;

import android.content.Context;
import android.content.SharedPreferences;

/** Small settings store. */
final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("drivevault", Context.MODE_PRIVATE);
    }

    static String getString(Context c, String k) { return sp(c).getString(k, null); }
    static void putString(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }
    static long getLong(Context c, String k) { return sp(c).getLong(k, 0); }
    static void putLong(Context c, String k, long v) { sp(c).edit().putLong(k, v).apply(); }
    static boolean getBool(Context c, String k, boolean def) { return sp(c).getBoolean(k, def); }
    static void putBool(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }

    /** Upload only on Wi-Fi (not on mobile data). */
    static boolean wifiOnly(Context c) { return getBool(c, "wifi_only", false); }
    static void setWifiOnly(Context c, boolean v) { putBool(c, "wifi_only", v); }

    /** The Google account chosen for Drive. */
    static String account(Context c) { return getString(c, "account"); }
    static void setAccount(Context c, String a) { putString(c, "account", a); }
}
