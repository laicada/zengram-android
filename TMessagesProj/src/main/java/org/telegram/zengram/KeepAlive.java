package org.telegram.zengram;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

/**
 * Zengram has no Firebase project yet, so new messages come through a connection that a foreground
 * service keeps alive. Android demands a notification for such a service: it is silent and collapsed,
 * and a person can hide its channel in the system settings.
 */
public final class KeepAlive {

    /** Set to true together with a google-services.json of our own. */
    public static final boolean HAS_FIREBASE = false;

    private static final String CHANNEL = "zengram_connection";
    private static final int NOTIFICATION_ID = 7710;

    public static volatile boolean running;

    private KeepAlive() {}

    /** The app is on the screen: the best moment to start what could not start in the background. */
    public static void onAppShown() {
        if (!running) {
            ApplicationLoader.startPushService();
        }
    }

    /** What the "Keep-Alive Service" and "Background Connection" switches are before a person touches them. */
    public static boolean enabledByDefault(boolean serverValue) {
        return !HAS_FIREBASE || serverValue;
    }

    public static void start(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void enterForeground(Service service) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        try {
            NotificationManager manager = service.getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL, ZText.get("Background connection", "Фоновое соединение"), NotificationManager.IMPORTANCE_MIN);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
            Intent open = new Intent(service, LaunchActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Notification notification = new NotificationCompat.Builder(service, CHANNEL)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle("Zengram")
                    .setContentText(ZText.get("Connected, waiting for messages", "На связи, жду сообщения"))
                    .setContentIntent(PendingIntent.getActivity(service, 0, open, PendingIntent.FLAG_IMMUTABLE))
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setShowWhen(false)
                    .setOngoing(true)
                    .build();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                service.startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
