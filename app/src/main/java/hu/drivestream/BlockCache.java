package hu.drivestream;

import java.io.*;
import java.net.HttpURLConnection;
import java.util.*;
import java.util.concurrent.*;

/** 2 MB-os darabok: letöltés igény szerint, lemezre mentve, előreolvasással. */
class BlockCache {
    static final int BLOCK = 2 * 1024 * 1024;
    private final String id;
    private final long size;
    private final File dir;
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();
    private final ExecutorService ahead = Executors.newFixedThreadPool(3);

    static final long LIMIT = 1536L * 1024 * 1024; // összesen max. 1,5 GB

    static synchronized void trim(File root) {
        List<File> all = new ArrayList<>();
        long total = 0;
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        for (File d : dirs) {
            File[] files = d.listFiles();
            if (files != null) for (File f : files) if (!f.getName().endsWith(".tmp")) { all.add(f); total += f.length(); }
        }
        if (total <= LIMIT) return;
        Map<File, Long> time = new HashMap<>();
        for (File f : all) time.put(f, f.lastModified());
        all.sort(Comparator.comparing(time::get));
        for (File f : all) {
            if (total <= LIMIT * 9 / 10) break;
            total -= f.length();
            f.delete();
        }
    }

    static void wipe(File f) {
        File[] files = f.listFiles();
        if (files != null) for (File c : files) wipe(c);
        f.delete();
    }

    void delete() { close(); wipe(dir); }

    BlockCache(File base, String id, long size) {
        this.id = id;
        this.size = size;
        dir = new File(base, id);
        dir.mkdirs();
    }

    private File block(long n) throws IOException {
        File f = new File(dir, String.valueOf(n));
        synchronized (locks.computeIfAbsent(n, k -> new Object())) {
            long start = n * BLOCK, len = Math.min(BLOCK, size - start);
            if (f.length() == len) { f.setLastModified(System.currentTimeMillis()); return f; }
            dir.mkdirs();
            File tmp = new File(dir, n + ".tmp");
            for (int attempt = 1; ; attempt++) {
                try {
                    HttpURLConnection c = Drive.open(id, start, start + len - 1);
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[65536];
                        for (int r; (r = in.read(buf)) > 0; ) out.write(buf, 0, r);
                    }
                    if (tmp.length() != len || !tmp.renameTo(f)) throw new IOException("Hiányos letöltés");
                    if (n % 32 == 0) trim(dir.getParentFile());
                    return f;
                } catch (IOException e) {
                    if (attempt == 8) throw e;
                    try { Thread.sleep(attempt * 1000L); } // rövid netkimaradás átvészelése
                    catch (InterruptedException stop) { throw e; }
                }
            }
        }
    }

    int read(long off, int len, byte[] out) throws IOException {
        len = (int) Math.max(0, Math.min(len, size - off));
        int done = 0;
        while (done < len) {
            long pos = off + done, n = pos / BLOCK;
            int inside = (int) (pos % BLOCK), part = Math.min(len - done, BLOCK - inside);
            try (RandomAccessFile f = new RandomAccessFile(block(n), "r")) {
                f.seek(inside);
                f.readFully(out, done, part);
            }
            done += part;
        }
        long last = (off + Math.max(len - 1, 0)) / BLOCK;
        for (long n = last + 1; n <= last + 3 && n * BLOCK < size; n++) {
            final long next = n;
            if (!new File(dir, String.valueOf(next)).exists())
                ahead.execute(() -> { try { block(next); } catch (IOException ignored) { } });
        }
        return done;
    }

    void close() { ahead.shutdownNow(); }
}
