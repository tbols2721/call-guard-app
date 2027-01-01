package dev.joseph.callguard;

public final class AccessPolicyHostTest {
    private static int assertions;
    private static void check(boolean result) {
        assertions++;
        if (!result) throw new AssertionError("Access policy assertion " + assertions);
    }

    public static void main(String[] args) {
        using(AccessPolicy.Mode.CHOICE, false);
        using(AccessPolicy.Mode.STANDARD, true);
        using(AccessPolicy.Mode.PROTECTED, false);
        check(AccessPolicy.resolve(null, false) == AccessPolicy.Mode.CHOICE);
        check(AccessPolicy.resolve(null, true) == AccessPolicy.Mode.PROTECTED);
        check(AccessPolicy.resolve("bogus", false) == AccessPolicy.Mode.PROTECTED);
        check(AccessPolicy.resolve("", true) == AccessPolicy.Mode.PROTECTED);
        check(AccessPolicy.resolve("standard", true) == AccessPolicy.Mode.STANDARD);
        check(AccessPolicy.resolve("protected", false) == AccessPolicy.Mode.PROTECTED);
        check(AccessPolicy.stored(AccessPolicy.Mode.STANDARD).equals("standard"));
        check(AccessPolicy.stored(AccessPolicy.Mode.PROTECTED).equals("protected"));
        try {
            AccessPolicy.stored(AccessPolicy.Mode.CHOICE);
            throw new AssertionError("Unselected mode accepted");
        } catch (IllegalArgumentException expected) {
            assertions++;
        }
        check(!AccessPolicy.requiresRoutinePin(AccessPolicy.Mode.PROTECTED, false));
        check(!AccessPolicy.requiresSensitivePin(AccessPolicy.Mode.PROTECTED, false));
        check(AccessPolicy.requiresSensitivePin(AccessPolicy.Mode.STANDARD, false));
        check(!AccessPolicy.needsInactivityLock(AccessPolicy.Mode.STANDARD, false));
        check(AccessPolicy.needsInactivityLock(AccessPolicy.Mode.STANDARD, true));
        check(AccessPolicy.needsInactivityLock(AccessPolicy.Mode.PROTECTED, false));
        System.out.println("AccessPolicy " + assertions + " assertions passed");
    }
    private static void using(AccessPolicy.Mode mode, boolean mayOpen) {
        check(AccessPolicy.mayOpenOrdinary(mode, false) == mayOpen);
        check(!AccessPolicy.mayOpenOrdinary(mode, true));
        check(AccessPolicy.requiresRoutinePin(mode, true) == (mode != AccessPolicy.Mode.STANDARD));
        check(AccessPolicy.requiresSensitivePin(mode, true));
    }
}
