package uk.org.openseizuredetector.pairing;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * The content of the pairing QR code that the transmitting phone shows and the receiving
 * (Network Datasource) phone scans.
 *
 * Format (version 1):
 * <pre>
 *   osdpair://v1?h=192.168.0.5&amp;p=8080&amp;id=0123456789abcdef&amp;k=&lt;base64url, 32 bytes&gt;&amp;n=Anna%27s+phone
 * </pre>
 *
 * The key is a secret that is only ever shown on the transmitting phone's screen: it is never
 * sent over the network.  This class has no Android dependencies so that it can be unit tested
 * on a plain JVM.
 */
public final class PairingPayload {
    public static final String PREFIX = "osdpair://v1?";
    public static final int KEY_BYTES = 32;
    public static final int MAX_NAME_LENGTH = 64;

    private static final Pattern HOST_RE = Pattern.compile("[A-Za-z0-9._:\\-]{1,253}");
    private static final Pattern ID_RE = Pattern.compile("[0-9a-f]{16}");

    public final String host;
    public final int port;
    public final String deviceId;
    public final byte[] key;
    public final String serverName;

    public PairingPayload(String host, int port, String deviceId, byte[] key, String serverName) {
        if (host == null || !HOST_RE.matcher(host).matches())
            throw new IllegalArgumentException("Invalid host");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid port");
        if (deviceId == null || !ID_RE.matcher(deviceId).matches())
            throw new IllegalArgumentException("Invalid device id");
        if (key == null || key.length != KEY_BYTES) throw new IllegalArgumentException("Invalid key");
        if (serverName == null) serverName = "";
        if (serverName.length() > MAX_NAME_LENGTH)
            throw new IllegalArgumentException("Name too long");
        this.host = host;
        this.port = port;
        this.deviceId = deviceId;
        this.key = Arrays.copyOf(key, key.length);
        this.serverName = serverName;
    }

    /** Text to put in the QR code (or to copy/paste where scanning is not possible). */
    public String toUri() {
        try {
            return PREFIX
                    + "h=" + URLEncoder.encode(host, "UTF-8")
                    + "&p=" + port
                    + "&id=" + deviceId
                    + "&k=" + RequestSigner.b64(key)
                    + "&n=" + URLEncoder.encode(serverName, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);   // UTF-8 is always available
        }
    }

    /**
     * Parse scanned or typed text.
     * @throws IllegalArgumentException if the text is not a valid version 1 pairing code.
     */
    public static PairingPayload parse(String text) {
        if (text == null) throw new IllegalArgumentException("Empty pairing code");
        text = text.trim();
        if (!text.startsWith(PREFIX)) throw new IllegalArgumentException("Not an OSD pairing code");
        String host = null, id = null, name = "";
        int port = -1;
        byte[] key = null;
        try {
            for (String part : text.substring(PREFIX.length()).split("&")) {
                int eq = part.indexOf('=');
                if (eq < 1) continue;
                String k = part.substring(0, eq);
                String v = part.substring(eq + 1);
                switch (k) {
                    case "h": host = URLDecoder.decode(v, "UTF-8"); break;
                    case "p": port = Integer.parseInt(v); break;
                    case "id": id = v; break;
                    case "k": key = RequestSigner.unb64(v); break;
                    case "n": name = URLDecoder.decode(v, "UTF-8"); break;
                    default: break;   // ignore unknown fields so later versions can add some
                }
            }
        } catch (UnsupportedEncodingException | RuntimeException e) {
            throw new IllegalArgumentException("Damaged pairing code", e);
        }
        return new PairingPayload(host, port, id, key, name);
    }
}
