/*
  Pebble_sd - a simple accelerometer based seizure detector that runs on a
  Pebble smart watch (http://getpebble.com).

  See http://openseizuredetector.org for more information.

  Copyright Graham Jones, 2015.

  This file is part of pebble_sd.

  Pebble_sd is free software: you can redistribute it and/or modify
  it under the terms of the GNU General Public License as published by
  the Free Software Foundation, either version 3 of the License, or
  (at your option) any later version.
  
  Pebble_sd is distributed in the hope that it will be useful,
  but WITHOUT ANY WARRANTY; without even the implied warranty of
  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
  GNU General Public License for more details.
  
  You should have received a copy of the GNU General Public License
  along with pebble_sd.  If not, see <http://www.gnu.org/licenses/>.

*/

package uk.org.openseizuredetector.activity.settings;

import uk.org.openseizuredetector.R;

import uk.org.openseizuredetector.alg.MlModelManager;
import uk.org.openseizuredetector.alg.MlAutoConfigurator;
import uk.org.openseizuredetector.utils.OsdUtil;
import uk.org.openseizuredetector.utils.SettingsUtil;
import uk.org.openseizuredetector.utils.PreferenceUtils;

import androidx.appcompat.app.AlertDialog;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;

import uk.org.openseizuredetector.activity.main.AdvancedSections;
import uk.org.openseizuredetector.activity.main.SectionOrderDialog;

import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;

import uk.org.openseizuredetector.data.logging.Log;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.ViewGroup;
import android.view.MenuItem;

import androidx.activity.OnBackPressedCallback;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceScreen;
import androidx.preference.TwoStatePreference;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import uk.org.openseizuredetector.activity.bluetooth.BLEScanActivity;
import uk.org.openseizuredetector.activity.main.PinEntryDialog;
import uk.org.openseizuredetector.activity.startup.StartupActivity;
import uk.org.openseizuredetector.webserver.NetworkAuthenticationHelper;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

public class PrefActivity extends AppCompatActivity implements SharedPreferences.OnSharedPreferenceChangeListener, View.OnClickListener {
    private static final String TAG = "PreferenceActivity";
    private OsdUtil mUtil;
    private boolean mPrefChanged = false;
    private boolean mUiRestartNeeded = false;
    private boolean mIsShuttingDown = false;  // Flag to prevent operations during shutdown
    private Context mContext;
    private Handler mHandler;

    private List<HeaderItem> mHeaders = new ArrayList<>();
    private List<HeaderItem> mAllHeaders = new ArrayList<>();
    private ArrayAdapter<String> mHeaderAdapter;
    private String mPreviousBleAddr = "";

