package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.SharedPreferences;

import java.net.URL;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Receiving (Network Datasource) phone: the secret obtained by scanning the pairing QR code,
 * and the code that signs each request with it.
 *
 * If no pairing has been done, {@link #authorizationHeader} returns null and requests are sent
 * exactly as before, so transmitters that do not require pairing keep working.
 */
public class ClientCredentialStore {
    private static final String TAG = "ClientCredentialStore";
    public static final String PREFS_FILE = "osd_pairing_credential";
    public static final String HEADER_SERVER_TIME = "X-OSD-Time";
    private static final long OFFSET_CHANGE_THRESHOLD_S = 2;

    private static ClientCredentialStore sInstance;

    private final SharedPreferences mPrefs;
    private final SecretCipher mCipher;
    private byte[] mKeyCache = null;
    /** Server clock minus our clock, learned from the server's responses (seconds). */
    private volatile long mClockOffsetSeconds = 0;

    public static synchronized ClientCredentialStore getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new ClientCredentialStore(
                    context.getApplicationContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
                    new KeystoreSecretCipher());
        }
        return sInstance;
    }

    /** For tests: replace the shared instance with one that uses a fake cipher. */
    public static synchronized void setInstanceForTest(ClientCredentialStore store) {
        sInstance = store;
    }

    /** For tests: supply a fake cipher. */
    public ClientCredentialStore(SharedPreferences prefs, SecretCipher cipher) {
        mPrefs = prefs;
        mCipher = cipher;
    }

    public synchronized boolean hasCredential() {
        return mPrefs.contains("id") && mPrefs.contains("k");
    }

    public synchronized String getServerName() {
        return mPrefs.getString("name", "");
    }

    public synchronized void save(PairingPayload payload) {
        saveCredential(payload.host, payload.deviceId, payload.key, payload.serverName);
    }

    /**
     * Store the credential for this host.  Used by both QR-code pairing and PIN pairing, so that
     * the two produce the same stored credential.
     */
    public synchronized void saveCredential(String host, String deviceId, byte[] key, String serverName) {
        try {
            mPrefs.edit()
                    .putString("id", deviceId)
                    .putString("k", RequestSigner.b64(mCipher.encrypt(key)))
                    .putString("name", serverName == null ? "" : serverName)
                    .putString("host", host)
                    .commit();
            mKeyCache = key.clone();
            mClockOffsetSeconds = 0;
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Cannot store pairing secret", e);
        }
    }

    public synchronized void clear() {
        mKeyCache = null;
        mClockOffsetSeconds = 0;
        mPrefs.edit().clear().commit();
    }

    /**
     * @return the value for the Authorization header, or null if this phone is not paired.
     */
    public synchronized String authorizationHeader(String method, URL url) {
        if (!hasCredential()) return null;
        try {
            if (mKeyCache == null) {
                mKeyCache = mCipher.decrypt(RequestSigner.unb64(mPrefs.getString("k", "")));
            }
            long ts = System.currentTimeMillis() / 1000 + mClockOffsetSeconds;
            return "Bearer " + RequestSigner.token(mPrefs.getString("id", ""), mKeyCache, method,
                    url.getPath(), url.getQuery(), ts, RequestSigner.newNonce());
        } catch (Exception e) {
            Log.e(TAG, "authorizationHeader(): cannot use stored pairing secret: " + e);
            return null;
        }
    }

    /**
     * Use the server's clock for signing, so a wrong clock on this phone cannot lock it out.
     * An attacker who forges this header can only make requests fail, not forge them.
     *
     * @param headerValue value of the X-OSD-Time response header (may be null)
     * @return true if the offset changed noticeably, so that a retry is worthwhile
     */
    public boolean noteServerTime(String headerValue) {
        if (headerValue == null) return false;
        try {
            long serverSeconds = Long.parseLong(headerValue.trim());
            long offset = serverSeconds - System.currentTimeMillis() / 1000;
            boolean changed = Math.abs(offset - mClockOffsetSeconds) > OFFSET_CHANGE_THRESHOLD_S;
            mClockOffsetSeconds = offset;
            return changed;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
