package uk.org.openseizuredetector.pairing;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Builds the per-request credential that a paired phone sends in its Authorization header:
 *
 * <pre>
 *   Authorization: Bearer &lt;deviceId&gt;.&lt;unixSeconds&gt;.&lt;nonce&gt;.&lt;signature&gt;
 * </pre>
 *
 * The signature is HMAC-SHA256, keyed with the secret from the pairing QR code, over the HTTP
 * method, path, query string, timestamp and a random nonce.  The secret itself never crosses
 * the network, and a captured request cannot be replayed (see {@link RequestVerifier}).
 * No Android dependencies, so it can be unit tested on a plain JVM.
 */
public final class RequestSigner {
    private static final String HMAC = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();

    private RequestSigner() {
    }

    /** The exact text that is signed. */
    static String canonical(String method, String path, String query, long unixSeconds, String nonce) {
        return "OSD1\n" + method.toUpperCase(java.util.Locale.ROOT) + "\n" + path + "\n"
                + (query == null ? "" : query) + "\n" + unixSeconds + "\n" + nonce;
    }

    static String signature(byte[] key, String canonical) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return b64(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);   // HmacSHA256 is always available
        }
    }

    public static String newNonce() {
        byte[] n = new byte[12];
        RANDOM.nextBytes(n);
        return b64(n);
    }

    /** @return the value to put after "Bearer " in the Authorization header. */
    public static String token(String deviceId, byte[] key, String method, String path,
                               String query, long unixSeconds, String nonce) {
        String sig = signature(key, canonical(method, path, query, unixSeconds, nonce));
        return deviceId + "." + unixSeconds + "." + nonce + "." + sig;
    }

    public static String b64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static byte[] unb64(String text) {
        return Base64.getUrlDecoder().decode(text);
    }

    public static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }
}
