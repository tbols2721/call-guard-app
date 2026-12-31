package dev.joseph.callguard;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class SmsPolicyTest {
    private static final String BLOCKED = "+14055550123";
    private static final String PRIVATE = "+14055550124";
    private static final String ALLOWED = "+14055550125";
    private final List<BlockStore.Entry> rules = Arrays.asList(
            rule(BLOCKED, true, true), rule(PRIVATE, false, true));

    private static BlockStore.Entry rule(String number, boolean blocked, boolean hidden) {
        return new BlockStore.Entry("Fixture", Collections.singletonList(number), "US",
                false, false, blocked, blocked, hidden, 0);
    }

    @Test
    public void blockedWinsOverPrivateForCompleteMatchingNumber() {
        assertEquals(TextPolicy.Route.BLOCKED,
                TextPolicy.inboundRoute(rules, TextPolicy.sender("(405) 555-0123")));
        assertEquals(TextPolicy.Route.PRIVATE, TextPolicy.inboundRoute(rules, PRIVATE));
        assertEquals(TextPolicy.Route.SHARED, TextPolicy.inboundRoute(rules, ALLOWED));
        assertEquals(TextPolicy.Route.BLOCKED, TextPolicy.decide(
                rules, BLOCKED, BlockStore.Direction.OUTBOUND));
    }

    @Test
    public void absentSenderStaysPrivateInsteadOfBecomingAllowed() {
        for (String sender : new String[] {null, "", " ", "\t", "\u00a0"}) {
            assertEquals("Unknown sender", TextPolicy.sender(sender));
            assertEquals(TextPolicy.Route.PRIVATE,
                    TextPolicy.inboundRoute(rules, TextPolicy.sender(sender)));
        }
    }

    @Test
    public void shortCodesAndAlphanumericSendersAreNotSilentlyTreatedAsBlocked() {
        assertEquals("12345", TextPolicy.sender("12345"));
        assertEquals("BANK", TextPolicy.sender("BANK"));
        assertEquals(TextPolicy.Route.SHARED,
                TextPolicy.inboundRoute(rules, TextPolicy.sender("12345")));
        assertEquals(TextPolicy.Route.SHARED,
                TextPolicy.inboundRoute(rules, TextPolicy.sender("BANK")));
    }

    @Test
    public void unprocessedOrdinaryRowCanBePublishedWhenRoleIsHeld() {
        assertTrue(TextPolicy.canPublishIncoming(TextPolicy.Route.SHARED, "SHARED", null, true));
        assertFalse(TextPolicy.canPublishIncoming(
                TextPolicy.Route.SHARED, "SHARED", "content://sms/1", true));
    }

    @Test
    public void retryCannotPublishIfEitherPrivacyDecisionBlocksIt() {
        for (TextPolicy.Route route : new TextPolicy.Route[] {
                TextPolicy.Route.BLOCKED, TextPolicy.Route.PRIVATE}) {
            assertFalse(TextPolicy.canPublishIncoming(route, "SHARED", null, true));
            assertFalse(TextPolicy.canPublishIncoming(TextPolicy.Route.SHARED, route.name(),
                    null, true));
        }
    }

    @Test
    public void roleLossPreventsSharedProviderPublication() {
        assertFalse(TextPolicy.canPublishIncoming(TextPolicy.Route.SHARED, "SHARED", null, false));
    }
}
