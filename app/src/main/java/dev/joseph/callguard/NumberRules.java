package dev.joseph.callguard;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;

import java.util.Locale;

/** Exact telephone-number normalization. This class has no Android dependencies. */
public final class NumberRules {
    private static final class Metadata {
        static final PhoneNumberUtil PHONE_NUMBERS = PhoneNumberUtil.getInstance();
    }

    /** Canonical shape only. Full number validation still applies when saving a rule. */
    static boolean hasCanonicalShape(String number) {
        if (number == null || number.length() < 3 || number.length() > 16
                || number.charAt(0) != '+' || number.charAt(1) == '0') return false;
        for (int i = 1; i < number.length(); i++) {
            char digit = number.charAt(i);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }
    private static final int MAX_INPUT_LENGTH = 160;

    private NumberRules() {}

    /** Returns a supported two-letter country/region code, or throws a readable error. */
    public static String normalizeRegion(String region) {
        if (region == null) {
            throw new IllegalArgumentException("Enter a two-letter country code, such as US.");
        }
        String result = region.trim().toUpperCase(Locale.ROOT);
        if (result.length() != 2 || !Metadata.PHONE_NUMBERS.getSupportedRegions().contains(result)) {
            throw new IllegalArgumentException(
                    "Enter a supported two-letter country code, such as US.");
        }
        return result;
    }

    /**
     * Converts a complete, valid phone number into E.164, such as +12025550101. National numbers
     * use the explicitly supplied region. Short codes, service codes, extensions, letters, and
     * wildcard patterns are not accepted as list entries.
     */
    public static String normalizeEntry(String input, String region) {
        String cleanRegion = normalizeRegion(region);
        String digits = cleanNumber(input);
        try {
            PhoneNumber number = Metadata.PHONE_NUMBERS.parse(digits, cleanRegion);
            if (number.hasExtension() || !Metadata.PHONE_NUMBERS.isValidNumber(number)) {
                throw invalidNumber();
            }
            return Metadata.PHONE_NUMBERS.format(number, PhoneNumberUtil.PhoneNumberFormat.E164);
        } catch (NumberParseException exception) {
            throw invalidNumber();
        }
    }

    /**
     * Normalizes the network portion of an outgoing tel: URI's decoded scheme-specific part.
     * Comma/wait postdial digits are not part of the called destination. Unsupported strings return
     * null; they are never guessed from a suffix or stripped service code.
     */
    public static String normalizeOutgoing(String input, String region) {
        if (input == null) {
            return null;
        }
        int end = input.length();
        int pause = input.indexOf(',');
        int wait = input.indexOf(';');
        if (pause >= 0) end = Math.min(end, pause);
        if (wait >= 0) end = Math.min(end, wait);
        try {
            return normalizeEntry(input.substring(0, end), region);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    static String normalizeCarrierCall(String raw, String region) {
        if (raw == null) return null;
        String number = raw.trim();
        if ("US".equals(region) || "CA".equals(region)) {
            if (number.startsWith("*67") || number.startsWith("*82")) number = number.substring(3);
        }
        if (number.startsWith("#31#") || number.startsWith("*31#")) number = number.substring(4);
        return normalizeOutgoing(number, region);
    }

    private static String cleanNumber(String input) {
        if (input == null || input.length() == 0 || input.length() > MAX_INPUT_LENGTH) {
            throw invalidNumber();
        }
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < input.length(); ) {
            int codePoint = input.codePointAt(offset);
            offset += Character.charCount(codePoint);
            int digit = Character.digit(codePoint, 10);
            if (digit >= 0 && Character.getType(codePoint) == Character.DECIMAL_DIGIT_NUMBER) {
                result.append((char) ('0' + digit));
            } else if (codePoint == '+' && result.length() == 0) {
                result.append('+');
            } else if (Character.isWhitespace(codePoint)
                    || Character.isSpaceChar(codePoint)
                    || codePoint == '('
                    || codePoint == ')'
                    || codePoint == '.'
                    || codePoint == '-'
                    || (codePoint >= 0x2010 && codePoint <= 0x2015)) {
                // These presentation characters cannot change the destination digits.
            } else {
                throw new IllegalArgumentException(
                        "Use a complete phone number without extensions, letters, * or #.");
            }
        }
        if (result.length() == 0 || result.toString().equals("+")) {
            throw invalidNumber();
        }
        return result.toString();
    }

    private static IllegalArgumentException invalidNumber() {
        return new IllegalArgumentException(
                "Enter a valid full phone number, including its area code or country code.");
    }
}
