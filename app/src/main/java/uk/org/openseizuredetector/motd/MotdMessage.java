package uk.org.openseizuredetector.motd;

/**
 * One "Message of the day" entry, as published on the OSD server.
 * Immutable.  Text is always plain text - it must never be rendered as HTML.
 */
public final class MotdMessage {
    public static final String TYPE_INFO = "info";
    public static final String TYPE_SECURITY = "security";

    /** Language-independent id.  Must increase over time within each type. */
    public final int id;
    public final String type;
    public final String title;
    public final String text;
    /** Optional link to more details (already checked against the host allow-list), or null. */
    public final String url;
    /** First app versionCode this message applies to (inclusive). */
    public final int minVersionCode;
    /** Last app versionCode this message applies to (inclusive). */
    public final int maxVersionCode;
    /** Epoch millis after which the message is no longer shown, or Long.MAX_VALUE for never. */
    public final long expiresMillis;

    public MotdMessage(int id, String type, String title, String text, String url,
                       int minVersionCode, int maxVersionCode, long expiresMillis) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.text = text;
        this.url = url;
        this.minVersionCode = minVersionCode;
        this.maxVersionCode = maxVersionCode;
        this.expiresMillis = expiresMillis;
    }

    public boolean isSecurity() {
        return TYPE_SECURITY.equals(type);
    }
}
