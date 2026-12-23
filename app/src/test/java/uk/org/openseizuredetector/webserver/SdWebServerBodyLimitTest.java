package uk.org.openseizuredetector.webserver;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The size check that POST /auth/connect applies before it reads a body [P-16]. */
public class SdWebServerBodyLimitTest {
    private static final int MAX = SdWebServer.MAX_CONNECT_BODY_BYTES;

    @Test
    public void smallBodiesAreAccepted() {
        assertTrue(SdWebServer.isSmallBody("0", MAX));
        assertTrue(SdWebServer.isSmallBody("40", MAX));
        assertTrue(SdWebServer.isSmallBody(String.valueOf(MAX), MAX));
        assertTrue(SdWebServer.isSmallBody(" 40 ", MAX));
    }

    @Test
    public void aMissingContentLengthMeansNothingBeyondTheHeaders() {
        assertTrue(SdWebServer.isSmallBody(null, MAX));
    }

    @Test
    public void bigOrDamagedValuesAreRefused() {
        assertFalse(SdWebServer.isSmallBody(String.valueOf(MAX + 1), MAX));
        assertFalse(SdWebServer.isSmallBody("2000000000", MAX));
        assertFalse(SdWebServer.isSmallBody("99999999999999999999", MAX));
        assertFalse(SdWebServer.isSmallBody("-1", MAX));
        assertFalse(SdWebServer.isSmallBody("abc", MAX));
        assertFalse(SdWebServer.isSmallBody("", MAX));
    }
}
