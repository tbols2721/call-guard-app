package dev.joseph.callguard;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.widget.LinearLayout;
import android.widget.Switch;

import dev.joseph.callguard.BlockStore.Entry;
import dev.joseph.callguard.BlockStore.SenderReport;

/** User-reported Google Messages state. Call and SMS services never consult these records. */
final class GoogleSenderControls {
    static final String PACKAGE = "com.google.android.apps.messaging";
    private final MainActivity owner;
    private final Ui ui;
    private final BlockStore store;
    private final Runnable refresh;

    GoogleSenderControls(MainActivity owner, Ui ui, BlockStore store, Runnable refresh) {
        this.owner = owner;
        this.ui = ui;
        this.store = store;
        this.refresh = refresh;
    }

    void addTo(LinearLayout card, Entry rule) {
        if (rule.numbers.size() == 1) {
            controls(card, rule, rule.e164, () -> {});
            return;
        }
        ui.button(
                card,
                "Google Messages sender blocks",
                () ->
                        owner.present(
                                new AlertDialog.Builder(owner)
                                        .setTitle("Choose a number")
                                        .setItems(
                                                rule.numbers.toArray(new String[0]),
                                                (dialog, index) ->
                                                        numberDialog(rule, rule.numbers.get(index)))
                                        .setNegativeButton("Cancel", null)
                                        .create()));
    }

    private void numberDialog(Entry rule, String number) {
        LinearLayout body = ui.column();
        AlertDialog dialog =
                new AlertDialog.Builder(owner)
                        .setTitle(number)
                        .setView(body)
                        .setNegativeButton("Done", null)
                        .create();
        controls(body, rule, number, dialog::dismiss);
        owner.present(dialog);
    }

    private void controls(LinearLayout body, Entry rule, String number, Runnable close) {
        SenderReport report = store.senderReport(number);
        boolean pending =
                report == SenderReport.AWAITING_BLOCK || report == SenderReport.AWAITING_UNBLOCK;
        boolean blocked = report == SenderReport.REPORTED_BLOCKED;
        String label = "Block sender in Google Messages";
        if (pending) {
            ui.text(body, "Google Messages sender block", 16);
            boolean block = report == SenderReport.AWAITING_BLOCK;
            ui.text(
                    body,
                    "Awaiting your confirmation. Did you "
                            + (block ? "block" : "unblock")
                            + " this sender in Google Messages?",
                    14);
            ui.button(
                    body,
                    block ? "I blocked this sender" : "I unblocked this sender",
                    () -> {
                        close.run();
                        owner.confirmOwner(
                                "Record your update for " + number + "?",
                                () -> {
                                    change(
                                            rule,
                                            number,
                                            report,
                                            block
                                                    ? SenderReport.REPORTED_BLOCKED
                                                    : SenderReport.REPORTED_UNBLOCKED);
                                    refresh.run();
                                });
                    });
            ui.button(
                    body,
                    "Leave status unknown",
                    () -> {
                        close.run();
                        owner.confirmOwner(
                                "Clear this reminder for " + number + "?",
                                () -> {
                                    change(rule, number, report, SenderReport.UNKNOWN);
                                    refresh.run();
                                });
                    });
            ui.button(
                    body,
                    "Reopen Google Messages",
                    () -> {
                        close.run();
                        instructions(rule, number, report, block);
                    });
            return;
        }
        Switch toggle = ui.toggle(body, label, blocked);
        toggle.setContentDescription(label + " for " + number + " (manual)");
        String status =
                report == SenderReport.UNKNOWN
                        ? "Status unknown."
                        : blocked ? "Last marked blocked by you." : "Last marked unblocked by you.";
        ui.text(body, status + " You make the change in Google Messages.", 14);
        toggle.setOnClickListener(
                v -> {
                    boolean requested = toggle.isChecked();
                    toggle.setChecked(blocked);
                    close.run();
                    instructions(rule, number, report, requested);
                });
    }

    private void instructions(Entry rule, String number, SenderReport report, boolean block) {
        if (!PACKAGE.equals(Telephony.Sms.getDefaultSmsPackage(owner))) {
            owner.present(
                    new AlertDialog.Builder(owner)
                            .setTitle("Google Messages is not the default")
                            .setMessage(
                                    "This control is available when Google Messages is your default"
                                        + " SMS app. To use it, choose Messages in Settings → Apps"
                                        + " → Default apps → SMS app.")
                            .setPositiveButton("Done", null)
                            .create());
            return;
        }
        String steps =
                block
                        ? "Open Details and choose Block. You can also go back to the conversation"
                              + " list, press and hold the conversation and tap Block. Spam"
                              + " reporting is optional. A blank draft does not need to be sent."
                        : "In Google Messages, open your profile → Spam & blocked, select this"
                                + " sender and tap Unblock.";
        AlertDialog.Builder dialog =
                new AlertDialog.Builder(owner)
                        .setTitle((block ? "Block " : "Unblock ") + number + " in Google Messages?")
                        .setMessage(
                                steps
                                        + "\n\n"
                                        + "Return to this rule to record what you did. This sender"
                                        + " control cannot enforce an outgoing text block."
                                        + (block && rule.privateMessages
                                                ? "\n\n"
                                                        + "Opening this number makes it visible to"
                                                        + " Google Messages."
                                                : ""))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton(
                                "Open Google Messages",
                                (d, w) ->
                                        owner.confirmOwner(
                                                "Open Google Messages for " + number + "?",
                                                () -> open(rule, number, report, block)));
        if (report == SenderReport.UNKNOWN && block)
            dialog.setNeutralButton(
                    "Unblock instead", (d, w) -> instructions(rule, number, report, false));
        owner.present(dialog.create());
    }

    private void open(Entry rule, String number, SenderReport previous, boolean block) {
        if (!PACKAGE.equals(Telephony.Sms.getDefaultSmsPackage(owner))) {
            ui.note("The default SMS app changed. Open the rule again.");
            return;
        }
        Intent intent =
                block
                        ? new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
                        : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setPackage(PACKAGE);
        SenderReport waiting = block ? SenderReport.AWAITING_BLOCK : SenderReport.AWAITING_UNBLOCK;
        if (!change(rule, number, previous, waiting)) {
            refresh.run();
            return;
        }
        try {
            owner.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            if (change(rule, number, waiting, previous)) ui.note("Could not open Google Messages.");
        }
        refresh.run();
    }

    private boolean change(Entry rule, String number, SenderReport before, SenderReport after) {
        try {
            store.changeSenderReport(rule, number, before, after);
            return true;
        } catch (BlockStore.StoreException ex) {
            ui.note(ex.getMessage());
            return false;
        }
    }
}
