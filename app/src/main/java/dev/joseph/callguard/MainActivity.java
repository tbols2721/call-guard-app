package dev.joseph.callguard;

import android.Manifest;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;

public final class MainActivity extends InboxActivity {
    private Ui ui;
    private BlockStore store;
    private GoogleSenderControls googleSenders;
    private RoleManager roles;
    private boolean showSetup, showSmsOptions, privateView, logView, developerView, inboxView, historyView;
    private String ruleSearch = "";
    private String expandedRule;
    private static final int REQUEST_ROLE = 29;
    private static final int REQUEST_PERMISSION = 34;
    private static final String SMS_SETUP_IN_PROGRESS = "sms_setup_in_progress";

    private enum Readiness {
        ACTIVE("Active"),
        MISSING("Setup needed"),
        UNAVAILABLE("Unavailable"),
        UNSAVED_ONLY("Active for unsaved callers only"),
        PERMISSIONS("Check messaging permissions");
        final String label;

        Readiness(String label) {
            this.label = label;
        }
    }

    private Readiness outgoing, incoming, messaging;

    private void readSetup() {
        outgoing = status(RoleManager.ROLE_CALL_REDIRECTION);
        incoming = status(RoleManager.ROLE_CALL_SCREENING);
        messaging = status(RoleManager.ROLE_SMS);
        if ((messaging == Readiness.ACTIVE || messaging == Readiness.PERMISSIONS)
                && smsSetupInProgress()) {
            getPreferences(MODE_PRIVATE).edit().remove(SMS_SETUP_IN_PROGRESS).apply();
        }
    }

    private boolean smsSetupInProgress() {
        return getPreferences(MODE_PRIVATE).getBoolean(SMS_SETUP_IN_PROGRESS, false);
    }

    private void rememberSmsSetup() {
        getPreferences(MODE_PRIVATE).edit().putBoolean(SMS_SETUP_IN_PROGRESS, true).apply();
    }

    private String textStatus() {
        if (messaging == Readiness.ACTIVE) return "Active";
        if (messaging == Readiness.PERMISSIONS) return messaging.label;
        return "Off in Call Guard";
    }

    private String callWarning(BlockStore.Entry rule, BlockStore.BlockControl control) {
        if (control == BlockStore.BlockControl.OUTBOUND_CALLS
                && rule.outbound
                && outgoing != Readiness.ACTIVE)
            return "Outgoing calls to this person can still connect.";
        if (control == BlockStore.BlockControl.INBOUND_CALLS
                && rule.inbound
                && incoming != Readiness.ACTIVE) {
            if (incoming == Readiness.UNSAVED_ONLY)
                return "Saved contacts can still ring. Android needs Contacts permission to send"
                           + " their calls to Call Guard.";
            return "Incoming calls from this person can still ring.";
        }
        return "";
    }

    private static boolean hasTextRules(BlockStore.Entry rule) {
        return rule != null && (rule.outboundText || rule.inboundText || rule.privateMessages);
    }

    private String textWarning(BlockStore.Entry rule) {
        if (messaging == Readiness.ACTIVE || !hasTextRules(rule)) return "";
        return messaging == Readiness.PERMISSIONS
                ? "Text protection is not verified: Call Guard is the default SMS app but messaging"
                        + " permissions are incomplete."
                : "Text rules are saved only. They do not block incoming or outgoing texts in"
                        + " your current SMS app.";
    }

    private void reviewSmsBlocking() {
        // Open diagnostics only. Requesting the Android role always needs a separate owner choice.
        showSetup = true;
        showSmsOptions = true;
        render();
    }

    private static String describeCall(boolean block, Readiness coverage) {
        if (!block) return "Allow";
        if (coverage == Readiness.ACTIVE) return "Block";
        if (coverage == Readiness.UNSAVED_ONLY)
            return "Unsaved callers only. Saved contacts can ring.";
        return "Block requested. Inactive in Call Guard.";
    }

    private final android.os.Handler refresh =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRules = this::render;

    @Override
    protected void opened() {
        ui = new Ui(this);
        store = new BlockStore(this);
        googleSenders = new GoogleSenderControls(this, ui, store, this::render);
        roles = getSystemService(RoleManager.class);
        // Returning from a system screen can recreate the activity and requires a new app PIN.
        if (returningToComposer()) {
            inboxView = true;
            openInbox(new Intent());
            return;
        }
        if (smsSetupInProgress()) {
            showSetup = true;
            showSmsOptions = true;
        }
        render();
    }

