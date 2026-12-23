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
 * - Is valid for 60 seconds
 * - Can have up to 5 failed authentication attempts per IP
 * - After 5 failures, an IP is locked out for 5 minutes
 * - Ends after 10 wrong PINs in total, from any addresses.  The per-IP limit alone does not stop
 *   someone who sends the requests from many addresses, so the PIN itself is given up instead.
 */
public class ConnectSessionManager {
    private static final String TAG = "ConnectSessionManager";
    private static final long SESSION_TIMEOUT_MS = 60000;      // 60 seconds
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
            Log.i(TAG, "New session started, expires in 60s");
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
        synchronized (lock) {
            if (!isActive) {
                Log.v(TAG, "validatePin() - no active session");
                return false;
            }
            
            if (System.currentTimeMillis() > expiresAt) {
                isActive = false;
                Log.i(TAG, "validatePin() - session expired");
                return false;
            }
            
            // Check if IP is locked out
            Long lockoutTime = lockoutUntil.get(clientIp);
            if (lockoutTime != null && System.currentTimeMillis() < lockoutTime) {
                Log.w(TAG, "validatePin() - IP " + clientIp + " is locked out until " + lockoutTime);
                return false;
            }
            
            // Check attempts
            int attempts = failedAttempts.getOrDefault(clientIp, 0);
            if (attempts >= MAX_ATTEMPTS) {
                lockoutUntil.put(clientIp, System.currentTimeMillis() + LOCKOUT_DURATION_MS);
                Log.w(TAG, "validatePin() - IP " + clientIp + " exceeded max attempts, locked out");
                return false;
            }
            
            // Validate PIN (case-sensitive, exact match)
            if (!samePin(pin, activePin)) {
                failedAttempts.put(clientIp, attempts + 1);
                totalFailures++;
                Log.w(TAG, "validatePin() - invalid PIN from " + clientIp + ", attempt " + (attempts + 1));
                if (totalFailures >= MAX_TOTAL_FAILURES) {
                    isActive = false;
                    Log.w(TAG, "validatePin() - too many wrong PINs, session closed");
                }
                return false;
            }
            
            // Success - clear the session so this PIN cannot be reused
            isActive = false;
            Log.i(TAG, "validatePin() - PIN validated successfully from " + clientIp);
            return true;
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
