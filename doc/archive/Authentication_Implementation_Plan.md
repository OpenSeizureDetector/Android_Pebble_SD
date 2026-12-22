# Authentication Implementation Plan

## Overview

This document outlines the step-by-step implementation plan to transition from the flawed authentication system to the secure PIN-based pairing system described in `SECURE_Authentication_Design.md`.

## Phase 1: Backend Foundation (SdWebServer Changes)

### 1.1 Create ConnectSessionManager

**File**: `app/src/main/java/uk/org/openseizuredetector/webserver/ConnectSessionManager.java`

```java
public class ConnectSessionManager {
    private static final String TAG = "ConnectSessionManager";
    private static final int PIN_LENGTH = 6;
    private static final long SESSION_TIMEOUT_MS = 60000;      // 60 seconds
    private static final long LOCKOUT_DURATION_MS = 300000;    // 5 minutes
    private static final int MAX_ATTEMPTS = 5;
    
    private String activePin;
    private long expiresAt;
    private long createdAt;
    private final Map<String, Integer> failedAttempts = new ConcurrentHashMap<>();
    private final Map<String, Long> lockoutUntil = new ConcurrentHashMap<>();
    private boolean isActive = false;
    private final Object lock = new Object();
    
    // Package-visible (called by SdWebServer only)
    void startNewSession() {
        synchronized (lock) {
            activePin = generatePin();
            createdAt = System.currentTimeMillis();
            expiresAt = createdAt + SESSION_TIMEOUT_MS;
            isActive = true;
            failedAttempts.clear();
            Log.i(TAG, "New session started, PIN: " + activePin + ", expires in 60s");
        }
    }
    
    boolean validatePin(String pin, String clientIp) {
        synchronized (lock) {
            if (!isActive) {
                return false;  // No active session
            }
            if (System.currentTimeMillis() > expiresAt) {
                isActive = false;
                Log.i(TAG, "Session expired");
                return false;
            }
            // Check if IP is locked out
            Long lockoutTime = lockoutUntil.get(clientIp);
            if (lockoutTime != null && System.currentTimeMillis() < lockoutTime) {
                Log.w(TAG, "IP " + clientIp + " is locked out until " + lockoutTime);
                return false;
            }
            // Check attempts
            int attempts = failedAttempts.getOrDefault(clientIp, 0);
            if (attempts >= MAX_ATTEMPTS) {
                lockoutUntil.put(clientIp, System.currentTimeMillis() + LOCKOUT_DURATION_MS);
                Log.w(TAG, "IP " + clientIp + " exceeded max attempts, locked out");
                return false;
            }
            // Validate PIN
            if (!pin.equals(activePin)) {
                failedAttempts.put(clientIp, attempts + 1);
                Log.w(TAG, "Invalid PIN from " + clientIp + ", attempt " + (attempts + 1));
                return false;
            }
            // Success
            isActive = false;
            Log.i(TAG, "PIN validated successfully from " + clientIp);
            return true;
        }
    }
    
    String getActivePin() {
        synchronized (lock) {
            if (!isActive || System.currentTimeMillis() > expiresAt) {
                return null;
            }
            return activePin;
        }
    }
    
    long getExpiresInMillis() {
        synchronized (lock) {
            if (!isActive) return 0;
            long remaining = expiresAt - System.currentTimeMillis();
            return Math.max(0, remaining);
        }
    }
    
    boolean hasActiveSession() {
        synchronized (lock) {
            return isActive && System.currentTimeMillis() <= expiresAt;
        }
    }
    
    private String generatePin() {
        int pinNum = new java.util.Random().nextInt(900000) + 100000;  // 100000-999999
        return String.valueOf(pinNum);
    }
}
```

### 1.2 Modify SdWebServer

**Changes to**: `app/src/main/java/uk/org/openseizuredetector/webserver/SdWebServer.java`

#### Add field:
```java
private ConnectSessionManager mConnectSessionManager = new ConnectSessionManager();
```

