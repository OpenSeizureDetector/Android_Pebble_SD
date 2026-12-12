package uk.org.openseizuredetector.utils;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

/**
 * Android 17 (API 37) blocks all LAN traffic - incoming and outgoing TCP/UDP - for apps that
 * target SDK 37 unless they hold the ACCESS_LOCAL_NETWORK runtime permission (Nearby devices
 * permission group).  This affects both the NanoHTTPD web server (incoming) and the
 * "Network" data source (outgoing connection to the transmitter phone).
 *
 * Android 16 and older do not know the permission, so there it is neither requested nor needed.
 * The permission name is a plain string so the app also compiles with compileSdk below 37.
 */
public final class LocalNetworkPermission {
    public static final String PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int MIN_SDK = 37;   // Android 17

    // True once the system prompt (or our explanation dialog) has been shown in this process, so
    // StartupActivity and MainActivity2 do not both ask in a row.
    private static volatile boolean sPromptShown = false;

    private LocalNetworkPermission() { }

    public static boolean wasPromptShown() { return sPromptShown; }

    public static void markPromptShown() { sPromptShown = true; }

    /** True if this Android version enforces the local network permission. */
    public static boolean isRequired() {
        return Build.VERSION.SDK_INT >= MIN_SDK;
    }

    /**
     * True if LAN access is allowed: always true on Android 16 and older, otherwise
     * true only when the permission has been granted.
     */
    public static boolean isGranted(Context context) {
        if (!isRequired()) return true;
        return ContextCompat.checkSelfPermission(context, PERMISSION)
                == PackageManager.PERMISSION_GRANTED;
    }
}
