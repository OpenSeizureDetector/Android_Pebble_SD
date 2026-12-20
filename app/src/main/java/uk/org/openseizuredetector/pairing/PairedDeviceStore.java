package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Host phone: every remote credential the web server accepts, in one encrypted store.
 *
 * There are two kinds of entry:
 * <ul>
 * <li>{@link #KIND_DEVICE}: a Network Data Source, paired by QR code or by PIN.  It has a
 *     256-bit key that signs each request, and the key is encrypted with a Keystore key.</li>
 * <li>{@link #KIND_BROWSER}: a web browser that entered the PIN.  It holds a random bearer
 *     token.  Only the SHA-256 hash of the token is stored, so the token itself is never kept.</li>
 * </ul>
 *
 * The store lives in its own preferences file, so it is not part of the settings that the
 * web server's /config endpoint can read or change.
 *
 * A device created by QR code starts out "pending" and becomes active on its first valid
 * request.  A pending device that is never used expires.
 */
public class PairedDeviceStore implements RequestVerifier.KeyLookup {
    private static final String TAG = "PairedDeviceStore";
    public static final String PREFS_FILE = "osd_paired_devices";
    public static final String KIND_DEVICE = "device";
    public static final String KIND_BROWSER = "browser";
    /** Preference (in the normal settings) that held browser tokens before this store existed. */
    static final String LEGACY_PREF_KEY = "webRemoteClients";
    static final String KEY_DEVICES = "devices";
    public static final long PENDING_LIFETIME_MS = 10 * 60 * 1000L;
    private static final long LAST_SEEN_UPDATE_MS = 60 * 1000L;

    public static final class Device {
        public final String id;
        public final String kind;
        public final String name;
        public final long createdAt;
        public final long lastSeen;      // 0 = never
        public final long pendingUntil;  // 0 = active, otherwise the time the offer expires

        Device(String id, String kind, String name, long createdAt, long lastSeen, long pendingUntil) {
            this.id = id;
            this.kind = kind;
            this.name = name;
            this.createdAt = createdAt;
            this.lastSeen = lastSeen;
            this.pendingUntil = pendingUntil;
        }

        public boolean isPending() {
            return pendingUntil != 0;
        }

        public boolean isBrowser() {
            return KIND_BROWSER.equals(kind);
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
            PairedDeviceStore store = new PairedDeviceStore(
                    context.getApplicationContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
                    new KeystoreSecretCipher(), System::currentTimeMillis);
            store.migrateLegacyBrowserTokens(context);
            sInstance = store;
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

    /**
     * Key for signing requests from a Network Data Source.  Browser entries have no key and
     * are never returned here.
     */
    @Override
    public synchronized byte[] getKey(String deviceId) {
        if (deviceId == null) return null;
        long now = mClock.getAsLong();
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !deviceId.equals(o.optString("id"))) continue;
            if (!KIND_DEVICE.equals(o.optString("kind"))) return null;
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

    /**
     * @return the browser entry whose token matches, or null.  Does not mark it as used.
     */
    public synchronized Device findBrowser(String token) {
        if (token == null || token.isEmpty()) return null;
        byte[] wanted = sha256(token);
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !KIND_BROWSER.equals(o.optString("kind"))) continue;
            byte[] stored = hexToBytes(o.optString("th", ""));
            if (stored.length > 0 && MessageDigest.isEqual(wanted, stored)) {
                return toDevice(o);
            }
        }
        return null;
    }

    // ---- changing --------------------------------------------------------------------------

    /** Create a Network Data Source entry that becomes active on its first valid request (QR code). */
    public synchronized Offer createPending(String name) {
        return createDevice(name, mClock.getAsLong() + PENDING_LIFETIME_MS);
    }

    /** Create a Network Data Source entry that is active at once (PIN, which the user has already confirmed). */
    public synchronized Offer createActive(String name) {
        return createDevice(name, 0);
    }

    private Offer createDevice(String name, long pendingUntil) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) cleanName = "Device";
        if (cleanName.length() > PairingPayload.MAX_NAME_LENGTH)
            cleanName = cleanName.substring(0, PairingPayload.MAX_NAME_LENGTH);

        String id = bytesToHex(RequestSigner.randomBytes(8));
        byte[] key = RequestSigner.randomBytes(PairingPayload.KEY_BYTES);

        long now = mClock.getAsLong();
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("kind", KIND_DEVICE);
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
     * Create a browser entry.
     * @param label what the entry is shown as, e.g. the browser's IP address
     * @return the new token.  It is returned once here and never stored in plain text.
     */
    public synchronized String addBrowser(String label) {
        String token = bytesToHex(RequestSigner.randomBytes(16));
        JSONObject o = new JSONObject();
        try {
            o.put("id", UUID.randomUUID().toString());
            o.put("kind", KIND_BROWSER);
            o.put("name", label == null ? "" : label);
            o.put("created", mClock.getAsLong());
            o.put("seen", 0);
            o.put("pending", 0);
            o.put("th", bytesToHex(sha256(token)));
        } catch (JSONException e) {
            throw new IllegalStateException("Cannot store browser token", e);
        }
        JSONArray arr = pruned();
        arr.put(o);
        save(arr);
        Log.i(TAG, "addBrowser(): new browser entry added");
        return token;
    }

    /** Called after a request from this entry was verified. */
    public synchronized void markUsed(String deviceId) {
        long now = mClock.getAsLong();
        JSONArray arr = load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !deviceId.equals(o.optString("id"))) continue;
            boolean changed = false;
            try {
                if (o.optLong("pending", 0) != 0) {
                    o.put("pending", 0);
                    changed = true;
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
            return;
        }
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

    /** Removes every entry, of both kinds. */
    public synchronized void revokeAll() {
        mKeyCache.clear();
        mPrefs.edit().remove(KEY_DEVICES).apply();
    }

    /**
     * One-time move of browser tokens from the old "webRemoteClients" preference.  The old
     * tokens are hashed on the way in, and the old preference is removed.
     */
    private void migrateLegacyBrowserTokens(Context context) {
        SharedPreferences legacy = PreferenceManager.getDefaultSharedPreferences(context);
        String text = legacy.getString(LEGACY_PREF_KEY, null);
        if (text == null) return;
        try {
            importLegacyClients(new JSONArray(text));
            Log.i(TAG, "migrateLegacyBrowserTokens(): imported old browser tokens");
        } catch (JSONException e) {
            Log.e(TAG, "migrateLegacyBrowserTokens(): damaged legacy list, dropping it: " + e);
        }
        legacy.edit().remove(LEGACY_PREF_KEY).apply();
    }

    /** Package-private for tests. Each old record has id, token, label and createdAt. */
    void importLegacyClients(JSONArray legacy) {
        JSONArray arr = pruned();
        for (int i = 0; i < legacy.length(); i++) {
            JSONObject old = legacy.optJSONObject(i);
            if (old == null) continue;
            String token = old.optString("token", "");
            if (token.isEmpty()) continue;
            JSONObject o = new JSONObject();
            try {
                o.put("id", old.optString("id", UUID.randomUUID().toString()));
                o.put("kind", KIND_BROWSER);
                o.put("name", old.optString("label", ""));
                o.put("created", old.optLong("createdAt", 0));
                o.put("seen", 0);
                o.put("pending", 0);
                o.put("th", bytesToHex(sha256(token)));
            } catch (JSONException e) {
                Log.e(TAG, "importLegacyClients(): " + e);
                continue;
            }
            arr.put(o);
        }
        save(arr);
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
        return new Device(o.optString("id"), o.optString("kind", KIND_DEVICE), o.optString("name"),
                o.optLong("created"), o.optLong("seen"), o.optLong("pending", 0));
    }

    static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // SHA-256 is always available
        }
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static byte[] hexToBytes(String hex) {
        if (hex == null || hex.length() % 2 != 0) return new byte[0];
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(2 * i), 16);
            int lo = Character.digit(hex.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) return new byte[0];
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