    @Override
    protected void closed() {
        super.closed();
        developerView = false;
        historyView = false;
        inboxView = false;
        privateView = false;
        logView = false;
        ruleSearch = "";
        expandedRule = null;
        updateBackNavigation();
        refresh.removeCallbacks(refreshRules);
    }

    @Override
    void inboxNavigation(Ui ui, LinearLayout page) {
        updateBackNavigation();
        ui.button(page, "Back to rules", this::backToRules);
    }

    private void backToRules() {
        if (inboxView) super.closed();
        inboxView = false;
        developerView = false;
        historyView = false;
        privateView = false;
        logView = false;
        ruleSearch = "";
        expandedRule = null;
        leaveSensitiveArea();
        render();
    }

    private android.window.OnBackInvokedCallback backCallback;

    private boolean hasParentScreen() {
        return ownerPresent() && (inboxView || developerView || privateView || logView || historyView);
    }

    private void updateBackNavigation() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (hasParentScreen() && backCallback == null) {
            backCallback = this::backToRules;
            getOnBackInvokedDispatcher()
                    .registerOnBackInvokedCallback(
                            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        } else if (!hasParentScreen() && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
    }

    // Android 10–12 dispatch the hardware key and the back gesture through Activity.
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        if (hasParentScreen()) backToRules();
        else super.onBackPressed();
    }

    private void render() {
        if (!ownerPresent()) return;
        updateBackNavigation();
        LinearLayout page = ui.page();
        refresh.removeCallbacks(refreshRules);
        if (historyView) {
            ui.header(page, "What's new", this::lockNow);
            ui.button(page, "Back to rules", this::backToRules);
            ui.section(page, "Release history");
            ui.text(page, ReleaseHistory.TEXT, 16);
            return;
        }
        if (developerView) {
            developerSettings(page);
            return;
        }
        if (logView) {
            renderLog(page);
            return;
        }
        readSetup();
        if (privateView) {
            ui.header(page, "Private rules", this::lockNow);
            ui.button(page, "Back to ordinary rules", this::backToRules);
            ui.text(page, "These rules and their numbers are excluded from ordinary rules and the checker.", 16);
            ui.primary(page, "Add private rule", () -> edit(null));
            renderRuleSearch(page);
            return;
        }
        ui.header(page, "Call Guard", this::lockNow);
        setupPanel(page);
        ui.section(page, "Your rules");
        ui.primary(page, "Add number", () -> edit(null));
        ui.button(page, "Check number without calling", this::check);
        renderRuleSearch(page);
        ui.section(page, "Activity & privacy");
        LinearLayout tools = ui.actions(page);
        ui.action(
                tools,
                "Private rules",
                () ->
                        confirmSensitive(
                                "Open private rules",
                                () -> {
                                    privateView = true;
                                    ruleSearch = "";
                                    expandedRule = null;
                                    render();
                                }));
        ui.action(
                tools,
                "Attempt log",
                () ->
                        confirmSensitive(
                                "Open attempt log",
                                () -> {
                                    logView = true;
                                    render();
                                }));
        ui.button(
                page,
                messaging == Readiness.ACTIVE ? "Open messages" : "Call Guard message history",
                () -> {
                    refresh.removeCallbacks(refreshRules);
                    inboxView = true;
                    openInbox(new Intent());
                });
        ui.button(
                page,
                "Security settings",
                () -> {
                    Runnable openSettings = () -> {
                        developerView = true;
                        render();
                    };
                    if (isStandardMode()) confirmSensitive("Open security settings", openSettings);
                    else openSettings.run();
                });
        ui.button(page, "What's new", () -> { historyView = true; render(); });
        try {
            String error = store.getLastError();
            if (error != null) ui.text(page, error, 14);
        } catch (BlockStore.StoreException ex) {
            ui.text(page, "Call status unavailable.", 14);
        }
        ui.text(
                page,
                "Call rules cover ordinary carrier calls. Emergency calls and calls in apps such as"
                    + " WhatsApp are outside these rules. Anyone with access to Android Settings"
                    + " can change default apps or remove Call Guard.",
                14);
    }

