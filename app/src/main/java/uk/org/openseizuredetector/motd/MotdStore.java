package uk.org.openseizuredetector.motd;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;

import androidx.preference.PreferenceManager;

import java.util.List;

/**
 * Persists the last verified MOTD file and the user's read state, and turns them into a
 * {@link MotdState}.  Uses its own preferences file so nothing leaks into user-visible settings.
 */
public final class MotdStore {
    private static final String FILE = "osd_motd";
    private static final String KEY_JSON = "json";
    private static final String KEY_FETCHED = "fetched_millis";
    private static final String KEY_LAST_READ_INFO = "last_read_info_id";
    private static final String KEY_LAST_DISMISSED_SEC = "last_dismissed_security_id";

    private final Context mAppContext;
    private final SharedPreferences mPrefs;

    public MotdStore(Context context) {
        mAppContext = context.getApplicationContext();
        mPrefs = mAppContext.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean isEnabled() {
        return PreferenceManager.getDefaultSharedPreferences(mAppContext)
                .getBoolean(MotdConfig.PREF_ENABLED, true);
    }

    public void saveVerifiedJson(String json) {
        mPrefs.edit()
                .putString(KEY_JSON, json)
                .putLong(KEY_FETCHED, System.currentTimeMillis())
                .apply();
    }

    public long lastFetchMillis() {
        return mPrefs.getLong(KEY_FETCHED, 0L);
    }

    /** Based on the cache only - deliberately independent of current connectivity. */
    public MotdState computeState() {
        if (!isEnabled()) return MotdState.EMPTY;
        String json = mPrefs.getString(KEY_JSON, null);
        if (json == null) return MotdState.EMPTY;           // never fetched: nothing to show
        try {
            List<MotdMessage> msgs = MotdParser.parse(json);
            return MotdState.compute(msgs,
                    mPrefs.getInt(KEY_LAST_READ_INFO, 0),
                    mPrefs.getInt(KEY_LAST_DISMISSED_SEC, 0),
                    appVersionCode(),
                    System.currentTimeMillis());
        } catch (Exception e) {
            return MotdState.EMPTY;
        }
    }

    public void markInfoRead(int maxId) {
        mPrefs.edit().putInt(KEY_LAST_READ_INFO,
                Math.max(maxId, mPrefs.getInt(KEY_LAST_READ_INFO, 0))).apply();
    }

    public void dismissSecurity(int maxId) {
        mPrefs.edit().putInt(KEY_LAST_DISMISSED_SEC,
                Math.max(maxId, mPrefs.getInt(KEY_LAST_DISMISSED_SEC, 0))).apply();
    }

    public void registerListener(SharedPreferences.OnSharedPreferenceChangeListener l) {
        mPrefs.registerOnSharedPreferenceChangeListener(l);
    }

    public void unregisterListener(SharedPreferences.OnSharedPreferenceChangeListener l) {
        mPrefs.unregisterOnSharedPreferenceChangeListener(l);
    }

    @SuppressWarnings("deprecation")
    private int appVersionCode() {
        try {
            PackageInfo pi = mAppContext.getPackageManager().getPackageInfo(mAppContext.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }
}
