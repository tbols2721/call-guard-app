package dev.joseph.callguard;

/** Local navigation policy only. The existing PIN verifier and rule store remain independent. */
final class AccessPolicy {
    enum Mode {
        CHOICE,
        STANDARD,
        PROTECTED
    }

    static final String PREF = "access_mode";
    private AccessPolicy() {}

    // Existing configured PINs always retain protected mode until an explicitly
    // authenticated owner changes it. A malformed preference fails closed.
    static Mode resolve(String stored, boolean pinConfigured) {
        if (stored == null) return pinConfigured ? Mode.PROTECTED : Mode.CHOICE;
        if ("standard".equals(stored)) return Mode.STANDARD;
        return Mode.PROTECTED;
    }

    static String stored(Mode mode) {
        if (mode == Mode.STANDARD) return "standard";
        if (mode == Mode.PROTECTED) return "protected";
        throw new IllegalArgumentException("Choose an access mode.");
    }

    static boolean mayOpenOrdinary(Mode mode, boolean deviceLocked) {
        return mode == Mode.STANDARD && !deviceLocked;
    }

    static boolean requiresRoutinePin(Mode mode, boolean legacyRepeat) {
        return mode != Mode.STANDARD && legacyRepeat;
    }

    static boolean requiresSensitivePin(Mode mode, boolean legacyRepeat) {
        return mode == Mode.STANDARD || legacyRepeat;
    }

    static boolean needsInactivityLock(Mode mode, boolean sensitiveSession) {
        return mode != Mode.STANDARD || sensitiveSession;
    }
}
