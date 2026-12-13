package org.hms.prototype;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Creates the SOS notification channel and shows SOS notifications with sound.
 *
 * Usage:
 *   SosNotifier.createChannel(context);              // once, e.g. in onCreate()
 *   SosNotifier.showSos(context, "SOS alert", "...") // each time an SOS arrives
 *
 * On Android 13+ the POST_NOTIFICATIONS permission must be granted first
 * (CaregiverActivity asks for it). showSos() returns false if it cannot post.
 */
public final class SosNotifier {
    /**
     * Android freezes a channel's sound/importance after the first creation.
     * If you ever change them, change this id too (v2, v3 ...) or uninstall the app.
     */
    public static final String CHANNEL_ID = "hms_sos_alerts_v1";

    private static final AtomicInteger NEXT_ID = new AtomicInteger(1000);

    private SosNotifier() {}

    /** Safe to call many times. minSdk is 28, so channels always exist. */
    public static void createChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;

        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "SOS alerts", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Alerts sent by the person you care for when they need help");
        channel.setSound(sound, attributes);
        channel.enableVibration(true);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(channel);
    }

    /** True if a notification can be shown right now. */
    public static boolean canPost(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }

    /**
     * Shows one SOS notification (sound + vibration). Tapping it opens CaregiverActivity.
     * Every call makes a new notification, so two SOS alerts do not replace each other.
     *
     * @return false if the notification could not be posted (permission or settings).
     */
    public static boolean showSos(Context context, String title, String text) {
        if (!canPost(context)) return false;
        createChannel(context);

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;

        Intent open = new Intent(context, CaregiverActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap = PendingIntent.getActivity(
                context, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification notification = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(tap)
                .build();

        manager.notify(NEXT_ID.getAndIncrement(), notification);
        android.util.Log.i(SosManager.TAG, "caregiver notification submitted");
        return true;
    }
}
