package uk.org.openseizuredetector.motd;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.Locale;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Background refresh of the MOTD cache.  Runs only while the phone has a network connection
 * (constraint set in {@link MotdScheduler}), on a WorkManager thread - never on the UI thread
 * and never anywhere near the alarm path.  Any failure leaves the previous cache untouched.
 */
public class MotdWorker extends Worker {
    private static final String TAG = "MotdWorker";
    private static final int MAX_ATTEMPTS = 3;

    public MotdWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        try {
            MotdStore store = new MotdStore(getApplicationContext());
            if (!store.isEnabled()) return Result.success();

            MotdUpdater updater = new MotdUpdater(new MotdFetcher(),
                    MotdConfig.BASE_URL, MotdConfig.PUBLIC_KEY_B64);
            String json = updater.fetchVerified(Locale.getDefault().getLanguage());
            if (json == null) {
                Log.d(TAG, "doWork(): no usable MOTD file (attempt " + getRunAttemptCount() + ")");
                // Typically a captive portal or flaky link: try again shortly, then wait for the daily job.
                return getRunAttemptCount() + 1 < MAX_ATTEMPTS ? Result.retry() : Result.success();
            }
            store.saveVerifiedJson(json);
            return Result.success();
        } catch (Throwable t) {
            Log.w(TAG, "doWork(): ignoring unexpected error: " + t);
            return Result.success();
        }
    }
}
