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
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 48, 48, 48);
        EditText link = new EditText(this);
        link.setHint("Google Drive link (.iso vagy .chd)");
        Button save = new Button(this);
        save.setText("Játék hozzáadása");
        Button clear = new Button(this);
        clear.setText("Kilépés és adatok törlése");
        TextView info = new TextView(this);
        info.setText("A lista elemét hosszan nyomva törölheted.");
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(link); l.addView(save); l.addView(clear); Button copy = new Button(this);
        copy.setText("Napló másolása");
        copy.setOnClickListener(v -> {
            String text;
            try { text = new String(java.nio.file.Files.readAllBytes(DriveProvider.logFile(this).toPath())); }
            catch (java.io.IOException e) { text = "Üres a napló."; }
            getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("log", text));
            info.setText("Napló a vágólapon.");
        });
        l.addView(copy); l.addView(info); l.addView(list);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(l);
        setContentView(scroll);
        refresh(list);

        save.setOnClickListener(v -> {
            String id = Drive.id(link.getText().toString());
            if (id == null) { info.setText("Ez nem Drive fájl link."); return; }
            info.setText("Ellenőrzés...");
            new Thread(() -> {
                String msg;
                try {
                    HttpURLConnection c = Drive.open(id, 0, 0);
                    String range = c.getHeaderField("Content-Range");
                    long size = Long.parseLong(range.substring(range.indexOf('/') + 1));
                    String cd = String.valueOf(c.getHeaderField("Content-Disposition"));
                    String name = cd.contains("filename=\"") ? cd.split("filename=\"")[1].split("\"")[0] : "game.iso";
                    c.disconnect();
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
            finishAndRemoveTask();
        });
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
                changed();
                refresh(list);
                return true;
            });
            list.addView(row);
        }
    }
}
