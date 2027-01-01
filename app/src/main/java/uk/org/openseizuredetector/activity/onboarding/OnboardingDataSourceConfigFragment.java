package uk.org.openseizuredetector.activity.onboarding;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import uk.org.openseizuredetector.data.logging.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.activity.bluetooth.BLEScanActivity;
import uk.org.openseizuredetector.pairing.PinEntryDialog;
import uk.org.openseizuredetector.pairing.PairingPayload;
import uk.org.openseizuredetector.pairing.ServerPairing;
import uk.org.openseizuredetector.discovery.OsdDiscoveryDialog;
import uk.org.openseizuredetector.discovery.OsdServiceDiscovery;
import uk.org.openseizuredetector.utils.LocalNetworkPermission;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

/**
 * Data Source configuration page - configure the selected data source
 *
 * This fragment displays configuration options based on the selected data source:
 * - PineTime: Show scan and firmware update buttons
 * - Garmin: Show installation instructions
 * - Network: Show IP address input field
 * - Phone: Show demo mode information
 * - Other: Show settings instructions
 *
 */
public class OnboardingDataSourceConfigFragment extends Fragment {
    private static final String TAG = "OnboardingDataSourceConfig";

    private SharedPreferences mPrefs;
    private ScrollView mScrollView;
    private LinearLayout mConfigContainer;
    private View mMainView;

    // Store references to all inflated config views
    private View mPineTimeConfigView;
    private View mGarminConfigView;
    private View mNetworkConfigView;
    private View mPhoneConfigView;
    private View mOtherConfigView;

    // Track current data source to avoid unnecessary updates
    private String mCurrentDataSource = null;
    private String mLastValidatedIp = null;

