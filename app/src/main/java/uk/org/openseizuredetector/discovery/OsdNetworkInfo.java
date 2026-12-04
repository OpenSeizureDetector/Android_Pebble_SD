package uk.org.openseizuredetector.discovery;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;
import java.net.InetAddress;

import uk.org.openseizuredetector.data.logging.Log;

/**
 * Finds the IPv4 address this phone has on its local network (Wi-Fi or Ethernet), which is the
 * address other phones on the same network use to reach the OSD web server.
 */
public final class OsdNetworkInfo {
    private static final String TAG = "OsdNetworkInfo";

    private OsdNetworkInfo() {
    }

    /**
     * @return the IPv4 address on Wi-Fi/Ethernet (VPN and mobile data are ignored), or null if the
     * phone has none or it cannot be determined.
     */
    @SuppressWarnings("deprecation")
    public static String getLanIpAddress(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null) continue;
                boolean lan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                if (!lan || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            // e.g. SecurityException if ACCESS_NETWORK_STATE is not declared
            Log.w(TAG, "getLanIpAddress(): " + e.toString());
        }
        return null;
    }
}
