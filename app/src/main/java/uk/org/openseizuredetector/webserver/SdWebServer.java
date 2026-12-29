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
import uk.org.openseizuredetector.pairing.DeviceNames;
import uk.org.openseizuredetector.pairing.PairedDeviceStore;
import uk.org.openseizuredetector.pairing.PairingNotifier;
import uk.org.openseizuredetector.pairing.RequestSigner;
import uk.org.openseizuredetector.pairing.RequestVerifier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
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
    /** Preference: when true, remote requests need a valid credential. */
    public static final String PREF_REQUIRE_AUTHENTICATION = "RequireAuthentication";
    private RequestVerifier mVerifier = null;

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


    private synchronized RequestVerifier getVerifier() {
        if (mVerifier == null) {
            mVerifier = new RequestVerifier(PairedDeviceStore.getInstance(mContext),
                    RequestVerifier.DEFAULT_WINDOW_SECONDS, System::currentTimeMillis);
        }
        return mVerifier;
    }

    /**
     * Check a request signed by a Network Data Source (see doc/NetworkDatasourcePairing.md).
     * @return null if the request is accepted, or the response to send if it is refused
     */
    private Response checkDeviceCredential(Method method, String path, String query, String token) {
        // The signature does not cover a request body, so only GET is accepted this way.
        if (method != Method.GET) {
            Log.i(TAG, "checkDeviceCredential(): " + method + " " + path + " refused for a signed credential");
            return new Response(Response.Status.FORBIDDEN, MIME_PLAINTEXT,
                    "Only GET requests are accepted from a paired Network Data Source");
        } else {
            Log.d(TAG, "checkDeviceCredential(): " + method + " " + path + " with token length " + (token == null ? 0 : token.length()));
        }
        RequestVerifier.Verdict verdict = getVerifier().verify(method.toString(), path, query, token);
        if (!verdict.ok()) {
            Log.i(TAG, "checkDeviceCredential(): request refused - " + verdict.result);
            Response unauthorized = new Response(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "Unauthorized");
            unauthorized.addHeader("WWW-Authenticate", "Bearer");
            return unauthorized;
        }
        // The first signed request from a device that was shown a QR code completes its pairing.
        PairedDeviceStore.Device justPaired =
                PairedDeviceStore.getInstance(mContext).markUsed(verdict.deviceId);
        if (justPaired != null) {
            PairingNotifier.notifyDevicePaired(mContext, justPaired.name);
        }
        return null;
    }

    /**
     * Adds the server's clock to every response, so that a paired phone whose own clock is
     * wrong can still sign its requests correctly.
     */
    @Override
    public Response serve(IHTTPSession session) {
        Response res = serveInternal(session);
        if (res != null) {
            res.addHeader("X-OSD-Time", Long.toString(System.currentTimeMillis() / 1000));
        }
        return res;
    }

    private Response serveInternal(IHTTPSession session) {
        String uri;
        Method method;
        Map<String, String> header;
        Map<String, String> parameters;
        Map<String, String> files = new HashMap<String, String>();
        NanoHTTPD.Response res = null;
        String responseMimeType = "application/json";

        uri = session.getUri();
        method = session.getMethod();
        header = session.getHeaders();

        Log.v(TAG, "WebServer.serve() - uri=" + uri + " Method=" + method.toString());
        String answer = "{'msg': 'Error - you should not see this message! - Something wrong in WebServer.serve()'}";

        // Debugging headers by echoing to the log (the parameters are logged after the body is read).
        Iterator it = header.keySet().iterator();
        while (it.hasNext()) {
            Object key = it.next();
            Object value = isSensitiveHeader((String) key) ? "[redacted]" : header.get(key);
            Log.v(TAG,"Request header - key="+key+" value="+value);
        }

        // Requests from this device (loopback, 127.0.0.0/8 or ::1) skip authentication
        boolean isLocalhostRequest = isLocalhostAddress(header.get("remote-addr"));
        if (isLocalhostRequest) {
            Log.v(TAG, "Request from localhost - authentication not required");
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

        // The credential is the Authorization header.  A signed credential (see
        // doc/NetworkDatasourcePairing.md) always contains dots, so a value with dots is checked
        // as a device credential.  Any other value is not a credential.
        String authHeader = header.get("authorization"); // NanoHTTPD lowercases header keys
        String credential = null;
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            credential = authHeader.substring(7).trim();
        }

        boolean authRequired = isAuthenticationRequired();
        Log.d(TAG, "serve() - uri=" + uri + ", isLocalhostRequest=" + isLocalhostRequest +
                ", authRequired=" + authRequired + ", credentialProvided=" + (credential != null));

        boolean deviceAuthorised = false;
        if (authRequired && !isLocalhostRequest && credential != null && credential.indexOf('.') >= 0) {
            Response denied = checkDeviceCredential(method, uri, session.getQueryParameterString(), credential);
            if (denied != null) return denied;
            deviceAuthorised = true;
        }

        // The page itself and its scripts contain no data, so they are served without a credential.
        // The page shows the PIN form when it has no credential, and every data request is signed.
        if (authRequired && !isLocalhostRequest && !deviceAuthorised && !isPublicPage(uri) && !uri.startsWith("/auth/")) {
            Log.i(TAG, "Unauthorized request to " + uri + " - no valid credential and not from localhost");
            Response unauthorized = new Response(
                    Response.Status.UNAUTHORIZED,
                    NanoHTTPD.MIME_PLAINTEXT,
                    "Unauthorized"
            );
            unauthorized.addHeader("WWW-Authenticate", "Bearer");
            return unauthorized;
        }

        // Read the body of a POST only now that the request has passed the checks above.  Reading
        // it copies the whole body to a temporary file, so a remote device that has not been
        // authorised must not be able to make the phone do that.  (A remote request that has
        // passed the checks while authentication is required can only be for a page, or for an
        // /auth/ path, and neither uses a body.)
        if (method == Method.POST && (isLocalhostRequest || !authRequired)) {
            try {
                session.parseBody(files);
            } catch (IOException ioe) {
                Log.e(TAG, "IOError parsing body of request");
                return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "SERVER INTERNAL ERROR: IOException: " + ioe.getMessage());
            } catch (ResponseException re) {
                Log.e(TAG, "ResponseException parsing body of request" + re.getMessage());
                return new Response(re.getStatus(), MIME_PLAINTEXT, re.getMessage());
            }
        }
        parameters = session.getParms();
        it = parameters.keySet().iterator();
        while (it.hasNext()) {
            Object key = it.next();
            Object value = parameters.get(key);
            Log.v(TAG,"Request parameters - key="+key+" value="+value);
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
                        Log.v(TAG, "              header=" + redactHeaders(header));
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
                        Log.v(TAG, "              header=" + redactHeaders(header));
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
        if (!isLocalhostAddress(remoteAddr)) {
            Log.w(TAG, "handleAuthSessionPost() - unauthorized attempt from " + remoteAddr);
            return new Response(Response.Status.FORBIDDEN, MIME_PLAINTEXT,
                    "Session creation only allowed from localhost");
        }

        // Read and ignore any body, so that it is not taken for the start of the next request
        // on this connection.
        try {
            session.parseBody(new HashMap<String, String>());
        } catch (Exception e) {
            Log.v(TAG, "handleAuthSessionPost() - no body: " + e.toString());
        }

        // Create new session
        mConnectSessionManager.startNewSession();

        try {
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("pin", mConnectSessionManager.getActivePin());
            response.put("expiresIn", ConnectSessionManager.SESSION_SECONDS);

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
     * Handle POST /auth/connect - a remote device submits the PIN from the host's Connect screen.
     *
     * Body {"pin": "123456"} is a web browser.  Body {"pin": "123456", "name": "..."} is a
     * Network Data Source.  Both get the same thing: a new paired device, with an id and a
     * 256-bit key that they use to sign each request.  The key is returned once, here.
     *
     * Not protected - but requires valid PIN from active session.
     */
    private Response handleAuthConnectPost(IHTTPSession session) {
        String pin = null;
        String deviceName = null;
        String body = null;

        Log.v(TAG, "handleAuthConnectPost() - Incoming headers: " + redactHeaders(session.getHeaders()));

        // Anyone on the network can send this request, and reading a body copies all of it to a
        // temporary file, so refuse a body that is larger than a PIN request can be.
        if (!isSmallBody(session.getHeaders().get("content-length"), MAX_CONNECT_BODY_BYTES)) {
            Log.w(TAG, "handleAuthConnectPost() - oversized body refused");
            return new Response(Response.Status.BAD_REQUEST, "application/json",
                    "{\"status\": \"error\", \"message\": \"Request body is too large\"}");
        }

        try {
            // parseBody handles both form data and raw JSON: raw POST data is stored in files["postData"].
            // The body contains the PIN, so it is not logged.
            Map<String, String> files = new HashMap<>();
            try {
                session.parseBody(files);
                body = files.get("postData");
            } catch (Exception e) {
                Log.w(TAG, "handleAuthConnectPost() - parseBody failed: " + e.toString());
            }
            if (body != null && !body.isEmpty()) {
                JSONObject json = new JSONObject(body);
                pin = json.optString("pin", null);
                deviceName = json.optString("name", null);
            } else {
                Log.w(TAG, "handleAuthConnectPost() - Body is null or empty after parsing");
            }
        } catch (Exception e) {
            Log.e(TAG, "handleAuthConnectPost() - Error parsing body: " + e.toString());
            return new Response(Response.Status.BAD_REQUEST, "application/json",
                    "{\"status\": \"error\", \"message\": \"Invalid JSON in request body\"}");
        }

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

        // Get client IP for rate limiting
        String clientIp = session.getHeaders().get("remote-addr");
        if (clientIp == null) clientIp = "unknown";

        // Validate PIN.  The answer says what went wrong, so that the person typing it knows
        // whether to look at the phone again (wrong PIN), ask for a new one (expired) or wait.
        ConnectSessionManager.PinCheck check = mConnectSessionManager.checkPin(pin, clientIp);
        if (check != ConnectSessionManager.PinCheck.OK) {
            String code;
            String message;
            switch (check) {
                case LOCKED_OUT:
                    code = "locked_out";
                    message = "Too many wrong PINs from this device. Wait a few minutes, then try again.";
                    break;
                case NO_ACTIVE_PIN:
                    code = "pin_expired";
                    message = "That PIN has expired. Look at the phone for the new PIN.";
                    break;
                default:
                    code = "wrong_pin";
                    message = "That PIN is not right. Check the 6 digits shown on the phone.";
                    break;
            }
            try {
                JSONObject error = new JSONObject();
                error.put("status", "error");
                error.put("code", code);
                error.put("message", message);
                long expiresIn = mConnectSessionManager.getExpiresInMillis() / 1000;
                if (expiresIn > 0) {
                    error.put("expiresIn", expiresIn);
                }
                return new Response(Response.Status.UNAUTHORIZED, "application/json", error.toString());
            } catch (Exception e) {
                return new Response(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, message);
            }
        }

        String name = DeviceNames.clean(deviceName, "Web browser " + clientIp);
        try {
            PairedDeviceStore.Offer offer = PairedDeviceStore.getInstance(mContext).createActive(name);
            PairingNotifier.notifyDevicePaired(mContext, offer.device.name);
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("id", offer.device.id);
            response.put("key", RequestSigner.b64(offer.key));
            Response res = new Response(Response.Status.OK, "application/json", response.toString());
            res.addHeader("Cache-Control", "no-store");
            Log.i(TAG, "handleAuthConnectPost() - device paired from " + clientIp);
            return res;
        } catch (Exception e) {
            Log.e(TAG, "handleAuthConnectPost() - Error creating device: " + e.toString());
            return new Response(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT,
                    "Error creating device: " + e.getMessage());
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
     * @return true for the page, its scripts, styles and images.  These are served without a credential.
     */
    private static boolean isPublicPage(String uri) {
        return uri.equals("/") || uri.equals("/index.html") || uri.equals("/logfiles.html")
                || uri.equals("/favicon.ico") || uri.startsWith("/js/") || uri.startsWith("/css/")
                || uri.startsWith("/img/");
    }

    private boolean isAuthenticationRequired() {
        try {
            android.content.SharedPreferences SP = android.preference.PreferenceManager
                .getDefaultSharedPreferences(mContext);
            boolean authReq = SP.getBoolean(PREF_REQUIRE_AUTHENTICATION, true);
            Log.i(TAG, "RequireAuthentication: " + authReq);
            return authReq;
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving RequireAuthentication: " + e.toString());
            return true;  // Default to requiring authentication if error occurs
        }
    }

    /**
     * @param remoteAddr the remote-addr header of a request (an IP literal from the socket)
     * @return true if the request came from this device
     */
    private static boolean isSensitiveHeader(String name) {
        return "authorization".equalsIgnoreCase(name) || "cookie".equalsIgnoreCase(name);
    }

    /**
     * @return a copy of the headers safe to log, with credential values replaced
     */
    private static Map<String, String> redactHeaders(Map<String, String> headers) {
        Map<String, String> safe = new HashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            safe.put(entry.getKey(), isSensitiveHeader(entry.getKey()) ? "[redacted]" : entry.getValue());
        }
        return safe;
    }

    /** The largest body that POST /auth/connect accepts: a PIN and a device name. */
    static final int MAX_CONNECT_BODY_BYTES = 1024;

    /**
     * @param contentLength the value of the Content-Length header (may be null)
     * @return true if the body is no larger than maxBytes.  Without a Content-Length, NanoHTTPD
     *         only reads what arrived with the headers (at most a few KB), so that counts as small.
     */
    static boolean isSmallBody(String contentLength, int maxBytes) {
        if (contentLength == null) return true;
        try {
            long n = Long.parseLong(contentLength.trim());
            return n >= 0 && n <= maxBytes;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isLocalhostAddress(String remoteAddr) {
        if (remoteAddr == null) {
            return false;
        }
        try {
            return InetAddress.getByName(remoteAddr).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }

}
