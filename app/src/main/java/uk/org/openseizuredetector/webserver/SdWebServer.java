package uk.org.openseizuredetector.webserver;

import uk.org.openseizuredetector.SdServer;
import uk.org.openseizuredetector.data.SdData;
import uk.org.openseizuredetector.datasource.SdDataSource;
import uk.org.openseizuredetector.utils.OsdUtil;
import uk.org.openseizuredetector.utils.PersistentFileLogger;
import uk.org.openseizuredetector.utils.SettingsUtil;
import android.content.Context;
import android.content.res.AssetManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import uk.org.openseizuredetector.data.logging.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.StringTokenizer;

import fi.iki.elonen.NanoHTTPD;


/**
 * Class describing the seizure detector web server - appears on port
 * 8080.
 */
public class SdWebServer extends NanoHTTPD {
    private String TAG = "WebServer";
    private SdData mSdData;
    private SdServer mSdServer;
    private Context mContext;
    private Handler mHandler;
    private OsdUtil mUtil;
    private ConnectSessionManager mConnectSessionManager = new ConnectSessionManager();

    public SdWebServer(Context context, SdData sdData, SdServer sdServer) {
        // Set the port to listen on (8080)
        super(8080);
        mSdData = sdData;
        mContext = context;
        mSdServer = sdServer;
        mHandler = new Handler(Looper.getMainLooper());
        mUtil = new OsdUtil(mContext, mHandler);
    }

    public void setSdData(SdData sdData) {
        // Log.v(TAG, "setSdData()");
        mSdData = sdData;
    }


    /**
     * Get the stored authentication token from SharedPreferences.
     * @return the stored token, or null if none is set
     */
    private String getStoredToken() {
        try {
            android.content.SharedPreferences SP = android.preference.PreferenceManager
                    .getDefaultSharedPreferences(mContext);
            String token = SP.getString("webApiAuthToken", null);
            Log.v(TAG, "getStoredToken() - token exists: " + (token != null));
            return token;
        } catch (Exception e) {
            Log.e(TAG, "getStoredToken() - error: " + e.toString());
            return null;
        }
    }

    /**
     * Check whether the provided token string is a valid token for the web server.
     * @param token the token string to check
     * @return true if the token is valid, false otherwise
     */
    private boolean isValidToken(String token) {
        String storedToken = getStoredToken();
        // If no token is stored, accept all requests (backwards compatible until auth is enabled)
        if (storedToken == null || storedToken.isEmpty()) {
            Log.w(TAG, "isValidToken() no token stored - authentication not enabled, returning true");
            return true;
        }
        // Compare the provided token with the stored token (case-sensitive, exact match)
        boolean valid = storedToken.equals(token);
        if (valid) {
            Log.v(TAG, "isValidToken() token matches stored token");
        } else {
            Log.w(TAG, "isValidToken() token mismatch - stored=" + storedToken + " provided=" + token);
        }
        return valid;
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri;
        Method method;
        Map<String, String> header;
        Map<String, String> parameters;
        Map<String, String> files = new HashMap<String, String>();
        NanoHTTPD.Response res = null;
        String responseMimeType = "application/json";

        if (session.getMethod() == Method.POST) {
            // We try to parse the 'files' part of POST requests to get the data
            try {
                if (!"/auth/connect".equals(session.getUri())) {
                    session.parseBody(files);
                }
            } catch (IOException ioe) {
                Log.e(TAG, "IOError parsing body of request");
                return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "SERVER INTERNAL ERROR: IOException: " + ioe.getMessage());
            } catch (ResponseException re) {
                Log.e(TAG, "ResponseException parsing body of request" + re.getMessage());
                return new Response(re.getStatus(), MIME_PLAINTEXT, re.getMessage());
            }
        }
        uri = session.getUri();
        method = session.getMethod();
        header = session.getHeaders();
        parameters = session.getParms();

        Log.v(TAG, "WebServer.serve() - uri=" + uri + " Method=" + method.toString());
        String answer = "{'msg': 'Error - you should not see this message! - Something wrong in WebServer.serve()'}";

        // Debugging parameters and headers by echoing to the log.
        Iterator it = parameters.keySet().iterator();
        while (it.hasNext()) {
            Object key = it.next();
            Object value = parameters.get(key);
            Log.v(TAG,"Request parameters - key="+key+" value="+value);
        }
        it = header.keySet().iterator();
        while (it.hasNext()) {
            Object key = it.next();
            Object value = header.get(key);
            Log.v(TAG,"Request header - key="+key+" value="+value);
        }

