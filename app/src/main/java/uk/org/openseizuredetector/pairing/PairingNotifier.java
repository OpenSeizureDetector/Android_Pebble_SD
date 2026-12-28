package uk.org.openseizuredetector.pairing;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import java.util.concurrent.atomic.AtomicInteger;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;

/**
 * Tells the person using this phone that another device has just been paired, so that a pairing
 * they did not make themselves does not go unnoticed.  Each notification stays until it is
 * dismissed, so that several pairings in a row are all visible.
 *
 * If the notification permission has not been granted, Android drops the notification; nothing
 * else depends on it.
 */
public final class PairingNotifier {
    private static final String TAG = "PairingNotifier";
    static final String CHANNEL_ID = "osd_device_paired";
    private static final int FIRST_NOTIFICATION_ID = 7300;
    private static final AtomicInteger sNextId = new AtomicInteger(FIRST_NOTIFICATION_ID);

    private PairingNotifier() {
    }

    public static void notifyDevicePaired(Context context, String deviceName) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    context.getString(R.string.pair_notification_channel),
                    NotificationManager.IMPORTANCE_DEFAULT));

            String text = context.getString(R.string.pair_notification_text, deviceName);
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.logo_new_simplified_48x48)
                    .setContentTitle(context.getString(R.string.pair_notification_title))
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setAutoCancel(true);

            Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (launch != null) {
                builder.setContentIntent(PendingIntent.getActivity(context, 0, launch,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
            Notification notification = builder.build();
            nm.notify(sNextId.getAndIncrement(), notification);
        } catch (RuntimeException e) {
            Log.w(TAG, "notifyDevicePaired(): " + e);
        }
    }
}
