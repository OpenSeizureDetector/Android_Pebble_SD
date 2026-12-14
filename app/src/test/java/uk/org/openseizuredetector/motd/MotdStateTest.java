package uk.org.openseizuredetector.motd;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MotdStateTest {
    private static final long NOW = 1_800_000_000_000L;

    private static MotdMessage info(int id) {
        return new MotdMessage(id, "info", "t" + id, "x", null, 0, Integer.MAX_VALUE, Long.MAX_VALUE);
    }

    private static MotdMessage sec(int id) {
        return new MotdMessage(id, "security", "t" + id, "x", null, 0, Integer.MAX_VALUE, Long.MAX_VALUE);
    }

    @Test
    public void nothingToShowForEmptyList() {
        MotdState s = MotdState.compute(Collections.<MotdMessage>emptyList(), 0, 0, 216, NOW);
        assertTrue(s.isEmpty());
        assertFalse(s.hasInfo());
        assertFalse(s.hasSecurity());
    }

    @Test
    public void infoShownUntilRead() {
        List<MotdMessage> l = Arrays.asList(info(1), info(2));
        assertTrue(MotdState.compute(l, 0, 0, 216, NOW).hasInfo());
        assertTrue(MotdState.compute(l, 1, 0, 216, NOW).hasInfo());            // id 2 still unread
        assertFalse(MotdState.compute(l, 2, 0, 216, NOW).hasInfo());           // all read
    }

    @Test
    public void securityStaysUntilDismissed() {
        List<MotdMessage> l = Arrays.asList(sec(4));
        // Reading info must not hide a security notice.
        assertTrue(MotdState.compute(l, 99, 0, 216, NOW).hasSecurity());
        assertFalse(MotdState.compute(l, 0, 4, 216, NOW).hasSecurity());
    }

    @Test
    public void newerSecurityNoticeReappearsAfterDismissal() {
        List<MotdMessage> l = Arrays.asList(sec(4), sec(5));
        MotdState s = MotdState.compute(l, 0, 4, 216, NOW);
        assertTrue(s.hasSecurity());
        assertEquals(1, s.security.size());
        assertEquals(5, s.security.get(0).id);
    }

    @Test
    public void typesAreTrackedIndependently() {
        List<MotdMessage> l = Arrays.asList(info(10), sec(2));
        MotdState s = MotdState.compute(l, 0, 0, 216, NOW);
        assertTrue(s.hasInfo());
        assertTrue(s.hasSecurity());
        s = MotdState.compute(l, 10, 0, 216, NOW);
        assertFalse(s.hasInfo());
        assertTrue(s.hasSecurity());
    }

    @Test
    public void versionRangeIsInclusive() {
        MotdMessage m = new MotdMessage(1, "security", "t", "x", null, 200, 216, Long.MAX_VALUE);
        List<MotdMessage> l = Arrays.asList(m);
        assertFalse(MotdState.compute(l, 0, 0, 199, NOW).hasSecurity());
        assertTrue(MotdState.compute(l, 0, 0, 200, NOW).hasSecurity());
        assertTrue(MotdState.compute(l, 0, 0, 216, NOW).hasSecurity());
        // User has updated past the affected versions: notice disappears by itself.
        assertFalse(MotdState.compute(l, 0, 0, 217, NOW).hasSecurity());
    }

    @Test
    public void expiredMessagesAreHidden() {
        MotdMessage m = new MotdMessage(1, "info", "t", "x", null, 0, Integer.MAX_VALUE, NOW);
        List<MotdMessage> l = Arrays.asList(m);
        assertTrue(MotdState.compute(l, 0, 0, 216, NOW - 1).hasInfo());
        assertFalse(MotdState.compute(l, 0, 0, 216, NOW).hasInfo());
    }

    @Test
    public void maxId() {
        assertEquals(0, MotdState.maxId(Collections.<MotdMessage>emptyList()));
        assertEquals(7, MotdState.maxId(Arrays.asList(info(3), info(7), info(5))));
    }
}
