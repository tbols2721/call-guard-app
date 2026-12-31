package dev.joseph.callguard;

/** Run with javac/java and the real libphonenumber dependency; no test framework required. */
public final class NumberRulesTest {
    private static int assertions;

    public static void main(String[] args) {
        same("+12025550101", NumberRules.normalizeEntry("(202) 555-0101", "US"));
        same("+12025550101", NumberRules.normalizeEntry("1 202 555 0101", "us"));
        same("+12025550101", NumberRules.normalizeEntry("+1 (202) 555.0101", "US"));
        same("+12025550101", NumberRules.normalizeEntry("２０２５５５０１０１", "US"));
        same("+12025550101", NumberRules.normalizeEntry("٢٠٢٥٥٥٠١٠١", "US"));
        same("+12025550101", NumberRules.normalizeEntry("202\u00a0555\u20110101", "US"));
        same("+442079460018", NumberRules.normalizeEntry("020 7946 0018", "GB"));
        same("+442079460018", NumberRules.normalizeEntry("011 44 20 7946 0018", "US"));
        same("+442079460018", NumberRules.normalizeEntry("+44 20 7946 0018", "US"));
        same("GB", NumberRules.normalizeRegion(" gb "));

        same("+12025550101", NumberRules.normalizeOutgoing("2025550101,1234#", "US"));
        same("+12025550101", NumberRules.normalizeOutgoing("+12025550101;1234", "US"));
        same("+12025550101", NumberRules.normalizeOutgoing("2025550101;12,34", "US"));
        same("+12025550101", NumberRules.normalizeOutgoing("۲۰۲۵۵۵۰۱۰۱", "US"));
        same("+442079460018", NumberRules.normalizeOutgoing("02079460018", "GB"));
        StringBuilder longPostdial = new StringBuilder("2025550101,");
        for (int index = 0; index < 300; index++) longPostdial.append('1');
        same("+12025550101", NumberRules.normalizeOutgoing(longPostdial.toString(), "US"));
        same("+12025550101", NumberRules.normalizeEntry("𝟚𝟘𝟚𝟝𝟝𝟝𝟘𝟙𝟘𝟙", "US"));

        // Matching must distinguish exact numbers and country codes, never just suffixes.
        different(NumberRules.normalizeEntry("2025550101", "US"),
                NumberRules.normalizeOutgoing("2025550102", "US"));
        different(NumberRules.normalizeEntry("+12025550101", "US"),
                NumberRules.normalizeOutgoing("+442079460018", "US"));
        same(null, NumberRules.normalizeOutgoing("5550101", "US"));
        same(null, NumberRules.normalizeOutgoing("*672025550101", "US"));
        same(null, NumberRules.normalizeOutgoing("#31#+12025550101", "US"));
        same(null, NumberRules.normalizeOutgoing("+12025550101#", "US"));
        same(null, NumberRules.normalizeOutgoing("2025550101x123", "US"));
        same(null, NumberRules.normalizeOutgoing("911", "US"));
        same(null, NumberRules.normalizeOutgoing("112", "GB"));
        same(null, NumberRules.normalizeOutgoing("", "US"));
        same(null, NumberRules.normalizeOutgoing(null, "US"));
        same(null, NumberRules.normalizeOutgoing("tel:+12025550101", "US"));
        same(null, NumberRules.normalizeOutgoing("2025550101", "ZZ"));

        rejected(() -> NumberRules.normalizeEntry("911", "US"));
        rejected(() -> NumberRules.normalizeEntry("112", "GB"));
        rejected(() -> NumberRules.normalizeEntry("5550101", "US"));
        rejected(() -> NumberRules.normalizeEntry("2025550101,123", "US"));
        rejected(() -> NumberRules.normalizeEntry("2025550101;123", "US"));
        rejected(() -> NumberRules.normalizeEntry("2025550101 ext. 123", "US"));
        rejected(() -> NumberRules.normalizeEntry("2025550101x123", "US"));
        rejected(() -> NumberRules.normalizeEntry("*672025550101", "US"));
        rejected(() -> NumberRules.normalizeEntry("202555*", "US"));
        rejected(() -> NumberRules.normalizeEntry("1-800-FLOWERS", "US"));
        rejected(() -> NumberRules.normalizeEntry("++12025550101", "US"));
        rejected(() -> NumberRules.normalizeEntry("+9992025550101", "US"));
        rejected(() -> NumberRules.normalizeEntry("+", "US"));
        rejected(() -> NumberRules.normalizeEntry("", "US"));
        rejected(() -> NumberRules.normalizeEntry(null, "US"));
        rejected(() -> NumberRules.normalizeEntry("2025550101", null));
        rejected(() -> NumberRules.normalizeEntry("2025550101", "USA"));
        rejected(() -> NumberRules.normalizeRegion("ZZ"));

        System.out.println("PASS: " + assertions + " NumberRules assertions using libphonenumber.");
    }

    private static void same(Object expected, Object actual) {
        assertions++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but received " + actual);
        }
    }

    private static void different(Object left, Object right) {
        assertions++;
        if (left == null ? right == null : left.equals(right)) {
            throw new AssertionError("Different destinations produced the same canonical number.");
        }
    }

    private static void rejected(Runnable action) {
        assertions++;
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("An invalid list entry was accepted.");
    }
}
