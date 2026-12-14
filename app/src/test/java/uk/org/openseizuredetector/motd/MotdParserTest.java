package uk.org.openseizuredetector.motd;

import static org.junit.Assert.*;

import org.json.JSONException;
import org.junit.Test;

import java.util.List;

public class MotdParserTest {

    private static final String VALID = "{\"schema\":1,\"messages\":["
            + "{\"id\":3,\"type\":\"security\",\"title\":\"Update\",\"text\":\"Please update.\","
            + "\"url\":\"https://www.openseizuredetector.org.uk/news\",\"minVersionCode\":200,"
            + "\"maxVersionCode\":216,\"expires\":\"2027-03-01\"},"
            + "{\"id\":1,\"type\":\"info\",\"title\":\"Hello\",\"text\":\"Welcome.\"}]}";

    @Test
    public void parsesValidFile() throws Exception {
        List<MotdMessage> list = MotdParser.parse(VALID);
        assertEquals(2, list.size());
        MotdMessage sec = list.get(0);
        assertEquals(3, sec.id);
        assertTrue(sec.isSecurity());
        assertEquals("Update", sec.title);
        assertEquals("https://www.openseizuredetector.org.uk/news", sec.url);
        assertEquals(200, sec.minVersionCode);
        assertEquals(216, sec.maxVersionCode);
        // 2027-03-01 is valid through the end of that day (UTC) = 2027-03-02T00:00:00Z
        assertEquals(1803945600000L, sec.expiresMillis);

        MotdMessage info = list.get(1);
        assertFalse(info.isSecurity());
        assertNull(info.url);
        assertEquals(0, info.minVersionCode);
        assertEquals(Integer.MAX_VALUE, info.maxVersionCode);
        assertEquals(Long.MAX_VALUE, info.expiresMillis);
    }

    @Test(expected = JSONException.class)
    public void rejectsWrongSchema() throws Exception {
        MotdParser.parse("{\"schema\":2,\"messages\":[]}");
    }

    @Test(expected = JSONException.class)
    public void rejectsMissingMessagesArray() throws Exception {
        MotdParser.parse("{\"schema\":1}");
    }

    @Test(expected = JSONException.class)
    public void rejectsGarbage() throws Exception {
        MotdParser.parse("<html>captive portal</html>");
    }

    @Test
    public void skipsMalformedMessagesButKeepsTheRest() throws Exception {
        String json = "{\"schema\":1,\"messages\":["
                + "{\"id\":0,\"type\":\"info\",\"title\":\"zero id\",\"text\":\"x\"},"
                + "{\"id\":2,\"type\":\"banner\",\"title\":\"bad type\",\"text\":\"x\"},"
                + "{\"id\":3,\"type\":\"info\",\"text\":\"no title\"},"
                + "{\"id\":4,\"type\":\"info\",\"title\":\"\",\"text\":\"empty title\"},"
                + "\"not an object\","
                + "{\"id\":5,\"type\":\"info\",\"title\":\"good\",\"text\":\"ok\"}]}";
        List<MotdMessage> list = MotdParser.parse(json);
        assertEquals(1, list.size());
        assertEquals(5, list.get(0).id);
    }

    @Test
    public void rejectsOverlongText() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < MotdParser.MAX_TEXT + 1; i++) sb.append('a');
        String json = "{\"schema\":1,\"messages\":[{\"id\":1,\"type\":\"info\",\"title\":\"t\",\"text\":\""
                + sb + "\"}]}";
        assertTrue(MotdParser.parse(json).isEmpty());
    }

    @Test
    public void urlAllowList() {
        assertTrue(MotdParser.isAllowedUrl("https://osdapi.org.uk/page"));
        assertTrue(MotdParser.isAllowedUrl("https://www.openseizuredetector.org.uk/x?y=1"));
        assertTrue(MotdParser.isAllowedUrl("https://OSDAPI.org.uk/page"));

        assertFalse(MotdParser.isAllowedUrl(null));
        assertFalse(MotdParser.isAllowedUrl(""));
        assertFalse(MotdParser.isAllowedUrl("http://osdapi.org.uk/page"));            // not https
        assertFalse(MotdParser.isAllowedUrl("https://evilosdapi.org.uk/"));           // look-alike
        assertFalse(MotdParser.isAllowedUrl("https://osdapi.org.uk.evil.example/"));  // suffix trick
        assertFalse(MotdParser.isAllowedUrl("https://osdapi.org.uk@evil.example/"));  // userinfo trick
        assertFalse(MotdParser.isAllowedUrl("javascript:alert(1)"));
        assertFalse(MotdParser.isAllowedUrl("intent://scan/#Intent;scheme=zxing;end"));
        assertFalse(MotdParser.isAllowedUrl("not a url"));
    }

    @Test
    public void disallowedUrlIsDroppedNotTheMessage() throws Exception {
        String json = "{\"schema\":1,\"messages\":[{\"id\":1,\"type\":\"info\",\"title\":\"t\","
                + "\"text\":\"x\",\"url\":\"https://evil.example/\"}]}";
        List<MotdMessage> list = MotdParser.parse(json);
        assertEquals(1, list.size());
        assertNull(list.get(0).url);
    }

    @Test
    public void unparseableExpiryFailsClosed() {
        assertEquals(0L, MotdParser.parseExpiry("next tuesday"));
        assertEquals(Long.MAX_VALUE, MotdParser.parseExpiry(""));
    }
}
