package dev.joseph.callguard;

import android.content.ContentResolver;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import dev.joseph.callguard.mms.pdu.*;

import org.json.JSONObject;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class ProtectionTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        rules();
        pin();
        pdu();
        System.out.println("PASS: " + checks + " messaging, owner PIN and codec assertions.");
    }

    private static void rules() throws Exception {
        String num = "+14055550123", other = "+14055550124";
        for (boolean out : new boolean[] {false, true})
            for (boolean in : new boolean[] {false, true})
                for (boolean priv : new boolean[] {false, true}) {
                    JSONObject entry =
                            new JSONObject()
                                    .put("label", "example")
                                    .put("region", "US")
                                    .put("e164", num)
                                    .put("inbound", in)
                                    .put("outbound", out)
                                    .put("privateMessages", priv);
                    List<BlockStore.Entry> entries =
                            BlockStore.decodeEntries("{\"version\":3,\"entries\":[" + entry + "]}");
                    entries = BlockStore.decodeEntries(BlockStore.encodeEntries(entries));
                    for (BlockStore.Direction dir : BlockStore.Direction.values()) {
                        boolean block = dir == BlockStore.Direction.INBOUND ? in : out;
                        TextPolicy.Route expected =
                                block
                                        ? TextPolicy.Route.BLOCKED
                                        : priv ? TextPolicy.Route.PRIVATE : TextPolicy.Route.SHARED;
                        check(
                                TextPolicy.decide(
                                                entries,
                                                TextPolicy.destination("(405) 555-0123"),
                                                dir)
                                        == expected);
                        check(TextPolicy.decide(entries, other, dir) == TextPolicy.Route.SHARED);
                    }
                    List<String> group = MmsInbox.recipients(other + ", (405) 555-0123");
                    try {
                        TextPolicy.checkAllOutbound(entries, group);
                        check(!out);
                    } catch (IllegalStateException e) {
                        check(out);
                    }
                }
        check(MmsInbox.recipients(num + ";" + num).equals(Collections.singletonList(num)));
        expect(() -> MmsInbox.recipients(num + ","));
        expect(() -> MmsInbox.recipients(num + ",anyone"));
        check(NumberRules.normalizeCarrierCall("*67" + num, "US").equals(num));
        check(NumberRules.normalizeCarrierCall("#31#" + num, "US").equals(num));
        check(TextPolicy.sender("12345").equals("12345"));
        check(TextPolicy.sender("BANK").equals("BANK"));
        String v2 =
                "{\"version\":2,\"entries\":[{\"label\":\"a\",\"e164\":\""
                        + num
                        + "\",\"region\":\"US\",\"outbound\":false,\"inbound\":true}]}";
        BlockStore.Entry old = BlockStore.decodeEntries(v2).get(0);
        check(!old.privateMessages && old.inbound && !old.outbound);
    }

    private static final class FakeContext extends ContextWrapper {
        final Map<String, Object> map = new HashMap<>();

        FakeContext() {
            super(null);
        }

        @Override
        public ContentResolver getContentResolver() {
            return null;
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            ClassLoader cl = getClass().getClassLoader();
            return (SharedPreferences)
                    Proxy.newProxyInstance(
                            cl,
                            new Class[] {SharedPreferences.class},
                            (p, m, a) -> {
                                switch (m.getName()) {
                                    case "contains":
                                        return map.containsKey(a[0]);
                                    case "getInt":
                                    case "getString":
                                    case "getLong":
                                        return map.getOrDefault(a[0], a[1]);
                                    case "edit":
                                        Map<String, Object> update = new HashMap<>();
                                        return Proxy.newProxyInstance(
                                                cl,
                                                new Class[] {SharedPreferences.Editor.class},
                                                (editor, method, values) -> {
                                                    if (method.getName().startsWith("put")) {
                                                        update.put((String) values[0], values[1]);
                                                        return editor;
                                                    }
                                                    if (method.getName().equals("commit")) {
                                                        map.putAll(update);
                                                        return true;
                                                    }
                                                    throw new UnsupportedOperationException();
                                                });
                                    default:
                                        throw new UnsupportedOperationException();
                                }
                            });
        }
    }

    private static final class TestClock implements PinStore.Clock {
        long time = 1_000_000L, uptime = 50000L;
        int starts = 2;

        public long wall() {
            return time;
        }

        public long elapsed() {
            return uptime;
        }

        public int boot() {
            return starts;
        }
    }

    private static void pin() throws Exception {
        FakeContext c = new FakeContext();
        TestClock clock = new TestClock();
        SharedPreferences prefs = c.getSharedPreferences("owner_pin_v1", 0);
        PinStore store = new PinStore(prefs, clock);
        char[] right = "713982".toCharArray(), wrong = "712980".toCharArray();
        check(!store.configured());
        expect(() -> store.authenticate(wrong, false));
        expect(() -> store.authenticate("1234".toCharArray(), true));
        check(store.authenticate(right, true));
        check(store.configured());
        check(!c.map.values().contains("713982"));
        expect(() -> store.authenticate(wrong, true));
        check(new PinStore(prefs, clock).authenticate(right, false));
        for (int i = 0; i < 5; i++) check(!store.authenticate(wrong, false));
        expect(() -> new PinStore(prefs, clock).authenticate(right, false));
        clock.time += 86400000L;
        expect(() -> new PinStore(prefs, clock).authenticate(right, false));
        clock.time -= 2 * 86400000L;
        clock.uptime += 31000L;
        check(store.authenticate(right, false));
        clock.time -= 86400000L;
        check(store.authenticate(right, false));
        for (int n = 0; n < 5; n++) check(!store.authenticate(wrong, false));
        clock.starts++;
        clock.uptime = 100;
        clock.time -= 86400000L;
        expect(() -> store.authenticate(right, false));
        clock.uptime += 31000L;
        check(store.authenticate(right, false));
        check(PinStore.delayMillis(4) == 0);
        check(PinStore.delayMillis(5) == 30000);
        check(PinStore.delayMillis(99) == 3600000);
    }

    private static void pdu() throws Exception {
        byte[] text = "carrier codec round trip".getBytes(StandardCharsets.UTF_8);
        SendReq req = new SendReq();
        req.addTo(new EncodedStringValue("+14055550123"));
        req.addTo(new EncodedStringValue("+14055550124"));
        PduBody body = new PduBody();
        PduPart part = new PduPart();
        part.setContentType("text/plain".getBytes());
        part.setName("note.txt".getBytes());
        part.setContentId("note".getBytes());
        part.setCharset(106);
        part.setData(text);
        body.addPart(part);
        req.setBody(body);
        byte[] wire = new PduComposer(new FakeContext(), req).make();
        check(wire != null && wire.length > text.length);
        GenericPdu decoded = MmsInbox.parse(wire);
        check(decoded instanceof SendReq);
        SendReq parsed = (SendReq) decoded;
        check(parsed.getTo().length == 2);
        check("+14055550124".equals(parsed.getTo()[1].getString()));
        check(Arrays.equals(text, parsed.getBody().getPart(0).getData()));
        check(MmsInbox.parse(null) == null);
        check(MmsInbox.parse(new byte[0]) == null);
    }

    private interface Checked {
        void run() throws Exception;
    }

    private static void expect(Checked f) throws Exception {
        try {
            f.run();
            throw new AssertionError("Expected rejection");
        } catch (IllegalArgumentException | IllegalStateException ok) {
            checks++;
        }
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Assertion " + (checks + 1));
        checks++;
    }
}
