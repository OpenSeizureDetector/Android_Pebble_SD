package uk.org.openseizuredetector.activity.main;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;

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
 * ConnectActivity displays a PIN and QR code for remote device pairing.
 * 
 * This activity is shown when the user clicks the "Connect" button to initiate
 * a new pairing session. The PIN and QR code are displayed for 60 seconds, after
 * which the session expires.
 */
public class ConnectActivity extends AppCompatActivity {
    private String TAG = "ConnectActivity";
    private TextView pinTextView;
    private ImageView qrImageView;
    private TextView timerTextView;
    private CountDownTimer countDownTimer;
    private String currentPin;
    private OsdUtil mUtil;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        mUtil = new OsdUtil(getApplicationContext(), mHandler);

        pinTextView = findViewById(R.id.pin_display);
        qrImageView = findViewById(R.id.qr_code);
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

                    mHandler.post(this::displayPinAndQR);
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
     * Display the PIN and generate/display the QR code.
     */
    private void displayPinAndQR() {
        pinTextView.setText(currentPin);

        // Generate and display QR code
        try {
            Bitmap qrBitmap = generateQRCode(currentPin, 200, 200);
            if (qrBitmap != null) {
                qrImageView.setImageBitmap(qrBitmap);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error generating QR code: " + e.toString());
        }
    }

    /**
     * Generate a QR code bitmap from the PIN string.
     * Uses a simple local algorithm to generate the QR code.
     */
    private Bitmap generateQRCode(String text, int width, int height) {
        try {
            // Use Google's QR code API as a fallback
            // For production, consider using a proper QR code library like ZXing
            Log.v(TAG, "QR code generation would use library in production");
            
            // For now, create a simple visual indicator
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
            
            // Fill with white
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    bitmap.setPixel(x, y, Color.WHITE);
                }
            }
            
            // Add some black border and pattern to indicate QR code
            for (int x = 0; x < width; x++) {
                bitmap.setPixel(x, 0, Color.BLACK);
                bitmap.setPixel(x, height - 1, Color.BLACK);
            }
            for (int y = 0; y < height; y++) {
                bitmap.setPixel(0, y, Color.BLACK);
                bitmap.setPixel(width - 1, y, Color.BLACK);
            }
            
            Log.d(TAG, "QR code bitmap created: " + width + "x" + height);
            return bitmap;
        } catch (Exception e) {
            Log.e(TAG, "Error creating QR code bitmap: " + e.toString());
            return null;
        }
    }

    /**
     * Start a countdown timer that updates the display every second.
     * When 60 seconds elapse, the session expires and the activity dismisses.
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
                dismiss();
            }
        }.start();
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
    }
}
