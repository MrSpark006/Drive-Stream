package hu.drivestream;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.widget.*;
import java.io.File;
import java.net.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        startForegroundService(new android.content.Intent(this, StreamService.class));
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 48, 48, 48);
        EditText link = new EditText(this);
        link.setHint("Drive vagy közvetlen https link (.iso, .chd, .zip, .7z)");
        Button save = new Button(this);
        save.setText("Játék hozzáadása");
        Button clear = new Button(this);
        clear.setText("Kilépés és adatok törlése");
        TextView info = new TextView(this);
        info.setText("A lista elemét hosszan nyomva törölheted.");
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(link); l.addView(save); l.addView(clear); Button copy = new Button(this);
        copy.setText("Napló mentése");
        copy.setOnClickListener(v -> startActivityForResult(
                new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TITLE, "drivestream-naplo.txt"), 1));
        l.addView(copy); l.addView(info); l.addView(list);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(l);
        setContentView(scroll);
        refresh(list);

        save.setOnClickListener(v -> {
            String id = Drive.key(link.getText().toString());
            if (id == null) { info.setText("Ez nem Drive fájl link és nem https link."); return; }
            info.setText("Ellenőrzés...");
            new Thread(() -> {
                String msg;
                try {
                    HttpURLConnection c = (HttpURLConnection) Drive.url(id).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("Range", "bytes=0-0");
                    int code = c.getResponseCode();
                    if (code >= 400 || String.valueOf(c.getContentType()).startsWith("text/html"))
                        throw new java.io.IOException("Nem letölthető fájl (" + code + "), lejárt a link?");
                    String name = Drive.name(c, id);
                    c.disconnect();
                    long size;
                    if (name.toLowerCase().endsWith(".zip")) {
                        File out = DriveProvider.local(this, id);
                        name = unzip(id, out, info);
                        size = out.length();
                    } else if (name.toLowerCase().endsWith(".7z")) {
                        File out = DriveProvider.local(this, id);
                        name = un7z(id, out, info);
                        size = out.length();
                    } else {
                        c = Drive.open(id, 0, 0);
                        String range = c.getHeaderField("Content-Range");
                        size = Long.parseLong(range.substring(range.indexOf('/') + 1));
                        c.disconnect();
                    }
                    getSharedPreferences("games", MODE_PRIVATE).edit()
                            .putString(id, size + "|" + name).commit();
                    changed();
                    msg = "Kész: " + name + " (" + size / 1048576 + " MB)\nAz emulátorban a fájlválasztóban válaszd a DriveStream mappát.";
                } catch (Exception e) {
                    msg = "Hiba: " + e.getMessage();
                }
                final String m = msg;
                runOnUiThread(() -> { info.setText(m); link.setText(""); refresh(list); });
            }).start();
        });

        clear.setOnClickListener(v -> {
            BlockCache.wipe(DriveProvider.root(this));
            startService(new android.content.Intent(this, StreamService.class).setAction("STOP"));
        });
    }

    @Override protected void onActivityResult(int req, int result, android.content.Intent data) {
        if (req != 1 || result != RESULT_OK || data == null) return;
        String msg = "Napló elmentve.";
        try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
            File log = DriveProvider.logFile(this);
            if (log.exists()) java.nio.file.Files.copy(log.toPath(), out);
            else out.write("Ures a naplo.".getBytes());
        } catch (java.io.IOException e) {
            msg = "Mentési hiba: " + e.getMessage();
        }
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    /** A 7z nem olvasható folyamként: előbb letölti az egészet, kicsomagol, majd törli az archívumot. */
    private String un7z(String id, File out, TextView info) throws java.io.IOException {
        out.getParentFile().mkdirs();
        File archive = new File(out.getPath() + ".7z.tmp");
        File tmp = new File(out.getPath() + ".tmp");
        try {
            HttpURLConnection c = (HttpURLConnection) Drive.url(id).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            try (java.io.InputStream in = c.getInputStream();
                 java.io.OutputStream o = new java.io.FileOutputStream(archive)) {
                byte[] buf = new byte[65536];
                long done = 0, shown = 0;
                for (int r; (r = in.read(buf)) > 0; ) {
                    o.write(buf, 0, r);
                    done += r;
                    if (done - shown >= 10 * 1048576) { shown = done; progress(info, "Letöltés", done); }
                }
            } finally {
                c.disconnect();
            }
            try (org.apache.commons.compress.archivers.sevenz.SevenZFile z =
                         new org.apache.commons.compress.archivers.sevenz.SevenZFile(archive)) {
                for (org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry e; (e = z.getNextEntry()) != null; ) {
                    String n = e.getName().substring(e.getName().lastIndexOf('/') + 1);
                    if (e.isDirectory() || !n.toLowerCase().matches(".*\\.(iso|chd|cso|bin)")) continue;
                    try (java.io.OutputStream o = new java.io.FileOutputStream(tmp)) {
                        byte[] buf = new byte[65536];
                        long done = 0, shown = 0;
                        for (int r; (r = z.read(buf)) > 0; ) {
                            o.write(buf, 0, r);
                            done += r;
                            if (done - shown >= 10 * 1048576) { shown = done; progress(info, "Kicsomagolás", done); }
                        }
                    }
                    if (!tmp.renameTo(out)) throw new java.io.IOException("Nem sikerült menteni");
                    return n.replace('|', '_');
                }
                throw new java.io.IOException("A 7z-ben nincs .iso, .chd, .cso vagy .bin fájl");
            } catch (OutOfMemoryError e) {
                throw new java.io.IOException("Kevés a memória ehhez a 7z fájlhoz");
            }
        } finally {
            archive.delete();
            tmp.delete();
        }
    }

    private void progress(TextView info, String what, long bytes) {
        runOnUiThread(() -> info.setText(what + ": " + bytes / 1048576 + " MB (ne zárd be az appot)"));
    }

    /** Letöltés közben csomagolja ki az első játékfájlt; a zipet magát nem menti el. */
    private String unzip(String id, File out, TextView info) throws java.io.IOException {
        out.getParentFile().mkdirs();
        File tmp = new File(out.getPath() + ".tmp");
        HttpURLConnection c = (HttpURLConnection) Drive.url(id).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(c.getInputStream())) {
            for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String n = e.getName().substring(e.getName().lastIndexOf('/') + 1);
                if (e.isDirectory() || !n.toLowerCase().matches(".*\\.(iso|chd|cso|bin)")) continue;
                try (java.io.OutputStream o = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    long done = 0, shown = 0;
                    for (int r; (r = zip.read(buf)) > 0; ) {
                        o.write(buf, 0, r);
                        done += r;
                        if (done - shown >= 10 * 1048576) {
                            shown = done;
                            final long mb = done / 1048576;
                            runOnUiThread(() -> info.setText("Letöltés és kicsomagolás: " + mb + " MB (ne zárd be az appot)"));
                        }
                    }
                }
                if (!tmp.renameTo(out)) throw new java.io.IOException("Nem sikerült menteni");
                return n.replace('|', '_');
            }
            throw new java.io.IOException("A zipben nincs .iso, .chd, .cso vagy .bin fájl");
        } finally {
            tmp.delete();
            c.disconnect();
        }
    }

    private void changed() {
        getContentResolver().notifyChange(Uri.parse(
                "content://hu.drivestream.docs/document/root/children"), null);
    }

    private void refresh(LinearLayout list) {
        list.removeAllViews();
        for (java.util.Map.Entry<String, ?> g : getSharedPreferences("games", MODE_PRIVATE).getAll().entrySet()) {
            String[] v = String.valueOf(g.getValue()).split("\\|", 2);
            TextView row = new TextView(this);
            row.setText(v[1] + " (" + Long.parseLong(v[0]) / 1048576 + " MB)");
            row.setTextSize(18);
            row.setPadding(0, 24, 0, 24);
            row.setOnLongClickListener(x -> {
                getSharedPreferences("games", MODE_PRIVATE).edit().remove(g.getKey()).commit();
                BlockCache.wipe(new File(DriveProvider.root(this), g.getKey()));
                DriveProvider.local(this, g.getKey()).delete();
                getSharedPreferences("urls", MODE_PRIVATE).edit().remove(g.getKey()).commit();
                changed();
                refresh(list);
                return true;
            });
            list.addView(row);
        }
    }
}