    private void developerSettings(LinearLayout page) {
        ui.header(page, "Security settings", this::lockNow);
        ui.button(page, "Back to rules", this::backToRules);
        LinearLayout settings = ui.card(page);
        ui.text(settings, isStandardMode() ? "Ordinary navigation" : "Protected sessions", 22);
        ui.text(settings, isStandardMode()
                ? "Ordinary rules and messages open on an unlocked phone. Private and filtered history, recovery, and security changes still use the app PIN."
                : "An app PIN protects entry and inactivity. You can require another PIN for routine actions.", 15);
        ui.button(settings, isStandardMode() ? "Protect every session" : "Use ordinary mode",
                () -> requestAccessMode(isStandardMode() ? AccessPolicy.Mode.PROTECTED
                        : AccessPolicy.Mode.STANDARD, () -> ui.note("Could not save access mode.")));
        if (!isStandardMode()) {
        Switch pin = ui.toggle(settings, "Require PIN for each action", repeatPin());
        ui.text(
                settings,
                "Turn off to use one PIN per session. Leaving Call Guard, locking it, or one minute"
                    + " of inactivity ends the session. Anyone holding the unlocked app can use it"
                    + " until it locks.",
                15);
        pin.setOnClickListener(
                v -> {
                    boolean enabled = pin.isChecked();
                    pin.setChecked(repeatPin());
                    requirePin(
                            enabled
                                    ? "Require the PIN for each action?"
                                    : "Use one PIN per session?",
                            () -> {
                                if (!setRepeatPin(enabled)) ui.note("Could not save PIN setting.");
                                render();
                            });
                });
        }
        screenshotSwitch(settings);
        ui.text(
                settings,
                "Screenshots and recordings can include private content. PIN screens always stay"
                        + " protected.",
                15);
    }

    private void screenshotSwitch(LinearLayout page) {
        boolean allowed = screenshotsAllowed();
        Switch toggle = ui.toggle(page, "Allow screenshots for testing", allowed);
        toggle.setOnClickListener(
                v -> {
                    boolean requested = toggle.isChecked();
                    toggle.setChecked(screenshotsAllowed());
                    requirePin(
                            requested
                                    ? "Allow screenshots and screen recordings of unlocked screens,"
                                            + " including private messages?"
                                    : "Block screenshots of Call Guard again?",
                            () -> {
                                if (!setScreenshotsAllowed(requested))
                                    ui.note("Could not save screenshot setting.");
                                render();
                            });
                });
    }

    private void setupPanel(LinearLayout page) {
        page = ui.card(page);
        boolean complete = outgoing == Readiness.ACTIVE && incoming == Readiness.ACTIVE
                && messaging == Readiness.ACTIVE;
        boolean partial = outgoing == Readiness.ACTIVE || incoming == Readiness.ACTIVE
                || incoming == Readiness.UNSAVED_ONLY || messaging == Readiness.ACTIVE;
        ui.text(page, complete ? "Channels active" : partial ? "Protection limited" : "Setup needed", 22);
        ui.text(page, "Outbound calls · " + outgoing.label
                        + (outgoing == Readiness.ACTIVE ? "" : " · off")
                        + "\nInbound calls · " + incoming.label
                        + (incoming == Readiness.ACTIVE || incoming == Readiness.UNSAVED_ONLY ? "" : " · off")
                        + "\nCarrier texts · " + textStatus()
                        + (messaging == Readiness.PERMISSIONS ? " · not verified" : ""), 15);
        ui.text(page, "Android role status, not a live call or carrier test.", 13);

        // A single primary next action on the collapsed dashboard. Readiness is
        // always visible; every secondary instruction remains in Android setup.
        if (!showSetup) {
            if (outgoing == Readiness.MISSING) {
                role(page, "Outbound calls", RoleManager.ROLE_CALL_REDIRECTION);
            } else if (messaging != Readiness.ACTIVE) {
                ui.button(page, "Review SMS blocking", this::reviewSmsBlocking);
            } else if (incoming == Readiness.MISSING) {
                role(page, "Inbound calls", RoleManager.ROLE_CALL_SCREENING);
            } else if (incoming == Readiness.UNSAVED_ONLY) {
                ui.button(page, "Include saved contacts",
                        () -> permission(Manifest.permission.READ_CONTACTS));
            }
        }
        ui.button(page, showSetup ? "Hide Android setup" : "Manage Android setup", () -> {
            showSetup = !showSetup;
            render();
        }).setContentDescription(showSetup ? "Hide Android setup details" : "Manage Android setup details");
        if (showSetup) {
            if (outgoing != Readiness.ACTIVE) {
                ui.text(page, "Outgoing call blocking is off", 19);
                ui.text(page, outgoing == Readiness.UNAVAILABLE
                        ? "Android has no call redirection role available in this profile."
                        : "Calls from the Phone app can reach numbers with a saved block."
                            + " Select Call Guard in Android to enable blocking.", 15);
                role(page, "Outbound calls", RoleManager.ROLE_CALL_REDIRECTION);
            }
            if (messaging == Readiness.ACTIVE || messaging == Readiness.PERMISSIONS) {
                ui.text(page, "Call Guard is the default SMS app for every number. To use"
                        + " Google Messages again, select Messages under SMS app.", 15);
                ui.button(page, "Change default SMS app", this::openDefaultApps);
            }
            if (messaging != Readiness.ACTIVE) {
                boolean permissions = messaging == Readiness.PERMISSIONS;
                ui.text(page, permissions ? "SMS protection needs permissions"
                        : "Automatic SMS blocking is off", 19);
                ui.text(page, permissions
                        ? "Call Guard is the default SMS app, but required permissions are"
                            + " missing. Do not rely on text protection until Android setup is complete."
                        : messaging == Readiness.UNAVAILABLE
                            ? "Android does not offer the SMS role in this profile. Call Guard"
                                + " cannot enforce its saved text rules here."
                            : "Your current SMS app handles messages. Call Guard cannot stop its"
                                + " outgoing texts or intercept its incoming texts. Google Messages"
                                + " has its own manual incoming sender blocks.", 15);
                if (!showSmsOptions) ui.button(page, "Review SMS blocking", this::reviewSmsBlocking);
            }
            ui.text(page, "Android setup", 19);
            role(page, "Inbound calls", RoleManager.ROLE_CALL_SCREENING);
            if (roles != null
                    && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
                    && checkSelfPermission(Manifest.permission.READ_CONTACTS)
                            != PackageManager.PERMISSION_GRANTED) {
                ui.text(page, "Incoming calls from saved contacts need Contacts access.", 15);
                ui.button(
                        page,
                        "Include saved contacts",
                        () -> permission(Manifest.permission.READ_CONTACTS));
            }
            ui.button(
                    page,
                    showSmsOptions ? "Hide text message options" : "Text message options",
                    () -> {
                        showSmsOptions = !showSmsOptions;
                        render();
                    });
            if (showSmsOptions) {
                ui.text(
                        page,
                        "Keep Google Messages as your default for normal texting. Android uses one"
                            + " SMS app for every number. Call Guard cannot filter, block or"
                            + " redirect selected texts in Google Messages. RCS and chat apps use"
                            + " separate services.",
                        15);
                if (messaging == Readiness.MISSING && smsSetupInProgress())
                    ui.text(page, "Carrier message setup is incomplete.", 19);
                if (messaging != Readiness.ACTIVE && messaging != Readiness.PERMISSIONS)
                    ui.button(page, "Choose default SMS app", this::openDefaultApps);
                role(page, "Carrier messages", RoleManager.ROLE_SMS);
                if (messaging == Readiness.MISSING) smsSetupHelp(page);
            }
            if (messaging == Readiness.ACTIVE
                    && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED)
                ui.button(
                        page,
                        "Enable ordinary message notifications",
                        () -> permission(Manifest.permission.POST_NOTIFICATIONS));
        }
    }

