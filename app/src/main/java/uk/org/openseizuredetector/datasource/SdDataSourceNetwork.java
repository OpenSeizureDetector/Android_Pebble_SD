package uk.org.openseizuredetector.datasource;

import uk.org.openseizuredetector.data.SdData;
import uk.org.openseizuredetector.data.AlarmState;
import uk.org.openseizuredetector.utils.BackgroundTaskExecutor;
import uk.org.openseizuredetector.utils.LocalNetworkPermission;
import uk.org.openseizuredetector.discovery.OsdServiceDiscovery;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import uk.org.openseizuredetector.data.logging.Log;

import androidx.preference.PreferenceManager;
import uk.org.openseizuredetector.pairing.ClientCredentialStore;

import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Created by graham on 22/11/15.
 */
public class SdDataSourceNetwork extends SdDataSource {
    private final static String TAG = "SdDataSourceNetwork";
    private Timer mDataUpdateTimer;
    private int mDataUpdatePeriod = 2000;
    private int mConnnectTimeoutPeriod = 5000;
    private int mReadTimeoutPeriod = 5000;
    private volatile String mServerIP = "unknown";

    // Set when the transmitter was chosen from the discovery list (see OsdServerDiscoveryPreference).
    // Empty means the IP address was typed in by hand and is never changed automatically.
    private volatile String mServerServiceName = "";
    private OsdServiceDiscovery mDiscovery = null;
    private Handler mMainHandler = null;
    private int mConsecutiveFaults = 0;
    private static final long REDISCOVERY_DURATION_MS = 15000;
    private final Runnable mStopRediscoveryRunnable = () -> stopRediscovery();

    // Test hook: if set, use this base URL (including protocol and trailing slash if desired)
    private String mServerBaseUrl = null;

    public SdDataSourceNetwork(Context context, Handler handler, SdDataReceiver sdDataReceiver) {
        super(context, handler, sdDataReceiver);
        mName = "Network";
    }

    @Override
    public void start() {
        Log.i(TAG, "start()");
        // Update preferences.
        updatePrefs();
        // Mark as running so background callbacks know it's active
        setRunning(true);
        // If the transmitter was chosen by name, check that its address is still current.
        startRediscovery();

        // Start timer to retrieve seizure detector data regularly.
        if (mDataUpdateTimer == null) {
            Log.v(TAG, "start(): starting data update timer");
            mDataUpdateTimer = new Timer();
            mDataUpdateTimer.schedule(new TimerTask() {
                @Override
                public void run() {
                    downloadSdData();
                }
            }, 0, mDataUpdatePeriod);
        } else {
            Log.v(TAG, "start(): data update timer already running.");
        }


    }

    @Override
    public void stop() {
        Log.i(TAG, "stop()");
        // Stop the data update timer
        if (mDataUpdateTimer != null) {
            Log.v(TAG, "stop(): cancelling data update timer");
            mDataUpdateTimer.cancel();
            mDataUpdateTimer.purge();
            mDataUpdateTimer = null;
        }
        stopRediscovery();
        mConsecutiveFaults = 0;
        // Call parent stop to cancel ALL parent class timers (mStatusTimer, mSettingsTimer, mFaultCheckTimer)
        super.stop();
        // Mark as stopped so background tasks won't post results
        setRunning(false);

    }


    /**
     * updatePrefs() - update basic settings from the SharedPreferences
     * - defined in res/xml/prefs.xml
     */
    public void updatePrefs() {
        Log.i(TAG, "updatePrefs()");
        SharedPreferences SP = PreferenceManager
                .getDefaultSharedPreferences(mContext);
        mServerIP = SP.getString("ServerIP", "000.000.000.000");
        if (mServerIP == null) mServerIP = "";
        Log.v(TAG, "updatePrefs() - mServerIP = " + mServerIP);
        mServerServiceName = SP.getString("ServerServiceName", "");
        String serverServiceIP = SP.getString("ServerServiceIP", "");
        if (mServerServiceName == null) mServerServiceName = "";
        if (mServerServiceName.length() > 0 && !mServerIP.equals(serverServiceIP)) {
            // The IP address was edited by hand after a phone was chosen: the manual entry wins.
            Log.i(TAG, "updatePrefs() - IP edited manually, no longer following '" + mServerServiceName + "'");
            mServerServiceName = "";
            SP.edit().remove("ServerServiceName").remove("ServerServiceIP").apply();
        }
        Log.v(TAG, "updatePrefs() - mServerServiceName = " + mServerServiceName);
        try {
            String dataUpdatePeriodStr = SP.getString("DataUpdatePeriod", "5000");
            mDataUpdatePeriod = Integer.parseInt(dataUpdatePeriodStr);
            Log.v(TAG, "updatePrefs() - mDataUpdatePeriod = " + mDataUpdatePeriod);
            String connectTimeoutPeriodStr = SP.getString("ConnectTimeoutPeriod", "5000");
            mConnnectTimeoutPeriod = Integer.parseInt(connectTimeoutPeriodStr);
            Log.v(TAG, "updatePrefs() - mConnectTimeoutPeriod = " + mConnnectTimeoutPeriod);
            String readTimeoutPeriodStr = SP.getString("ReadTimeoutPeriod", "5000");
            mReadTimeoutPeriod = Integer.parseInt(readTimeoutPeriodStr);
            Log.v(TAG, "updatePrefs() - mReadTimeoutPeriod = " + mReadTimeoutPeriod);
        } catch (Exception ex) {
            Log.e(TAG, "updatePrefs() - " + ex.toString() + "\n" + Log.getStackTraceString(ex));
            showToast("Problem Parsing Preferences - Something won't work");
        }
    }