#### Keep authentication logic as-is:
```java
// Token validation remains the same
private boolean isValidToken(String token) {
    String storedToken = getStoredToken();
    if (storedToken == null || storedToken.isEmpty()) {
        return true;  // No token stored - all requests allowed
    }
    return storedToken.equals(token);
}
```

#### Replace the old `/connect` endpoint:
```java
// Remove: handleConnectGet() and handleConnectPost()

// Add new endpoints in serve() method:
if (uri.equals("/auth/session")) {
    if (method == Method.POST) {
        return handleAuthSessionPost(session);  // Create new PIN session
    }
}
if (uri.equals("/auth/connect")) {
    if (method == Method.POST) {
        return handleAuthConnectPost(session);  // User submits PIN to get token
    }
}
if (uri.equals("/auth/status")) {
    if (method == Method.GET) {
        return handleAuthStatusGet();  // Check if session is active
    }
}
```

#### Implement new handlers:

```java
/**
 * POST /auth/session - Creates a new pairing session with a PIN
 * Only available from localhost (host device app only)
 */
private Response handleAuthSessionPost(IHTTPSession session) {
    // Check it's from localhost (only host device app can create sessions)
    String remoteAddr = session.getHeaders().get("remote-addr");
    if (remoteAddr == null || !remoteAddr.equals("127.0.0.1")) {
        return new Response(Response.Status.FORBIDDEN, MIME_PLAINTEXT, 
            "Session creation only allowed from localhost");
    }
    
    // Create new session
    mConnectSessionManager.startNewSession();
    
    try {
        JSONObject response = new JSONObject();
        response.put("status", "ok");
        response.put("pin", mConnectSessionManager.getActivePin());
        response.put("expiresIn", 60);  // 60 seconds
        
        Response res = new Response(Response.Status.OK, "application/json", response.toString());
        res.addHeader("Cache-Control", "no-cache");
        return res;
    } catch (Exception e) {
        return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, 
            "Error creating session: " + e.getMessage());
    }
}

/**
 * POST /auth/connect - Remote device submits PIN to get authentication token
 * Not protected - but requires valid PIN from active session
 */
private Response handleAuthConnectPost(IHTTPSession session) {
    // Parse JSON body to get PIN
    String pin = null;
    try {
        Map<String, String> files = new HashMap<>();
        session.parseBody(files);
        String body = files.get("postData");
        
        if (body != null) {
            JSONObject json = new JSONObject(body);
            pin = json.optString("pin", null);
        }
    } catch (Exception e) {
        Log.e(TAG, "Error parsing auth/connect POST body: " + e.toString());
        return new Response(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, 
            "Invalid JSON in request body");
    }
    
    if (pin == null || pin.isEmpty()) {
        try {
            JSONObject error = new JSONObject();
            error.put("status", "error");
            error.put("message", "PIN is required");
            return new Response(Response.Status.BAD_REQUEST, "application/json", error.toString());
        } catch (Exception e) {
            return new Response(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "PIN is required");
        }
    }
    
    // Get client IP for rate limiting
    String clientIp = session.getHeaders().get("remote-addr");
    if (clientIp == null) clientIp = "unknown";
    
    // Validate PIN
    if (!mConnectSessionManager.validatePin(pin, clientIp)) {
        try {
            JSONObject error = new JSONObject();
            error.put("status", "error");
            error.put("message", "Invalid or expired PIN");
            long expiresIn = mConnectSessionManager.getExpiresInMillis() / 1000;
            if (expiresIn > 0) {
                error.put("expiresIn", expiresIn);
            }
            return new Response(Response.Status.UNAUTHORIZED, "application/json", error.toString());
        } catch (Exception e) {
            return new Response(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, 
                "Invalid or expired PIN");
        }
    }
    
    // PIN is valid - generate and store a bearer token
    String token = generateBearerToken();
    storeToken(token);
    
    try {
        JSONObject response = new JSONObject();
        response.put("status", "ok");
        response.put("token", token);
        response.put("expiresIn", 86400);  // 24 hours (future: implement token expiry)
        
        Response res = new Response(Response.Status.OK, "application/json", response.toString());
        res.addHeader("Cache-Control", "no-cache");
        return res;
    } catch (Exception e) {
        return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, 
            "Error generating token: " + e.getMessage());
    }
}

/**
 * GET /auth/status - Check if a pairing session is currently active
 * Not protected - allows remote device to see if session is active without credentials
 */
private Response handleAuthStatusGet() {
    try {
        JSONObject response = new JSONObject();
        boolean hasSession = mConnectSessionManager.hasActiveSession();
        response.put("hasActiveSession", hasSession);
        
        if (hasSession) {
            long expiresIn = mConnectSessionManager.getExpiresInMillis() / 1000;
            response.put("expiresIn", expiresIn);
        }
        
        return new Response(Response.Status.OK, "application/json", response.toString());
    } catch (Exception e) {
        return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, 
            "Error: " + e.getMessage());
    }
}

/**
 * Generate a random bearer token
 * This token is stored and used for all future authenticated requests
 */
private String generateBearerToken() {
    // Generate a random 32-character hex token (128 bits of entropy)
    java.util.Random random = new java.util.Random();
    StringBuilder sb = new StringBuilder(32);
    for (int i = 0; i < 32; i++) {
        sb.append(String.format("%x", random.nextInt(16)));
    }
    return sb.toString();
}
```

