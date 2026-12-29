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

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests the rules for paired devices in doc/Authentication_Behaviour.md (section 6) and the
 * device rules in doc/NetworkDatasourcePairing.md.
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
    public void emptyStoreHasNoDevicesAndNoKeys() {
        assertTrue(store.list().isEmpty());
        assertFalse(store.hasActiveDevices());
        assertNull(store.getKey("0123456789abcdef"));
        assertNull(store.getKey(null));
    }

    @Test
    public void pendingDeviceBecomesActiveOnFirstUse() {
        PairedDeviceStore.Offer offer = store.createPending("Anna's phone");
        String id = offer.device.id;
        assertTrue(offer.device.isPending());
        assertFalse(store.hasActiveDevices());
        assertArrayEquals(offer.key, store.getKey(id));

        store.markUsed(id);
        assertTrue(store.hasActiveDevices());
        assertFalse(store.list().get(0).isPending());
    }

    @Test
    public void markUsedSaysWhenItCompletedAPairing() {
        PairedDeviceStore.Offer pending = store.createPending("Anna's phone");
        PairedDeviceStore.Offer active = store.createActive("Tablet");

        PairedDeviceStore.Device justPaired = store.markUsed(pending.device.id);
        assertNotNull(justPaired);
        assertEquals("Anna's phone", justPaired.name);

        // later requests, and devices that were active from the start, do not report again
        assertNull(store.markUsed(pending.device.id));
        assertNull(store.markUsed(active.device.id));
        assertNull(store.markUsed("0000000000000000"));
    }

    @Test
    public void unusedPendingDeviceExpires() {
        PairedDeviceStore.Offer offer = store.createPending("Anna's phone");
        clock.addAndGet(PairedDeviceStore.PENDING_LIFETIME_MS + 1000);
        assertNull(store.getKey(offer.device.id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void activeDeviceIsActiveAtOnce() {
        PairedDeviceStore.Offer offer = store.createActive("Tablet");
        assertFalse(offer.device.isPending());
        assertArrayEquals(offer.key, store.getKey(offer.device.id));
        assertTrue(store.hasActiveDevices());
    }

    @Test
    public void keyIsNotStoredInPlainText() {
        PairedDeviceStore.Offer offer = store.createActive("Tablet");
        String stored = prefs.getString(PairedDeviceStore.KEY_DEVICES, "");
        assertFalse(stored.contains(RequestSigner.b64(offer.key)));
    }

    @Test
    public void revokeRemovesOnlyThatDevice() {
        PairedDeviceStore.Offer a = store.createActive("A");
        PairedDeviceStore.Offer b = store.createActive("B");

        assertTrue(store.revoke(a.device.id));

        assertNull(store.getKey(a.device.id));
        assertArrayEquals(b.key, store.getKey(b.device.id));
        assertEquals(1, store.list().size());
    }

    @Test
    public void revokeAllRemovesEveryDevice() {
        PairedDeviceStore.Offer a = store.createActive("A");
        PairedDeviceStore.Offer b = store.createActive("B");

        store.revokeAll();

        assertNull(store.getKey(a.device.id));
        assertNull(store.getKey(b.device.id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void revokingAnUnknownDeviceChangesNothing() {
        store.createActive("A");
        assertFalse(store.revoke("ffffffffffffffff"));
        assertEquals(1, store.list().size());
    }

    @Test
    public void nameIsTrimmedAndLimited() {
        PairedDeviceStore.Offer blank = store.createActive("   ");
        assertEquals("Device", blank.device.name);

        String long200 = new String(new char[200]).replace('\0', 'x');
        PairedDeviceStore.Offer longName = store.createActive(long200);
        assertEquals(PairingPayload.MAX_NAME_LENGTH, longName.device.name.length());
    }

    @Test
    public void idsAreSixteenHexCharacters() {
        String id = store.createActive("A").device.id;
        assertTrue(id.matches("[0-9a-f]{16}"));
    }
}
