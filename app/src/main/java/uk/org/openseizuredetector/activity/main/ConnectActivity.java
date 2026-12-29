package uk.org.openseizuredetector.activity.main;

import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.pairing.PairedDeviceStore;
import uk.org.openseizuredetector.utils.OsdUtil;

/**
 * ConnectActivity shows a PIN (and the web address to go with it) for pairing a remote device:
 * a web browser, or a phone running OSD that cannot scan a QR code.
 *
 * The PIN is valid for a few minutes.  While this screen is open a new PIN is made automatically
 * when the old one runs out, and the screen says so as soon as a device has paired.
 */
public class ConnectActivity extends AppCompatActivity {
    private static final String TAG = "ConnectActivity";
    private static final int SERVER_PORT = 8080;
    private static final long WATCH_INTERVAL_MS = 1000;
    private static final long DEFAULT_PIN_SECONDS = 180;

    private TextView pinTextView;
    private TextView timerTextView;
    private TextView statusTextView;
    private MaterialButton newPinButton;
    private CountDownTimer countDownTimer;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /** Devices that were already paired when this screen (or the last PIN) started. */
    private final Set<String> mKnownDeviceIds = new HashSet<>();
    private boolean mConnected = false;
    private boolean mRenewing = false;
    private boolean mDestroyed = false;

    /** Looks for a device that has paired since the screen opened, once a second. */
    private final Runnable mWatchForNewDevice = new Runnable() {
        @Override
        public void run() {
            if (mDestroyed) return;
            if (!mConnected) {
                for (PairedDeviceStore.Device d : PairedDeviceStore.getInstance(ConnectActivity.this).list()) {
                    if (!d.isPending() && !mKnownDeviceIds.contains(d.id)) {
                        showConnected(d.name);
                        break;
                    }
                }
            }
            mHandler.postDelayed(this, WATCH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        pinTextView = findViewById(R.id.pin_display);
        timerTextView = findViewById(R.id.timer);
        statusTextView = findViewById(R.id.status_text);
        newPinButton = findViewById(R.id.new_pin_button);

        // The address a browser needs, so that nobody has to look it up.
        String ip = new OsdUtil(getApplicationContext(), mHandler).getLocalIpAddress();
        ((TextView) findViewById(R.id.address_display)).setText(
                ip != null ? "http://" + ip + ":" + SERVER_PORT : getString(R.string.connect_no_wifi));

        rememberKnownDevices();
        findViewById(R.id.dismiss_button).setOnClickListener(v -> dismiss());
        newPinButton.setOnClickListener(v -> onNewPinClicked());

        startNewSession();
        mHandler.postDelayed(mWatchForNewDevice, WATCH_INTERVAL_MS);
    }

    private void rememberKnownDevices() {
        mKnownDeviceIds.clear();
        for (PairedDeviceStore.Device d : PairedDeviceStore.getInstance(this).list()) {
            mKnownDeviceIds.add(d.id);
        }
    }

    private void onNewPinClicked() {
        if (mConnected) {
            // "Add another device"
            mConnected = false;
            newPinButton.setText(R.string.connect_new_pin);
            rememberKnownDevices();
        }
        mRenewing = false;
        startNewSession();
    }

    /**
     * Start a new pairing session by calling /auth/session on localhost:8080.
     */
    private void startNewSession() {
        Log.d(TAG, "startNewSession: Requesting new session from localhost:8080");
        new Thread(() -> {
            try {
                URL url = new URL("http://127.0.0.1:" + SERVER_PORT + "/auth/session");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                int responseCode = conn.getResponseCode();
                Log.d(TAG, "startNewSession: Response code: " + responseCode);
                if (responseCode == 200) {
                    InputStream is = conn.getInputStream();
                    JSONObject json = new JSONObject(readStream(is));
                    final String pin = json.getString("pin");
                    final long seconds = json.optLong("expiresIn", DEFAULT_PIN_SECONDS);
                    mHandler.post(() -> showPin(pin, seconds));
                } else {
                    Log.e(TAG, "Failed to create session: " + responseCode);
                    mHandler.post(this::showError);
                }
                conn.disconnect();
            } catch (Exception e) {
                Log.e(TAG, "Error creating session: " + e.toString());
                mHandler.post(this::showError);
            }
        }).start();
    }

    /** Show the PIN and count down to when it runs out. */
    private void showPin(String pin, long seconds) {
        if (mDestroyed || mConnected) return;
        if (countDownTimer != null) countDownTimer.cancel();
        pinTextView.setText(pin);
        statusTextView.setText(mRenewing ? R.string.connect_renewed : R.string.connect_waiting);
        mRenewing = false;
        countDownTimer = new CountDownTimer(seconds * 1000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                long remaining = millisUntilFinished / 1000;
                timerTextView.setText(getString(R.string.connect_expires_in, remaining / 60, remaining % 60));
            }

            @Override
            public void onFinish() {
                if (mDestroyed || mConnected) return;
                // Make a new PIN rather than leaving a dead one on the screen.
                mRenewing = true;
                startNewSession();
            }
        }.start();
    }

    /** A device has paired: say so, and stop counting down. */
    private void showConnected(String deviceName) {
        mConnected = true;
        if (countDownTimer != null) countDownTimer.cancel();
        pinTextView.setText("✓");
        timerTextView.setText("");
        statusTextView.setText(getString(R.string.connect_connected, deviceName));
        newPinButton.setText(R.string.connect_add_another);
    }

    private void showError() {
        if (mDestroyed) return;
        statusTextView.setText(R.string.connect_error);
    }

    private void dismiss() {
        if (countDownTimer != null) {
            countDownTimer.cancel();
        }
        finish();
    }

    /**
     * Read an InputStream into a String.
     */
    private String readStream(InputStream is) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(is));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        return sb.toString();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mDestroyed = true;
        if (countDownTimer != null) {
            countDownTimer.cancel();
        }
        mHandler.removeCallbacksAndMessages(null);
    }
}
