package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.URL;

/**
 * The Network Data Source's stored credential: QR pairing and PIN pairing both save it the same
 * way, and the header it produces must be accepted by the host's verifier.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ClientCredentialStoreTest {

    private ClientCredentialStore client;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        context.getSharedPreferences(ClientCredentialStore.PREFS_FILE, Context.MODE_PRIVATE)
                .edit().clear().commit();
        client = new ClientCredentialStore(
                context.getSharedPreferences(ClientCredentialStore.PREFS_FILE, Context.MODE_PRIVATE),
                new FakeSecretCipher());
    }

    @Test
    public void unpairedPhoneSendsNoHeader() throws Exception {
        assertFalse(client.hasCredential());
        assertNull(client.authorizationHeader("GET", new URL("http://192.168.1.10:8080/data")));
    }

    @Test
    public void savedCredentialProducesHeaderTheHostAccepts() throws Exception {
        byte[] key = RequestSigner.randomBytes(PairingPayload.KEY_BYTES);
        String id = "0123456789abcdef";
        client.saveCredential("192.168.1.10", id, key, "Host");

        assertTrue(client.hasCredential());
        assertEquals("Host", client.getServerName());

        URL url = new URL("http://192.168.1.10:8080/data");
        String header = client.authorizationHeader("GET", url);
        assertTrue(header.startsWith("Bearer " + id + "."));

        RequestVerifier verifier = new RequestVerifier(deviceId -> id.equals(deviceId) ? key : null,
                RequestVerifier.DEFAULT_WINDOW_SECONDS, System::currentTimeMillis);
        String token = header.substring("Bearer ".length());
        assertTrue(verifier.verify("GET", "/data", null, token).ok());
    }

    @Test
    public void qrAndPinPairingGiveTheSameStoredCredential() throws Exception {
        byte[] key = RequestSigner.randomBytes(PairingPayload.KEY_BYTES);
        PairingPayload payload = new PairingPayload("192.168.1.10", 8080, "fedcba9876543210", key, "Phone");

        client.save(payload);
        String fromQr = client.authorizationHeader("GET", new URL("http://192.168.1.10:8080/data"));
        assertTrue(fromQr.startsWith("Bearer fedcba9876543210."));

        client.saveCredential("192.168.1.10", "fedcba9876543210", key, "");
        String fromPin = client.authorizationHeader("GET", new URL("http://192.168.1.10:8080/data"));
        assertTrue(fromPin.startsWith("Bearer fedcba9876543210."));
        assertEquals("", client.getServerName());
    }

    @Test
    public void newCredentialReplacesTheOldOne() throws Exception {
        client.saveCredential("192.168.1.10", "aaaaaaaaaaaaaaaa", RequestSigner.randomBytes(32), "A");
        client.saveCredential("192.168.1.11", "bbbbbbbbbbbbbbbb", RequestSigner.randomBytes(32), "B");

        String header = client.authorizationHeader("GET", new URL("http://192.168.1.11:8080/data"));
        assertTrue(header.startsWith("Bearer bbbbbbbbbbbbbbbb."));
        assertEquals("B", client.getServerName());
    }

    @Test
    public void clearRemovesTheCredential() throws Exception {
        client.saveCredential("192.168.1.10", "0123456789abcdef", RequestSigner.randomBytes(32), "Host");
        client.clear();
        assertFalse(client.hasCredential());
        assertNull(client.authorizationHeader("GET", new URL("http://192.168.1.10:8080/data")));
    }
}
