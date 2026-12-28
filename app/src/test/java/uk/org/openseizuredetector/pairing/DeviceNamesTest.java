package uk.org.openseizuredetector.pairing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DeviceNamesTest {
    @Test
    public void anOrdinaryNameIsKept() {
        assertEquals("Anna's tablet", DeviceNames.clean("Anna's tablet", "x"));
        assertEquals("Firefox on Windows", DeviceNames.clean("Firefox on Windows", "x"));
    }

    @Test
    public void spacesAreTidiedUp() {
        assertEquals("Anna's tablet", DeviceNames.clean("   Anna's \t  tablet  ", "x"));
    }

    @Test
    public void controlCharactersAndLineBreaksAreRemoved() {
        assertEquals("AB", DeviceNames.clean("A\u0000B", "x"));
        assertEquals("line one line two", DeviceNames.clean("line one\r\nline two", "x"));
        assertEquals("Anna", DeviceNames.clean("\u202EAnna", "x"));   // invisible direction mark
    }

    @Test
    public void nothingUsableGivesTheFallback() {
        assertEquals("Web browser 10.0.0.5", DeviceNames.clean(null, "Web browser 10.0.0.5"));
        assertEquals("Web browser 10.0.0.5", DeviceNames.clean("", "Web browser 10.0.0.5"));
        assertEquals("Web browser 10.0.0.5", DeviceNames.clean(" \n\t ", "Web browser 10.0.0.5"));
        assertEquals("Web browser 10.0.0.5", DeviceNames.clean("\u0001\u0002", "Web browser 10.0.0.5"));
    }

    @Test
    public void aLongNameIsCutToTheLimit() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200; i++) sb.append('x');
        assertEquals(PairingPayload.MAX_NAME_LENGTH, DeviceNames.clean(sb.toString(), "x").length());
    }

    @Test
    public void aCutNeverSplitsASurrogatePair() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < PairingPayload.MAX_NAME_LENGTH - 1; i++) sb.append('x');
        sb.append("\uD83D\uDCF1");   // a phone emoji: two chars, would straddle the limit
        String cleaned = DeviceNames.clean(sb.toString(), "x");
        assertTrue(cleaned.length() <= PairingPayload.MAX_NAME_LENGTH);
        assertTrue(!Character.isHighSurrogate(cleaned.charAt(cleaned.length() - 1)));
    }
}
