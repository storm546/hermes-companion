package cloud.stormlabs.hermescompanion;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class NotifierTest {
    @Test public void chatRequestCodesIncludeProfileAndSession() {
        assertEquals("session".hashCode(), Notifier.chatRequestCode(null, "session"));
        assertNotEquals(Notifier.chatRequestCode("main", "session"), Notifier.chatRequestCode("worker", "session"));
        assertNotEquals(Notifier.chatRequestCode("main", "session"), Notifier.chatRequestCode("main", "another"));
    }
}
