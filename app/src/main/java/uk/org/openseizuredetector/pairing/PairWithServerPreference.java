package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import java.util.ArrayList;
import java.util.List;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;

/**
 * Network Datasource settings: pair this phone with the transmitting phone by scanning the QR
 * code that the transmitter shows (Settings - "Add device").  Also allows typing the code in
 * where scanning is not possible, and removing the pairing.
 *
 * Scanning uses Google's code scanner, which runs in Google Play services and so needs neither
 * the CAMERA permission nor any camera code in this app.
 */
public class PairWithServerPreference extends Preference {
    private static final String TAG = "PairWithServerPref";

    public PairWithServerPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        refreshSummary();
    }

    public PairWithServerPreference(Context context) {
        super(context);
        refreshSummary();
    }

    private void refreshSummary() {
        ClientCredentialStore store = ClientCredentialStore.getInstance(getContext());
        if (store.hasCredential()) {
            String name = store.getServerName();
            setSummary(getContext().getString(R.string.pair_with_server_summary_paired,
                    name.isEmpty() ? getContext().getString(R.string.pair_unnamed_server) : name));
        } else {
            setSummary(R.string.pair_with_server_summary_unpaired);
        }
    }

    @Override
    protected void onClick() {
        final Context ctx = getContext();
        final boolean paired = ClientCredentialStore.getInstance(ctx).hasCredential();
        List<String> labels = new ArrayList<>();
        labels.add(ctx.getString(R.string.pair_option_scan));
        labels.add(ctx.getString(R.string.pair_option_type));
        if (paired) labels.add(ctx.getString(R.string.pair_option_remove));

        new AlertDialog.Builder(ctx)
                .setTitle(R.string.pair_with_server_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) scan();
                    else if (which == 1) typeCode();
                    else remove();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void scan() {
        final Context ctx = getContext();
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        GmsBarcodeScanning.getClient(ctx, options).startScan()
                .addOnSuccessListener(barcode -> confirm(barcode.getRawValue()))
                .addOnFailureListener(e -> {
                    Log.w(TAG, "scan(): " + e);
                    Toast.makeText(ctx, R.string.pair_scan_failed, Toast.LENGTH_LONG).show();
                });
    }

    private void typeCode() {
        final Context ctx = getContext();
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
                .setPositiveButton(android.R.string.ok, (d, w) -> confirm(input.getText().toString()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * A QR code can come from anyone, so show where it points before trusting it: a wrong
     * address or name means the code was not displayed by the user's own transmitting phone.
     */
    private void confirm(String text) {
        final Context ctx = getContext();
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
                .setPositiveButton(R.string.pair_confirm_ok, (d, w) -> apply(payload))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void apply(PairingPayload payload) {
        Context ctx = getContext();
        ClientCredentialStore.getInstance(ctx).save(payload);

        // Point the Network Datasource at the phone we just paired with.
        Preference ipPref = getPreferenceManager() != null
                ? getPreferenceManager().findPreference("ServerIP") : null;
        if (ipPref instanceof EditTextPreference) {
            ((EditTextPreference) ipPref).setText(payload.host);
        } else {
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(ctx);
            sp.edit().putString("ServerIP", payload.host).apply();
        }
        refreshSummary();
        Toast.makeText(ctx, R.string.pair_done_toast, Toast.LENGTH_LONG).show();
    }

    private void remove() {
        final Context ctx = getContext();
        new AlertDialog.Builder(ctx)
                .setMessage(R.string.pair_remove_confirm)
                .setPositiveButton(R.string.pair_revoke, (d, w) -> {
                    ClientCredentialStore.getInstance(ctx).clear();
                    refreshSummary();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
