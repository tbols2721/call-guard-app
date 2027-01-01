package dev.joseph.callguard;

import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.*;

import dev.joseph.callguard.mms.pdu.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.*;

abstract class InboxActivity extends OwnerActivity {
    private final java.util.concurrent.ExecutorService historyWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> pendingHistory;
    private final SharedPreferences.OnSharedPreferenceChangeListener rulesListener =
            (prefs, key) -> {
                if (ownerPresent() && BlockStore.rulesChanged(key)) lockNow();
            };
    private SharedPreferences observedRules;
    private Ui ui;
    private LinearLayout page;
    private String section = "SHARED", thread;
    private int offset;
    private String toDraft = "", bodyDraft = "";
    private boolean picking;
    private boolean restoreComposer;
    private Uri selected;
    private static final int PICK = 73;

    @Override
    protected void opened() {
        openInbox(getIntent());
    }

    final boolean returningToComposer() {
        return picking || restoreComposer;
    }

    void inboxNavigation(Ui ui, LinearLayout page) {}

    final void openInbox(Intent intent) {
        ui = new Ui(this);
        try {
            observedRules = new BlockStore(this).observeRules(rulesListener);
        } catch (BlockStore.StoreException unavailable) {
            page = ui.page();
            ui.header(page, "Messages unavailable", this::lockNow);
            inboxNavigation(ui, page);
            ui.text(page, unavailable.getMessage(), 16);
            return;
        }
        if (Intent.ACTION_SENDTO.equals(intent.getAction())
                && intent.getData() != null
                && java.util.Arrays.asList("sms", "smsto", "mms", "mmsto")
                        .contains(intent.getData().getScheme())) {
            Uri uri = intent.getData();
            String address = uri.getEncodedSchemeSpecificPart();
            if (address == null) address = "";
            int query = address.indexOf('?');
            toDraft = Uri.decode(query < 0 ? address : address.substring(0, query));
            bodyDraft = intent.getStringExtra("sms_body");
            if (bodyDraft == null && query >= 0) {
                Uri fields = Uri.parse("content://local/?" + address.substring(query + 1));
                bodyDraft = fields.getQueryParameter("body");
            }
            if (bodyDraft == null) bodyDraft = "";
            setIntent(new Intent());
            compose();
            return;
        }
        if (restoreComposer || selected != null || picking) {
            restoreComposer = false;
            compose();
            return;
        }
        list();
    }

    @Override
    protected void closed() {
        if (observedRules != null) {
            observedRules.unregisterOnSharedPreferenceChangeListener(rulesListener);
            observedRules = null;
        }
        cancelHistory();
        // Standard mode automatically reopens ordinary navigation. It must
        // never restore a protected-folder draft or deferred picker result
        // after the private session ends without another PIN.
        if (isStandardMode() && !"SHARED".equals(section)) {
            picking = false;
            restoreComposer = false;
            selected = null;
            toDraft = "";
            bodyDraft = "";
        }
        page = null;
        thread = null;
        offset = 0;
        section = "SHARED";
        if (!picking && !restoreComposer) {
            toDraft = "";
            bodyDraft = "";
            selected = null;
        }
    }

    private String sectionName(String s) {
        if ("BLOCKED".equals(s)) return "Filtered";
        return "PRIVATE".equals(s) ? "Private" : "Ordinary";
    }

    private void list() {
        page = ui.page();
        ui.header(
                page, thread == null ? sectionName(section) + " messages" : thread, this::lockNow);
        inboxNavigation(ui, page);
        ui.button(
                page,
                thread == null ? "Compose" : "Compose to this number",
                () -> {
                    toDraft = thread == null ? "" : thread;
                    bodyDraft = "";
                    selected = null;
                    compose();
                });
        if (thread == null) {
            for (String folder : new String[] {"SHARED", "PRIVATE", "BLOCKED"})
                if (!section.equals(folder))
                    ui.button(
                            page,
                            sectionName(folder) + " messages",
                            () -> {
                                Runnable open =
                                        () -> {
                                            section = folder;
                                            offset = 0;
                                            list();
                                        };
                                if ("SHARED".equals(folder)) { leaveSensitiveArea(); open.run(); }
                                else
                                    confirmSensitive("Open " + sectionName(folder) + " messages", open);
                            });
        } else
            ui.button(
                    page,
                    "Back to inbox",
                    () -> {
                        thread = null;
                        offset = 0;
                        list();
                    });
        ui.button(page, "Refresh", this::list);
        cancelHistory();
        final LinearLayout target = page;
        final String folder = section, address = thread;
        final int start = offset;
        TextView loading = ui.text(target, "Loading messages…", 15);
        pendingHistory =
                historyWorker.submit(() -> loadHistory(target, loading, folder, address, start));
    }

