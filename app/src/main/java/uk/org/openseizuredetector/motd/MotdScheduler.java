package uk.org.openseizuredetector.motd;

import android.content.Context;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Keeps the MOTD fetch jobs in line with the user's setting.  Safe to call repeatedly
 * (e.g. every time the main display is shown): everything is a "keep existing" unique work item.
 */
public final class MotdScheduler {
    private static final String TAG = "MotdScheduler";
    static final String WORK_PERIODIC = "osd_motd_periodic";
    static final String WORK_ONCE = "osd_motd_once";

    private MotdScheduler() {}

    public static void refresh(Context context) {
        try {
            Context app = context.getApplicationContext();
            WorkManager wm = WorkManager.getInstance(app);
            MotdStore store = new MotdStore(app);

            if (!store.isEnabled()) {
                wm.cancelUniqueWork(WORK_PERIODIC);
                wm.cancelUniqueWork(WORK_ONCE);
                return;
            }

            Constraints online = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();

            wm.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                    new PeriodicWorkRequest.Builder(MotdWorker.class, 24, TimeUnit.HOURS)
                            .setConstraints(online).build());

            // One prompt attempt; WorkManager holds it back until the phone is online.
            if (System.currentTimeMillis() - store.lastFetchMillis() > MotdConfig.MIN_FETCH_INTERVAL_MS) {
                wm.enqueueUniqueWork(WORK_ONCE, ExistingWorkPolicy.KEEP,
                        new OneTimeWorkRequest.Builder(MotdWorker.class)
                                .setConstraints(online).build());
            }
        } catch (Throwable t) {
            Log.w(TAG, "refresh(): could not schedule MOTD fetch: " + t);
        }
    }
}
