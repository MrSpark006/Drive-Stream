package hu.drivestream;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

/** Értesítéssel előtérben tartja az appot, hogy játék közben legyen hálózata. */
public class StreamService extends Service {
    @Override public int onStartCommand(Intent i, int flags, int startId) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("s", "Streamelés", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "s")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("DriveStream fut")
                .build());
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
