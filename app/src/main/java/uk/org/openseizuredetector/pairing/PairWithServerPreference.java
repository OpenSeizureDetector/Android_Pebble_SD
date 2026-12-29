package uk.org.openseizuredetector.pairing;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import uk.org.openseizuredetector.R;

/**
 * Network Datasource settings: pair this phone with the transmitting phone by scanning the QR
 * code that the transmitter shows (Remote Access - "Add a remote device" - "Show a QR code").  Also allows typing the code
 * in where scanning is not possible, and removing the pairing.
 */
public class PairWithServerPreference extends Preference {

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

        View view = LayoutInflater.from(ctx).inflate(R.layout.dialog_pair_with_server, null);
        final AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.pair_with_server_title)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        view.findViewById(R.id.btn_pair_scan).setOnClickListener(v -> {
            dialog.dismiss();
            ServerPairing.scan(ctx, this::apply);
        });
        view.findViewById(R.id.btn_pair_type).setOnClickListener(v -> {
            dialog.dismiss();
            ServerPairing.typeCode(ctx, this::apply);
        });
        View removeButton = view.findViewById(R.id.btn_pair_remove);
        removeButton.setVisibility(paired ? View.VISIBLE : View.GONE);
        removeButton.setOnClickListener(v -> {
            dialog.dismiss();
            remove();
        });
        dialog.show();
    }

    private void apply(PairingPayload payload) {
        Context ctx = getContext();
        ServerPairing.save(ctx, payload);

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
        new MaterialAlertDialogBuilder(ctx)
                .setMessage(R.string.pair_remove_confirm)
                .setPositiveButton(R.string.pair_revoke, (d, w) -> {
                    ClientCredentialStore.getInstance(ctx).clear();
                    refreshSummary();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