    /**
     * Retrieve the current Seizure Detector Data from the server.
     * Uses BackgroundTaskExecutor to download the data in the background.
     */
    public void downloadSdData() {
        Log.v(TAG, "downloadSdData()");

        // Android 17+: without the local network permission every LAN request just times out.
        // Report that clearly instead of opening connections that cannot succeed.  The check is
        // repeated on every call, so data flows as soon as the permission is granted.
        if (!LocalNetworkPermission.isGranted(mContext)) {
            Log.w(TAG, "downloadSdData() - local network permission not granted");
            final SdData errorData = new SdData();
            errorData.serverOK = false;
            errorData.watchConnected = false;
            errorData.watchAppRunning = false;
            errorData.alarmState = AlarmState.NETFAULT;
            errorData.alarmPhrase = "Warning - Local network permission missing";
            if (mMainHandler == null) mMainHandler = new Handler(Looper.getMainLooper());
            mMainHandler.post(() -> {
                if (isRunning()) mSdDataReceiver.onSdDataFault(errorData);
            });
            return;
        }

        BackgroundTaskExecutor.execute(
            () -> {
                // Background work
                SdData sdData = new SdData();
                try {
                    String url = makeDataUrl();
                    String result = downloadUrl(url);
                    if (result.startsWith("Unable to retrieve web page")) {
                        Log.e(TAG, "downloadSdData() - Unable to retrieve data");
                        sdData.serverOK = false;
                        sdData.watchConnected = false;
                        sdData.watchAppRunning = false;
                        sdData.alarmState = AlarmState.NETFAULT;
                        sdData.alarmPhrase = "Warning - No Connection to Server";
                        Log.e(TAG, "downloadSdData() - No Connection to Server - sdData = " + sdData.toString());
                    } else {
                        Log.v(TAG, "result = " + result);
                        try {
                            sdData.fromJSON(result);
                            // Populate mSdData using the received data.
                            sdData.serverOK = true;
                            if (sdData.batteryPc > 0) {
                                sdData.haveSettings = true;
                            }
                            Log.v(TAG, "sdData = " + sdData.toString());
                        } catch (JSONException je) {
                            Log.e(TAG, "downloadSdData() - JSON parsing error in downloadSdData: " + je.toString());
                            sdData.serverOK = false;
                            sdData.watchConnected = false;
                            sdData.watchAppRunning = false;
                            sdData.alarmState = AlarmState.NETFAULT;
                            sdData.alarmPhrase = "Warning - Invalid data from server";
                        }
                    }
                    return sdData;
                } catch (NotAuthorisedException e) {
                    // The transmitter only accepts paired phones.  Report this as a fault (so the
                    // user is alerted) with a message that says what to do about it.
                    sdData.serverOK = false;
                    sdData.watchConnected = false;
                    sdData.watchAppRunning = false;
                    sdData.alarmState = AlarmState.NETFAULT;
                    sdData.alarmPhrase = "Warning - Not paired with server (Settings - Data Source - Pair with server)";
                    Log.e(TAG, "downloadSdData() - " + e.toString());
                    return sdData;
                } catch (IOException e) {
                    sdData.serverOK = false;
                    sdData.watchConnected = false;
                    sdData.watchAppRunning = false;
                    sdData.alarmState = AlarmState.NETFAULT;
                    sdData.alarmPhrase = "Warning - No Connection to Server";
                    Log.e(TAG, "downloadSdData() - IOException - " + e.toString());
                    return sdData;
                }
            },
            new BackgroundTaskExecutor.Callback<SdData>() {
                @Override
                public void onSuccess(SdData sdData) {
                    Log.v(TAG, "onSuccess() - sdData = " + sdData.toString());
                    // We seem to call onSuccess even if we have errors downloading etc. because the network call does return,
                    // so we check for fault here to decide which callback to call.
                    if (!isRunning()) {
                        Log.i(TAG, "onSuccess() - datasource stopped, ignoring result");
                        return;
                    }
                    if (sdData.alarmState != AlarmState.NETFAULT && sdData.alarmState != AlarmState.FAULT) {
                        mConsecutiveFaults = 0;
                        mSdDataReceiver.onSdDataReceived(sdData);
                    } else {
                        Log.e(TAG, "onSuccess() - sdData.alarmState = " + sdData.alarmState + " initiating fault.");
                        noteFault();
                        mSdDataReceiver.onSdDataFault(sdData);
                    }
                }

                @Override
                public void onError(Exception e) {
                    Log.e(TAG, "onError() - Error downloading data", e);
                    if (!isRunning()) {
                        Log.i(TAG, "onError() - datasource stopped, ignoring error");
                        return;
                    }
                    SdData errorData = new SdData();
                    errorData.serverOK = false;
                    errorData.watchConnected = false;
                    errorData.watchAppRunning = false;
                    errorData.alarmState = AlarmState.NETFAULT;
                    errorData.alarmPhrase = "Warning - Error downloading data";
                    //mSdDataReceiver.onSdDataReceived(errorData);
                    noteFault();
                    mSdDataReceiver.onSdDataFault(errorData);
                }
            }
        );
    }

