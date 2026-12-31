package dev.joseph.callguard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A small local list stored in app-private, credential-protected preferences. Android supplies the
 * storage encryption. App backup is disabled by the manifest. No phone number or event is written
 * to Android's system log.
 */
public final class BlockStore {
    public static final int MAX_BLOCKED_NUMBERS = 100;
    public static final int MAX_LABEL_LENGTH = 80;
    private static final Object MUTATION_LOCK = new Object();
    private static final String FILE_NAME = "call_guard_private";
    private static final String RULES_KEY = "rules_json";
    // An exact copy of the fully validated rules. Keep both in the same private transaction.
    // Bump this key when the number metadata or entry validation changes.
    private static final String VALIDATED_RULES = "validated_rules_v4_phone_8_13_55";
    private static final String EVENT_KEY = "last_block_json";
    private static final String SENDER_REPORT = "google_sender_report_";
    private static final String ERROR_KEY = "last_error";
    private static final int SCHEMA_VERSION = 4;
    private static final int MAX_STORED_LENGTH = 80000;

    private static final String PENDING = "pending_changes_v1";
    static final int[] DELAYS = {0, 30, 1440};
    private final Context context;

    public BlockStore(Context context) {
        Context application = context.getApplicationContext();
        this.context = application != null ? application : context;
    }

    public enum Direction {
        OUTBOUND,
        INBOUND
    }

    enum BlockControl {
        OUTBOUND_TEXTS("outbound texts"),
        OUTBOUND_CALLS("outbound calls"),
        INBOUND_CALLS("inbound calls"),
        INBOUND_TEXTS("inbound texts");

        final String description;

        BlockControl(String description) {
            this.description = description;
        }

        String label() {
            return "Block " + description;
        }
    }

    public static final class Entry {
        public final String label, e164, region;
        public final List<String> numbers;
        public final boolean outbound, inbound, outboundText, inboundText, privateMessages;
        public final int delayMinutes;

        Entry(
                String label,
                List<String> numbers,
                String region,
                boolean outbound,
                boolean inbound,
                boolean outboundText,
                boolean inboundText,
                boolean privateMessages,
                int delayMinutes) {
            this(label, numbers, region, outbound, inbound, outboundText, inboundText,
                    privateMessages, delayMinutes, false);
        }

        private Entry(
                String label,
                List<String> numbers,
                String region,
                boolean outbound,
                boolean inbound,
                boolean outboundText,
                boolean inboundText,
                boolean privateMessages,
                int delayMinutes,
                boolean alreadyValidated) {
            this.label = label.trim();
            this.region = alreadyValidated ? region : NumberRules.normalizeRegion(region);
            if (this.label.length() > MAX_LABEL_LENGTH)
                throw new IllegalArgumentException("Use up to 80 characters for the name.");
            if (delayMinutes != 0 && delayMinutes != 30 && delayMinutes != 1440)
                throw new IllegalArgumentException("Choose a listed delay.");
            java.util.LinkedHashSet<String> normalized = new java.util.LinkedHashSet<>();
            for (String number : numbers) {
                String canonical = alreadyValidated ? number : NumberRules.normalizeEntry(number.trim(), this.region);
                if (!normalized.add(canonical))
                    throw new IllegalArgumentException("A number appears twice.");
            }
            if (normalized.isEmpty() || normalized.size() > MAX_BLOCKED_NUMBERS)
                throw new IllegalArgumentException("Enter 1–100 numbers.");
            this.numbers = Collections.unmodifiableList(new ArrayList<>(normalized));
            this.e164 = this.numbers.get(0);
            this.outbound = outbound;
            this.inbound = inbound;
            this.outboundText = outboundText;
            this.inboundText = inboundText;
            this.privateMessages = privateMessages;
            this.delayMinutes = delayMinutes;
        }

