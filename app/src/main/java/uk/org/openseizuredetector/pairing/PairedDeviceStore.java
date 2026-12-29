package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Host phone: every paired remote device the web server accepts, in one encrypted store.
 *
 * Each entry is a device with a 256-bit key.  Web browsers and Network Data Sources both pair
 * with a PIN or a QR code and get such an entry, and both sign each request with its key (see
 * doc/NetworkDatasourcePairing.md).  The key is encrypted with a Keystore key.
 *
 * The store lives in its own preferences file, so it is not part of the settings that the
 * web server's /config endpoint can read or change.
 *
 * An entry created by QR code starts out "pending" and becomes active on its first valid
 * request.  A pending entry that is never used expires.
 */
public class PairedDeviceStore implements RequestVerifier.KeyLookup {
    private static final String TAG = "PairedDeviceStore";
    public static final String PREFS_FILE = "osd_paired_devices";
    static final String KEY_DEVICES = "devices";
    public static final long PENDING_LIFETIME_MS = 10 * 60 * 1000L;
    private static final long LAST_SEEN_UPDATE_MS = 60 * 1000L;

    public static final class Device {
        public final String id;
        public final String name;
        public final long createdAt;
        public final long lastSeen;      // 0 = never
        public final long pendingUntil;  // 0 = active, otherwise the time the offer expires

        Device(String id, String name, long createdAt, long lastSeen, long pendingUntil) {
            this.id = id;
            this.name = name;
            this.createdAt = createdAt;
            this.lastSeen = lastSeen;
            this.pendingUntil = pendingUntil;
        }

        public boolean isPending() {
            return pendingUntil != 0;
        }
    }

    /** What the pairing needs: the new device and its secret (only available at creation). */
    public static final class Offer {
        public final Device device;
        public final byte[] key;

        Offer(Device device, byte[] key) {
            this.device = device;
            this.key = key;
        }
    }

    private static PairedDeviceStore sInstance;

    private final SharedPreferences mPrefs;
    private final SecretCipher mCipher;
    private final LongSupplier mClock;
    private final Map<String, byte[]> mKeyCache = new HashMap<>();

