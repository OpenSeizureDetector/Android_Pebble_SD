package uk.org.openseizuredetector.pairing;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.activity.main.ConnectActivity;
import uk.org.openseizuredetector.data.logging.Log;

/**
 * "Add a remote device" (transmitting phone): asks how the other device should pair, then starts
 * that route.  Used by the Remote Access settings and by the main menu, so that both offer the
 * same two choices, as buttons:
 * <ul>
 *   <li>a QR code, which another phone running OSD scans with its camera;</li>
 *   <li>a 6-digit PIN, which is typed into a web browser or into a phone that cannot scan.</li>
 * </ul>
 * The context must be an Activity context (it is used to show dialogs).
 */
public final class AddRemoteDeviceDialog {
    private static final String TAG = "AddRemoteDeviceDialog";

    private AddRemoteDeviceDialog() {
    }

    public static void show(final Context ctx) {
        View view = LayoutInflater.from(ctx).inflate(R.layout.dialog_add_remote_device, null);
        final AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.remote_add_device_title)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        view.findViewById(R.id.btn_add_qr).setOnClickListener(v -> {
            dialog.dismiss();
            PairDeviceDialog.show(ctx);
        });
        view.findViewById(R.id.btn_add_pin).setOnClickListener(v -> {
            dialog.dismiss();
            showPin(ctx);
        });
        dialog.show();
    }

    private static void showPin(Context ctx) {
        try {
            Intent intent = new Intent(ctx, ConnectActivity.class);
            if (!isActivityContext(ctx)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (RuntimeException e) {
            Log.e(TAG, "showPin(): could not start ConnectActivity: " + e);
            Toast.makeText(ctx, R.string.error_starting_connect_activity, Toast.LENGTH_LONG).show();
        }
    }

    /** A Preference's context is a ContextThemeWrapper around the activity, so look through it. */
    private static boolean isActivityContext(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return true;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return false;
    }
}
