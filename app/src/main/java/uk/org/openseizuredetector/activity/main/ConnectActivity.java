package uk.org.openseizuredetector.activity.main;

import android.content.SharedPreferences;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import android.os.Bundle;
import uk.org.openseizuredetector.R;
import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.utils.OsdUtil;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

import org.json.JSONObject;

/**
 * ConnectActivity displays a PIN for remote device pairing.
 * 
 * This activity is shown when the user clicks the "Connect" button to initiate
 * a new pairing session. The PIN is displayed for 60 seconds, after
 * which the session expires.
 */
public class ConnectActivity extends AppCompatActivity {
    private String TAG = "ConnectActivity";
    private TextView pinTextView;
    private TextView timerTextView;
    private CountDownTimer countDownTimer;
    private CountDownTimer pollTimer;
    private String currentPin;
    private OsdUtil mUtil;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private boolean tokenStored = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        mUtil = new OsdUtil(getApplicationContext(), mHandler);

        pinTextView = findViewById(R.id.pin_display);
        timerTextView = findViewById(R.id.timer);

        findViewById(R.id.dismiss_button).setOnClickListener(v -> dismiss());

        startNewSession();
    }

    /**
     * Start a new pairing session by calling /auth/session on localhost:8080.
     */
    private void startNewSession() {
        Log.d(TAG, "startNewSession: Requesting new session from localhost:8080");
        new Thread(() -> {
            try {
                URL url = new URL("http://127.0.0.1:8080/auth/session");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);

                int responseCode = conn.getResponseCode();
                Log.d(TAG, "startNewSession: Response code: " + responseCode);
                if (responseCode == 200) {
                    InputStream is = conn.getInputStream();
                    String response = readStream(is);
                    JSONObject json = new JSONObject(response);
                    currentPin = json.getString("pin");

                    mHandler.post(this::displayPin);
                    mHandler.post(this::startTimer);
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
    
    /**
     * Display the PIN for the remote device to type in.
     */
    private void displayPin() {
        pinTextView.setText(currentPin);
    }

    /**
     * Start a countdown timer that updates the display every second.
     * When 60 seconds elapse, the session expires and the activity dismisses.
     * Also start polling for successful authentication.
     */
    private void startTimer() {
        countDownTimer = new CountDownTimer(60000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                long secondsRemaining = millisUntilFinished / 1000;
                timerTextView.setText(String.format("Expires in: %02d:%02d",
                        secondsRemaining / 60, secondsRemaining % 60));
            }

            @Override
            public void onFinish() {
                timerTextView.setText("PIN expired");
                stopPolling();
                dismiss();
            }
        }.start();
        
        // Start polling for successful authentication
        startPollingForToken();
    }
    
    /**
     * Poll the server to check if a remote device has authenticated.
     * This provides feedback to the user about authentication status.
     */
    private void startPollingForToken() {
        pollTimer = new CountDownTimer(60000, 5000) {
            @Override
            public void onTick(long millisUntilFinished) {
                // Poll in background - just for monitoring, not critical
                new Thread(() -> {
                    try {
                        URL url = new URL("http://127.0.0.1:8080/auth/status");
                        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                        conn.setConnectTimeout(3000);
                        conn.setReadTimeout(3000);
                        
                        int responseCode = conn.getResponseCode();
                        if (responseCode == 200) {
                            InputStream is = conn.getInputStream();
                            String response = readStream(is);
                            JSONObject json = new JSONObject(response);
                            boolean hasSession = json.optBoolean("hasActiveSession", false);
                            
                            if (!hasSession && !tokenStored) {
                                // Session was cleared, meaning a remote device authenticated
                                tokenStored = true;
                                Log.i(TAG, "Remote device authenticated successfully!");
                                mHandler.post(() -> {
                                    timerTextView.setText("Remote authenticated!");
                                    timerTextView.setTextColor(getColor(android.R.color.holo_green_dark));
                                });
                            }
                        }
                        conn.disconnect();
                    } catch (Exception e) {
                        Log.v(TAG, "Polling status - no active session");
                    }
                }).start();
            }

            @Override
            public void onFinish() {
                // Polling finished
            }
        }.start();
    }
    
    /**
     * Stop polling for token updates.
     */
    private void stopPolling() {
        if (pollTimer != null) {
            pollTimer.cancel();
            pollTimer = null;
        }
    }

    /**
     * Show an error message and dismiss the activity.
     */
    private void showError() {
        timerTextView.setText("Error creating session");
        mHandler.postDelayed(this::dismiss, 2000);
    }

    /**
     * Dismiss this activity.
     */
    private void dismiss() {
        if (countDownTimer != null) {
            countDownTimer.cancel();
        }
        stopPolling();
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
        if (countDownTimer != null) {
            countDownTimer.cancel();
        }
        stopPolling();
    }
}
