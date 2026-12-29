package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.text.format.DateUtils;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import uk.org.openseizuredetector.R;

/**
 * Transmitting phone: lists the paired phones and lets the user remove one (or all of them).
 * A removed phone is refused on its next request.
 *
 * The context must be an Activity context (it is used to show dialogs).
 */
public final class PairedDevicesDialog {
    private PairedDevicesDialog() {
    }

    public static void show(final Context ctx) {
        final PairedDeviceStore store = PairedDeviceStore.getInstance(ctx);
        final List<PairedDeviceStore.Device> devices = store.list();
        if (devices.isEmpty()) {
            new MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.pair_devices_title)
                    .setMessage(R.string.pair_devices_none)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[devices.size()];
        for (int i = 0; i < labels.length; i++) {
            PairedDeviceStore.Device d = devices.get(i);
            String state;
            if (d.isPending()) {
                state = ctx.getString(R.string.pair_state_pending);
            } else if (d.lastSeen == 0) {
                state = ctx.getString(R.string.pair_state_never_seen);
            } else {
                state = ctx.getString(R.string.pair_state_last_seen,
                        DateUtils.getRelativeTimeSpanString(d.lastSeen, System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS));
            }
            labels[i] = d.name + "\n" + state;
        }
        new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.pair_devices_title)
                .setItems(labels, (dialog, which) -> confirmRevoke(ctx, store, devices.get(which)))
                .setNeutralButton(R.string.pair_revoke_all, (dialog, which) ->
                        new MaterialAlertDialogBuilder(ctx)
                                .setMessage(R.string.pair_revoke_all_confirm)
                                .setPositiveButton(R.string.pair_revoke, (d, w) -> store.revokeAll())
                                .setNegativeButton(android.R.string.cancel, null)
                                .show())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void confirmRevoke(Context ctx, PairedDeviceStore store, PairedDeviceStore.Device d) {
        new MaterialAlertDialogBuilder(ctx)
                .setMessage(ctx.getString(R.string.pair_revoke_confirm, d.name))
                .setPositiveButton(R.string.pair_revoke, (dialog, which) -> store.revoke(d.id))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