### 1.3 Update Root Endpoint (`/`)

Modify the serve() method to handle GET `/`:

```java
// In serve() method, before the switch statement:
if (uri.equals("/")) {
    uri = "/index.html";
}

// In the switch statement, modify the default case or add:
case "/index.html":
    // Check if user is authenticated
    String authHeader = header.get("authorization");
    String token = null;
    if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
        token = authHeader.substring(7).trim();
    }
    
    // Check localhost exemption
    boolean isLocalhostRequest = header.get("remote-addr") != null && 
                                  header.get("remote-addr").equals("127.0.0.1");
    
    // Check if token is valid or no token stored (backwards compat)
    String storedToken = getStoredToken();
    if (storedToken != null && !storedToken.isEmpty()) {
        // Token is stored - this is a "secured" deployment
        if (!isLocalhostRequest && (token == null || !isValidToken(token))) {
            // Not authenticated and not localhost
            return serveAuthForm();  // Return HTML form asking for PIN
        }
    }
    
    // Fall through to serve the file
    return serveFile(uri);

// Add new method:
private Response serveAuthForm() {
    String html = "<!DOCTYPE html>\n" +
        "<html lang=\"en\">\n" +
        "<head>\n" +
        "  <meta charset=\"utf-8\">\n" +
        "  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
        "  <title>Open Seizure Detector - Authentication</title>\n" +
        "  <style>\n" +
        "    body { font-family: sans-serif; text-align: center; padding: 2rem; background: #f0f0f0; }\n" +
        "    .container { max-width: 400px; margin: 0 auto; background: white; padding: 2rem; border-radius: 8px; }\n" +
        "    h1 { color: #333; }\n" +
        "    .form-group { margin: 1rem 0; }\n" +
        "    label { display: block; margin-bottom: 0.5rem; color: #666; }\n" +
        "    input[type=\"text\"] { padding: 0.5rem; font-size: 1rem; width: 100%; box-sizing: border-box; }\n" +
        "    button { padding: 0.75rem 1.5rem; font-size: 1rem; cursor: pointer; background: #007bff; color: white; border: none; border-radius: 4px; }\n" +
        "    .error { color: #dc3545; margin-top: 1rem; }\n" +
        "    .info { color: #666; font-size: 0.9rem; margin-top: 1rem; }\n" +
        "  </style>\n" +
        "</head>\n" +
        "<body>\n" +
        "  <div class=\"container\">\n" +
        "    <h1>Open Seizure Detector</h1>\n" +
        "    <p>Authentication Required</p>\n" +
        "    <div class=\"form-group\">\n" +
        "      <label for=\"pin\">Enter PIN from host device:</label>\n" +
        "      <input type=\"text\" id=\"pin\" placeholder=\"000000\" maxlength=\"6\" pattern=\"[0-9]{6}\">\n" +
        "    </div>\n" +
        "    <button onclick=\"submitPin()\">Authenticate</button>\n" +
        "    <div id=\"status\"></div>\n" +
        "    <div class=\"info\">\n" +
        "      Host device must click \"Connect\" to display the PIN.<br/>\n" +
        "      PIN expires after 60 seconds.\n" +
        "    </div>\n" +
        "  </div>\n" +
        "  <script>\n" +
        "    function submitPin() {\n" +
        "      var pin = document.getElementById('pin').value;\n" +
        "      if (pin.length !== 6) {\n" +
        "        showError('PIN must be 6 digits');\n" +
        "        return;\n" +
        "      }\n" +
        "      var xhr = new XMLHttpRequest();\n" +
        "      xhr.open('POST', '/auth/connect', true);\n" +
        "      xhr.setRequestHeader('Content-Type', 'application/json');\n" +
        "      xhr.onload = function() {\n" +
        "        if (xhr.status === 200) {\n" +
        "          var resp = JSON.parse(xhr.responseText);\n" +
        "          localStorage.setItem('osd_token', resp.token);\n" +
        "          window.location.href = '/';\n" +
        "        } else {\n" +
        "          var error = JSON.parse(xhr.responseText);\n" +
        "          showError(error.message || 'Authentication failed');\n" +
        "        }\n" +
        "      };\n" +
        "      xhr.send(JSON.stringify({ pin: pin }));\n" +
        "    }\n" +
        "    function showError(msg) {\n" +
        "      document.getElementById('status').innerHTML = '<div class=\"error\">' + msg + '</div>';\n" +
        "    }\n" +
        "    // Auto-focus PIN input\n" +
        "    document.getElementById('pin').focus();\n" +
        "  </script>\n" +
        "</body>\n" +
        "</html>";
    
    Response res = new Response(Response.Status.UNAUTHORIZED, "text/html", html);
    res.addHeader("Cache-Control", "no-cache, no-store, must-revalidate");
    return res;
}
```