    /**
     * Synchronous version of downloadSdData() for use in unit tests.
     * Performs the same network call and parsing but returns SdData directly.
     */
    public SdData downloadSdDataSync() throws Exception {
        SdData sdData = new SdData();
        String url = makeDataUrl();
        String result = downloadUrl(url);
        System.out.println("DEBUG: downloadSdDataSync() result='" + result + "'");
        if (result.startsWith("Unable to retrieve web page")) {
            sdData.serverOK = false;
            sdData.watchConnected = false;
            sdData.watchAppRunning = false;
            sdData.alarmState = AlarmState.NETFAULT;
            sdData.alarmPhrase = "Warning - No Connection to Server";
            return sdData;
        } else {
            // Let fromJSON propagate JSONException if the data is malformed (strict mode)
            sdData.fromJSON(result);
            sdData.serverOK = true;
            if (sdData.batteryPc > 0) sdData.haveSettings = true;
            return sdData;
        }
    }

    /**
     * Accept an alarm remotely using a http GET request.
     * Now includes Bearer token authentication if a token is stored.
     */
    @Override
    public void acceptAlarm() {
        Log.v(TAG, "acceptAlarm()");

        BackgroundTaskExecutor.executeAndForget(() -> {
            try {
                String url = makeAcceptAlarmUrl();
                String result = downloadUrl(url);
                if (result.startsWith("Unable to retrieve web page")) {
                    Log.v(TAG, "Error accepting alarm");
                } else {
                    Log.v(TAG, "Alarm Accepted");
                }
            } catch (IOException e) {
                Log.v(TAG, "IOException accepting alarm - " + e.toString());
            }
        });
    }


    /** The server refused the request because this phone is not (or no longer) paired with it. */
    static class NotAuthorisedException extends IOException {
        NotAuthorisedException(String message) {
            super(message);
        }
    }

    // Given a URL, establishes an HttpUrlConnection and retrieves
    // the web page content as a InputStream, which it returns as
    // a string.
    // If this phone has been paired with the server (by QR code or PIN), every request is signed
    // with the device key.  If it has not, requests are sent unsigned, exactly as before.
    private String downloadUrl(String myurl) throws IOException {
        // Only retrieve the first 2048 characters of the retrieved
        // web page content.
        int len = 2048;
        URL url = new URL(myurl);
        ClientCredentialStore credentials = ClientCredentialStore.getInstance(mContext);

        // At most two attempts: the second is only made if the server's clock showed that our
        // own clock is wrong, in which case the first request was signed with a bad timestamp.
        for (int attempt = 0; ; attempt++) {
            InputStream is = null;
            try {
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setReadTimeout(mReadTimeoutPeriod /* milliseconds */);
                conn.setConnectTimeout(mConnnectTimeoutPeriod /* milliseconds */);
                conn.setRequestMethod("GET");
                conn.setDoInput(true);
                String authorization = credentials.authorizationHeader("GET", url);
                if (authorization != null) {
                    conn.setRequestProperty("Authorization", authorization);
                }
                // Starts the query
                conn.connect();
                int response = conn.getResponseCode();
                Log.d(TAG, "downloadUrl(): The response is: " + response);
                boolean clockCorrected = credentials.noteServerTime(
                        conn.getHeaderField(ClientCredentialStore.HEADER_SERVER_TIME));
                if (response == HttpURLConnection.HTTP_UNAUTHORIZED
                        || response == HttpURLConnection.HTTP_FORBIDDEN) {
                    if (clockCorrected && attempt == 0 && authorization != null) {
                        Log.i(TAG, "downloadUrl(): clock corrected using server time - retrying");
                        continue;
                    }
                    throw new NotAuthorisedException("Server refused the request (HTTP " + response
                            + (authorization == null ? ", this phone is not paired" : ", pairing not accepted") + ")");
                }
                is = conn.getInputStream();

                // Convert the InputStream into a string
                return readInputStream(is, len);
            } finally {
                // Makes sure that the InputStream is closed after the app is
                // finished using it.
                if (is != null) {
                    is.close();
                }
            }
        }
    }

