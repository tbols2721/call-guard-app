package dev.joseph.callguard;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Telephony;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** Test APK only. Use with a new, disposable AOSP phone emulator. */
public final class DeviceChecks extends Instrumentation {
    private static final String PRIVATE = "+12025550101", FILTERED = "+12025550102";
    private static final String PIN = "735196";
    private static final String PERSON = "+12025550104", ALIAS = "+12025550105";
    private String phase;
    private String smsRun;
    private Context context;
    private MessageStore messages;
    private BlockStore rules;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args.getString("phase", "");
        smsRun = args.getString("smsRun", "");
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            require(
                    Build.FINGERPRINT.startsWith("Android/sdk_phone")
                            || Build.FINGERPRINT.startsWith("Android/sdk_gphone")
                            || Build.FINGERPRINT.startsWith("Android/sdk_x86")
                            || Build.FINGERPRINT.contains("/sdk_gphone"),
                    "Dedicated phone emulator required");
            context = getTargetContext();
            messages = MessageStore.get(context);
            rules = new BlockStore(context);
            switch (phase) {
                case "seed":
                    seed();
                    break;
                case "upgrade":
                    upgrade();
                    break;
                case "four-controls":
                    fourControls();
                    break;
                case "manual-sender-other-default":
                    manualSenderOtherDefault();
                    break;
                case "developer-session":
                    developerSession();
                    break;
                case "screenshot-toggle":
                    screenshotToggle();
                    break;
                case "roles":
                    roles();
                    break;
                case "mms-routing":
                    MmsRoutingChecks.run(context);
                    break;
                case "sms-storage":
                    smsStorage();
                    break;
                case "quarantine-release":
                    quarantineRelease();
                    break;
                case "dashboard-ui":
                    dashboardUi();
                    break;
                case "received":
                    received("CallGuard device " + (smsRun.isEmpty() ? "" : smsRun + " "));
                    break;
                case "outbound":
                case "inbound":
                    AttemptLog.Kind kind =
                            "outbound".equals(phase)
                                    ? AttemptLog.Kind.OUT_CALL
                                    : AttemptLog.Kind.IN_CALL;
                    java.util.List<AttemptLog.Event> events = new AttemptLog(context).events();
                    require(
                            !events.isEmpty() && events.get(0).kind == kind,
                            "Expected blocked " + phase + " call");
                    break;
                case "clear-fixture-log":
                    AttemptLog currentLog = new AttemptLog(context);
                    require(currentLog.days() != 0, "Fixture log must be enabled");
                    currentLog.clear();
                    require(currentLog.events().isEmpty(), "Require a fresh blocked event");
                    break;
                case "enable-fixture-log":
                    AttemptLog log = new AttemptLog(context);
                    require(log.days() == 0 && log.events().isEmpty(), "Logging defaults off");
                    log.configure(1);
                    break;
                case "lockscreen-probe":
                    lockscreenProbe();
                    break;
                case "group-setup":
                    BlockStore.Entry group =
                            new BlockStore.Entry(
                                    "Private fixture group",
                                    Arrays.asList(PERSON, ALIAS),
                                    "US",
                                    true,
                                    false,
                                    true,
                                    true,
                                    true,
                                    30);
                    rules.add(group);
                    require(rules.change(group, null), "Deletion starts the delay");
                    break;
                case "group-pending":
                    BlockStore.Entry active = BlockStore.find(rules.load(), ALIAS);
                    require(
                            active != null
                                    && active.privateMessages
                                    && active.numbers.contains(PERSON),
                            "Private group retained");
                    Long left = rules.pendingTimes().get(PERSON);
                    require(
                            left != null && left > 0 && left <= 1800000L,
                            "Persisted remaining delay");
                    require(
                            BlockStore.blocks(rules.load(), ALIAS, BlockStore.Direction.OUTBOUND),
                            "Alias still blocked");
                    require(
                            !BlockStore.blocks(rules.load(), ALIAS, BlockStore.Direction.INBOUND),
                            "Incoming calls allowed");
                    break;
                case "alias-sms":
                    boolean filtered = false;
                    for (MessageStore.Item row : messages.page(0)) {
                        if ("CallGuard group 040".equals(row.data.optString("body"))
                                && ALIAS.equals(row.data.optString("address"))
                                && "BLOCKED".equals(row.data.optString("section"))
                                && row.publicUri == null) filtered = true;
                    }
                    require(filtered, "Incoming alias SMS filtered");
                    break;
                case "alias-blocked-send":
                    blockedSend(ALIAS);
                    require(
                            new AttemptLog(context).events().get(0).kind
                                    == AttemptLog.Kind.OUT_TEXT,
                            "Recorded rejected alias text");
                    break;
                case "log-disable":
                    new AttemptLog(context).configure(0);
                    require(
                            new AttemptLog(context).events().isEmpty(),
                            "Turning log off erased it");
                    break;
                case "blocked-send":
                    blockedSend(FILTERED);
                    break;
                case "private-send":
                    privateSend();
                    break;
                default:
                    throw new IllegalArgumentException("Unknown test phase");
            }
            result.putString("result", "PASS " + phase);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("failure", android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void require(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }

    private void seed() throws Exception {
        PinStore pin = new PinStore(context);
        require(
                !pin.configured() && rules.load().isEmpty() && messages.page(0).isEmpty(),
                "Seed requires an unused app installation");
        require(pin.authenticate(PIN.toCharArray(), true), "Enroll fixture PIN");
        rules.add("Private fixture", PRIVATE, "US", false, false, true);
        rules.add("Blocked fixture", FILTERED, "US", true, true, false);
        require(
                messages.add(
                        "upgrade-fixture",
                        1,
                        MessageStore.payload(PRIVATE, "Stored before update", "PRIVATE", false, -1),
                        "Received",
                        0),
                "Create prior-version encrypted row");
    }

    private void upgrade() throws Exception {
        require(new PinStore(context).authenticate(PIN.toCharArray(), false), "Retain PIN");
        require(rules.load().size() == 2 && rules.load().get(0).privateMessages, "Retain rules");
        require(
                "Stored before update"
                        .equals(messages.one("upgrade-fixture").data.getString("body")),
                "Read prior-version ciphertext");
        byte[] clear = "Android Keystore test".getBytes(StandardCharsets.UTF_8);
        byte[] one = MessageStore.seal("a", clear), two = MessageStore.seal("a", clear);
        require(
                !Arrays.equals(one, two) && Arrays.equals(clear, MessageStore.unseal("a", one)),
                "Random nonce and authenticated round trip");
        try {
            MessageStore.unseal("b", one);
            throw new AssertionError("Wrong row identity accepted");
        } catch (IllegalStateException expected) {
            /* GCM rejected the mismatched row identity. */
        }
    }

    private void roles() {
        RoleManager manager = context.getSystemService(RoleManager.class);
        for (String role :
                new String[] {
                    RoleManager.ROLE_CALL_REDIRECTION,
                    RoleManager.ROLE_CALL_SCREENING,
                    RoleManager.ROLE_SMS
                }) require(manager.isRoleHeld(role), "Missing Android role " + role);
    }

    // Exercise Android's actual PDU decoder and provider independently of the emulator modem.
    private void smsStorage() throws Exception {
        String[] numbers = {PRIVATE, FILTERED, "+12025550103"};
        String[] folders = {"PRIVATE", "BLOCKED", "SHARED"};
        for (int i = 0; i < numbers.length; i++) {
            Intent fixture = fixtureSms(numbers[i], "CallGuard fixture " + folders[i]);
            SmsTransport.receive(context, fixture);
            SmsTransport.receive(context, fixture);
        }
        received("CallGuard fixture ");
    }

    private static Intent fixtureSms(String number, String content) throws Exception {
        byte[] body = content.getBytes(StandardCharsets.UTF_16BE);
        java.io.ByteArrayOutputStream pdu = new java.io.ByteArrayOutputStream();
        pdu.write(0); // No service-centre address.
        pdu.write(4); // SMS-DELIVER.
        String digits = number.substring(1);
        pdu.write(digits.length());
        pdu.write(0x91); // International address.
        for (int n = 0; n < digits.length(); n += 2) {
            int lo = digits.charAt(n) - '0';
            int hi = n + 1 < digits.length() ? digits.charAt(n + 1) - '0' : 15;
            pdu.write(lo | (hi << 4));
        }
        pdu.write(0); // Ordinary SMS protocol.
        pdu.write(8); // UCS-2.
        pdu.write(new byte[] {0x62, 0x11, 0x52, 0x21, 0, 0, 0}); // Fixed synthetic timestamp.
        pdu.write(body.length);
        pdu.write(body);
        Intent fixture = new Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION);
        fixture.putExtra("format", "3gpp");
        fixture.putExtra("pdus", new Object[] {pdu.toByteArray()});
        return fixture;
    }

