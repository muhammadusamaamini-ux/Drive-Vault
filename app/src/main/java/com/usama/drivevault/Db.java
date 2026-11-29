package com.usama.drivevault;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Everything the app must remember across restarts: the folder pairs, every file's upload
 * state (including the half-finished upload's Google session link), Drive folder ids, and a log.
 */
final class Db extends SQLiteOpenHelper {

    static final int PENDING = 0, DONE = 1, FAILED = 2, DELETED = 3;

    private static Db instance;

    static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) {
        super(c, "drivevault.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE pairs(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, local_uri TEXT,"
                + " local_path TEXT, drive_id TEXT, drive_path TEXT, mode INTEGER DEFAULT 0,"
                + " subfolders INTEGER DEFAULT 1, schedule INTEGER DEFAULT -1, enabled INTEGER DEFAULT 1,"
                + " last_sync INTEGER DEFAULT 0, last_result TEXT)");
        db.execSQL("CREATE TABLE files(id INTEGER PRIMARY KEY AUTOINCREMENT, pair_id INTEGER, rel TEXT,"
                + " doc_id TEXT, name TEXT, mime TEXT, size INTEGER, mtime INTEGER, status INTEGER,"
                + " drive_id TEXT, md5 TEXT, session TEXT, session_time INTEGER DEFAULT 0,"
                + " error TEXT, uploaded_at INTEGER DEFAULT 0, UNIQUE(pair_id, rel))");
        db.execSQL("CREATE INDEX files_status ON files(pair_id, status)");
        db.execSQL("CREATE TABLE dirs(pair_id INTEGER, rel TEXT, drive_id TEXT, PRIMARY KEY(pair_id, rel))");
        db.execSQL("CREATE TABLE log(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, msg TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {}

    // ---------------------------------------------------------------- pairs

    List<Pair> pairs() {
        List<Pair> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM pairs ORDER BY id", null)) {
            while (c.moveToNext()) list.add(readPair(c));
        }
        return list;
    }

    Pair pair(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM pairs WHERE id=?",
                new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? readPair(c) : null;
        }
    }

    private static Pair readPair(Cursor c) {
        Pair p = new Pair();
        p.id = c.getLong(c.getColumnIndexOrThrow("id"));
        p.name = str(c, "name");
        p.localUri = str(c, "local_uri");
        p.localPath = str(c, "local_path");
        p.driveId = str(c, "drive_id");
        p.drivePath = str(c, "drive_path");
        p.mode = c.getInt(c.getColumnIndexOrThrow("mode"));
        p.subfolders = c.getInt(c.getColumnIndexOrThrow("subfolders")) != 0;
        p.schedule = c.getInt(c.getColumnIndexOrThrow("schedule"));
        p.enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) != 0;
        p.lastSync = c.getLong(c.getColumnIndexOrThrow("last_sync"));
        p.lastResult = str(c, "last_result");
        return p;
    }

    void savePair(Pair p) {
        ContentValues v = new ContentValues();
        v.put("name", p.name);
        v.put("local_uri", p.localUri);
        v.put("local_path", p.localPath);
        v.put("drive_id", p.driveId);
        v.put("drive_path", p.drivePath);
        v.put("mode", p.mode);
        v.put("subfolders", p.subfolders ? 1 : 0);
        v.put("schedule", p.schedule);
        v.put("enabled", p.enabled ? 1 : 0);
        v.put("last_sync", p.lastSync);
        v.put("last_result", p.lastResult);
        SQLiteDatabase db = getWritableDatabase();
        if (p.id == 0) {
            p.id = db.insert("pairs", null, v);
        } else {
            db.update("pairs", v, "id=?", new String[]{String.valueOf(p.id)});
        }
    }

    void setPairResult(long id, long when, String result) {
        ContentValues v = new ContentValues();
        v.put("last_sync", when);
        v.put("last_result", result);
        getWritableDatabase().update("pairs", v, "id=?", new String[]{String.valueOf(id)});
    }

    /** Forget a pair (never touches the files themselves). */
    void deletePair(long id) {
        SQLiteDatabase db = getWritableDatabase();
        String[] a = {String.valueOf(id)};
        db.delete("pairs", "id=?", a);
        db.delete("files", "pair_id=?", a);
        db.delete("dirs", "pair_id=?", a);
    }

    /** Old upload records and Drive folder ids no longer apply when a pair's folders change. */
    void resetPairFiles(long id) {
        SQLiteDatabase db = getWritableDatabase();
        String[] a = {String.valueOf(id)};
        db.delete("files", "pair_id=?", a);
        db.delete("dirs", "pair_id=?", a);
    }

    // ---------------------------------------------------------------- files

    static final class FileRow {
        long id, pairId, size, mtime, sessionTime, uploadedAt;
        String rel, docId, name, mime, driveId, md5, session, error;
        int status;
    }

    private static FileRow readFile(Cursor c) {
        FileRow f = new FileRow();
        f.id = c.getLong(c.getColumnIndexOrThrow("id"));
        f.pairId = c.getLong(c.getColumnIndexOrThrow("pair_id"));
        f.rel = str(c, "rel");
        f.docId = str(c, "doc_id");
        f.name = str(c, "name");
        f.mime = str(c, "mime");
        f.size = c.getLong(c.getColumnIndexOrThrow("size"));
        f.mtime = c.getLong(c.getColumnIndexOrThrow("mtime"));
        f.status = c.getInt(c.getColumnIndexOrThrow("status"));
        f.driveId = str(c, "drive_id");
        f.md5 = str(c, "md5");
        f.session = str(c, "session");
        f.sessionTime = c.getLong(c.getColumnIndexOrThrow("session_time"));
        f.error = str(c, "error");
        f.uploadedAt = c.getLong(c.getColumnIndexOrThrow("uploaded_at"));
        return f;
    }

    /** All records of a pair, keyed by their relative path. */
    java.util.Map<String, FileRow> filesByRel(long pairId) {
        java.util.HashMap<String, FileRow> m = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM files WHERE pair_id=?",
                new String[]{String.valueOf(pairId)})) {
            while (c.moveToNext()) {
                FileRow f = readFile(c);
                m.put(f.rel, f);
            }
        }
        return m;
    }

    /** Files still to upload (new, changed, half-done or failed last time). */
    List<FileRow> queue(long pairId) {
        return files("SELECT * FROM files WHERE pair_id=? AND status IN (0,2) ORDER BY id", pairId);
    }

    /** Files that are on Drive and still on the phone. */
    List<FileRow> uploadedOnPhone(long pairId) {
        return files("SELECT * FROM files WHERE pair_id=? AND status=1 ORDER BY rel", pairId);
    }

    private List<FileRow> files(String sql, long pairId) {
        List<FileRow> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(pairId)})) {
            while (c.moveToNext()) list.add(readFile(c));
        }
        return list;
    }

    void insertFile(long pairId, LocalTree.Entry e) {
        ContentValues v = fileValues(e);
        v.put("pair_id", pairId);
        v.put("rel", e.rel);
        v.put("status", PENDING);
        getWritableDatabase().insertWithOnConflict("files", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** The phone file changed (or came back): upload it again from the start. */
    void requeueFile(long id, LocalTree.Entry e) {
        ContentValues v = fileValues(e);
        v.put("status", PENDING);
        v.putNull("session");
        v.put("session_time", 0);
        v.putNull("error");
        update(id, v);
    }

    void updateDocId(long id, String docId) {
        ContentValues v = new ContentValues();
        v.put("doc_id", docId);
        update(id, v);
    }

    private static ContentValues fileValues(LocalTree.Entry e) {
        ContentValues v = new ContentValues();
        v.put("doc_id", e.docId);
        v.put("name", e.name);
        v.put("mime", e.mime);
        v.put("size", e.size);
        v.put("mtime", e.mtime);
        return v;
    }

    void setSession(long id, String session, long time) {
        ContentValues v = new ContentValues();
        if (session == null) v.putNull("session"); else v.put("session", session);
        v.put("session_time", time);
        update(id, v);
    }

    void markDone(long id, String driveId, String md5) {
        ContentValues v = new ContentValues();
        v.put("status", DONE);
        v.put("drive_id", driveId);
        v.put("md5", md5);
        v.putNull("session");
        v.put("session_time", 0);
        v.putNull("error");
        v.put("uploaded_at", System.currentTimeMillis());
        update(id, v);
    }

    void markFailed(long id, String error) {
        ContentValues v = new ContentValues();
        v.put("status", FAILED);
        v.put("error", error);
        update(id, v);
    }

    void markDeleted(long id) {
        ContentValues v = new ContentValues();
        v.put("status", DELETED);
        update(id, v);
    }

    void deleteFile(long id) {
        getWritableDatabase().delete("files", "id=?", new String[]{String.valueOf(id)});
    }

    private void update(long id, ContentValues v) {
        getWritableDatabase().update("files", v, "id=?", new String[]{String.valueOf(id)});
    }

    /** {uploaded, waiting, failed, freed-from-phone} counts for a pair. */
    int[] counts(long pairId) {
        int[] r = new int[4];
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT status, COUNT(*) FROM files WHERE pair_id=? GROUP BY status",
                new String[]{String.valueOf(pairId)})) {
            while (c.moveToNext()) {
                int s = c.getInt(0), n = c.getInt(1);
                if (s == DONE) r[0] += n;
                else if (s == PENDING) r[1] += n;
                else if (s == FAILED) r[2] += n;
                else if (s == DELETED) { r[0] += n; r[3] += n; }
            }
        }
        return r;
    }

    /** Pairs that still have files waiting (to resume after a restart). */
    List<Long> pairsWithWork() {
        List<Long> ids = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT DISTINCT pair_id FROM files WHERE status=0", null)) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    // ---------------------------------------------------------------- Drive folder ids

    String dir(long pairId, String rel) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT drive_id FROM dirs WHERE pair_id=? AND rel=?",
                new String[]{String.valueOf(pairId), rel})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    void putDir(long pairId, String rel, String driveId) {
        ContentValues v = new ContentValues();
        v.put("pair_id", pairId);
        v.put("rel", rel);
        v.put("drive_id", driveId);
        getWritableDatabase().insertWithOnConflict("dirs", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void clearDirs(long pairId) {
        getWritableDatabase().delete("dirs", "pair_id=?", new String[]{String.valueOf(pairId)});
    }

    // ---------------------------------------------------------------- log

    void log(String msg) {
        try {
            ContentValues v = new ContentValues();
            v.put("t", System.currentTimeMillis());
            v.put("msg", msg);
            SQLiteDatabase db = getWritableDatabase();
            long id = db.insert("log", null, v);
            if (id % 100 == 0) db.delete("log", "id < ?", new String[]{String.valueOf(id - 1000)});
        } catch (Exception ignored) {
        }
    }

    String logText() {
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("dd MMM HH:mm:ss", Locale.US);
        try (Cursor c = getReadableDatabase().rawQuery("SELECT t, msg FROM log ORDER BY id DESC LIMIT 500", null)) {
            while (c.moveToNext()) {
                sb.append(f.format(new Date(c.getLong(0)))).append("  ").append(c.getString(1)).append("\n\n");
            }
        }
        return sb.length() == 0 ? "Nothing yet." : sb.toString();
    }

    void clearLog() {
        getWritableDatabase().delete("log", null, null);
    }

    private static String str(Cursor c, String col) {
        int i = c.getColumnIndexOrThrow(col);
        return c.isNull(i) ? null : c.getString(i);
    }
}
