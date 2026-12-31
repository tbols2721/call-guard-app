package dev.joseph.callguard;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class KeyboardSessionTest {
    private static final String PIN = "834620";

    @Before
    public void configurePin() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.HIDE_OVERLAY_WINDOWS);
        new PinStore(context).authenticate(PIN.toCharArray(), true);
    }

    private static EditText findField(View view, String hint) {
        if (view instanceof EditText && hint.contentEquals(((EditText) view).getHint()))
            return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText match = findField(group.getChildAt(i), hint);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static EditText field(Window window, String hint) {
        EditText input = findField(window.getDecorView(), hint);
        assertNotNull(hint, input);
        return input;
    }

    private void unlock(OwnerActivity app) throws InterruptedException {
        AlertDialog gate = ShadowAlertDialog.getLatestAlertDialog();
        field(gate.getWindow(), "App PIN").setText(PIN);
        gate.getButton(-1).performClick();
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!app.ownerPresent() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(15);
        }
        assertTrue(app.ownerPresent());
    }

    private void checkTyping(OwnerActivity app, EditText input, String text) {
        assertTrue(input.requestFocus());
        InputConnection keyboard = input.onCreateInputConnection(new EditorInfo());
        assertNotNull(keyboard);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(50));
        assertTrue(keyboard.commitText(text, 1));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11));
        assertTrue("Active typing must keep this session open.", app.ownerPresent());
        assertEquals(text, input.getText().toString());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(50));
        assertFalse("Inactivity must still lock the app.", app.ownerPresent());
    }

    @Test
    public void softKeyboardEditsKeepComposerOpenUntilItIsIdle() throws Exception {
        Intent compose = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:+12025550121"));
        MessagesActivity app =
                Robolectric.buildActivity(MessagesActivity.class, compose).setup().get();
        unlock(app);
        checkTyping(app, field(app.getWindow(), "Message"), "Still composing");
    }

    @Test
    public void typingInConfirmationDialogKeepsSessionUntilItIsIdle() throws Exception {
        MainActivity app = Robolectric.buildActivity(MainActivity.class).setup().get();
        unlock(app);
        app.requirePin(
                "Confirm the action",
                () -> fail("An unsubmitted PIN must not run this action."));
        AlertDialog confirmation = ShadowAlertDialog.getLatestAlertDialog();
        checkTyping(app, field(confirmation.getWindow(), "App PIN"), "23");
        assertFalse(confirmation.isShowing());
    }
}