    private void loadHistory(
            LinearLayout target, TextView loading, String folder, String address, int start) {
        try {
            MessageStore db = MessageStore.get(this);
            List<MessageStore.Item> visible = new ArrayList<>();
            List<BlockStore.Entry> rules = new BlockStore(this).load();
            int scanned = start;
            boolean more;
            do {
                if (Thread.currentThread().isInterrupted()) return;
                List<MessageStore.Item> batch = db.page(scanned);
                int batchEnd = scanned + batch.size();
                for (MessageStore.Item item : batch) {
                    scanned++;
                    if (!folder.equals(
                                    TextPolicy.displayFolder(
                                            item.data.optString("section"),
                                            item.data.optString("address"),
                                            rules))
                            || (address != null && !address.equals(item.data.optString("address"))))
                        continue;
                    visible.add(item);
                    if (visible.size() == 30) break;
                }
                more = scanned < batchEnd || batch.size() == 30;
            } while (more && visible.size() < 30 && scanned - start < 300);
            int next = more ? scanned : -1;
            runOnUiThread(() -> showHistory(target, loading, visible, start, next));
        } catch (RuntimeException e) {
            runOnUiThread(
                    () -> {
                        if (ownerPresent() && page == target)
                            loading.setText("Message history unavailable.");
                    });
        }
    }

    private void showHistory(
            LinearLayout target,
            TextView loading,
            List<MessageStore.Item> visible,
            int start,
            int next) {
        if (!ownerPresent() || page != target) return;
        target.removeView(loading);
        for (MessageStore.Item item : visible) {
            String caption =
                    (item.data.optBoolean("outgoing") ? "To " : "From ")
                            + item.data.optString("address")
                            + " · "
                            + DateFormat.getDateTimeInstance().format(new Date(item.time));
            String id = item.id;
            ui.button(target, caption, () -> detail(id));
        }
        if (visible.isEmpty())
            ui.text(
                    target,
                    next >= 0 ? "No matching messages in this page." : "No messages here.",
                    15);
        if (next >= 0)
            ui.button(
                    target,
                    "Older messages",
                    () -> {
                        offset = next;
                        list();
                    });
        if (start != 0)
            ui.button(
                    target,
                    "Newest messages",
                    () -> {
                        offset = 0;
                        list();
                    });
    }

    private void cancelHistory() {
        if (pendingHistory != null) {
            pendingHistory.cancel(true);
            pendingHistory = null;
        }
    }

    @Override
    protected void onDestroy() {
        cancelHistory();
        historyWorker.shutdownNow();
        super.onDestroy();
    }

    private void detail(String id) {
        cancelHistory();
        try {
            MessageStore.Item item = MessageStore.get(this).one(id);
            if (item == null) {
                list();
                return;
            }
            // A completed MMS download can move a message to Filtered after the list was drawn.
            if (!section.equals(
                    TextPolicy.displayFolder(
                            item.data.optString("section"),
                            item.data.optString("address"),
                            new BlockStore(this).load()))) {
                list();
                ui.note("Message moved. Open its folder to view it.");
                return;
            }
            page = ui.page();
            String addr = item.data.optString("address");
            ui.header(
                    page,
                    (item.data.optBoolean("outgoing") ? "To " : "From ") + addr,
                    this::lockNow);
            inboxNavigation(ui, page);
            ui.text(page, sectionName(section) + " · " + item.state, 15);
            if (item.data.optBoolean("mms")) {
                try {
                    if (item.data.optBoolean("outgoing")
                            || "MMS received".equals(item.state)
                            || "Carrier data saved; unable to display".equals(item.state)) {
                        GenericPdu p = MmsInbox.parse(PduFiles.open(this, id));
                        if (p instanceof MultimediaMessagePdu) showParts((MultimediaMessagePdu) p);
                        else ui.text(page, "Carrier data could not be displayed.", 15);
                    } else {
                        // A pending row can predate the final sender and folder decision.
                        showNotice(item, id);
                    }
                } catch (FileNotFoundException e) {
                    showNotice(item, id);
                }
            } else ui.text(page, item.data.optString("body"), 18);
            if ("BLOCKED".equals(section)
                    && MessageStore.canKeepFilteredSms(item.state, item.publicUri, item.data)) {
                ui.text(
                        page,
                        "Keep this one SMS locally. Blocking rules stay unchanged. Nothing is sent"
                                + " or copied to Android's shared inbox.",
                        14);
                ui.button(
                        page,
                        "Keep this SMS in Private history",
                        () -> requirePin(
                                "Keep this SMS in Private history?",
                                () -> keepFilteredSms(id)));
            }
            ui.button(
                    page,
                    "View conversation",
                    () -> {
                        thread = addr;
                        offset = 0;
                        list();
                    });
            ui.button(
                    page,
                    "Reply",
                    () -> {
                        toDraft = addr;
                        bodyDraft = "";
                        selected = null;
                        compose();
                    });
            ui.button(page, "Back to messages", this::list);
        } catch (Exception e) {
            ui.note("Unable to open this message.");
        }
    }

