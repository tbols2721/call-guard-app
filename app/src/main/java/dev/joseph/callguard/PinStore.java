package dev.joseph.callguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** App-specific verifier. Never store a PIN or accept the phone unlock credential in its place. */
final class PinStore {
    private static final Object STATE_LOCK = new Object();
    private final SharedPreferences prefs;

    interface Clock {
        long wall();

        long elapsed();

        int boot();
    }

    private final Clock clock;

    PinStore(Context c) {
        this(
                c.getSharedPreferences("owner_pin_v1", Context.MODE_PRIVATE),
                new Clock() {
                    public long wall() {
                        return System.currentTimeMillis();
                    }

                    public long elapsed() {
                        return SystemClock.elapsedRealtime();
                    }

                    public int boot() {
                        return Settings.Global.getInt(
                                c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
                    }
                });
    }

    PinStore(SharedPreferences prefs, Clock clock) {
        this.prefs = prefs;
        this.clock = clock;
    }

    boolean configured() {
        return prefs.contains("hash") || prefs.contains("salt");
    }

    static boolean valid(char[] pin) {
        if (pin.length < 6 || pin.length > 12) return false;
        for (char c : pin) if (c < '0' || c > '9') return false;
        return true;
    }

    static byte[] derive(char[] pin, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, 600000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    static long delayMillis(int failures) {
        return failures < 5 ? 0L : Math.min(3600000L, 30000L << Math.min(7, failures - 5));
    }

    boolean authenticate(char[] pin, boolean enroll) throws GeneralSecurityException {
        synchronized (STATE_LOCK) {
            return checkAndRecord(pin, enroll);
        }
    }

    private boolean checkAndRecord(char[] pin, boolean enroll) throws GeneralSecurityException {
        int boot = clock.boot();
        int pastFailures = prefs.getInt("failures", 0);
        long delay = delayMillis(pastFailures);
        if (delay > 0) {
            long remaining;
            if (boot >= 0
                    && prefs.contains("retryElapsed")
                    && prefs.getInt("retryBoot", -1) == boot) {
                remaining = prefs.getLong("retryElapsed", 0) - clock.elapsed();
            } else {
                // Convert the legacy or previous-boot wall deadline to this boot's monotonic clock.
                remaining = Math.min(delay, Math.max(0, prefs.getLong("retry", 0) - clock.wall()));
                if (boot >= 0
                        && !prefs.edit()
                                .putInt("retryBoot", boot)
                                .putLong("retryElapsed", clock.elapsed() + remaining)
                                .commit())
                    throw new IllegalStateException("PIN settings could not be saved.");
            }
            if (remaining > 0)
                throw new IllegalStateException(
                        "Too many attempts. Try again in "
                                + ((remaining + 999) / 1000)
                                + " seconds.");
        }
        if (!valid(pin)) throw new IllegalArgumentException("Use 6 to 12 digits.");
        if (enroll && configured()) throw new IllegalStateException("PIN already set.");
        if (!enroll && !configured()) throw new IllegalStateException("Set up an app PIN first.");
        byte[] salt =
                enroll ? new byte[16] : Base64.decode(prefs.getString("salt", ""), Base64.DEFAULT);
        if (enroll) new SecureRandom().nextBytes(salt);
        byte[] result = derive(pin, salt);
        try {
            SharedPreferences.Editor edit = prefs.edit();
            boolean ok =
                    enroll
                            || MessageDigest.isEqual(
                                    result,
                                    Base64.decode(prefs.getString("hash", ""), Base64.DEFAULT));
            if (enroll) {
                edit.putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
                edit.putString("hash", Base64.encodeToString(result, Base64.NO_WRAP));
            }
            int failures = ok ? 0 : Math.min(99, prefs.getInt("failures", 0) + 1);
            if (!edit.putInt("failures", failures)
                    .putLong("retry", failures < 5 ? 0 : clock.wall() + delayMillis(failures))
                    .putLong(
                            "retryElapsed",
                            failures < 5 ? 0 : clock.elapsed() + delayMillis(failures))
                    .putInt("retryBoot", boot)
                    .commit()) throw new IllegalStateException("PIN settings could not be saved.");
            return ok;
        } finally {
            Arrays.fill(result, (byte) 0);
        }
    }
}
