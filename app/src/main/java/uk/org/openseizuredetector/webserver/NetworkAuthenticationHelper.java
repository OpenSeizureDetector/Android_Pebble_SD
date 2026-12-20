package uk.org.openseizuredetector.webserver;

import android.content.Context;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.pairing.ClientCredentialStore;
import uk.org.openseizuredetector.pairing.RequestSigner;

/**
 * Network Data Source: pairing by PIN.
 *
 * The PIN is typed in from the host's Connect screen.  The host then gives this phone a device
 * credential (id and key), which is the same credential QR-code pairing gives, and it is stored
 * in {@link ClientCredentialStore}.  After that the two methods are indistinguishable.
 */
public class NetworkAuthenticationHelper {
    private static final String TAG = "NetworkAuthHelper";
    private static final int WEB_SERVER_PORT = 8080;

    /**
     * @return true if this phone has no credential for the host yet
     */
    public static boolean needsAuthentication(Context context) {
        boolean needs = !ClientCredentialStore.getInstance(context).hasCredential();
        Log.i(TAG, "needsAuthentication() - returns " + needs);
        return needs;
    }

    /**
     * Pair with the host using a PIN.
     *
     * @param callback called with the new device id on success, or null on failure
     */
    public static void authenticateWithPin(Context context, String serverIp, String pin,
                                           AuthenticationCallback callback) {
        if (serverIp == null || serverIp.isEmpty()) {
            Log.e(TAG, "authenticateWithPin() - serverIp is null or empty");
            callback.onAuthenticationResult(null);
            return;
        }

        if (pin == null || pin.length() != 6) {
            Log.e(TAG, "authenticateWithPin() - PIN is invalid");
            callback.onAuthenticationResult(null);
            return;
        }

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String url = "http://" + serverIp + ":" + WEB_SERVER_PORT + "/auth/connect";
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setDoOutput(true);

                JSONObject requestBody = new JSONObject();
                requestBody.put("pin", pin);
                requestBody.put("client", "device");
                requestBody.put("name", Build.MODEL == null ? "" : Build.MODEL);
                byte[] body = requestBody.toString().getBytes("UTF-8");
                conn.getOutputStream().write(body);
                conn.getOutputStream().close();

                int responseCode = conn.getResponseCode();
                Log.i(TAG, "authenticateWithPin() - response code: " + responseCode);

                if (responseCode == 200) {
                    String response = readStream(conn.getInputStream());
                    JSONObject json = new JSONObject(response);
                    String id = json.optString("id", "");
                    String keyText = json.optString("key", "");
                    if (!id.isEmpty() && !keyText.isEmpty()) {
                        ClientCredentialStore.getInstance(context).saveCredential(
                                serverIp, id, RequestSigner.unb64(keyText), "");
                        Log.i(TAG, "authenticateWithPin() - authentication successful");
                        callback.onAuthenticationResult(id);
                    } else {
                        Log.e(TAG, "authenticateWithPin() - no credential in response");
                        callback.onAuthenticationResult(null);
                    }
                } else {
                    callback.onAuthenticationResult(null);
                }
            } catch (Exception e) {
                Log.e(TAG, "authenticateWithPin() - exception: " + e.toString());
                callback.onAuthenticationResult(null);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    /**
     * Ask the host for /data without any credential.  Used during onboarding, so that a host
     * which does not require authentication does not force the user to enter a PIN.
     *
     * Must not be called on the main thread.
     *
     * @return the HTTP status code, or -1 if the host could not be reached
     */
    public static int probeWithoutCredential(String serverIp) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + serverIp + ":" + WEB_SERVER_PORT + "/data");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            return conn.getResponseCode();
        } catch (Exception e) {
            Log.e(TAG, "probeWithoutCredential() - " + e.toString());
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(is));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        return sb.toString();
    }

    /**
     * Callback interface for authentication results.
     */
    public interface AuthenticationCallback {
        /**
         * @param deviceId the id of the new credential, or null if authentication failed
         */
        void onAuthenticationResult(String deviceId);
    }
}
