package uk.org.openseizuredetector;

import android.telephony.SmsMessage;

import java.util.Calendar;
import java.util.Locale;

/** Builds alert texts that always fit into a single SMS, whatever the alphabet. */
public final class SmsText {
    private SmsText() {
    }

    public static boolean fitsOneSms(String s) {
        return SmsMessage.calculateLength(s, false)[0] == 1;
    }

    // Locale.US avoids non-Latin digits and decimal commas
    private static String time() {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.US, " %02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /** Cuts msg (never the suffix) until the whole text fits one SMS. */
    private static String fit(String msg, String suffix) {
        while (!msg.isEmpty() && !fitsOneSms(msg + suffix)) {
            msg = msg.substring(0, msg.offsetByCodePoints(msg.length(), -1));
        }
        return msg + suffix;
    }

    public static String alarm(String msg) {
        return fit(msg, time());
    }

    public static String location(String msg, double lat, double lon) {
        return fit(msg, time() + String.format(Locale.US,
                " Loc: maps.google.com/?q=%.5f,%.5f", lat, lon));
    }
}
