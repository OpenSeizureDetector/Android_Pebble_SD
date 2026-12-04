package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;

import uk.org.openseizuredetector.R;

/**
 * Dialog that searches the local network for OSD transmitter phones (mDNS) and lets the user pick
 * one. Shared by the settings screen and the first-run wizard.
 *
 * The context must be an Activity context (it is used to show a dialog).
 */
public final class OsdDiscoveryDialog {
    private static final long NOTHING_FOUND_HINT_MS = 10000;

    public interface OnChosen {
        void onChosen(OsdServiceDiscovery.OsdService service);
    }

    private OsdDiscoveryDialog() {
    }

    public static void show(Context ctx, final OnChosen callback) {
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
            if (callback != null && position >= 0 && position < found.size()) {
                callback.onChosen(found.get(position));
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

    /**
     * Remember the chosen phone by name, so the Network data source can find it again if its IP
     * address changes. (If the IP address in "ServerIP" is later edited by hand, the data source
     * ignores this and the manual entry wins.)
     */
    public static void rememberChoice(Context ctx, OsdServiceDiscovery.OsdService service) {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString("ServerServiceName", service.name)
                .putString("ServerServiceIP", service.host)
                .apply();
    }
}
