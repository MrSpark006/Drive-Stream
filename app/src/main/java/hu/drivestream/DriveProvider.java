package hu.drivestream;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.*;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.OsConstants;
import java.io.*;
import java.util.*;

public class DriveProvider extends DocumentsProvider {
    private static final String[] DOC = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_FLAGS};

    static File logFile(Context c) { return new File(c.getFilesDir(), "log.txt"); }

    static synchronized void log(Context c, String m) {
        File f = logFile(c);
        try (FileWriter w = new FileWriter(f, f.length() < 100000)) {
            w.write(System.currentTimeMillis() % 1000000 + " " + m + "\n");
        } catch (IOException ignored) { }
    }

    private static final Map<String, BlockCache> open = new HashMap<>();
    private static final Map<String, Integer> users = new HashMap<>();

    private SharedPreferences prefs() { return getContext().getSharedPreferences("games", Context.MODE_PRIVATE); }

    static File root(Context c) { return new File(c.getCacheDir(), "games"); }

    // induláskor az előző futásból maradt adat törlése
    @Override public boolean onCreate() { BlockCache.wipe(root(getContext()));
        Drive.urls = getContext().getSharedPreferences("urls", Context.MODE_PRIVATE);
        return true;
    }

    /** zipből kicsomagolt játékok (megmaradnak újraindítás után is) */
    static File local(Context c, String id) { return new File(new File(c.getFilesDir(), "zips"), id); }

    private synchronized static BlockCache acquire(File root, String id, long size) {
        users.merge(id, 1, Integer::sum);
        return open.computeIfAbsent(id, k -> new BlockCache(root, id, size));
    }

    private synchronized static void release(String id) {
        if (users.merge(id, -1, Integer::sum) > 0) return;
        users.remove(id);
        BlockCache c = open.remove(id);
        if (c != null) c.delete();
    }

    @Override public Cursor queryRoots(String[] p) {
        MatrixCursor c = new MatrixCursor(p != null ? p : new String[]{Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID,
                Root.COLUMN_TITLE, Root.COLUMN_ICON, Root.COLUMN_FLAGS});
        c.newRow().add(Root.COLUMN_ROOT_ID, "r").add(Root.COLUMN_DOCUMENT_ID, "root")
                .add(Root.COLUMN_TITLE, "DriveStream").add(Root.COLUMN_ICON, android.R.drawable.ic_menu_upload)
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_IS_CHILD);
        return c;
    }

    private void add(MatrixCursor c, String docId) {
        boolean dir = docId.equals("root");
        String v = dir ? "0|DriveStream" : prefs().getString(docId, null);
        if (v == null) return;
        String[] g = v.split("\\|", 2);
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, docId).add(Document.COLUMN_DISPLAY_NAME, g[1])
                .add(Document.COLUMN_MIME_TYPE, dir ? Document.MIME_TYPE_DIR : "application/octet-stream")
                .add(Document.COLUMN_SIZE, Long.parseLong(g[0])).add(Document.COLUMN_FLAGS, 0)
                .add(Document.COLUMN_LAST_MODIFIED, 1000000000000L);
    }

    @Override public Cursor queryDocument(String docId, String[] p) {
        log(getContext(), "doc " + (p == null ? "" : String.join(",", p)));
        MatrixCursor c = new MatrixCursor(p != null ? p : DOC);
        add(c, docId);
        return c;
    }

    @Override public Cursor queryChildDocuments(String parent, String[] p, String sort) {
        log(getContext(), "lista " + parent);
        MatrixCursor c = new MatrixCursor(p != null ? p : DOC);
        for (String id : prefs().getAll().keySet()) add(c, id);
        return c;
    }

    @Override public boolean isChildDocument(String parent, String child) { return parent.equals("root"); }

    @Override public ParcelFileDescriptor openDocument(String docId, String mode, CancellationSignal s)
            throws FileNotFoundException {
        log(getContext(), "megnyitas mod=" + mode);
        String v = prefs().getString(docId, null);
        if (v == null || !mode.equals("r")) throw new FileNotFoundException();
        File unzipped = local(getContext(), docId);
        if (unzipped.exists()) return ParcelFileDescriptor.open(unzipped, ParcelFileDescriptor.MODE_READ_ONLY);
        final long size = Long.parseLong(v.split("\\|", 2)[0]);
        final BlockCache cache = acquire(root(getContext()), docId, size);
        final HandlerThread t = new HandlerThread("drive");
        t.start();
        try {
            return getContext().getSystemService(StorageManager.class).openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
                        int reads;
                        @Override public long onGetSize() { return size; }
                        @Override public int onRead(long off, int len, byte[] data) throws ErrnoException {
                            try {
                                int n = cache.read(off, len, data);
                                if (reads++ < 30) log(getContext(), "olvas " + off + " " + len + " -> " + n);
                                return n;
                            } catch (Exception e) {
                                log(getContext(), "HIBA " + off + " " + e);
                                throw new ErrnoException("read", OsConstants.EIO);
                            }
                        }
                        @Override public void onRelease() { log(getContext(), "bezaras"); release(docId); t.quitSafely(); }
                    }, new Handler(t.getLooper()));
        } catch (IOException e) {
            release(docId);
            t.quitSafely();
            log(getContext(), "HIBA megnyitas " + e);
            throw new FileNotFoundException(e.getMessage());
        }
    }
}
