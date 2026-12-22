package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

public class PairingPayloadTest {
    private static final byte[] KEY = new byte[32];

    static {
        for (int i = 0; i < KEY.length; i++) KEY[i] = (byte) (i * 7 + 1);
    }

    @Test
    public void roundTrip() {
        PairingPayload p = new PairingPayload("192.168.0.5", 8080, "0123456789abcdef", KEY,
                "Anna's phone & more");
        PairingPayload q = PairingPayload.parse(p.toUri());
        assertEquals("192.168.0.5", q.host);
        assertEquals(8080, q.port);
        assertEquals("0123456789abcdef", q.deviceId);
        assertArrayEquals(KEY, q.key);
        assertEquals("Anna's phone & more", q.serverName);
    }

    @Test
    public void toleratesWhitespaceAndUnknownFields() {
        String uri = new PairingPayload("host.local", 8080, "0123456789abcdef", KEY, "x").toUri();
        PairingPayload q = PairingPayload.parse("  " + uri + "&future=1\n");
        assertEquals("host.local", q.host);
    }

    private static void assertRejected(String text) {
        try {
            PairingPayload.parse(text);
            fail("Should have been rejected: " + text);
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void rejectsGarbage() {
        String good = new PairingPayload("10.0.0.1", 8080, "0123456789abcdef", KEY, "n").toUri();
        assertRejected(null);
        assertRejected("");
        assertRejected("http://example.com/");
        assertRejected("osdpair://v2?h=10.0.0.1&p=8080");
        assertRejected(good.replace("id=0123456789abcdef", "id=XYZ"));          // bad id
        assertRejected(good.replace("p=8080", "p=70000"));                      // bad port
        assertRejected(good.replace("h=10.0.0.1", "h=a%20b"));                  // bad host
        assertRejected(good.replaceAll("k=[^&]*", "k=AAAA"));                   // short key
        assertRejected(good.replaceAll("&k=[^&]*", ""));                        // no key
    }
}
