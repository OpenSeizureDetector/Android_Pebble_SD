package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.google.zxing.client.android.Intents;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;

/**
 * Receiving (Network Datasource) phone: pairing with the transmitting phone by QR code.
 *
 * Used by the Network Datasource settings and by the onboarding wizard, so that both offer the
 * same scan, type-in and confirmation steps.
 *
 * Scanning uses zxing-android-embedded, an open-source scanner that does not need Google Play
 * services.  It asks for the CAMERA permission the first time it is opened.  If the phone has no
 * camera, or the permission is refused, the user is offered the type-in route instead.
 */
public final class ServerPairing {
    private static final String TAG = "ServerPairing";

    /** Called after the user has confirmed a pairing code. The payload has been checked. */
    public interface Callback {
        void onPaired(PairingPayload payload);
    }

    private ServerPairing() {
    }

    /**
     * Scan a QR code with the camera.
     *
     * The scanner is started through the hosting activity's ActivityResultRegistry, so that
     * callers (a Preference, or a fragment) need no result-handling code of their own.  If the
     * hosting activity is recreated while the scanner is open (not normally the case, because the
     * scanner keeps the orientation it started in), the result is dropped and the user scans again.
     */
    public static void scan(final Context ctx, final Callback callback) {
        if (!ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            Toast.makeText(ctx, R.string.pair_no_camera, Toast.LENGTH_LONG).show();
            typeCode(ctx, callback);
            return;
        }
        final ComponentActivity activity = findActivity(ctx);
        if (activity == null) {
            Log.w(TAG, "scan(): no ComponentActivity found for " + ctx);
            Toast.makeText(ctx, R.string.pair_scan_failed, Toast.LENGTH_LONG).show();
            typeCode(ctx, callback);
            return;
        }

        ScanOptions options = new ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(ctx.getString(R.string.pair_scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false);
        // Report a refused permission to us, instead of the scanner's own "camera problem" dialog.
        options.addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false);

        final AtomicReference<ActivityResultLauncher<ScanOptions>> launcherRef = new AtomicReference<>();
        ActivityResultLauncher<ScanOptions> launcher = activity.getActivityResultRegistry().register(
                "osd_qr_scan_" + UUID.randomUUID(), new ScanContract(), result -> {
                    ActivityResultLauncher<ScanOptions> own = launcherRef.get();
                    if (own != null) own.unregister();
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    onScanResult(ctx, result, callback);
                });
        launcherRef.set(launcher);
        try {
            launcher.launch(options);
        } catch (RuntimeException e) {
            launcher.unregister();
            Log.w(TAG, "scan(): could not start the scanner: " + e);
            Toast.makeText(ctx, R.string.pair_scan_failed, Toast.LENGTH_LONG).show();
            typeCode(ctx, callback);
        }
    }

    private static void onScanResult(Context ctx, ScanIntentResult result, Callback callback) {
        Intent original = result.getOriginalIntent();
        boolean missingPermission = original != null
                && original.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false);
        switch (QrScanOutcome.of(result.getContents(), missingPermission)) {
            case CODE:
                confirm(ctx, result.getContents(), callback);
                break;
            case CAMERA_PERMISSION_DENIED:
                new MaterialAlertDialogBuilder(ctx)
                        .setTitle(R.string.pair_camera_denied_title)
                        .setMessage(R.string.pair_camera_denied_message)
                        .setPositiveButton(R.string.pair_option_type, (d, w) -> typeCode(ctx, callback))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                break;
            case CANCELLED:
            default:
                break;
        }
    }

    /** A Preference's context is a ContextThemeWrapper around the activity, so look through it. */
    private static ComponentActivity findActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof ComponentActivity) return (ComponentActivity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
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
        new MaterialAlertDialogBuilder(ctx)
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
        new MaterialAlertDialogBuilder(ctx)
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
