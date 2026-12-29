package uk.org.openseizuredetector.webserver;

import uk.org.openseizuredetector.data.logging.Log;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages pairing sessions for the web server authentication.
 * 
 * Each session:
 * - Has a randomly generated 6-digit PIN
 * - Is valid for 3 minutes (the phone shows a fresh PIN when it runs out, while its screen is open)
 * - Can have up to 5 failed authentication attempts per IP
 * - After 5 failures, an IP is locked out for 5 minutes
 * - Ends after 10 wrong PINs in total, from any addresses.  The per-IP limit alone does not stop
 *   someone who sends the requests from many addresses, so the PIN itself is given up instead.
 */
public class ConnectSessionManager {
    private static final String TAG = "ConnectSessionManager";
    /** How long a PIN can be used, in seconds. */
    public static final long SESSION_SECONDS = 180;
    private static final long SESSION_TIMEOUT_MS = SESSION_SECONDS * 1000;
    private static final long LOCKOUT_DURATION_MS = 300000;    // 5 minutes
    private static final int MAX_ATTEMPTS = 5;
    private static final int MAX_TOTAL_FAILURES = 10;
    private static final SecureRandom RANDOM = new SecureRandom();
    
    private String activePin;
    private long expiresAt;
    private long createdAt;
    private final Map<String, Integer> failedAttempts = new ConcurrentHashMap<>();
    private final Map<String, Long> lockoutUntil = new ConcurrentHashMap<>();
    private boolean isActive = false;
    private int totalFailures = 0;
    private final Object lock = new Object();
    
    /**
     * Start a new pairing session with a randomly generated PIN.
     * Only one session can be active at a time.
     */
    public void startNewSession() {
        synchronized (lock) {
            activePin = generatePin();
            createdAt = System.currentTimeMillis();
            expiresAt = createdAt + SESSION_TIMEOUT_MS;
            isActive = true;
            failedAttempts.clear();
            totalFailures = 0;
            Log.i(TAG, "New session started, expires in " + SESSION_SECONDS + "s");
        }
    }
    
    /**
     * Validate a PIN entered by a client.
     * Checks if:
     * - Session is active
     * - PIN hasn't expired
     * - IP is not locked out
     * - PIN matches
     * 
     * @param pin the PIN to validate
     * @param clientIp the IP address of the client (for rate limiting)
     * @return true if PIN is valid, false otherwise
     */
    public boolean validatePin(String pin, String clientIp) {
        return checkPin(pin, clientIp) == PinCheck.OK;
    }

    /** The result of checking a PIN, so that the person typing it can be told what to do. */
    public enum PinCheck {
        /** The PIN was right. */
        OK,
        /** The PIN was wrong. */
        WRONG_PIN,
        /** There is no PIN to match: it expired, was used, was given up, or was never started. */
        NO_ACTIVE_PIN,
        /** This address has made too many wrong tries and must wait. */
        LOCKED_OUT
    }

    /** Like {@link #validatePin}, but says why a PIN was not accepted. */
    public PinCheck checkPin(String pin, String clientIp) {
        synchronized (lock) {
            if (!isActive) {
                Log.v(TAG, "checkPin() - no active session");
                return PinCheck.NO_ACTIVE_PIN;
            }

            if (System.currentTimeMillis() > expiresAt) {
                isActive = false;
                Log.i(TAG, "checkPin() - session expired");
                return PinCheck.NO_ACTIVE_PIN;
            }

            // Check if IP is locked out
            Long lockoutTime = lockoutUntil.get(clientIp);
            if (lockoutTime != null && System.currentTimeMillis() < lockoutTime) {
                Log.w(TAG, "checkPin() - IP " + clientIp + " is locked out until " + lockoutTime);
                return PinCheck.LOCKED_OUT;
            }

            // Check attempts
            int attempts = failedAttempts.getOrDefault(clientIp, 0);
            if (attempts >= MAX_ATTEMPTS) {
                lockoutUntil.put(clientIp, System.currentTimeMillis() + LOCKOUT_DURATION_MS);
                Log.w(TAG, "checkPin() - IP " + clientIp + " exceeded max attempts, locked out");
                return PinCheck.LOCKED_OUT;
            }

            // Validate PIN (exact match, compared in constant time)
            if (!samePin(pin, activePin)) {
                failedAttempts.put(clientIp, attempts + 1);
                totalFailures++;
                Log.w(TAG, "checkPin() - invalid PIN from " + clientIp + ", attempt " + (attempts + 1));
                if (totalFailures >= MAX_TOTAL_FAILURES) {
                    isActive = false;
                    Log.w(TAG, "checkPin() - too many wrong PINs, session closed");
                }
                return PinCheck.WRONG_PIN;
            }

            // Success - clear the session so this PIN cannot be reused
            isActive = false;
            Log.i(TAG, "checkPin() - PIN validated successfully from " + clientIp);
            return PinCheck.OK;
        }
    }

    /**
     * Get the currently active PIN (if session is still valid).
     * 
     * @return the PIN string, or null if no active session
     */
    public String getActivePin() {
        synchronized (lock) {
            if (!isActive || System.currentTimeMillis() > expiresAt) {
                return null;
            }
            return activePin;
        }
    }
    
    /**
     * Get the number of milliseconds until the active PIN expires.
     * 
     * @return milliseconds remaining, or 0 if no active session
     */
    public long getExpiresInMillis() {
        synchronized (lock) {
            if (!isActive) return 0;
            long remaining = expiresAt - System.currentTimeMillis();
            return Math.max(0, remaining);
        }
    }
    
    /**
     * Check if there is currently an active session.
     * 
     * @return true if a session is active and hasn't expired
     */
    public boolean hasActiveSession() {
        synchronized (lock) {
            return isActive && System.currentTimeMillis() <= expiresAt;
        }
    }
    
    private static boolean samePin(String entered, String expected) {
        if (entered == null || expected == null) return false;
        return MessageDigest.isEqual(entered.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Generate a random 6-digit PIN.
     * Range: 100000-999999
     */
    private String generatePin() {
        int pinNum = RANDOM.nextInt(900000) + 100000;
        return String.valueOf(pinNum);
    }
}
