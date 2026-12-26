package hu.drivestream;

import java.io.*;
import java.net.*;
import java.util.regex.*;

class Drive {
    static String id(String link) {
        Matcher m = Pattern.compile("(?:/d/|[?&]id=)([\\w-]{20,})").matcher(link);
        return m.find() ? m.group(1) : null;
    }

    static HttpURLConnection open(String id, long from, long to) throws IOException {
        URL u = new URL("https://drive.usercontent.google.com/download?id=" + id + "&export=download&confirm=t");
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setRequestProperty("Range", "bytes=" + from + "-" + to);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() != 206 || String.valueOf(c.getContentType()).startsWith("text/html")) {
            int code = c.getResponseCode();
            c.disconnect();
            throw new IOException("Drive hiba " + code + " (nyilvános a link? kvóta?)");
        }
        return c;
    }
}
