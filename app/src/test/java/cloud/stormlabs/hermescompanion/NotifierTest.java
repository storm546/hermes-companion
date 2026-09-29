package cloud.stormlabs.hermescompanion;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class NotifierTest {
    @Test public void notificationTagsKeepFullKeysDespiteHashCollisions() {
        assertEquals("main\u0000session", Notifier.sessionKey("main", "session"));
        assertNotEquals(Notifier.resultTag("main", "session"), Notifier.resultTag("worker", "session"));
        assertEquals("FB".hashCode(), "Ea".hashCode());
        assertNotEquals(Notifier.resultTag("main", "FB"), Notifier.resultTag("main", "Ea"));
        assertNotEquals(Notifier.approvalTag("main", "FB"), Notifier.approvalTag("main", "Ea"));
        assertNotEquals(Notifier.presenceTag("main", "FB"), Notifier.presenceTag("main", "Ea"));
        assertNotEquals(Notifier.draftTag("FB"), Notifier.draftTag("Ea"));
    }
}
