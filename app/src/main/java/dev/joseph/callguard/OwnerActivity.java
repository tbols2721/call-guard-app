package dev.joseph.callguard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Each foreground session starts locked. The owner chooses whether routine actions require another
 * PIN.
 */
abstract class OwnerActivity extends Activity {
    private static final ExecutorService HASHER = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout =
            () -> {
                lock();
                if (this.foreground) showLogin();
            };
    private final java.util.ArrayList<AlertDialog> dialogs = new java.util.ArrayList<>();

    private SharedPreferences captureSettings;
    private static final String SCREENSHOTS = "allow_screenshots";
    private final SharedPreferences.OnSharedPreferenceChangeListener captureListener =
            (prefs, key) -> {
                if (key == null || SCREENSHOTS.equals(key)) updateCapturePolicy();
            };

    final boolean screenshotsAllowed() {
        return captureSettings.getBoolean(SCREENSHOTS, false);
    }

    final boolean setScreenshotsAllowed(boolean allow) {
        return captureSettings.edit().putBoolean(SCREENSHOTS, allow).commit();
    }

    final AccessPolicy.Mode accessMode() {
        try {
            return AccessPolicy.resolve(
                    captureSettings.getString(AccessPolicy.PREF, null), pins.configured());
        } catch (ClassCastException invalid) {
            return AccessPolicy.Mode.PROTECTED;
        }
    }

    final boolean isStandardMode() {
        return accessMode() == AccessPolicy.Mode.STANDARD;
    }

    final boolean repeatPin() {
        return AccessPolicy.requiresRoutinePin(
                accessMode(), captureSettings.getBoolean("repeat_pin", true));
    }

    private boolean deviceLocked() {
        android.app.KeyguardManager keyguard = getSystemService(android.app.KeyguardManager.class);
        return keyguard == null || keyguard.isDeviceLocked();
    }

    private boolean saveMode(AccessPolicy.Mode next) {
        return captureSettings.edit().putString(AccessPolicy.PREF, AccessPolicy.stored(next)).commit();
    }

    /** Change a configured policy only after the existing credential is freshly verified. */
    final void requestAccessMode(AccessPolicy.Mode next, Runnable failed) {
        if (!ownerPresent() || next == accessMode() || next == AccessPolicy.Mode.CHOICE) return;
        String title = next == AccessPolicy.Mode.STANDARD
                ? "Use ordinary navigation? Public rules and ordinary messages open on an unlocked phone. Private history, recovery and security settings still require the app PIN."
                : "Protect every app session? The app PIN is required to open Call Guard.";
        requirePin(title, () -> {
            if (saveMode(next)) lockNow();
            else failed.run();
        });
    }

    final void leaveSensitiveArea() {
        if (!isStandardMode()) return;
        sensitiveSession = false;
        handler.removeCallbacks(timeout);
    }

    final boolean setRepeatPin(boolean enabled) {
        return captureSettings.edit().putBoolean("repeat_pin", enabled).commit();
    }

    private void applyCapturePolicy(Window window) {
        if (ownerPresent() && gate == null && screenshotsAllowed())
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void updateCapturePolicy() {
        applyCapturePolicy(getWindow());
        for (AlertDialog dialog : dialogs) applyCapturePolicy(dialog.getWindow());
    }

    final AlertDialog present(AlertDialog d) {
        protectWindow(d.getWindow());
        applyCapturePolicy(d.getWindow());
        d.setOnDismissListener(ignored -> dialogs.remove(d));
        dialogs.add(d);
        d.show();
        return d;
    }

    private PinStore pins;
    private AlertDialog gate;
    private boolean foreground;
    private boolean unlocked;
    private boolean sensitiveSession;
    private int epoch;

    protected abstract void opened();

    protected abstract void closed();

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(null);
        protectWindow(getWindow());
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        pins = new PinStore(this);
        captureSettings = getSharedPreferences("screen_capture", MODE_PRIVATE);
        captureSettings.registerOnSharedPreferenceChangeListener(captureListener);
    }

