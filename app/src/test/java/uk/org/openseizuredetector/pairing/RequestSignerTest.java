package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Known-answer tests.  The expected values were computed independently with Node's crypto module,
 * and the browser's signer (assets/www/js/osd_auth.js) produces the same values, so the page and
 * the phone agree on the signature.
 */
public class RequestSignerTest {

    private static final byte[] KEY = new byte[32];
    static {
        java.util.Arrays.fill(KEY, (byte) 7);
    }

    @Test
    public void dataRequestWithQueryMatchesNodeVector() {
        String token = RequestSigner.token("0123456789abcdef", KEY, "GET", "/data", "_=1700000000000",
                1800000000L, "AbCdEfGh_123-xyz");
        assertEquals("0123456789abcdef.1800000000.AbCdEfGh_123-xyz.aZ-N95WcyetTWXSWP_ABgCf4q7weeKx3uz__DAFvrYc",
                token);
    }

    @Test
    public void pathWithSpaceAndNoQueryMatchesNodeVector() {
        String token = RequestSigner.token("0123456789abcdef", KEY, "get", "/logs/Data log 2026.csv", null,
                1800000000L, "AbCdEfGh_123-xyz");
        assertEquals("0123456789abcdef.1800000000.AbCdEfGh_123-xyz.75UUW2ugi5_5mg2tfZCYKI3y6tihhHppyHpxnOftAD0",
                token);
    }

    @Test
    public void keyRoundTripsThroughBase64Url() {
        byte[] key = RequestSigner.randomBytes(PairingPayload.KEY_BYTES);
        assertArrayEquals(key, RequestSigner.unb64(RequestSigner.b64(key)));
    }
}