    private void renderRuleSearch(LinearLayout page) {
        EditText search = ui.field(page, "Search rules", InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setText(ruleSearch);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        page.addView(list);
        renderRules(list);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!ownerPresent()) return;
                ruleSearch = s.toString();
                refresh.removeCallbacks(refreshRules);
                list.removeAllViews();
                renderRules(list);
            }
            @Override public void afterTextChanged(android.text.Editable e) {}
        });
    }

    private boolean matchesSearch(BlockStore.Entry entry) {
        String query = ruleSearch.trim().toLowerCase(java.util.Locale.ROOT);
        return query.isEmpty() || entry.label.toLowerCase(java.util.Locale.ROOT).contains(query)
                || entry.numbers.stream().anyMatch(n -> n.contains(query));
    }

    private String ruleSummary(BlockStore.Entry e) {
        java.util.ArrayList<String> blocked = new java.util.ArrayList<>();
        if (e.outbound) blocked.add("Outgoing calls");
        if (e.inbound) blocked.add("Incoming calls");
        if (e.outboundText) blocked.add("Outgoing texts");
        if (e.inboundText) blocked.add("Incoming texts");
        return blocked.isEmpty() ? "No saved block rules" : "Saved blocks: " + String.join(" · ", blocked);
    }

    private void renderRules(LinearLayout page) {
        try {
            boolean any = false;
            long next = Long.MAX_VALUE;
            java.util.Map<String, Long> waits = store.pendingTimes();
            for (BlockStore.Entry e : store.load()) {
                if (e.privateMessages != privateView || !matchesSearch(e)) continue;
                any = true;
                LinearLayout card = ui.card(page);
                String numbers = String.join(", ", e.numbers);
                ui.text(card, e.label.isEmpty() ? numbers : e.label, 19);
                if (!e.label.isEmpty()) ui.text(card, numbers, 15);
                ui.text(card, ruleSummary(e), 15);
                long wait = waits.getOrDefault(e.e164, 0L);
                boolean expanded = e.e164.equals(expandedRule);
                for (BlockStore.BlockControl control : BlockStore.BlockControl.values()) {
                    if (expanded) quickSwitch(card, e, control, wait == 0);
                    String warning = callWarning(e, control);
                    if (!warning.isEmpty()) ui.text(card, warning, 15);
                    if (control == BlockStore.BlockControl.INBOUND_CALLS && e.inbound) {
                        if (incoming == Readiness.UNSAVED_ONLY)
                            ui.button(
                                    card,
                                    "Allow Contacts for inbound calls",
                                    () -> permission(Manifest.permission.READ_CONTACTS));
                        else if (incoming == Readiness.MISSING)
                            role(card, "Inbound calls", RoleManager.ROLE_CALL_SCREENING);
                    }
                }
                String textWarning = textWarning(e);
                if (!textWarning.isEmpty()) ui.text(card, textWarning, 15);
                if (expanded) googleSenders.addTo(card, e);
                if (!textWarning.isEmpty() && messaging == Readiness.MISSING)
                    ui.text(
                            card,
                            "To enforce Call Guard's SMS rules, review SMS blocking above."
                                    + " The Google Messages control is manual and incoming only.",
                            14);
                ui.button(card, expanded ? "Hide rule controls" : "Rule controls", () -> {
                    expandedRule = expanded ? null : e.e164;
                    render();
                }).setContentDescription((expanded ? "Hide rule controls for " : "Rule controls for ") + (e.label.isEmpty()?e.e164:e.label));
                if (wait > 0) {
                    ui.text(
                            card,
                            "Change pending · "
                                    + ((wait + 59999) / 60000)
                                    + " min remaining. The saved outbound settings stay in place.",
                            15);
                    ui.button(
                            card,
                            "Cancel pending change",
                            () ->
                                    confirmOwner(
                                            "Cancel the change for " + e.e164 + "?",
                                            () -> {
                                                try {
                                                    store.cancelWait(e.e164);
                                                } catch (RuntimeException ex) {
                                                    ui.note(ex.getMessage());
                                                }
                                                render();
                                            }));
                    next = Math.min(next, wait);
                    continue;
                }
                ui.text(card, "Unblock delay · " + delayLabel(e.delayMinutes), 14);
                ui.button(card, "Edit rule", () -> edit(e));
                if (expanded) ui.button(card, "Remove rule", () -> confirmChange(e, null, null));
            }
            if (!any) ui.text(page, ruleSearch.trim().isEmpty() ? (privateView ? "No private rules." : "No ordinary rules.") : "No matching rules.", 15);
            if (next != Long.MAX_VALUE) refresh.postDelayed(refreshRules, Math.min(60000, next));
        } catch (RuntimeException ex) {
            ui.text(page, ex.getMessage(), 15);
        }
    }

    private void quickSwitch(
            LinearLayout page,
            BlockStore.Entry entry,
            BlockStore.BlockControl control,
            boolean editable) {
        boolean blocked = entry.isBlocked(control);
        Switch toggle = ui.toggle(page, control.label(), blocked);
        toggle.setContentDescription(control.label() + " for " + entry.e164);
        toggle.setEnabled(editable);
        if (!editable) return;
        toggle.setOnClickListener(
                v -> {
                    boolean on = toggle.isChecked();
                    toggle.setChecked(blocked);
                    confirmChange(
                            entry,
                            entry.withBlock(control, on),
                            null,
                            (on ? "Block " : "Allow ") + control.description + " for ");
                });
    }

    private String delayLabel(int minutes) {
        return minutes == 0 ? "None" : minutes == 30 ? "30 minutes" : "24 hours";
    }

    private void confirmChange(BlockStore.Entry old, BlockStore.Entry target, AlertDialog editor) {
        confirmChange(old, target, editor, target == null ? "Remove rule for " : "Save rule for ");
    }

    private void confirmChange(
            BlockStore.Entry old, BlockStore.Entry target, AlertDialog editor, String title) {
        boolean delayed = old != null && old.mustWait(target);
        String who = old == null ? target.e164 : old.e164;
        String confirmation = title + who + "?"
                + (delayed ? " The saved outbound settings stay in place for "
                        + delayLabel(old.delayMinutes) + "." : "");
        Runnable change = () -> {
                    try {
                        boolean queued = false;
                        if (old == null) store.add(target);
                        else queued = store.change(old, target);
                        if (editor != null) editor.dismiss();
                        readSetup();
                        boolean needsCallSetup =
                                target != null
                                        && ((target.outbound && outgoing != Readiness.ACTIVE)
                                                || (target.inbound
                                                        && incoming != Readiness.ACTIVE));
                        boolean needsTextSetup = hasTextRules(target)
                                && messaging != Readiness.ACTIVE;
                        if (needsCallSetup || needsTextSetup) showSetup = true;
                        if (needsTextSetup) showSmsOptions = true;
                        render();
                        if (queued) ui.note("Change scheduled. You can cancel it while waiting.");
                        else if (needsTextSetup)
                            ui.note("Rule saved. Text protection is inactive in Call Guard;"
                                    + " review SMS blocking and Android permissions.");
                        else if (needsCallSetup)
                            ui.note("Rule saved. Finish Android setup to enable protection.");
                        else ui.note(target == null ? "Rule removed." : "Rule saved.");
                    } catch (RuntimeException ex) {
                        ui.note(ex.getMessage());
                    }
                };
        boolean privateChange = (old != null && old.privateMessages)
                || (target != null && target.privateMessages);
        // Every editor save can introduce or replace a number. Gate uniformly before
        // consulting global duplicate rules, regardless of the entered number or private flag.
        if (isStandardMode() && (privateChange || editor != null)) requirePin(confirmation, change);
        else confirmAction(confirmation, target == null, change);
    }

    private void renderLog(LinearLayout page) {
        ui.header(page, "Attempt log", this::lockNow);
        ui.button(
                page,
                "Back to ordinary rules",
                this::backToRules);
        AttemptLog log = new AttemptLog(this);
        ui.text(
                page,
                "Records only the time, direction and type of a blocked attempt. Numbers, names and"
                        + " message bodies are excluded.",
                15);
        String[] choices = {"Off", "1 day", "7 days", "30 days"};
        int[] days = {0, 1, 7, 30};
        int current = log.days(), selected = java.util.Arrays.asList(0, 1, 7, 30).indexOf(current);
        ui.button(
                page,
                "Keep records · " + choices[Math.max(0, selected)],
                () -> {
                    AlertDialog chooser =
                            new AlertDialog.Builder(this)
                                    .setTitle("Keep blocked attempts")
                                    .setSingleChoiceItems(
                                            choices,
                                            selected,
                                            (d, n) -> {
                                                d.dismiss();
                                                confirmAction(
                                                        n == 0
                                                                ? "Turn off logging and erase the"
                                                                        + " log?"
                                                                : "Keep attempts for "
                                                                        + choices[n]
                                                                        + "?",
                                                        n == 0,
                                                        () -> {
                                                            try {
                                                                log.configure(days[n]);
                                                            } catch (RuntimeException ex) {
                                                                ui.note(ex.getMessage());
                                                            }
                                                            render();
                                                        });
                                            })
                                    .setNegativeButton("Cancel", null)
                                    .create();
                    present(chooser);
                });
        if (current == 0) return;
        ui.button(
                page,
                "Clear log",
                () ->
                        confirmAction(
                                "Erase all recorded attempts?",
                                true,
                                () -> {
                                    log.clear();
                                    render();
                                }));
        try {
            java.util.List<AttemptLog.Event> events = log.events();
            if (events.isEmpty()) ui.text(page, "No recorded attempts.", 15);
            for (AttemptLog.Event event : events)
                ui.text(
                        page,
                        java.text.DateFormat.getDateTimeInstance()
                                        .format(new java.util.Date(event.time))
                                + " · "
                                + event.kind.title,
                        15);
        } catch (RuntimeException ex) {
            ui.text(page, ex.getMessage(), 15);
        }
    }

    private void smsSetupHelp(LinearLayout page) {
        ui.text(
                page,
                Build.VERSION.SDK_INT >= 33
                        ? "If Android denies access to be the default SMS app, open App info. If"
                              + " you trust this installation, tap ⋮ → Allow restricted settings if"
                              + " shown and confirm. Return here, tap Set up carrier messages, and"
                              + " select "
                              + getString(R.string.app_name)
                              + "."
                        : "To choose Call Guard manually, search Android Settings for Default apps,"
                                + " open SMS app, and select "
                                + getString(R.string.app_name)
                                + ".",
                15);
        ui.button(
                page,
                "Open App info",
                () -> {
                    rememberSmsSetup();
                    openAppInfo();
                });
    }

    private void openDefaultApps() {
        getPreferences(MODE_PRIVATE).edit().remove(SMS_SETUP_IN_PROGRESS).apply();
        showSmsOptions = false;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException ex) {
            ui.note("Open Settings → Apps → Default apps → SMS app and select Messages.");
        }
    }

    private void openAppInfo() {
        try {
            startActivity(
                    new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException ex) {
            ui.note("Open Android Settings → Apps → " + getString(R.string.app_name) + ".");
        }
    }

    private void permission(String permission) {
        boolean asked = getPreferences(MODE_PRIVATE).getBoolean(permission, false);
        if (asked && !shouldShowRequestPermissionRationale(permission)) {
            openAppInfo();
        } else {
            getPreferences(MODE_PRIVATE).edit().putBoolean(permission, true).apply();
            requestPermissions(new String[] {permission}, REQUEST_PERMISSION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSION && ownerPresent() && !inboxView) render();
    }

    private Readiness status(String role) {
        if (roles == null || !roles.isRoleAvailable(role)) return Readiness.UNAVAILABLE;
        if (!roles.isRoleHeld(role)) return Readiness.MISSING;
        if (RoleManager.ROLE_CALL_SCREENING.equals(role)
                && checkSelfPermission(Manifest.permission.READ_CONTACTS)
                        != PackageManager.PERMISSION_GRANTED) return Readiness.UNSAVED_ONLY;
        if (RoleManager.ROLE_SMS.equals(role)
                && (checkSelfPermission(Manifest.permission.SEND_SMS)
                                != PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.RECEIVE_SMS)
                                != PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.RECEIVE_MMS)
                                != PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.RECEIVE_WAP_PUSH)
                                != PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.READ_SMS)
                                != PackageManager.PERMISSION_GRANTED)) return Readiness.PERMISSIONS;
        return Readiness.ACTIVE;
    }

    private void role(LinearLayout page, String title, String role) {
        boolean available = roles != null && roles.isRoleAvailable(role),
                active = available && roles.isRoleHeld(role);
        if (active && RoleManager.ROLE_SMS.equals(role) && status(role) == Readiness.PERMISSIONS)
            ui.button(page, "Review messaging permissions", this::openAppInfo);
        if (!available || active) return;
        Runnable request =
                () -> {
                    try {
                        showSetup = true;
                        if (RoleManager.ROLE_SMS.equals(role)) rememberSmsSetup();
                        startActivityForResult(roles.createRequestRoleIntent(role), REQUEST_ROLE);
                    } catch (RuntimeException ex) {
                        ui.note("Unable to open Android role settings.");
                    }
                };
        ui.button(
                page,
                "Set up " + title.toLowerCase(java.util.Locale.ROOT),
                () -> {
                    if (!RoleManager.ROLE_SMS.equals(role)) {
                        request.run();
                        return;
                    }
                    present(
                            new AlertDialog.Builder(this)
                                    .setTitle("Use Call Guard for carrier messages?")
                                    .setMessage(
                                            "Google Messages will stop handling carrier texts for"
                                                + " every number, including people without rules."
                                                + " To keep using Google Messages, tap Cancel. RCS"
                                                + " and other chat apps are outside these rules."
                                                + " Earlier messages stay in their existing stores."
                                                + " Quick replies from the phone or notifications"
                                                + " are disabled.")
                                    .setNegativeButton("Cancel", null)
                                    .setPositiveButton("Continue", (d, w) -> request.run())
                                    .create());
                });
    }

    private void edit(BlockStore.Entry old) {
        LinearLayout form = ui.column();
        EditText number = ui.field(form, "Phone number", InputType.TYPE_CLASS_PHONE);
        EditText label = ui.field(form, "Name (optional)", InputType.TYPE_CLASS_TEXT);
        EditText more =
                ui.field(
                        form,
                        "Other numbers (one per line)",
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        if (old != null) {
            number.setText(old.e164);
            label.setText(old.label);
            more.setText(String.join("\n", old.numbers.subList(1, old.numbers.size())));
        }
        Switch outText =
                ui.toggle(
                        form,
                        BlockStore.BlockControl.OUTBOUND_TEXTS.label(),
                        old == null ? messaging == Readiness.ACTIVE : old.outboundText);
        Switch outCall =
                ui.toggle(
                        form,
                        BlockStore.BlockControl.OUTBOUND_CALLS.label(),
                        old == null || old.outbound);
        Switch inCall =
                ui.toggle(
                        form,
                        BlockStore.BlockControl.INBOUND_CALLS.label(),
                        old != null && old.inbound);
        Switch inText =
                ui.toggle(
                        form,
                        BlockStore.BlockControl.INBOUND_TEXTS.label(),
                        old != null && old.inboundText);
        ui.text(
                form,
                messaging == Readiness.ACTIVE
                        ? "Blocked incoming SMS go to Filtered without an ordinary notification."
                        : messaging == Readiness.PERMISSIONS
                                ? "Call Guard holds the SMS role but required permissions are"
                                        + " incomplete. Do not rely on text protection."
                                : "Text rules are saved only. They do not block incoming or"
                                        + " outgoing texts in your current default SMS app.",
                14);
        Switch priv =
                ui.toggle(
                        form,
                        "Private conversation",
                        old == null ? privateView : old.privateMessages);
        ui.text(
                form,
                "Private hides every number in this rule from ordinary rules and the number"
                        + " checker. Existing copies in other apps stay there.",
                14);
        EditText region = ui.field(form, "Country for local numbers", InputType.TYPE_CLASS_TEXT);
        region.setText(old == null ? "US" : old.region);
        ui.text(form, "Delay before weakening outbound protection", 15);
        Spinner delay = new Spinner(this);
        delay.setContentDescription("Outbound unblock delay");
        delay.setAdapter(
                new ArrayAdapter<String>(
                        this,
                        android.R.layout.simple_spinner_dropdown_item,
                        new String[] {"None", "30 minutes", "24 hours"}));
        delay.setSelection(
                old == null ? 0 : old.delayMinutes == 30 ? 1 : old.delayMinutes == 1440 ? 2 : 0);
        form.addView(delay);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog d =
                present(
                        new AlertDialog.Builder(this)
                                .setTitle(old == null ? "Add number" : "Edit rule")
                                .setView(scroll)
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Save", null)
                                .create());
        d.getButton(-1)
                .setOnClickListener(
                        v -> {
                            String country = region.getText().toString();
                            try {
                                NumberRules.normalizeRegion(country);
                            } catch (IllegalArgumentException ex) {
                                region.setError(ex.getMessage());
                                region.requestFocus();
                                return;
                            }
                            java.util.List<String> members = new java.util.ArrayList<>();
                            try {
                                members.add(
                                        NumberRules.normalizeEntry(
                                                number.getText().toString(), country));
                            } catch (IllegalArgumentException ex) {
                                number.setError(ex.getMessage());
                                return;
                            }
                            try {
                                String others = more.getText().toString().trim();
                                if (!others.isEmpty())
                                    for (String n : others.split("[,;\n]+"))
                                        members.add(NumberRules.normalizeEntry(n.trim(), country));
                                BlockStore.Entry target =
                                        new BlockStore.Entry(
                                                label.getText().toString(),
                                                members,
                                                country,
                                                outCall.isChecked(),
                                                inCall.isChecked(),
                                                outText.isChecked(),
                                                inText.isChecked(),
                                                priv.isChecked(),
                                                BlockStore.DELAYS[delay.getSelectedItemPosition()]);
                                confirmChange(old, target, d);
                            } catch (IllegalArgumentException ex) {
                                more.setError(ex.getMessage());
                            }
                        });
    }

    private String describeText(
            java.util.List<BlockStore.Entry> entries, String number, BlockStore.Direction d) {
        if (messaging != Readiness.ACTIVE) return "Inactive in Call Guard";
        switch (TextPolicy.decide(entries, number, d)) {
            case BLOCKED:
                return d == BlockStore.Direction.INBOUND ? "Move to Filtered" : "Block";
            case PRIVATE:
                return "Allow in Private";
            default:
                return "Allow in Ordinary";
        }
    }

    private void check() {
        LinearLayout form = ui.column();
        EditText number = ui.field(form, "Phone number", InputType.TYPE_CLASS_PHONE);
        TextView result = ui.text(form, "", 15);
        ui.button(
                form,
                "Check",
                () -> {
                    try {
                        String n = TextPolicy.destination(number.getText().toString());
                        java.util.List<BlockStore.Entry> entries = store.load();
                        BlockStore.Entry entry = BlockStore.find(entries, n);
                        if (entry == null || entry.privateMessages) {
                            result.setText("No ordinary rule is shown for this number.");
                            return;
                        }
                        readSetup();
                        result.setText(
                                "Saved rule for "
                                        + n
                                        + "\nOutgoing calls · "
                                        + describeCall(entry.outbound, outgoing)
                                        + "\nIncoming calls · "
                                        + describeCall(entry.inbound, incoming)
                                        + "\nOutgoing SMS · "
                                        + describeText(entries, n, BlockStore.Direction.OUTBOUND)
                                        + "\nIncoming SMS · "
                                        + describeText(entries, n, BlockStore.Direction.INBOUND)
                                        + "\n"
                                        + "Carrier calls and SMS/MMS only.");
                    } catch (RuntimeException ex) {
                        number.setError(ex.getMessage());
                    }
                });
        present(
                new AlertDialog.Builder(this)
                        .setTitle("Check saved rule")
                        .setView(form)
                        .setPositiveButton("Done", null)
                        .create());
    }
}