    @Override
    protected void onDestroy() {
        captureSettings.unregisterOnSharedPreferenceChangeListener(captureListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        showLogin();
    }

    @Override
    protected void onPause() {
        foreground = false;
        lock();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        /* Never serialize PIN fields or drafts. */
    }

    @Override
    protected void onRestoreInstanceState(Bundle ignored) {
        /* Reauthenticate. */
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (unlocked) resetTimer();
    }

    final void trackTyping(EditText field) {
        // Soft keyboards can edit the field without dispatching a key or touch to the Activity.
        field.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (ownerPresent() && field.isShown() && field.hasFocus()) resetTimer();
                    }

                    @Override
                    public void afterTextChanged(Editable text) {}
                });
    }

    private void resetTimer() {
        handler.removeCallbacks(timeout);
        if (AccessPolicy.needsInactivityLock(accessMode(), sensitiveSession))
            handler.postDelayed(timeout, 60000);
    }

    private void lock() {
        epoch++;
        unlocked = false;
        sensitiveSession = false;
        updateCapturePolicy();
        handler.removeCallbacks(timeout);
        if (gate != null) {
            gate.dismiss();
            gate = null;
        }
        for (AlertDialog d : new java.util.ArrayList<>(dialogs)) d.dismiss();
        dialogs.clear();
        closed();
        setContentView(new FrameLayout(this));
    }

    private void protectWindow(Window window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.getDecorView().setFilterTouchesWhenObscured(true);
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true);
    }

    final void lockNow() {
        lock();
        if (foreground) showLogin();
    }

    final boolean ownerPresent() {
        return foreground && unlocked && (!isStandardMode() || !deviceLocked());
    }

    private void showLogin() {
        if (unlocked || gate != null || !foreground) return;
        AccessPolicy.Mode mode = accessMode();
        if (mode != AccessPolicy.Mode.PROTECTED && deviceLocked()) {
            Ui ui = new Ui(this);
            LinearLayout page = ui.page();
            ui.text(page, "Unlock your phone first", 24);
            ui.text(page, "Ordinary navigation and initial setup require an unlocked device.", 16);
            ui.button(page, "Try again", this::showLogin);
            return;
        }
        if (mode == AccessPolicy.Mode.CHOICE) {
            showModeChoice();
            return;
        }
        if (mode == AccessPolicy.Mode.STANDARD) {
            if (!AccessPolicy.mayOpenOrdinary(mode, deviceLocked())) return;
            unlocked = true;
            resetTimer();
            opened();
            updateCapturePolicy();
            return;
        }
        FrameLayout cover = new FrameLayout(this);
        Button unlock = new Button(this);
        unlock.setText("Unlock Call Guard");
        cover.addView(unlock, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER));
        setContentView(cover);
        unlock.setOnClickListener(v -> showLogin());
        boolean enroll = !pins.configured();
        prompt(
                enroll ? "Create Call Guard PIN" : "Unlock Call Guard",
                enroll,
                enroll ? "Set PIN" : "Unlock",
                () -> {
                    unlocked = true;
                    resetTimer();
                    opened();
                });
    }

    private void showModeChoice() {
        Ui ui = new Ui(this);
        LinearLayout page = ui.page();
        ui.text(page, "Call Guard", 30);
        ui.text(page, "Choose how Call Guard opens", 22);
        ui.text(page, "Both modes keep your rules and private message storage local. You can change this choice from Security settings.", 16);
        LinearLayout recommended = ui.card(page);
        ui.text(recommended, "Ordinary navigation · Recommended", 20);
        ui.text(recommended, "Open ordinary rules and messages on an unlocked phone without an app PIN. Private rules, filtered messages, recovery and security settings use a separate PIN.", 16);
        ui.button(recommended, "Use ordinary mode", () -> chooseFirstMode(AccessPolicy.Mode.STANDARD));
        LinearLayout protectedCard = ui.card(page);
        ui.text(protectedCard, "Protected sessions", 20);
        ui.text(protectedCard, "Require the app PIN to open Call Guard, after leaving it, and after one minute of inactivity. Choose whether routine actions ask again.", 16);
        ui.button(protectedCard, "Protect every session", () -> chooseFirstMode(AccessPolicy.Mode.PROTECTED));
    }

    private void chooseFirstMode(AccessPolicy.Mode mode) {
        if (!foreground || accessMode() != AccessPolicy.Mode.CHOICE || gate != null) return;
        if (saveMode(mode)) showLogin();
        else new Ui(this).note("Could not save your choice. Try again.");
    }

    final void confirmSensitive(String title, Runnable action) {
        if (!ownerPresent() || gate != null) return;
        if (AccessPolicy.requiresSensitivePin(accessMode(), repeatPin())) requirePin(title, action);
        else action.run();
    }

    final void confirmOwner(String title, Runnable action) {
        if (!ownerPresent() || gate != null) return;
        if (repeatPin()) requirePin(title, action);
        else action.run();
    }

    final void confirmAction(String title, boolean destructive, Runnable action) {
        if (!ownerPresent() || gate != null) return;
        if (!isStandardMode() && (repeatPin() || !destructive)) {
            confirmOwner(title, action);
            return;
        }
        int session = epoch;
        present(
                new AlertDialog.Builder(this)
                        .setTitle(title)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton(
                                "Confirm",
                                (d, which) -> {
                                    if (ownerPresent() && epoch == session && gate == null)
                                        action.run();
                                })
                        .create());
    }

    final void requirePin(String title, Runnable action) {
        if (!ownerPresent() || gate != null) return;
        boolean enroll = !pins.configured();
        prompt(
                enroll ? "Set app PIN · " + title : title,
                enroll,
                enroll ? "Set PIN" : "Confirm",
                () -> {
                    if (!ownerPresent()) return;
                    sensitiveSession = true;
                    resetTimer();
                    action.run();
                });
    }

    private EditText pinField(LinearLayout parent, String hint) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setContentDescription(hint);
        edit.setMinHeight((int) (48 * getResources().getDisplayMetrics().density));
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        edit.setImeOptions(
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_DONE);
        edit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(12)});
        edit.setSaveEnabled(false);
        trackTyping(edit);
        parent.addView(edit);
        return edit;
    }

    private void prompt(String title, boolean enroll, String buttonText, Runnable ok) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, 0);
        if (enroll) {
            TextView help = new TextView(this);
            help.setText(
                    "Choose a PIN different from your phone PIN. This PIN opens private messages"
                            + " and authorizes changes.");
            form.addView(help);
        }
        EditText first = pinField(form, enroll ? "New app PIN, 6–12 digits" : "App PIN");
        EditText second = enroll ? pinField(form, "Confirm new app PIN") : null;
        AlertDialog d =
                new AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(form)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton(buttonText, null)
                        .create();
        gate = d;
        updateCapturePolicy();
        protectWindow(d.getWindow());
        d.setOnDismissListener(
                dialog -> {
                    if (gate == d) {
                        gate = null;
                        updateCapturePolicy();
                    }
                });
        d.show();
        d.getButton(-1)
                .setOnClickListener(
                        v -> {
                            char[] input = new char[first.length()];
                            first.getText().getChars(0, input.length, input, 0);
                            if (enroll
                                    && !android.text.TextUtils.equals(
                                            first.getText(), second.getText())) {
                                Arrays.fill(input, '\0');
                                second.setError("PINs must match.");
                                return;
                            }
                            int requested = epoch;
                            d.getButton(-1).setEnabled(false);
                            HASHER.execute(
                                    () -> {
                                        String problem = null;
                                        try {
                                            if (!pins.authenticate(input, enroll))
                                                problem = "Incorrect app PIN.";
                                        } catch (IllegalArgumentException
                                                | IllegalStateException ex) {
                                            problem = ex.getMessage();
                                        } catch (Exception ex) {
                                            problem = "PIN verification unavailable.";
                                        } finally {
                                            Arrays.fill(input, '\0');
                                        }
                                        final String error = problem;
                                        runOnUiThread(
                                                () -> {
                                                    if (!foreground
                                                            || requested != epoch
                                                            || !d.isShowing()
                                                            || gate != d) return;
                                                    d.getButton(-1).setEnabled(true);
                                                    if (error != null) {
                                                        first.setText("");
                                                        first.setError(error);
                                                        return;
                                                    }
                                                    gate = null;
                                                    d.dismiss();
                                                    ok.run();
                                                    updateCapturePolicy();
                                                });
                                    });
                        });
    }
}
