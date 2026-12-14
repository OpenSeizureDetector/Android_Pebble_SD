package uk.org.openseizuredetector.motd;

import static org.junit.Assert.*;

import com.sun.net.httpserver.HttpServer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Exercises fetch + fallback + signature handling against a throw-away local HTTP server. */
public class MotdUpdaterTest {
    private HttpServer mServer;
    private final Map<String, byte[]> mFiles = new HashMap<>();
    private final List<String> mRequested = new ArrayList<>();
    private String mBase;

    private static final String EN = "{\"schema\":1,\"messages\":["
            + "{\"id\":1,\"type\":\"info\",\"title\":\"Hello\",\"text\":\"en\"},"
            + "{\"id\":2,\"type\":\"security\",\"title\":\"Update\",\"text\":\"en sec\"}]}";
    private static final String FR = "{\"schema\":1,\"messages\":["
            + "{\"id\":1,\"type\":\"info\",\"title\":\"Bonjour\",\"text\":\"fr\"},"
            + "{\"id\":2,\"type\":\"security\",\"title\":\"Mise à jour\",\"text\":\"fr sec\"}]}";

    @Before
    public void startServer() throws Exception {
        mServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mServer.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            synchronized (mRequested) { mRequested.add(path); }
            byte[] body = mFiles.get(path);
            if (body == null) {
                ex.sendResponseHeaders(404, -1);
            } else {
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
            }
            ex.close();
        });
        mServer.start();
        mBase = "http://127.0.0.1:" + mServer.getAddress().getPort() + "/motd/";
    }

    @After
    public void stopServer() {
        mServer.stop(0);
    }

    private MotdUpdater updater(String keyB64) {
        return new MotdUpdater(new MotdFetcher(true, 2000), mBase, keyB64);
    }

    private void put(String name, String content) {
        mFiles.put("/motd/" + name, content.getBytes(StandardCharsets.UTF_8));
    }

    private void putSigned(String name, String content) throws Exception {
        put(name, content);
        put(name + ".sig", MotdSignatureTest.sign(MotdSignatureTest.sKeys,
                content.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void usesPhoneLanguageWhenAvailable() throws Exception {
        MotdSignatureTest.makeKeys();
        putSigned("motd_fr.json", FR);
        putSigned("motd_en.json", EN);
        String json = updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("fr");
        assertNotNull(json);
        assertTrue(json.contains("Bonjour"));
    }

    @Test
    public void fallsBackToEnglishWhenTranslationMissing() throws Exception {
        MotdSignatureTest.makeKeys();
        putSigned("motd_en.json", EN);
        String json = updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("pl");
        assertNotNull(json);
        assertTrue(json.contains("Hello"));
    }

    @Test
    public void badSignatureOnTranslationFallsBackToVerifiedEnglish() throws Exception {
        MotdSignatureTest.makeKeys();
        put("motd_fr.json", FR);
        put("motd_fr.json.sig", MotdSignatureTest.sign(MotdSignatureTest.sOtherKeys,
                FR.getBytes(StandardCharsets.UTF_8)));            // signed by the wrong key
        putSigned("motd_en.json", EN);
        String json = updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("fr");
        assertNotNull(json);
        assertTrue(json.contains("Hello"));
        assertFalse(json.contains("Bonjour"));
    }

    @Test
    public void unsignedFileIsRejectedWhenKeyIsConfigured() throws Exception {
        MotdSignatureTest.makeKeys();
        put("motd_en.json", EN);                                    // no .sig at all
        assertNull(updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("en"));
    }

    @Test
    public void tamperedFileIsRejected() throws Exception {
        MotdSignatureTest.makeKeys();
        putSigned("motd_en.json", EN);
        put("motd_en.json", EN.replace("en sec", "visit evil.example"));  // changed after signing
        assertNull(updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("en"));
    }

    @Test
    public void withoutKeySecurityMessagesAreDroppedButInfoKept() throws Exception {
        put("motd_en.json", EN);
        String json = updater("").fetchVerified("en");
        assertNotNull(json);
        List<MotdMessage> msgs = MotdParser.parse(json);
        assertEquals(1, msgs.size());
        assertFalse(msgs.get(0).isSecurity());
    }

    @Test
    public void malformedFileKeepsOldCache() throws Exception {
        MotdSignatureTest.makeKeys();
        putSigned("motd_en.json", "<html>Please log in to the Wi-Fi</html>");
        assertNull(updater(MotdSignatureTest.pub(MotdSignatureTest.sKeys)).fetchVerified("en"));
    }

    @Test
    public void nothingOnServerReturnsNull() {
        assertNull(updater("").fetchVerified("en"));
    }

    @Test
    public void oversizeFileIsRejected() {
        StringBuilder sb = new StringBuilder("{\"schema\":1,\"messages\":[],\"pad\":\"");
        for (int i = 0; i < MotdUpdater.MAX_JSON_BYTES; i++) sb.append('a');
        sb.append("\"}");
        put("motd_en.json", sb.toString());
        assertNull(updater("").fetchVerified("en"));
    }

    @Test
    public void languageCodeCannotInjectPaths() throws Exception {
        put("motd_en.json", EN);
        assertNotNull(updater("").fetchVerified("../../etc/passwd"));
        synchronized (mRequested) {
            for (String p : mRequested) assertTrue(p, p.equals("/motd/motd_en.json"));
        }
    }

    @Test
    public void cleartextIsRefusedByDefaultFetcher() {
        put("motd_en.json", EN);
        MotdUpdater u = new MotdUpdater(new MotdFetcher(), mBase, "");
        assertNull(u.fetchVerified("en"));
        synchronized (mRequested) { assertTrue(mRequested.isEmpty()); }
    }
}
