package hu.drivestream;

import java.io.*;
import java.net.*;
import java.util.regex.*;

class Drive {
    /** közvetlen linkek: kulcs -> URL (a DriveProvider állítja be induláskor) */
    static android.content.SharedPreferences urls;

    /** Drive linkből a fájlazonosító, közvetlen https linkből egy képzett kulcs; különben null. */
    static String key(String link) {
        String l = link.trim();
        try {
            URL u = new URL(l);
            if (!u.getProtocol().equals("https")) return null;
            if (u.getHost().endsWith(".google.com")) return id(l);
            // a lejárat/aláírás (e, s) nem számít: az új link ugyanazt a bejegyzést frissíti
            String stable = l.replaceAll("(?<=[?&])(e|s)=[^&]*&?", "");
            String key = "u" + java.util.UUID.nameUUIDFromBytes(stable.getBytes("UTF-8"));
            urls.edit().putString(key, l).commit();
            return key;
        } catch (IOException e) {
            return null;
        }
    }

    static URL url(String id) throws IOException {
        String direct = urls.getString(id, null);
        return new URL(direct != null ? direct
                : "https://drive.usercontent.google.com/download?id=" + id + "&export=download&confirm=t");
    }

    static String name(HttpURLConnection c, String id) throws IOException {
        String cd = String.valueOf(c.getHeaderField("Content-Disposition"));
        if (cd.contains("filename=\"")) return cd.split("filename=\"")[1].split("\"")[0];
        if (urls.getString(id, null) == null) return "game.iso";
        String path = url(id).getPath();
        String last = path.substring(path.lastIndexOf('/') + 1).replace("+", "%2B");
        return last.isEmpty() ? "game.iso" : URLDecoder.decode(last, "UTF-8").replace('|', '_');
    }

    static String id(String link) {
        Matcher m = Pattern.compile("(?:/d/|[?&]id=)([\\w-]{20,})").matcher(link);
        return m.find() ? m.group(1) : null;
    }

    static HttpURLConnection open(String id, long from, long to) throws IOException {
        HttpURLConnection c = (HttpURLConnection) url(id).openConnection();
        c.setRequestProperty("Range", "bytes=" + from + "-" + to);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() != 206 || String.valueOf(c.getContentType()).startsWith("text/html")) {
            int code = c.getResponseCode();
            c.disconnect();
            throw new IOException("Letöltési hiba " + code + " (lejárt vagy nem nyilvános link? kvóta? nincs részletöltés?)");
        }
        return c;
    }
}
