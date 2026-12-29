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
 * Tests the access rules in doc/Authentication_Behaviour.md by sending requests through
 * SdWebServer.serve().  Every remote data request is signed with a paired device's key, as the
 * web page and the Network Data Source do.
 *
 * Requests that are refused are answered before any data handler runs, so no SdData or SdServer is
 * needed.  Allowed data requests may fail inside the handler (there is no data in these tests), so
 * they are checked for "not 401" rather than for a particular body.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SdWebServerAuthTest {

    private static final String LOCAL = "127.0.0.1";
    private static final String REMOTE = "192.168.1.50";
    private static final String OTHER_REMOTE = "192.168.1.51";
    private static final String PAGE = "/js/osd_auth.js";

    private static final int OK = NanoHTTPD.Response.Status.OK.getRequestStatus();
    private static final int BAD_REQUEST = NanoHTTPD.Response.Status.BAD_REQUEST.getRequestStatus();
    private static final int UNAUTHORIZED = NanoHTTPD.Response.Status.UNAUTHORIZED.getRequestStatus();
    private static final int FORBIDDEN = NanoHTTPD.Response.Status.FORBIDDEN.getRequestStatus();

    private Context context;
    private SdWebServer server;

    /** A paired device: its id and key, as the page or the Network Data Source holds them. */
    private static final class Credential {
        final String id;
        final byte[] key;

        Credential(String id, byte[] key) {
            this.id = id;
            this.key = key;
        }

        /** The Authorization value for one request, signed now. */
        String header(String method, String path) {
            return signed(this, method, path, null, nowSeconds());
        }
    }

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
        setPref("RequireAuthentication", true);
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

    private PairedDeviceStore store() {
        return PairedDeviceStore.getInstance(context);
    }

    private NanoHTTPD.Response send(NanoHTTPD.Method method, String uri, String query, String remoteAddr,
                                    String authorization, String body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("remote-addr", remoteAddr);
        if (authorization != null) headers.put("authorization", authorization);
        Map<String, String> parms = new HashMap<>();

        NanoHTTPD.IHTTPSession session = new NanoHTTPD.IHTTPSession() {
            @Override public void execute() { }
            @Override public Map<String, String> getParms() { return parms; }
            @Override public Map<String, String> getHeaders() { return headers; }
            @Override public String getUri() { return uri; }
            @Override public String getQueryParameterString() { return query; }
            @Override public NanoHTTPD.Method getMethod() { return method; }
            @Override public InputStream getInputStream() { return null; }
            @Override public NanoHTTPD.CookieHandler getCookies() { return null; }
            @Override public void parseBody(Map<String, String> files) {
                if (body != null) files.put("postData", body);
            }
        };
        return server.serve(session);
    }

    private NanoHTTPD.Response get(String uri, String remoteAddr, String authorization) {
        return send(NanoHTTPD.Method.GET, uri, null, remoteAddr, authorization, null);
    }

    private NanoHTTPD.Response post(String uri, String remoteAddr, String authorization, String body) {
        return send(NanoHTTPD.Method.POST, uri, null, remoteAddr, authorization, body);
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

    private static long nowSeconds() {
        return System.currentTimeMillis() / 1000;
    }

    private static String signed(Credential c, String method, String path, String query, long unixSeconds) {
        return "Bearer " + RequestSigner.token(c.id, c.key, method, path, query, unixSeconds,
                RequestSigner.newNonce());
    }

    /** Start a pairing session from the host (localhost) and return its PIN. */
    private String startSession() throws Exception {
        NanoHTTPD.Response response = post("/auth/session", LOCAL, null, null);
        assertEquals(OK, status(response));
        return new JSONObject(bodyText(response)).getString("pin");
    }

    /** Pair a device from a remote address with the given PIN, as the page or the Network Data Source does. */
    private JSONObject pairRaw(String remoteAddr, String pin, String name) throws Exception {
        String body = name == null ? "{\"pin\":\"" + pin + "\"}"
                : "{\"pin\":\"" + pin + "\",\"name\":\"" + name + "\"}";
        NanoHTTPD.Response response = post("/auth/connect", remoteAddr, null, body);
        assertEquals(OK, status(response));
        return new JSONObject(bodyText(response));
    }

    /** Start a session and pair one device with it. */
    private Credential pair(String remoteAddr) throws Exception {
        JSONObject json = pairRaw(remoteAddr, startSession(), null);
        return new Credential(json.getString("id"), RequestSigner.unb64(json.getString("key")));
    }

    // ---- R-1: there is no Enable Remote Access switch any more ---------------------------------

    @Test
    public void r1_aStoredEnableRemoteAccessFalseFromAnEarlierBuildIsIgnored() throws Exception {
        Credential c = pair(REMOTE);
        setPref("EnableRemoteAccess", false);

        assertNotEquals(FORBIDDEN, status(get("/", REMOTE, null)));
        assertNotEquals(FORBIDDEN, status(get("/auth/status", REMOTE, null)));
        assertNotEquals(FORBIDDEN, status(get("/data", REMOTE, c.header("GET", "/data"))));
        assertNotEquals(UNAUTHORIZED, status(get("/data", REMOTE, c.header("GET", "/data"))));
    }

    // ---- R-2, R-3, R-4, R-5 -----------------------------------------------------------------

    @Test
    public void r2_localRequestsNeedNoCredential() {
        assertNotEquals(UNAUTHORIZED, status(get("/data", LOCAL, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/settings", LOCAL, null)));
    }

    @Test
    public void r3_remoteRequestsNeedNoCredentialWhenAuthenticationIsOff() {
        setPref("RequireAuthentication", false);
        assertNotEquals(UNAUTHORIZED, status(get("/data", REMOTE, null)));
    }

    @Test
    public void r4_remoteCannotCreatePairingSession() {
        assertEquals(FORBIDDEN, status(post("/auth/session", REMOTE, null, null)));
    }

    @Test
    public void r5_remoteStatusNeedsNoCredential() {
        assertEquals(OK, status(get("/auth/status", REMOTE, null)));
    }

    // ---- The page: served without a credential, its data is not ----------------------------

    @Test
    public void page_isServedToRemoteBrowsersWithoutACredential() {
        assertNotEquals(UNAUTHORIZED, status(get("/", REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/index.html", REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/logfiles.html", REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get(PAGE, REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/js/osd_main.js", REMOTE, null)));
        assertNotEquals(UNAUTHORIZED, status(get("/css/osd.css", REMOTE, null)));
    }

    @Test
    public void page_dataEndpointsRefuseRemoteRequestsWithoutACredential() {
        for (String uri : new String[] {"/data", "/settings", "/spectrum", "/logs", "/logs/x.csv", "/acceptalarm"}) {
            NanoHTTPD.Response response = get(uri, REMOTE, null);
            assertEquals(uri, UNAUTHORIZED, status(response));
            assertEquals(uri, "Bearer", response.getHeader("WWW-Authenticate"));
        }
    }

    @Test
    public void page_oldBearerTokenFormIsNotACredential() {
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, "Bearer 0123456789abcdef0123456789abcdef")));
    }

    // ---- PIN pairing ------------------------------------------------------------------------

    @Test
    public void pin_pairingReturnsIdAndKeyAndNoToken() throws Exception {
        String pin = startSession();
        NanoHTTPD.Response response = post("/auth/connect", REMOTE, null, "{\"pin\":\"" + pin + "\"}");
        assertEquals(OK, status(response));
        JSONObject json = new JSONObject(bodyText(response));
        assertTrue(json.has("id"));
        assertFalse("No bearer token is issued", json.has("token"));
        assertEquals(32, RequestSigner.unb64(json.getString("key")).length);
        assertNull("No session cookie is set", response.getHeader("Set-Cookie"));
    }

    @Test
    public void pin_pairedDeviceSignsDataRequests() throws Exception {
        Credential c = pair(REMOTE);
        assertNotEquals(UNAUTHORIZED, status(get("/data", REMOTE, c.header("GET", "/data"))));
    }

    @Test
    public void pin_pinCannotBeUsedTwice() throws Exception {
        String pin = startSession();
        assertEquals(OK, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + pin + "\"}")));
        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + pin + "\"}")));
    }

    @Test
    public void pin_wrongPinIsRefused() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("111111") ? "222222" : "111111";
        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}")));
    }

    @Test
    public void pin_pinWithNoActiveSessionIsRefused() {
        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"123456\"}")));
    }

    @Test
    public void pin_emptyPinIsBadRequest() {
        assertEquals(BAD_REQUEST, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"\"}")));
    }

    @Test
    public void pin_fiveWrongAttemptsLockOutThatAddressEvenWithTheRightPin() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("111111") ? "222222" : "111111";
        for (int i = 0; i < 5; i++) {
            post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        }
        assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + pin + "\"}")));
    }

    @Test
    public void pin_lockoutDoesNotAffectOtherAddresses() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("111111") ? "222222" : "111111";
        for (int i = 0; i < 5; i++) {
            post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        }
        assertEquals(OK, status(post("/auth/connect", OTHER_REMOTE, null, "{\"pin\":\"" + pin + "\"}")));
    }

    @Test
    public void pin_newSessionReplacesThePreviousPin() throws Exception {
        String first = startSession();
        String second = startSession();
        if (!first.equals(second)) {
            assertEquals(UNAUTHORIZED, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + first + "\"}")));
        }
        assertEquals(OK, status(post("/auth/connect", REMOTE, null, "{\"pin\":\"" + second + "\"}")));
    }

    @Test
    public void pin_statusDoesNotRevealThePin() throws Exception {
        String pin = startSession();
        NanoHTTPD.Response response = get("/auth/status", REMOTE, null);
        String text = bodyText(response);
        assertTrue(new JSONObject(text).getBoolean("hasActiveSession"));
        assertFalse("Status must not contain the PIN", text.contains(pin));
    }

    @Test
    public void pin_pairingWorksWhenAuthenticationIsOff() throws Exception {
        setPref("RequireAuthentication", false);
        assertNotNull(pairRaw(REMOTE, startSession(), null).getString("id"));
    }

    @Test
    public void pin_deviceNameIsStored() throws Exception {
        pairRaw(REMOTE, startSession(), "Tablet");
        assertEquals("Tablet", store().list().get(0).name);
    }

    @Test
    public void pin_browserWithoutANameIsNamedByItsAddress() throws Exception {
        pair(REMOTE);
        assertEquals("Web browser " + REMOTE, store().list().get(0).name);
    }

    private static String errorCode(NanoHTTPD.Response response) throws Exception {
        return new JSONObject(bodyText(response)).getString("code");
    }

    @Test
    public void pin_anExpiredPinAndAWrongPinAreToldApart() throws Exception {
        NanoHTTPD.Response noSession = post("/auth/connect", REMOTE, null, "{\"pin\":\"123456\"}");
        assertEquals(UNAUTHORIZED, status(noSession));
        assertEquals("pin_expired", errorCode(noSession));

        String pin = startSession();
        String wrong = pin.equals("111111") ? "222222" : "111111";
        NanoHTTPD.Response wrongPin = post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        assertEquals(UNAUTHORIZED, status(wrongPin));
        assertEquals("wrong_pin", errorCode(wrongPin));
    }

    @Test
    public void pin_aLockedOutAddressIsToldToWait() throws Exception {
        String pin = startSession();
        String wrong = pin.equals("111111") ? "222222" : "111111";
        for (int i = 0; i < 5; i++) {
            post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        }
        NanoHTTPD.Response locked = post("/auth/connect", REMOTE, null, "{\"pin\":\"" + wrong + "\"}");
        assertEquals(UNAUTHORIZED, status(locked));
        assertEquals("locked_out", errorCode(locked));
    }

    @Test
    public void pin_aPinLastsThreeMinutes() throws Exception {
        NanoHTTPD.Response response = post("/auth/session", LOCAL, null, null);
        assertEquals(180, new JSONObject(bodyText(response)).getLong("expiresIn"));
    }

    @Test
    public void pin_deviceNameIsCleaned() throws Exception {
        pairRaw(REMOTE, startSession(), "  Anna's   tablet\\u0007 ");
        assertEquals("Anna's tablet", store().list().get(0).name);
    }

    // ---- Signed device credentials ----------------------------------------------------------

    @Test
    public void d1_signedGetIsAccepted() throws Exception {
        Credential c = pair(REMOTE);
        assertEquals(OK, status(get("/data", REMOTE, c.header("GET", "/data"))));
    }

    @Test
    public void d2_signedPostIsRefusedBecauseTheSignatureDoesNotCoverBodies() throws Exception {
        Credential c = pair(REMOTE);
        assertEquals(FORBIDDEN, status(post("/data", REMOTE, c.header("POST", "/data"), "{}")));
    }

    @Test
    public void d3_signatureMadeWithAnotherKeyIsRefused() throws Exception {
        Credential c = pair(REMOTE);
        Credential wrong = new Credential(c.id, RequestSigner.randomBytes(32));
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, wrong.header("GET", "/data"))));
    }

    @Test
    public void d4_staleTimestampIsRefused() throws Exception {
        Credential c = pair(REMOTE);
        String stale = signed(c, "GET", "/data", null, nowSeconds() - 600);
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, stale)));
    }

    @Test
    public void d5_replayedRequestIsRefused() throws Exception {
        Credential c = pair(REMOTE);
        String once = c.header("GET", "/data");
        assertEquals(OK, status(get("/data", REMOTE, once)));
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, once)));
    }

    @Test
    public void d6_unknownDeviceIsRefused() {
        Credential unknown = new Credential("0123456789abcdef", RequestSigner.randomBytes(32));
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, unknown.header("GET", "/data"))));
    }

    @Test
    public void d7_revokedDeviceIsRefused() throws Exception {
        Credential c = pair(REMOTE);
        String header = c.header("GET", "/data");
        store().revoke(c.id);
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, header)));
    }

    @Test
    public void d8_pendingQrDeviceIsAcceptedOnItsFirstRequest() throws Exception {
        PairedDeviceStore.Offer offer = store().createPending("Tablet");
        Credential c = new Credential(offer.device.id, offer.key);
        assertTrue(store().list().get(0).isPending());

        assertEquals(OK, status(get("/data", REMOTE, c.header("GET", "/data"))));
        assertFalse(store().list().get(0).isPending());
    }

    @Test
    public void d9_queryStringIsPartOfTheSignature() throws Exception {
        // The page adds a cache-busting query (_=...) to /data.  It must be signed as sent.
        Credential c = pair(REMOTE);
        String header = signed(c, "GET", "/data", "_=1700000000000", nowSeconds());
        NanoHTTPD.Response accepted = send(NanoHTTPD.Method.GET, "/data", "_=1700000000000", REMOTE, header, null);
        assertEquals(OK, status(accepted));

        String header2 = signed(c, "GET", "/data", "_=1", nowSeconds());
        assertEquals(UNAUTHORIZED, status(send(NanoHTTPD.Method.GET, "/data", "_=2", REMOTE, header2, null)));
    }

    @Test
    public void d10_pathIsCheckedAfterDecoding() throws Exception {
        Credential c = pair(REMOTE);
        String header = c.header("GET", "/logs/Data log.csv");
        assertNotEquals(UNAUTHORIZED, status(get("/logs/Data log.csv", REMOTE, header)));
        assertEquals(UNAUTHORIZED, status(get("/logs/Other.csv", REMOTE, header)));
    }

    @Test
    public void d11_everyResponseCarriesTheServerTime() {
        String time = get(PAGE, LOCAL, null).getHeader("X-OSD-Time");
        assertNotNull(time);
        assertTrue(Math.abs(Long.parseLong(time) - nowSeconds()) < 60);
    }

    @Test
    public void d12_twoDevicesBothWork() throws Exception {
        Credential a = pair(REMOTE);
        Credential b = pair(OTHER_REMOTE);
        assertNotEquals(a.id, b.id);
        assertNotEquals(UNAUTHORIZED, status(get("/data", REMOTE, a.header("GET", "/data"))));
        assertNotEquals(UNAUTHORIZED, status(get("/data", OTHER_REMOTE, b.header("GET", "/data"))));
    }

    @Test
    public void d13_removingOneDeviceLeavesTheOtherWorking() throws Exception {
        Credential a = pair(REMOTE);
        Credential b = pair(OTHER_REMOTE);
        String headerA = a.header("GET", "/data");
        String headerB = b.header("GET", "/data");
        store().revoke(a.id);
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, headerA)));
        assertNotEquals(UNAUTHORIZED, status(get("/data", OTHER_REMOTE, headerB)));
    }

    @Test
    public void d14_logOutAllRefusesEveryDevice() throws Exception {
        Credential a = pair(REMOTE);
        Credential b = pair(OTHER_REMOTE);
        String headerA = a.header("GET", "/data");
        String headerB = b.header("GET", "/data");
        store().revokeAll();
        assertEquals(UNAUTHORIZED, status(get("/data", REMOTE, headerA)));
        assertEquals(UNAUTHORIZED, status(get("/data", OTHER_REMOTE, headerB)));
    }

    @Test
    public void d15_pairingDoesNotChangeTheRemoteApiToken() throws Exception {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString("webApiAuthToken", "remote-api-login").commit();
        pair(REMOTE);
        assertEquals("remote-api-login",
                PreferenceManager.getDefaultSharedPreferences(context).getString("webApiAuthToken", null));
    }
}
