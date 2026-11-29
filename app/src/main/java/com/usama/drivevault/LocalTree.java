package com.usama.drivevault;

import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import java.io.Closeable;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Reads the phone folder the person picked (Android's folder permission system). */
final class LocalTree {
    private LocalTree() {}

    static final class Entry {
        String docId, rel, name, mime;
        long size, mtime;
    }

    static final class Stopped extends IOException {
        Stopped() { super("Stopped"); }
    }

    private static final String[] COLS = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    };

    /** Lists every file (and, if wanted, the files in sub-folders). Hidden ".files" are skipped. */
    static List<Entry> scan(Context c, Uri tree, boolean subfolders, SyncEngine.Cancel cancel) throws IOException {
        ContentResolver cr = c.getContentResolver();
        List<Entry> out = new ArrayList<>();
        ArrayDeque<String[]> todo = new ArrayDeque<>();   // {docId, relative prefix}
        todo.add(new String[]{DocumentsContract.getTreeDocumentId(tree), ""});
        boolean first = true;
        while (!todo.isEmpty()) {
            if (cancel != null && cancel.cancelled()) throw new Stopped();
            String[] dir = todo.poll();
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir[0]);
            Cursor cur;
            try {
                cur = cr.query(kids, COLS, null, null, null);
            } catch (SecurityException e) {
                throw new IOException("DriveVault lost permission to this phone folder. Edit the pair and choose the folder again.");
            }
            if (cur == null) {
                if (first) throw new IOException("Couldn't open the phone folder.");
                continue;
            }
            first = false;
            try {
                while (cur.moveToNext()) {
                    String id = cur.getString(0);
                    String name = cur.getString(1);
                    String mime = cur.getString(2);
                    if (name == null || name.startsWith(".")) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (subfolders) todo.add(new String[]{id, dir[1] + name + "/"});
                        continue;
                    }
                    Entry e = new Entry();
                    e.docId = id;
                    e.name = name;
                    e.rel = dir[1] + name;
                    e.mime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
                    e.size = cur.isNull(3) ? 0 : cur.getLong(3);
                    e.mtime = cur.isNull(4) ? 0 : cur.getLong(4);
                    out.add(e);
                }
            } finally {
                cur.close();
            }
        }
        return out;
    }

    static Uri docUri(Uri tree, String docId) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, docId);
    }

    static boolean hasPermission(Context c, Uri tree) {
        for (UriPermission p : c.getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(tree) && p.isReadPermission()) return true;
        }
        return false;
    }

    /** Size of the phone file now, or -1 if it's gone. */
    static long currentSize(Context c, Uri tree, String docId) {
        try (Cursor cur = c.getContentResolver().query(docUri(tree, docId),
                new String[]{DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (cur == null || !cur.moveToFirst()) return -1;
            return cur.isNull(0) ? 0 : cur.getLong(0);
        } catch (Exception e) {
            return -1;
        }
    }

    static boolean delete(Context c, Uri tree, String docId) {
        try {
            return DocumentsContract.deleteDocument(c.getContentResolver(), docUri(tree, docId));
        } catch (Exception e) {
            return false;
        }
    }

    /** Fingerprint of the whole file, compared with Google's before anything is deleted. */
    static String md5(Context c, Uri doc, SyncEngine.Cancel cancel) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(doc)) {
            if (in == null) throw new IOException("Can't read file");
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancel != null && cancel.cancelled()) throw new Stopped();
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** "primary:DCIM/Camera" → "Phone/DCIM/Camera". */
    static String prettyPath(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            String vol = colon < 0 ? id : id.substring(0, colon);
            String path = colon < 0 ? "" : id.substring(colon + 1);
            String root = "primary".equalsIgnoreCase(vol) ? "Phone" : (vol.startsWith("raw") ? "Downloads" : "SD card");
            return path.isEmpty() ? root : root + "/" + path;
        } catch (Exception e) {
            return tree.getLastPathSegment();
        }
    }

    /** Reads a file from any position (so an upload can continue in the middle). */
    static final class Reader implements Closeable {
        private final Context c;
        private final Uri doc;
        private ParcelFileDescriptor pfd;
        private FileChannel ch;
        private InputStream stream;
        private long pos;

        Reader(Context c, Uri doc) throws IOException {
            this.c = c;
            this.doc = doc;
            try {
                pfd = c.getContentResolver().openFileDescriptor(doc, "r");
                if (pfd != null) ch = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            } catch (Exception e) {
                ch = null;
            }
            if (ch == null) reopenStream();
        }

        private void reopenStream() throws IOException {
            if (stream != null) stream.close();
            stream = c.getContentResolver().openInputStream(doc);
            if (stream == null) throw new IOException("Can't read file");
            pos = 0;
        }

        void seek(long offset) throws IOException {
            if (ch != null) {
                ch.position(offset);
                pos = offset;
                return;
            }
            if (offset < pos) reopenStream();
            while (pos < offset) {
                long s = stream.skip(offset - pos);
                if (s <= 0) {
                    if (stream.read() < 0) throw new IOException("File is shorter than expected");
                    s = 1;
                }
                pos += s;
            }
        }

        /** Fills exactly len bytes. */
        void readFully(byte[] buf, int len) throws IOException {
            int got = 0;
            while (got < len) {
                int n;
                if (ch != null) n = ch.read(ByteBuffer.wrap(buf, got, len - got));
                else n = stream.read(buf, got, len - got);
                if (n < 0) throw new IOException("The file changed while uploading");
                got += n;
            }
            pos += len;
        }

        @Override
        public void close() {
            try { if (ch != null) ch.close(); } catch (Exception ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            try { if (stream != null) stream.close(); } catch (Exception ignored) {}
        }
    }
}
