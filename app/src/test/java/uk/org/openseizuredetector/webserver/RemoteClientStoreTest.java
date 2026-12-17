package uk.org.openseizuredetector.webserver;

import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.*;

/**
 * Tests the token rules in doc/Authentication_Behaviour.md (section 5, T-1 to T-7).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RemoteClientStoreTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
    }

    @Test
    public void t2_emptyStoreRejectsEveryToken() {
        assertFalse(RemoteClientStore.isValidToken(context, "anything"));
        assertFalse(RemoteClientStore.isValidToken(context, ""));
        assertFalse(RemoteClientStore.isValidToken(context, null));
    }

    @Test
    public void t2_addedTokenIsValid() {
        RemoteClientStore.addClient(context, "token-a", "192.168.1.50");
        assertTrue(RemoteClientStore.isValidToken(context, "token-a"));
        assertFalse(RemoteClientStore.isValidToken(context, "token-b"));
    }

    @Test
    public void t2_clientRecordHoldsIdTokenLabelAndCreationTime() {
        long before = System.currentTimeMillis();
        String id = RemoteClientStore.addClient(context, "token-a", "192.168.1.50");

        List<RemoteClientStore.Client> clients = RemoteClientStore.getClients(context);
        assertEquals(1, clients.size());
        RemoteClientStore.Client client = clients.get(0);
        assertEquals(id, client.id);
        assertEquals("token-a", client.token);
        assertEquals("192.168.1.50", client.label);
        assertTrue(client.createdAt >= before);
        assertTrue(client.createdAt <= System.currentTimeMillis());
    }

    @Test
    public void t1_eachPairingGetsItsOwnToken() {
        String id1 = RemoteClientStore.addClient(context, "token-a", "192.168.1.50");
        String id2 = RemoteClientStore.addClient(context, "token-b", "192.168.1.51");

        assertNotEquals(id1, id2);
        assertEquals(2, RemoteClientStore.getClients(context).size());
        assertTrue(RemoteClientStore.isValidToken(context, "token-a"));
        assertTrue(RemoteClientStore.isValidToken(context, "token-b"));
    }

    @Test
    public void t7_removingOneClientLeavesOthersValid() {
        String id1 = RemoteClientStore.addClient(context, "token-a", "192.168.1.50");
        RemoteClientStore.addClient(context, "token-b", "192.168.1.51");

        RemoteClientStore.removeClient(context, id1);

        assertFalse(RemoteClientStore.isValidToken(context, "token-a"));
        assertTrue(RemoteClientStore.isValidToken(context, "token-b"));
        assertEquals(1, RemoteClientStore.getClients(context).size());
    }

    @Test
    public void t4_clearAllRemovesEveryToken() {
        RemoteClientStore.addClient(context, "token-a", "192.168.1.50");
        RemoteClientStore.addClient(context, "token-b", "192.168.1.51");

        RemoteClientStore.clearAll(context);

        assertFalse(RemoteClientStore.isValidToken(context, "token-a"));
        assertFalse(RemoteClientStore.isValidToken(context, "token-b"));
        assertTrue(RemoteClientStore.getClients(context).isEmpty());
    }

    @Test
    public void t3_clientRecordsHaveNoExpiry() throws Exception {
        RemoteClientStore.addClient(context, "token-a", "192.168.1.50");

        String json = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(RemoteClientStore.PREF_KEY, null);
        assertNotNull(json);
        assertFalse("Tokens must not carry an expiry", json.contains("expir"));
    }

    @Test
    public void t6_storeDoesNotUseTheRemoteApiTokenKey() {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString("webApiAuthToken", "remote-api-login").commit();

        RemoteClientStore.addClient(context, "token-a", "192.168.1.50");
        RemoteClientStore.clearAll(context);

        assertEquals("remote-api-login",
                PreferenceManager.getDefaultSharedPreferences(context).getString("webApiAuthToken", null));
    }
}
