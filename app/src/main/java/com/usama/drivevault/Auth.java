package com.usama.drivevault;

import android.accounts.Account;
import android.content.Context;

import com.google.android.gms.auth.GoogleAuthUtil;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;

import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Gets Google's permission ("access token") to use the chosen account's Drive. */
final class Auth {
    private Auth() {}

    static final String SCOPE = "https://www.googleapis.com/auth/drive";

    /** Thrown when the person must open the app and sign in (again). */
    static final class NeedSignIn extends Exception {
        NeedSignIn() { super("Please open DriveVault and sign in to Google again."); }
    }

    private static String cached;
    private static long cachedAt;

    static AuthorizationRequest request(Context c) {
        AuthorizationRequest.Builder b = AuthorizationRequest.builder()
                .setRequestedScopes(Collections.singletonList(new Scope(SCOPE)));
        String acc = Prefs.account(c);
        if (acc != null) b.setAccount(new Account(acc, "com.google"));
        return b.build();
    }

    static synchronized void remember(String token) {
        cached = token;
        cachedAt = System.currentTimeMillis();
    }

    /** Blocking; for background work. Google refreshes the token by itself while consent stands. */
    static synchronized String token(Context c) throws IOException, NeedSignIn {
        if (Prefs.account(c) == null) throw new NeedSignIn();
        if (cached != null && System.currentTimeMillis() - cachedAt < 40L * 60_000L) return cached;
        try {
            AuthorizationResult r = Tasks.await(
                    Identity.getAuthorizationClient(c.getApplicationContext()).authorize(request(c)),
                    60, TimeUnit.SECONDS);
            if (r.hasResolution() || r.getAccessToken() == null) throw new NeedSignIn();
            remember(r.getAccessToken());
            return cached;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IOException("Google sign-in didn't answer: " + cause.getMessage(), cause);
        } catch (TimeoutException e) {
            throw new IOException("Google sign-in timed out", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    /** The token was refused (expired): drop it so the next call gets a fresh one. */
    static synchronized void invalidate(Context c) {
        String t = cached;
        cached = null;
        if (t == null) return;
        try {
            GoogleAuthUtil.clearToken(c.getApplicationContext(), t);
        } catch (Exception ignored) {
        }
    }

    /** Google's own reason when its permission screen closes without a yes. */
    static String cancelReason(Context c, android.content.Intent data) {
        String why = "Google closed the permission screen without asking (no reason given).";
        if (data != null) {
            try {
                Identity.getAuthorizationClient(c).getAuthorizationResultFromIntent(data);
            } catch (com.google.android.gms.common.api.ApiException e) {
                why = "Google error " + e.getStatusCode() + ": " + e.getMessage();
            } catch (Exception e) {
                why = e.toString();
            }
            android.os.Bundle ex = data.getExtras();
            if (ex != null) {
                StringBuilder sb = new StringBuilder();
                for (String k : ex.keySet()) {
                    Object v = ex.get(k);
                    if (v instanceof String || v instanceof Number) sb.append("\n").append(k).append("=").append(v);
                }
                if (sb.length() > 0) why += sb;
            }
        }
        Db.get(c).log("Permission screen closed: " + why);
        return why;
    }

    static synchronized void signOut(Context c) {
        invalidate(c);
        Prefs.setAccount(c, null);
    }
}