    public static synchronized PairedDeviceStore getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new PairedDeviceStore(
                    context.getApplicationContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
                    new KeystoreSecretCipher(), System::currentTimeMillis);
        }
        return sInstance;
    }

    /** For tests: replace the shared instance with one that uses a fake cipher. */
    public static synchronized void setInstanceForTest(PairedDeviceStore store) {
        sInstance = store;
    }

    /** For tests and for the shared instance: supply a cipher and a clock. */
    public PairedDeviceStore(SharedPreferences prefs, SecretCipher cipher, LongSupplier clock) {
        mPrefs = prefs;
        mCipher = cipher;
        mClock = clock;
    }

    // ---- reading ---------------------------------------------------------------------------

    public synchronized List<Device> list() {
        JSONArray arr = load();
        List<Device> result = new ArrayList<>();
        long now = mClock.getAsLong();
        boolean dropped = false;
        JSONArray kept = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long pendingUntil = o.optLong("pending", 0);
            if (pendingUntil != 0 && pendingUntil < now) {
                mKeyCache.remove(o.optString("id"));
                dropped = true;           // expired offer
                continue;
            }
            kept.put(o);
            result.add(toDevice(o));
        }
        if (dropped) save(kept);
        return result;
    }

    public synchronized boolean hasActiveDevices() {
        for (Device d : list()) if (!d.isPending()) return true;
        return false;
    }

    @Override
    public synchronized byte[] getKey(String deviceId) {
        if (deviceId == null) return null;
        long now = mClock.getAsLong();
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !deviceId.equals(o.optString("id"))) continue;
            long pendingUntil = o.optLong("pending", 0);
            if (pendingUntil != 0 && pendingUntil < now) return null;
            byte[] cached = mKeyCache.get(deviceId);
            if (cached != null) return cached;
            try {
                byte[] key = mCipher.decrypt(RequestSigner.unb64(o.optString("k")));
                mKeyCache.put(deviceId, key);
                return key;
            } catch (Exception e) {
                // e.g. the Keystore key is gone after a restore: treat the device as unusable.
                Log.e(TAG, "getKey(): cannot decrypt secret for " + deviceId + ": " + e);
                return null;
            }
        }
        return null;
    }

    // ---- changing --------------------------------------------------------------------------

    /** Create an entry that becomes active on its first valid request (QR code). */
    public synchronized Offer createPending(String name) {
        return createDevice(name, mClock.getAsLong() + PENDING_LIFETIME_MS);
    }

    /** Create an entry that is active at once (PIN, which the user has already confirmed). */
    public synchronized Offer createActive(String name) {
        return createDevice(name, 0);
    }

    private Offer createDevice(String name, long pendingUntil) {
        String cleanName = DeviceNames.clean(name, "Device");

        String id = bytesToHex(RequestSigner.randomBytes(8));
        byte[] key = RequestSigner.randomBytes(PairingPayload.KEY_BYTES);

        long now = mClock.getAsLong();
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", cleanName);
            o.put("created", now);
            o.put("seen", 0);
            o.put("pending", pendingUntil);
            o.put("k", RequestSigner.b64(mCipher.encrypt(key)));
        } catch (JSONException | GeneralSecurityException e) {
            throw new IllegalStateException("Cannot store pairing secret", e);
        }
        JSONArray arr = pruned();
        arr.put(o);
        save(arr);
        mKeyCache.put(id, key);
        return new Offer(toDevice(o), key);
    }

    /**
     * Called after a request from this device was verified.
     *
     * @return the device if this request completed its pairing (a device that was shown a QR code
     *         is "pending" until its first signed request), otherwise null.
     */
    public synchronized Device markUsed(String deviceId) {
        long now = mClock.getAsLong();
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !deviceId.equals(o.optString("id"))) continue;
            boolean changed = false;
            boolean activated = false;
            try {
                if (o.optLong("pending", 0) != 0) {
                    o.put("pending", 0);
                    changed = true;
                    activated = true;
                    Log.i(TAG, "markUsed(): device " + deviceId + " is now paired");
                }
                if (now - o.optLong("seen", 0) > LAST_SEEN_UPDATE_MS) {
                    o.put("seen", now);
                    changed = true;
                }
            } catch (JSONException e) {
                Log.e(TAG, "markUsed(): " + e);
            }
            if (changed) save(arr);
            return activated ? toDevice(o) : null;
        }
        return null;
    }

    public synchronized boolean revoke(String deviceId) {
        JSONArray arr = load();
        JSONArray kept = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && deviceId.equals(o.optString("id"))) {
                removed = true;
            } else if (o != null) {
                kept.put(o);
            }
        }
        mKeyCache.remove(deviceId);
        if (removed) save(kept);
        return removed;
    }

    /** Removes every paired device. */
    public synchronized void revokeAll() {
        mKeyCache.clear();
        mPrefs.edit().remove(KEY_DEVICES).apply();
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** The stored list without expired offers. */
    private JSONArray pruned() {
        JSONArray kept = new JSONArray();
        long now = mClock.getAsLong();
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long pendingUntil = o.optLong("pending", 0);
            if (pendingUntil != 0 && pendingUntil < now) {
                mKeyCache.remove(o.optString("id"));
                continue;
            }
            kept.put(o);
        }
        return kept;
    }

    private JSONArray load() {
        String text = mPrefs.getString(KEY_DEVICES, null);
        if (text == null) return new JSONArray();
        try {
            return new JSONArray(text);
        } catch (JSONException e) {
            Log.e(TAG, "load(): damaged device list, ignoring it: " + e);
            return new JSONArray();
        }
    }

    private void save(JSONArray arr) {
        mPrefs.edit().putString(KEY_DEVICES, arr.toString()).apply();
    }

    private static Device toDevice(JSONObject o) {
        return new Device(o.optString("id"), o.optString("name"),
                o.optLong("created"), o.optLong("seen"), o.optLong("pending", 0));
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
