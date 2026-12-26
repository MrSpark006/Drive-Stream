package hu.drivestream;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

/** Értesítéssel előtérben tartja az appot, hogy játék közben legyen hálózata. */
public class StreamService extends Service {
    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && "STOP".equals(i.getAction())) {
            for (ActivityManager.AppTask t : getSystemService(ActivityManager.class).getAppTasks())
                t.finishAndRemoveTask();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            // kis késleltetés, hogy a rendszer feldolgozza a bezárást, utána a folyamat kilövése
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
            return START_NOT_STICKY;
        }
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, StreamService.class).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("s", "Streamelés", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "s")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("DriveStream fut")
                .addAction(new Notification.Action.Builder(null, "Teljes leállítás", stop).build())
                .build());
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
