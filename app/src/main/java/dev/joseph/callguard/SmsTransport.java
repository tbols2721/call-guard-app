package dev.joseph.callguard;

import android.app.PendingIntent;
import android.app.role.RoleManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionManager;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.UUID;

final class SmsTransport {
    static boolean isDefault(Context c) {
        RoleManager r = c.getSystemService(RoleManager.class);
        return r != null && r.isRoleHeld(RoleManager.ROLE_SMS);
    }

    static int subscription(Intent i) {
        android.os.Bundle b = i.getExtras();
        if (b != null)
            for (String key :
                    new String[] {SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, "subscription"}) {
                Object value = b.get(key);
                if (value instanceof Number) return ((Number) value).intValue();
            }
        return SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    }

    static TextPolicy.Route route(Context c, String address, BlockStore.Direction direction) {
        java.util.List<BlockStore.Entry> rules = new BlockStore(c).load();
        return direction == BlockStore.Direction.INBOUND
                ? TextPolicy.inboundRoute(rules, address)
                : TextPolicy.decide(rules, address, direction);
    }

    static String fingerprint(Intent i, String type) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(
                (type + "|" + subscription(i) + "|")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (i.hasExtra("pdus")) {
            Object[] pdus = (Object[]) i.getExtras().get("pdus");
            for (Object p : pdus) digest.update((byte[]) p);
        } else digest.update(i.getByteArrayExtra("data"));
        return android.util.Base64.encodeToString(
                digest.digest(),
                android.util.Base64.URL_SAFE
                        | android.util.Base64.NO_WRAP
                        | android.util.Base64.NO_PADDING);
    }

    static void receive(Context c, Intent i) throws Exception {
        SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(i);
        if (parts == null || parts.length == 0 || parts[0] == null)
            throw new IllegalArgumentException("Missing message.");
        String from = TextPolicy.sender(parts[0].getOriginatingAddress());
        StringBuilder body = new StringBuilder();
        for (SmsMessage part : parts) {
            if (part == null || !from.equals(TextPolicy.sender(part.getOriginatingAddress())))
                throw new IllegalArgumentException("Inconsistent message.");
            if (part.getMessageBody() != null) body.append(part.getMessageBody());
        }
        TextPolicy.Route route;
        try {
            route = route(c, from, BlockStore.Direction.INBOUND);
        } catch (RuntimeException ex) {
            route = TextPolicy.Route.BLOCKED;
        } // Retain privately if rules cannot be read.
        String id = fingerprint(i, "sms");
        long time = parts[0].getTimestampMillis();
        int sub = subscription(i);
        MessageStore db = MessageStore.get(c);
        boolean inserted =
                db.add(
                        id,
                        time,
                        MessageStore.payload(from, body.toString(), route.name(), false, sub),
                        "Received",
                        0);
        if (inserted && route == TextPolicy.Route.BLOCKED)
            AttemptLog.record(c, AttemptLog.Kind.IN_TEXT);
        MessageStore.Item saved = db.one(id);
        // A retry uses the original privacy decision. Never publish a previously private row.
        if (TextPolicy.canPublishIncoming(
                route, saved.data.optString("section"), saved.publicUri, isDefault(c))) {
            writeShared(c, saved, Telephony.Sms.MESSAGE_TYPE_INBOX);
            // A prior attempt may have saved the encrypted row but failed to copy it to the
            // provider. Alert after that copy succeeds, even on retry; an already-published
            // row has a URI and never enters this branch again.
            MessageAlerts.ordinary(c);
        }
    }

