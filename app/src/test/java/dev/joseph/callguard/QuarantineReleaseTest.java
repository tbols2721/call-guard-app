package dev.joseph.callguard;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
public class QuarantineReleaseTest {
    private JSONObject inbound(String section) {
        return MessageStore.payload("+12025550102", "Synthetic message", section, false, -1);
    }

    @Test
    public void eligibleOnlyForReceivedFilteredSmsWithoutSharedCopy() throws Exception {
        JSONObject data = inbound("BLOCKED");
        assertTrue(MessageStore.canKeepFilteredSms("Received", null, data));
        // A stored SMS predating an explicit mms flag is still eligible.
        assertTrue(MessageStore.canKeepFilteredSms("Received", null, data.put("mms", false)));
        assertFalse(MessageStore.canKeepFilteredSms("Received", "content://sms/1", data));
        assertFalse(MessageStore.canKeepFilteredSms("Awaiting carrier result", null, data));
        assertFalse(MessageStore.canKeepFilteredSms("Received", null, inbound("SHARED")));
        assertFalse(MessageStore.canKeepFilteredSms("Received", null, inbound("PRIVATE")));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, data.put("outgoing", true)));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, inbound("BLOCKED").put("mms", true)));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Filtered MMS notice", null, inbound("BLOCKED").put("mms", true)));
    }

    @Test
    public void missingOrMalformedPayloadIsNotEligible() throws Exception {
        assertFalse(MessageStore.canKeepFilteredSms("Received", null, null));
        JSONObject noDirection = inbound("BLOCKED");
        noDirection.remove("outgoing");
        assertFalse(MessageStore.canKeepFilteredSms("Received", null, noDirection));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, inbound("BLOCKED").put("outgoing", "false")));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, inbound("BLOCKED").put("mms", JSONObject.NULL)));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, inbound("BLOCKED").put("body", JSONObject.NULL)));
        assertFalse(MessageStore.canKeepFilteredSms(
                "Received", null, inbound("BLOCKED").put("address", JSONObject.NULL)));
    }
}