    private void quarantineRelease() throws Exception {
        // Stand-alone acceptance phase for a clean disposable emulator, never a user phone.
        PinStore pinStore = new PinStore(context);
        require(!pinStore.configured() && rules.load().isEmpty() && messages.page(0).isEmpty(),
                "Use a fresh private test installation");
        require(SmsTransport.isDefault(context), "Assign the SMS role to the test app");
        require(pinStore.authenticate(PIN.toCharArray(), true), "Enroll fixture PIN");
        rules.add("Quarantine fixture", FILTERED, "US", true, true, false);
        // Even an owner who turns off repeated prompts must enter a fresh PIN for release.
        require(context.getSharedPreferences("screen_capture", Context.MODE_PRIVATE)
                        .edit().putBoolean("repeat_pin", false).commit(), "Use session mode");

        String body = "Synthetic quarantine recovery";
        Intent fixture = fixtureSms(FILTERED, body);
        String id = SmsTransport.fingerprint(fixture, "sms");
        SmsTransport.receive(context, fixture);
        SmsTransport.receive(context, fixture);
        MessageStore.Item original = messages.one(id);
        require(original != null && "BLOCKED".equals(original.data.optString("section"))
                        && original.publicUri == null, "Actual blocked SMS retained locally");
        require(sharedCopies(body) == 0, "No Android provider copy before recovery");
        MessagesActivity inbox = (MessagesActivity) startActivitySync(
                new Intent(context, MessagesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            pin("Unlock");
            awaitUi(inbox::ownerPresent, "Unlock fixture inbox");
            click("Filtered messages");
            String caption = "From " + FILTERED + " · "
                    + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(original.time));
            click(caption);
            awaitUi(() -> current(TextView.class, body, false) != null, "Read retained message");
            click("Keep this SMS in Private history");
            awaitUi(() -> current(EditText.class, "App PIN", true) != null,
                    "Release requires a new PIN even in session mode");
            click("Cancel");
            awaitUi(() -> current(EditText.class, "App PIN", true) == null,
                    "Cancel closes PIN prompt");
            require("BLOCKED".equals(messages.one(id).data.optString("section")),
                    "Canceled confirmation leaves message filtered");
            click("Keep this SMS in Private history");
            pin("Confirm");
            awaitUi(() -> current(TextView.class, "Private · Received", false) != null,
                    "Release opens Private history");
            awaitUi(() -> current(TextView.class, body, false) != null
                            && current(TextView.class, "Keep this SMS in Private history", false) == null,
                    "Released text is unchanged and no repeat release action appears");
            MessageStore.Item released = messages.one(id);
            org.json.JSONObject expected = new org.json.JSONObject(original.data.toString());
            expected.put("section", "PRIVATE");
            require(original.id.equals(released.id) && original.time == released.time
                            && original.state.equals(released.state)
                            && expected.toString().equals(released.data.toString())
                            && released.publicUri == null,
                    "Only encrypted folder changes; identity, timestamp and content remain");
            BlockStore.Entry active = BlockStore.find(rules.load(), FILTERED);
            require(active != null && active.inboundText && active.outboundText
                            && active.inbound && active.outbound && !active.privateMessages,
                    "All rule controls unchanged");
            require(!messages.keepFilteredSmsPrivately(id), "Already-released row is not eligible");
            require(!messages.keepFilteredSmsPrivately("missing-fixture"), "Missing row is not eligible");
        } finally {
            runOnMainSync(inbox::finish);
        }
        // Retries must not publish a previously filtered/recovered message, even
        // after a later, separate inbound unblock makes the current route SHARED.
        SmsTransport.receive(context, fixture);
        BlockStore.Entry active = BlockStore.find(rules.load(), FILTERED);
        rules.change(active, active.withBlock(BlockStore.BlockControl.INBOUND_TEXTS, false));
        SmsTransport.receive(context, fixture);
        MessageStore.Item released = messages.one(id);
        require(released != null && "PRIVATE".equals(released.data.optString("section"))
                        && released.publicUri == null && sharedCopies(body) == 0,
                "Retry after explicit unblock remains private");
        int count = 0;
        for (MessageStore.Item row : messages.page(0))
            if (body.equals(row.data.optString("body"))) count++;
        require(count == 1, "Release and retry do not duplicate message");
        require(BlockStore.find(rules.load(), FILTERED).outboundText,
                "Separate inbound unblock did not weaken outgoing text block");

        // Ineligible rows remain exactly as stored.
        String mmsId = "remaining-mms";
        messages.add(mmsId, 2, MessageStore.payload(FILTERED, "MMS notice", "BLOCKED", false, -1)
                        .put("mms", true), "Filtered MMS notice", 0);
        String sharedId = "already-public";
        messages.add(sharedId, 3, MessageStore.payload(FILTERED, "Synthetic shared", "BLOCKED", false, -1),
                "Received", 0);
        messages.publicUri(sharedId, "content://sms/999999"); // Synthetic local test metadata only.
        require(!messages.keepFilteredSmsPrivately(mmsId)
                        && "BLOCKED".equals(messages.one(mmsId).data.optString("section")),
                "Undownloaded MMS cannot be released");
        require(!messages.keepFilteredSmsPrivately(sharedId)
                        && "BLOCKED".equals(messages.one(sharedId).data.optString("section")),
                "Existing shared URI prevents release");
        require(sharedCopies(body) == 0, "No shared provider copy after recovery");
    }