## Phase 2: Android UI - New Connect Activity

### 2.1 Create ConnectActivity

**File**: `app/src/main/java/uk/org/openseizuredetector/activity/main/ConnectActivity.java`

```java
public class ConnectActivity extends AppCompatActivity {
    private String TAG = "ConnectActivity";
    private TextView pinTextView;
    private ImageView qrImageView;
    private TextView timerTextView;
    private CountDownTimer countDownTimer;
    private String currentPin;
    private OsdUtil mUtil;
    private SdServiceConnection mConnection;
    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);
        
        mUtil = new OsdUtil(getApplicationContext(), new Handler(Looper.getMainLooper()));
        mConnection = new SdServiceConnection(getApplicationContext());
        
        pinTextView = findViewById(R.id.pin_display);
        qrImageView = findViewById(R.id.qr_code);
        timerTextView = findViewById(R.id.timer);
        
        findViewById(R.id.dismiss_button).setOnClickListener(v -> dismiss());
        
        startNewSession();
    }
    
    private void startNewSession() {
        // Call SdServer to create a new session via HTTP
        mUtil.bindToServer(getApplicationContext(), mConnection);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (mConnection.mBound) {
                initiateNewSession();
            }
        }, 500);
    }
    
    private void initiateNewSession() {
        // Make HTTP POST to localhost:8080/auth/session
        new Thread(() -> {
            try {
                URL url = new URL("http://127.0.0.1:8080/auth/session");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                
                int responseCode = conn.getResponseCode();
                if (responseCode == 200) {
                    InputStream is = conn.getInputStream();
                    String response = readStream(is);
                    JSONObject json = new JSONObject(response);
                    currentPin = json.getString("pin");
                    
                    runOnUiThread(() -> displayPinAndQR());
                    startTimer();
                } else {
                    runOnUiThread(() -> Log.e(TAG, "Failed to create session: " + responseCode));
                }
            } catch (Exception e) {
                Log.e(TAG, "Error creating session: " + e.toString());
            }
        }).start();
    }
    
    private void displayPinAndQR() {
        pinTextView.setText(currentPin);
        
        // Generate QR code
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix bitMatrix = writer.encode(currentPin, BarcodeFormat.QR_CODE, 200, 200);
            int width = bitMatrix.getWidth();
            int height = bitMatrix.getHeight();
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
            
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    bitmap.setPixel(x, y, bitMatrix[x, y] ? Color.BLACK : Color.WHITE);
                }
            }
            qrImageView.setImageBitmap(bitmap);
        } catch (WriterException e) {
            Log.e(TAG, "Error generating QR code: " + e.toString());
        }
    }
    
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
    
    private void dismiss() {
        if (countDownTimer != null) {
            countDownTimer.cancel();
        }
        finish();
    }
    
    private String readStream(InputStream is) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(is));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        return sb.toString();
    }
}
```

