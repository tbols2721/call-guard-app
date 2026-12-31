package dev.joseph.callguard;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.provider.Telephony;
import android.service.notification.StatusBarNotification;

import dev.joseph.callguard.mms.pdu.*;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** Offline WAP push and retrieval fixtures on the disposable device used by DeviceChecks. */
final class MmsRoutingChecks {
    private static final String ORDINARY = "+12025550181";
    private static final String PRIVATE = "+12025550182";
    private static final String FILTERED = "+12025550183";

    static void run(Context context) throws Exception {
        BlockStore rules = new BlockStore(context);
        rules.add("MMS private fixture", PRIVATE, "US", false, false, true);
        try {
            rules.add("MMS filtered fixture", FILTERED, "US", false, true, false);
            try {
                check(context, ORDINARY, ORDINARY, ORDINARY, "SHARED", "SHARED");
                check(context, PRIVATE, ORDINARY, ORDINARY, "PRIVATE", "PRIVATE");
                check(context, ORDINARY, PRIVATE, ORDINARY, "SHARED", "PRIVATE");
                check(context, ORDINARY, ORDINARY, PRIVATE, "SHARED", "PRIVATE");
                check(context, ORDINARY, FILTERED, ORDINARY, "SHARED", "BLOCKED");
                check(context, FILTERED, null, ORDINARY, "BLOCKED", "BLOCKED");
            } finally {
                rules.change(BlockStore.find(rules.load(), FILTERED), null);
            }
        } finally {
            rules.change(BlockStore.find(rules.load(), PRIVATE), null);
        }
    }

    private static void check(
            Context context,
            String noticeFrom,
            String sender,
            String member,
            String noticeFolder,
            String finalFolder)
            throws Exception {
        NotificationManager alerts = context.getSystemService(NotificationManager.class);
        alerts.cancel(101);
        awaitAlert(alerts, false);
        MessageStore db = MessageStore.get(context);
        // No subscription is provided. The app saves the notice and cannot auto-download.
        Intent notice = notification(noticeFrom);
        String id = SmsTransport.fingerprint(notice, "mms");
        try {
            MmsInbox.receive(context, notice);
            MmsInbox.receive(context, notice);
            MessageStore.Item row = db.one(id);
            require(
                    row != null && noticeFolder.equals(row.data.getString("section")),
                    "Notice folder");
            require(!hasAlert(alerts), "Unverified notice posted an alert");
            if (sender == null) {
                require("Filtered MMS notice".equals(row.state), "Blocked notice state");
                try {
                    MmsInbox.download(context, row);
                    throw new AssertionError("Blocked notice accepted for retrieval");
                } catch (IllegalStateException e) {
                    require(e.getMessage().contains("blocked"), "Blocked download explanation");
                }
            } else {
                byte[] pdu = retrieval(context, sender, member);
                MmsInbox.finishReceive(context, row, pdu);
                row = db.one(id);
                require(finalFolder.equals(row.data.getString("section")), "Retrieved folder");
                require(row.publicUri == null, "MMS history must remain app-local");
                if (!"BLOCKED".equals(finalFolder))
                    require(
                            Arrays.equals(pdu, PduFiles.open(context, id)),
                            "Encrypted MMS round trip");
            }
            if ("BLOCKED".equals(finalFolder)) {
                try {
                    PduFiles.open(context, id);
                    throw new AssertionError("Retained contents for blocked MMS");
                } catch (FileNotFoundException expected) {
                    // Only the encrypted notice should exist.
                }
            }
            awaitAlert(alerts, "SHARED".equals(finalFolder));
        } finally {
            alerts.cancel(101);
            context.deleteFile("pdu-" + id);
            db.getWritableDatabase().delete("messages", "id=?", new String[] {id});
        }
    }

    private static Intent notification(String sender) {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        octets(wire, 0x8c, 0x82, 0x98); // Notification-ind and transaction ID.
        text(wire, UUID.randomUUID().toString());
        octets(wire, 0x8d, 0x91, 0x89, sender.length() + 2, 0x80); // Version and From address.
        text(wire, sender);
        octets(
                wire, 0x8a, 0x80, 0x8e, 1, 16, 0x88, 3, 0x81, 1, 60,
                0x83); // Class, size, expiry, URL.
        text(wire, "http://mms.example.invalid/offline");
        return new Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION)
                .putExtra("data", wire.toByteArray());
    }

    private static byte[] retrieval(Context c, String from, String member) throws Exception {
        RetrieveConf message = new RetrieveConf();
        message.setTransactionId(ascii("offline"));
        message.setMmsVersion(PduHeaders.CURRENT_MMS_VERSION);
        message.setDate(1700000000L);
        message.setFrom(new EncodedStringValue(from));
        message.addTo(new EncodedStringValue(member));
        message.setContentType(ascii("application/vnd.wap.multipart.related"));
        PduPart part = new PduPart();
        part.setContentType(ascii("text/plain"));
        part.setContentLocation(ascii("fixture.txt"));
        part.setData(ascii("synthetic MMS"));
        PduBody body = new PduBody();
        body.addPart(part);
        message.setBody(body);
        return new PduComposer(c, message).make();
    }

    private static boolean hasAlert(NotificationManager alerts) {
        for (StatusBarNotification alert : alerts.getActiveNotifications())
            if (alert.getId() == 101) return true;
        return false;
    }

    private static void awaitAlert(NotificationManager alerts, boolean wanted) {
        long deadline = SystemClock.uptimeMillis() + 4000;
        while (hasAlert(alerts) != wanted && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(50);
        require(
                hasAlert(alerts) == wanted,
                wanted ? "Missing ordinary MMS notification" : "Unexpected MMS notification");
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static void text(ByteArrayOutputStream wire, String text) {
        byte[] value = ascii(text);
        wire.write(value, 0, value.length);
        wire.write(0);
    }

    private static void octets(ByteArrayOutputStream wire, int... octets) {
        for (int octet : octets) wire.write(octet);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
