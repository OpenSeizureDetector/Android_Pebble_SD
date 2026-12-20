package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests the rules for remote credentials in doc/Authentication_Behaviour.md (section 5) and
 * the device rules in doc/NetworkDatasourcePairing.md.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PairedDeviceStoreTest {

    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private SharedPreferences prefs;
    private PairedDeviceStore store;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences(PairedDeviceStore.PREFS_FILE, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        clock.set(1_000_000L);
        store = new PairedDeviceStore(prefs, new FakeSecretCipher(), clock::get);
    }

    @Test
    public void emptyStoreRejectsEveryBrowserTokenAndHasNoKeys() {
        assertNull(store.findBrowser("anything"));
        assertNull(store.findBrowser(""));
        assertNull(store.findBrowser(null));
        assertNull(store.getKey("0123456789abcdef"));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void browserTokenIsAcceptedOnlyWhileItsEntryExists() {
        String token = store.addBrowser("Web browser 192.168.1.50");
        assertEquals(32, token.length());
        assertTrue(token.matches("[0-9a-f]{32}"));

        PairedDeviceStore.Device d = store.findBrowser(token);
        assertNotNull(d);
        assertTrue(d.isBrowser());
        assertNull(store.findBrowser(token.substring(1) + "0"));

        store.revoke(d.id);
        assertNull(store.findBrowser(token));
    }

    @Test
    public void browserTokenIsNotStoredInPlainText() {
        String token = store.addBrowser("Web browser");
        assertFalse(prefs.getString(PairedDeviceStore.KEY_DEVICES, "").contains(token));
    }

    @Test
    public void twoBrowsersGetDifferentTokensAndBothWork() {
        String a = store.addBrowser("A");
        String b = store.addBrowser("B");
        assertFalse(a.equals(b));
        assertNotNull(store.findBrowser(a));
        assertNotNull(store.findBrowser(b));
    }

    @Test
    public void browserEntriesAreNeverReturnedAsSigningKeys() {
        store.addBrowser("Web browser");
        String browserId = store.list().get(0).id;
        assertNull(store.getKey(browserId));
    }

    @Test
    public void pendingDeviceBecomesActiveOnFirstUse() {
        PairedDeviceStore.Offer offer = store.createPending("Anna's phone");
        String id = offer.device.id;
        assertTrue(offer.device.isPending());
        assertEquals(PairedDeviceStore.KIND_DEVICE, offer.device.kind);
        assertFalse(store.hasActiveDevices());
        assertArrayEquals(offer.key, store.getKey(id));

        store.markUsed(id);
        assertTrue(store.hasActiveDevices());
        assertFalse(store.list().get(0).isPending());
    }

    @Test
    public void unusedPendingDeviceExpires() {
        PairedDeviceStore.Offer offer = store.createPending("Anna's phone");
        clock.addAndGet(PairedDeviceStore.PENDING_LIFETIME_MS + 1000);
        assertNull(store.getKey(offer.device.id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void pinPairedDeviceIsActiveAtOnce() {
        PairedDeviceStore.Offer offer = store.createActive("Tablet");
        assertFalse(offer.device.isPending());
        assertArrayEquals(offer.key, store.getKey(offer.device.id));
        assertTrue(store.hasActiveDevices());
    }

    @Test
    public void deviceKeyIsNotStoredInPlainText() {
        PairedDeviceStore.Offer offer = store.createActive("Tablet");
        String stored = prefs.getString(PairedDeviceStore.KEY_DEVICES, "");
        assertFalse(stored.contains(RequestSigner.b64(offer.key)));
    }

    @Test
    public void revokeRemovesOnlyThatEntry() {
        String tokenA = store.addBrowser("A");
        String tokenB = store.addBrowser("B");
        PairedDeviceStore.Offer device = store.createActive("Tablet");

        PairedDeviceStore.Device a = store.findBrowser(tokenA);
        store.revoke(a.id);

        assertNull(store.findBrowser(tokenA));
        assertNotNull(store.findBrowser(tokenB));
        assertArrayEquals(device.key, store.getKey(device.device.id));
    }

    @Test
    public void revokeAllRemovesBrowsersAndDevices() {
        String token = store.addBrowser("A");
        PairedDeviceStore.Offer device = store.createActive("Tablet");

        store.revokeAll();

        assertNull(store.findBrowser(token));
        assertNull(store.getKey(device.device.id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void legacyBrowserTokensAreImportedAsHashes() throws Exception {
        JSONArray legacy = new JSONArray();
        legacy.put(new JSONObject()
                .put("id", "legacy-1")
                .put("token", "0123456789abcdef0123456789abcdef")
                .put("label", "192.168.1.9")
                .put("createdAt", 5000L));

        store.importLegacyClients(legacy);

        PairedDeviceStore.Device d = store.findBrowser("0123456789abcdef0123456789abcdef");
        assertNotNull(d);
        assertEquals("legacy-1", d.id);
        assertEquals("192.168.1.9", d.name);
        assertFalse(prefs.getString(PairedDeviceStore.KEY_DEVICES, "")
                .contains("0123456789abcdef0123456789abcdef"));
    }

    @Test
    public void deviceAndBrowserListsAreKeptApart() {
        store.addBrowser("A");
        store.createActive("Tablet");
        List<PairedDeviceStore.Device> all = store.list();
        assertEquals(2, all.size());
        int browsers = 0;
        for (PairedDeviceStore.Device d : all) if (d.isBrowser()) browsers++;
        assertEquals(1, browsers);
    }
}
