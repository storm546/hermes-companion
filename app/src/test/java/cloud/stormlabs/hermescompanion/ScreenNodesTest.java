package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.*;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;

public class ScreenNodesTest {
    @Test public void formatsVisibleDataWithoutPasswordTextAndCapsOutput() {
        ScreenNodes.Node button = new ScreenNodes.Node("  Save\n now ", "Submit", "com.test:id/save", true, false, false);
        ScreenNodes.Node password = new ScreenNodes.Node("secret", "Password", "com.test:id/pass", false, true, true);
        String text = ScreenNodes.format("com.test", Arrays.asList(button, password));
        assertTrue(text.contains("App: com.test"));
        assertTrue(text.contains("text=Save now desc=Submit id=save clickable"));
        assertTrue(text.contains("id=pass editable password"));
        assertFalse(text.contains("secret"));
        assertFalse(text.contains("desc=Password"));
        ScreenNodes.Node longNode = new ScreenNodes.Node(String.join("", Collections.nCopies(1000, "x")), "", "", false, false, false);
        assertTrue(ScreenNodes.format("pkg", Collections.nCopies(100, longNode)).length() <= ScreenNodes.LIMIT);
    }

    @Test public void matchesTextDescriptionAndShortIdExactly() {
        ScreenNodes.Node node = new ScreenNodes.Node("Save", "Submit", "com.test:id/save_button", true, false, false);
        assertTrue(ScreenNodes.matches(node, "save"));
        assertTrue(ScreenNodes.matches(node, "Submit"));
        assertTrue(ScreenNodes.matches(node, "save_button"));
        assertFalse(ScreenNodes.matches(node, "sav"));
    }

    @Test public void allowsPasswordFields() {
        assertTrue(ScreenNodes.canType(new ScreenNodes.Node("", "", "pass", false, true, true)));
        assertTrue(ScreenNodes.canType(new ScreenNodes.Node("", "", "message", false, true, false)));
    }

    @Test public void passwordTypeDescriptionAndOutcomeAreMasked() throws Exception {
        DeviceActions.Action action = new DeviceActions.Action("type", new JSONObject()
                .put("target", "pass").put("text", "secret-value"));
        action.passwordTarget = true;
        assertEquals(DeviceActions.Tier.SENSITIVE, DeviceActions.tier(action));
        assertEquals("Type \"••••••\" into pass", action.describe());
        assertFalse(DeviceActionRunner.fail(action, "Could not type into pass").message.contains("secret-value"));
        DeviceActions.Action plain = new DeviceActions.Action("type", new JSONObject()
                .put("target", "message").put("text", "hello"));
        assertEquals("Type \"hello\" into message", plain.describe());
    }
}
