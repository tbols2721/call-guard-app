package dev.joseph.callguard;

import java.util.List;

/** Resolve the text settings for each recipient before storage or transmission. */
final class TextPolicy {
    enum Route {
        SHARED,
        PRIVATE,
        BLOCKED
    }

    static Route decide(
            List<BlockStore.Entry> entries, String number, BlockStore.Direction direction) {
        BlockStore.Entry entry = BlockStore.find(entries, number);
        if (entry == null) return Route.SHARED;
        if (direction == BlockStore.Direction.INBOUND ? entry.inboundText : entry.outboundText)
            return Route.BLOCKED;
        return entry.privateMessages ? Route.PRIVATE : Route.SHARED;
    }

    /**
     * Treat an absent sender as unidentifiable, not as a confirmed allowed phone number.
     * Keep its contents in Private for owner review, with no shared-provider copy or alert.
     * Known short codes and alphanumeric sender IDs are still allowed: current rules only
     * support full telephone numbers and cannot match those identifiers.
     */
    static Route inboundRoute(List<BlockStore.Entry> rules, String sender) {
        return "Unknown sender".equals(sender)
                ? Route.PRIVATE
                : decide(rules, sender, BlockStore.Direction.INBOUND);
    }

    /** Never create a shared copy during a retry after the privacy decision or SMS role changes. */
    static boolean canPublishIncoming(Route current, String storedSection, String uri,
                                      boolean defaultSmsApp) {
        return defaultSmsApp && current == Route.SHARED
                && "SHARED".equals(storedSection) && uri == null;
    }

    static void checkAllOutbound(List<BlockStore.Entry> rules, List<String> numbers) {
        for (String number : numbers) {
            if (decide(rules, number, BlockStore.Direction.OUTBOUND) == Route.BLOCKED)
                throw new IllegalStateException("Outbound blocked. No recipients were contacted.");
        }
    }

    static void checkSend(
            android.content.Context c, List<BlockStore.Entry> rules, List<String> numbers) {
        try {
            checkAllOutbound(rules, numbers);
        } catch (IllegalStateException ex) {
            AttemptLog.record(c, AttemptLog.Kind.OUT_TEXT);
            throw ex;
        }
    }

    static String displayFolder(String stored, String address, List<BlockStore.Entry> rules) {
        if (!"SHARED".equals(stored)) return stored;
        for (String member : address.split("[,;]")) {
            BlockStore.Entry e = BlockStore.find(rules, member.trim());
            if (e != null && e.privateMessages) return "PRIVATE";
        }
        return stored;
    }

    static String destination(String input) {
        // Validate the entire address. Never drop a second recipient, query or service prefix.
        return NumberRules.normalizeEntry(input, "US");
    }

    static String sender(String address) {
        if (address == null || address.codePoints().allMatch(
                cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp)))
            return "Unknown sender";
        try {
            return destination(address);
        } catch (IllegalArgumentException ignored) {
            return address;
        } // Short codes and alphanumeric senders.
    }
}
