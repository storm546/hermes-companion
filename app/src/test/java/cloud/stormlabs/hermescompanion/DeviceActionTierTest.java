package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DeviceActionTierTest {
    @Test public void everySupportedActionHasExpectedTier() {
        for (String type : DeviceActions.SUPPORTED) {
            DeviceActions.Tier expected;
            if (DeviceActions.isQuery(type)) expected = DeviceActions.Tier.READ;
            else if ("call".equals(type) || "sms".equals(type) || "email".equals(type)
                    || "share".equals(type) || "capture".equals(type)) expected = DeviceActions.Tier.SENSITIVE;
            else expected = DeviceActions.Tier.LOCAL;
            assertEquals(type, expected, DeviceActions.tier(type));
        }
        assertEquals(DeviceActions.Tier.SENSITIVE, DeviceActions.tier("unknown"));
    }
}
