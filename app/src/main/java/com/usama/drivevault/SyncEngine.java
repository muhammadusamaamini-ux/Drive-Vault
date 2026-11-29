package com.usama.drivevault;

import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The actual syncing. Every step is written to the database first, so if the phone switches off,
 * restarts or loses internet, the next run continues where this one stopped — even in the middle
 * of a big file (Google keeps the half-finished upload for about a week).
 */
final class SyncEngine {
    private SyncEngine() {}

    interface Cancel { boolean cancelled(); }

    interface Listener { void onProgress(); }

    static final long ALL = -1;
    private static final long SESSION_MAX_AGE = 6L * 24 * 3600_000L;

    // ------------------------------------------------------------ live status (read by the screen)
    static volatile boolean running;
    static volatile String phase = "";
    static volatile String pairName = "";
    static volatile String fileName = "";
    static volatile long fileSent, fileSize;
    static volatile int index, count;
    static volatile long doneBytes, totalBytes;
    static volatile double speed;          // bytes per second
    private static long speedT0, speedB0;

    // ------------------------------------------------------------ requests (saved, survive restarts)
    private static final Object REQ = new Object();

    static void request(Context c, long pairId) {
        synchronized (REQ) {
            Set<Long> s = loadRequests(c);
            if (pairId == ALL) {
                s.clear();
                s.add(ALL);
            } else if (!s.contains(ALL)) {
                s.add(pairId);
            }
            saveRequests(c, s);
        }
    }

    static boolean hasRequests(Context c) {
        synchronized (REQ) {
            return !loadRequests(c).isEmpty();
        }
    }

    private static long peek(Context c) {
        synchronized (REQ) {
            Set<Long> s = loadRequests(c);
            return s.isEmpty() ? Long.MIN_VALUE : s.iterator().next();
        }
    }

    private static void finished(Context c, long id) {
        synchronized (REQ) {
            Set<Long> s = loadRequests(c);
            s.remove(id);
            saveRequests(c, s);
        }
    }

    static void clearRequests(Context c) {
        synchronized (REQ) {
            saveRequests(c, new LinkedHashSet<>());
        }
    }

