package dev.joseph.callguard;

import static dev.joseph.callguard.BlockStore.Direction.INBOUND;
import static dev.joseph.callguard.BlockStore.Direction.OUTBOUND;

import java.util.Collections;
import java.util.List;

/** Exercises the production persistence format and the decisions used by both services. */
public final class DirectionRulesTest {
    private static final String TARGET = "+14055550123";
    private static final String DIFFERENT = "+14055550124";
    private static int checks;

    public static void main(String[] args) {
        String legacy =
                "{\"version\":1,\"entries\":[{\"label\":\"Test\","
                        + "\"region\":\"US\",\"e164\":\""
                        + TARGET
                        + "\"}]}";
        List<BlockStore.Entry> old = BlockStore.decodeEntries(legacy);
        check(BlockStore.blocks(old, TARGET, OUTBOUND));
        check(!BlockStore.blocks(old, TARGET, INBOUND));
        // Start each update from a persisted rule and change one channel at a time.
        for (int mask = 0; mask < 16; mask++) {
            boolean outText = (mask & 1) != 0;
            boolean outCall = (mask & 2) != 0;
            boolean inCall = (mask & 4) != 0;
            boolean inText = (mask & 8) != 0;
            BlockStore.Entry original =
                    new BlockStore.Entry(
                            "Test",
                            java.util.Arrays.asList(TARGET, DIFFERENT),
                            "US",
                            outCall,
                            inCall,
                            outText,
                            inText,
                            true,
                            30);
            for (BlockStore.BlockControl control : BlockStore.BlockControl.values()) {
                BlockStore.Entry changed =
                        original.withBlock(control, !original.isBlocked(control));
                List<BlockStore.Entry> loaded =
                        BlockStore.decodeEntries(
                                BlockStore.encodeEntries(Collections.singletonList(changed)));
                BlockStore.Entry saved = loaded.get(0);
                check(
                        saved.outbound
                                == (control == BlockStore.BlockControl.OUTBOUND_CALLS
                                        ? !outCall
                                        : outCall));
                check(
                        saved.inbound
                                == (control == BlockStore.BlockControl.INBOUND_CALLS
                                        ? !inCall
                                        : inCall));
                check(
                        saved.outboundText
                                == (control == BlockStore.BlockControl.OUTBOUND_TEXTS
                                        ? !outText
                                        : outText));
                check(
                        saved.inboundText
                                == (control == BlockStore.BlockControl.INBOUND_TEXTS
                                        ? !inText
                                        : inText));
                check(saved.isBlocked(control) != original.isBlocked(control));
                check(BlockStore.blocks(loaded, TARGET, OUTBOUND) == saved.outbound);
                check(BlockStore.blocks(loaded, DIFFERENT, INBOUND) == saved.inbound);
                check(
                        saved.privateMessages
                                && saved.delayMinutes == 30
                                && original.numbers.equals(saved.numbers));
                check("Test".equals(saved.label) && "US".equals(saved.region));
            }
        }
        check(!BlockStore.blocks(old, DIFFERENT, OUTBOUND));
        check(!BlockStore.blocks(old, DIFFERENT, INBOUND));
        check(BlockStore.decodeEntries(null).isEmpty());
        expectUnreadable(legacy.replace("\"version\":1", "\"version\":2"));
        expectUnreadable(legacy.replace("\"version\":1", "\"version\":3"));
        String malformed =
                BlockStore.encodeEntries(old).replace("\"outbound\":true", "\"outbound\":\"true\"");
        expectUnreadable(malformed);
        System.out.println("PASS: " + checks + " direction and storage assertions.");
    }

    private static void expectUnreadable(String document) {
        try {
            BlockStore.decodeEntries(document);
            throw new AssertionError("Malformed rule unexpectedly accepted");
        } catch (BlockStore.StoreException expected) {
            checks++;
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Failed check " + (checks + 1));
        checks++;
    }
}