    private ActivityResultLauncher<Intent> mPineTimeUpdaterLauncher;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Register for the result of the PineTime Updater activity
        mPineTimeUpdaterLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    Log.d(TAG, "onActivityResult - resultCode: " + result.getResultCode());
                    if (result.getResultCode() == android.app.Activity.RESULT_OK) {
                        Intent data = result.getData();
                        if (data != null && data.hasExtra("mac_address")) {
                            String macAddress = data.getStringExtra(getString(R.string.mac_address));
                            if (macAddress != null && !macAddress.isEmpty()) {
                                Log.i(TAG, "Received MAC address from PineTime Updater: " + macAddress);

                                // Save the MAC address to SharedPreferences
                                SharedPreferences.Editor editor = mPrefs.edit();
                                editor.putString("BLE_Device_Addr", macAddress);
                                // The updater does not provide the device name, so we'll use a placeholder.
                                // The name will be updated on the next connection.
                                editor.putString("BLE_Device_Name", getString(R.string.pinetime_device_name_placeholder));
                                editor.apply();

                                // Refresh the display to show the new device
                                refreshPineTimeDisplay();

                                Log.i(TAG, "BLE device address updated: " + macAddress);
                            }
                        }
                    }
                });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        mMainView = inflater.inflate(R.layout.fragment_onboarding_datasource_config, container, false);

        mPrefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        mScrollView = mMainView.findViewById(R.id.config_scrollview);
        mConfigContainer = mMainView.findViewById(R.id.config_container);

        // Inflate all configuration views in onCreate
        mPineTimeConfigView = inflater.inflate(R.layout.fragment_onboarding_datasource_config_pinetime, mConfigContainer, false);
        mGarminConfigView = inflater.inflate(R.layout.fragment_onboarding_datasource_config_garmin, mConfigContainer, false);
        mNetworkConfigView = inflater.inflate(R.layout.fragment_onboarding_datasource_config_network, mConfigContainer, false);
        mPhoneConfigView = inflater.inflate(R.layout.fragment_onboarding_datasource_config_phone, mConfigContainer, false);
        mOtherConfigView = inflater.inflate(R.layout.fragment_onboarding_datasource_config_other, mConfigContainer, false);

        // Configure event listeners for each view type
        //configurePineTimeConfig(mPineTimeConfigView);
        //configureNetworkConfig(mNetworkConfigView);

        return mMainView;
    }

    @Override
    public void onResume() {
        super.onResume();

        // Get the currently selected data source
        String dataSource = mPrefs.getString("DataSource", "SET_FROM_XML");

        // Always update the displayed config to match the current datasource preference
        // This ensures we show the correct config even if user changed datasource and returned
        Log.i(TAG, "onResume - Current data source: " + dataSource + ", Previously shown: " + mCurrentDataSource);

        // Clear the container and add the appropriate config view
        mConfigContainer.removeAllViews();

        // Update mCurrentDataSource to reflect what we're about to display
        mCurrentDataSource = dataSource;

        switch (dataSource) {
            case "BLE2":
                configurePineTimeConfig(mPineTimeConfigView);
                mConfigContainer.addView(mPineTimeConfigView);
                // Refresh the selected device display and check PineTime Updater status
                refreshPineTimeDisplay();
                checkPineTimeUpdaterStatusOnDisplay();
                break;
            case "Garmin":
                mConfigContainer.addView(mGarminConfigView);
                // There is no configuration for Garmin so enable next button straight away.
                Log.d(TAG,"onResume() - Garmin datasource selected, so enabling Next button");
                enableNextButton();
                break;
            case "Network":
                configureNetworkConfig(mNetworkConfigView);
                mConfigContainer.addView(mNetworkConfigView);
                break;
            case "Phone":
                mConfigContainer.addView(mPhoneConfigView);
                Log.d(TAG,"onResume() - Phone datasource selected, so enabling Next button");
                // There is no configuration for phone datasource, so enable the Next button straight away.
                enableNextButton();
                break;
            default:
                mConfigContainer.addView(mOtherConfigView);
        }
    }

    /**
     * Refresh the PineTime device display
     */
    private void refreshPineTimeDisplay() {
        TextView tvSelectedDevice = mPineTimeConfigView.findViewById(R.id.tv_selected_device);
        if (tvSelectedDevice != null) {
            updateSelectedDeviceDisplay(tvSelectedDevice);
        } else {
            disableNextButton();
        }
    }

    /**
     * Configure PineTime configuration: set up scan and firmware update buttons
     */
    private void configurePineTimeConfig(View configView) {
        MaterialButton btnInstallUpdater = configView.findViewById(R.id.btn_install_pinetime_updater);
        MaterialButton btnUpdate = configView.findViewById(R.id.btn_update_pinetime);
        MaterialButton btnScan = configView.findViewById(R.id.btn_scan_pinetime);
        TextView tvUpdaterStatus = configView.findViewById(R.id.tv_updater_status);
        TextView tvSelectedDevice = configView.findViewById(R.id.tv_selected_device);

        // Install Updater button - open Google Play Store
        btnInstallUpdater.setOnClickListener(v -> {
            Log.i(TAG, "Install PineTime Updater button clicked");
            launchGooglePlayStore(getString(R.string.pinetime_updater_package));
        });

        // Display currently selected device if available
        updateSelectedDeviceDisplay(tvSelectedDevice);

        // Scan button
        btnScan.setOnClickListener(v -> {
            Log.i(TAG, "Scan PineTime button clicked");
            Intent intent = new Intent(requireActivity(), BLEScanActivity.class);
            startActivity(intent);
        });

        // Firmware Update button
        btnUpdate.setOnClickListener(v -> {
            Log.i(TAG, "Update PineTime firmware button clicked");
            launchPineTimeUpdater();
        });
    }

    /**
     * Check if PineTime Updater app is installed and update UI accordingly
     * Called automatically when the PineTime config is displayed
     */
    private void checkPineTimeUpdaterStatusOnDisplay() {
        MaterialButton btnInstallUpdater = mPineTimeConfigView.findViewById(R.id.btn_install_pinetime_updater);
        MaterialButton btnUpdate = mPineTimeConfigView.findViewById(R.id.btn_update_pinetime);
        TextView tvUpdaterStatus = mPineTimeConfigView.findViewById(R.id.tv_updater_status);

        if (btnInstallUpdater == null || btnUpdate == null || tvUpdaterStatus == null) {
            Log.w(TAG, "PineTime config views not found");
            return;
        }

        String pineTimePackageName = getString(R.string.pinetime_updater_package);

        try {
            boolean isInstalled = false;
            try {
                requireActivity().getPackageManager().getPackageInfo(pineTimePackageName, 0);
                isInstalled = true;
            } catch (PackageManager.NameNotFoundException e) {
                isInstalled = false;
            }

            if (isInstalled) {
                // Updater app is installed
                tvUpdaterStatus.setText(requireContext().getString(R.string.onboarding_pinetime_config_updater_installed));
                tvUpdaterStatus.setTextColor(requireContext().getColor(android.R.color.holo_green_dark));

                btnInstallUpdater.setVisibility(View.GONE);

                // Enable firmware update button
                btnUpdate.setEnabled(true);

                Log.i(TAG, "PineTime Updater app is installed");
            } else {
                // Updater app is not installed
                tvUpdaterStatus.setText(requireContext().getString(R.string.onboarding_pinetime_config_updater_not_installed));
                tvUpdaterStatus.setTextColor(requireContext().getColor(android.R.color.holo_red_light));

                btnInstallUpdater.setVisibility(View.VISIBLE);

                // Disable firmware update button
                btnUpdate.setEnabled(false);

                Log.i(TAG, "PineTime Updater app is not installed");
            }
        } catch (Exception ex) {
            Log.e(TAG, "Error checking PineTime Updater status: " + ex.toString());
            tvUpdaterStatus.setText(requireContext().getString(R.string.onboarding_pinetime_config_error_checking));
            tvUpdaterStatus.setTextColor(requireContext().getColor(android.R.color.holo_orange_light));
        }
    }

    /**
     * Launch Google Play Store to install the PineTime Updater app
     */
    private void launchGooglePlayStore(String packageName) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(android.net.Uri.parse("https://play.google.com/store/apps/details?id=" + packageName));
            startActivity(intent);
        } catch (Exception ex) {
            Log.e(TAG, "Error launching Google Play Store: " + ex.toString());
            Toast.makeText(requireContext(), getString(R.string.cannot_open_google_play), Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Update the TextView to show the currently selected BLE device
     */
    private void updateSelectedDeviceDisplay(TextView tvSelectedDevice) {
        String deviceName = mPrefs.getString("BLE_Device_Name", null);
        String deviceAddr = mPrefs.getString("BLE_Device_Addr", null);

        Log.d(TAG,"updateSelectedDeviceDisplay() - deviceName="+deviceName+", deviceAddr="+deviceAddr);

        if (deviceName != null && deviceAddr != null && !deviceName.equals("") && !deviceAddr.equals("")) {
            String displayText = getString(R.string.pinetime_device_display_format, deviceName, deviceAddr);
            tvSelectedDevice.setText(displayText);
            tvSelectedDevice.setTextColor(requireContext().getColor(android.R.color.holo_green_dark));
            Log.d(TAG,"updateSelectedDeviceDisplay() - Device selected, so enabling next button");
            enableNextButton();
        } else {
            tvSelectedDevice.setText(getString(R.string.onboarding_pinetime_config_no_device_selected));
            tvSelectedDevice.setTextColor(requireContext().getColor(android.R.color.holo_orange_light));
            Log.d(TAG,"updateSelectedDeviceDisplay() - No Device selected, so disabling next button");
            disableNextButton();
        }
    }

    /**
     * Configure Network configuration: IP address input with server validation
     */
    private void configureNetworkConfig(View configView) {
        TextInputLayout ipInputLayout = configView.findViewById(R.id.ip_address_input_layout);
        EditText ipInput = configView.findViewById(R.id.ip_address_input);
        TextView validationText = configView.findViewById(R.id.ip_validation_text);
        MaterialButton retryButton = configView.findViewById(R.id.btn_retry_validation);
        MaterialButton btnAuthenticate = configView.findViewById(R.id.btn_authenticate);

        // "Find my OSD phone" - searches the local network and fills in the address.
        addFindDeviceButton(ipInputLayout, ipInput);

        // Load saved IP if available
        String savedIp = mPrefs.getString("NetworkIP", "");
        if (!savedIp.isEmpty()) {
            ipInput.setText(savedIp);
            // We do not validate the IP address, so we can support hostnames as well.
            // Validate the saved IP on fragment load
            //if (isValidIpAddress(savedIp)) {
            //    validationText.setText(getString(R.string.validating_server));
            //    validationText.setTextColor(requireContext().getColor(android.R.color.darker_gray));
            //    validateServer(savedIp, validationText, retryButton);
            //}
            validateServer(savedIp, validationText, retryButton);
        }

        // No address yet: look for the transmitting phone ourselves.
        if (savedIp.isEmpty()) {
            startAutoDiscovery(ipInput);
        }

        // Validate IP address as user types
        ipInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String ip = s.toString().trim();
                retryButton.setVisibility(View.GONE);

                if (ip.isEmpty()) {
                    ipInputLayout.setError(null);
                    validationText.setText(getString(R.string.enter_ip_address_prompt));
                    validationText.setTextColor(requireContext().getColor(android.R.color.darker_gray));
                    disableNextButton();
                    if (btnAuthenticate != null) {
                        btnAuthenticate.setVisibility(View.GONE);
                    }
                    setPairingOptionsVisible(false);
                }  else {
                    validateServer(ip, validationText, retryButton);
                }
                /**
                 * // We no longer check for a valid IP address so that we can support hostnames as well as ip addresses.
                 * else if (isValidIpAddress(ip)) {
                 *     ipInputLayout.setError(null);
                 *     validationText.setText(getString(R.string.validating_server));
                 *     validationText.setTextColor(requireContext().getColor(android.R.color.darker_gray));
                 *     validateServer(ip, validationText, retryButton);
                 * } else {
                 *     ipInputLayout.setError(getString(R.string.invalid_ip_address_format));
                 *     validationText.setText(getString(R.string.enter_valid_ip_address));
                 *     validationText.setTextColor(requireContext().getColor(android.R.color.holo_orange_light));
                 *     disableNextButton();
                 * }
                 *  */
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        retryButton.setOnClickListener(v -> {
            String ip = ipInput.getText().toString().trim();
            /*
            We no longer check for a valid IP address so that we can support hostnames as well as ip addresses.
            if (isValidIpAddress(ip)) {
                validationText.setText(getString(R.string.validating_server));
                validationText.setTextColor(requireContext().getColor(android.R.color.darker_gray));
                retryButton.setVisibility(View.GONE);
                validateServer(ip, validationText, retryButton);
            }
            */
            validateServer(ip, validationText, retryButton);
        });

        if (btnAuthenticate != null) {
            btnAuthenticate.setOnClickListener(v -> {
                if (mLastValidatedIp != null) {
                    showPinEntryDialog(mLastValidatedIp, btnAuthenticate);
                }
            });
        }

        // QR-code pairing: the same credential as the PIN, so the host is then validated the same way.
        ServerPairing.Callback onPaired = payload -> onQrPaired(payload, ipInput, validationText, retryButton);
        MaterialButton btnScanQr = configView.findViewById(R.id.btn_scan_qr);
        MaterialButton btnTypeCode = configView.findViewById(R.id.btn_type_pairing_code);
        btnScanQr.setOnClickListener(v -> ServerPairing.scan(requireContext(), onPaired));
        btnTypeCode.setOnClickListener(v -> ServerPairing.typeCode(requireContext(), onPaired));
    }

    /**
     * A pairing code was confirmed: store the credential, then validate the host with it.
     */
    private void onQrPaired(PairingPayload payload, EditText ipInput, TextView validationText,
                            MaterialButton retryButton) {
        Log.i(TAG, "onQrPaired(): paired with " + payload.host);
        ServerPairing.save(requireContext(), payload);
        mPrefs.edit().putString("ServerIP", payload.host).putString("NetworkIP", payload.host).apply();
        setPairingOptionsVisible(false);
        if (payload.host.equals(ipInput.getText().toString().trim())) {
            validateServer(payload.host, validationText, retryButton);
        } else {
            // Changing the text runs the watcher, which validates the host.
            ipInput.setText(payload.host);
        }
    }

    /** The QR-code, PIN and typed-code options are offered only when the host needs a credential. */
    private void setPairingOptionsVisible(boolean visible) {
        if (mNetworkConfigView == null) return;
        int state = visible ? View.VISIBLE : View.GONE;
        View pinEntry = mNetworkConfigView.findViewById(R.id.btn_authenticate);
        if (pinEntry != null) {
            pinEntry.setVisibility(state);
        }
        View scan = mNetworkConfigView.findViewById(R.id.btn_scan_qr);
        if (scan != null) scan.setVisibility(state);
        // Hide the "type code" option if the QR-code option is available, because it's a bit more work for the user - we show the PIN entry option instead.
        // View typeCode = mNetworkConfigView.findViewById(R.id.btn_type_pairing_code);
        // if (typeCode != null) typeCode.setVisibility(state);
    }

    // ---- automatic search for the transmitting phone ----

    private static final long AUTO_FIND_WAIT_MS = 4000;        // after the first phone is found
    private static final long AUTO_FIND_GIVE_UP_MS = 30000;
    private OsdServiceDiscovery mAutoDiscovery;
    private final Handler mAutoHandler = new Handler(Looper.getMainLooper());
    private final java.util.Map<String, OsdServiceDiscovery.OsdService> mAutoFound =
            new java.util.LinkedHashMap<>();

    /**
     * Searches the network quietly while the address field is empty.  If exactly one OSD phone is
     * found, its address is filled in (and checked like a typed one); if there are several, or none,
     * nothing changes and the "Find my OSD phone" button is there as before.
     */
    private void startAutoDiscovery(final EditText ipInput) {
        if (!LocalNetworkPermission.isGranted(requireContext())) return;
        stopAutoDiscovery();
        mAutoFound.clear();
        final Runnable decide = () -> {
            stopAutoDiscovery();
            if (!isAdded()) return;
            if (mAutoFound.size() == 1 && ipInput.getText().toString().trim().isEmpty()) {
                OsdServiceDiscovery.OsdService only = mAutoFound.values().iterator().next();
                OsdDiscoveryDialog.rememberChoice(requireContext(), only);
                ipInput.setText(only.host);
                ipInput.setSelection(ipInput.getText().length());
                Toast.makeText(requireContext(),
                        getString(R.string.discovery_auto_filled, only.name), Toast.LENGTH_LONG).show();
            }
        };
        mAutoDiscovery = new OsdServiceDiscovery(requireContext().getApplicationContext(),
                new OsdServiceDiscovery.Listener() {
                    @Override
                    public void onServiceFound(final OsdServiceDiscovery.OsdService service) {
                        mAutoHandler.post(() -> {
                            boolean first = mAutoFound.isEmpty();
                            mAutoFound.put(service.name, service);
                            if (first) mAutoHandler.postDelayed(decide, AUTO_FIND_WAIT_MS);
                        });
                    }

                    @Override
                    public void onServiceLost(final String name) {
                        mAutoHandler.post(() -> mAutoFound.remove(name));
                    }

                    @Override
                    public void onError(String message) {
                        // Quiet by design: the Find button reports problems when it is used.
                    }
                });
        mAutoDiscovery.start();
        mAutoHandler.postDelayed(this::stopAutoDiscovery, AUTO_FIND_GIVE_UP_MS);
    }

    private void stopAutoDiscovery() {
        if (mAutoDiscovery != null) {
            mAutoDiscovery.stop();
            mAutoDiscovery = null;
        }
        mAutoHandler.removeCallbacksAndMessages(null);
    }

    @Override
    public void onDestroyView() {
        stopAutoDiscovery();
        super.onDestroyView();
    }

    /**
     * Adds a "Find my OSD phone on the network" button below the address field. Choosing a phone
     * from the list fills in its IP address, which then goes through the normal validation.
     */
    private void addFindDeviceButton(TextInputLayout ipInputLayout, EditText ipInput) {
        final Runnable openList = () -> OsdDiscoveryDialog.show(requireActivity(), service -> {
            OsdDiscoveryDialog.rememberChoice(requireContext(), service);
            ipInput.setText(service.host);
            ipInput.setSelection(ipInput.getText().length());
        });

        ViewGroup parent = (ViewGroup) ipInputLayout.getParent();
        if (parent instanceof LinearLayout) {
            MaterialButton button = new MaterialButton(requireContext(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            button.setText(R.string.discovery_find_button);
            button.setOnClickListener(v -> openList.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            parent.addView(button, parent.indexOfChild(ipInputLayout) + 1, lp);
        } else {
            // Unexpected layout: fall back to a search icon inside the text field.
            ipInputLayout.setEndIconMode(TextInputLayout.END_ICON_CUSTOM);
            ipInputLayout.setEndIconDrawable(android.R.drawable.ic_menu_search);
            ipInputLayout.setEndIconContentDescription(getString(R.string.discovery_find_button));
            ipInputLayout.setEndIconOnClickListener(v -> openList.run());
        }
    }

    /**
     * Validate IP address format
     */
    private boolean isValidIpAddress(String ip) {
        // Check if it's a valid IPv4 address
        String ipv4Pattern = "^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$";
        if (!ip.matches(ipv4Pattern)) {
            return false;
        }

        // Check that each octet is between 0-255
        String[] parts = ip.split("\\.");
        for (String part : parts) {
            int value = Integer.parseInt(part);
            if (value < 0 || value > 255) {
                return false;
            }
        }
        return true;
    }

    /**
     * Launch the PineTime Updater application
     */
    private void launchPineTimeUpdater() {
        String pineTimePackageName = getString(R.string.pinetime_updater_package);

        try {
            boolean isInstalled = false;
            try {
                requireActivity().getPackageManager().getPackageInfo(pineTimePackageName, 0);
                isInstalled = true;
            } catch (PackageManager.NameNotFoundException e) {
                isInstalled = false;
            }

            if (isInstalled) {
                Intent launchIntent = requireActivity().getPackageManager()
                        .getLaunchIntentForPackage(pineTimePackageName);
                if (launchIntent != null) {
                    // Remove the NEW_TASK flag to ensure the result is returned correctly
                    launchIntent.setFlags(launchIntent.getFlags() & ~Intent.FLAG_ACTIVITY_NEW_TASK);
                    mPineTimeUpdaterLauncher.launch(launchIntent);
                } else {
                    Toast.makeText(requireContext(), getString(R.string.cannot_launch_pinetime_updater),
                            Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(requireContext(),
                        getString(R.string.pinetime_updater_not_installed_toast),
                        Toast.LENGTH_LONG).show();
            }
        } catch (Exception ex) {
            Log.e(TAG, "Error launching PineTime Updater: " + ex.toString());
            Toast.makeText(requireContext(), getString(R.string.error_message_format, ex.getMessage()),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Validate server by attempting HTTP connection to http://<ip>:8080/data
     */
    private void validateServer(String ip, TextView validationText, MaterialButton retryButton) {
        android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            try {
                String url = "http://" + ip + ":8080/data";
                Log.i(TAG, "validateServer(): Validating server at: " + url);

                java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                // Send the stored credential, if this phone is already paired with the host.
                String authorization = uk.org.openseizuredetector.pairing.ClientCredentialStore
                        .getInstance(appContext).authorizationHeader("GET", connection.getURL());
                if (authorization != null) {
                    connection.setRequestProperty("Authorization", authorization);
                }

                int responseCode = connection.getResponseCode();
                connection.disconnect();

                Log.i(TAG, "validateServer(): Server validation response code: " + responseCode);

                requireActivity().runOnUiThread(() -> {
                    if (responseCode == 200) {
                        onServerValidationSuccess(ip, validationText, retryButton);
                    } else if (responseCode == 401) {
                        Log.i(TAG, "validateServer(): Server returned 401 Unauthorized. Showing authenticate button.");
                        showAuthRequired(ip, validationText, retryButton);
                    } else {
                        showValidationError(validationText, retryButton);
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "validateServer(): Server validation failed: " + e.getMessage());
                requireActivity().runOnUiThread(() -> showValidationError(validationText, retryButton));
            }
        }).start();
    }

    /**
     * Show the authentication button when the server returns 401 unauthorized.
     */
    private void showAuthRequired(String ip, TextView validationText, MaterialButton retryButton) {
        Log.d(TAG,"showAuthRequired() - Authentication required - disabling next button and showing pairing options");
        validationText.setText(getString(R.string.onboarding_network_config_auth_required));
        validationText.setTextColor(requireContext().getColor(android.R.color.holo_orange_light));
        
        mLastValidatedIp = ip;
        
        retryButton.setVisibility(View.GONE);
        
        setPairingOptionsVisible(true);
        
        disableNextButton();
    }

    /**
     * Handle successful server validation
     */
    private void onServerValidationSuccess(String ip, TextView validationText, MaterialButton retryButton) {
        validationText.setText(getString(R.string.server_validated_successfully));
        validationText.setTextColor(requireContext().getColor(android.R.color.holo_green_dark));

        // Save preferences
        Log.i(TAG, "Server validated - saving Network Datasource IP: " + ip);
        mPrefs.edit().putString("ServerIP", ip).apply();
        mPrefs.edit().putString("NetworkIP", ip).apply();
        mPrefs.edit().putString("DataUpdatePeriod", "2000").apply();
        mPrefs.edit().putString("ConnectTimeoutPeriod", "5000").apply();
        mPrefs.edit().putString("ReadTimeoutPeriod", "5000").apply();

        mLastValidatedIp = ip;

        // The host answered /data with 200, so it does not need a PIN from this phone (either
        // because it does not require one, or because this phone is already paired).
        //MaterialButton btnAuthenticate = mNetworkConfigView.findViewById(R.id.btn_authenticate);
        Log.i(TAG, "Server accepted the request - no PIN needed");
        //btnAuthenticate.setVisibility(View.GONE);
        setPairingOptionsVisible(false);
        enableNextButton();
        retryButton.setVisibility(View.GONE);
    }
    
    /**
     * Show PIN entry dialog for Network Data Source authentication.
     */
    private void showPinEntryDialog(String serverIp, MaterialButton btnAuthenticate) {
        PinEntryDialog dialog = PinEntryDialog.newInstance(serverIp, new PinEntryDialog.PinEntryListener() {
            @Override
            public void onPinEntrySuccess(String token) {
                Log.i(TAG, "onPinEntrySuccess() - PIN entry successful - token obtained");
                Toast.makeText(requireContext(), "Authentication successful!", Toast.LENGTH_SHORT).show();
                btnAuthenticate.setVisibility(View.GONE);
                setPairingOptionsVisible(false);
                Log.d(TAG,"onPinEntrySuccess() - pairing successful, so enabling next button");
                enableNextButton();
            }
            
            @Override
            public void onPinEntryCancelled() {
                Log.i(TAG, "PIN entry cancelled by user");
                Toast.makeText(requireContext(), "Authentication cancelled", Toast.LENGTH_SHORT).show();
                // Keep the button disabled so user must authenticate
                btnAuthenticate.setVisibility(View.VISIBLE);
            }
        });
        dialog.show(getChildFragmentManager(), "PinEntryDialog");
    }

    /**
     * Handle server validation error
     */
    private void showValidationError(TextView validationText, MaterialButton retryButton) {
        validationText.setText(getString(R.string.cannot_reach_server_error));
        validationText.setTextColor(requireContext().getColor(android.R.color.holo_orange_light));
        retryButton.setVisibility(View.VISIBLE);
        disableNextButton();

        setPairingOptionsVisible(false);
    }

    /**
     * Enable the next button in the onboarding activity
     */
    private void enableNextButton() {
        try {
            MaterialButton nextButton = requireActivity().findViewById(R.id.btn_next);
            if (nextButton != null) {
                nextButton.setEnabled(true);
                Log.i(TAG, "Next button enabled");
            }
        } catch (Exception e) {
            Log.e(TAG, "Error enabling next button: " + e.getMessage());
        }
    }

    /**
     * Disable the next button in the onboarding activity
     */
    private void disableNextButton() {
        try {
            MaterialButton nextButton = requireActivity().findViewById(R.id.btn_next);
            if (nextButton != null) {
                nextButton.setEnabled(false);
                Log.i(TAG, "Next button disabled");
            }
        } catch (Exception e) {
            Log.e(TAG, "Error disabling next button: " + e.getMessage());
        }
    }
}
