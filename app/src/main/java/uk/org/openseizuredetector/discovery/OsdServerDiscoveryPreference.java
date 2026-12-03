package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;

import uk.org.openseizuredetector.R;

/**
 * Preference that opens a dialog listing the OSD transmitter phones found on the local network.
 * Choosing one stores its IP address in "ServerIP" and remembers its service name, so that the
 * Network data source can find the phone again if its IP address changes.
 */
public class OsdServerDiscoveryPreference extends Preference {
    private static final long NOTHING_FOUND_HINT_MS = 10000;

    public OsdServerDiscoveryPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public OsdServerDiscoveryPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        showDialog();
    }

    private void showDialog() {
        final Context ctx = getContext();
        final Handler ui = new Handler(Looper.getMainLooper());
        final List<OsdServiceDiscovery.OsdService> found = new ArrayList<>();
        final ArrayAdapter<String> adapter =
                new ArrayAdapter<>(ctx, android.R.layout.simple_list_item_1, new ArrayList<String>());

        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        final TextView status = new TextView(ctx);
        status.setText(R.string.discovery_searching);
        status.setPadding(pad, pad, pad, pad / 2);
        final ListView list = new ListView(ctx);
        list.setAdapter(adapter);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle(R.string.discovery_dialog_title)
                .setView(root)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        final Runnable refresh = () -> {
            adapter.clear();
            for (OsdServiceDiscovery.OsdService s : found) {
                adapter.add(s.name + "  (" + s.host + ")");
            }
            adapter.notifyDataSetChanged();
            if (!found.isEmpty()) status.setText(R.string.discovery_tap_to_choose);
        };

        final OsdServiceDiscovery discovery = new OsdServiceDiscovery(ctx,
                new OsdServiceDiscovery.Listener() {
                    @Override
                    public void onServiceFound(final OsdServiceDiscovery.OsdService service) {
                        ui.post(() -> {
                            boolean replaced = false;
                            for (int i = 0; i < found.size(); i++) {
                                if (found.get(i).name.equals(service.name)) {
                                    found.set(i, service);
                                    replaced = true;
                                }
                            }
                            if (!replaced) found.add(service);
                            refresh.run();
                        });
                    }

                    @Override
                    public void onServiceLost(final String name) {
                        ui.post(() -> {
                            for (int i = found.size() - 1; i >= 0; i--) {
                                if (found.get(i).name.equals(name)) found.remove(i);
                            }
                            refresh.run();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        ui.post(() -> status.setText(R.string.discovery_error));
                    }
                });

        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < found.size()) {
                choose(found.get(position));
            }
            dialog.dismiss();
        });
        dialog.setOnDismissListener(d -> {
            discovery.stop();
            ui.removeCallbacksAndMessages(null);
        });

        dialog.show();
        discovery.start();
        ui.postDelayed(() -> {
            if (found.isEmpty()) status.setText(R.string.discovery_none);
        }, NOTHING_FOUND_HINT_MS);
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
        sp.edit()
                .putString("ServerServiceName", service.name)
                .putString("ServerServiceIP", service.host)
                .apply();
        Toast.makeText(ctx, ctx.getString(R.string.discovery_selected, service.name, service.host),
                Toast.LENGTH_SHORT).show();
    }
}
