package uk.org.openseizuredetector.pairing;

/**
 * Cleans up the name of a paired device.  The name is typed by the person pairing (or guessed by a
 * web page) and is shown in lists and notifications, so it is shortened and stripped of anything
 * that is not plain text.  No Android dependencies, so it can be unit tested on a plain JVM.
 */
public final class DeviceNames {
    private DeviceNames() {
    }

    /**
     * @param raw      the name as received (may be null)
     * @param fallback used when nothing usable is left
     * @return a single line of at most {@link PairingPayload#MAX_NAME_LENGTH} characters
     */
    public static String clean(String raw, String fallback) {
        StringBuilder sb = new StringBuilder();
        if (raw != null) {
            boolean lastWasSpace = true;   // drops leading spaces
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                    if (!lastWasSpace) sb.append(' ');
                    lastWasSpace = true;
                } else if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT) {
                    // dropped: control characters and invisible direction marks
                } else {
                    sb.append(c);
                    lastWasSpace = false;
                }
            }
        }
        String name = sb.toString().trim();
        if (name.length() > PairingPayload.MAX_NAME_LENGTH) {
            int end = PairingPayload.MAX_NAME_LENGTH;
            if (Character.isHighSurrogate(name.charAt(end - 1))) end--;   // do not cut a pair in half
            name = name.substring(0, end).trim();
        }
        if (name.isEmpty()) {
            name = fallback == null ? "" : fallback;
            if (name.length() > PairingPayload.MAX_NAME_LENGTH) {
                name = name.substring(0, PairingPayload.MAX_NAME_LENGTH);
            }
        }
        return name;
    }
}
