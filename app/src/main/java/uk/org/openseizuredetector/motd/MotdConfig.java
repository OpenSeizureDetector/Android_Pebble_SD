package uk.org.openseizuredetector.motd;

/** Fixed settings for the "Message of the day" feature. */
public final class MotdConfig {
    private MotdConfig() {}

    /**
     * Folder on the OSD server holding motd_&lt;lang&gt;.json and motd_&lt;lang&gt;.json.sig.
     * Must be https (the app's network security config permits cleartext, so the fetcher
     * enforces this itself).
     */
    public static final String BASE_URL = "https://osdapi.org.uk/static/motd/";

    /**
     * Base64 of the DER (X.509 SubjectPublicKeyInfo) ECDSA P-256 public key used to verify the
     * MOTD files.  See doc/motd/README.md for how to generate it.
     *
     * While this is empty no signatures can be checked, so unsigned INFO messages are accepted
     * but SECURITY messages are discarded.  Once a key is set, every file must be validly signed.
     */
    public static final String PUBLIC_KEY_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEMw694BGVT8xXeCDFo3oTwHS5JmTrHPwrpN0tTRpMhWwfnGqdzudeWAsMl40yOH8xHjBcr//RqEOjmhwiOYt7Ug==";

    /** Settings key (default true) - lets users switch the whole feature, including the fetch, off. */
    public static final String PREF_ENABLED = "pref_motd_enabled";

    /** Do not start another immediate fetch if the last successful one was more recent than this. */
    public static final long MIN_FETCH_INTERVAL_MS = 6L * 60L * 60L * 1000L;
}