        // We allow unauthenticated requests from localhost (127.0.0.1)
        boolean isLocalhostRequest = false;
        if (header.get("remote-addr") != null) {
            Log.v(TAG, "Request from remote address: " + header.get("remote-addr"));
            if (header.get("remote-addr").equals("127.0.0.1")) {
                Log.v(TAG, "Request from localhost - authentication not required");
                isLocalhostRequest = true;
            }
        }

        // Handle /auth/session endpoint (create new pairing session)
        if (uri.equals("/auth/session")) {
            if (method == Method.POST) {
                return handleAuthSessionPost(session);
            }
        }
        
        // Handle /auth/connect endpoint (submit PIN to authenticate)
        if (uri.equals("/auth/connect")) {
            if (method == Method.POST) {
                return handleAuthConnectPost(session);
            }
        }
        
        // Handle /auth/status endpoint (check if session is active)
        if (uri.equals("/auth/status")) {
            if (method == Method.GET) {
                return handleAuthStatusGet();
            }
        }

        // Extract the supplied authorization token from the request header or cookie
        String authHeader = header.get("authorization"); // NanoHTTPD lowercases header keys
        String token = null;
        if (authHeader != null) {
            // Match "Bearer <token>" case-insensitively on "Bearer"
            if (authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                token = authHeader.substring(7).trim();
            }
        }

        if (token == null) {
            String cookies = header.get("cookie");
            if (cookies != null) {
                String[] cookieParts = cookies.split(";");
                for (String part : cookieParts) {
                    String[] kv = part.split("=");
                    if (kv.length == 2 && kv[0].trim().equalsIgnoreCase("session_token")) {
                        token = kv[1].trim();
                        break;
                    }
                }
            }
        }

        // Check if authentication is required for this endpoint
        String storedToken = getStoredToken();
        boolean authRequired = isAuthenticationRequired();
        Log.d(TAG, "serve() - uri=" + uri + ", isLocalhostRequest=" + isLocalhostRequest + 
                ", storedToken exists=" + (storedToken != null) + ", authRequired=" + authRequired + 
                ", providedToken=" + token);
        
        // For root and index.html, check auth before rewriting URI
        if ((uri.equals("/") || uri.equals("/index.html")) && authRequired) {
            Log.d(TAG, "serve() - checking auth for / or /index.html");
            if (token == null || token.isEmpty() || !isValidToken(token)) {
                Log.i(TAG, "Unauthenticated request to / or /index.html - returning auth form");
                return serveAuthForm();
            }
            Log.d(TAG, "serve() - request to / or /index.html is authenticated");
        }
        
        // For other protected endpoints, reject if not authenticated
        if (authRequired && (token == null || token.isEmpty() || !isValidToken(token))) {
            if (!uri.startsWith("/auth/") && !uri.startsWith("/js/") && !uri.startsWith("/css/") && 
                !uri.startsWith("/img/") && !uri.startsWith("/favicon")) {
                Log.i(TAG, "Unauthorized request to " + uri + " - token is null or invalid and not from localhost - token=" + token+" - isValidToken=" + isValidToken(token));
                Response unauthorized = new Response(
                        Response.Status.UNAUTHORIZED,
                        NanoHTTPD.MIME_PLAINTEXT,
                        "Unauthorized"
                );
                unauthorized.addHeader("WWW-Authenticate", "Bearer");
                return unauthorized;
            }
        } else {
            Log.v(TAG, "Authorized request - token is valid or from localhost - token=" + token + " - isValidToken=" + isValidToken(token));
        }

