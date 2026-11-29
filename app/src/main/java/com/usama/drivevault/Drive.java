package com.usama.drivevault;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Talks to the Google Drive API directly (no size limit: large files go up in resumable chunks). */
final class Drive {

    static final String API = "https://www.googleapis.com/drive/v3/files";
    static final String UPLOAD = "https://www.googleapis.com/upload/drive/v3/files";
    static final String FOLDER = "application/vnd.google-apps.folder";
    static final String FIELDS = "id,name,size,md5Checksum,mimeType,trashed";

    /** 8 MB per piece (Google needs multiples of 256 KB). */
    static final int CHUNK = 32 * 256 * 1024;

    static final class Item {
        String id, name, mime, md5;
        long size;
        boolean trashed;

        boolean isFolder() { return FOLDER.equals(mime); }
    }

    static class HttpError extends IOException {
        final int code;
        final String body;

        HttpError(int code, String body) {
            super(describe(code, body));
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }

    /** Drive is full. */
    static final class QuotaFull extends HttpError {
        QuotaFull(int code, String body) { super(code, body); }
    }

    /** The half-finished upload expired on Google's side; start that file again. */
    static final class SessionGone extends IOException {
        SessionGone() { super("Upload session expired"); }
    }

    interface Progress { void onBytes(long sentSoFar); }

    private final Context c;

    Drive(Context c) {
        this.c = c.getApplicationContext();
    }

    // ------------------------------------------------------------------ basic calls

    private HttpURLConnection open(String method, String url, boolean auth) throws IOException, Auth.NeedSignIn {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setRequestMethod(method);
        con.setConnectTimeout(30_000);
        con.setReadTimeout(90_000);
        con.setInstanceFollowRedirects(false);
        con.setUseCaches(false);
        if (auth) con.setRequestProperty("Authorization", "Bearer " + Auth.token(c));
        return con;
    }

    /** A JSON request; if the token expired it is refreshed once and the call repeated. */
    private JSONObject json(String method, String url, JSONObject body) throws IOException, Auth.NeedSignIn {
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection con = open(method, url, true);
            try {
                if (body != null) {
                    byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
                    con.setDoOutput(true);
                    con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    con.setFixedLengthStreamingMode(b.length);
                    try (OutputStream out = con.getOutputStream()) {
                        out.write(b);
                    }
                }
                int code = con.getResponseCode();
                if (code == 401 && attempt == 0) {
                    Auth.invalidate(c);
                    continue;
                }
                if (code >= 200 && code < 300) return parse(read(con.getInputStream()));
                throw error(con, code);
            } finally {
                con.disconnect();
            }
        }
    }

    static JSONObject parse(String s) throws IOException {
        try {
            return s == null || s.trim().isEmpty() ? new JSONObject() : new JSONObject(s);
        } catch (JSONException e) {
            throw new IOException("Unexpected answer from Google Drive", e);
        }
    }

