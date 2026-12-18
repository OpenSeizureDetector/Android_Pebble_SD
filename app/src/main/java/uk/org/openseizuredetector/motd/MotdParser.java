package uk.org.openseizuredetector.motd;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses and validates a MOTD file.
 *
 * The envelope is strict (wrong schema or missing "messages" array is an error so that the
 * previously cached good copy is kept).  Individual malformed messages are skipped rather than
 * rejecting the whole file, so one typo on the server cannot hide every other notice.
 *
 * Expected format (schema 1):
 * <pre>
 * { "schema": 1,
 *   "messages": [
 *     { "id": 12, "type": "security", "title": "...", "text": "...",
 *       "url": "https://www.openseizuredetector.org.uk/...",     (optional)
 *       "minVersionCode": 200, "maxVersionCode": 216,            (optional)
 *       "expires": "2027-03-01" }                                (optional, inclusive, UTC)
 *   ] }
 * </pre>
 */
public final class MotdParser {
    public static final int SCHEMA = 1;
    static final int MAX_TITLE = 100;
    static final int MAX_TEXT = 2000;
    static final int MAX_MESSAGES = 50;
    private static final String[] ALLOWED_HOSTS = {"osdapi.org.uk", "openseizuredetector.org.uk"};

    private MotdParser() {}

    public static List<MotdMessage> parse(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        if (root.optInt("schema", 0) != SCHEMA) {
            throw new JSONException("Unsupported MOTD schema");
        }
        JSONArray arr = root.getJSONArray("messages");
        List<MotdMessage> out = new ArrayList<>();
        for (int i = 0; i < arr.length() && i < MAX_MESSAGES; i++) {
            MotdMessage m = parseMessage(arr.optJSONObject(i));
            if (m != null) out.add(m);
        }
        return out;
    }

    private static MotdMessage parseMessage(JSONObject o) {
        if (o == null) return null;
        try {
            int id = o.getInt("id");
            if (id <= 0) return null;
            String type = o.getString("type");
            if (!MotdMessage.TYPE_INFO.equals(type) && !MotdMessage.TYPE_SECURITY.equals(type)) {
                return null;
            }
            String title = o.getString("title").trim();
            String text = o.getString("text").trim();
            if (title.isEmpty() || title.length() > MAX_TITLE || text.length() > MAX_TEXT) return null;

            String url = o.optString("url", "");
            url = isAllowedUrl(url) ? url : null;

            int minV = o.optInt("minVersionCode", 0);
            int maxV = o.optInt("maxVersionCode", Integer.MAX_VALUE);
            long expires = parseExpiry(o.optString("expires", ""));
            return new MotdMessage(id, type, title, text, url, minV, maxV, expires);
        } catch (JSONException | RuntimeException e) {
            return null;   // skip this message only
        }
    }

    /** "2027-03-01" means valid through the end of that day (UTC).  Empty means never expires. */
    static long parseExpiry(String s) {
        if (s == null || s.isEmpty()) return Long.MAX_VALUE;
        // A message with an unparseable date is treated as already expired: fail closed.
        try {
            return LocalDate.parse(s).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    /** Only https links to OSD's own domains (and their sub-domains) are ever offered to the user. */
    static boolean isAllowedUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI u = new URI(url);
            if (!"https".equals(u.getScheme()) || u.getUserInfo() != null) return false;
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            for (String allowed : ALLOWED_HOSTS) {
                if (host.equals(allowed) || host.endsWith("." + allowed)) return true;
            }
        } catch (Exception e) {
            // fall through
        }
        return false;
    }
}