    private void keepFilteredSms(String id) {
        // The fresh PIN prompt already verified the owner is still in the foreground.
        try {
            if (!MessageStore.get(this).keepFilteredSmsPrivately(id)) {
                list();
                ui.note("Message changed. Reopen the folder.");
                return;
            }
            section = "PRIVATE";
            thread = null;
            offset = 0;
            detail(id);
        } catch (RuntimeException e) {
            ui.note("Could not update message history.");
        }
    }

    private void showNotice(MessageStore.Item item, String id) {
        ui.text(page, item.data.optString("body"), 16);
        if (!"BLOCKED".equals(item.data.optString("section")) && item.data.has("url"))
            ui.button(
                    page,
                    "Retrieve from carrier",
                    () -> {
                        try {
                            MmsInbox.download(this, item);
                            detail(id);
                        } catch (Exception ex) {
                            ui.note(ex.getMessage());
                        }
                    });
    }

    private void showParts(MultimediaMessagePdu p) {
        PduBody parts = p.getBody();
        if (parts == null) return;
        for (int i = 0; i < parts.getPartsNum(); i++) {
            PduPart part = parts.getPart(i);
            String type = new String(part.getContentType(), StandardCharsets.US_ASCII);
            byte[] data = part.getData();
            if (data == null) continue;
            if ("text/plain".equalsIgnoreCase(type)) {
                java.nio.charset.Charset cs = StandardCharsets.UTF_8;
                try {
                    if (part.getCharset() > 0)
                        cs =
                                java.nio.charset.Charset.forName(
                                        CharacterSets.getMimeName(part.getCharset()));
                } catch (Exception ignored) {
                }
                ui.text(page, new String(data, cs), 17);
            } else if ("image/jpeg".equalsIgnoreCase(type) || "image/png".equalsIgnoreCase(type)) {
                BitmapFactory.Options b = new BitmapFactory.Options();
                b.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, b);
                if (b.outHeight <= 0 || b.outWidth <= 0) continue;
                int scale = 1;
                while (Math.max(b.outWidth, b.outHeight) / (long) scale > 1024) scale *= 2;
                b.inJustDecodeBounds = false;
                b.inSampleSize = scale;
                Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, b);
                if (bitmap != null) {
                    ImageView v = new ImageView(this);
                    v.setAdjustViewBounds(true);
                    v.setImageBitmap(bitmap);
                    v.setContentDescription("Attached image");
                    page.addView(v);
                }
            } else if (!"application/smil".equalsIgnoreCase(type))
                ui.text(page, "Stored attachment · " + type, 14);
        }
    }

    private void compose() {
        cancelHistory();
        page = ui.page();
        ui.header(page, "Compose", this::lockNow);
        inboxNavigation(ui, page);
        EditText to =
                ui.field(page, "Phone number(s), separated by commas", InputType.TYPE_CLASS_TEXT);
        to.setSingleLine(true);
        to.setFilters(new InputFilter[] {new InputFilter.LengthFilter(500)});
        to.setText(toDraft);
        EditText body =
                ui.field(
                        page,
                        "Message",
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        body.setMinLines(3);
        body.setFilters(new InputFilter[] {new InputFilter.LengthFilter(10000)});
        body.setText(bodyDraft);
        TextView feedback = ui.text(page, "", 15);
        feedback.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (selected != null) ui.text(page, "Image attached", 15);
        ui.button(
                page,
                "Attach JPEG or PNG",
                () -> {
                    toDraft = to.getText().toString();
                    bodyDraft = body.getText().toString();
                    picking = true;
                    Intent choose =
                            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("image/*")
                                    .putExtra(
                                            Intent.EXTRA_MIME_TYPES,
                                            new String[] {"image/jpeg", "image/png"});
                    try {
                        startActivityForResult(choose, PICK);
                    } catch (ActivityNotFoundException ex) {
                        picking = false;
                        ui.note("No image picker available.");
                    }
                });
        if (selected != null)
            ui.button(
                    page,
                    "Remove image",
                    () -> {
                        selected = null;
                        toDraft = to.getText().toString();
                        bodyDraft = body.getText().toString();
                        compose();
                    });
        ui.button(
                page,
                "Send",
                () -> {
                    final String rawTo = to.getText().toString(),
                            message = body.getText().toString();
                    final Uri img = selected;
                    try {
                        List<String> numbers = MmsInbox.recipients(rawTo);
                        TextPolicy.checkSend(this, new BlockStore(this).load(), numbers);
                        if (message.trim().isEmpty() && img == null) {
                            body.setError("Enter a message or attach an image.");
                            body.requestFocus();
                            return;
                        }
                        if (!SmsTransport.isDefault(this)) {
                            feedback.setText(
                                    "To send, select Call Guard under Android setup → Carrier"
                                            + " messages.");
                            return;
                        }
                        if (checkSelfPermission(android.Manifest.permission.SEND_SMS)
                                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            feedback.setText(
                                    "Allow SMS in Android setup → Review messaging permissions.");
                            return;
                        }
                        if (!android.telephony.SubscriptionManager.isValidSubscriptionId(
                                android.telephony.SubscriptionManager
                                        .getDefaultSmsSubscriptionId())) {
                            feedback.setText(
                                    "Select a default SIM for texts in Android Settings, then try"
                                            + " again.");
                            return;
                        }
                        feedback.setText("");
                        confirmAction(
                                "Send to " + String.join(", ", numbers) + "?",
                                true,
                                () -> {
                                    try {
                                        if (numbers.size() == 1 && img == null)
                                            SmsTransport.send(this, numbers.get(0), message);
                                        else {
                                            byte[] bytes = null;
                                            String mime = null;
                                            if (img != null) {
                                                try (InputStream in =
                                                        getContentResolver().openInputStream(img)) {
                                                    if (in == null)
                                                        throw new IOException(
                                                                "Unable to open image.");
                                                    bytes = PduFiles.read(in, 5 * 1024 * 1024);
                                                }
                                                BitmapFactory.Options opt =
                                                        new BitmapFactory.Options();
                                                opt.inJustDecodeBounds = true;
                                                BitmapFactory.decodeByteArray(
                                                        bytes, 0, bytes.length, opt);
                                                mime = opt.outMimeType;
                                                if (!"image/jpeg".equals(mime)
                                                        && !"image/png".equals(mime))
                                                    throw new IllegalArgumentException(
                                                            "Choose a JPEG or PNG image.");
                                            }
                                            MmsInbox.send(this, numbers, message, bytes, mime);
                                        }
                                        toDraft = "";
                                        bodyDraft = "";
                                        selected = null;
                                        thread = null;
                                        offset = 0;
                                        list();
                                        ui.note(
                                                "Submitted to Android. Check the message for"
                                                        + " carrier status.");
                                    } catch (Exception ex) {
                                        feedback.setText(
                                                ex.getMessage() == null
                                                        ? "Unable to send."
                                                        : ex.getMessage());
                                    }
                                });
                    } catch (RuntimeException ex) {
                        feedback.setText(ex.getMessage());
                        to.setError(ex.getMessage());
                    }
                });
        ui.button(
                page,
                "Cancel",
                () -> {
                    selected = null;
                    toDraft = "";
                    bodyDraft = "";
                    list();
                });
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PICK && picking) {
            picking = false;
            restoreComposer = true;
            if (result == RESULT_OK
                    && data != null
                    && data.getData() != null
                    && "content".equals(data.getData().getScheme())) selected = data.getData();
        }
    }
}
