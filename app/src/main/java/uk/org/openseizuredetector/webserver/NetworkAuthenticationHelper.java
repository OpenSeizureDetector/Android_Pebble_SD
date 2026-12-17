package uk.org.openseizuredetector.webserver;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import uk.org.openseizuredetector.data.logging.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

import org.json.JSONObject;

/**
 * Helper class for Network Data Source authentication.
 * 
 * Handles PIN-based authentication for remote Network Data Source connections.
 * Provides methods to:
 * - Check if authentication is needed (no token stored)
 * - Authenticate using a PIN
 * - Store the resulting bearer token
 */
public class NetworkAuthenticationHelper {
    private static final String TAG = "NetworkAuthHelper";
    // Token issued by a host web server for the Network Data Source. Kept separate from
    // the remote API login token ("webApiAuthToken"), which is unrelated.
    private static final String PREF_AUTH_TOKEN = "networkDataSourceAuthToken";
    
    /**
     * Check if a Network Data Source needs authentication (no token stored).
     * 
     * @param context Android context
     * @return true if no token is stored and authentication is needed
     */
    public static boolean needsAuthentication(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String token = prefs.getString(PREF_AUTH_TOKEN, null);
        boolean needs = token == null || token.isEmpty();
        Log.i(TAG, "needsAuthentication() - returns " + needs);
        return needs;
    }
    
    /**
     * Authenticate with the host device using a PIN.
     * 
     * @param context Android context
     * @param serverIp IP address of the host device
     * @param pin The 6-digit PIN from the host device
     * @param callback Called with result (token or null on failure)
     */
    public static void authenticateWithPin(Context context, String serverIp, String pin, 
                                          AuthenticationCallback callback) {
        if (serverIp == null || serverIp.isEmpty()) {
            Log.e(TAG, "authenticateWithPin() - serverIp is null or empty");
            callback.onAuthenticationResult(null);
            return;
        }
        
        if (pin == null || pin.isEmpty() || pin.length() != 6) {
            Log.e(TAG, "authenticateWithPin() - PIN is invalid");
            callback.onAuthenticationResult(null);
            return;
        }
        
        // Perform authentication in background thread
        new Thread(() -> {
            try {
                String url = "http://" + serverIp + ":8080/auth/connect";
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                
                // Send PIN
                JSONObject requestBody = new JSONObject();
                requestBody.put("pin", pin);
                byte[] body = requestBody.toString().getBytes("UTF-8");
                
                conn.getOutputStream().write(body);
                conn.getOutputStream().close();
                
                int responseCode = conn.getResponseCode();
                Log.i(TAG, "authenticateWithPin() - response code: " + responseCode);
                
                if (responseCode == 200) {
                    InputStream is = conn.getInputStream();
                    String response = readStream(is);
                    JSONObject json = new JSONObject(response);
                    String token = json.optString("token", null);
                    
                    if (token != null && !token.isEmpty()) {
                        // Store token for future use
                        storeAuthToken(context, token);
                        Log.i(TAG, "authenticateWithPin() - authentication successful");
                        callback.onAuthenticationResult(token);
                    } else {
                        Log.e(TAG, "authenticateWithPin() - no token in response");
                        callback.onAuthenticationResult(null);
                    }
                } else {
                    InputStream is = conn.getErrorStream();
                    if (is != null) {
                        String errorResponse = readStream(is);
                        Log.e(TAG, "authenticateWithPin() - error response: " + errorResponse);
                    }
                    callback.onAuthenticationResult(null);
                }
                conn.disconnect();
            } catch (Exception e) {
                Log.e(TAG, "authenticateWithPin() - exception: " + e.toString());
                callback.onAuthenticationResult(null);
            }
        }).start();
    }
    
    /**
     * Store the authentication token in SharedPreferences.
     * 
     * @param context Android context
     * @param token The bearer token to store
     */
    public static void storeAuthToken(Context context, String token) {
        try {
            if (context == null) {
                Log.e(TAG, "storeAuthToken() - ERROR: context is null!");
                return;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (prefs == null) {
                Log.e(TAG, "storeAuthToken() - ERROR: SharedPreferences is null!");
                return;
            }
            prefs.edit().putString(PREF_AUTH_TOKEN, token).apply();
            Log.i(TAG, "storeAuthToken() - token stored");
        } catch (Exception e) {
            Log.e(TAG, "storeAuthToken() - error storing token: " + e.toString());
            e.printStackTrace();
        }
    }
    
    /**
     * Get the stored authentication token.
     * 
     * @param context Android context
     * @return the stored token, or null if not set
     */
    public static String getAuthToken(Context context) {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            return prefs.getString(PREF_AUTH_TOKEN, null);
        } catch (Exception e) {
            Log.e(TAG, "getAuthToken() - error retrieving token: " + e.toString());
            return null;
        }
    }
    
    /**
     * Clear the stored authentication token (for logout/reset).
     * 
     * @param context Android context
     */
    public static void clearAuthToken(Context context) {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            prefs.edit().remove(PREF_AUTH_TOKEN).apply();
            Log.i(TAG, "clearAuthToken() - token cleared");
        } catch (Exception e) {
            Log.e(TAG, "clearAuthToken() - error clearing token: " + e.toString());
        }
    }
    
    /**
     * Read an InputStream into a String.
     */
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
         * Called when authentication completes.
         * 
         * @param token The bearer token (or null if authentication failed)
         */
        void onAuthenticationResult(String token);
    }
}