        if (uri.equals("/")) uri = "/index.html";
        switch (uri) {
            case "/data":
                switch (method) {
                    case GET:
                        //Log.v(TAG,"WebServer.serve() - Returning data");
                        try {
                            Log.v(TAG, "WebServer.serve() - GET /data - sending " + mSdData.toString());
                            answer = mSdData.toString();
                        } catch (Exception ex) {
                            Log.e(TAG, "Error Creating Data Object - " + ex.toString());
                            answer = "{'msg': 'Error Creating Data Object'}";
                        }
                        break;
                    case POST:
                        Log.v(TAG, "WebServer.serve() - POST /data - receiving data from device: parameters=" + parameters.toString());
                        Log.v(TAG, "              header=" + header.toString());
                        Log.v(TAG, "              files=" + files.toString());
                        String postData = files.get("postData");
                        Log.v(TAG, "              postData=" + postData);
                        if (mSdServer.mSdDataSourceName.equals("Garmin")) {
                            // Send the data to the SdDataSource so the app can pick it up.
                            if (parameters.get("dataObj") != null) {
                                Log.v(TAG, "passing parameters to data source");
                                answer = mSdServer.mSdDataSource.updateFromJSON(parameters.get("dataObj").toString());
                            } else {
                                Log.v(TAG, "Passing postData to data source");
                                answer = mSdServer.mSdDataSource.updateFromJSON(files.get("postData"));
                            }
                        } else {
                            Log.i(TAG, "Web server received data, but datasource is not set to 'Garmin' - Ignoring");
                            mUtil.showToast("Web server received data, but datasource is not set to 'Garmin' - Ignoring");
                        }
                        break;
                    default:
                        Log.e(TAG, "WebServer.serve() - Unrecognised method - " + method);
                }
                break;

            case "/settings":
                switch (method) {
                    case GET:
                        Log.v(TAG,"WebServer.serve() - Returning settings");
                        try {
                            answer = mSdData.toSettingsJSON();
                        } catch (Exception ex) {
                            Log.e(TAG, "Error Creating Data Object - " + ex.toString());
                            answer = "{'msg': 'Error Creating Data Object'}";
                        }
                        break;
                    case POST:
                        Log.v(TAG, "WebServer.serve() - POST /settings - receiving data from device: parameters=" + parameters.toString());
                        Log.v(TAG, "              header=" + header.toString());
                        Log.v(TAG, "              files=" + files.toString());
                        // Send the data to the SdDataSource so the app can pick it up.
                        if (parameters != null) {
                            Log.v(TAG, "passing parameters to data source");
                            answer = mSdServer.mSdDataSource.updateFromJSON(parameters.get("dataObj").toString());
                        } else {
                            Log.v(TAG, "Passing postData to data source");
                            answer = mSdServer.mSdDataSource.updateFromJSON(files.get("postData"));
                        }
                        //mSdServer.mSdDataSource.updateFromJSON(parameters.toString());
                        break;
                    default:
                        Log.e(TAG, "WebServer.serve() - Unrecognised method - " + method);
                }
                break;
            case "/spectrum":
                Log.v(TAG, "WebServer.serve() - Returning spectrum - 1");
                try {
                    JSONObject jsonObj = new JSONObject();
                    Log.v(TAG, "WebServer.serve() - Returning spectrum - 2");
                    // Initialised it this way because one phone was ok with JSONArray(mSdData.simpleSpec), and the other crashed...
                    JSONArray arr = new JSONArray();
                    for (int i = 0; i < mSdData.simpleSpec.length; i++) {
                        arr.put(mSdData.simpleSpec[i]);
                    }

                    Log.v(TAG, "WebServer.serve() - Returning spectrum - 3");
                    jsonObj.put("simpleSpec", arr);
                    Log.v(TAG, "WebServer.serve() - Returning spectrum - 4");
                    answer = jsonObj.toString();
                    Log.v(TAG, "WebServer.serve() - Returning spectrum - 5" + answer);
                } catch (Exception ex) {
                    Log.e(TAG, "Error Creating Data Object - " + ex.toString());
                    answer = "{'msg' : 'Error Creating Data Object'}";
                }
                break;

            case "/acceptalarm":
                Log.v(TAG, "WebServer.serve() - Accepting alarm");
                mSdServer.acceptAlarm();
                answer = "{'msg' : 'Alarm Accepted'}";
                break;

            case "/config":
                switch (method) {
                    case GET:
                        try {
                            JSONObject prefsJson = SettingsUtil.getPreferencesAsJson(mContext);
                            answer = prefsJson.toString();
                        } catch (Exception ex) {
                            Log.v(TAG, "Error Creating Config Object - " + ex.toString());
                            return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                                    "Error Creating Config Object: " + ex.getMessage());
                        }
                        break;
                    case POST:
                        String configPayload = null;
                        if (parameters != null && parameters.get("dataObj") != null) {
                            configPayload = parameters.get("dataObj").toString();
                        } else if (files != null) {
                            configPayload = files.get("postData");
                        }
                        SettingsUtil.UpdateResult updateResult = SettingsUtil.applyPreferencesFromJson(mContext, configPayload);
                        if (updateResult.errorMessage != null) {
                            return new Response(Response.Status.BAD_REQUEST, MIME_PLAINTEXT,
                                    updateResult.errorMessage);
                        }
                        answer = updateResult.toJson().toString();
                        if (updateResult.hasChanges()) {
                            // Restart server after response is prepared.
                            mHandler.post(() -> {
                                mUtil.stopServer();
                                mHandler.postDelayed(() -> mUtil.startServer(), 1500);
                            });
                        }
                        break;
                    default:
                        Log.e(TAG, "WebServer.serve() - Unrecognised method - " + method);
                }
                break;

