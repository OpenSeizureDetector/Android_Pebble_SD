package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.provider.Settings;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Advertises the OSD web server on the local network using mDNS / DNS-SD (Android NsdManager),
 * so that phones using the "Network" data source can find this phone without typing an IP address.
 *
 * Only the phone name, port and a protocol version are advertised - no seizure data.
 */
public class OsdServiceAdvertiser {
    private static final String TAG = "OsdServiceAdvertiser";
    public static final String SERVICE_TYPE = "_osd._tcp.";

    private final Context mContext;
    private NsdManager.RegistrationListener mListener = null;

    // The name actually registered (the system may add a suffix if the name is already taken).
    private static volatile String sRegisteredName = null;

    public OsdServiceAdvertiser(Context context) {
        mContext = context.getApplicationContext();
    }

    public synchronized void start(int port) {
        if (mListener != null) {
            Log.v(TAG, "start(): already advertising");
            return;
        }
        NsdManager nsd = (NsdManager) mContext.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) {
            Log.w(TAG, "start(): NsdManager not available");
            return;
        }
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(getServiceName(mContext));
        info.setServiceType(SERVICE_TYPE);
        info.setPort(port);
        info.setAttribute("app", "osd");
        info.setAttribute("v", "1");

        mListener = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo registered) {
                // The system may rename the service if the name is already taken.
                Log.i(TAG, "onServiceRegistered(): " + registered.getServiceName());
                sRegisteredName = registered.getServiceName();
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo failed, int errorCode) {
                Log.e(TAG, "onRegistrationFailed(): errorCode=" + errorCode);
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo unregistered) {
                Log.i(TAG, "onServiceUnregistered(): " + unregistered.getServiceName());
                sRegisteredName = null;
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo failed, int errorCode) {
                Log.e(TAG, "onUnregistrationFailed(): errorCode=" + errorCode);
            }
        };
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, mListener);
        } catch (Exception e) {
            Log.e(TAG, "start(): registerService failed - " + e.toString());
            mListener = null;
        }
    }

    public synchronized void stop() {
        if (mListener == null) return;
        NsdManager nsd = (NsdManager) mContext.getSystemService(Context.NSD_SERVICE);
        if (nsd != null) {
            try {
                nsd.unregisterService(mListener);
            } catch (Exception e) {
                // e.g. IllegalArgumentException if registration never completed
                Log.w(TAG, "stop(): unregisterService - " + e.toString());
            }
        }
        mListener = null;
    }

    /**
     * The name shown to other phones, e.g. "OSD 23108RN04Y": the phone's device name (or model),
     * prefixed with "OSD ". This is the name to look for in "Find OSD phone on network".
     */
    public static String getAdvertisedName(Context context) {
        String registered = sRegisteredName;
        return registered != null ? registered : getServiceName(context);
    }

    static String getServiceName(Context context) {
        String name = null;
        try {
            name = Settings.Global.getString(context.getApplicationContext().getContentResolver(),
                    "device_name");
        } catch (Exception e) {
            Log.v(TAG, "getServiceName(): no device_name - " + e.toString());
        }
        if (name == null || name.trim().isEmpty()) name = Build.MODEL;
        name = "OSD " + name.trim();
        if (name.length() > 40) name = name.substring(0, 40);
        return name;
    }
}