    // Reads an InputStream and converts it to a String.
    public String readInputStream(InputStream stream, int len) throws IOException, UnsupportedEncodingException {
        Reader reader = null;
        reader = new InputStreamReader(stream, "UTF-8");
        char[] buffer = new char[len];
        reader.read(buffer);
        return new String(buffer);
    }

    // ---- Finding the transmitter again by name (mDNS) ------------------------------------

    private void noteFault() {
        mConsecutiveFaults++;
        // First look after 3 failed requests, then about every 12 failures, so a transmitter
        // that is switched off does not keep discovery (and the battery) busy.
        if (mConsecutiveFaults >= 3 && mConsecutiveFaults % 12 == 3) {
            startRediscovery();
        }
    }

    private synchronized void startRediscovery() {
        if (mServerServiceName.isEmpty() || mDiscovery != null) return;
        if (!LocalNetworkPermission.isGranted(mContext)) {
            Log.w(TAG, "startRediscovery(): local network permission not granted - not searching");
            return;
        }
        Log.i(TAG, "startRediscovery(): looking for '" + mServerServiceName + "'");
        if (mMainHandler == null) mMainHandler = new Handler(Looper.getMainLooper());
        mDiscovery = new OsdServiceDiscovery(mContext, new OsdServiceDiscovery.Listener() {
            @Override
            public void onServiceFound(OsdServiceDiscovery.OsdService service) {
                if (service.name.equals(mServerServiceName)) {
                    applyDiscoveredAddress(service.host);
                    mMainHandler.post(mStopRediscoveryRunnable);
                }
            }

            @Override
            public void onServiceLost(String name) {
            }

            @Override
            public void onError(String message) {
                Log.w(TAG, "rediscovery error: " + message);
            }
        });
        mDiscovery.start();
        mMainHandler.postDelayed(mStopRediscoveryRunnable, REDISCOVERY_DURATION_MS);
    }

    private synchronized void stopRediscovery() {
        if (mDiscovery != null) {
            mDiscovery.stop();
            mDiscovery = null;
        }
        if (mMainHandler != null) mMainHandler.removeCallbacks(mStopRediscoveryRunnable);
    }

    private void applyDiscoveredAddress(String host) {
        if (host == null || host.equals(mServerIP)) return;
        Log.i(TAG, "applyDiscoveredAddress(): transmitter now at " + host + " (was " + mServerIP + ")");
        mServerIP = host;
        try {
            PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                    .putString("ServerIP", host)
                    .putString("ServerServiceIP", host)
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, "applyDiscoveredAddress(): " + e.toString());
        }
    }

    // Setter for tests to override server URL (uses MockWebServer URL)
    public void setServerBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            this.mServerBaseUrl = null;
        } else {
            this.mServerBaseUrl = baseUrl;
        }
    }

    private String makeDataUrl() {
        if (mServerBaseUrl != null && mServerBaseUrl.length() > 0) {
            // Ensure ends with /data or append
            if (mServerBaseUrl.endsWith("/")) return mServerBaseUrl + "data";
            else return mServerBaseUrl + "/data";
        }
        return "http://" + mServerIP + ":8080/data";
    }

    private String makeAcceptAlarmUrl() {
        if (mServerBaseUrl != null && mServerBaseUrl.length() > 0) {
            if (mServerBaseUrl.endsWith("/")) return mServerBaseUrl + "acceptalarm";
            else return mServerBaseUrl + "/acceptalarm";
        }
        return "http://" + mServerIP + ":8080/acceptalarm";
    }

}