    private int sharedCopies(String body) {
        try (Cursor rows = context.getContentResolver().query(
                Telephony.Sms.CONTENT_URI, new String[] {"_id"}, "body=?",
                new String[] {body}, null)) {
            require(rows != null, "SMS provider query succeeded");
            return rows.getCount();
        }
    }

    private void received(String prefix) throws Exception {
        String[] folders = {"PRIVATE", "BLOCKED", "SHARED"};
        for (String folder : folders) {
            String body = prefix + folder;
            MessageStore.Item found = null;
            int copies = 0;
            for (MessageStore.Item row : messages.page(0))
                if (body.equals(row.data.optString("body"))) {
                    found = row;
                    copies++;
                }
            require(
                    copies == 1 && found != null && folder.equals(found.data.getString("section")),
                    "Incoming SMS route " + folder);
            try (Cursor rows =
                    context.getContentResolver()
                            .query(
                                    Telephony.Sms.CONTENT_URI,
                                    new String[] {"_id"},
                                    "body=?",
                                    new String[] {body},
                                    null)) {
                require(
                        rows != null && rows.getCount() == ("SHARED".equals(folder) ? 1 : 0),
                        "Shared SMS provider copies for " + folder);
            }
        }
    }

    private View find(View v, Class<?> type, String value, boolean hint) {
        if (type.isInstance(v) && v instanceof TextView) {
            TextView t = (TextView) v;
            if (value.equals(String.valueOf(hint ? t.getHint() : t.getText()))) return t;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int n = 0; n < g.getChildCount(); n++) {
                View child = find(g.getChildAt(n), type, value, hint);
                if (child != null) return child;
            }
        }
        return null;
    }

    private View current(Class<?> type, String label, boolean hint) {
        java.util.List<View> roots = WindowInspector.getGlobalWindowViews();
        for (int i = roots.size() - 1; i >= 0; i--) {
            View v = find(roots.get(i), type, label, hint);
            if (v != null && v.isShown()) return v;
        }
        return null;
    }

    private void awaitUi(BooleanSupplier check, String description) {
        long limit = SystemClock.elapsedRealtime() + 60000;
        boolean[] done = {false};
        while (!done[0] && SystemClock.elapsedRealtime() < limit) {
            runOnMainSync(() -> done[0] = check.getAsBoolean());
            if (!done[0]) SystemClock.sleep(150);
        }
        require(done[0], description);
    }

    private void click(String button) {
        awaitUi(
                () -> {
                    View v = current(TextView.class, button, false);
                    return v != null && v.isEnabled() && v.performClick();
                },
                "Press " + button);
    }

    private void pin(String button) {
        pin(button, "Find PIN prompt");
    }

    private void pin(String button, String stage) {
        awaitUi(
                () -> {
                    EditText input = (EditText) current(EditText.class, "App PIN", true);
                    if (input == null) return false;
                    input.setText(PIN);
                    return true;
                },
                stage);
        click(button);
    }

    /** Explore app-only access without adding a lock-screen entry to the installed preview. */
    @Override
    public void callActivityOnCreate(Activity activity, Bundle state) {
        if ("lockscreen-probe".equals(phase) && activity instanceof MessagesActivity) {
            activity.setShowWhenLocked(true);
        }
        super.callActivityOnCreate(activity, state);
    }

    /** Run after seed on the prior build and an in-place update. */
    private void fourControls() {
        MainActivity home =
                (MainActivity)
                        startActivitySync(
                                new Intent(context, MainActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        pin("Unlock");
        awaitUi(home::ownerPresent, "Open home");
        click("Rule controls");
        for (BlockStore.BlockControl control : BlockStore.BlockControl.values()) {
            awaitUi(
                    () -> checked(control.label()),
                    "Retain prior rule setting for " + control.description);
        }
        runOnMainSync(home::onUserInteraction);
        click("Block outbound texts");
        pin("Confirm");
        awaitUi(() -> !rules.load().get(1).outboundText, "Save text setting");
        BlockStore.Entry saved = rules.load().get(1);
        require(
                saved.outbound && saved.inbound && saved.inboundText,
                "Keep three other channels blocked");
        click("Edit rule");
        awaitUi(() -> current(EditText.class, "Phone number", true) != null, "Open editor");
        awaitUi(
                () ->
                        !checked("Block outbound texts")
                                && checked("Block outbound calls")
                                && checked("Block inbound calls")
                                && checked("Block inbound texts"),
                "Restore mixed settings in editor");
        runOnMainSync(home::finish);
    }

    private boolean checked(String label) {
        android.widget.Switch toggle =
                (android.widget.Switch) current(android.widget.Switch.class, label, false);
        require(toggle != null, "Find visible switch " + label);
        return toggle.isChecked();
    }

    private void manualSenderOtherDefault() {
        require(
                !GoogleSenderControls.PACKAGE.equals(Telephony.Sms.getDefaultSmsPackage(context)),
                "Use a separate AOSP SMS default");
        MainActivity home =
                (MainActivity)
                        startActivitySync(
                                new Intent(context, MainActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        pin("Unlock");
        awaitUi(home::ownerPresent, "Open saved rule");
        click("Rule controls");
        runOnMainSync(home::onUserInteraction);
        click("Block sender in Google Messages");
        awaitUi(
                () -> current(TextView.class, "Google Messages is not the default", false) != null,
                "Show default SMS requirement");
        click("Done");
        require(
                rules.senderReport(FILTERED) == BlockStore.SenderReport.UNKNOWN,
                "No external block claimed");
        require(
                BlockStore.blocks(rules.load(), FILTERED, BlockStore.Direction.OUTBOUND),
                "Keep the original outbound call rule");
        runOnMainSync(home::finish);
    }

    private void developerSession() {
        MainActivity home =
                (MainActivity)
                        startActivitySync(
                                new Intent(context, MainActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        pin("Unlock");
        awaitUi(home::ownerPresent, "Open home");
        runOnMainSync(home::onUserInteraction);
        click("Security settings");
        click("Require PIN for each action");
        pin("Confirm");
        awaitUi(() -> !home.repeatPin(), "Session mode");
        click("Back to rules");
        click("Call Guard message history");
        click("Private messages");
        awaitUi(
                () -> current(TextView.class, "Ordinary messages", false) != null,
                "Open private folder without another PIN");
        click("Back to rules");
        click("Private rules");
        awaitUi(
                () -> current(TextView.class, "Back to ordinary rules", false) != null,
                "Open private rules without another PIN");
        click("Lock now");
        awaitUi(
                () -> !home.ownerPresent() && current(EditText.class, "App PIN", true) != null,
                "Always lock on explicit exit");
        runOnMainSync(home::finish);
    }

    /** Follow the fresh quarantine fixture only, then leave a synthetic ordinary dashboard for QA capture. */
    private void dashboardUi() {
        require(new PinStore(context).configured(), "Run after the synthetic quarantine fixture");
        require(rules.load().size() == 1, "Use only the synthetic quarantine rule");
        BlockStore.Entry before = rules.load().get(0);
        MainActivity home = (MainActivity) startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        pin("Unlock", "Dashboard: legacy protected entry PIN prompt");
        awaitUi(() -> home.ownerPresent()
                && current(EditText.class, "App PIN", true) == null,
                "Legacy protected session opens");
        require(!home.isStandardMode(), "No silent downgrade from legacy protected mode");
        click("Security settings");
        click("Use ordinary mode");
        pin("Confirm", "Dashboard: authenticate protected-to-ordinary mode change");
        awaitUi(() -> home.isStandardMode() && home.ownerPresent()
                && current(EditText.class, "App PIN", true) == null, "Explicit ordinary mode");
        awaitUi(() -> current(TextView.class, "Your rules", false) != null, "Show ordinary rules");
        require(current(TextView.class, "Manage Android setup", false) != null,
                "Compact Android setup disclosure is visible");
        require(current(TextView.class, "Change default SMS app", false) == null,
                "Secondary default SMS action is not in collapsed dashboard");
        click("Manage Android setup");
        awaitUi(() -> current(TextView.class, "Change default SMS app", false) != null,
                "Default SMS action remains available in explicit setup");
        click("Hide Android setup");
        awaitUi(() -> current(TextView.class, "Change default SMS app", false) == null,
                "Collapse setup without changing carrier role");
        require(SmsTransport.isDefault(context), "Disclosure does not change the SMS role");
        awaitUi(() -> {
            View add = current(TextView.class, "Add number", false);
            if (add == null) return false;
            android.graphics.Rect bounds = new android.graphics.Rect();
            int min = Math.round(48 * home.getResources().getDisplayMetrics().density);
            return add.getGlobalVisibleRect(bounds) && bounds.height() >= min
                    && bounds.width() >= min;
        }, "Compact default dashboard exposes an actual visible 48dp Add number action");
        require(current(android.widget.Switch.class, "Block outbound calls", false) == null,
                "Rule controls collapsed by default");
        click("Rule controls");
        for (BlockStore.BlockControl control : BlockStore.BlockControl.values()) {
            require(checked(control.label()) == before.isBlocked(control),
                    "Preserve effective " + control.description);
        }
        click("Hide rule controls");
        runOnMainSync(() -> ((EditText) current(EditText.class, "Search rules", true))
                .setText("nonmatching-synthetic-query"));
        awaitUi(() -> current(TextView.class, "No matching rules.", false) != null, "Search filters locally");
        runOnMainSync(() -> ((EditText) current(EditText.class, "Search rules", true)).setText(""));
        awaitUi(() -> current(TextView.class, "Rule controls", false) != null, "Search restores rules");
        click("Private rules");
        awaitUi(() -> current(EditText.class, "App PIN", true) != null, "Private rules still require PIN");
        click("Cancel");
        awaitUi(() -> current(EditText.class, "App PIN", true) == null,
                "Dashboard: cancel closes actual private PIN dialog");
        waitForIdleSync();
        awaitUi(() -> home.ownerPresent()
                && current(TextView.class, "Your rules", false) != null
                && current(TextView.class, "Add private rule", false) == null,
                "Dashboard: cancel preserves ordinary rules, not private rules");
        click("Security settings");
        pin("Confirm", "Dashboard: fresh security settings PIN after private cancellation");
        awaitUi(() -> current(EditText.class, "App PIN", true) == null
                && current(TextView.class, "Protect every session", false) != null,
                "Dashboard: authenticated ordinary-mode security screen");
        click("Protect every session");
        pin("Confirm", "Dashboard: authenticate ordinary-to-protected mode change");
        awaitUi(() -> !home.isStandardMode() && !home.ownerPresent()
                && current(EditText.class, "App PIN", true) != null, "Protected mode immediate re-lock");
        pin("Unlock", "Dashboard: retained PIN prompt after protected-mode lock");
        awaitUi(() -> home.ownerPresent()
                && current(EditText.class, "App PIN", true) == null,
                "Retained PIN can unlock protected mode");
        require(!home.repeatPin(), "Retain previous single-session preference");
        click("Security settings");
        click("Use ordinary mode");
        pin("Confirm", "Dashboard: authenticate second protected-to-ordinary change");
        awaitUi(() -> home.isStandardMode() && home.ownerPresent()
                && current(EditText.class, "App PIN", true) == null,
                "Choose ordinary mode again for isolated screenshot");
        click("Security settings");
        pin("Confirm", "Dashboard: fresh security PIN before screenshot setting");
        awaitUi(() -> current(EditText.class, "App PIN", true) == null
                && current(TextView.class, "Allow screenshots for testing", false) != null,
                "Dashboard: authenticated screenshot settings screen");
        click("Allow screenshots for testing");
        pin("Confirm", "Dashboard: separately authenticate synthetic screenshot setting");
        awaitUi(() -> home.screenshotsAllowed()
                && current(EditText.class, "App PIN", true) == null,
                "Explicit synthetic screenshot consent");
        click("Back to rules");
        awaitUi(() -> current(TextView.class, "Your rules", false) != null, "Dashboard ready");
        verifyCapture(true);
        require(rules.load().size() == 1 && rules.load().get(0).numbers.equals(before.numbers),
                "No rule or number changed by navigation");
        for (BlockStore.BlockControl control : BlockStore.BlockControl.values())
            require(rules.load().get(0).isBlocked(control) == before.isBlocked(control),
                    "Keep every effective setting");
        // CI next launches this disposable test package and captures only its
        // synthetic dashboard. Production screenshot settings still require PIN.
        runOnMainSync(home::finish);
    }

    private void screenshotToggle() {
        // This test runs only on the disposable fixture. Start from an absent preference.
        require(
                context.getSharedPreferences("screen_capture", Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit(),
                "Initialize screenshot test");
        MainActivity home =
                (MainActivity)
                        startActivitySync(
                                new Intent(context, MainActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        pin("Unlock");
        awaitUi(home::ownerPresent, "Open home");
        click("Security settings");
        require(!home.screenshotsAllowed(), "Begin with screenshots blocked");
        verifyCapture(false);
        // performClick() bypasses the touch dispatch that normally resets the idle timer.
        runOnMainSync(home::onUserInteraction);
        click("Allow screenshots for testing");
        pin("Confirm");
        awaitUi(home::screenshotsAllowed, "Enable screenshots");
        verifyCapture(true);
        // performClick() bypasses the touch dispatch that normally resets the idle timer.
        runOnMainSync(home::onUserInteraction);
        click("Allow screenshots for testing");
        awaitUi(() -> current(EditText.class, "App PIN", true) != null, "PIN covers the screen");
        verifyCapture(false);
        runOnMainSync(home::onUserInteraction);
        pin("Confirm");
        awaitUi(() -> !home.screenshotsAllowed(), "Disable screenshots");
        verifyCapture(false);
    }

    private void verifyCapture(boolean expectVisible) {
        // Use the system compositor on the dedicated emulator. Ignore the system bars
        // and keyboard, and wait for dialog / activity transitions to settle.
        waitForIdleSync();
        SystemClock.sleep(650);
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        boolean visible = false;
        if (screenshot != null) {
            android.graphics.Bitmap pixels =
                    screenshot.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
            int count = 0;
            for (int y = pixels.getHeight() / 6; y < pixels.getHeight() / 2; y += 4)
                for (int x = pixels.getWidth() / 5; x < 4 * pixels.getWidth() / 5; x += 4)
                    if ((pixels.getPixel(x, y) & 0xffffff) != 0) count++;
            visible = count > 12;
            pixels.recycle();
            screenshot.recycle();
        }
        require(
                expectVisible == visible,
                expectVisible
                        ? "Unlocked content missing from screenshot"
                        : "Protected app content appeared in screenshot");
    }

    private void lockscreenProbe() {
        android.app.KeyguardManager keyguard =
                context.getSystemService(android.app.KeyguardManager.class);
        require(
                keyguard.isDeviceSecure() && keyguard.isDeviceLocked(),
                "Begin with an awake, securely locked test emulator");
        Intent i =
                new Intent(context, MessagesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity = startActivitySync(i);
        awaitUi(
                () -> current(EditText.class, "App PIN", true) != null,
                "Show app PIN over keyguard");
        require(keyguard.isDeviceLocked(), "System stays locked at app PIN");
        pin("Unlock");
        awaitUi(
                () -> current(TextView.class, "Ordinary messages", false) != null,
                "Open inbox with app PIN");
        require(keyguard.isDeviceLocked(), "Device stays locked inside the app");
        runOnMainSync(activity::finishAndRemoveTask);
        waitForIdleSync();
        require(keyguard.isDeviceLocked(), "Device stays locked after leaving app");
        android.content.SharedPreferences access = context.getSharedPreferences("screen_capture", Context.MODE_PRIVATE);
        require(access.edit().putString(AccessPolicy.PREF, "standard").commit(), "Select synthetic ordinary mode");
        Activity ordinary = startActivitySync(i);
        awaitUi(() -> current(TextView.class, "Unlock your phone first", false) != null,
                "Ordinary mode refuses to open over a securely locked device");
        require(!((MessagesActivity) ordinary).ownerPresent(), "No ordinary content while device locked");
        require(keyguard.isDeviceLocked(), "Ordinary mode never dismisses keyguard");
        runOnMainSync(ordinary::finishAndRemoveTask);
        waitForIdleSync();
        require(access.edit().remove(AccessPolicy.PREF).commit(), "Restore fixture legacy mode");

    }

    private void blockedSend(String recipient) {
        String body = "CallGuard rejected outbound fixture";
        Intent launch =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + recipient))
                        .setClass(context, MessagesActivity.class)
                        .putExtra("sms_body", body)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySync(launch);
        pin("Unlock");
        click("Send");
        awaitUi(
                () ->
                        current(
                                        TextView.class,
                                        "Outbound blocked. No recipients were contacted.",
                                        false)
                                != null,
                "Explain the outbound block in the composer");
        for (MessageStore.Item row : messages.page(0)) {
            require(
                    !body.equals(row.data.optString("body")),
                    "Blocked send created an outgoing row");
        }
        try (Cursor rows =
                context.getContentResolver()
                        .query(
                                Telephony.Sms.CONTENT_URI,
                                new String[] {"_id"},
                                "body=?",
                                new String[] {body},
                                null)) {
            require(
                    rows != null && rows.getCount() == 0,
                    "Blocked send entered Android SMS storage");
        }
    }

    private void privateSend() {
        String body = "CallGuard simulated private send";
        Intent launch =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + PRIVATE))
                        .setClass(context, MessagesActivity.class)
                        .putExtra("sms_body", body)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySync(launch);
        pin("Unlock");
        click("Send");
        pin("Confirm");
        awaitUi(
                () ->
                        current(TextView.class, "Ordinary messages", false) != null
                                && current(TextView.class, "Compose", false) != null,
                "Return to ordinary inbox");
        boolean submitted = false;
        for (MessageStore.Item row : messages.page(0)) {
            if (body.equals(row.data.optString("body"))
                    && row.data.optBoolean("outgoing")
                    && "PRIVATE".equals(row.data.optString("section"))
                    && row.publicUri == null) submitted = true;
        }
        require(submitted, "Encrypted outgoing private history");
        click("Private messages");
        awaitUi(
                () -> current(EditText.class, "App PIN", true) != null,
                "Separate protected-folder challenge");
    }
}