    private static Item item(JSONObject j) {
        Item it = new Item();
        it.id = j.optString("id", null);
        it.name = j.optString("name", "");
        it.mime = j.optString("mimeType", "");
        it.md5 = j.optString("md5Checksum", null);
        it.size = j.has("size") ? j.optLong("size", -1) : -1;
        it.trashed = j.optBoolean("trashed", false);
        return it;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String quote(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    // ------------------------------------------------------------------ folders

    /** Everything directly inside a Drive folder (or just the sub-folders). */
    List<Item> children(String folderId, boolean foldersOnly) throws IOException, Auth.NeedSignIn {
        String q = quote(folderId) + " in parents and trashed = false";
        if (foldersOnly) q += " and mimeType = '" + FOLDER + "'";
        return query(q, "folder,name_natural");
    }

    /** Folders anywhere in Drive whose name contains the text. */
    List<Item> searchFolders(String text) throws IOException, Auth.NeedSignIn {
        return query("name contains " + quote(text) + " and mimeType = '" + FOLDER + "' and trashed = false",
                "name_natural");
    }

    /** Folders other people shared with this account. */
    List<Item> sharedFolders() throws IOException, Auth.NeedSignIn {
        return query("sharedWithMe and mimeType = '" + FOLDER + "' and trashed = false", "name_natural");
    }

    private List<Item> query(String q, String orderBy) throws IOException, Auth.NeedSignIn {
        List<Item> out = new ArrayList<>();
        String page = null;
        do {
            String url = API + "?q=" + enc(q) + "&pageSize=1000&orderBy=" + enc(orderBy)
                    + "&fields=" + enc("nextPageToken,files(" + FIELDS + ")")
                    + (page == null ? "" : "&pageToken=" + enc(page));
            JSONObject j = json("GET", url, null);
            JSONArray files = j.optJSONArray("files");
            if (files != null) {
                for (int i = 0; i < files.length(); i++) {
                    JSONObject f = files.optJSONObject(i);
                    if (f != null) out.add(item(f));
                }
            }
            page = j.optString("nextPageToken", null);
            if (page != null && page.isEmpty()) page = null;
        } while (page != null);
        return out;
    }

    /** Full path of a folder, e.g. "My Drive/Backups/Photos". */
    String pathOf(String id) throws IOException, Auth.NeedSignIn {
        String rootId = json("GET", API + "/root?fields=id", null).optString("id", "");
        java.util.LinkedList<String> parts = new java.util.LinkedList<>();
        String cur = id;
        for (int depth = 0; depth < 30 && cur != null; depth++) {
            if (cur.equals(rootId)) {
                parts.addFirst("My Drive");
                return android.text.TextUtils.join("/", parts);
            }
            JSONObject j = json("GET", API + "/" + enc(cur) + "?fields=" + enc("name,parents"), null);
            parts.addFirst(j.optString("name", "?"));
            JSONArray parents = j.optJSONArray("parents");
            cur = parents == null || parents.length() == 0 ? null : parents.optString(0, null);
        }
        parts.addFirst("Shared with me");   // its top folder belongs to someone else
        return android.text.TextUtils.join("/", parts);
    }

    String createFolder(String name, String parentId) throws IOException, Auth.NeedSignIn {
        try {
            JSONObject meta = new JSONObject();
            meta.put("name", name);
            meta.put("mimeType", FOLDER);
            meta.put("parents", new JSONArray().put(parentId));
            return json("POST", API + "?fields=id", meta).getString("id");
        } catch (JSONException e) {
            throw new IOException("Couldn't create the Drive folder", e);
        }
    }

    /** File details, or null if it's gone / in the bin. */
    Item get(String id) throws IOException, Auth.NeedSignIn {
        try {
            Item it = item(json("GET", API + "/" + enc(id) + "?fields=" + enc(FIELDS), null));
            return it.trashed ? null : it;
        } catch (HttpError e) {
            if (e.code == 404) return null;
            throw e;
        }
    }

    /** {email, used bytes, limit bytes (-1 = unlimited)}. */
    String[] about() throws IOException, Auth.NeedSignIn {
        JSONObject j = json("GET", "https://www.googleapis.com/drive/v3/about?fields="
                + enc("user(emailAddress),storageQuota(limit,usage)"), null);
        JSONObject u = j.optJSONObject("user");
        JSONObject q = j.optJSONObject("storageQuota");
        return new String[]{
                u == null ? "" : u.optString("emailAddress", ""),
                q == null ? "0" : q.optString("usage", "0"),
                q == null || !q.has("limit") ? "-1" : q.optString("limit", "-1"),
        };
    }

    // ------------------------------------------------------------------ uploads

    private static String rfc3339(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static JSONObject meta(String name, String parentId, long mtime, boolean withParent) throws IOException {
        try {
            JSONObject m = new JSONObject();
            m.put("name", name);
            if (withParent) m.put("parents", new JSONArray().put(parentId));
            if (mtime > 0) m.put("modifiedTime", rfc3339(mtime));
            return m;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Empty (0-byte) files need no upload session. */
    Item createEmpty(String name, String parentId, String mime, long mtime) throws IOException, Auth.NeedSignIn {
        try {
            JSONObject m = meta(name, parentId, mtime, true);
            m.put("mimeType", mime);
            return item(json("POST", API + "?fields=" + enc(FIELDS), m));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * Opens a resumable upload and returns its session link. With existingId the file on Drive is
     * replaced by the new version (same file, new content); otherwise a new file is made.
     */
    String startUpload(String existingId, String name, String parentId, String mime, long size, long mtime)
            throws IOException, Auth.NeedSignIn {
        String url = (existingId == null ? UPLOAD : UPLOAD + "/" + enc(existingId))
                + "?uploadType=resumable&fields=" + enc(FIELDS);
        byte[] b = meta(name, parentId, mtime, existingId == null).toString().getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection con = open(existingId == null ? "POST" : "PATCH", url, true);
            try {
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                con.setRequestProperty("X-Upload-Content-Type", mime);
                con.setRequestProperty("X-Upload-Content-Length", String.valueOf(size));
                con.setFixedLengthStreamingMode(b.length);
                try (OutputStream out = con.getOutputStream()) {
                    out.write(b);
                }
                int code = con.getResponseCode();
                if (code == 401 && attempt == 0) {
                    Auth.invalidate(c);
                    continue;
                }
                if (code == 200 || code == 201) {
                    String loc = con.getHeaderField("Location");
                    if (loc == null) throw new IOException("Google didn't open an upload session");
                    return loc;
                }
                throw error(con, code);
            } finally {
                con.disconnect();
            }
        }
    }

    /**
     * Asks Google how much of a half-finished upload it already has.
     * Returns the next byte to send, or -1 if the upload is already complete (result in done[0]).
     */
    long resumeOffset(String session, long size, Item[] done) throws IOException, Auth.NeedSignIn {
        HttpURLConnection con = open("PUT", session, false);
        try {
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(0);
            con.setRequestProperty("Content-Range", "bytes */" + size);
            con.getOutputStream().close();
            int code = con.getResponseCode();
            if (code == 200 || code == 201) {
                done[0] = item(parse(read(con.getInputStream())));
                return -1;
            }
            if (code == 308) return nextOffset(con.getHeaderField("Range"));
            if (code == 404 || code == 410) throw new SessionGone();
            throw error(con, code);
        } finally {
            con.disconnect();
        }
    }

    /** "bytes=0-12345" → 12346 */
    private static long nextOffset(String range) {
        if (range == null) return 0;
        int dash = range.lastIndexOf('-');
        try {
            return Long.parseLong(range.substring(dash + 1).trim()) + 1;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Sends the file from offset to the end, piece by piece. Returns the finished Drive file. */
    Item upload(String session, long size, long offset, LocalTree.Reader src, Progress progress,
                SyncEngine.Cancel cancel) throws IOException, Auth.NeedSignIn {
        byte[] buf = new byte[CHUNK];
        int sameOffsetTries = 0;
        while (true) {
            if (cancel != null && cancel.cancelled()) throw new LocalTree.Stopped();
            int len = (int) Math.min(CHUNK, size - offset);
            if (len <= 0) {
                // Google has everything; ask it for the finished file.
                Item[] done = new Item[1];
                long next = resumeOffset(session, size, done);
                if (next < 0) return done[0];
                if (next >= size) throw new IOException("Upload couldn't be completed");
                offset = next;
                continue;
            }
            src.seek(offset);
            src.readFully(buf, len);

            HttpURLConnection con = open("PUT", session, false);
            try {
                con.setDoOutput(true);
                con.setFixedLengthStreamingMode(len);
                con.setRequestProperty("Content-Range", "bytes " + offset + "-" + (offset + len - 1) + "/" + size);
                try (OutputStream out = con.getOutputStream()) {
                    int sent = 0;
                    while (sent < len) {
                        if (cancel != null && cancel.cancelled()) throw new LocalTree.Stopped();
                        int n = Math.min(64 * 1024, len - sent);
                        out.write(buf, sent, n);
                        sent += n;
                        if (progress != null) progress.onBytes(offset + sent);
                    }
                }
                int code = con.getResponseCode();
                if (code == 200 || code == 201) {
                    if (progress != null) progress.onBytes(size);
                    return item(parse(read(con.getInputStream())));
                }
                if (code == 308) {
                    long next = nextOffset(con.getHeaderField("Range"));
                    if (next <= offset) {
                        if (++sameOffsetTries > 3) throw new IOException("Google keeps refusing this piece");
                    } else {
                        sameOffsetTries = 0;
                    }
                    offset = next;
                    if (progress != null) progress.onBytes(offset);
                    continue;
                }
                if (code == 404 || code == 410) throw new SessionGone();
                throw error(con, code);
            } finally {
                con.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ errors

    private static HttpError error(HttpURLConnection con, int code) {
        String body = "";
        try {
            InputStream es = con.getErrorStream();
            if (es != null) body = read(es);
        } catch (Exception ignored) {
        }
        if (code == 403 && (body.contains("storageQuotaExceeded") || body.contains("quotaExceeded"))) {
            return new QuotaFull(code, body);
        }
        return new HttpError(code, body);
    }

    private static String describe(int code, String body) {
        String msg = null;
        try {
            JSONObject e = new JSONObject(body).optJSONObject("error");
            if (e != null) msg = e.optString("message", null);
        } catch (Exception ignored) {
        }
        if (body != null && body.contains("storageQuotaExceeded")) return "Your Google Drive is full";
        if (code == 404) return "Drive folder or file not found (was it deleted?)";
        if (code == 403 && body != null && body.contains("accessNotConfigured")) {
            return "Google Drive API is not turned on in your Google Cloud project";
        }
        return "Drive error " + code + (msg == null ? "" : ": " + msg);
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
        }
        return out.toString("UTF-8");
    }
}
