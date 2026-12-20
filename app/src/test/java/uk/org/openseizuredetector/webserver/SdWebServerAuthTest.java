package uk.org.openseizuredetector.webserver;

import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;
import uk.org.openseizuredetector.pairing.FakeSecretCipher;
import uk.org.openseizuredetector.pairing.PairedDeviceStore;
import uk.org.openseizuredetector.pairing.RequestSigner;

import static org.junit.Assert.*;

/**
 * Tests the access rules (R-1 to R-9) and PIN pairing rules (P-4 to P-12) in
 * doc/Authentication_Behaviour.md by sending requests through SdWebServer.serve().
 *
 * Requests that are refused are answered before any data handler runs, so no SdData or
 * SdServer is needed. Requests that are allowed use static files or the pairing endpoints.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SdWebServerAuthTest {

    private static final String LOCAL = "127.0.0.1";
    private static final String REMOTE = "192.168.1.50";
    private static final String OTHER_REMOTE = "192.168.1.51";
    private static final String STATIC_FILE = "/js/osd_auth.js";

    private static final int OK = NanoHTTPD.Response.Status.OK.getRequestStatus();
    private static final int BAD_REQUEST = NanoHTTPD.Response.Status.BAD_REQUEST.getRequestStatus();
    private static final int UNAUTHORIZED = NanoHTTPD.Response.Status.UNAUTHORIZED.getRequestStatus();
    private static final int FORBIDDEN = NanoHTTPD.Response.Status.FORBIDDEN.getRequestStatus();

    private Context context;
    private SdWebServer server;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
        setPref("RequireAuthentication", true);
        setPref("EnableRemoteAccess", true);
        // A fresh store with a fake cipher, because the Keystore is not available in Robolectric.
        context.getSharedPreferences(PairedDeviceStore.PREFS_FILE, Context.MODE_PRIVATE)
                .edit().clear().commit();
        PairedDeviceStore.setInstanceForTest(new PairedDeviceStore(
                context.getSharedPreferences(PairedDeviceStore.PREFS_FILE, Context.MODE_PRIVATE),
                new FakeSecretCipher(), System::currentTimeMillis));
        server = new SdWebServer(context, null, null);
    }

    // ---- Helpers --------------------------------------------------------------------------

    private void setPref(String key, boolean value) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(key, value).commit();
    }

    private NanoHTTPD.Response send(NanoHTTPD.Method method, String uri, String remoteAddr,
                                    String bearer, String cookie, String body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("remote-addr", remoteAddr);
        if (bearer != null) headers.put("authorization", "Bearer " + bearer);
        if (cookie != null) headers.put("cookie", "session_token=" + cookie);
        Map<String, String> parms = new HashMap<>();

        NanoHTTPD.IHTTPSession session = new NanoHTTPD.IHTTPSession() {
            @Override public void execute() { }
            @Override public Map<String, String> getParms() { return parms; }
            @Override public Map<String, String> getHeaders() { return headers; }
            @Override public String getUri() { return uri; }
            @Override public String getQueryParameterString() { return null; }
            @Override public NanoHTTPD.Method getMethod() { return method; }
            @Override public InputStream getInputStream() { return null; }
            @Override public NanoHTTPD.CookieHandler getCookies() { return null; }
            @Override public void parseBody(Map<String, String> files) {
                if (body != null) files.put("postData", body);
            }
        };
        return server.serve(session);
    }

    private NanoHTTPD.Response get(String uri, String remoteAddr, String bearer) {
        return send(NanoHTTPD.Method.GET, uri, remoteAddr, bearer, null, null);
    }

    private NanoHTTPD.Response post(String uri, String remoteAddr, String bearer, String body) {
        return send(NanoHTTPD.Method.POST, uri, remoteAddr, bearer, null, body);
    }

    private static int status(NanoHTTPD.Response response) {
        return response.getStatus().getRequestStatus();
    }

    private static String bodyText(NanoHTTPD.Response response) throws IOException {
        InputStream in = response.getData();
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    /** Start a pairing session from the host (localhost) and return its PIN. */
    private String startSession() throws Exception {
        NanoHTTPD.Response response = post("/auth/session", LOCAL, null, null);
        assertEquals(OK, status(response));
        return new JSONObject(bodyText(response)).getString("pin");
    }

    /** Submit a PIN from a remote address. Returns the token, or null if pairing failed. */
    private String pairFrom(String remoteAddr, String pin) throws Exception {
        NanoHTTPD.Response response = post("/auth/connect", remoteAddr, null,
                "{\"pin\":\"" + pin + "\"}");
        if (status(response) != OK) return null;
        return new JSONObject(bodyText(response)).getString("token");
    }

    /** Start a session and pair one device with it. */
    private String pair(String remoteAddr) throws Exception {
        String token = pairFrom(remoteAddr, startSession());
        assertNotNull("Pairing should succeed", token);
        return token;
    }

    // ---- R-1: Disable Remote Access ---------------------------------------------------------

    @Test
    public void r1_disabledRemoteAccessRefusesRemoteRequestsOnEveryPath() {
        setPref("EnableRemoteAccess", false);

        assertEquals(FORBIDDEN, status(get("/auth/status", REMOTE, null)));
        assertEquals(FORBIDDEN, status(get("/data", REMOTE, null)));
        assertEquals(FORBIDDEN, status(get("/", REMOTE, null)));
        assertEquals(FORBIDDEN, status(get(STATIC_FILE, REMOTE, null)));
    }

    @Test
    public void r1_disabledRemoteAccessRefusesRemoteRequestsEvenWithAValidToken() throws Exception {
        String token = pair(REMOTE);
        setPref("EnableRemoteAccess", false);

        assertEquals(FORBIDDEN, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void r1_disabledRemoteAccessDoesNotBlockLocalRequests() {
        setPref("EnableRemoteAccess", false);

        assertNotEquals(FORBIDDEN, status(get("/auth/status", LOCAL, null)));
        assertNotEquals(FORBIDDEN, status(get(STATIC_FILE, LOCAL, null)));
    }

    // ---- R-2: Localhost is exempt -----------------------------------------------------------

    @Test
    public void r2_localhostNeedsNoToken() {
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, LOCAL, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/", LOCAL, null)));
    }

    @Test
    public void r2_wholeLoopbackRangeIsLocal() {
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, "127.0.0.2", null)));
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, "0:0:0:0:0:0:0:1", null)));
    }

    // ---- R-3: Require Authentication off ----------------------------------------------------

    @Test
    public void r3_remoteRequestsNeedNoTokenWhenAuthenticationIsOff() {
        setPref("RequireAuthentication", false);

        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/", REMOTE, null)));
    }

    // ---- R-4: Pairing session is local only -------------------------------------------------

    @Test
    public void r4_remoteCannotCreatePairingSession() {
        assertEquals(FORBIDDEN, status(post("/auth/session", REMOTE, null, null)));
    }

    // ---- R-5: Pairing and status endpoints are open to remote devices -----------------------

    @Test
    public void r5_remoteStatusIsAllowedWithoutToken() {
        assertEquals(OK, status(get("/auth/status", REMOTE, null)));
    }

    @Test
    public void r5_remoteConnectIsReachableWithoutToken() {
        // No session is active, so the PIN is refused, but the request itself is not blocked.
        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"123456\"}")));
    }

    // ---- R-6: Static files need a token -----------------------------------------------------

    @Test
    public void r6_remoteStaticFileWithoutTokenIsUnauthorized() {
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, null)));
    }

    @Test
    public void r6_remoteStaticFileWithTokenIsAllowed() throws Exception {
        String token = pair(REMOTE);
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    // ---- R-7: Root shows the PIN form -------------------------------------------------------

    @Test
    public void r7_remoteRootWithoutTokenShowsPinForm() throws Exception {
        NanoHTTPD.Response response = get("/", REMOTE, null);
        assertEquals(UNAUTHORIZED, status(response));
        assertTrue(bodyText(response).contains("PIN"));
    }

    // ---- R-8: Other paths need a token ------------------------------------------------------

    @Test
    public void r8_remoteDataWithoutTokenIsUnauthorizedWithBearerChallenge() {
        NanoHTTPD.Response response = get("/data", REMOTE, null);
        assertEquals(UNAUTHORIZED, status(response));
        assertEquals("Bearer", response.getHeader("WWW-Authenticate"));
    }

    @Test
    public void r8_tokenMatchingNoPairedDeviceIsRejected() {
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, "0123456789abcdef0123456789abcdef")));
    }

    @Test
    public void t2_withNoPairedDevicesAnyRemoteBearerTokenIsRejected() {
        assertTrue(PairedDeviceStore.getInstance(context).list().isEmpty());
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, "anything")));
    }

    // ---- R-9: Valid token is accepted -------------------------------------------------------

    @Test
    public void r9_validBearerTokenIsAccepted() throws Exception {
        String token = pair(REMOTE);
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void r9_validSessionCookieIsAcceptedWhenNoBearerHeader() throws Exception {
        String token = pair(REMOTE);
        assertNotEquals(UNAUTHORIZED,
                status(send(NanoHTTPD.Method.GET, STATIC_FILE, REMOTE, null, token, null)));
    }

    @Test
    public void r9_bearerHeaderTakesPrecedenceOverCookie() throws Exception {
        String token = pair(REMOTE);
        assertEquals(UNAUTHORIZED,
                status(send(NanoHTTPD.Method.GET, STATIC_FILE, REMOTE, "wrong-token", token, null)));
    }

    // ---- P-5 to P-8: PIN rules --------------------------------------------------------------

    @Test
    public void p5_correctPinReturnsTokenAndCannotBeReused() throws Exception {
        String pin = startSession();

        String token = pairFrom(REMOTE, pin);
        assertNotNull("Correct PIN should return a token", token);
        assertNull("The same PIN must not be usable again", pairFrom(OTHER_REMOTE, pin));
    }

    @Test
    public void p6_wrongPinReturnsUnauthorized() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("000000") ? "111111" : "000000";

        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}")));
    }

    @Test
    public void p7_pinWithNoActiveSessionIsRejectedAsExpired() throws Exception {
        NanoHTTPD.Response response = post("/auth/connect", REMOTE, null, "{\"pin\":\"123456\"}");
        assertEquals(UNAUTHORIZED, status(response));
        assertTrue(bodyText(response).contains("Invalid or expired PIN"));
    }

    @Test
    public void p8_emptyPinReturnsBadRequest() {
        assertEquals(BAD_REQUEST, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"\"}")));
    }

    // ---- P-9, P-10: Lockout -----------------------------------------------------------------

    @Test
    public void p9_fiveFailedAttemptsLockOutThatAddressEvenWithTheCorrectPin() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}")));
        }

        assertNull("A locked-out address must not pair, even with the correct PIN",
                pairFrom(REMOTE, pin));
    }

    @Test
    public void p9_lockoutDoesNotAffectOtherAddresses() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        }

        assertNotNull("Another address should still be able to pair", pairFrom(OTHER_REMOTE, pin));
    }

    @Test
    public void p10_newSessionClearsFailedAttemptCounts() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        }

        String newPin = startSession();
        assertNotNull("After a new session the address may try again", pairFrom(REMOTE, newPin));
    }

    // ---- P-4: One PIN at a time -------------------------------------------------------------

    @Test
    public void p4_newSessionReplacesThePreviousPin() throws Exception {
        String first = startSession();
        String second = startSession();
        if (first.equals(second)) {
            return;  // a random collision; the rule still holds, but the test cannot show it
        }

        assertNull("The old PIN must no longer work", pairFrom(REMOTE, first));
        assertNotNull("The new PIN must work", pairFrom(REMOTE, second));
    }

    // ---- P-11: Status does not reveal the PIN -----------------------------------------------

    @Test
    public void p11_statusReportsSessionWithoutRevealingPin() throws Exception {
        String pin = startSession();

        NanoHTTPD.Response response = get("/auth/status", REMOTE, null);
        String text = bodyText(response);

        assertEquals(OK, status(response));
        assertTrue(new JSONObject(text).getBoolean("hasActiveSession"));
        assertFalse("Status must not contain the PIN", text.contains(pin));
    }

    // ---- P-12: Pairing works with authentication off ----------------------------------------

    @Test
    public void p12_pairingWorksWhenAuthenticationIsOff() throws Exception {
        setPref("RequireAuthentication", false);
        assertNotNull(pairFrom(REMOTE, startSession()));
    }

    // ---- T-1, T-4, T-6, T-7: Tokens ---------------------------------------------------------

    @Test
    public void t1_twoPairingsGiveTwoWorkingTokens() throws Exception {
        String tokenA = pair(REMOTE);
        String tokenB = pair(OTHER_REMOTE);

        assertNotEquals(tokenA, tokenB);
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, tokenA)));
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, OTHER_REMOTE, tokenB)));
    }

    @Test
    public void t4_logOutAllInvalidatesEveryToken() throws Exception {
        String tokenA = pair(REMOTE);
        String tokenB = pair(OTHER_REMOTE);

        PairedDeviceStore.getInstance(context).revokeAll();

        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, tokenA)));
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, OTHER_REMOTE, tokenB)));
    }

    @Test
    public void t7_removingOneDeviceInvalidatesOnlyItsToken() throws Exception {
        String tokenA = pair(REMOTE);
        String tokenB = pair(OTHER_REMOTE);
        String idA = PairedDeviceStore.getInstance(context).findBrowser(tokenA).id;
        assertNotNull(idA);

        PairedDeviceStore.getInstance(context).revoke(idA);

        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, tokenA)));
        assertNotEquals(UNAUTHORIZED, status(get(STATIC_FILE, OTHER_REMOTE, tokenB)));
    }

    @Test
    public void t6_pairingDoesNotChangeTheRemoteApiToken() throws Exception {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString("webApiAuthToken", "remote-api-login").commit();

        pair(REMOTE);

        assertEquals("remote-api-login",
                PreferenceManager.getDefaultSharedPreferences(context).getString("webApiAuthToken", null));
    }

    // ---- Network Data Source credentials (doc/NetworkDatasourcePairing.md) ------------------

    private PairedDeviceStore store() {
        return PairedDeviceStore.getInstance(context);
    }

    /** The Authorization value a paired Network Data Source would send. */
    private static String signed(String deviceId, byte[] key, String method, String path, long unixSeconds) {
        return RequestSigner.token(deviceId, key, method, path, null, unixSeconds, RequestSigner.newNonce());
    }

    private static long nowSeconds() {
        return System.currentTimeMillis() / 1000;
    }

    @Test
    public void d1_signedGetFromPairedDeviceIsAccepted() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        String token = signed(offer.device.id, offer.key, "GET", STATIC_FILE, nowSeconds());
        assertEquals(OK, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d2_signedPostIsRefusedBecauseTheSignatureDoesNotCoverBodies() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        String token = signed(offer.device.id, offer.key, "POST", "/data", nowSeconds());
        assertEquals(FORBIDDEN, status(post("/data", REMOTE, token, "{}")));
    }

    @Test
    public void d3_signatureMadeWithAnotherKeyIsRefused() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        byte[] wrongKey = RequestSigner.randomBytes(32);
        String token = signed(offer.device.id, wrongKey, "GET", STATIC_FILE, nowSeconds());
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d4_staleTimestampIsRefused() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        String token = signed(offer.device.id, offer.key, "GET", STATIC_FILE, nowSeconds() - 600);
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d5_replayedRequestIsRefused() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        String token = signed(offer.device.id, offer.key, "GET", STATIC_FILE, nowSeconds());
        assertEquals(OK, status(get(STATIC_FILE, REMOTE, token)));
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d6_unknownDeviceIsRefused() {
        byte[] key = RequestSigner.randomBytes(32);
        String token = signed("0123456789abcdef", key, "GET", STATIC_FILE, nowSeconds());
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d7_revokedDeviceIsRefused() {
        PairedDeviceStore.Offer offer = store().createActive("Tablet");
        String token = signed(offer.device.id, offer.key, "GET", STATIC_FILE, nowSeconds());
        store().revoke(offer.device.id);
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, token)));
    }

    @Test
    public void d8_pendingDeviceIsAcceptedOnItsFirstRequest() {
        PairedDeviceStore.Offer offer = store().createPending("Tablet");
        assertTrue(offer.device.isPending());
        String token = signed(offer.device.id, offer.key, "GET", STATIC_FILE, nowSeconds());

        assertEquals(OK, status(get(STATIC_FILE, REMOTE, token)));
        assertFalse(store().list().get(0).isPending());
    }

    @Test
    public void d9_browserTokenIsNotAcceptedAsDeviceCredential() throws Exception {
        String browserToken = pair(REMOTE);
        assertFalse(browserToken.contains("."));
        // A browser entry has no key, so a signed value built from its id is refused.
        String id = store().findBrowser(browserToken).id;
        String fake = signed(id, RequestSigner.randomBytes(32), "GET", STATIC_FILE, nowSeconds());
        assertEquals(UNAUTHORIZED, status(get(STATIC_FILE, REMOTE, fake)));
    }

    @Test
    public void d10_pinPairingForDeviceReturnsCredentialOnceAndCannotBeReused() throws Exception {
        String pin = startSession();
        String body = "{\"pin\":\"" + pin + "\",\"client\":\"device\",\"name\":\"Tablet\"}";

        NanoHTTPD.Response response = post("/auth/connect", REMOTE, null, body);
        assertEquals(OK, status(response));
        JSONObject json = new JSONObject(bodyText(response));
        assertFalse("A device gets a credential, not a browser token", json.has("token"));
        String id = json.getString("id");
        byte[] key = RequestSigner.unb64(json.getString("key"));
        assertEquals(32, key.length);

        String token = signed(id, key, "GET", STATIC_FILE, nowSeconds());
        assertEquals(OK, status(get(STATIC_FILE, REMOTE, token)));

        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, body)));
    }

    @Test
    public void d11_pinPairingForBrowserStillReturnsBrowserToken() throws Exception {
        String pin = startSession();
        NanoHTTPD.Response response = post("/auth/connect", REMOTE, null, "{\"pin\":\"" + pin + "\"}");
        assertEquals(OK, status(response));
        String token = new JSONObject(bodyText(response)).getString("token");
        assertEquals(32, token.length());
        assertNotNull(store().findBrowser(token));
    }

    @Test
    public void d12_everyResponseCarriesTheServerTime() {
        NanoHTTPD.Response response = get(STATIC_FILE, LOCAL, null);
        String time = response.getHeader("X-OSD-Time");
        assertNotNull(time);
        assertTrue(Math.abs(Long.parseLong(time) - nowSeconds()) < 60);
    }

    @Test
    public void d13_requireAuthenticationOffAllowsUnsignedRemoteRequests() {
        setPref("RequireAuthentication", false);
        assertEquals(OK, status(get(STATIC_FILE, REMOTE, null)));
    }
}
