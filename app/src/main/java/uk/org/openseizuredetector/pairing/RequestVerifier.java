package uk.org.openseizuredetector.pairing;

import java.security.MessageDigest;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Server side check of the credential built by {@link RequestSigner}.
 *
 * A request is accepted only if the device is known, the signature matches, the timestamp is
 * within a short window of the server's clock, and the nonce has not been seen before.  Nonces
 * are remembered only for requests whose signature was valid, so unauthenticated traffic cannot
 * fill the cache.  Thread safe (NanoHTTPD serves every connection on its own thread).
 * No Android dependencies, so it can be unit tested on a plain JVM.
 */
public final class RequestVerifier {

    /** Supplies the secret for a device id, or null if the device is unknown or revoked. */
    public interface KeyLookup {
        byte[] getKey(String deviceId);
    }

    public enum Result { OK, MALFORMED, UNKNOWN_DEVICE, BAD_SIGNATURE, STALE, REPLAY }

    public static final class Verdict {
        public final Result result;
        /** Only set when result is OK. */
        public final String deviceId;

        Verdict(Result result, String deviceId) {
            this.result = result;
            this.deviceId = deviceId;
        }

        public boolean ok() {
            return result == Result.OK;
        }
    }

    public static final long DEFAULT_WINDOW_SECONDS = 120;
    private static final int MAX_NONCES = 4096;

    private final KeyLookup mKeys;
    private final long mWindowSeconds;
    private final LongSupplier mClockMillis;
    /** deviceId + ":" + nonce -> time (ms) after which it can be forgotten. */
    private final LinkedHashMap<String, Long> mSeenNonces = new LinkedHashMap<>();

    public RequestVerifier(KeyLookup keys, long windowSeconds, LongSupplier clockMillis) {
        mKeys = keys;
        mWindowSeconds = windowSeconds;
        mClockMillis = clockMillis;
    }

    /**
     * @param token the part of the Authorization header after "Bearer " (may be null)
     * @param query the raw query string, or null if there is none
     */
    public Verdict verify(String method, String path, String query, String token) {
        if (token == null) return new Verdict(Result.MALFORMED, null);
        String[] parts = token.split("\\.", -1);
        if (parts.length != 4) return new Verdict(Result.MALFORMED, null);
        String deviceId = parts[0];
        String nonce = parts[2];
        String sig = parts[3];
        long ts;
        try {
            ts = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return new Verdict(Result.MALFORMED, null);
        }
        if (deviceId.isEmpty() || nonce.length() < 8 || nonce.length() > 64 || sig.isEmpty())
            return new Verdict(Result.MALFORMED, null);

        byte[] key = mKeys.getKey(deviceId);
        if (key == null) return new Verdict(Result.UNKNOWN_DEVICE, null);

        byte[] expected = RequestSigner.signature(key,
                RequestSigner.canonical(method, path, query, ts, nonce)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, sig.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            return new Verdict(Result.BAD_SIGNATURE, null);

        long nowMs = mClockMillis.getAsLong();
        long skewSeconds = Math.abs(nowMs / 1000 - ts);
        if (skewSeconds > mWindowSeconds) return new Verdict(Result.STALE, null);

        synchronized (mSeenNonces) {
            forgetOldNonces(nowMs);
            String cacheKey = deviceId + ":" + nonce;
            if (mSeenNonces.containsKey(cacheKey)) return new Verdict(Result.REPLAY, null);
            // Keep it for as long as a request with this timestamp could still be accepted.
            mSeenNonces.put(cacheKey, nowMs + 2 * mWindowSeconds * 1000 + 1000);
            while (mSeenNonces.size() > MAX_NONCES) {
                Iterator<String> it = mSeenNonces.keySet().iterator();
                it.next();
                it.remove();
            }
        }
        return new Verdict(Result.OK, deviceId);
    }

    private void forgetOldNonces(long nowMs) {
        Iterator<Map.Entry<String, Long>> it = mSeenNonces.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < nowMs) it.remove();
            else break;   // entries are in insertion order, so the rest are newer
        }
    }
}
