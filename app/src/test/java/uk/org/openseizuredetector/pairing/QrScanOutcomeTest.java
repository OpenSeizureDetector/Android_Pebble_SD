package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class QrScanOutcomeTest {
    @Test
    public void aReadCodeIsACode() {
        assertEquals(QrScanOutcome.CODE, QrScanOutcome.of("osdpair://v1?h=10.0.0.2", false));
        // Whatever the permission flag says, text that was read is used.
        assertEquals(QrScanOutcome.CODE, QrScanOutcome.of("x", true));
    }

    @Test
    public void nothingReadAndNoFlagMeansTheUserWentBack() {
        assertEquals(QrScanOutcome.CANCELLED, QrScanOutcome.of(null, false));
        assertEquals(QrScanOutcome.CANCELLED, QrScanOutcome.of("", false));
    }

    @Test
    public void nothingReadWithTheFlagMeansTheCameraWasRefused() {
        assertEquals(QrScanOutcome.CAMERA_PERMISSION_DENIED, QrScanOutcome.of(null, true));
        assertEquals(QrScanOutcome.CAMERA_PERMISSION_DENIED, QrScanOutcome.of("", true));
    }
}
