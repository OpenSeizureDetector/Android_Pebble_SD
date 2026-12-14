package uk.org.openseizuredetector.motd;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Minimal, defensive HTTP GET.  Never throws; returns null on any problem.
 * Short timeouts and a size cap mean a dead server, captive portal or hostile response costs
 * nothing but a few seconds on a background thread.
 */
public class MotdFetcher {
    private final boolean mAllowCleartext;
    private final int mTimeoutMs;

    public MotdFetcher() {
        this(false, 5000);
    }

    /** @param allowCleartext for unit tests against a local server only. */
    public MotdFetcher(boolean allowCleartext, int timeoutMs) {
        mAllowCleartext = allowCleartext;
        mTimeoutMs = timeoutMs;
    }

    public byte[] fetch(String urlStr, int maxBytes) {
        HttpURLConnection c = null;
        try {
            URL url = new URL(urlStr);
            if (!"https".equals(url.getProtocol()) && !mAllowCleartext) return null;
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(mTimeoutMs);
            c.setReadTimeout(mTimeoutMs);
            c.setUseCaches(false);
            // The default Android user agent includes the device model and Android version.
            c.setRequestProperty("User-Agent", "OpenSeizureDetector-MOTD");
            if (c.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            if (!"https".equals(c.getURL().getProtocol()) && !mAllowCleartext) return null;
            try (InputStream in = new BufferedInputStream(c.getInputStream());
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) return null;
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
