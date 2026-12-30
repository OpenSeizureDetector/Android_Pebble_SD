package uk.org.openseizuredetector;

import java.util.Calendar;
import java.util.Locale;

import uk.org.openseizuredetector.data.logging.Log;

/** Builds alert texts that always fit into a single SMS, whatever the alphabet. */
public final class SmsText {
    private static final String TAG = "SmsText";

    /** SMS Annunciator looks for this code to recognise OSD alerts - do not remove. */
    private static final String OSD_MARKER = " 1651f3";

    private SmsText() {
        Log.d(TAG, "SmsText constructor");
    }

    /** GSM 03.38 default alphabet (1 septet each). */
    private static final String GSM_BASIC =
            "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
            + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    /** GSM extension table (2 septets each). */
    private static final String GSM_EXTENDED = "\f^{}\\[~]|€";

    /*
     * Don't use SmsMessage.calculateLength(): for non-GSM text longer than one SMS it reads
     * SIM details, which can throw SecurityException and crash the app.
     */
    public static boolean fitsOneSms(String s) {
        int septets = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (GSM_BASIC.indexOf(c) >= 0) septets += 1;
            else if (GSM_EXTENDED.indexOf(c) >= 0) septets += 2;
            else return s.length() <= 70;  // UCS-2
        }
        return septets <= 160;
    }

    // Locale.US avoids non-Latin digits and decimal commas
    private static String time() {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.US, " %02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /** Cuts msg (never the suffix) until the whole text fits one SMS. */
    private static String fit(String msg, String suffix) {
        Log.d(TAG, "fit: msg=" + msg + ", suffix=" + suffix);
        while (!msg.isEmpty() && !fitsOneSms(msg + suffix)) {
            msg = msg.substring(0, msg.offsetByCodePoints(msg.length(), -1));
        }
        Log.d(TAG, "fit: result=" + msg + suffix);
        return msg + suffix;
    }

    /** True if msg still fits one alarm SMS once the time and marker are appended. */
    public static boolean fitsAlarm(String msg) {
        return fitsOneSms(msg + " 00:00" + OSD_MARKER);
    }

    public static String alarm(String msg) {
        return fit(msg, time() + OSD_MARKER);
    }

    /** No user text (the alarm SMS carries it), so this always fits one SMS. */
    public static String location(double lat, double lon) {
        return String.format(Locale.US,
                "Loc: https://maps.google.com/?q=%.5f,%.5f", lat, lon) + OSD_MARKER;
    }
}
