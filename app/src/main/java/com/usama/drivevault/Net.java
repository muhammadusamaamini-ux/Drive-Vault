package com.usama.drivevault;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Is there a connection we're allowed to upload on? */
final class Net {
    private Net() {}

    static boolean ok(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities nc = cm.getNetworkCapabilities(n);
        if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
        return !Prefs.wifiOnly(c) || nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    static String waitingText(Context c) {
        return Prefs.wifiOnly(c) ? "Waiting for Wi-Fi" : "Waiting for internet";
    }
}