### 2.2 Create Connect Activity Layout

**File**: `app/src/main/res/layout/activity_connect.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:orientation="vertical"
    android:gravity="center"
    android:padding="24dp"
    android:background="#FFFFFF">
    
    <TextView
        android:id="@+id/title"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="Pairing Request"
        android:textSize="24sp"
        android:textStyle="bold"
        android:textColor="#333333"
        android:layout_marginBottom="24dp" />
    
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="Show PIN to remote device:"
        android:textSize="14sp"
        android:textColor="#666666"
        android:layout_marginBottom="16dp" />
    
    <TextView
        android:id="@+id/pin_display"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:text="000000"
        android:textSize="48sp"
        android:textStyle="bold"
        android:textColor="#007BFF"
        android:gravity="center"
        android:fontFamily="monospace"
        android:layout_marginBottom="24dp" />
    
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="Or scan QR code:"
        android:textSize="14sp"
        android:textColor="#666666"
        android:layout_marginBottom="16dp" />
    
    <ImageView
        android:id="@+id/qr_code"
        android:layout_width="200dp"
        android:layout_height="200dp"
        android:layout_marginBottom="24dp"
        android:background="#F5F5F5" />
    
    <TextView
        android:id="@+id/timer"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="Expires in: 01:00"
        android:textSize="14sp"
        android:textColor="#FF9800"
        android:layout_marginBottom="24dp" />
    
    <Button
        android:id="@+id/dismiss_button"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:text="Dismiss"
        android:textSize="16sp" />
    
</LinearLayout>
```

### 2.3 Add Connect Button to Main Activity

Modify `MainActivity2.java` to add a "Connect" button that launches `ConnectActivity`:

```java
// In MainActivity2.onCreate() or appropriate place:
Button connectButton = findViewById(R.id.button_connect);  // Add to layout
connectButton.setOnClickListener(v -> {
    Intent intent = new Intent(MainActivity2.this, ConnectActivity.class);
    startActivity(intent);
});
```

## Phase 3: Network Data Source Updates

### 3.1 Modify SdDataSourceNetwork

**File**: `app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceNetwork.java`

Add PIN entry dialog before first connection:

