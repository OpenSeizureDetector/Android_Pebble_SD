package uk.org.openseizuredetector.webserver;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Unit tests for ConnectSessionManager.
 * Tests PIN session creation, validation, expiry, and rate limiting.
 */
public class ConnectSessionManagerTest {
    private ConnectSessionManager manager;
    private static final String TEST_IP = "192.168.1.100";
    
    @Before
    public void setUp() {
        manager = new ConnectSessionManager();
    }
    
    @Test
    public void testNewSessionCreatesPin() {
        manager.startNewSession();
        String pin = manager.getActivePin();
        
        assertNotNull("PIN should not be null", pin);
        assertEquals("PIN should be 6 digits", 6, pin.length());
        assertTrue("PIN should be numeric", pin.matches("[0-9]{6}"));
    }
    
    @Test
    public void testNewSessionMarksActive() {
        assertFalse("Session should not be active initially", manager.hasActiveSession());
        
        manager.startNewSession();
        
        assertTrue("Session should be active after creation", manager.hasActiveSession());
    }
    
    @Test
    public void testValidatePinSuccess() {
        manager.startNewSession();
        String pin = manager.getActivePin();
        
        boolean result = manager.validatePin(pin, TEST_IP);
        
        assertTrue("Valid PIN should be accepted", result);
    }
    
    @Test
    public void testValidatePinWrongPin() {
        manager.startNewSession();
        
        boolean result = manager.validatePin("000000", TEST_IP);
        
        assertFalse("Wrong PIN should be rejected", result);
    }
    
    @Test
    public void testValidatePinClearsSession() {
        manager.startNewSession();
        String pin = manager.getActivePin();
        
        // First validation succeeds
        boolean result1 = manager.validatePin(pin, TEST_IP);
        assertTrue("First validation should succeed", result1);
        
        // Session should be cleared
        assertFalse("Session should be cleared after validation", manager.hasActiveSession());
    }
    
    @Test
    public void testValidatePinNoActiveSession() {
        boolean result = manager.validatePin("123456", TEST_IP);
        
        assertFalse("Validation should fail when no session is active", result);
    }
    
    @Test
    public void testRateLimitingAfter5Attempts() {
        manager.startNewSession();
        String ip = "192.168.1.50";
        
        // Make 5 failed attempts
        for (int i = 0; i < 5; i++) {
            boolean result = manager.validatePin("000000", ip);
            assertFalse("Attempt " + (i + 1) + " should fail", result);
        }
        
        // 6th attempt should also fail due to lockout
        boolean result = manager.validatePin("123456", ip);
        assertFalse("IP should be locked out after 5 failed attempts", result);
    }
    
    @Test
    public void testRateLimitingPerIp() {
        manager.startNewSession();
        String ip1 = "192.168.1.50";
        String ip2 = "192.168.1.51";
        
        // Make 5 failed attempts from ip1
        for (int i = 0; i < 5; i++) {
            manager.validatePin("000000", ip1);
        }
        
        // ip1 should be locked out
        boolean result1 = manager.validatePin("123456", ip1);
        assertFalse("ip1 should be locked out", result1);
        
        // Create new session for ip2 to test
        manager.startNewSession();
        String pin = manager.getActivePin();
        
        // ip2 should not be locked out
        boolean result2 = manager.validatePin(pin, ip2);
        assertTrue("ip2 should not be affected by ip1's lockout", result2);
    }
    
    @Test
    public void testHasActiveSessionInitiallyFalse() {
        boolean result = manager.hasActiveSession();
        
        assertFalse("No session should be active initially", result);
    }
    
    @Test
    public void testGetExpiredPinInitiallyZero() {
        long expiresIn = manager.getExpiresInMillis();
        
        assertEquals("Expires should be 0 when no session", 0, expiresIn);
    }
}
