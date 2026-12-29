package uk.org.openseizuredetector.webserver;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Integration tests for the complete authentication system.
 * Tests end-to-end flows combining ConnectSessionManager and token usage.
 */
public class AuthenticationIntegrationTest {
    
    private ConnectSessionManager sessionManager;
    private static final String TEST_IP = "192.168.1.100";
    private static final String DIFFERENT_IP = "192.168.1.101";
    
    @Before
    public void setUp() {
        sessionManager = new ConnectSessionManager();
    }
    
    @Test
    public void testCompleteAuthenticationFlow() {
        // 1. Host creates session
        sessionManager.startNewSession();
        String pin = sessionManager.getActivePin();
        assertNotNull("PIN should be generated", pin);
        assertTrue("PIN should be active", sessionManager.hasActiveSession());
        
        // 2. Verify PIN is 6 digits
        assertEquals("PIN should be 6 digits", 6, pin.length());
        assertTrue("PIN should be numeric", pin.matches("[0-9]{6}"));
        
        // 3. Remote device enters PIN
        boolean valid = sessionManager.validatePin(pin, TEST_IP);
        assertTrue("PIN validation should succeed", valid);
        
        // 4. Session should be cleared (PIN used)
        assertFalse("Session should be cleared after validation", 
                sessionManager.hasActiveSession());
        
        // 5. PIN cannot be reused
        boolean canReuse = sessionManager.validatePin(pin, TEST_IP);
        assertFalse("PIN cannot be reused", canReuse);
    }
    
    @Test
    public void testFailedAuthenticationFlow() {
        // 1. Host creates session
        sessionManager.startNewSession();
        String correctPin = sessionManager.getActivePin();
        
        // 2. Remote device enters wrong PIN
        boolean wrong = sessionManager.validatePin("000000", TEST_IP);
        assertFalse("Wrong PIN should be rejected", wrong);
        
        // 3. Session should still be active (can retry)
        assertTrue("Session should still be active after failed attempt", 
                sessionManager.hasActiveSession());
        
        // 4. Remote device tries again with correct PIN
        boolean correct = sessionManager.validatePin(correctPin, TEST_IP);
        assertTrue("Correct PIN should succeed on retry", correct);
    }
    
    @Test
    public void testMultipleRemoteDevicesFlow() {
        // 1. Host creates session
        sessionManager.startNewSession();
        String pin = sessionManager.getActivePin();
        
        // 2. First device validates correctly
        boolean device1 = sessionManager.validatePin(pin, "192.168.1.100");
        assertTrue("Device 1 should validate successfully", device1);
        
        // 3. Session is cleared
        assertFalse("Session should be cleared", sessionManager.hasActiveSession());
        
        // 4. Second device tries to use same PIN (now invalid)
        boolean device2 = sessionManager.validatePin(pin, "192.168.1.101");
        assertFalse("Device 2 cannot use the same PIN (session cleared)", device2);
    }
    
    @Test
    public void testSequentialSessionsFlow() {
        // User 1
        sessionManager.startNewSession();
        String pin1 = sessionManager.getActivePin();
        boolean user1 = sessionManager.validatePin(pin1, "192.168.1.100");
        assertTrue("User 1 should authenticate", user1);
        
        // User 2
        sessionManager.startNewSession();
        String pin2 = sessionManager.getActivePin();
        assertNotEquals("PIN should be different for each session", pin1, pin2);
        boolean user2 = sessionManager.validatePin(pin2, "192.168.1.101");
        assertTrue("User 2 should authenticate", user2);
        
        // No session should be active
        assertFalse("No session should be active after all authentications", 
                sessionManager.hasActiveSession());
    }
    
    @Test
    public void testBruteForceAttackPrevention() {
        // Scenario: Attacker tries to guess PIN
        
        sessionManager.startNewSession();
        String correctPin = sessionManager.getActivePin();
        String attackerIp = "192.168.1.200";
        
        // Attacker makes 5 wrong guesses
        for (int i = 0; i < 5; i++) {
            String wrongPin = String.format("%06d", i);
            boolean result = sessionManager.validatePin(wrongPin, attackerIp);
            assertFalse("Attempt " + (i + 1) + " should fail", result);
        }
        
        // After 5 failures, IP should be locked out
        boolean lockedOut = sessionManager.validatePin(correctPin, attackerIp);
        assertFalse("Attacker should be locked out after 5 attempts", lockedOut);
    }
    
    @Test
    public void testBruteForceDoesNotAffectOtherIps() {
        // Scenario: One IP is locked out, others can still authenticate
        
        sessionManager.startNewSession();
        String pin = sessionManager.getActivePin();
        
        // IP1 makes 5 failed attempts
        for (int i = 0; i < 5; i++) {
            sessionManager.validatePin("000000", "192.168.1.50");
        }
        
        // IP1 is now locked out
        boolean ip1Result = sessionManager.validatePin(pin, "192.168.1.50");
        assertFalse("IP1 should be locked out", ip1Result);
        
        // Create new session for IP2 test
        sessionManager.startNewSession();
        String newPin = sessionManager.getActivePin();
        
        // IP2 should still be able to authenticate
        boolean ip2Result = sessionManager.validatePin(newPin, "192.168.1.60");
        assertTrue("IP2 should not be affected by IP1's lockout", ip2Result);
    }
    
    @Test
    public void testSessionTransitions() {
        // No session initially
        assertFalse("No active session initially", sessionManager.hasActiveSession());
        assertNull("No PIN available initially", sessionManager.getActivePin());
        assertEquals("No time remaining initially", 0, 
                sessionManager.getExpiresInMillis());
        
        // Create session
        sessionManager.startNewSession();
        assertTrue("Session should be active", sessionManager.hasActiveSession());
        assertNotNull("PIN should be available", sessionManager.getActivePin());
        assertTrue("Should have time remaining", 
                sessionManager.getExpiresInMillis() > 0);
        
        // Validate PIN
        String pin = sessionManager.getActivePin();
        sessionManager.validatePin(pin, TEST_IP);
        
        // Session cleared
        assertFalse("Session should be cleared", sessionManager.hasActiveSession());
        assertNull("PIN should not be available", sessionManager.getActivePin());
        assertEquals("No time remaining", 0, 
                sessionManager.getExpiresInMillis());
    }
    
    @Test
    public void testManySequentialSessions() {
        for (int i = 0; i < 10; i++) {
            sessionManager.startNewSession();
            String pin = sessionManager.getActivePin();
            assertNotNull("PIN should be generated " + i, pin);
            
            boolean result = sessionManager.validatePin(pin, 
                    String.format("192.168.1.%d", 100 + i));
            assertTrue("Validation should succeed for iteration " + i, result);
        }
    }
}