```java
public void start() {
    Log.i(TAG, "start()");
    updatePrefs();
    setRunning(true);
    startRediscovery();
    
    // Check if token is not stored - need to do first-time pairing
    if (getAuthToken() == null) {
        // Prompt user to enter PIN
        showPinEntryDialog();
        return;  // Don't start data updates yet
    }
    
    // Start timer to retrieve data regularly
    if (mDataUpdateTimer == null) {
        mDataUpdateTimer = new Timer();
        mDataUpdateTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                downloadSdData();
            }
        }, 0, mDataUpdatePeriod);
    }
}

private void showPinEntryDialog() {
    // Show Android AlertDialog asking user for PIN
    // User gets PIN from host device
    // On success, store token and start data updates
    if (mMainHandler == null) mMainHandler = new Handler(Looper.getMainLooper());
    
    mMainHandler.post(() -> {
        AlertDialog.Builder builder = new AlertDialog.Builder(mContext);
        builder.setTitle("Connect to Host Device");
        builder.setMessage("Ask the host device owner to click 'Connect'\nThen enter the PIN shown on their screen");
        
        final EditText input = new EditText(mContext);
        input.setHint("000000");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        builder.setView(input);
        
        builder.setPositiveButton("Submit PIN", (dialog, which) -> {
            String pin = input.getText().toString();
            if (pin.length() == 6) {
                attemptPinAuthentication(pin);
            } else {
                mUtil.showToast("PIN must be 6 digits");
            }
        });
        
        builder.setNegativeButton("Cancel", (dialog, which) -> {
            stop();
        });
        
        builder.show();
    });
}

private void attemptPinAuthentication(String pin) {
    new Thread(() -> {
        try {
            URL url = new URL("http://" + mServerIP + ":8080/auth/connect");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            
            JSONObject body = new JSONObject();
            body.put("pin", pin);
            
            conn.getOutputStream().write(body.toString().getBytes("UTF-8"));
            
            int responseCode = conn.getResponseCode();
            if (responseCode == 200) {
                InputStream is = conn.getInputStream();
                String response = readInputStream(is, 2048);
                JSONObject json = new JSONObject(response);
                String token = json.getString("token");
                
                // Store token for future requests
                storeAuthToken(token);
                
                // Now start the data update timer
                mMainHandler.post(() -> {
                    mUtil.showToast("Authentication successful!");
                    start();  // Restart to begin data collection
                });
            } else {
                mMainHandler.post(() -> {
                    mUtil.showToast("Authentication failed: Invalid PIN");
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Error authenticating: " + e.toString());
            mMainHandler.post(() -> {
                mUtil.showToast("Authentication error: " + e.getMessage());
            });
        }
    }).start();
}

private void storeAuthToken(String token) {
    SharedPreferences SP = PreferenceManager.getDefaultSharedPreferences(mContext);
    SP.edit().putString("webApiAuthToken", token).apply();
    Log.i(TAG, "Authentication token stored");
}
```

## Phase 4: Testing

### 4.1 Unit Tests

Create tests for `ConnectSessionManager`:

```java
public class ConnectSessionManagerTest {
    private ConnectSessionManager manager;
    
    @Before
    public void setUp() {
        manager = new ConnectSessionManager();
    }
    
    @Test
    public void testNewSessionCreation() {
        manager.startNewSession();
        assertTrue(manager.hasActiveSession());
        assertNotNull(manager.getActivePin());
    }
    
    @Test
    public void testPinExpiry() throws InterruptedException {
        manager.startNewSession();
        String pin = manager.getActivePin();
        
        // Wait for session to expire
        Thread.sleep(61000);
        
        assertFalse(manager.validatePin(pin, "127.0.0.1"));
    }
    
    @Test
    public void testBruteForceProtection() {
        manager.startNewSession();
        
        // 5 failed attempts
        for (int i = 0; i < 5; i++) {
            manager.validatePin("000000", "192.168.1.50");
        }
        
        // 6th attempt should fail (lockout)
        assertFalse(manager.validatePin("000000", "192.168.1.50"));
    }
}
```

### 4.2 Integration Tests

Test the full flow from Connect button to token generation.

## Phase 5: Documentation

- Update `WEB_SERVER_API.md` with new `/auth/*` endpoints
- Update `APP_STRUCTURE.md` to show new ConnectActivity
- Create user guide for "How to Connect Remote Devices"

## Implementation Checklist

- [ ] Phase 1.1: Create ConnectSessionManager
- [ ] Phase 1.2: Modify SdWebServer (add /auth/* endpoints)
- [ ] Phase 1.3: Update root endpoint (/) with auth form
- [ ] Phase 2.1: Create ConnectActivity
- [ ] Phase 2.2: Create activity_connect.xml layout
- [ ] Phase 2.3: Add Connect button to MainActivity2
- [ ] Phase 3.1: Update SdDataSourceNetwork (PIN entry + token auth)
- [ ] Phase 4.1: Write unit tests
- [ ] Phase 4.2: Write integration tests
- [ ] Phase 5: Update documentation
- [ ] Testing on physical devices
- [ ] Code review

## Timeline Estimate

- Phase 1 (Backend): 4-6 hours
- Phase 2 (UI): 2-3 hours
- Phase 3 (Network DS): 2-3 hours
- Phase 4 (Testing): 3-4 hours
- Phase 5 (Docs): 1-2 hours

**Total: 12-18 hours of development**
