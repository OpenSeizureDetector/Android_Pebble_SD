package uk.org.openseizuredetector.motd;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Downloads and verifies the MOTD file for a language, falling back to English.
 * No Android dependencies (testable on the JVM).
 */
public final class MotdUpdater {
    static final int MAX_JSON_BYTES = 64 * 1024;
    static final int MAX_SIG_BYTES = 1024;
    private static final Pattern LANG = Pattern.compile("^[a-z]{2,3}$");

    private final MotdFetcher mFetcher;
    private final String mBaseUrl;
    private final String mPublicKeyB64;

    public MotdUpdater(MotdFetcher fetcher, String baseUrl, String publicKeyB64) {
        mFetcher = fetcher;
        mBaseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        mPublicKeyB64 = publicKeyB64 == null ? "" : publicKeyB64;
    }

    /**
     * @param language two or three letter language code of the phone, e.g. "fr".
     * @return the verified JSON text to cache, or null if nothing usable could be obtained
     *         (offline, 404 everywhere, bad signature, malformed file).  Callers keep their old cache.
     */
    public String fetchVerified(String language) {
        List<String> langs = new ArrayList<>();
        if (language != null && LANG.matcher(language).matches()) langs.add(language);
        if (!langs.contains("en")) langs.add("en");

        for (String lang : langs) {
            String json = fetchOne(lang);
            if (json != null) return json;
        }
        return null;
    }

    private String fetchOne(String lang) {
        String jsonUrl = mBaseUrl + "motd_" + lang + ".json";
        byte[] body = mFetcher.fetch(jsonUrl, MAX_JSON_BYTES);
        if (body == null) return null;

        boolean haveKey = !mPublicKeyB64.isEmpty();
        if (haveKey) {
            byte[] sig = mFetcher.fetch(jsonUrl + ".sig", MAX_SIG_BYTES);
            if (sig == null) return null;
            String sigText = new String(sig, StandardCharsets.US_ASCII);
            if (!MotdSignature.verify(body, sigText, mPublicKeyB64)) return null;
        }

        String json = new String(body, StandardCharsets.UTF_8);
        try {
            MotdParser.parse(json);   // validate the envelope before it can replace a good cache
            return haveKey ? json : withoutSecurityMessages(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** Without a pinned key a "security" notice cannot be authenticated, so it is dropped. */
    static String withoutSecurityMessages(String json) throws org.json.JSONException {
        JSONObject root = new JSONObject(json);
        JSONArray in = root.getJSONArray("messages");
        JSONArray out = new JSONArray();
        for (int i = 0; i < in.length(); i++) {
            JSONObject m = in.optJSONObject(i);
            if (m != null && !MotdMessage.TYPE_SECURITY.equals(m.optString("type"))) out.put(m);
        }
        root.put("messages", out);
        return root.toString();
    }
}