        boolean isBlocked(BlockControl control) {
            switch (control) {
                case OUTBOUND_TEXTS:
                    return outboundText;
                case OUTBOUND_CALLS:
                    return outbound;
                case INBOUND_CALLS:
                    return inbound;
                case INBOUND_TEXTS:
                    return inboundText;
                default:
                    throw new AssertionError(control);
            }
        }

        Entry withBlock(BlockControl control, boolean on) {
            return new Entry(
                    label,
                    numbers,
                    region,
                    control == BlockControl.OUTBOUND_CALLS ? on : outbound,
                    control == BlockControl.INBOUND_CALLS ? on : inbound,
                    control == BlockControl.OUTBOUND_TEXTS ? on : outboundText,
                    control == BlockControl.INBOUND_TEXTS ? on : inboundText,
                    privateMessages,
                    delayMinutes);
        }

        boolean hasOutbound() {
            return outbound || outboundText;
        }

        boolean mustWait(Entry next) {
            return delayMinutes > 0
                    && hasOutbound()
                    && (next == null
                            || (outbound && !next.outbound)
                            || (outboundText && !next.outboundText)
                            || next.delayMinutes < delayMinutes
                            || !next.numbers.containsAll(numbers));
        }

        Entry duringWait(Entry next) {
            if (next == null) return this;
            java.util.LinkedHashSet<String> union = new java.util.LinkedHashSet<>(numbers);
            union.addAll(next.numbers);
            return new Entry(
                    next.label,
                    new ArrayList<>(union),
                    next.region,
                    outbound || next.outbound,
                    next.inbound,
                    outboundText || next.outboundText,
                    next.inboundText,
                    privateMessages || next.privateMessages,
                    Math.max(delayMinutes, next.delayMinutes));
        }
    }

    static Entry find(List<Entry> rules, String number) {
        for (Entry rule : rules) if (rule.numbers.contains(number)) return rule;
        return null;
    }

    static boolean blocks(List<Entry> rules, String number, Direction direction) {
        Entry e = find(rules, number);
        return e != null && (direction == Direction.OUTBOUND ? e.outbound : e.inbound);
    }

    public static final class StoreException extends RuntimeException {
        public StoreException(String message) {
            super(message);
        }
    }

    /** A validated, immutable list; corrupt storage is an error, never an empty list. */
    public List<Entry> load() {
        synchronized (MUTATION_LOCK) {
            return Collections.unmodifiableList(readState().entries);
        }
    }

    /** Telecom normally supplies E.164. A stored, validated member must match every digit. */
    boolean blocksCarrierCall(String dialed, String region, Direction direction) {
        List<Entry> rules = null;
        if (NumberRules.hasCanonicalShape(dialed)) {
            try {
                rules = load();
            } catch (RuntimeException unavailable) {
                // Preserve the old failure policy for invalid numbers outside the rule domain.
                if (NumberRules.normalizeOutgoing(dialed, region) == null) return false;
                throw unavailable;
            }
            if (blocks(rules, dialed, direction)) return true;
            // +1 plus a ten-digit national number beginning 2–9 has no trunk prefix to strip.
            // Other country plans may rewrite even an all-digit international input.
            if (dialed.length() == 12 && dialed.charAt(1) == '1' && dialed.charAt(2) >= '2')
                return false;
        }
        String number = direction == Direction.OUTBOUND
                ? NumberRules.normalizeCarrierCall(dialed, region)
                : NumberRules.normalizeOutgoing(dialed, region);
        return number != null && blocks(rules == null ? load() : rules, number, direction);
    }

