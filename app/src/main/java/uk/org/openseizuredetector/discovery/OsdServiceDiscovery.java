package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.List;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Finds OSD transmitter phones on the local network (mDNS / DNS-SD, service type _osd._tcp).
 *
 * Listener callbacks arrive on a system (NSD) thread - post to the main thread before touching UI.
 * Use one instance per search: call start(), then stop() when finished.
 */
public class OsdServiceDiscovery {
    private static final String TAG = "OsdServiceDiscovery";

    /** A resolved transmitter phone. */
    public static class OsdService {
        public final String name;
        public final String host;   // IPv4 address as text
        public final int port;

        public OsdService(String name, String host, int port) {
            this.name = name;
            this.host = host;
            this.port = port;
        }
    }

    public interface Listener {
        void onServiceFound(OsdService service);   // also called again if the address changes
        void onServiceLost(String name);
        void onError(String message);
    }

    private final NsdManager mNsd;
    private final Listener mListener;
    private final ArrayDeque<NsdServiceInfo> mPending = new ArrayDeque<>();
    private NsdManager.DiscoveryListener mDiscoveryListener = null;
    private boolean mResolving = false;

    public OsdServiceDiscovery(Context context, Listener listener) {
        mNsd = (NsdManager) context.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        mListener = listener;
    }

    public synchronized void start() {
        if (mNsd == null) {
            mListener.onError("NsdManager not available");
            return;
        }
        if (mDiscoveryListener != null) return;

        mDiscoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String serviceType) {
                Log.i(TAG, "onDiscoveryStarted()");
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                String type = info.getServiceType();
                if (type == null || !type.contains("_osd._tcp")) return;
                Log.i(TAG, "onServiceFound(): " + info.getServiceName());
                enqueue(info);
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
                Log.i(TAG, "onServiceLost(): " + info.getServiceName());
                mListener.onServiceLost(info.getServiceName());
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                Log.i(TAG, "onDiscoveryStopped()");
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                Log.e(TAG, "onStartDiscoveryFailed(): errorCode=" + errorCode);
                synchronized (OsdServiceDiscovery.this) {
                    mDiscoveryListener = null;
                }
                mListener.onError("Discovery failed, errorCode=" + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "onStopDiscoveryFailed(): errorCode=" + errorCode);
            }
        };
        try {
            mNsd.discoverServices(OsdServiceAdvertiser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD,
                    mDiscoveryListener);
        } catch (Exception e) {
            Log.e(TAG, "start(): discoverServices failed - " + e.toString());
            mDiscoveryListener = null;
            mListener.onError(e.toString());
        }
    }

    public synchronized void stop() {
        mPending.clear();
        mResolving = false;
        if (mDiscoveryListener != null && mNsd != null) {
            try {
                mNsd.stopServiceDiscovery(mDiscoveryListener);
            } catch (Exception e) {
                Log.w(TAG, "stop(): stopServiceDiscovery - " + e.toString());
            }
        }
        mDiscoveryListener = null;
    }

    private synchronized boolean isActive() {
        return mDiscoveryListener != null;
    }

    // NsdManager can only resolve one service at a time, so resolve them one after the other.
    private synchronized void enqueue(NsdServiceInfo info) {
        mPending.add(info);
        resolveNext();
    }

    private synchronized void resolveNext() {
        if (!isActive() || mResolving) return;
        NsdServiceInfo next = mPending.poll();
        if (next == null) return;
        mResolving = true;
        try {
            mNsd.resolveService(next, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    Log.w(TAG, "onResolveFailed(): " + info.getServiceName() + " errorCode=" + errorCode);
                    finishResolve();
                }

                @Override
                public void onServiceResolved(NsdServiceInfo info) {
                    handleResolved(info);
                    finishResolve();
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "resolveNext(): " + e.toString());
            mResolving = false;
        }
    }

    private synchronized void finishResolve() {
        mResolving = false;
        resolveNext();
    }

    private void handleResolved(NsdServiceInfo info) {
        if (!isActive()) return;
        String host = pickIpv4(info);
        if (host == null) {
            Log.w(TAG, "handleResolved(): no IPv4 address for " + info.getServiceName());
            return;
        }
        Log.i(TAG, "handleResolved(): " + info.getServiceName() + " = " + host + ":" + info.getPort());
        mListener.onServiceFound(new OsdService(info.getServiceName(), host, info.getPort()));
    }

    @SuppressWarnings("deprecation")
    private static String pickIpv4(NsdServiceInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            List<InetAddress> addresses = info.getHostAddresses();
            for (InetAddress a : addresses) {
                if (a instanceof Inet4Address) return a.getHostAddress();
            }
            return null;
        }
        InetAddress a = info.getHost();
        if (a instanceof Inet4Address) return a.getHostAddress();
        return null;
    }
}