    private final ActivityResultLauncher<Intent> mBleScanLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK) {
                    SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this);
                    String currentAddr = sp.getString("BLE_Device_Addr", "");
                    if (!currentAddr.equals(mPreviousBleAddr)) {
                        Log.i(TAG, "BLE device address changed from " + mPreviousBleAddr + " to " + currentAddr + ", triggering app restart");
                        restartApp();
                    } else {
                        Log.i(TAG, "BLE device selected, but address is unchanged (" + currentAddr + ") - skipping restart");
                    }
                }
            }
    );

    private static class HeaderItem {
        String fragmentClass;
        String title;
        int summaryRes;
        String algorithmKey; // Key to check if this header should be visible

        HeaderItem(String fragmentClass, String title, int summaryRes, String algorithmKey) {
            this.fragmentClass = fragmentClass;
            this.title = title;
            this.summaryRes = summaryRes;
            this.algorithmKey = algorithmKey;
        }
    }

    /**
     * Centralised method to initialise all default preference values from XML files.
     * This should be called once during app startup (e.g., in StartupActivity).
     *
     * @param context   The application context
     * @param readAgain Whether to force-read the defaults even if they have been read before.
     */
    public static void initialiseDefaultValues(Context context, boolean readAgain) {
        SettingsUtil.initialiseDefaultValues(context, readAgain);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.i(TAG, "PrefActivity onCreate");

        mHandler = new Handler(Looper.getMainLooper());
        mContext = getApplicationContext();

        mUtil = new OsdUtil(mContext, mHandler);
        Log.i(TAG, "PrefActivity.onCreate()");
        mUtil.writeMemoryLog("PrefActivity.onCreate");

        OsdUtil.applyTheme(this);

        setContentView(R.layout.activity_pref);

        // Configure system bar appearance to be edge-to-edge and handle insets
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            if (controller != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                boolean isLightMode = isLightTheme();
                controller.setAppearanceLightStatusBars(isLightMode);
                controller.setAppearanceLightNavigationBars(isLightMode);
            }
        }


        loadHeadersFromXml();

        ListView lv = findViewById(R.id.pref_header_list);
        mHeaderAdapter = new ArrayAdapter<>(this, R.layout.pref_header_item, new ArrayList<>());
        lv.setAdapter(mHeaderAdapter);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                HeaderItem hi = mHeaders.get(position);
                Log.i(TAG, "Header clicked: " + hi.title + " (" + hi.fragmentClass + ")");
                showPreferenceFragment(hi.fragmentClass);
            }
        });

        updateHeaders();

        String fragmentToShow = getIntent().getStringExtra("fragment");
        if (fragmentToShow != null) {
            showPreferenceFragment(fragmentToShow);
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
                    // Navigate back through fragments
                    this.setEnabled(false); // Temporarily disable to let default handling work
                    getOnBackPressedDispatcher().onBackPressed();
                    this.setEnabled(true);
                } else {
                    // At the header list, check if restart is needed
                    if (mIsShuttingDown) return;

                    if (mUiRestartNeeded) {
                        mIsShuttingDown = true;
                        mUtil.shutdownApp(PrefActivity.this, true, false, "Settings changed - restarting app...");
                    } else if (mPrefChanged) {
                        mIsShuttingDown = true;
                        mUtil.shutdownApp(PrefActivity.this, false, false, getString(R.string.settings_changed_server_will_restart));
                    } else {
                        this.setEnabled(false);
                        getOnBackPressedDispatcher().onBackPressed();
                    }
                }
            }
        });

        getSupportFragmentManager().addOnBackStackChangedListener(() -> {
            if (getSupportFragmentManager().getBackStackEntryCount() == 0) {
                ListView headerList = findViewById(R.id.pref_header_list);
                FrameLayout detailContainer = findViewById(R.id.pref_fragment_container);
                if (headerList != null) {
                    headerList.setVisibility(View.VISIBLE);
                }
                if (detailContainer != null) {
                    detailContainer.setVisibility(View.GONE);
                }
            }
        });
    }

    /**
     * Check if the current theme is light mode
     */
    private boolean isLightTheme() {
        int currentNightMode = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return currentNightMode == android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }


    private void loadHeadersFromXml() {
        try {
            android.content.res.XmlResourceParser xrp = getResources().getXml(R.xml.preference_headers);
            int eventType = xrp.getEventType();
            final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
            while (eventType != android.content.res.XmlResourceParser.END_DOCUMENT) {
                if (eventType == android.content.res.XmlResourceParser.START_TAG) {
                    String name = xrp.getName();
                    if ("header".equals(name)) {
                        String fragment = xrp.getAttributeValue(ANDROID_NS, "fragment");

                        int titleRes = xrp.getAttributeResourceValue(ANDROID_NS, "title", 0);
                        String title;
                        if (titleRes != 0) {
                            title = getString(titleRes);
                        } else {
                            title = xrp.getAttributeValue(ANDROID_NS, "title");
                        }

                        int summaryRes = xrp.getAttributeResourceValue(ANDROID_NS, "summary", 0);
                        String algKey = xrp.getAttributeValue(null, "algorithmKey");

                        mAllHeaders.add(new HeaderItem(fragment, title, summaryRes, algKey));
                    }
                }
                eventType = xrp.next();
            }
            xrp.close();
        } catch (Exception e) {
            Log.e(TAG, "loadHeadersFromXml() - error parsing headers: " + e.toString());
        }
    }

    private void showPreferenceFragment(String fragmentClassName) {
        try {
            Class<?> cls = Class.forName(fragmentClassName);
            androidx.fragment.app.Fragment frag = (androidx.fragment.app.Fragment) cls.getDeclaredConstructor().newInstance();

            ListView headerList = findViewById(R.id.pref_header_list);
            FrameLayout detailContainer = findViewById(R.id.pref_fragment_container);

            if (headerList != null) {
                headerList.setVisibility(View.GONE);
            }
            if (detailContainer != null) {
                detailContainer.setVisibility(View.VISIBLE);
            }

            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.pref_fragment_container, frag)
                    .addToBackStack(null)
                    .commit();
        } catch (Exception e) {
            Log.e(TAG, "showPreferenceFragment() - failed to instantiate fragment " + fragmentClassName + ": " + e.toString());
        }
    }

    private void updateHeaders() {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this);
        String currentDatasource = sp.getString("DataSource", "SET_FROM_XML");
        boolean basicMode = !PreferenceUtils.getBooleanFromXml(sp, "pref_advanced_mode");

        mHeaders.clear();

        for (HeaderItem h : mAllHeaders) {
            String fragmentName = h.fragmentClass;

            Log.d(TAG, "updateHeaders(): fragment Name = " + fragmentName);

            if (basicMode) {
                // In basic mode, hide advanced settings
                if (
                        fragmentName.contains("LoggingPrefsFragment") ||
                                fragmentName.contains("PebbleDatasourcePrefsFragment")) {
                    Log.d(TAG, "updateHeaders(): Skipping " + fragmentName + " in basic mode");
                    continue;
                }
            }

            if (fragmentName.contains("PebbleDatasourcePrefsFragment") && !"Pebble".equals(currentDatasource)) {
                continue;
            }
            if (fragmentName.contains("NetworkDatasourcePrefsFragment") && !"Network".equals(currentDatasource)) {
                Log.d(TAG, "updateHeaders(): Skipping NetworkDatasourcePrefsFragment");
                continue;
            }

            // Hide algorithm selection when using Network data source
            // (algorithms run on remote device, not locally) - Issue #255
            if (fragmentName.contains("AlgorithmSelectionPrefsFragment") && "Network".equals(currentDatasource)) {
                Log.d(TAG, "updateHeaders(): Skipping AlgorithmSelectionPrefsFragment for Network datasource");
                continue;
            }

            if (h.algorithmKey != null && !h.algorithmKey.isEmpty()) {
                continue;
            }

            mHeaders.add(h);
        }

        if (mHeaderAdapter != null) {
            ArrayList<String> titles = new ArrayList<>();
            for (HeaderItem h : mHeaders) {
                titles.add(h.title != null ? h.title : "");
            }
            mHeaderAdapter.clear();
            mHeaderAdapter.addAll(titles);
            mHeaderAdapter.notifyDataSetChanged();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        Log.i(TAG, "onStart()");
    }

    /**
     * Called by child fragments that change preferences via ActivityResultLauncher callbacks,
     * which fire before onResume so the SharedPreferenceChangeListener is not yet registered.
     */
    public void notifyPrefChanged() {
        mPrefChanged = true;
    }

    /**
     * Called by child fragments to indicate that a critical setting has changed
     * that requires a full application restart (via StartupActivity).
     */
    public void notifyUiRestartNeeded() {
        mUiRestartNeeded = true;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String s) {
        Log.i(TAG, "onSharedPreferenceChanged(): SharedPreference " + s + " Changed.");

        if (s.equals("darkMode")) {
            Log.i(TAG, " onSharedPreferenceChanged(): darkMode changed, applying theme.");
            OsdUtil.applyTheme(this);
        }

        if (s.equals("DataSource") || s.equals("pref_advanced_mode")) {
            Log.i(TAG, " onSharedPreferenceChanged(): DataSource or pref_advanced_mode changed, updating headers.");
            updateHeaders();
        }

        // Preferences that require UI restart (going through StartupActivity)
        // These affect whether onboarding should be shown or permissions requested
        if (s.equals("first_run_complete") || s.equals("SMSAlarm") || s.equals("DataSource") || s.equals("BLE_Device_Addr")) {
            Log.i(TAG, " onSharedPreferenceChanged(): " + s + " changed, marking UI restart needed.");
            mUiRestartNeeded = true;
            return;
        }

        if (s.equals("advancedMode")) {
            Log.i(TAG, " onSharedPreferenceChanged(): advancedMode changed, restarting activity to apply changes.");
            startActivity(getIntent());
            finish();
        }

        // We need this because the shutdown reason and time are updated by the server when it shuts down, and we don't want to trigger a restart just because those values changed.
        // Part of fix for Issue #340.
        if (s.equals("SdServer_ShutdownReason") || s.equals("SdServer_ShutdownTime")) {
            Log.i(TAG, " onSharedPreferenceChanged(): " + s + " changed, NOT marking preference as changed to avoid unnecessary restarts.");
            mPrefChanged = false;
            return;
        }


        // These only change how the main display looks; the server does not need to restart.
        if (s.equals(AdvancedSections.PREF_ORDER) || s.equals(AdvancedSections.PREF_GRAPH_10MIN)) {
            Log.i(TAG, " onSharedPreferenceChanged(): " + s + " changed, no server restart needed.");
            return;
        }

        Log.i(TAG, " onSharedPreferenceChanged(): " + s + " changed, marking preference changed.");
        mPrefChanged = true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String permissions[], int[] grantResults) {
        if (mIsShuttingDown) return;
        mUtil.stopServer();
        mHandler.postDelayed(new Runnable() {
            public void run() {
                if (!mIsShuttingDown) {
                    mUtil.startServer();
                }
            }
        }, 500);
    }

    @Override
    public void onResume() {
        super.onResume();
        Log.i(TAG, "onResume()");
        SharedPreferences SP = PreferenceManager.getDefaultSharedPreferences(this);
        SP.registerOnSharedPreferenceChangeListener(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        SharedPreferences SP = PreferenceManager.getDefaultSharedPreferences(this);
        SP.unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mIsShuttingDown) {
            Log.i(TAG, "onStop() - shutdown/restart already in progress, skipping.");
            return;
        }

        if (mUiRestartNeeded) {
            mIsShuttingDown = true;
            mUtil.shutdownApp(this, true, false, "Settings changed - restarting app...");
        } else if (mPrefChanged) {
            mIsShuttingDown = true;
            mUtil.shutdownApp(this, false, false, "Settings changed - server will restart...");
        }

        mPrefChanged = false;
        mUiRestartNeeded = false;
    }

    @Override
    public void onClick(View view) {
        if (view.getId() == R.id.selectBLEDeviceButton) {
            // Store current address before launching scanner
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this);
            mPreviousBleAddr = sp.getString("BLE_Device_Addr", "");
            Log.d(TAG, "onClick: Storing previous BLE address: " + mPreviousBleAddr);

            final Intent intent = new Intent(this, BLEScanActivity.class);
            mBleScanLauncher.launch(intent);
        } else if (view.getId() == R.id.installWatchAppButton) {
            launchWatchInstallInstructions();
        } else if (view.getId() == R.id.updatePineTimeFirmwareButton) {
            launchPineTimeUpdater();
        }
    }

    private void launchWatchInstallInstructions() {
        try {
            String url = "http://www.openseizuredetector.org.uk/?page_id=1207";
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setData(Uri.parse(url));
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ex) {
            mUtil.showToast(getString(R.string.error_displaying_installation_instructions));
        }
    }

    private void launchPineTimeUpdater() {
        Log.i(TAG, "launchPineTimeUpdater()");

        String pineTimePackageName = "uk.org.openseizuredetector.pinetime";

        try {
            boolean isInstalled = false;
            try {
                getPackageManager().getPackageInfo(pineTimePackageName, 0);
                isInstalled = true;
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                isInstalled = false;
            }

            if (isInstalled) {
                showPineTimeUpdaterWarningDialog(pineTimePackageName);
            } else {
                showPineTimeUpdaterInstallDialog();
            }
        } catch (Exception ex) {
            Log.e(TAG, "Error launching PineTime Updater: " + ex.toString());
            mUtil.showToast("Error: " + ex.getMessage());
        }
    }

    private void showPineTimeUpdaterWarningDialog(final String pineTimePackageName) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("Update PineTime Firmware");
        builder.setMessage(getString(R.string.to_update_your_pinetime_watch_firmware) +
                getString(R.string._1_the_openseizuredetector_monitoring_service_will_be_stopped) +
                getString(R.string._2_your_pinetime_watch_will_disconnect_from_this_app) +
                getString(R.string._3_the_pinetime_firmware_updater_will_launch) +
                getString(R.string._4_after_the_firmware_update_completes_you_must_manually_restart_the_openseizuredetector_app_to_resume_monitoring) +
                getString(R.string.warning_seizure_detection_will_not_be_active_during_the_firmware_update) +
                getString(R.string.do_you_want_to_continue));
        builder.setIcon(android.R.drawable.ic_dialog_alert);

        builder.setPositiveButton("Continue", (dialog, which) -> {
            Log.i(TAG, "User confirmed PineTime Updater launch - stopping service, then launching updater app after a short delay");
            mUtil.stopServer();

            mHandler.postDelayed(() -> {
                try {
                    Intent launchIntent = getPackageManager().getLaunchIntentForPackage(pineTimePackageName);
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launchIntent);
                        //moveTaskToBack(true);
                    } else {
                        Log.e(TAG, "Failed to get launch intent for PineTime Updater");
                        mUtil.showToast(getString(R.string.error_cannot_launch_pinetime_updater));
                        mUtil.startServer();
                    }
                } catch (Exception ex) {
                    Log.e(TAG, "Error launching PineTime Updater: " + ex.toString());
                    mUtil.showToast("Error: " + ex.getMessage());
                    mUtil.startServer();
                }
            }, 500);
        });

        builder.setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss());

        builder.setCancelable(true);
        builder.create();
        builder.show();
    }

    private void showPineTimeUpdaterInstallDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle(R.string.pinetime_firmware_updater);
        builder.setMessage(getString(R.string.the_pinetime_firmware_updater_app_is_not_installed) +
                getString(R.string.this_companion_app_is_required_to_update_the_firmware_on_your_pinetime_watch) +
                getString(R.string.would_you_like_to_install_it_from_the_google_play_store));
        builder.setIcon(android.R.drawable.ic_dialog_info);

        builder.setPositiveButton("Install", (dialog, which) -> {
            String pineTimePackageName = "uk.org.openseizuredetector.pinetime";
            try {
                Intent playStoreIntent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=" + pineTimePackageName));
                playStoreIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(playStoreIntent);
            } catch (android.content.ActivityNotFoundException e) {
                try {
                    Intent browserIntent = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/apps/details?id=" + pineTimePackageName));
                    startActivity(browserIntent);
                } catch (Exception ex) {
                    Log.e(TAG, "Error opening Play Store: " + ex.toString());
                    mUtil.showToast("Error opening Play Store");
                }
            }
        });

        builder.setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss());

        builder.create();
        builder.show();
    }

    /**
     * Trigger a full application restart through StartupActivity.
     * Used for critical setting changes that affect server initialization or permissions.
     */
    private void restartApp() {
        if (mIsShuttingDown) return;
        mIsShuttingDown = true;
        mUiRestartNeeded = false;
        mPrefChanged = false;

        mUtil.shutdownApp(this, true, false, "Settings changed - restarting app...");
    }

    /* Core Fragments */
    public static class GeneralPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.general_prefs, rootKey);

            // The Advanced Mode sub-options are only shown while Advanced Mode is on.
            Preference advancedMode = findPreference("pref_advanced_mode");
            boolean advancedOn = advancedMode instanceof TwoStatePreference
                    && ((TwoStatePreference) advancedMode).isChecked();
            setAdvancedOptionsVisible(advancedOn);
            if (advancedMode != null) {
                advancedMode.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                    @Override
                    public boolean onPreferenceChange(Preference preference, Object newValue) {
                        setAdvancedOptionsVisible(Boolean.TRUE.equals(newValue));
                        return true;
                    }
                });
            }

            Preference order = findPreference(AdvancedSections.PREF_ORDER);
            if (order != null) {
                order.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                    @Override
                    public boolean onPreferenceClick(Preference preference) {
                        SectionOrderDialog.show(requireContext());
                        return true;
                    }
                });
            }
        }

        private void setAdvancedOptionsVisible(boolean visible) {
            String[] keys = {AdvancedSections.PREF_SHOW_ALL_ALGS,
                    AdvancedSections.PREF_GRAPH_10MIN,
                    AdvancedSections.PREF_ORDER};
            for (String key : keys) {
                Preference p = findPreference(key);
                if (p != null) {
                    p.setVisible(visible);
                }
            }
        }
    }

    public static class DataSourcePrefsFragment extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.data_source_prefs, rootKey);

            // Apply the normal-mode datasource list when developer mode is disabled
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
            boolean developerMode = PreferenceUtils.getBooleanFromXml(prefs, "pref_developer_mode");
            ListPreference dsListPref = findPreference("DataSource");
            if (dsListPref != null && !developerMode) {
                dsListPref.setEntries(R.array.datasource_list_normal);
                dsListPref.setEntryValues(R.array.datasource_list_normal_values);
            }

            updateBleButtonVisibility();

            Preference installWatchPref = findPreference("InstallWatchApp");
            if (installWatchPref != null) {
                installWatchPref.setOnPreferenceClickListener(pref -> {
                    if (getActivity() instanceof PrefActivity) {
                        ((PrefActivity) getActivity()).launchWatchInstallInstructions();
                    }
                    return true;
                });
            }

            Preference updateFirmwarePref = findPreference("UpdatePineTimeFirmware");
            if (updateFirmwarePref != null) {
                updateFirmwarePref.setOnPreferenceClickListener(pref -> {
                    if (getActivity() instanceof PrefActivity) {
                        ((PrefActivity) getActivity()).launchPineTimeUpdater();
                    }
                    return true;
                });
            }

            String selectedDataSource = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("DataSource", "SET_FROM_XML");

            // Ensure the DataSource preference shows the current selection as its summary
            try {
                ListPreference dsPref = findPreference("DataSource");
                if (dsPref != null) {
                    dsPref.setSummaryProvider(preference -> {
                        CharSequence entry = dsPref.getEntry();
                        if (entry != null) return entry;
                        // fallback to stored value
                        return PreferenceManager.getDefaultSharedPreferences(getContext()).getString("DataSource", "SET_FROM_XML");
                    });
                }
            } catch (Exception ignored) {
            }

            // Show Network DataSource configuration options if Network Datasource is selected.
            if (selectedDataSource.equalsIgnoreCase("Network")) {
                Log.d(TAG, "onCreatePreferences(): showing network datasource preferences");
                // Add network datasource settings under a dedicated category within Data Source
                PreferenceCategory netCategory = new PreferenceCategory(getPreferenceManager().getContext());
                netCategory.setTitle(R.string.network_datasource_title);
                getPreferenceScreen().addPreference(netCategory);

                // Inflate network datasource preferences into a temporary PreferenceScreen
                PreferenceScreen temp = getPreferenceManager().createPreferenceScreen(getContext());
                getPreferenceManager().inflateFromResource(getContext(), R.xml.network_datasource_prefs, temp);

                // Move each preference from the temporary screen into the category, removing parent first
                while (temp.getPreferenceCount() > 0) {
                    Preference p = temp.getPreference(0);
                    temp.removePreference(p);
                    netCategory.addPreference(p);
                }

                setupNetworkPreferenceListeners();
            }
            // Ensure EditTextPreference summaries show the current value immediately and update automatically
            try {
                EditTextPreference bleAddrPref = findPreference("BLE_Device_Addr");
                if (bleAddrPref != null) {
                    bleAddrPref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("BLE_Device_Addr", "");
                        return val.isEmpty() ? "Not set" : val;
                    });
                }

                EditTextPreference bleNamePref = findPreference("BLE_Device_Name");
                if (bleNamePref != null) {
                    bleNamePref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("BLE_Device_Name", "");
                        return val.isEmpty() ? "Not set" : val;
                    });
                }

                EditTextPreference serverIpPref = findPreference("ServerIP");
                if (serverIpPref != null) {
                    serverIpPref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("ServerIP", "SET_FROM_XML");
                        return val;
                    });
                }

                EditTextPreference updatePeriodPref = findPreference("DataUpdatePeriod");
                if (updatePeriodPref != null) {
                    updatePeriodPref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("DataUpdatePeriod", "SET_FROM_XML");
                        return val + " ms";
                    });
                }

                EditTextPreference connectTimeoutPref = findPreference("ConnectTimeoutPeriod");
                if (connectTimeoutPref != null) {
                    connectTimeoutPref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("ConnectTimeoutPeriod", "SET_FROM_XML");
                        return val + " ms";
                    });
                }

                EditTextPreference readTimeoutPref = findPreference("ReadTimeoutPeriod");
                if (readTimeoutPref != null) {
                    readTimeoutPref.setSummaryProvider(preference -> {
                        String val = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("ReadTimeoutPeriod", "SET_FROM_XML");
                        return val + " ms";
                    });
                }
            } catch (Exception ignored) {
                Log.e(TAG, "onCreatePreferences(): error setting summary providers for EditTextPreferences", ignored);
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            Log.i(TAG, "DatasourcePrefsFragment onResume");
            PreferenceManager.getDefaultSharedPreferences(getContext()).registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onPause() {
            super.onPause();
            Log.i(TAG, "DatasourcePrefsFragment onPause");
            PreferenceManager.getDefaultSharedPreferences(getContext()).unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            if ("DataSource".equals(key)) {
                updateBleButtonVisibility();
                // Forward change to parent activity to trigger restart on exit
                if (getActivity() instanceof PrefActivity) {
                    ((PrefActivity) getActivity()).notifyUiRestartNeeded();
                }
            }
        }

        private void setupNetworkPreferenceListeners() {
            EditTextPreference serverIpPref = findPreference("ServerIP");
            if (serverIpPref != null) {
                serverIpPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    String newIp = newValue.toString();
                    Log.d(TAG, "ServerIP changed, checking connection to: " + newIp);
                    new Thread(() -> {
                        try {
                            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(
                                    "http://" + newIp + ":8080/data").openConnection();
                            connection.setConnectTimeout(5000);
                            connection.setReadTimeout(5000);
                            connection.setRequestMethod("GET");
                            int responseCode = connection.getResponseCode();
                            connection.disconnect();

                            if (responseCode != 200) {
                                requireActivity().runOnUiThread(() ->
                                        Toast.makeText(requireContext(), "Could not reach server (Response: " + responseCode + ")", Toast.LENGTH_SHORT).show());
                            }
                        } catch (Exception e) {
                            requireActivity().runOnUiThread(() ->
                                    Toast.makeText(requireContext(), "Could not reach server", Toast.LENGTH_SHORT).show());
                        }
                    }).start();
                    return true;
                });
            }

            Preference authPref = findPreference("Authenticate");
            if (authPref != null) {
                authPref.setOnPreferenceClickListener(pref -> {
                    String serverIp = serverIpPref != null ? serverIpPref.getText() : null;
                    Log.i(TAG, "Authenticate button clicked, serverIp: " + serverIp);
                    showNetworkPinEntryDialog(serverIp);
                    return true;
                });
            } else {
                Log.e(TAG, "Authenticate preference not found");
            }
        }

        private void showNetworkPinEntryDialog(String serverIp) {
            PinEntryDialog dialog = PinEntryDialog.newInstance(serverIp, new PinEntryDialog.PinEntryListener() {
                @Override
                public void onPinEntrySuccess(String token) {
                    Log.i(TAG, "PIN entry successful - token obtained");
                    Toast.makeText(requireContext(), "Authentication successful!", Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onPinEntryCancelled() {
                    Log.i(TAG, "PIN entry cancelled by user");
                    Toast.makeText(requireContext(), "Authentication cancelled", Toast.LENGTH_SHORT).show();
                }
            });
            dialog.show(getChildFragmentManager(), "PinEntryDialog");
        }

        private void updateBleButtonVisibility() {
            String datasource = PreferenceManager.getDefaultSharedPreferences(getContext()).getString("DataSource", "SET_FROM_XML");
            boolean isBle = datasource.equals("BLE") || datasource.equals("BLE2");
            Preference bleButton = findPreference("SelectBLEDevice");
            if (bleButton != null) {
                bleButton.setVisible(isBle);
            }
            Preference bleDeviceAddr = findPreference("BLE_Device_Addr");
            if (bleDeviceAddr != null) {
                bleDeviceAddr.setVisible(isBle);
            }
            Preference bleDeviceName = findPreference("BLE_Device_Name");
            if (bleDeviceName != null) {
                bleDeviceName.setVisible(isBle);
            }
            Preference installWatch = findPreference("InstallWatchApp");
            if (installWatch != null) {
                installWatch.setVisible("Garmin".equals(datasource) || "Pebble".equals(datasource));
            }
            Preference updateFirmware = findPreference("UpdatePineTimeFirmware");
            if (updateFirmware != null) {
                updateFirmware.setVisible("BLE2".equals(datasource));
            }
        }
    }

    public static class AlarmPrefsFragment extends PreferenceFragmentCompat
            implements SharedPreferences.OnSharedPreferenceChangeListener {
        private static final String TAG = "AlarmPrefsFragment";

        // Keys for the three file-picker preferences

        private static final String KEY_WARNING_URI = "Mp3WarningUri";
        private static final String KEY_ALARM_URI = "Mp3AlarmUri";
        private static final String KEY_FAULT_URI = "Mp3FaultUri";
        private static final String KEY_USE_MP3 = "UseMp3Alarm";

        // Keys for the two dependent checkboxes added by #333
        private static final String KEY_AUDIBLE_ALARM = "AudibleAlarm";
        private static final String KEY_USE_MAX_VOLUME = "UseMaxVolumeForAlerts";
        private static final String KEY_AUDIBLE_WARNING = "AudibleWarning";
        private static final String KEY_WARNING_OVERRIDE_SILENT = "WarningOverrideSilentMode";

        // "Vibrate on ...?" checkboxes - each shown only while its Audible* parent is checked
        private static final String KEY_AUDIBLE_FAULT_WARNING = "AudibleFaultWarning";
        private static final String KEY_VIBRATE_ON_ALARM = "VibrateOnAlarm";
        private static final String KEY_VIBRATE_ON_WARNING = "VibrateOnWarning";
        private static final String KEY_VIBRATE_ON_FAULT = "VibrateOnFault";

        // #295 - SMS settings category - hidden when the Network data source is selected
        private static final String KEY_SMS_CATEGORY = "SMSCategory";
        private static final String KEY_DATA_SOURCE = "DataSource";

        // "Show Raise Alarm Button" checkbox - hidden in Network mode (value is kept)
        private static final String KEY_SHOW_RAISE_ALARM_BUTTON = "ShowRaiseAlarmButton";

        private static final String KEY_SHOW_MUTE_ALARMS_BUTTON = "ShowMuteAlarmsButton";
        private static final String KEY_CANCEL_AUDIBLE_PERIOD = "CancelAudiblePeriod";

        // Request-code constants used with startActivityForResult (legacy path, but we use
        // ActivityResultLauncher instead — these are kept as documentation only).
        private ActivityResultLauncher<Intent> mPickerWarning;
        private ActivityResultLauncher<Intent> mPickerAlarm;
        private ActivityResultLauncher<Intent> mPickerFault;

        @Override
        public void onAttach(@androidx.annotation.NonNull android.content.Context context) {
            super.onAttach(context);
            // Register file-picker launchers as early as possible (onAttach) so they are
            // always ready before onCreatePreferences wires up click listeners.
            // #246: Warnings no longer use the same MP3 file as Alarms - they always use the plain
            // tone beep on the Notification stream.
            if (mPickerAlarm == null) {
                mPickerAlarm = registerForActivityResult(
                        new ActivityResultContracts.StartActivityForResult(),
                        result -> handlePickerResult(result, KEY_ALARM_URI));
            }
            if (mPickerFault == null) {
                mPickerFault = registerForActivityResult(
                        new ActivityResultContracts.StartActivityForResult(),
                        result -> handlePickerResult(result, KEY_FAULT_URI));
            }
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.alarm_prefs, rootKey);
            refreshSoundPickerVisibility();
            refreshSoundSummaries();
            refreshAudibleAlarmSubPrefVisibility();
            refreshAudibleWarningSubPrefVisibility();
            refreshAudibleFaultSubPrefVisibility();
            refreshSmsCategoryVisibility();
            refreshRaiseAlarmButtonVisibility();
            refreshCancelAudiblePeriodVisibility();
            // Wire click listeners for the three file-picker prefs
            // #246: Warning picker disabled - see onAttach() for details.
            // wirePickerPref(KEY_WARNING_URI, mPickerWarning);
            wirePickerPref(KEY_ALARM_URI, mPickerAlarm);
            wirePickerPref(KEY_FAULT_URI, mPickerFault);
        }

        @Override
        public void onResume() {
            super.onResume();
            Log.i(TAG, "AlarmPrefsFragment onResume");
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onPause() {
            super.onPause();
            Log.i(TAG, "AlarmPrefsFragment onPause");
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
            if (KEY_USE_MP3.equals(key)) {
                refreshSoundPickerVisibility();
            }
            if (KEY_AUDIBLE_ALARM.equals(key)) {
                refreshAudibleAlarmSubPrefVisibility();
            }
            if (KEY_AUDIBLE_WARNING.equals(key)) {
                refreshAudibleWarningSubPrefVisibility();
            }
            if (KEY_AUDIBLE_FAULT_WARNING.equals(key)) {
                refreshAudibleFaultSubPrefVisibility();
            }
            if (KEY_DATA_SOURCE.equals(key)) {
                refreshSmsCategoryVisibility();
                refreshRaiseAlarmButtonVisibility();
            }

            if (KEY_SHOW_MUTE_ALARMS_BUTTON.equals(key)) {
                refreshCancelAudiblePeriodVisibility();
            }

            // Forward critical changes to parent activity so it can orchestrate a restart
            if ("SMSAlarm".equals(key)) {
                if (getActivity() instanceof PrefActivity) {
                    ((PrefActivity) getActivity()).notifyUiRestartNeeded();
                }
            }
        }

        // -----------------------------------------------------------------------------------------
        // Helpers

        /**
         * Show/hide "Use Max Volume for Alerts?" and "Vibrate on Alarm?" based on the AudibleAlarm checkbox.
         */
        private void refreshAudibleAlarmSubPrefVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            boolean audibleAlarm = prefs.getBoolean(KEY_AUDIBLE_ALARM, true);
            setPrefVisible(KEY_USE_MAX_VOLUME, audibleAlarm);
            setPrefVisible(KEY_VIBRATE_ON_ALARM, audibleAlarm);
        }

        /**
         * Show/hide "Override Silent Mode for all Warnings?" and "Vibrate on Warning?" based on the AudibleWarning checkbox.
         */
        private void refreshAudibleWarningSubPrefVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            boolean audibleWarning = prefs.getBoolean(KEY_AUDIBLE_WARNING, true);
            setPrefVisible(KEY_WARNING_OVERRIDE_SILENT, audibleWarning);
            setPrefVisible(KEY_VIBRATE_ON_WARNING, audibleWarning);
        }

        /**
         * Show/hide "Vibrate on System Fault?" based on the AudibleFaultWarning checkbox.
         */
        private void refreshAudibleFaultSubPrefVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            boolean audibleFault = prefs.getBoolean(KEY_AUDIBLE_FAULT_WARNING, true);
            setPrefVisible(KEY_VIBRATE_ON_FAULT, audibleFault);
        }

        /**
         * Show/hide "Mute Alarms Period" button based on the show Mute Alarms button checkbox.
         */
        private void refreshCancelAudiblePeriodVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            boolean showMuteAlarmsButton = prefs.getBoolean(KEY_SHOW_MUTE_ALARMS_BUTTON, true);
            setPrefVisible(KEY_CANCEL_AUDIBLE_PERIOD, showMuteAlarmsButton);
        }


        /**
         * #295 - Hide the whole SMS settings category when the Network data source is selected (SMS
         * alerts are not applicable there).  Only visibility changes - the stored SMS values
         * are left untouched, so they are still present if another data source is chosen.
         */
        private void refreshSmsCategoryVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            String dataSource = prefs.getString(KEY_DATA_SOURCE, "SET_FROM_XML");
            setPrefVisible(KEY_SMS_CATEGORY, !"Network".equals(dataSource));
        }

        /**
         * Hide the "Show Raise Alarm Button" checkbox when the Network data source is selected
         * and show it again for any other data source.  Only visibility changes - the stored
         * true/false value is left untouched, so the checkbox shows the same value as before
         * once another data source is chosen.
         */
        private void refreshRaiseAlarmButtonVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            String dataSource = prefs.getString(KEY_DATA_SOURCE, "SET_FROM_XML");
            setPrefVisible(KEY_SHOW_RAISE_ALARM_BUTTON, !"Network".equals(dataSource));
        }

        /**
         * Show/hide the three sound-file pickers based on the UseMp3Alarm checkbox.
         */
        private void refreshSoundPickerVisibility() {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            boolean useMp3 = prefs.getBoolean(KEY_USE_MP3, false);
            // #246: Warning picker disabled - see onAttach() for details.
            // setPrefVisible(KEY_WARNING_URI, useMp3);
            setPrefVisible(KEY_ALARM_URI, useMp3);
            setPrefVisible(KEY_FAULT_URI, useMp3);
        }

        private void setPrefVisible(String key, boolean visible) {
            Preference p = findPreference(key);
            if (p != null) p.setVisible(visible);
        }

        /**
         * Update each picker's summary to show the selected filename (or default text).
         */
        private void refreshSoundSummaries() {
            // #246: Warning picker disabled - see onAttach() for details.
            // refreshOneSummary(KEY_WARNING_URI,
            //         getString(R.string.mp3_warning_sound_summary_default));
            refreshOneSummary(KEY_ALARM_URI,
                    getString(R.string.mp3_alarm_sound_summary_default));
            refreshOneSummary(KEY_FAULT_URI,
                    getString(R.string.mp3_fault_sound_summary_default));
        }

        private void refreshOneSummary(String key, String defaultSummary) {
            Preference p = findPreference(key);
            if (p == null) return;
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            String uriStr = prefs.getString(key, "");
            if (uriStr == null || uriStr.isEmpty()) {
                p.setSummary(defaultSummary);
            } else {
                // Show just the filename portion for readability
                Uri uri = Uri.parse(uriStr);
                String name = uriStr;
                try {
                    android.database.Cursor cursor = requireContext().getContentResolver()
                            .query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                                    null, null, null);
                    if (cursor != null) {
                        if (cursor.moveToFirst()) {
                            name = cursor.getString(0);
                        }
                        cursor.close();
                    }
                } catch (Exception ignored) { /* fall back to raw URI */ }
                p.setSummary(name);
            }
        }

        /**
         * Wire a Preference so a click either:
         * - launches the file picker (if no URI set yet), or
         * - shows a dialog offering "Change file" or "Use bundled sound" (if a URI is already set).
         */
        private void wirePickerPref(String key,
                                    ActivityResultLauncher<Intent> launcher) {
            Preference p = findPreference(key);
            if (p == null) return;

            p.setOnPreferenceClickListener(pref -> {
                SharedPreferences prefs =
                        PreferenceManager.getDefaultSharedPreferences(requireContext());
                String existing = prefs.getString(key, "");
                if (existing == null || existing.isEmpty()) {
                    // No file selected yet — go straight to picker
                    launchPicker(launcher);
                } else {
                    // Already have a file — offer Change or Clear
                    String defaultSummary = getDefaultSummary(key);
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(pref.getTitle())
                            .setMessage(pref.getSummary())
                            .setPositiveButton(R.string.mp3_sound_select_button,
                                    (d, w) -> launchPicker(launcher))
                            .setNegativeButton(R.string.mp3_sound_clear_button,
                                    (d, w) -> clearUri(key, defaultSummary))
                            .setNeutralButton(android.R.string.cancel, null)
                            .show();
                }
                return true;
            });
        }

        private void launchPicker(ActivityResultLauncher<Intent> launcher) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            // Hint to the system file picker to open in the Audio section.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                Uri audioUri = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, audioUri);
            }
            launcher.launch(intent);
        }

        private String getDefaultSummary(String key) {
            if (KEY_WARNING_URI.equals(key))
                return getString(R.string.mp3_warning_sound_summary_default);
            if (KEY_ALARM_URI.equals(key))
                return getString(R.string.mp3_alarm_sound_summary_default);
            if (KEY_FAULT_URI.equals(key))
                return getString(R.string.mp3_fault_sound_summary_default);
            return "";
        }

        /**
         * Clears a stored URI and releases the persistent permission.
         */
        private void clearUri(String key, String defaultSummary) {
            SharedPreferences prefs =
                    PreferenceManager.getDefaultSharedPreferences(requireContext());
            String old = prefs.getString(key, "");
            if (!old.isEmpty()) {
                try {
                    requireContext().getContentResolver().releasePersistableUriPermission(
                            Uri.parse(old),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { /* URI may already be revoked */ }
            }
            prefs.edit().remove(key).apply();
            Preference p = findPreference(key);
            if (p != null) p.setSummary(defaultSummary);
        }

        /**
         * Called by the ActivityResultLauncher when the user picks (or dismisses) a file.
         */
        private void handlePickerResult(androidx.activity.result.ActivityResult result,
                                        String prefKey) {
            if (result.getResultCode() != android.app.Activity.RESULT_OK
                    || result.getData() == null) return;
            Uri uri = result.getData().getData();
            if (uri == null) return;

            // Take a persistent read permission so the URI survives app restarts.
            try {
                requireContext().getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception e) {
                Log.w(TAG,
                        "Could not take persistable URI permission: " + e.getMessage());
            }

            // Save to SharedPreferences
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .edit().putString(prefKey, uri.toString()).apply();

            // Notify PrefActivity directly — the ActivityResultLauncher callback fires before
            // onResume, so the SharedPreferenceChangeListener is not yet re-registered and
            // the normal onSharedPreferenceChanged path is missed.
            if (getActivity() instanceof PrefActivity) {
                ((PrefActivity) getActivity()).notifyPrefChanged();
            }

            refreshOneSummary(prefKey, getDefaultSummary(prefKey));
        }
    }

    public static class LoggingPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.logging_prefs, rootKey);
        }
    }

    public static class AlgorithmSelectionPrefsFragment extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener {
        private PreferenceCategory mSettingsCategory;
        private boolean mBasicMode;
        private boolean mMlAutoSetupRunning;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_main, rootKey);

            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
            mBasicMode = !PreferenceUtils.getBooleanFromXml(prefs, "pref_advanced_mode");
            refreshSettingsCategory();
            syncAlgorithmToggles();
        }

        @Override
        public void onResume() {
            super.onResume();
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
            prefs.registerOnSharedPreferenceChangeListener(this);
            mBasicMode = !PreferenceUtils.getBooleanFromXml(prefs, "pref_advanced_mode");
            refreshSettingsCategory();
            syncAlgorithmToggles();
        }

        @Override
        public void onPause() {
            super.onPause();
            PreferenceManager.getDefaultSharedPreferences(getContext()).unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            if ("pref_advanced_mode".equals(key)) {
                mBasicMode = !PreferenceUtils.getBooleanFromXml(sharedPreferences, key);
                refreshSettingsCategory();
                syncAlgorithmToggles();
                return;
            }

            if (key.equals("CnnAlarmActive") && PreferenceUtils.getBooleanFromXml(sharedPreferences, key)) {
                if (mBasicMode) {
                    startBasicModeMlSetup();
                } else {
                    MlModelManager mm = new MlModelManager(getContext());
                    JSONArray installed = mm.getInstalledModels();
                    if (installed.length() > 0) {
                        boolean anyCompatible = false;
                        for (int i = 0; i < installed.length(); i++) {
                            if (mm.isDeviceCompatible(installed.optJSONObject(i))) {
                                anyCompatible = true;
                                break;
                            }
                        }
                        if (!anyCompatible) {
                            new AlertDialog.Builder(getContext())
                                    .setTitle(R.string.cpu_incompatibility)
                                    .setMessage("None of your installed ML models are compatible with this device's CPU. " +
                                            "You may need to download a 'generic' version of the model if available.")
                                    .setPositiveButton("OK", null)
                                    .show();
                        }
                    }
                }
            }

            if (key.endsWith("Active") || key.equals("FidgetDetectorEnabled")) {
                updateDynamicSettings();
                syncAlgorithmToggles();
            }
        }

        private void syncAlgorithmToggles() {
            if (getContext() == null) {
                return;
            }
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getContext());
            updateTwoStatePreference("OsdAlarmActive", PreferenceUtils.getBooleanFromXml(sp, "OsdAlarmActive"));
            updateTwoStatePreference("FlapAlarmActive", PreferenceUtils.getBooleanFromXml(sp, "FlapAlarmActive"));
            updateTwoStatePreference("CnnAlarmActive", PreferenceUtils.getBooleanFromXml(sp, "CnnAlarmActive"));
            updateTwoStatePreference("HRAlarmActive", PreferenceUtils.getBooleanFromXml(sp, "HRAlarmActive"));
            updateTwoStatePreference("O2SatAlarmActive", PreferenceUtils.getBooleanFromXml(sp, "O2SatAlarmActive"));
            updateTwoStatePreference("FallActive", PreferenceUtils.getBooleanFromXml(sp, "FallActive"));
        }

        private void updateTwoStatePreference(String key, boolean value) {
            Preference pref = findPreference(key);
            if (pref instanceof TwoStatePreference) {
                ((TwoStatePreference) pref).setChecked(value);
            }
        }

        private void updateDynamicSettings() {
            if (mSettingsCategory == null) return;
            mSettingsCategory.removeAll();

            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getContext());

            addSettingLink("Algorithm Voting", "Configure how multiple algorithms work together", VotingPrefsFragment.class.getName());

            if (PreferenceUtils.getBooleanFromXml(sp, "OsdAlarmActive")) {
                addSettingLink("OSD Algorithm Settings", "Core vibration detection parameters", OsdAlgPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "FlapAlarmActive")) {
                addSettingLink("Flap Alarm Settings", "Experimental arm flapping detection", FlapAlgPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "CnnAlarmActive")) {
                addSettingLink("Machine Learning Settings", "Manage models and sensitivity", MlAlgPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "HRAlarmActive")) {
                addSettingLink("Heart Rate Settings", "Threshold and adaptive alarms", HrAlgPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "O2SatAlarmActive")) {
                addSettingLink("O2 Saturation Settings", "Oxygen saturation alarm levels", O2SatPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "FallActive")) {
                addSettingLink("Fall Detection Settings", "Fall detection sensitivity", FallAlgPrefsFragment.class.getName());
            }
            if (PreferenceUtils.getBooleanFromXml(sp, "FidgetDetectorEnabled")) {
                addSettingLink("Fidget Settings", "Configure fidget detector parameters", FidgetAlgPrefsFragment.class.getName());
            }
        }

        private void addSettingLink(String title, String summary, String fragmentClass) {
            Preference pref = new Preference(getPreferenceManager().getContext());
            pref.setTitle(title);
            pref.setSummary(summary);
            pref.setFragment(fragmentClass);
            mSettingsCategory.addPreference(pref);
        }

        private void refreshSettingsCategory() {
            PreferenceScreen screen = getPreferenceScreen();
            if (screen == null) return;

            Preference basicInfo = findPreference("pref_basic_mode_info");
            if (basicInfo != null) {
                basicInfo.setVisible(mBasicMode);
            }

            if (mBasicMode) {
                if (mSettingsCategory != null) {
                    screen.removePreference(mSettingsCategory);
                    mSettingsCategory = null;
                }
            } else {
                if (mSettingsCategory == null) {
                    mSettingsCategory = new PreferenceCategory(getPreferenceManager().getContext());
                    mSettingsCategory.setTitle("Algorithm settings");
                    screen.addPreference(mSettingsCategory);
                }
                updateDynamicSettings();
            }
        }

        private void startBasicModeMlSetup() {
            if (mMlAutoSetupRunning || getContext() == null) {
                return;
            }
            mMlAutoSetupRunning = true;

            MlAutoConfigurator.Options options = new MlAutoConfigurator.Options();
            options.showSuccessDialog = false;
            options.onFlowComplete = () -> {
                mMlAutoSetupRunning = false;
                syncAlgorithmToggles();
            };
            options.onMlDisabled = () -> {
                SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getContext());
                sp.edit().putBoolean("CnnAlarmActive", false).apply();
                updateTwoStatePreference("CnnAlarmActive", false);
                mMlAutoSetupRunning = false;
            };

            MlAutoConfigurator.configure(this, options);
        }
    }

    public static class VotingPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_voting, rootKey);
        }
    }

    public static class OsdAlgPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_osd, rootKey);
        }
    }

    public static class FlapAlgPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_flap, rootKey);
        }
    }

    public static class MlAlgPrefsFragment extends PreferenceFragmentCompat {
        private MlModelManager mMm;
        private OsdUtil mOsdUtil;
        private AlertDialog mProgressDialog;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_ml, rootKey);
            mMm = new MlModelManager(getContext());
            mOsdUtil = new OsdUtil(getContext(), new Handler(Looper.getMainLooper()));

            configureThresholdPreference(
                    MlModelManager.PREF_ML_ACCEL_STD_THRESHOLD_PCT,
                    MlModelManager.DEFAULT_ML_ACCEL_STD_THRESHOLD_PCT,
                    MlModelManager.PREF_ML_ACCEL_STD_THRESHOLD_USER_SET);
            configureThresholdPreference(
                    MlModelManager.PREF_ML_SEIZURE_PROB_THRESHOLD_PCT,
                    MlModelManager.DEFAULT_ML_SEIZURE_PROB_THRESHOLD_PCT,
                    MlModelManager.PREF_ML_SEIZURE_PROB_THRESHOLD_USER_SET);

            Preference addPref = findPreference("add_ml_model");
            if (addPref != null) {
                addPref.setOnPreferenceClickListener(pref -> {
                    showAvailableModelsDialog();
                    return true;
                });
            }

            refreshInstalledModelsList();
        }

        private void configureThresholdPreference(String key, String defaultValue, String userSetFlagKey) {
            EditTextPreference pref = findPreference(key);
            if (pref == null) {
                return;
            }
            pref.setOnPreferenceChangeListener((p, newValue) -> {
                if (getContext() == null) {
                    return false;
                }
                String original = newValue == null ? "" : String.valueOf(newValue).trim();
                String sanitized = sanitizePercent(original, defaultValue);
                SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(getContext());
                sp.edit().putBoolean(userSetFlagKey, true).apply();
                if (!sanitized.equals(original)) {
                    pref.setText(sanitized);
                    return false;
                }
                return true;
            });
        }

        private String sanitizePercent(Object value, String fallback) {
            String raw = value == null ? fallback : String.valueOf(value).trim();
            try {
                double parsed = Double.parseDouble(raw);
                if (parsed < 0.0) parsed = 0.0;
                if (parsed > 100.0) parsed = 100.0;
                if (Math.abs(parsed - Math.rint(parsed)) < 0.0001) {
                    return Integer.toString((int) Math.rint(parsed));
                }
                return String.format(java.util.Locale.US, "%.2f", parsed)
                        .replaceAll("0+$", "")
                        .replaceAll("\\.$", "");
            } catch (Exception ignored) {
                return fallback;
            }
        }

        private void refreshInstalledModelsList() {
            PreferenceCategory category = findPreference("installed_models_category");
            if (category == null) return;

            category.removeAll();
            JSONArray installed = mMm.getInstalledModels();

            if (installed.length() == 0) {
                Preference empty = new Preference(getContext());
                empty.setTitle("No models installed");
                empty.setSummary("Click 'Add ML Model' below to download one.");
                empty.setSelectable(false);
                category.addPreference(empty);
            }

            for (int i = 0; i < installed.length(); i++) {
                try {
                    JSONObject m = installed.getJSONObject(i);
                    String label = "ML" + (i + 1);
                    category.addPreference(new MlModelPreference(getContext(), m, label, mMm, this::refreshInstalledModelsList));
                } catch (Exception ignored) {
                }
            }
        }

        private void showProgressDialog(String title, String message) {
            if (getContext() == null) return;
            View content = LayoutInflater.from(getContext()).inflate(R.layout.dialog_progress, null);
            TextView messageView = content.findViewById(R.id.progress_message);
            if (messageView != null) {
                messageView.setText(message);
            }
            mProgressDialog = new MaterialAlertDialogBuilder(getContext())
                    .setTitle(title)
                    .setView(content)
                    .setCancelable(false)
                    .show();
        }

        private void dismissProgressDialog() {
            if (mProgressDialog != null) {
                mProgressDialog.dismiss();
                mProgressDialog = null;
            }
        }

        private void showAvailableModelsDialog() {
            if (!mOsdUtil.isNetworkConnected()) {
                new AlertDialog.Builder(getContext())
                        .setTitle(R.string.no_connection)
                        .setMessage(R.string.you_must_be_connected_to_the_internet_to_browse_and_download_ml_models)
                        .setPositiveButton("OK", null)
                        .show();
                return;
            }

            showProgressDialog("Checking Server", "Fetching available models...");
            mMm.getMlModelIndex(arr -> {
                dismissProgressDialog();
                if (arr == null) {
                    new AlertDialog.Builder(getContext())
                            .setTitle("Connection Error")
                            .setMessage(R.string.failed_to_fetch_the_list_of_available_models_from_the_server_please_check_your_internet_connection)
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }

                List<String> names = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    boolean isCompatible = mMm.isDeviceCompatible(obj);
                    String label = obj.optString("name", "Unknown");
                    if (obj.optBoolean("recommended", false)) label += " (Recommended)";
                    if (!isCompatible) label += " [INCOMPATIBLE]";
                    names.add(label);
                }

                new AlertDialog.Builder(getContext())
                        .setTitle(R.string.select_model_to_download)
                        .setAdapter(new ArrayAdapter<String>(getContext(), android.R.layout.simple_list_item_2, android.R.id.text1, names) {
                            @Override
                            public View getView(int pos, View convert, ViewGroup parent) {
                                View v = super.getView(pos, convert, parent);
                                JSONObject obj = arr.optJSONObject(pos);
                                ((TextView) v.findViewById(android.R.id.text1)).setText(names.get(pos));
                                ((TextView) v.findViewById(android.R.id.text2)).setText(obj.optString("description", "No description available."));

                                boolean isCompatible = mMm.isDeviceCompatible(obj);
                                if (!isCompatible) {
                                    ((TextView) v.findViewById(android.R.id.text1)).setTextColor(0xFFFF0000);
                                } else {
                                    // Reset to default color if compatible
                                    ((TextView) v.findViewById(android.R.id.text1)).setTextColor(
                                            MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnSurface)
                                    );
                                }
                                return v;
                            }
                        }, (dialog, which) -> {
                            JSONObject selected = arr.optJSONObject(which);
                            if (!mMm.isDeviceCompatible(selected)) {
                                new AlertDialog.Builder(getContext())
                                        .setTitle(R.string.compatibility_warning)
                                        .setMessage(R.string.this_model_is_marked_as_incompatible_with_your_device_s_cpu_and_will_likely_crash_if_used_download_anyway)
                                        .setPositiveButton("Download", (d, w) -> downloadModel(selected))
                                        .setNegativeButton("Cancel", null)
                                        .show();
                            } else {
                                downloadModel(selected);
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        }

        private void downloadModel(JSONObject modelInfo) {
            String modelName = modelInfo.optString("name", "Model");
            showProgressDialog("Downloading", modelName);
            mMm.downloadAndInstallModel(modelInfo, (success, file) -> {
                dismissProgressDialog();
                getActivity().runOnUiThread(() -> {
                    if (success) {
                        refreshInstalledModelsList();
                        Toast.makeText(getContext(), R.string.model_installed_successfully, Toast.LENGTH_SHORT).show();
                    } else {
                        new AlertDialog.Builder(getContext())
                                .setTitle("Download Failed")
                                .setMessage("Failed to download " + modelName + ". Please check your internet connection and try again.")
                                .setPositiveButton("OK", null)
                                .show();
                    }
                });
            });
        }
    }

    private static class MlModelPreference extends Preference {
        private final JSONObject mModel;
        private final String mLabel;
        private final MlModelManager mMm;
        private final Runnable mOnDeleted;

        public MlModelPreference(Context context, JSONObject model, String label, MlModelManager mm, Runnable onDeleted) {
            super(context);
            mModel = model;
            mLabel = label;
            mMm = mm;
            mOnDeleted = onDeleted;
            setLayoutResource(R.layout.ml_model_list_item);
            setTitle(label + ": " + model.optString("name", "Unknown Model"));
            setSummary("v" + model.optString("version", "?") + " (" + model.optString("size", "?") + ")");
        }

        @Override
        public void onBindViewHolder(androidx.preference.PreferenceViewHolder holder) {
            super.onBindViewHolder(holder);
            TextView title = (TextView) holder.findViewById(R.id.model_name);
            TextView details = (TextView) holder.findViewById(R.id.model_details);
            ImageButton delete = (ImageButton) holder.findViewById(R.id.delete_button);

            boolean isCompatible = mMm.isDeviceCompatible(mModel);
            String titleText = mLabel + ": " + mModel.optString("name", "Unknown");
            if (!isCompatible) {
                titleText += " [INCOMPATIBLE]";
                title.setTextColor(0xFFFF0000);
            }
            title.setText(titleText);

            details.setText("Version: " + mModel.optString("version", "?") + " | Size: " + mModel.optString("size", "?"));

            delete.setOnClickListener(v -> {
                new AlertDialog.Builder(getContext())
                        .setTitle("Delete Model " + mLabel + "?")
                        .setMessage("Are you sure you want to remove " + mModel.optString("name") + "?")
                        .setPositiveButton("Delete", (dialog, which) -> {
                            mMm.deleteModel(mModel.optString("fname"));
                            mOnDeleted.run();
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        }
    }

    public static class HrAlgPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_hr, rootKey);
        }
    }

    public static class O2SatPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_o2, rootKey);
        }
    }

    public static class FallAlgPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_fall, rootKey);
        }
    }

    public static class FidgetAlgPrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.sd_prefs_fidget, rootKey);
        }
    }

    public static class PebbleDatasourcePrefsFragment extends PreferenceFragmentCompat {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.pebble_datasource_prefs, rootKey);
        }
    }

    // NOT USED: this fragment is no longer reachable. It was removed from preference_headers.xml
    // in commit 1b3f518 (2026-02-22); the network settings are now inflated into DataSourcePrefsFragment,
    // which holds the live Authenticate and ServerIP listeners (setupNetworkPreferenceListeners()).
    // Safe to delete once the Authenticate fix is confirmed working.
    public static class NetworkDatasourcePrefsFragment extends PreferenceFragmentCompat {
        String serverIp;
        String TAG = "NetworkDatasourcePrefsFragment";

        @Override
        public void onResume() {
            super.onResume();
            Log.i(TAG, "onResume called");
        }
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Log.i(TAG, "onCreatePreferences: NetworkDatasourcePrefsFragment");
            setPreferencesFromResource(R.xml.network_datasource_prefs, rootKey);

            // Add click listener to ServerIP preference to handle authentication
            EditTextPreference serverIpPref = findPreference("ServerIP");
            Log.d(TAG, "onCreatePreferences: serverIpPref = " + serverIpPref);
            if (serverIpPref != null) {
                serverIpPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    Log.d(TAG, "onPreferenceChange: newValue = " + newValue);
                    serverIp = newValue.toString();

                    // Perform a connection check similar to the onboarding activity
                    new Thread(() -> {
                        Log.d(TAG, "Checking connection to server: " + serverIp);
                        try {
                            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(
                                    "http://" + serverIp + ":8080/data").openConnection();
                            connection.setConnectTimeout(5000);
                            connection.setReadTimeout(5000);
                            connection.setRequestMethod("GET");
                            int responseCode = connection.getResponseCode();
                            connection.disconnect();

                            if (responseCode != 200) {
                                requireActivity().runOnUiThread(() ->
                                        Toast.makeText(requireContext(), "Could not reach server (Response: " + responseCode + ")", Toast.LENGTH_SHORT).show());
                            }
                        } catch (Exception e) {
                            requireActivity().runOnUiThread(() ->
                                    Toast.makeText(requireContext(), "Could not reach server", Toast.LENGTH_SHORT).show());
                        }
                    }).start();

                    return true;
                });
            }

            Preference authPref = findPreference("Authenticate");
            Log.d(TAG, "onCreatePreferences: authPref = " + authPref);
            if (authPref != null) {
                authPref.setOnPreferenceClickListener(pref -> {
                    Log.i(TAG," Authenticate button clicked");
                    EditTextPreference p = findPreference("ServerIP");
                    if (p != null) {
                        serverIp = p.getText();
                    }
                    Log.i(TAG," Authenticate button clicked, serverIp: " + serverIp);
                    showPinEntryDialog(serverIp);
                    return true;
                });
            } else {
                Log.e(TAG," Authenticate preference not found");
            }
        }

        private void showPinEntryDialog(String serverIp) {
            Log.i(TAG,"showPinEntryDialog called with serverIp: " + serverIp);
            PinEntryDialog dialog = PinEntryDialog.newInstance(serverIp, new PinEntryDialog.PinEntryListener() {
                @Override
                public void onPinEntrySuccess(String token) {
                    Log.i(TAG, "PIN entry successful - token obtained");
                    Toast.makeText(requireContext(), "Authentication successful!", Toast.LENGTH_SHORT).show();
                }
            
                @Override
                public void onPinEntryCancelled() {
                    Log.i(TAG, "PIN entry cancelled by user");
                    Toast.makeText(requireContext(), "Authentication cancelled", Toast.LENGTH_SHORT).show();
            
                    // Clear the ServerIP since authentication was cancelled
                    EditTextPreference serverIpPref = findPreference("ServerIP");
                    if (serverIpPref != null) {
                        serverIpPref.setText("");
                    }
                }
            });
            dialog.show(getChildFragmentManager(), "PinEntryDialog");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mUtil != null) {
            Log.i(TAG, "onDestroy()");
            mUtil.writeMemoryLog("PrefActivity.onDestroy");
        }
    }
}
