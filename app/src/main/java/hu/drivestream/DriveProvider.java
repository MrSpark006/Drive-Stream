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

    private static final Map<String, BlockCache> open = new HashMap<>();
    private static final Map<String, Integer> users = new HashMap<>();

    private SharedPreferences prefs() { return getContext().getSharedPreferences("games", Context.MODE_PRIVATE); }

    static File root(Context c) { return new File(c.getCacheDir(), "games"); }

    // induláskor az előző futásból maradt adat törlése
    @Override public boolean onCreate() { BlockCache.wipe(root(getContext())); return true; }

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
        MatrixCursor c = new MatrixCursor(new String[]{Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID,
                Root.COLUMN_TITLE, Root.COLUMN_ICON, Root.COLUMN_FLAGS});
        c.addRow(new Object[]{"r", "root", "DriveStream", android.R.drawable.ic_menu_upload, Root.FLAG_SUPPORTS_IS_CHILD});
        return c;
    }

    private void add(MatrixCursor c, String docId) {
        if (docId.equals("root")) {
            c.addRow(new Object[]{"root", "DriveStream", Document.MIME_TYPE_DIR, 0, 0});
            return;
        }
        String v = prefs().getString(docId, null);
        if (v == null) return;
        String[] g = v.split("\\|", 2);
        c.addRow(new Object[]{docId, g[1], "application/octet-stream", Long.parseLong(g[0]), 0});
    }

    @Override public Cursor queryDocument(String docId, String[] p) {
        MatrixCursor c = new MatrixCursor(DOC);
        add(c, docId);
        return c;
    }

    @Override public Cursor queryChildDocuments(String parent, String[] p, String sort) {
        MatrixCursor c = new MatrixCursor(DOC);
        for (String id : prefs().getAll().keySet()) add(c, id);
        return c;
    }

    @Override public boolean isChildDocument(String parent, String child) { return parent.equals("root"); }

    @Override public ParcelFileDescriptor openDocument(String docId, String mode, CancellationSignal s)
            throws FileNotFoundException {
        String v = prefs().getString(docId, null);
        if (v == null || !mode.equals("r")) throw new FileNotFoundException();
        final long size = Long.parseLong(v.split("\\|", 2)[0]);
        final BlockCache cache = acquire(root(getContext()), docId, size);
        final HandlerThread t = new HandlerThread("drive");
        t.start();
        try {
            return getContext().getSystemService(StorageManager.class).openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
                        @Override public long onGetSize() { return size; }
                        @Override public int onRead(long off, int len, byte[] data) throws ErrnoException {
                            try { return cache.read(off, len, data); }
                            catch (IOException e) { throw new ErrnoException("read", OsConstants.EIO); }
                        }
                        @Override public void onRelease() { release(docId); t.quitSafely(); }
                    }, new Handler(t.getLooper()));
        } catch (IOException e) {
            release(docId);
            t.quitSafely();
            throw new FileNotFoundException(e.getMessage());
        }
    }
}