    private static Set<Long> loadRequests(Context c) {
        Set<Long> s = new LinkedHashSet<>();
        String v = Prefs.getString(c, "requests");
        if (v != null) {
            for (String p : v.split(",")) {
                try {
                    if (!p.isEmpty()) s.add(Long.parseLong(p));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return s;
    }

    private static void saveRequests(Context c, Set<Long> s) {
        StringBuilder sb = new StringBuilder();
        for (Long l : s) {
            if (sb.length() > 0) sb.append(',');
            sb.append(l);
        }
        Prefs.putString(c, "requests", sb.toString());
    }

    // ------------------------------------------------------------ result of a run

    static final class Outcome {
        int uploaded, alreadyThere, failed, deleted;
        long bytes, freed;
        boolean waitingNetwork, needSignIn, driveFull, stopped;
        final List<String> problems = new ArrayList<>();

        String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append(uploaded).append(" uploaded");
            if (bytes > 0) sb.append(" (").append(Ui.size(bytes)).append(")");
            if (alreadyThere > 0) sb.append(", ").append(alreadyThere).append(" already on Drive");
            if (deleted > 0) sb.append(", ").append(deleted).append(" removed from phone (")
                    .append(Ui.size(freed)).append(" freed)");
            if (failed > 0) sb.append(", ").append(failed).append(" failed");
            return sb.toString();
        }
    }

    // ------------------------------------------------------------ main loop

    private static final Object RUN = new Object();

    /** Works through all requested pairs. Only one run at a time. */
    static Outcome run(Context c, Cancel cancel, Listener l) {
        Outcome o = new Outcome();
        synchronized (RUN) {
            running = true;
            Db db = Db.get(c);
            Set<Long> doneThisRun = new HashSet<>();
            try {
                while (true) {
                    if (cancel.cancelled()) { o.stopped = true; break; }
                    long req = peek(c);
                    if (req == Long.MIN_VALUE) break;
                    List<Pair> pairs = new ArrayList<>();
                    if (req == ALL) {
                        for (Pair p : db.pairs()) if (p.enabled) pairs.add(p);
                    } else {
                        Pair p = db.pair(req);
                        if (p != null) pairs.add(p);
                    }
                    boolean interrupted = false;
                    for (Pair p : pairs) {
                        if (req == ALL && doneThisRun.contains(p.id)) continue;
                        boolean complete = syncPair(c, p, o, cancel, l);
                        if (!complete) { interrupted = true; break; }
                        doneThisRun.add(p.id);
                    }
                    if (interrupted) break;   // keep the request so it continues later
                    finished(c, req);
                }
            } finally {
                running = false;
                phase = "";
                if (l != null) l.onProgress();
            }
        }
        if (o.stopped) clearRequests(c);
        return o;
    }

    /** Returns false if the run had to stop part-way (no internet, sign-in, stop button…). */
    private static boolean syncPair(Context c, Pair p, Outcome total, Cancel cancel, Listener l) {
        Db db = Db.get(c);
        Outcome o = new Outcome();
        pairName = p.name;
        fileName = "";
        fileSent = fileSize = 0;
        index = count = 0;
        doneBytes = totalBytes = 0;
        speed = 0;
        speedT0 = 0;
        phase = "Checking phone folder…";
        if (l != null) l.onProgress();

        Uri tree = Uri.parse(p.localUri);
        if (p.driveId == null || !LocalTree.hasPermission(c, tree)) {
            String msg = p.driveId == null ? "No Drive folder chosen"
                    : "Lost permission to the phone folder — edit this pair and choose the folder again";
            db.setPairResult(p.id, System.currentTimeMillis(), msg);
            db.log(p.name + ": " + msg);
            total.problems.add(p.name + ": " + msg);
            total.failed++;
            return true;
        }

        // 1. Find new and changed files.
        List<LocalTree.Entry> local;
        try {
            local = LocalTree.scan(c, tree, p.subfolders, cancel);
        } catch (LocalTree.Stopped s) {
            total.stopped = true;
            return false;
        } catch (IOException e) {
            db.setPairResult(p.id, System.currentTimeMillis(), e.getMessage());
            db.log(p.name + ": " + e.getMessage());
            total.problems.add(p.name + ": " + e.getMessage());
            total.failed++;
            return true;
        }
        Map<String, Db.FileRow> known = db.filesByRel(p.id);
        Set<String> present = new HashSet<>();
        android.database.sqlite.SQLiteDatabase w = db.getWritableDatabase();
        w.beginTransaction();
        try {
            for (LocalTree.Entry e : local) {
                present.add(e.rel);
                Db.FileRow r = known.get(e.rel);
                if (r == null) {
                    db.insertFile(p.id, e);
                } else if (r.size != e.size || r.mtime != e.mtime || r.status == Db.DELETED) {
                    db.requeueFile(r.id, e);
                } else if (r.docId == null || !r.docId.equals(e.docId)) {
                    db.updateDocId(r.id, e.docId);
                }
            }
            // Files that disappeared from the phone before they were uploaded.
            for (Db.FileRow r : known.values()) {
                if ((r.status == Db.PENDING || r.status == Db.FAILED) && !present.contains(r.rel)) {
                    db.deleteFile(r.id);
                }
            }
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }

        // 2. Upload what's waiting.
        List<Db.FileRow> queue = db.queue(p.id);
        count = queue.size();
        long sum = 0;
        for (Db.FileRow r : queue) sum += r.size;
        totalBytes = sum;
        Drive drive = new Drive(c);
        Map<String, Map<String, Drive.Item>> listings = new HashMap<>();
        boolean complete = true;

        for (int i = 0; i < queue.size(); i++) {
            Db.FileRow r = queue.get(i);
            if (cancel.cancelled()) { total.stopped = true; complete = false; break; }
            if (!Net.ok(c)) { total.waitingNetwork = true; complete = false; break; }
            index = i + 1;
            fileName = r.rel;
            fileSize = r.size;
            fileSent = 0;
            phase = "Uploading";
            if (l != null) l.onProgress();

            int tries = 0;
            while (true) {
                try {
                    uploadOne(c, drive, db, p, tree, r, listings, o, cancel, l);
                    break;
                } catch (Auth.NeedSignIn e) {
                    total.needSignIn = true;
                    complete = false;
                    break;
                } catch (Drive.QuotaFull e) {
                    db.markFailed(r.id, "Google Drive is full");
                    total.driveFull = true;
                    complete = false;
                    break;
                } catch (LocalTree.Stopped e) {
                    total.stopped = true;
                    complete = false;
                    break;
                } catch (IOException e) {
                    if (!Net.ok(c)) {
                        total.waitingNetwork = true;
                        complete = false;
                        break;
                    }
                    boolean retryable = !(e instanceof Drive.HttpError)
                            || ((Drive.HttpError) e).code >= 500 || ((Drive.HttpError) e).code == 429;
                    if (e instanceof Drive.HttpError && ((Drive.HttpError) e).code == 404) {
                        // A Drive folder was deleted: forget saved folder ids and try once more.
                        db.clearDirs(p.id);
                        listings.clear();
                        retryable = tries == 0;
                    }
                    if (retryable && ++tries <= 3) {
                        sleep(tries * 5000L, cancel);
                        continue;
                    }
                    String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    db.markFailed(r.id, msg);
                    db.log(p.name + ": failed " + r.rel + " — " + msg);
                    o.failed++;
                    break;
                }
            }
            if (!complete) break;
            doneBytes += r.size;
        }

        total.uploaded += o.uploaded;
        total.alreadyThere += o.alreadyThere;
        total.failed += o.failed;
        total.deleted += o.deleted;
        total.bytes += o.bytes;
        total.freed += o.freed;

        String result;
        if (complete) {
            result = queue.isEmpty() ? "Everything is already on Drive" : o.summary();
        } else if (total.waitingNetwork) {
            result = Net.waitingText(c) + " — will continue (" + o.summary() + " so far)";
        } else if (total.needSignIn) {
            result = "Sign-in needed — open DriveVault";
        } else if (total.driveFull) {
            result = "Stopped: Google Drive is full";
        } else {
            result = "Stopped (" + o.summary() + " so far)";
        }
        db.setPairResult(p.id, System.currentTimeMillis(), result);
        db.log(p.name + ": " + result);
        return complete;
    }

    private static void uploadOne(Context c, Drive drive, Db db, Pair p, Uri tree, Db.FileRow r,
                                  Map<String, Map<String, Drive.Item>> listings, Outcome o,
                                  Cancel cancel, Listener l) throws IOException, Auth.NeedSignIn {
        // The phone file may have changed or vanished since the scan.
        long now = LocalTree.currentSize(c, tree, r.docId);
        if (now < 0) {
            db.deleteFile(r.id);
            return;
        }

        String dirRel = r.rel.contains("/") ? r.rel.substring(0, r.rel.lastIndexOf('/')) : "";
        Drive.Item result = null;
        boolean wasThere = false;
        Drive.Progress progress = sent -> {
            fileSent = sent;
            updateSpeed(doneBytes + sent);
            if (l != null) l.onProgress();
        };

        // a) Continue a half-finished upload.
        if (r.session != null && System.currentTimeMillis() - r.sessionTime < SESSION_MAX_AGE && r.size > 0) {
            try {
                Drive.Item[] done = new Drive.Item[1];
                long offset = drive.resumeOffset(r.session, r.size, done);
                if (offset < 0) {
                    result = done[0];
                } else {
                    if (offset > 0) db.log(p.name + ": continuing " + r.rel + " from " + Ui.size(offset));
                    try (LocalTree.Reader src = new LocalTree.Reader(c, LocalTree.docUri(tree, r.docId))) {
                        result = drive.upload(r.session, r.size, offset, src, progress, cancel);
                    }
                }
            } catch (Drive.SessionGone g) {
                db.setSession(r.id, null, 0);
            }
        }

        // b) Start fresh.
        if (result == null) {
            String parent = ensureDir(drive, db, p, dirRel, listings);
            Map<String, Drive.Item> kids = listing(drive, parent, listings);
            Drive.Item same = kids.get("f:" + r.name);
            String replaceId = null;
            if (same != null) {
                if (same.size == r.size) {
                    result = same;
                    wasThere = true;
                } else {
                    replaceId = same.id;   // changed on the phone: replace Drive's copy with the new version
                }
            }
            if (result == null) {
                if (r.size == 0) {
                    result = drive.createEmpty(r.name, parent, r.mime, r.mtime);
                } else {
                    String session = drive.startUpload(replaceId, r.name, parent, r.mime, r.size, r.mtime);
                    db.setSession(r.id, session, System.currentTimeMillis());
                    try (LocalTree.Reader src = new LocalTree.Reader(c, LocalTree.docUri(tree, r.docId))) {
                        result = drive.upload(session, r.size, 0, src, progress, cancel);
                    }
                }
            }
            if (result != null && result.id != null) kids.put("f:" + r.name, result);
        }

        if (result == null || result.id == null) throw new IOException("Google didn't confirm the upload");
        db.markDone(r.id, result.id, result.md5);
        if (wasThere) {
            o.alreadyThere++;
        } else {
            o.uploaded++;
            o.bytes += r.size;
            db.log(p.name + ": uploaded " + r.rel + " (" + Ui.size(r.size) + ")");
        }

        if (p.mode == Pair.DELETE_AFTER) {
            phase = "Checking before removing from phone";
            if (l != null) l.onProgress();
            if (verifyAndDelete(c, drive, tree, r.docId, result.id, cancel)) {
                db.markDeleted(r.id);
                o.deleted++;
                o.freed += r.size;
            } else {
                db.log(p.name + ": kept " + r.rel + " on the phone (Drive copy couldn't be confirmed)");
            }
            phase = "Uploading";
        }
    }

    /**
     * Deletes the phone copy only if Drive has a file with exactly the same size and fingerprint.
     */
    static boolean verifyAndDelete(Context c, Drive drive, Uri tree, String docId, String driveId, Cancel cancel)
            throws IOException, Auth.NeedSignIn {
        Drive.Item onDrive = drive.get(driveId);
        if (onDrive == null) return false;
        long localSize = LocalTree.currentSize(c, tree, docId);
        if (localSize < 0) return true;   // already gone from the phone
        if (onDrive.size != localSize) return false;
        if (localSize > 0) {
            if (onDrive.md5 == null) return false;
            String localMd5 = LocalTree.md5(c, LocalTree.docUri(tree, docId), cancel);
            if (!localMd5.equalsIgnoreCase(onDrive.md5)) return false;
        }
        return LocalTree.delete(c, tree, docId);
    }

    /** Finds or creates the Drive folder matching a phone sub-folder. */
    private static String ensureDir(Drive drive, Db db, Pair p, String rel,
                                    Map<String, Map<String, Drive.Item>> listings)
            throws IOException, Auth.NeedSignIn {
        if (rel.isEmpty()) return p.driveId;
        String saved = db.dir(p.id, rel);
        if (saved != null) return saved;
        int slash = rel.lastIndexOf('/');
        String parentRel = slash < 0 ? "" : rel.substring(0, slash);
        String name = slash < 0 ? rel : rel.substring(slash + 1);
        String parent = ensureDir(drive, db, p, parentRel, listings);
        Map<String, Drive.Item> kids = listing(drive, parent, listings);
        Drive.Item existing = kids.get("d:" + name);
        String id;
        if (existing != null) {
            id = existing.id;
        } else {
            id = drive.createFolder(name, parent);
            Drive.Item it = new Drive.Item();
            it.id = id;
            it.name = name;
            it.mime = Drive.FOLDER;
            kids.put("d:" + name, it);
        }
        db.putDir(p.id, rel, id);
        return id;
    }

    private static Map<String, Drive.Item> listing(Drive drive, String folderId,
                                                   Map<String, Map<String, Drive.Item>> listings)
            throws IOException, Auth.NeedSignIn {
        Map<String, Drive.Item> m = listings.get(folderId);
        if (m != null) return m;
        m = new HashMap<>();
        for (Drive.Item it : drive.children(folderId, false)) {
            String key = (it.isFolder() ? "d:" : "f:") + it.name;
            if (!m.containsKey(key)) m.put(key, it);
        }
        listings.put(folderId, m);
        return m;
    }

    private static void updateSpeed(long bytesNow) {
        long t = System.currentTimeMillis();
        if (speedT0 == 0) {
            speedT0 = t;
            speedB0 = bytesNow;
            speed = 0;
            return;
        }
        long dt = t - speedT0;
        if (dt >= 2000) {
            double s = (bytesNow - speedB0) * 1000.0 / dt;
            speed = speed == 0 ? s : speed * 0.6 + s * 0.4;
            speedT0 = t;
            speedB0 = bytesNow;
        }
    }

    private static void sleep(long ms, Cancel cancel) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !cancel.cancelled()) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
