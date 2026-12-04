package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AttributeSet;
import android.widget.Toast;

import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;

import uk.org.openseizuredetector.R;

/**
 * Preference that opens a dialog listing the OSD transmitter phones found on the local network.
 * Choosing one stores its IP address in "ServerIP" and remembers its service name, so that the
 * Network data source can find the phone again if its IP address changes.
 */
public class OsdServerDiscoveryPreference extends Preference {

    public OsdServerDiscoveryPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public OsdServerDiscoveryPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        OsdDiscoveryDialog.show(getContext(), this::choose);
    }

    private void choose(OsdServiceDiscovery.OsdService service) {
        Context ctx = getContext();
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(ctx);

        // Use the EditTextPreference's own setter where possible, so the visible field is updated.
        Preference ipPref = getPreferenceManager() != null
                ? getPreferenceManager().findPreference("ServerIP") : null;
        if (ipPref instanceof EditTextPreference) {
            ((EditTextPreference) ipPref).setText(service.host);
        } else {
            sp.edit().putString("ServerIP", service.host).apply();
        }
        OsdDiscoveryDialog.rememberChoice(ctx, service);
        Toast.makeText(ctx, ctx.getString(R.string.discovery_selected, service.name, service.host),
                Toast.LENGTH_SHORT).show();
    }
}
