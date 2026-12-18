package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

public class RequestVerifierTest {
    private static final String ID = "0123456789abcdef";
    private final byte[] key = RequestSigner.randomBytes(32);
    private final Map<String, byte[]> keys = new HashMap<>();
    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    private RequestVerifier verifier;

    @Before
    public void setUp() {
        keys.put(ID, key);
        verifier = new RequestVerifier(keys::get, 120, now::get);
    }

    private String token(String method, String path, String query, long ts, String nonce) {
        return RequestSigner.token(ID, key, method, path, query, ts, nonce);
    }

    private long nowSeconds() {
        return now.get() / 1000;
    }

    @Test
    public void validRequestIsAccepted() {
        String t = token("GET", "/data", null, nowSeconds(), RequestSigner.newNonce());
        RequestVerifier.Verdict v = verifier.verify("GET", "/data", null, t);
        assertEquals(RequestVerifier.Result.OK, v.result);
        assertEquals(ID, v.deviceId);
    }

    @Test
    public void replayOfSameRequestIsRejected() {
        String t = token("GET", "/acceptalarm", null, nowSeconds(), RequestSigner.newNonce());
        assertTrue(verifier.verify("GET", "/acceptalarm", null, t).ok());
        assertEquals(RequestVerifier.Result.REPLAY, verifier.verify("GET", "/acceptalarm", null, t).result);
    }

    @Test
    public void tokenCannotBeReusedForAnotherPathMethodOrQuery() {
        String t = token("GET", "/data", null, nowSeconds(), RequestSigner.newNonce());
        assertEquals(RequestVerifier.Result.BAD_SIGNATURE, verifier.verify("GET", "/acceptalarm", null, t).result);
        assertEquals(RequestVerifier.Result.BAD_SIGNATURE, verifier.verify("POST", "/data", null, t).result);
        assertEquals(RequestVerifier.Result.BAD_SIGNATURE, verifier.verify("GET", "/data", "x=1", t).result);
    }

    @Test
    public void unknownOrRevokedDeviceIsRejected() {
        String t = token("GET", "/data", null, nowSeconds(), RequestSigner.newNonce());
        keys.remove(ID);
        assertEquals(RequestVerifier.Result.UNKNOWN_DEVICE, verifier.verify("GET", "/data", null, t).result);
    }

    @Test
    public void wrongKeyIsRejected() {
        String t = RequestSigner.token(ID, RequestSigner.randomBytes(32), "GET", "/data", null,
                nowSeconds(), RequestSigner.newNonce());
        assertEquals(RequestVerifier.Result.BAD_SIGNATURE, verifier.verify("GET", "/data", null, t).result);
    }

    @Test
    public void oldAndFutureTimestampsAreRejectedButSmallSkewIsFine() {
        long n = nowSeconds();
        assertEquals(RequestVerifier.Result.STALE,
                verifier.verify("GET", "/data", null, token("GET", "/data", null, n - 121, RequestSigner.newNonce())).result);
        assertEquals(RequestVerifier.Result.STALE,
                verifier.verify("GET", "/data", null, token("GET", "/data", null, n + 121, RequestSigner.newNonce())).result);
        assertTrue(verifier.verify("GET", "/data", null, token("GET", "/data", null, n - 100, RequestSigner.newNonce())).ok());
        assertTrue(verifier.verify("GET", "/data", null, token("GET", "/data", null, n + 100, RequestSigner.newNonce())).ok());
    }

    @Test
    public void malformedTokensAreRejected() {
        assertEquals(RequestVerifier.Result.MALFORMED, verifier.verify("GET", "/data", null, null).result);
        assertEquals(RequestVerifier.Result.MALFORMED, verifier.verify("GET", "/data", null, "abc").result);
        assertEquals(RequestVerifier.Result.MALFORMED, verifier.verify("GET", "/data", null, "a.b.c.d").result);
        assertEquals(RequestVerifier.Result.MALFORMED, verifier.verify("GET", "/data", null, "a.1.c.d").result);
        assertEquals(RequestVerifier.Result.MALFORMED, verifier.verify("GET", "/data", null, "...").result);
    }

    @Test
    public void nonceIsAcceptedAgainOnceItsTimestampWindowHasPassed() {
        // The same nonce with a later timestamp is a different request and must work, and a
        // nonce that has aged out of the cache cannot be replayed because its timestamp is stale.
        String nonce = RequestSigner.newNonce();
        String old = token("GET", "/data", null, nowSeconds(), nonce);
        assertTrue(verifier.verify("GET", "/data", null, old).ok());
        now.addAndGet(300_000);   // five minutes later
        assertEquals(RequestVerifier.Result.STALE, verifier.verify("GET", "/data", null, old).result);
        assertTrue(verifier.verify("GET", "/data", null,
                token("GET", "/data", null, nowSeconds(), nonce)).ok());
    }
}