            default:
                if (uri.startsWith("/index.html") ||
                        uri.startsWith("/logfiles.html") ||
                        uri.startsWith("/favicon.ico") ||
                        uri.startsWith("/js/") ||
                        uri.startsWith("/css/") ||
                        uri.startsWith("/img/")) {
                    //Log.v(TAG,"Serving File");
                    return serveFile(uri);
                } else if (uri.startsWith("/logs")) {
                    Log.v(TAG, "WebServer.serve() - serving data logs - uri=" + uri);
                    NanoHTTPD.Response resp = serveLogFile(uri);
                    Log.v(TAG, "WebServer.serve() - response = " + resp.toString());
                    return resp;
                } else {
                    Log.e(TAG, "WebServer.serve() - Unknown uri -" +
                            uri);
                    answer = "{'msg' : 'Unknown URI: " + uri + "'}";
                }
        }
        res = new NanoHTTPD.Response(answer);
        res.setMimeType(responseMimeType);
        Log.v(TAG, "WebServer.serve() - returning " + res.getData() + ", mime=" + res.getMimeType() + ", status=" + res.getStatus());
        return (res);
    }


    /**
     * Return a file from the external storage folder
     */
    NanoHTTPD.Response serveLogFile(String uri) {
        NanoHTTPD.Response res;
        InputStream ip = null;
        String uripart;
        Log.v(TAG, "serveLogFile(" + uri + ")");
        try {
            if (ip != null) ip.close();
            StringTokenizer uriParts = new StringTokenizer(uri, "/");
            Log.v(TAG, "serveExternalFile - number of tokens = " + uriParts.countTokens());
            while (uriParts.hasMoreTokens()) {
                uripart = uriParts.nextToken();
                Log.v(TAG, "uripart=" + uripart);
            }

            // If we have only given a "/logs" URI, return a list of
            // available files.
            // Re-start the StringTokenizer from the start.
            uriParts = new StringTokenizer(uri, "/");
            Log.v(TAG, "serveExternalFile - number of tokens = "
                    + uriParts.countTokens());
            if (uriParts.countTokens() == 1) {
                Log.v(TAG, "Returning list of files");

                try {
                    JSONObject jsonObj = new JSONObject();
                    Set<String> fileNames = new LinkedHashSet<>();
                    PersistentFileLogger logger = mUtil.getFileLogger();
                    if (logger != null) {
                        File[] dataFiles = logger.getDataLogFiles();
                        for (File file : dataFiles) {
                            if (file != null) {
                                fileNames.add(file.getName());
                            }
                        }
                        File[] persistentFiles = logger.getLogFiles();
                        for (File file : persistentFiles) {
                            if (file != null) {
                                fileNames.add(file.getName());
                            }
                        }
                    }

                    JSONArray arr = new JSONArray();
                    for (String name : fileNames) {
                        arr.put(name);
                    }
                    jsonObj.put("logFileList", arr);
                    res = new NanoHTTPD.Response(NanoHTTPD.Response.Status.OK,
                            "text/html", jsonObj.toString());
                } catch (Exception ex) {
                    res = new NanoHTTPD.Response(NanoHTTPD.Response.Status.OK,
                            "text/html", "ERROR - " + ex.toString());
                }
                return res;
            }

            uripart = uriParts.nextToken();  // This will just be /logs
            uripart = uriParts.nextToken();  // this is the requested file.
            if (uripart.contains("/") || uripart.contains("..")) {
                return new NanoHTTPD.Response("serveLogFile(): Invalid file name " + uri);
            }

            PersistentFileLogger logger = mUtil.getFileLogger();
            if (logger == null) {
                return new NanoHTTPD.Response("serveLogFile(): Logger unavailable " + uri);
            }

            File dataFile = logger.getDataLogFile(uripart);
            File persistentFile = new File(logger.getLogDir(), uripart);
            File targetFile = dataFile.exists() ? dataFile : persistentFile;
            if (!targetFile.exists()) {
                return new NanoHTTPD.Response("serveLogFile(): Error Opening file " + uri);
            }

            String fname = targetFile.getAbsolutePath();
            Log.v(TAG, "serveLogFile - uri=" + uri + ", fname=" + fname);
            ip = new FileInputStream(fname);
            String mimeStr = "text/html";
            res = new NanoHTTPD.Response(NanoHTTPD.Response.Status.OK,
                    mimeStr, ip);
            res.addHeader("Content-Length", "" + ip.available());
        } catch (IOException ex) {
            Log.v(TAG, "serveLogFile(): Error Opening File - " + ex.toString());
            res = new NanoHTTPD.Response("serveLogFile(): Error Opening file " + uri);
        }
        return (res);
    }

    /**
     * Return a file from the apps /assets folder
     */
    NanoHTTPD.Response serveFile(String uri) {
        NanoHTTPD.Response res;
        InputStream ip = null;
        try {
            if (ip != null) ip.close();
            String assetPath = "www";
            String fname = assetPath + uri;
            //Log.v(TAG,"serveFile - uri="+uri+", fname="+fname);
            AssetManager assetManager = mContext.getResources().getAssets();
            ip = assetManager.open(fname);
            String mimeStr = "text/html";
            res = new NanoHTTPD.Response(NanoHTTPD.Response.Status.OK,
                    mimeStr, ip);
            res.addHeader("Content-Length", "" + ip.available());
        } catch (IOException ex) {
            Log.v(TAG, "serveFile(): Error Opening File - " + ex.toString());
            res = new NanoHTTPD.Response("serveFile(): Error Opening file " + uri);
        }
        return (res);
    }

    /**
     * Handle POST /auth/session - Creates a new pairing session with a PIN.
     * Only available from localhost (host device app only).
     */
    private Response handleAuthSessionPost(IHTTPSession session) {
        // Check it's from localhost (only host device app can create sessions)
        String remoteAddr = session.getHeaders().get("remote-addr");
        if (remoteAddr == null || !remoteAddr.equals("127.0.0.1")) {
            Log.w(TAG, "handleAuthSessionPost() - unauthorized attempt from " + remoteAddr);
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
            Log.e(TAG, "handleAuthSessionPost() - Error creating session: " + e.toString());
            return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                    "Error creating session: " + e.getMessage());
        }
    }

    /**
     * Handle POST /auth/connect - Remote device submits PIN to get authentication token.
     * Not protected - but requires valid PIN from active session.
     */
    private Response handleAuthConnectPost(IHTTPSession session) {
        // Parse JSON body to get PIN
        String pin = null;
        String body = null;
        
        Log.v(TAG, "handleAuthConnectPost() - Incoming headers: " + session.getHeaders().toString());
        
        try {
            // Use parseBody for all requests - it handles both form data and raw JSON
            // NanoHTTPD stores raw POST data (non-form-data) in files["postData"]
            Log.v(TAG, "handleAuthConnectPost() - Calling parseBody");
            Map<String, String> files = new HashMap<>();
            try {
                session.parseBody(files);
                Log.v(TAG, "handleAuthConnectPost() - parseBody completed, files keys: " + files.keySet().toString());
                
                // Check all keys in files map
                for (String key : files.keySet()) {
                    String value = files.get(key);
                    Log.v(TAG, "handleAuthConnectPost() - File key: " + key + " = " + (value != null ? value.substring(0, Math.min(value.length(), 50)) : "null"));
                }
                
                // Get body from postData (works for both form data and raw JSON)
                body = files.get("postData");
                if (body != null) {
                    Log.v(TAG, "handleAuthConnectPost() - Got body from postData: " + body);
                } else {
                    Log.w(TAG, "handleAuthConnectPost() - No postData in files map");
                }
            } catch (Exception e) {
                Log.w(TAG, "handleAuthConnectPost() - parseBody failed: " + e.toString());
                e.printStackTrace();
            }

            // Parse the body as JSON
            if (body != null && !body.isEmpty()) {
                Log.v(TAG, "handleAuthConnectPost() - Parsing body as JSON: " + body);
                try {
                    JSONObject json = new JSONObject(body);
                    Log.v(TAG, "handleAuthConnectPost() - JSON parsed successfully, keys: " + json.names().toString());
                    
                    pin = json.optString("pin", null);
                    Log.v(TAG, "handleAuthConnectPost() - Extracted PIN: " + (pin != null ? "found" : "null"));
                    
                    if (pin != null) {
                        Log.v(TAG, "handleAuthConnectPost() - PIN value: " + pin);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "handleAuthConnectPost() - JSON parsing failed: " + e.toString());
                    throw e;
                }
            } else {
                Log.w(TAG, "handleAuthConnectPost() - Body is null or empty after parsing");
            }
        } catch (Exception e) {
            Log.e(TAG, "handleAuthConnectPost() - Error parsing body: " + e.toString());
            e.printStackTrace();
            return new Response(Response.Status.BAD_REQUEST, "application/json",
                    "{\"status\": \"error\", \"message\": \"Invalid JSON in request body\"}");
        }

        Log.v(TAG, "handleAuthConnectPost() - Final PIN check: pin=" + pin + ", isEmpty=" + (pin != null ? pin.isEmpty() : "N/A"));
        
        if (pin == null || pin.isEmpty()) {
            Log.w(TAG, "handleAuthConnectPost() - PIN is null or empty, returning error");
            try {
                JSONObject error = new JSONObject();
                error.put("status", "error");
                error.put("message", "PIN is required");
                return new Response(Response.Status.BAD_REQUEST, "application/json", error.toString());
            } catch (Exception e) {
                return new Response(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "PIN is required");
            }
        }
        
        Log.v(TAG, "handleAuthConnectPost() - PIN validation passed, proceeding");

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
            response.put("expiresIn", 86400);  // 24 hours

            Response res = new Response(Response.Status.OK, "application/json", response.toString());
            res.addHeader("Cache-Control", "no-cache");
            res.addHeader("Set-Cookie", "session_token=" + token + "; Path=/; HttpOnly; SameSite=Lax");
            return res;
        } catch (Exception e) {
            Log.e(TAG, "handleAuthConnectPost() - Error generating token: " + e.toString());
            return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                    "Error generating token: " + e.getMessage());
        }
    }

    /**
     * Handle GET /auth/status - Check if a pairing session is currently active.
     * Not protected - allows remote device to see if session is active without credentials.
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
            Log.e(TAG, "handleAuthStatusGet() - Error: " + e.toString());
            return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                    "Error: " + e.getMessage());
        }
    }

    /**
     * Generate a random bearer token (128 bits = 32 hex characters).
     */
    private String generateBearerToken() {
        java.util.Random random = new java.util.Random();
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append(String.format("%x", random.nextInt(16)));
        }
        return sb.toString();
    }

    private boolean isAuthenticationRequired() {
        try {
            android.content.SharedPreferences SP = android.preference.PreferenceManager
                .getDefaultSharedPreferences(mContext);
            boolean authReq = SP.getBoolean("RequireAuthentication", true);
            Log.i(TAG, "RequireAuthentication: " + authReq);
            return authReq;
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving RequireAuthentication: " + e.toString());
            return true;  // Default to requiring authentication if error occurs
        }
    }

    /**
     * Store the authentication token in SharedPreferences so it persists across sessions.
     */
    private void storeToken(String token) {
        if (mSdServer == null || mSdServer.mSdData == null) {
            Log.w(TAG, "storeToken() - mSdServer or mSdData is null, cannot store token");
            return;
        }
        try {
            android.content.SharedPreferences SP = android.preference.PreferenceManager
                    .getDefaultSharedPreferences(mContext);
            android.content.SharedPreferences.Editor editor = SP.edit();
            editor.putString("webApiAuthToken", token);
            editor.apply();
            Log.i(TAG, "Token stored in SharedPreferences: " + token);
        } catch (Exception e) {
            Log.e(TAG, "Error storing token: " + e.toString());
        }
    }

    /**
     * Serve an HTML form asking for PIN authentication.
     * This is shown when a remote device accesses the web page but hasn't authenticated.
     */
    private Response serveAuthForm() {
        String html = "<!DOCTYPE html>\n" +
                "<html lang=\"en\">\n" +
                "<head>\n" +
                "  <meta charset=\"utf-8\">\n" +
                "  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
                "  <title>Open Seizure Detector - Authentication</title>\n" +
                "  <style>\n" +
                "    * { box-sizing: border-box; }\n" +
                "    body { font-family: sans-serif; text-align: center; padding: 2rem; background: #f0f0f0; margin: 0; }\n" +
                "    .container { max-width: 400px; margin: 0 auto; background: white; padding: 2rem; border-radius: 8px; box-shadow: 0 2px 8px rgba(0,0,0,0.1); }\n" +
                "    h1 { color: #333; margin-top: 0; }\n" +
                "    .form-group { margin: 1.5rem 0; }\n" +
                "    label { display: block; margin-bottom: 0.5rem; color: #666; font-weight: 500; }\n" +
                "    input[type=\"text\"] { padding: 0.75rem; font-size: 1.5rem; width: 100%; border: 2px solid #ddd; border-radius: 4px; text-align: center; letter-spacing: 0.2em; font-family: monospace; font-weight: bold; }\n" +
                "    input[type=\"text\"]:focus { outline: none; border-color: #007bff; }\n" +
                "    button { padding: 0.75rem 1.5rem; font-size: 1rem; cursor: pointer; background: #007bff; color: white; border: none; border-radius: 4px; width: 100%; font-weight: 600; }\n" +
                "    button:hover { background: #0056b3; }\n" +
                "    .error { color: #dc3545; margin-top: 1rem; display: none; }\n" +
                "    .info { color: #666; font-size: 0.9rem; margin-top: 1.5rem; line-height: 1.6; }\n" +
                "  </style>\n" +
                "</head>\n" +
                "<body>\n" +
                "  <div class=\"container\">\n" +
                "    <h1>Open Seizure Detector</h1>\n" +
                "    <p>Authentication Required</p>\n" +
                "    <div class=\"form-group\">\n" +
                "      <label for=\"pin\">Enter PIN from host device:</label>\n" +
                "      <input type=\"text\" id=\"pin\" placeholder=\"000000\" maxlength=\"6\" pattern=\"[0-9]{6}\" autocomplete=\"off\">\n" +
                "    </div>\n" +
                "    <button onclick=\"submitPin()\">Authenticate</button>\n" +
                "    <div id=\"status\" class=\"error\"></div>\n" +
                "    <div class=\"info\">\n" +
                "      <strong>How to get the PIN:</strong><br/>\n" +
                "      • Ask the host device owner<br/>\n" +
                "      • They should click \"Connect\" in the app<br/>\n" +
                "      • A PIN will appear on their screen<br/>\n" +
                "      • The PIN expires after 60 seconds\n" +
                "    </div>\n" +
                "  </div>\n" +
                "  <script>\n" +
                "    function submitPin() {\n" +
                "      var pin = document.getElementById('pin').value;\n" +
                "      if (pin.length !== 6 || !/^[0-9]{6}$/.test(pin)) {\n" +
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
                "          if (resp.expiresIn) {\n" +
                "            localStorage.setItem('osd_token_expiry', (Date.now() + (resp.expiresIn * 1000)).toString());\n" +
                "          }\n" +
                "          window.location.href = '/';\n" +
                "        } else {\n" +
                "          try {\n" +
                "            var error = JSON.parse(xhr.responseText);\n" +
                "            showError(error.message || 'Authentication failed');\n" +
                "          } catch (e) {\n" +
                "            showError('Authentication failed');\n" +
                "          }\n" +
                "        }\n" +
                "      };\n" +
                "      xhr.onerror = function() {\n" +
                "        showError('Network error');\n" +
                "      };\n" +
                "      xhr.send(JSON.stringify({ pin: pin }));\n" +
                "    }\n" +
                "    function showError(msg) {\n" +
                "      var status = document.getElementById('status');\n" +
                "      status.innerText = msg;\n" +
                "      status.style.display = 'block';\n" +
                "    }\n" +
                "    // Auto-focus PIN input\n" +
                "    document.getElementById('pin').focus();\n" +
                "    // Allow Enter key to submit\n" +
                "    document.getElementById('pin').addEventListener('keypress', function(e) {\n" +
                "      if (e.key === 'Enter') submitPin();\n" +
                "    });\n" +
                "  </script>\n" +
                "</body>\n" +
                "</html>";

        Response res = new Response(Response.Status.UNAUTHORIZED, "text/html", html);
        res.addHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        return res;
    }

}