    private static Entry parse(JSONObject o, int version, boolean alreadyValidated) throws JSONException {
        String primary = stringValue(o, "e164"), region = stringValue(o, "region");
        List<String> members = new ArrayList<>();
        if (version >= 4) {
            JSONArray a = o.getJSONArray("numbers");
            for (int i = 0; i < a.length(); i++) members.add(a.getString(i));
        } else members.add(primary);
        boolean out = version == 1 || booleanValue(o, "outbound"),
                in = version >= 2 && booleanValue(o, "inbound");
        Entry e =
                new Entry(
                        stringValue(o, "label"),
                        members,
                        region,
                        out,
                        in,
                        version >= 4 ? booleanValue(o, "outboundText") : out,
                        version >= 4 ? booleanValue(o, "inboundText") : in,
                        version >= 3 && booleanValue(o, "privateMessages"),
                        version >= 4 ? o.getInt("delayMinutes") : 0,
                        alreadyValidated);
        if (!region.equals(e.region) || !primary.equals(e.e164) || !members.equals(e.numbers))
            throw unreadableList();
        return e;
    }

    static List<Entry> decodeEntries(String raw) {
        return decodeEntries(raw, false);
    }

    private static List<Entry> decodeEntries(String raw, boolean alreadyValidated) {
        try {
            if (raw == null) return Collections.emptyList();
            if (raw.length() > MAX_STORED_LENGTH) throw unreadableList();
            JSONObject root = new JSONObject(raw);
            int v = root.getInt("version");
            if (v < 1 || v > SCHEMA_VERSION) throw unreadableList();
            JSONArray a = root.getJSONArray("entries");
            List<Entry> entries = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) entries.add(parse(a.getJSONObject(i), v, alreadyValidated));
            validate(entries);
            return Collections.unmodifiableList(entries);
        } catch (JSONException | IllegalArgumentException ex) {
            throw unreadableList();
        }
    }

    private static void validate(List<Entry> entries) {
        Set<String> all = new HashSet<>();
        for (Entry e : entries)
            for (String n : e.numbers)
                if (!all.add(n))
                    throw new IllegalArgumentException("That number already belongs to a rule.");
        if (all.size() > MAX_BLOCKED_NUMBERS)
            throw new IllegalArgumentException("You can protect up to 100 numbers.");
    }

    private static JSONObject json(Entry e) throws JSONException {
        return new JSONObject()
                .put("e164", e.e164)
                .put("numbers", new JSONArray(e.numbers))
                .put("label", e.label)
                .put("region", e.region)
                .put("outbound", e.outbound)
                .put("inbound", e.inbound)
                .put("outboundText", e.outboundText)
                .put("inboundText", e.inboundText)
                .put("privateMessages", e.privateMessages)
                .put("delayMinutes", e.delayMinutes);
    }

    static String encodeEntries(List<Entry> entries) {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : entries) arr.put(json(e));
            return new JSONObject().put("version", SCHEMA_VERSION).put("entries", arr).toString();
        } catch (JSONException ex) {
            throw unreadableList();
        }
    }

    private static final class State {
        final List<Entry> entries;
        final JSONObject pending;

        State(List<Entry> entries, JSONObject pending) {
            this.entries = new ArrayList<>(entries);
            this.pending = pending;
        }
    }

    private int boot() {
        return android.provider.Settings.Global.getInt(
                context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    // A changed wall clock cannot shorten the delay. Only count uptime we can verify.
    static long remaining(
            long budget, long savedUptime, int savedBoot, long uptime, int currentBoot) {
        long spent =
                savedBoot == currentBoot && currentBoot >= 0
                        ? Math.max(0, uptime - savedUptime)
                        : currentBoot >= 0 ? uptime : 0;
        return Math.max(0, budget - spent);
    }

    private State readState() {
        SharedPreferences prefs = preferences();
        try {
            String raw = prefs.getString(RULES_KEY, null);
            boolean verified = previouslyValidated(prefs, raw);
            State s =
                    new State(
                            decodeEntries(raw, verified),
                            new JSONObject(prefs.getString(PENDING, "{}")));
            boolean changed = prefs.contains(EVENT_KEY);
            long now = android.os.SystemClock.elapsedRealtime();
            if (s.pending.length() > 0) {
                int boot = boot();

                ArrayList<String> ids = new ArrayList<>();
                java.util.Iterator<?> keys = s.pending.keys();
                while (keys.hasNext()) ids.add((String) keys.next());
                for (String id : ids) {
                    JSONObject q = s.pending.getJSONObject(id);
                    Entry active = find(s.entries, id);
                    if (active == null || !active.e164.equals(id)) throw unreadableList();
                    long budget = q.getLong("remaining"), at = q.getLong("uptime");
                    int startBoot = q.getInt("boot");
                    if (budget <= 0
                            || budget > 86400000L
                            || at < 0
                            || startBoot < 0
                            || !q.has("target")) throw unreadableList();
                    if (boot < 0) continue;
                    long left = remaining(budget, at, startBoot, now, boot);
                    if (left == 0) {
                        int index = s.entries.indexOf(active);
                        if (q.isNull("target")) s.entries.remove(index);
                        else s.entries.set(index, parse(q.getJSONObject("target"), SCHEMA_VERSION, false));
                        s.pending.remove(id);
                        changed = true;
                    } else if (boot != startBoot || budget - left >= 60000) {
                        q.put("remaining", left).put("uptime", now).put("boot", boot);
                        changed = true;
                    }
                }
            }
            if (changed) write(s);
            else if (raw != null && !verified)
                prefs.edit().putString(VALIDATED_RULES, raw).apply();
            return s;
        } catch (JSONException | ClassCastException | IllegalArgumentException e) {
            throw unreadableList();
        }
    }

    private static boolean previouslyValidated(SharedPreferences prefs, String raw) {
        if (raw == null) return false;
        try {
            return raw.equals(prefs.getString(VALIDATED_RULES, null));
        } catch (ClassCastException invalidMarker) {
            return false;
        }
    }

    private void write(State s) {
        validate(s.entries);
        SharedPreferences prefs = preferences();
        String encoded = encodeEntries(s.entries);
        SharedPreferences.Editor edit =
                prefs.edit()
                        .putString(RULES_KEY, encoded)
                        .putString(VALIDATED_RULES, encoded)
                        .putString(PENDING, s.pending.toString())
                        .remove(EVENT_KEY);
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(SENDER_REPORT)
                    && find(s.entries, key.substring(SENDER_REPORT.length())) == null)
                edit.remove(key);
        }
        commit(edit);
    }

    enum SenderReport {
        UNKNOWN,
        AWAITING_BLOCK,
        AWAITING_UNBLOCK,
        REPORTED_BLOCKED,
        REPORTED_UNBLOCKED
    }

    SenderReport senderReport(String number) {
        String value = preferences().getString(SENDER_REPORT + number, "");
        try {
            return value.isEmpty() ? SenderReport.UNKNOWN : SenderReport.valueOf(value);
        } catch (IllegalArgumentException invalid) {
            return SenderReport.UNKNOWN;
        }
    }

    void changeSenderReport(Entry rule, String number, SenderReport expected, SenderReport next) {
        synchronized (MUTATION_LOCK) {
            Entry current = find(readState().entries, number);
            if (current == null
                    || !current.e164.equals(rule.e164)
                    || current.privateMessages != rule.privateMessages
                    || senderReport(number) != expected)
                throw new StoreException("The rule changed. Open it again.");
            SharedPreferences.Editor edit = preferences().edit();
            if (next == SenderReport.UNKNOWN) edit.remove(SENDER_REPORT + number);
            else edit.putString(SENDER_REPORT + number, next.name());
            commit(edit);
        }
    }

    java.util.Map<String, Long> pendingTimes() {
        synchronized (MUTATION_LOCK) {
            State s = readState();
            java.util.Map<String, Long> result = new java.util.HashMap<>();
            if (s.pending.length() == 0) return result;
            int boot = boot();
            long now = android.os.SystemClock.elapsedRealtime();
            java.util.Iterator<?> ids = s.pending.keys();
            while (ids.hasNext()) {
                String id = (String) ids.next();
                JSONObject q = s.pending.optJSONObject(id);
                result.put(
                        id,
                        Math.max(
                                1,
                                remaining(
                                        q.optLong("remaining"),
                                        q.optLong("uptime"),
                                        q.optInt("boot"),
                                        now,
                                        boot)));
            }
            return result;
        }
    }

    void cancelWait(String id) {
        synchronized (MUTATION_LOCK) {
            State s = readState();
            if (s.pending.remove(id) != null) write(s);
        }
    }

    void add(Entry rule) {
        synchronized (MUTATION_LOCK) {
            State s = readState();
            s.entries.add(rule);
            write(s);
        }
    }

    public void add(
            String label, String raw, String region, boolean out, boolean in, boolean priv) {
        add(
                new Entry(
                        label == null ? "" : label,
                        Collections.singletonList(raw),
                        region,
                        out,
                        in,
                        out,
                        in,
                        priv,
                        0));
    }

    /** All edits and deletions, including membership and delay changes, pass through this check. */
    boolean change(Entry expected, Entry next) {
        synchronized (MUTATION_LOCK) {
            State s = readState();
            Entry old = find(s.entries, expected.e164);
            try {
                if (old == null || !json(old).toString().equals(json(expected).toString()))
                    throw new StoreException("Rule changed. Reopen it and try again.");
                if (s.pending.has(old.e164))
                    throw new StoreException("Cancel the pending change before editing.");
                int index = s.entries.indexOf(old);
                if (old.mustWait(next)) {
                    int boot = boot();
                    if (boot < 0) throw new StoreException("Unable to start the delay.");
                    JSONObject q =
                            new JSONObject()
                                    .put("remaining", old.delayMinutes * 60000L)
                                    .put("uptime", android.os.SystemClock.elapsedRealtime())
                                    .put("boot", boot)
                                    .put("target", next == null ? JSONObject.NULL : json(next));
                    s.entries.set(index, old.duringWait(next));
                    s.pending.put(old.e164, q);
                    write(s);
                    return true;
                }
                if (next == null) s.entries.remove(index);
                else s.entries.set(index, next);
                write(s);
                return false;
            } catch (JSONException ex) {
                throw unreadableList();
            }
        }
    }

    public String getLastError() {
        try {
            String value = preferences().getString(ERROR_KEY, null);
            if (value != null && value.length() > 240) throw unreadableHistory();
            return value;
        } catch (ClassCastException exception) {
            throw unreadableHistory();
        }
    }

    /** Store only a short, non-sensitive application message, never an exception dump. */
    public void recordError(String message) {
        if (message == null || message.length() > 240) {
            throw new IllegalArgumentException("Use a short error message.");
        }
        commit(preferences().edit().putString(ERROR_KEY, message));
    }

    SharedPreferences observeRules(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        SharedPreferences prefs = preferences();
        prefs.registerOnSharedPreferenceChangeListener(listener);
        return prefs;
    }

    static boolean rulesChanged(String key) {
        return key == null || RULES_KEY.equals(key);
    }

    private SharedPreferences preferences() {
        UserManager userManager = context.getSystemService(UserManager.class);
        if (context.isDeviceProtectedStorage()
                || (userManager != null && !userManager.isUserUnlocked())) {
            throw new StoreException("Unlock your phone once after restarting to use Call Guard.");
        }
        try {
            return context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
        } catch (IllegalStateException exception) {
            throw new StoreException("The app's local storage is not available.");
        }
    }

    private static void commit(SharedPreferences.Editor editor) {
        if (!editor.commit()) {
            throw new StoreException("The change could not be saved. Try again.");
        }
    }

    private static boolean booleanValue(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Boolean)) throw new JSONException("Expected true or false");
        return (Boolean) value;
    }

    private static String stringValue(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof String)) throw new JSONException("Expected text");
        return (String) value;
    }

    private static StoreException unreadableList() {
        return new StoreException(
                "The saved number list could not be read. Blocking is unavailable.");
    }

    private static StoreException unreadableHistory() {
        return new StoreException("Call service status unavailable.");
    }
}
