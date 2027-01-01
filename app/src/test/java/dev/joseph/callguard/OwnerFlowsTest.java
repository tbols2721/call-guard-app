package dev.joseph.callguard;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;

import java.time.Duration;
import java.util.function.BooleanSupplier;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class OwnerFlowsTest {
    private static final String PIN = "703915";
    private static final String NUMBER = "+14055550123";
    private final Context context = RuntimeEnvironment.getApplication();

    @Before
    public void grantManifestPermission() {
        shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.HIDE_OVERLAY_WINDOWS);
    }

    private static <T extends View> T find(
            View root, Class<T> type, java.util.function.Predicate<T> match) {
        if (type.isInstance(root) && match.test(type.cast(root))) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int n = 0; n < group.getChildCount(); n++) {
                T found = find(group.getChildAt(n), type, match);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView label(Window w, String wanted) {
        return find(w.getDecorView(), TextView.class, v -> wanted.contentEquals(v.getText()));
    }

    private static EditText field(Window w, String hint) {
        EditText edit =
                find(
                        w.getDecorView(),
                        EditText.class,
                        v -> hint.contentEquals(v.getHint() == null ? "" : v.getHint()));
        assertNotNull(hint, edit);
        return edit;
    }

    private static void press(Window win, String text) {
        TextView view = label(win, text);
        assertNotNull(text, view);
        assertTrue(text, view.performClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void openRuleControls(MainActivity a) {
        press(a.getWindow(), "Rule controls");
        assertNotNull(label(a.getWindow(), "Hide rule controls"));
    }

    private static void until(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(15);
        }
        assertTrue("Timed out waiting for UI state", condition.getAsBoolean());
    }

    private static AlertDialog dialog() {
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    private static void submitPin(String pin) {
        AlertDialog d = dialog();
        assertTrue(d.isShowing());
        field(d.getWindow(), "App PIN").setText(pin);
        d.getButton(-1).performClick();
    }

    private MainActivity home() throws Exception {
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        submitPin(PIN);
        until(a::ownerPresent);
        return a;
    }

    @Test
    public void releaseHistoryRespectsProtectedEntryAndBack() throws Exception {
        MainActivity a = home();
        assertFalse(a.isStandardMode());
        press(a.getWindow(), "What's new");
        assertNotNull(label(a.getWindow(), "Release history"));
        assertNotNull(label(a.getWindow(), ReleaseHistory.TEXT));
        assertTrue(ReleaseHistory.TEXT.contains("Version " + ReleaseHistory.VERSION));
        press(a.getWindow(), "Back to rules");
        assertNotNull(label(a.getWindow(), "Add number"));
        assertNull(label(a.getWindow(), ReleaseHistory.TEXT));
        press(a.getWindow(), "What's new");
        press(a.getWindow(), "Lock now");
        assertFalse(a.ownerPresent());
        assertNull(label(a.getWindow(), ReleaseHistory.TEXT));
        assertNull(label(a.getWindow(), "What's new"));
    }

    @Test
    public void enrollmentRequiresTwoMatchingEntriesAndLocksImmediately() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertFalse(a.ownerPresent());
        assertNull(label(a.getWindow(), "Add number"));
        press(a.getWindow(), "Protect every session");
        AlertDialog d = dialog();
        Window w = d.getWindow();
        assertTrue(
                (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)
                        != 0);
        assertTrue((w.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
        assertTrue(w.getDecorView().getFilterTouchesWhenObscured());
        EditText first = field(w, "New app PIN, 6–12 digits"),
                second = field(w, "Confirm new app PIN");
        first.setText(PIN);
        second.setText("999999");
        d.getButton(-1).performClick();
        assertNotNull(second.getError());
        assertFalse(new PinStore(context).configured());
        second.setText(PIN);
        d.getButton(-1).performClick();
        until(a::ownerPresent);
        press(a.getWindow(), "Lock now");
        assertFalse(a.ownerPresent());
        assertNull(label(a.getWindow(), "Add number"));
    }

    @Test
    public void invalidNumbersStayInTheEditorBeforeConfirmation() throws Exception {
        MainActivity a = home();
        press(a.getWindow(), "Add number");
        AlertDialog editor = dialog();
        field(editor.getWindow(), "Phone number").setText("12");
        editor.getButton(-1).performClick();
        assertSame(editor, dialog());
        assertNotNull(field(editor.getWindow(), "Phone number").getError());
        assertTrue(new BlockStore(context).load().isEmpty());
    }

    @Test
    public void ruleChangeSurvivesOnlySuccessfulFreshConfirmation() throws Exception {
        new BlockStore(context).add("Example", NUMBER, "US", true, false, false);
        MainActivity a = home();
        openRuleControls(a);
        press(a.getWindow(), "Block outbound calls");
        assertTrue(shadowOf(dialog()).getTitle().toString().contains(NUMBER));
        submitPin("111111");
        until(() -> field(dialog().getWindow(), "App PIN").getError() != null);
        assertTrue(new BlockStore(context).load().get(0).outbound);
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(new BlockStore(context).load().get(0).outbound);
        press(a.getWindow(), "Block outbound calls");
        submitPin(PIN);
        until(() -> !new BlockStore(context).load().get(0).outbound);
        assertFalse(new BlockStore(context).load().get(0).privateMessages);
        assertTrue(new BlockStore(context).load().get(0).outboundText);
    }

    @Test
    public void ruleCardChangesEachChannelIndependently() throws Exception {
        BlockStore store = new BlockStore(context);
        store.add("Example", NUMBER, "US", false, false, false);
        MainActivity a = home();
        openRuleControls(a);
        String[] labels = {
            "Block outbound texts",
            "Block outbound calls",
            "Block inbound calls",
            "Block inbound texts"
        };
        for (int step = 0; step < labels.length; step++) {
            press(a.getWindow(), labels[step]);
            assertTrue(shadowOf(dialog()).getTitle().toString().contains(labels[step]));
            submitPin(PIN);
            final int changed = step;
            until(() -> ((Switch) label(a.getWindow(), labels[changed])).isChecked());
            for (int n = 0; n < labels.length; n++) {
                assertEquals(n <= step, ((Switch) label(a.getWindow(), labels[n])).isChecked());
            }
            java.util.List<BlockStore.Entry> rules = store.load();
            assertEquals(
                    step >= 1, BlockStore.blocks(rules, NUMBER, BlockStore.Direction.OUTBOUND));
            assertEquals(step >= 2, BlockStore.blocks(rules, NUMBER, BlockStore.Direction.INBOUND));
            assertEquals(
                    TextPolicy.Route.BLOCKED,
                    TextPolicy.decide(rules, NUMBER, BlockStore.Direction.OUTBOUND));
            assertEquals(
                    step >= 3 ? TextPolicy.Route.BLOCKED : TextPolicy.Route.SHARED,
                    TextPolicy.decide(rules, NUMBER, BlockStore.Direction.INBOUND));
        }
    }

    @Test
    public void pendingTextUnblockShowsTheEffectiveSettings() throws Exception {
        android.provider.Settings.Global.putInt(
                context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 4);
        BlockStore store = new BlockStore(context);
        store.add(
                new BlockStore.Entry(
                        "Example",
                        java.util.Collections.singletonList(NUMBER),
                        "US",
                        false,
                        false,
                        true,
                        true,
                        false,
                        30));
        MainActivity a = home();
        openRuleControls(a);
        press(a.getWindow(), "Block outbound texts");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Cancel pending change") != null);
        for (BlockStore.BlockControl control : BlockStore.BlockControl.values()) {
            Switch toggle = (Switch) label(a.getWindow(), control.label());
            assertFalse(toggle.isEnabled());
            assertEquals(store.load().get(0).isBlocked(control), toggle.isChecked());
        }
        assertTrue(store.load().get(0).outboundText);
        press(a.getWindow(), "Cancel pending change");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Cancel pending change") == null);
        assertTrue(label(a.getWindow(), "Block outbound texts").isEnabled());
        assertTrue(store.load().get(0).outboundText);
    }

    @Test
    public void lateConfirmationDoesNotChangeRuleAfterLeavingApp() throws Exception {
        new BlockStore(context).add("Example", NUMBER, "US", true, false, false);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MainActivity> ctl =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        submitPin(PIN);
        until(a::ownerPresent);
        openRuleControls(a);
        press(a.getWindow(), "Remove rule");
        submitPin(PIN);
        ctl.pause().stop();
        assertFalse(a.ownerPresent());
        assertNull(label(a.getWindow(), "Remove rule"));
        ctl.restart().start().resume();
        submitPin(PIN);
        until(a::ownerPresent);
        assertNotNull(BlockStore.find(new BlockStore(context).load(), NUMBER));
    }

    @Test
    public void idleDeadlineHidesProtectedViews() throws Exception {
        MainActivity a = home();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertFalse(a.ownerPresent());
        assertNull(label(a.getWindow(), "Manage Android setup"));
    }

    @Test
    public void externalComposerCannotSendToBlockedRecipient() throws Exception {
        new BlockStore(context).add("", NUMBER, "US", true, false, true);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        Intent i =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + NUMBER))
                        .putExtra("sms_body", "test message");
        MessagesActivity a = Robolectric.buildActivity(MessagesActivity.class, i).setup().get();
        assertNull(label(a.getWindow(), "Send"));
        submitPin(PIN);
        until(a::ownerPresent);
        assertEquals(
                NUMBER,
                field(a.getWindow(), "Phone number(s), separated by commas").getText().toString());
        press(a.getWindow(), "Send");
        assertNotNull(label(a.getWindow(), "Outbound blocked. No recipients were contacted."));
        assertFalse(dialog().isShowing());
    }

    @Test
    public void inboundRuleShowsSavedContactGapAndRefreshesAfterAndroidGrantsAccess()
            throws Exception {
        BlockStore store = new BlockStore(context);
        store.add("Fixture", NUMBER, "US", true, true, false);
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_SCREENING);
        shadowOf(roles).addHeldRole(RoleManager.ROLE_CALL_SCREENING);
        MainActivity a = home();
        String button = "Allow Contacts for inbound calls";
        assertNotNull(label(a.getWindow(), button));
        assertNull(label(a.getWindow(), "Android setup"));
        press(a.getWindow(), "Check number without calling");
        Window checker = dialog().getWindow();
        field(checker, "Phone number").setText(NUMBER);
        press(checker, "Check");
        assertNotNull(
                find(
                        checker.getDecorView(),
                        TextView.class,
                        t ->
                                t.getText()
                                        .toString()
                                        .contains(
                                                "Incoming calls · Unsaved callers only. Saved"
                                                        + " contacts can ring.")));
        press(checker, "Done");
        press(a.getWindow(), button);
        org.robolectric.shadows.ShadowActivity.PermissionsRequest request =
                shadowOf(a).getLastRequestedPermission();
        assertArrayEquals(
                new String[] {android.Manifest.permission.READ_CONTACTS},
                request.requestedPermissions);
        a.onRequestPermissionsResult(
                request.requestCode,
                request.requestedPermissions,
                new int[] {android.content.pm.PackageManager.PERMISSION_DENIED});
        assertNotNull(label(a.getWindow(), button));
        shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.READ_CONTACTS);
        a.onRequestPermissionsResult(
                request.requestCode,
                request.requestedPermissions,
                new int[] {android.content.pm.PackageManager.PERMISSION_GRANTED});
        assertNull(label(a.getWindow(), button));
        assertTrue(store.load().get(0).inbound);
        press(a.getWindow(), "Check number without calling");
        checker = dialog().getWindow();
        field(checker, "Phone number").setText(NUMBER);
        press(checker, "Check");
        assertNotNull(
                find(
                        checker.getDecorView(),
                        TextView.class,
                        t -> t.getText().toString().contains("Incoming calls · Block")));
    }

    @Test
    public void screeningRejectsOnlyMatchedInboundRulesAndSkipsTheirMissedCallAlert() {
        new BlockStore(context).add("Fixture", NUMBER, "US", false, true, false);
        InboundBlockService service =
                Robolectric.buildService(InboundBlockService.class).create().get();
        android.telecom.Call.Details details =
                org.robolectric.shadow.api.Shadow.newInstanceOf(android.telecom.Call.Details.class);
        org.robolectric.util.ReflectionHelpers.setField(
                details, "mCallDirection", android.telecom.Call.Details.DIRECTION_INCOMING);
        for (String number : new String[] {NUMBER, "+14055550124"}) {
            org.robolectric.util.ReflectionHelpers.setField(
                    details, "mHandle", Uri.fromParts("tel", number, null));
            service.onScreenCall(details);
            android.telecom.CallScreeningService.CallResponse response =
                    shadowOf((android.telecom.CallScreeningService) service)
                            .getLastRespondToCallInput()
                            .get()
                            .getCallResponse();
            boolean matches = NUMBER.equals(number);
            assertEquals(matches, response.getDisallowCall());
            assertEquals(matches, response.getRejectCall());
            assertEquals(matches, response.getSkipNotification());
            assertFalse(response.getSkipCallLog());
        }
    }

    @Test
    public void savedRulesAndAndroidSetupAreShownSeparately() throws Exception {
        MainActivity a = home();
        RoleManager roles = a.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_REDIRECTION);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_SCREENING);
        shadowOf(roles).addHeldRole(RoleManager.ROLE_CALL_SCREENING);
        press(a.getWindow(), "Manage Android setup");
        TextView summary =
                find(
                        a.getWindow().getDecorView(),
                        TextView.class,
                        v ->
                                v.getText()
                                        .toString()
                                        .contains(
                                                "Inbound calls · Active for unsaved callers only"));
        assertNotNull(summary);
        assertTrue(summary.getText().toString().contains("Outbound calls · Setup needed"));
        assertNotNull(label(a.getWindow(), "Set up outbound calls"));
    }

    private static boolean secure(Window window) {
        return (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    @Test
    public void existingRuleOwnerCanOpenSmsAppInfoWithoutRepeatingTheDeniedRequest()
            throws Exception {
        new BlockStore(context).add("Fixture", NUMBER, "US", true, false, false);
        shadowOf(context.getSystemService(RoleManager.class))
                .addAvailableRole(RoleManager.ROLE_SMS);
        MainActivity a = home();
        press(a.getWindow(), "Manage Android setup");
        assertNull(label(a.getWindow(), "Set up carrier messages"));
        press(a.getWindow(), "Text message options");
        assertNotNull(label(a.getWindow(), "Set up carrier messages"));
        assertNotNull(
                find(
                        a.getWindow().getDecorView(),
                        TextView.class,
                        v -> v.getText().toString().contains("Allow restricted settings")));
        press(a.getWindow(), "Open App info");
        Intent info = shadowOf(a).getNextStartedActivity();
        assertEquals(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, info.getAction());
        assertEquals(Uri.fromParts("package", a.getPackageName(), null), info.getData());
        assertFalse(a.getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_SMS));
    }

    @Test
    public void smsSetupCanResumeAfterDeclineAndRecognizesGrantFromAndroid() throws Exception {
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_SMS);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MainActivity> ctl =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Manage Android setup");
        press(a.getWindow(), "Text message options");
        press(a.getWindow(), "Set up carrier messages");
        press(dialog().getWindow(), "Continue");
        org.robolectric.shadows.ShadowActivity.IntentForResult request =
                shadowOf(a).getNextStartedActivityForResult();
        assertEquals(
                RoleManager.ROLE_SMS,
                request.intent.getStringExtra("android.intent.extra.ROLE_NAME"));
        ctl.pause().stop();
        shadowOf(a)
                .callOnActivityResult(
                        request.requestCode, android.app.Activity.RESULT_CANCELED, null);
        ctl.destroy();

        ActivityController<MainActivity> reopened =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity next = reopened.get();
        assertNull(label(next.getWindow(), "Open App info"));
        submitPin(PIN);
        until(next::ownerPresent);
        assertNotNull(label(next.getWindow(), "Carrier message setup is incomplete."));
        assertNotNull(label(next.getWindow(), "Open App info"));
        press(next.getWindow(), "Set up carrier messages");
        press(dialog().getWindow(), "Continue");
        request = shadowOf(next).getNextStartedActivityForResult();
        assertEquals(
                RoleManager.ROLE_SMS,
                request.intent.getStringExtra("android.intent.extra.ROLE_NAME"));
        reopened.pause().stop();
        shadowOf(roles).addHeldRole(RoleManager.ROLE_SMS);
        shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(
                        android.Manifest.permission.SEND_SMS,
                        android.Manifest.permission.READ_SMS,
                        android.Manifest.permission.RECEIVE_SMS,
                        android.Manifest.permission.RECEIVE_MMS,
                        android.Manifest.permission.RECEIVE_WAP_PUSH);
        shadowOf(next)
                .callOnActivityResult(request.requestCode, android.app.Activity.RESULT_OK, null);
        reopened.restart().start().resume();
        submitPin(PIN);
        until(next::ownerPresent);
        assertNull(label(next.getWindow(), "Open App info"));
        assertNull(label(next.getWindow(), "Carrier message setup is incomplete."));
        assertNotNull(
                find(
                        next.getWindow().getDecorView(),
                        TextView.class,
                        v -> v.getText().toString().contains("Carrier texts · Active")));
    }

    @Test
    public void cancelingConsentOrChangingCallRolesDoesNotStartSmsRecovery() throws Exception {
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_SMS);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_REDIRECTION);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MainActivity> ctl =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Manage Android setup");
        press(a.getWindow(), "Text message options");
        press(a.getWindow(), "Set up carrier messages");
        press(dialog().getWindow(), "Cancel");
        assertNull(shadowOf(a).peekNextStartedActivityForResult());
        press(a.getWindow(), "Set up outbound calls");
        org.robolectric.shadows.ShadowActivity.IntentForResult request =
                shadowOf(a).getNextStartedActivityForResult();
        assertEquals(
                RoleManager.ROLE_CALL_REDIRECTION,
                request.intent.getStringExtra("android.intent.extra.ROLE_NAME"));
        ctl.pause().stop();
        shadowOf(a)
                .callOnActivityResult(
                        request.requestCode, android.app.Activity.RESULT_CANCELED, null);
        ctl.restart().start().resume();
        submitPin(PIN);
        until(a::ownerPresent);
        assertNull(label(a.getWindow(), "Carrier message setup is incomplete."));
    }

    @Test
    public void testingScreenshotsRequirePinAndNeverExposePinWindows() throws Exception {
        MainActivity home = home();
        assertTrue(secure(home.getWindow()));
        press(home.getWindow(), "Security settings");
        press(home.getWindow(), "Allow screenshots for testing");
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(secure(home.getWindow()));
        press(home.getWindow(), "Allow screenshots for testing");
        submitPin(PIN);
        until(() -> !secure(home.getWindow()));
        press(home.getWindow(), "Back to rules");
        press(home.getWindow(), "Add number");
        AlertDialog editor = dialog();
        assertFalse(secure(editor.getWindow()));
        field(editor.getWindow(), "Phone number").setText(NUMBER);
        editor.getButton(-1).performClick();
        assertTrue(secure(dialog().getWindow()));
        assertTrue(secure(editor.getWindow()));
        assertTrue(secure(home.getWindow()));
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(secure(editor.getWindow()));
        editor.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        ActivityController<MessagesActivity> ctl =
                Robolectric.buildActivity(MessagesActivity.class).setup();
        MessagesActivity inbox = ctl.get();
        assertTrue(secure(inbox.getWindow()) && secure(dialog().getWindow()));
        submitPin(PIN);
        until(() -> !secure(inbox.getWindow()));
        ctl.pause();
        assertTrue(secure(inbox.getWindow()));
        press(home.getWindow(), "Security settings");
        press(home.getWindow(), "Allow screenshots for testing");
        submitPin(PIN);
        until(() -> !home.screenshotsAllowed());
        assertTrue(secure(home.getWindow()));
        ctl.resume();
        submitPin(PIN);
        until(inbox::ownerPresent);
        assertTrue(secure(inbox.getWindow()));
    }

    @Test
    public void sessionPinUnlocksInternalNavigationButCannotAuthorizeAnotherEntry()
            throws Exception {
        BlockStore rules = new BlockStore(context);
        rules.add("Example", NUMBER, "US", true, false, false);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MainActivity> ctl =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        assertNull(label(a.getWindow(), "Security settings"));
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Security settings");
        press(a.getWindow(), "Require PIN for each action");
        assertTrue(a.repeatPin());
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(a.repeatPin());
        press(a.getWindow(), "Require PIN for each action");
        submitPin(PIN);
        until(() -> !a.repeatPin());
        press(a.getWindow(), "Allow screenshots for testing");
        assertTrue(secure(dialog().getWindow()));
        assertNotNull(field(dialog().getWindow(), "App PIN"));
        dialog().getButton(-2).performClick();
        press(a.getWindow(), "Back to rules");
        openRuleControls(a);
        press(a.getWindow(), "Block outbound texts");
        assertFalse(rules.load().get(0).outboundText);
        assertTrue(rules.load().get(0).outbound);
        press(a.getWindow(), "Private rules");
        assertNotNull(label(a.getWindow(), "Back to ordinary rules"));
        press(a.getWindow(), "Back to ordinary rules");
        press(a.getWindow(), "Call Guard message history");
        press(a.getWindow(), "Private messages");
        assertFalse(dialog().isShowing());
        press(a.getWindow(), "Back to rules");
        openRuleControls(a);
        press(a.getWindow(), "Remove rule");
        assertNull(label(dialog().getWindow(), "App PIN"));
        dialog().getButton(-2).performClick();
        assertEquals(1, rules.load().size());
        ctl.pause().stop();
        ctl.restart().start().resume();
        assertFalse(a.ownerPresent());
        assertTrue(secure(dialog().getWindow()));
        assertNull(label(a.getWindow(), "Add number"));
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Lock now");
        assertFalse(a.ownerPresent());
        MessagesActivity external =
                Robolectric.buildActivity(
                                MessagesActivity.class,
                                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + NUMBER)))
                        .setup()
                        .get();
        assertFalse(external.ownerPresent());
        assertNull(label(external.getWindow(), "Send"));
    }

    @Test
    public void separateSmsDefaultLeavesCallRoleActiveAndCheckerShowsInactiveTexts()
            throws Exception {
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_SMS);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_REDIRECTION);
        shadowOf(roles).addHeldRole(RoleManager.ROLE_CALL_REDIRECTION);
        new BlockStore(context).add("Fixture", NUMBER, "US", true, true, false);
        MainActivity a = home();
        assertNotNull(
                find(
                        a.getWindow().getDecorView(),
                        TextView.class,
                        t ->
                                t.getText().toString().contains("Outbound calls · Active")
                                        && t.getText()
                                                .toString()
                                                .contains("Carrier texts · Off in Call Guard")));
        press(a.getWindow(), "Check number without calling");
        Window checker = dialog().getWindow();
        field(checker, "Phone number").setText(NUMBER);
        press(checker, "Check");
        assertNotNull(
                find(
                        checker.getDecorView(),
                        TextView.class,
                        t ->
                                t.getText()
                                        .toString()
                                        .contains("Outgoing SMS · Inactive in Call Guard")));
        dialog().getButton(-1).performClick();
        press(a.getWindow(), "Manage Android setup");
        press(a.getWindow(), "Text message options");
        press(a.getWindow(), "Choose default SMS app");
        assertEquals(
                android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
                shadowOf(a).getNextStartedActivity().getAction());
        assertTrue(roles.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION));
    }

    @Test
    public void savingInactiveSmsRuleShowsSetupWithoutChangingDefault() throws Exception {
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_SMS);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_REDIRECTION);
        shadowOf(roles).addHeldRole(RoleManager.ROLE_CALL_REDIRECTION);
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(
                GoogleSenderControls.PACKAGE);
        BlockStore store = new BlockStore(context);
        store.add("Fixture", NUMBER, "US", true, false, false);
        MainActivity a = home();
        openRuleControls(a);
        assertNotNull(find(a.getWindow().getDecorView(), TextView.class,
                v -> v.getText().toString().contains("Carrier texts · Off in Call Guard")));
        assertNull(label(a.getWindow(), "Automatic SMS blocking is off"));
        assertNotNull(label(a.getWindow(), "Review SMS blocking"));
        assertNull(label(a.getWindow(), "Set up carrier messages"));
        press(a.getWindow(), "Block inbound texts");
        submitPin(PIN);
        until(() -> store.load().get(0).inboundText);
        assertNotNull(label(a.getWindow(), "Set up carrier messages"));
        assertNotNull(label(a.getWindow(), "Automatic SMS blocking is off"));
        assertFalse(roles.isRoleHeld(RoleManager.ROLE_SMS));
        assertNull(shadowOf(a).peekNextStartedActivityForResult());
        assertEquals(GoogleSenderControls.PACKAGE,
                android.provider.Telephony.Sms.getDefaultSmsPackage(a));
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
        press(a.getWindow(), "Set up carrier messages");
        press(dialog().getWindow(), "Cancel");
        assertFalse(roles.isRoleHeld(RoleManager.ROLE_SMS));
        assertNull(shadowOf(a).peekNextStartedActivityForResult());
    }

    @Test
    public void smsRoleWithoutPermissionsIsNotShownAsActiveProtection() throws Exception {
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_SMS);
        shadowOf(roles).addHeldRole(RoleManager.ROLE_SMS);
        shadowOf(RuntimeEnvironment.getApplication())
                .denyPermissions(android.Manifest.permission.RECEIVE_SMS);
        new BlockStore(context).add("Fixture", NUMBER, "US", false, true, false);
        MainActivity a = home();
        assertNotNull(find(a.getWindow().getDecorView(), TextView.class,
                v -> v.getText().toString().contains("Carrier texts · Check messaging permissions")));
        assertNull(label(a.getWindow(), "SMS protection needs permissions"));
        assertNotNull(label(a.getWindow(), "Review SMS blocking"));
        assertNull(label(a.getWindow(), "Open messages"));
        press(a.getWindow(), "Review SMS blocking");
        assertNotNull(label(a.getWindow(), "SMS protection needs permissions"));
        assertNotNull(label(a.getWindow(), "Review messaging permissions"));
        assertNull(label(a.getWindow(), "Set up carrier messages"));
        assertNull(shadowOf(a).peekNextStartedActivityForResult());
        assertTrue(roles.isRoleHeld(RoleManager.ROLE_SMS));
    }

    @Test
    public void googleSenderSwitchRequiresExternalActionAndExplicitReport() throws Exception {
        BlockStore store = new BlockStore(context);
        store.add("Sender", NUMBER, "US", true, false, false);
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(
                GoogleSenderControls.PACKAGE);
        MainActivity a = home();
        openRuleControls(a);
        String label = "Block sender in Google Messages";
        press(a.getWindow(), label);
        press(dialog().getWindow(), "Cancel");
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
        assertNull(shadowOf(a).getNextStartedActivity());
        press(a.getWindow(), label);
        press(dialog().getWindow(), "Open Google Messages");
        assertNull(shadowOf(a).getNextStartedActivity());
        submitPin(PIN);
        until(() -> store.senderReport(NUMBER) == BlockStore.SenderReport.AWAITING_BLOCK);
        Intent open = shadowOf(a).getNextStartedActivity();
        assertEquals(Intent.ACTION_SENDTO, open.getAction());
        assertEquals(GoogleSenderControls.PACKAGE, open.getPackage());
        assertEquals("smsto", open.getData().getScheme());
        assertEquals(NUMBER, open.getData().getSchemeSpecificPart());
        assertNull(open.getExtras());
        press(a.getWindow(), "Lock now");
        assertNull(label(a.getWindow(), "I blocked this sender"));
        submitPin(PIN);
        until(a::ownerPresent);
        openRuleControls(a);
        press(a.getWindow(), "I blocked this sender");
        submitPin(PIN);
        until(() -> store.senderReport(NUMBER) == BlockStore.SenderReport.REPORTED_BLOCKED);
        assertTrue(((Switch) label(a.getWindow(), label)).isChecked());
        assertTrue(store.load().get(0).outbound);
        assertFalse(store.load().get(0).inboundText);
        press(a.getWindow(), label);
        press(dialog().getWindow(), "Open Google Messages");
        submitPin(PIN);
        until(() -> store.senderReport(NUMBER) == BlockStore.SenderReport.AWAITING_UNBLOCK);
        open = shadowOf(a).getNextStartedActivity();
        assertEquals(Intent.ACTION_MAIN, open.getAction());
        assertTrue(open.hasCategory(Intent.CATEGORY_LAUNCHER));
        assertEquals(GoogleSenderControls.PACKAGE, open.getPackage());
        assertNull(open.getData());
        press(a.getWindow(), "I unblocked this sender");
        submitPin(PIN);
        until(() -> store.senderReport(NUMBER) == BlockStore.SenderReport.REPORTED_UNBLOCKED);
        assertFalse(((Switch) label(a.getWindow(), label)).isChecked());
    }

    @Test
    public void missingGoogleMessagesOrChangedDefaultNeverReportsSuccess() throws Exception {
        BlockStore store = new BlockStore(context);
        store.add("Test", NUMBER, "US", true, false, false);
        MainActivity a = home();
        openRuleControls(a);
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage("example.sms");
        press(a.getWindow(), "Block sender in Google Messages");
        assertEquals("Google Messages is not the default", shadowOf(dialog()).getTitle());
        press(dialog().getWindow(), "Done");
        assertNull(shadowOf(a).getNextStartedActivity());
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(
                GoogleSenderControls.PACKAGE);
        press(a.getWindow(), "Block sender in Google Messages");
        press(dialog().getWindow(), "Open Google Messages");
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true);
        try {
            submitPin(PIN);
            until(() -> !dialog().isShowing());
            assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
            assertFalse(
                    ((Switch) label(a.getWindow(), "Block sender in Google Messages")).isChecked());
        } finally {
            shadowOf(RuntimeEnvironment.getApplication()).checkActivities(false);
        }
    }

    @Test
    public void privateGroupSelectsOnlyTheChosenNumberAndAllowsAnUnknownResult() throws Exception {
        String alias = "+14055550124";
        BlockStore store = new BlockStore(context);
        store.add(
                new BlockStore.Entry(
                        "Private group",
                        java.util.Arrays.asList(NUMBER, alias),
                        "US",
                        true,
                        true,
                        false,
                        false,
                        true,
                        0));
        org.robolectric.shadows.ShadowTelephony.ShadowSms.setDefaultSmsPackage(
                GoogleSenderControls.PACKAGE);
        MainActivity a = home();
        assertNull(label(a.getWindow(), "Google Messages sender blocks"));
        press(a.getWindow(), "Private rules");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Rule controls") != null);
        openRuleControls(a);
        until(() -> label(a.getWindow(), "Google Messages sender blocks") != null);
        press(a.getWindow(), "Google Messages sender blocks");
        android.widget.ListView picker = dialog().getListView();
        assertEquals(alias, picker.getItemAtPosition(1));
        picker.performItemClick(picker.getAdapter().getView(1, null, picker), 1, 1);
        shadowOf(Looper.getMainLooper()).idle();
        press(dialog().getWindow(), "Block sender in Google Messages");
        assertTrue(shadowOf(dialog()).getTitle().toString().contains(alias));
        press(dialog().getWindow(), "Unblock instead");
        press(dialog().getWindow(), "Open Google Messages");
        submitPin(PIN);
        until(() -> store.senderReport(alias) == BlockStore.SenderReport.AWAITING_UNBLOCK);
        assertEquals(Intent.ACTION_MAIN, shadowOf(a).getNextStartedActivity().getAction());
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
        press(a.getWindow(), "Google Messages sender blocks");
        picker = dialog().getListView();
        picker.performItemClick(picker.getAdapter().getView(1, null, picker), 1, 1);
        shadowOf(Looper.getMainLooper()).idle();
        press(dialog().getWindow(), "Leave status unknown");
        submitPin(PIN);
        until(() -> store.senderReport(alias) == BlockStore.SenderReport.UNKNOWN);
        assertTrue(store.load().get(0).privateMessages);
    }

    @Test
    public void manualReportsStayWithTheirNumberAndExpireOnRuleRemoval() {
        String alias = "+14055550124";
        BlockStore store = new BlockStore(context);
        BlockStore.Entry group =
                new BlockStore.Entry(
                        "Private group",
                        java.util.Arrays.asList(NUMBER, alias),
                        "US",
                        true,
                        false,
                        false,
                        true,
                        true,
                        0);
        store.add(group);
        store.changeSenderReport(
                group,
                alias,
                BlockStore.SenderReport.UNKNOWN,
                BlockStore.SenderReport.AWAITING_BLOCK);
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
        assertEquals(
                BlockStore.SenderReport.AWAITING_BLOCK,
                new BlockStore(context).senderReport(alias));
        BlockStore.Entry shortened =
                new BlockStore.Entry(
                        "Private group",
                        java.util.Collections.singletonList(NUMBER),
                        "US",
                        true,
                        false,
                        false,
                        true,
                        true,
                        0);
        store.change(group, shortened);
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(alias));
        assertThrows(
                BlockStore.StoreException.class,
                () ->
                        store.changeSenderReport(
                                group,
                                alias,
                                BlockStore.SenderReport.AWAITING_BLOCK,
                                BlockStore.SenderReport.REPORTED_BLOCKED));
        store.changeSenderReport(
                shortened,
                NUMBER,
                BlockStore.SenderReport.UNKNOWN,
                BlockStore.SenderReport.REPORTED_BLOCKED);
        store.change(shortened, null);
        store.add("New rule", NUMBER, "US", false, false, false);
        assertEquals(BlockStore.SenderReport.UNKNOWN, store.senderReport(NUMBER));
    }

    @Test
    public void outboundWarningFollowsAndroidRoleAcrossUnlocks() throws Exception {
        new BlockStore(context).add("Fixture", NUMBER, "US", true, false, false);
        RoleManager roles = context.getSystemService(RoleManager.class);
        shadowOf(roles).addAvailableRole(RoleManager.ROLE_CALL_REDIRECTION);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MainActivity> ctl =
                Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        submitPin(PIN);
        until(a::ownerPresent);
        assertNotNull(label(a.getWindow(), "Set up outbound calls"));
        assertNull(label(a.getWindow(), "Outgoing call blocking is off"));
        assertNotNull(find(a.getWindow().getDecorView(), TextView.class,
                v -> v.getText().toString().contains("Outbound calls · Setup needed · off")));
        assertNotNull(
                find(
                        a.getWindow().getDecorView(),
                        TextView.class,
                        v ->
                                v.getText()
                                        .toString()
                                        .contains(
                                                "Outgoing calls to this person can still"
                                                        + " connect.")));
        // Enter and leave the real setup entry point, first without granting it.
        press(a.getWindow(), "Set up outbound calls");
        android.content.Intent request = shadowOf(a).getNextStartedActivityForResult().intent;
        assertEquals(
                RoleManager.ROLE_CALL_REDIRECTION,
                request.getStringExtra("android.intent.extra.ROLE_NAME"));
        ctl.pause().stop().restart().start().resume();
        submitPin(PIN);
        until(a::ownerPresent);
        assertNotNull(label(a.getWindow(), "Outgoing call blocking is off"));
        ctl.pause().stop();
        shadowOf(roles).addHeldRole(RoleManager.ROLE_CALL_REDIRECTION);
        ctl.restart().start().resume();
        submitPin(PIN);
        until(a::ownerPresent);
        assertNull(label(a.getWindow(), "Outgoing call blocking is off"));
        assertNull(label(a.getWindow(), "Set up outbound calls"));
        assertTrue(new BlockStore(context).load().get(0).outbound);
    }

    @Test
    public void ordinaryInboxCannotOpenPrivateWithoutFreshPin() throws Exception {
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        MessagesActivity a = Robolectric.buildActivity(MessagesActivity.class).setup().get();
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Private messages");
        assertEquals("Open Private messages", shadowOf(dialog()).getTitle());
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(label(a.getWindow(), "Ordinary messages"));
    }

    @Test
    public void canceledImagePickerRestoresDraftAfterNewLogin() throws Exception {
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        ActivityController<MessagesActivity> ctl =
                Robolectric.buildActivity(MessagesActivity.class).setup();
        MessagesActivity a = ctl.get();
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Compose");
        field(a.getWindow(), "Phone number(s), separated by commas").setText(NUMBER);
        field(a.getWindow(), "Message").setText("Unsent draft");
        press(a.getWindow(), "Attach JPEG or PNG");
        org.robolectric.shadows.ShadowActivity.IntentForResult picker =
                shadowOf(a).getNextStartedActivityForResult();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.getAction());
        ctl.pause().stop();
        assertFalse(a.ownerPresent());
        a.onActivityResult(picker.requestCode, android.app.Activity.RESULT_CANCELED, null);
        ctl.restart().start().resume();
        assertNull(label(a.getWindow(), "Attach JPEG or PNG"));
        submitPin(PIN);
        until(a::ownerPresent);
        assertEquals("Unsent draft", field(a.getWindow(), "Message").getText().toString());
        assertEquals(
                NUMBER,
                field(a.getWindow(), "Phone number(s), separated by commas").getText().toString());
        assertNull(label(a.getWindow(), "Image attached"));
    }

    @Test
    public void missingSmsRoleExplainsWhySendingIsUnavailable() throws Exception {
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        Intent intent =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + NUMBER + "?body=Hello"));
        MessagesActivity a =
                Robolectric.buildActivity(MessagesActivity.class, intent).setup().get();
        submitPin(PIN);
        until(a::ownerPresent);
        press(a.getWindow(), "Send");
        assertNotNull(
                label(
                        a.getWindow(),
                        "To send, select Call Guard under Android setup → Carrier messages."));
        assertFalse(dialog().isShowing());
    }

    @Test
    public void permissionAndSimAreCheckedBeforeRequestingSendPin() throws Exception {
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        Intent intent =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + NUMBER + "?body=Hello"));
        MessagesActivity a =
                Robolectric.buildActivity(MessagesActivity.class, intent).setup().get();
        submitPin(PIN);
        until(a::ownerPresent);
        shadowOf(a.getSystemService(RoleManager.class)).addHeldRole(RoleManager.ROLE_SMS);
        press(a.getWindow(), "Send");
        assertNotNull(
                label(a.getWindow(), "Allow SMS in Android setup → Review messaging permissions."));
        shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.SEND_SMS);
        org.robolectric.shadows.ShadowSubscriptionManager.setDefaultSmsSubscriptionId(-1);
        press(a.getWindow(), "Send");
        assertNotNull(
                label(
                        a.getWindow(),
                        "Select a default SIM for texts in Android Settings, then try again."));
        assertFalse(dialog().isShowing());
    }

    @Test
    public void privateRuleHiddenFromHomeAndOrdinaryLookup() throws Exception {
        String second = "+14055550124";
        new BlockStore(context)
                .add(
                        new BlockStore.Entry(
                                "Protected person",
                                java.util.Arrays.asList(NUMBER, second),
                                "US",
                                true,
                                false,
                                true,
                                false,
                                true,
                                30));
        MainActivity a = home();
        assertNull(
                find(
                        a.getWindow().getDecorView(),
                        TextView.class,
                        v ->
                                v.getText().toString().contains(NUMBER)
                                        || v.getText().toString().contains(second)
                                        || v.getText().toString().contains("Protected person")));
        press(a.getWindow(), "Check number without calling");
        AlertDialog d = dialog();
        EditText input = field(d.getWindow(), "Phone number");
        input.setText(second);
        press(d.getWindow(), "Check");
        String noRule = "No ordinary rule is shown for this number.";
        assertNotNull(label(d.getWindow(), noRule));
        input.setText("+14055550125");
        press(d.getWindow(), "Check");
        assertNotNull(label(d.getWindow(), noRule));
        d.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        press(a.getWindow(), "Private rules");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Protected person") != null
                && label(a.getWindow(), NUMBER + ", " + second) != null);
        press(a.getWindow(), "Lock now");
        assertFalse(a.ownerPresent());
        submitPin(PIN);
        until(a::ownerPresent);
        assertNotNull(label(a.getWindow(), "No ordinary rules."));
    }

    @Test
    public void delayedEditProtectsAliasesAndSurvivesRestartAndClockChanges() {
        android.provider.Settings.Global.putInt(
                context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 4);
        String second = "+14055550124";
        BlockStore store = new BlockStore(context);
        BlockStore.Entry old =
                new BlockStore.Entry(
                        "Person",
                        java.util.Arrays.asList(NUMBER, second),
                        "US",
                        true,
                        false,
                        false,
                        true,
                        true,
                        30);
        BlockStore.Entry next =
                new BlockStore.Entry(
                        "Person",
                        java.util.Collections.singletonList(NUMBER),
                        "US",
                        false,
                        true,
                        true,
                        false,
                        true,
                        0);
        store.add(old);
        assertTrue(store.change(old, next));
        BlockStore reopened = new BlockStore(context);
        BlockStore.Entry active = BlockStore.find(reopened.load(), second);
        assertTrue(active.outbound && active.outboundText && active.inbound && !active.inboundText);
        try {
            reopened.add("", second, "US", false, false, false);
            fail("Released an alias early");
        } catch (IllegalArgumentException expected) {
        }
        assertTrue(reopened.pendingTimes().containsKey(NUMBER));
        reopened.cancelWait(NUMBER);
        assertTrue(reopened.pendingTimes().isEmpty());
        assertTrue(reopened.change(reopened.load().get(0), null));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(29));
        assertNotNull(BlockStore.find(reopened.load(), second));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(1));
        assertTrue(reopened.load().isEmpty());
        assertEquals(1700000L, BlockStore.remaining(1800000, 800000, 4, 100000, 5));
        assertEquals(1800000L, BlockStore.remaining(1800000, 800000, 4, 0, 5));
    }

    @Test
    public void splitChannelsApplyToEveryNumberAndShorterDelayMustWait() {
        android.provider.Settings.Global.putInt(
                context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 5);
        String second = "+14055550124";
        BlockStore store = new BlockStore(context);
        BlockStore.Entry e =
                new BlockStore.Entry(
                        "Person",
                        java.util.Arrays.asList(NUMBER, second),
                        "US",
                        true,
                        false,
                        false,
                        true,
                        true,
                        1440);
        store.add(e);
        for (String n : e.numbers) {
            assertTrue(BlockStore.blocks(store.load(), n, BlockStore.Direction.OUTBOUND));
            assertFalse(BlockStore.blocks(store.load(), n, BlockStore.Direction.INBOUND));
            assertEquals(
                    TextPolicy.Route.PRIVATE,
                    TextPolicy.decide(store.load(), n, BlockStore.Direction.OUTBOUND));
            assertEquals(
                    TextPolicy.Route.BLOCKED,
                    TextPolicy.decide(store.load(), n, BlockStore.Direction.INBOUND));
            assertEquals("PRIVATE", TextPolicy.displayFolder("SHARED", n, store.load()));
        }
        assertTrue(
                store.change(
                        e,
                        new BlockStore.Entry(
                                e.label, e.numbers, e.region, true, false, false, true, true, 0)));
        assertEquals(1440, store.load().get(0).delayMinutes);
    }

    @Test
    public void logDefaultsOffAndErasesWhenDisabled() {
        AttemptLog log = new AttemptLog(context);
        AttemptLog.record(context, AttemptLog.Kind.OUT_TEXT);
        assertTrue(log.events().isEmpty());
        log.configure(1);
        AttemptLog.record(context, AttemptLog.Kind.OUT_TEXT);
        assertEquals(AttemptLog.Kind.OUT_TEXT, log.events().get(0).kind);
        assertFalse(
                context.getSharedPreferences("attempt_log_v1", 0)
                        .getString("items", "")
                        .contains(NUMBER));
        long expired = System.currentTimeMillis() - 2 * 86400000L;
        context.getSharedPreferences("attempt_log_v1", 0)
                .edit()
                .putString("items", "[[" + expired + ",\"OUT_TEXT\"]]")
                .commit();
        log.configure(7);
        assertTrue(log.events().isEmpty());
        AttemptLog.record(context, AttemptLog.Kind.IN_CALL);
        log.configure(0);
        assertFalse(context.getSharedPreferences("attempt_log_v1", 0).contains("items"));
    }

    @Test
    public void attemptLogRequiresFreshPinToOpenAndClear() throws Exception {
        AttemptLog log = new AttemptLog(context);
        log.configure(1);
        AttemptLog.record(context, AttemptLog.Kind.OUT_CALL);
        MainActivity a = home();
        press(a.getWindow(), "Attempt log");
        assertNull(label(a.getWindow(), "Clear log"));
        dialog().getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        press(a.getWindow(), "Attempt log");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Clear log") != null);
        press(a.getWindow(), "Clear log");
        assertEquals(1, log.events().size());
        submitPin(PIN);
        until(() -> log.events().isEmpty());
        press(a.getWindow(), "Lock now");
        assertNull(label(a.getWindow(), "Clear log"));
    }

    @Test
    public void savePrivateGroupWithFourIndependentControls() throws Exception {
        MainActivity a = home();
        press(a.getWindow(), "Add number");
        AlertDialog editor = dialog();
        Window w = editor.getWindow();
        field(w, "Phone number").setText(NUMBER);
        field(w, "Other numbers (one per line)").setText("4055550124");
        field(w, "Name (optional)").setText("Group");
        assertTrue(((Switch) label(w, "Block outbound calls")).isChecked());
        assertFalse(((Switch) label(w, "Block inbound calls")).isChecked());
        assertFalse(((Switch) label(w, "Block outbound texts")).isChecked());
        ((Switch) label(w, "Block inbound texts")).performClick();
        Switch privateSwitch = (Switch) label(w, "Private conversation");
        privateSwitch.performClick();
        assertTrue(privateSwitch.isChecked());
        find(w.getDecorView(), android.widget.Spinner.class, v -> true).setSelection(1);
        editor.getButton(-1).performClick();
        assertTrue(new BlockStore(context).load().isEmpty());
        submitPin(PIN);
        until(() -> !new BlockStore(context).load().isEmpty());
        BlockStore.Entry saved = new BlockStore(context).load().get(0);
        assertEquals(2, saved.numbers.size());
        assertTrue(saved.privateMessages && saved.outbound && saved.inboundText);
        assertFalse(saved.outboundText || saved.inbound);
        assertEquals(30, saved.delayMinutes);
        assertNotNull(label(a.getWindow(), "No ordinary rules."));
        press(a.getWindow(), "Private rules");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Rule controls") != null);
        openRuleControls(a);
        until(() -> label(a.getWindow(), "Block outbound texts") != null);
        assertFalse(((Switch) label(a.getWindow(), "Block outbound texts")).isChecked());
        assertTrue(((Switch) label(a.getWindow(), "Block outbound calls")).isChecked());
        assertFalse(((Switch) label(a.getWindow(), "Block inbound calls")).isChecked());
        assertTrue(((Switch) label(a.getWindow(), "Block inbound texts")).isChecked());
    }
    @Test
    public void ordinaryModeFirstRunAndSensitiveEnrollmentStaySeparate() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertFalse(a.ownerPresent());
        press(a.getWindow(), "Use ordinary mode");
        until(a::ownerPresent);
        assertTrue(a.isStandardMode());
        assertFalse(new PinStore(context).configured());
        press(a.getWindow(), "Add number");
        AlertDialog editor = dialog();
        field(editor.getWindow(), "Phone number").setText(NUMBER);
        editor.getButton(-1).performClick();
        AlertDialog gate = dialog();
        assertNotNull(field(gate.getWindow(), "New app PIN, 6–12 digits"));
        assertTrue(new BlockStore(context).load().isEmpty());
        gate.getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Enrollment cancellation closes the auth dialog", gate.isShowing());
        assertTrue(new BlockStore(context).load().isEmpty());
        assertTrue("Cancelled auth leaves the unsaved editor", editor.isShowing());
        editor.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        press(a.getWindow(), "Add number");
        editor = dialog();
        field(editor.getWindow(), "Phone number").setText(NUMBER);
        editor.getButton(-1).performClick();
        gate = dialog();
        field(gate.getWindow(), "New app PIN, 6–12 digits").setText(PIN);
        field(gate.getWindow(), "Confirm new app PIN").setText(PIN);
        gate.getButton(-1).performClick();
        until(() -> new BlockStore(context).load().size() == 1);
        assertTrue(new PinStore(context).configured());
        press(a.getWindow(), "Private rules");
        gate = dialog();
        assertNotNull(field(gate.getWindow(), "App PIN"));
        gate.getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Private auth cancellation closes the dialog", gate.isShowing());
        assertNull(label(a.getWindow(), "Add private rule"));
        press(a.getWindow(), "Private rules");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Add private rule") != null);
        assertTrue(new PinStore(context).configured());
        press(a.getWindow(), "Back to ordinary rules");
        assertNotNull(label(a.getWindow(), "Add number"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertTrue("Ordinary navigation has no needless session PIN timer", a.ownerPresent());
    }

    @Test
    public void configuredLegacyPinCannotSilentlyDowngradeAndModeChangeRequiresFreshPin()
            throws Exception {
        MainActivity a = home();
        assertFalse(a.isStandardMode());
        press(a.getWindow(), "Security settings");
        press(a.getWindow(), "Use ordinary mode");
        submitPin("111111");
        until(() -> field(dialog().getWindow(), "App PIN").getError() != null);
        assertFalse(a.isStandardMode());
        AlertDialog rejected = dialog();
        rejected.getButton(-2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Rejected mode change dialog closes", rejected.isShowing());
        press(a.getWindow(), "Use ordinary mode");
        submitPin(PIN);
        until(a::isStandardMode);
        assertTrue(a.ownerPresent());
        press(a.getWindow(), "Security settings");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Protect every session") != null);
        press(a.getWindow(), "Protect every session");
        submitPin(PIN);
        until(() -> !a.isStandardMode() && !a.ownerPresent());
        assertNotNull(field(dialog().getWindow(), "App PIN"));
        submitPin(PIN);
        until(a::ownerPresent);
        assertFalse(a.isStandardMode());
    }

    @Test
    public void standardPrivateAreaClosesOnBackgroundAndSearchCannotRevealPrivateRule()
            throws Exception {
        BlockStore store = new BlockStore(context);
        store.add(new BlockStore.Entry("Private fixture", java.util.List.of(NUMBER), "US",
                true, true, true, true, true, 30));
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        context.getSharedPreferences("screen_capture", Context.MODE_PRIVATE).edit()
                .putString(AccessPolicy.PREF, "standard").commit();
        ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctl.get();
        assertTrue(a.ownerPresent());
        field(a.getWindow(), "Search rules").setText("Private fixture");
        assertNull(find(a.getWindow().getDecorView(), TextView.class,
                v -> !(v instanceof EditText) && "Private fixture".contentEquals(v.getText())));
        assertNotNull(label(a.getWindow(), "No matching rules."));
        press(a.getWindow(), "Private rules");
        submitPin(PIN);
        until(() -> label(a.getWindow(), "Private fixture") != null);
        ctl.pause().stop();ctl.restart().start().resume();
        assertTrue(a.ownerPresent());
        assertNull(label(a.getWindow(), "Private fixture"));
        assertNotNull(label(a.getWindow(), "Add number"));
        press(a.getWindow(), "Private rules");
        assertNotNull(field(dialog().getWindow(), "App PIN"));
        dialog().getButton(-2).performClick();
        assertNull(label(a.getWindow(), "Private fixture"));
    }


    @Test
    public void ordinaryNumberEditorRequiresSamePinBeforeAnyMembershipLookup() throws Exception {
        BlockStore store = new BlockStore(context);
        String privateNumber = NUMBER;
        String visible = "+12025550123";
        String absent = "+12025550124";
        store.add(new BlockStore.Entry("Private fixture", java.util.List.of(privateNumber), "US",
                true, true, true, true, true, 30));
        store.add("Visible fixture", visible, "US", true, false, false);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
        context.getSharedPreferences("screen_capture", Context.MODE_PRIVATE).edit()
                .putString(AccessPolicy.PREF, "standard").commit();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertTrue(a.ownerPresent());
        for (String candidate : java.util.List.of(privateNumber, absent)) {
            for (String action : java.util.List.of("Add number", "Edit rule")) {
                press(a.getWindow(), action);
                AlertDialog editor = dialog();
                field(editor.getWindow(), "Phone number").setText(candidate);
                editor.getButton(-1).performClick();
                AlertDialog auth = dialog();
                assertNotNull(field(auth.getWindow(), "App PIN"));
                auth.getButton(-2).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                assertFalse(auth.isShowing());
                assertTrue(editor.isShowing());
                editor.dismiss();
                shadowOf(Looper.getMainLooper()).idle();
                assertEquals(2, store.load().size());
                assertTrue(BlockStore.find(store.load(), privateNumber).privateMessages);
                assertNotNull(BlockStore.find(store.load(), visible));
            }
            press(a.getWindow(), "Check number without calling");
            AlertDialog checker = dialog();
            field(checker.getWindow(), "Phone number").setText(candidate);
            press(checker.getWindow(), "Check");
            assertNotNull(label(checker.getWindow(), "No ordinary rule is shown for this number."));
            checker.dismiss();
        }
    }
}
