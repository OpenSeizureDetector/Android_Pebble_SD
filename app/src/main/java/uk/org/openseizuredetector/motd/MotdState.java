package uk.org.openseizuredetector.motd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure function of (messages, read state, app version, time) -> what the main display should show.
 * No Android dependencies so it can be unit tested on the JVM.
 *
 * Info messages: shown until read once (id watermark).
 * Security messages: shown until the user explicitly dismisses them, until they expire, or until
 * the app is updated outside their version range.  Merely viewing them does not hide them.
 */
public final class MotdState {
    public final List<MotdMessage> security;
    public final List<MotdMessage> info;

    private MotdState(List<MotdMessage> security, List<MotdMessage> info) {
        this.security = Collections.unmodifiableList(security);
        this.info = Collections.unmodifiableList(info);
    }

    public boolean hasSecurity() { return !security.isEmpty(); }
    public boolean hasInfo() { return !info.isEmpty(); }
    public boolean isEmpty() { return security.isEmpty() && info.isEmpty(); }

    public static final MotdState EMPTY =
            new MotdState(new ArrayList<MotdMessage>(), new ArrayList<MotdMessage>());

    public static MotdState compute(List<MotdMessage> messages, int lastReadInfoId,
                                    int lastDismissedSecurityId, int appVersionCode, long nowMillis) {
        List<MotdMessage> sec = new ArrayList<>();
        List<MotdMessage> inf = new ArrayList<>();
        for (MotdMessage m : messages) {
            if (nowMillis >= m.expiresMillis) continue;
            if (appVersionCode < m.minVersionCode || appVersionCode > m.maxVersionCode) continue;
            if (m.isSecurity()) {
                if (m.id > lastDismissedSecurityId) sec.add(m);
            } else {
                if (m.id > lastReadInfoId) inf.add(m);
            }
        }
        return new MotdState(sec, inf);
    }

    public static int maxId(List<MotdMessage> list) {
        int max = 0;
        for (MotdMessage m : list) max = Math.max(max, m.id);
        return max;
    }
}