    private static void writeShared(Context c, MessageStore.Item item, int type) {
        if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
            // A process restart can occur between inserting the shared row and recording its URI.
            String where = "type=? AND address=? AND body=? AND date=?";
            String[] args = {
                Integer.toString(type),
                item.data.optString("address"),
                item.data.optString("body"),
                Long.toString(item.time)
            };
            if (item.data.optInt("sub", -1) >= 0) {
                where += " AND sub_id=?";
                args = java.util.Arrays.copyOf(args, 5);
                args[4] = Integer.toString(item.data.optInt("sub"));
            }
            try (android.database.Cursor cursor =
                    c.getContentResolver()
                            .query(
                                    Telephony.Sms.CONTENT_URI,
                                    new String[] {"_id"},
                                    where,
                                    args,
                                    null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    MessageStore.get(c)
                            .publicUri(
                                    item.id,
                                    android.content.ContentUris.withAppendedId(
                                                    Telephony.Sms.CONTENT_URI, cursor.getLong(0))
                                            .toString());
                    return;
                }
            }
        }
        ContentValues v = new ContentValues();
        v.put("address", item.data.optString("address"));
        v.put("body", item.data.optString("body"));
        v.put("date", item.time);
        v.put("read", type == Telephony.Sms.MESSAGE_TYPE_INBOX ? 0 : 1);
        v.put("type", type);
        int sub = item.data.optInt("sub", -1);
        if (sub >= 0) v.put("sub_id", sub);
        Uri uri = c.getContentResolver().insert(Telephony.Sms.CONTENT_URI, v);
        if (uri == null)
            throw new IllegalStateException("Android could not save the ordinary SMS.");
        MessageStore.get(c).publicUri(item.id, uri.toString());
    }

    static SmsManager manager(int sub) {
        if (!SubscriptionManager.isValidSubscriptionId(sub))
            throw new IllegalStateException("Select a default SMS SIM in Android Settings.");
        return SmsManager.getSmsManagerForSubscriptionId(sub);
    }

    static void send(Context c, String input, String body) {
        if (!isDefault(c))
            throw new IllegalStateException("Set Call Guard as the default SMS app first.");
        String to = TextPolicy.destination(input);
        TextPolicy.Route route = route(c, to, BlockStore.Direction.OUTBOUND);
        if (route == TextPolicy.Route.BLOCKED) {
            AttemptLog.record(c, AttemptLog.Kind.OUT_TEXT);
            throw new IllegalStateException("Outbound messages are blocked for this number.");
        }
        if (body.trim().isEmpty()) throw new IllegalArgumentException("Enter a message.");
        int sub = SubscriptionManager.getDefaultSmsSubscriptionId();
        SmsManager manager = manager(sub);
        ArrayList<String> parts = manager.divideMessage(body);
        if (parts.isEmpty() || parts.size() > 20)
            throw new IllegalArgumentException("Shorten the message to 20 SMS segments or fewer.");
        String id = UUID.randomUUID().toString();
        MessageStore db = MessageStore.get(c);
        db.add(
                id,
                System.currentTimeMillis(),
                MessageStore.payload(to, body, route.name(), true, sub),
                "Awaiting carrier result",
                parts.size());
        try {
            if (route == TextPolicy.Route.SHARED)
                writeShared(c, db.one(id), Telephony.Sms.MESSAGE_TYPE_OUTBOX);
            ArrayList<PendingIntent> callbacks = new ArrayList<>();
            for (int n = 0; n < parts.size(); n++) {
                Intent result =
                        new Intent(c, SentResult.class)
                                .setData(
                                        new Uri.Builder()
                                                .scheme("callguard")
                                                .authority("sent")
                                                .appendPath(id)
                                                .appendPath(Integer.toString(n))
                                                .build());
                callbacks.add(
                        PendingIntent.getBroadcast(
                                c,
                                0,
                                result,
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
            }
            if (parts.size() == 1) manager.sendTextMessage(to, null, body, callbacks.get(0), null);
            else manager.sendMultipartTextMessage(to, null, parts, callbacks, null);
        } catch (RuntimeException ex) {
            db.state(id, "Dispatch failed or unconfirmed");
            updateShared(c, id, Telephony.Sms.MESSAGE_TYPE_FAILED);
            throw ex;
        }
    }

    static void updateShared(Context c, String id, int type) {
        MessageStore.Item item = MessageStore.get(c).one(id);
        if (item != null && item.publicUri != null && isDefault(c)) {
            ContentValues v = new ContentValues();
            v.put("type", type);
            c.getContentResolver().update(Uri.parse(item.publicUri), v, null, null);
        }
    }
}
