package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;

/**
 * Receiving (Network Datasource) phone: pairing with the transmitting phone by QR code.
 *
 * Used by the Network Datasource settings and by the onboarding wizard, so that both offer the
 * same scan, type-in and confirmation steps.
 *
 * Scanning uses Google's code scanner, which runs in Google Play services and so needs neither
 * the CAMERA permission nor any camera code in this app.
 */
public final class ServerPairing {
    private static final String TAG = "ServerPairing";

    /** Called after the user has confirmed a pairing code. The payload has been checked. */
    public interface Callback {
        void onPaired(PairingPayload payload);
    }

    private ServerPairing() {
    }

    /** Scan a QR code with the camera (through Play services). */
    public static void scan(Context ctx, Callback callback) {
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        GmsBarcodeScanning.getClient(ctx, options).startScan()
                .addOnSuccessListener(barcode -> confirm(ctx, barcode.getRawValue(), callback))
                .addOnFailureListener(e -> {
                    Log.w(TAG, "scan(): " + e);
                    Toast.makeText(ctx, R.string.pair_scan_failed, Toast.LENGTH_LONG).show();
                });
    }

    /** Type or paste the code, for phones that cannot scan. */
    public static void typeCode(Context ctx, Callback callback) {
        final EditText input = new EditText(ctx);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setHint(R.string.pair_type_hint);
        int pad = (int) (20 * ctx.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(ctx);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.pair_option_type)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) ->
                        confirm(ctx, input.getText().toString(), callback))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * A QR code can come from anyone, so show where it points before trusting it: a wrong
     * address or name means the code was not displayed by the user's own transmitting phone.
     */
    static void confirm(Context ctx, String text, Callback callback) {
        final PairingPayload payload;
        try {
            payload = PairingPayload.parse(text);
        } catch (IllegalArgumentException e) {
            Toast.makeText(ctx, R.string.pair_invalid_code, Toast.LENGTH_LONG).show();
            return;
        }
        String name = payload.serverName.isEmpty() ? ctx.getString(R.string.pair_unnamed_server)
                : payload.serverName;
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.pair_confirm_title)
                .setMessage(ctx.getString(R.string.pair_confirm_message, name, payload.host))
                .setPositiveButton(R.string.pair_confirm_ok, (d, w) -> callback.onPaired(payload))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Store the credential from a confirmed pairing code. */
    public static void save(Context ctx, PairingPayload payload) {
        ClientCredentialStore.getInstance(ctx).save(payload);
    }
}
