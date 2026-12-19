package uk.org.openseizuredetector.webserver;

import uk.org.openseizuredetector.SdServer;
import uk.org.openseizuredetector.data.SdData;
import uk.org.openseizuredetector.datasource.SdDataSource;
import uk.org.openseizuredetector.utils.OsdUtil;
import uk.org.openseizuredetector.utils.PersistentFileLogger;
import uk.org.openseizuredetector.utils.SettingsUtil;
import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import uk.org.openseizuredetector.data.logging.Log;
import uk.org.openseizuredetector.pairing.PairedDeviceStore;
import uk.org.openseizuredetector.pairing.RequestVerifier;
import androidx.preference.PreferenceManager;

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


    /** Preference key: when true, only paired devices (see PairedDeviceStore) may connect. */
    public static final String PREF_REQUIRE_PAIRED_DEVICES = "RequirePairedDevices";

    private RequestVerifier mVerifier = null;

    private boolean isPairedDeviceSecurityOn() {
        return PreferenceManager.getDefaultSharedPreferences(mContext)
                .getBoolean(PREF_REQUIRE_PAIRED_DEVICES, false);
    }

    private synchronized RequestVerifier getVerifier() {
        if (mVerifier == null) {
            mVerifier = new RequestVerifier(PairedDeviceStore.getInstance(mContext),
                    RequestVerifier.DEFAULT_WINDOW_SECONDS, System::currentTimeMillis);
        }
        return mVerifier;
    }

    /**
     * Check that a request comes from a paired device.
     * @return null if the request is allowed, or the response to send if it is not.
     */
    private Response checkPairedDevice(Method method, String path, String query, String token) {
        // The signature does not cover a request body, so only GET is accepted from paired devices.
        if (method != Method.GET) {
            Log.i(TAG, "checkPairedDevice(): " + method + " " + path + " refused while paired-device security is on");
            return new Response(Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT,
                    "Only GET requests are accepted while paired-device security is on");
        }
        RequestVerifier.Verdict verdict = getVerifier().verify(method.toString(), path, query, token);
        if (!verdict.ok()) {
            Log.i(TAG, "checkPairedDevice(): request refused - " + verdict.result);
            Response unauthorized = new Response(Response.Status.UNAUTHORIZED,
                    NanoHTTPD.MIME_PLAINTEXT, "Unauthorized");
            unauthorized.addHeader("WWW-Authenticate", "Bearer");
            return unauthorized;
        }
        PairedDeviceStore.getInstance(mContext).markUsed(verdict.deviceId);
        return null;
    }

    /**
     * Adds the server's clock to every response, so that a paired phone whose own clock is wrong
     * can still sign its requests correctly.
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

        if (session.getMethod() == Method.POST) {
            // We try to parse the 'files' part of POST requests to get the data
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

        // Extract the supplied authorization token from the request header
        String authHeader = header.get("authorization"); // NanoHTTPD lowercases header keys
        String token = null;
        if (authHeader != null) {
            // Match "Bearer <token>" case-insensitively on "Bearer"
            if (authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                token = authHeader.substring(7).trim();
            }
        }

        // If the user has turned on "Require paired devices", only phones that were paired by
        // scanning this phone's QR code may connect (localhost is always allowed).
        if (!isLocalhostRequest && isPairedDeviceSecurityOn()) {
            Response denied = checkPairedDevice(method, uri, session.getQueryParameterString(), token);
            if (denied != null) return denied;
            Log.v(TAG, "Authorized request from paired device");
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


}
