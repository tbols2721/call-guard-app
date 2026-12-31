package dev.joseph.callguard;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;

import dev.joseph.callguard.mms.pdu.*;

import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class MmsInbox {
    static GenericPdu parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 16 * 1024 * 1024) return null;
        try {
            return new PduParser(bytes, true).parse();
        } catch (RuntimeException e) {
            return null;
        }
    }

    static void receive(Context c, Intent intent) throws Exception {
        byte[] raw = intent.getByteArrayExtra("data");
        if (raw == null || raw.length > 65536) throw new IOException("Invalid MMS notification.");
        String id = SmsTransport.fingerprint(intent, "mms");
        int sub = SmsTransport.subscription(intent);
        GenericPdu parsed = parse(raw);
        if (parsed != null && !(parsed instanceof NotificationInd))
            return; // Carrier status reports.
        NotificationInd notice = (NotificationInd) parsed;
        String from =
                notice == null || notice.getFrom() == null
                        ? "Unknown sender"
                        : TextPolicy.sender(notice.getFrom().getString());
        TextPolicy.Route route;
        try {
            route = inboundRoute(new BlockStore(c).load(), from);
        } catch (RuntimeException ex) {
            route = TextPolicy.Route.BLOCKED;
        }
        JSONObject data =
                MessageStore.payload(from, "Carrier multimedia message", route.name(), false, sub);
        data.put("mms", true);
        data.put("notice", android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP));
        if (notice != null && notice.getContentLocation() != null) {
            String url = new String(notice.getContentLocation(), StandardCharsets.ISO_8859_1);
            if (url.endsWith("=")
                    && notice.getTransactionId() != null
                    && SubscriptionManager.isValidSubscriptionId(sub)
                    && SmsTransport.manager(sub)
                            .getCarrierConfigValues()
                            .getBoolean(SmsManager.MMS_CONFIG_APPEND_TRANSACTION_ID)) {
                url += new String(notice.getTransactionId(), StandardCharsets.ISO_8859_1);
            }
            data.put("url", url);
        }
        boolean inserted =
                MessageStore.get(c)
                        .add(
                                id,
                                System.currentTimeMillis(),
                                data,
                                route == TextPolicy.Route.BLOCKED
                                        ? "Filtered MMS notice"
                                        : data.has("url")
                                                ? "Available from carrier"
                                                : "Unrecognized carrier notice",
                                0);

        if (inserted && route == TextPolicy.Route.BLOCKED)
            AttemptLog.record(c, AttemptLog.Kind.IN_TEXT);
        if (inserted
                && route != TextPolicy.Route.BLOCKED
                && notice != null
                && data.has("url")
                && !"Unknown sender".equals(from)
                && notice.getMessageSize() <= 16 * 1024 * 1024
                && sub >= 0) {
            try {
                android.telephony.TelephonyManager tel =
                        c.getSystemService(android.telephony.TelephonyManager.class);
                if (tel != null && !tel.createForSubscriptionId(sub).isNetworkRoaming())
                    download(c, MessageStore.get(c).one(id));
            } catch (Exception ignored) {
                /* Keep the encrypted notice for a manual retry. */
            }
        }
    }

    static TextPolicy.Route inboundRoute(List<BlockStore.Entry> rules, String from) {
        return "Unknown sender".equals(from)
                ? TextPolicy.Route.PRIVATE
                : TextPolicy.decide(rules, from, BlockStore.Direction.INBOUND);
    }

    private static boolean hasPrivateMember(
            List<BlockStore.Entry> rules, EncodedStringValue[] numbers) {
        if (numbers == null) return false;
        for (EncodedStringValue value : numbers) {
            BlockStore.Entry rule = BlockStore.find(rules, TextPolicy.sender(value.getString()));
            if (rule != null && rule.privateMessages) return true;
        }
        return false;
    }

    static TextPolicy.Route receivedRoute(
            List<BlockStore.Entry> rules,
            String originalSection,
            String noticeFrom,
            String actualFrom,
            RetrieveConf message) {
        TextPolicy.Route notice = inboundRoute(rules, noticeFrom);
        TextPolicy.Route sender = inboundRoute(rules, actualFrom);
        if ("BLOCKED".equals(originalSection)
                || notice == TextPolicy.Route.BLOCKED
                || sender == TextPolicy.Route.BLOCKED) return TextPolicy.Route.BLOCKED;
        if (!"SHARED".equals(originalSection)
                || notice == TextPolicy.Route.PRIVATE
                || sender == TextPolicy.Route.PRIVATE
                || message == null
                || hasPrivateMember(rules, message.getTo())
                || hasPrivateMember(rules, message.getCc())) return TextPolicy.Route.PRIVATE;
        return TextPolicy.Route.SHARED;
    }

    static void finishReceive(Context c, MessageStore.Item item, byte[] bytes) throws Exception {
        GenericPdu parsed = parse(bytes);
        RetrieveConf message = parsed instanceof RetrieveConf ? (RetrieveConf) parsed : null;
        String from =
                TextPolicy.sender(
                        message == null || message.getFrom() == null
                                ? null
                                : message.getFrom().getString());
        String noticeFrom = item.data.getString("address");
        String noticeSection = item.data.getString("section");
        TextPolicy.Route route;
        try {
            route =
                    receivedRoute(
                            new BlockStore(c).load(), noticeSection, noticeFrom, from, message);
        } catch (RuntimeException ex) {
            route = TextPolicy.Route.BLOCKED;
        }
        if (!"Unknown sender".equals(from)) item.data.put("address", from);
        item.data.put("section", route.name());
        MessageStore db = MessageStore.get(c);
        if (route == TextPolicy.Route.BLOCKED) {
            db.replaceData(item.id, item.data, "Filtered MMS notice");
            if (!"BLOCKED".equals(noticeSection)) AttemptLog.record(c, AttemptLog.Kind.IN_TEXT);
            return;
        }
        PduFiles.save(c, item.id, bytes);
        db.replaceData(
                item.id,
                item.data,
                message == null ? "Carrier data saved; unable to display" : "MMS received");
        if (route == TextPolicy.Route.SHARED && SmsTransport.isDefault(c))
            MessageAlerts.ordinary(c);
    }

    static synchronized void download(Context c, MessageStore.Item item) throws Exception {
        if (!SmsTransport.isDefault(c))
            throw new IllegalStateException("Call Guard needs the SMS role.");
        if ("BLOCKED".equals(item.data.optString("section"))
                || SmsTransport.route(
                                c, item.data.optString("address"), BlockStore.Direction.INBOUND)
                        == TextPolicy.Route.BLOCKED)
            throw new IllegalStateException("Inbound MMS is blocked.");
        String url = item.data.optString("url");
        Uri target = Uri.parse(url);
        if (!("http".equalsIgnoreCase(target.getScheme())
                        || "https".equalsIgnoreCase(target.getScheme()))
                || target.getHost() == null
                || target.getUserInfo() != null)
            throw new IllegalStateException("No supported carrier download address.");
        int sub = item.data.optInt("sub", -1);
        if (sub < 0) sub = SubscriptionManager.getDefaultSmsSubscriptionId();
        String token = UUID.randomUUID().toString();
        File file = PduFiles.stage(c, token, "receive");
        MessageStore db = MessageStore.get(c);
        if (!db.beginDownload(item.id, token))
            throw new IllegalStateException("Download is already complete or in progress.");
        try {
            if (!file.createNewFile()) throw new IOException("Could not prepare download.");
            PendingIntent done = callback(c, item.id, token, "receive");
            SmsTransport.manager(sub)
                    .downloadMultimediaMessage(
                            c, url, PduFiles.uri(c, token, "receive"), null, done);
        } catch (Exception ex) {
            file.delete();
            db.state(item.id, "Download could not start. Retry before carrier expiry.");
            db.endDownload(item.id, token);
            throw ex;
        }
    }

    static PendingIntent callback(Context c, String id, String token, String op) {
        Intent i =
                new Intent(c, MmsResult.class)
                        .setData(
                                new Uri.Builder()
                                        .scheme("callguard")
                                        .authority(op)
                                        .appendPath(id)
                                        .appendPath(token)
                                        .build());
        return PendingIntent.getBroadcast(
                c, 0, i, PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
    }

    static List<String> recipients(String input) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String token : input.split("[;,]", -1)) result.add(TextPolicy.destination(token));
        if (result.isEmpty() || result.size() > 10)
            throw new IllegalArgumentException("Enter 1–10 complete numbers.");
        return new ArrayList<>(result);
    }

    static void send(Context c, List<String> recipients, String text, byte[] picture, String mime)
            throws Exception {
        if (!SmsTransport.isDefault(c))
            throw new IllegalStateException("Call Guard needs the SMS role.");
        List<BlockStore.Entry> rules = new BlockStore(c).load();
        TextPolicy.checkSend(c, rules, recipients);
        int sub = SubscriptionManager.getDefaultSmsSubscriptionId();
        SmsManager manager = SmsTransport.manager(sub);
        SendReq request = new SendReq();
        for (String to : recipients) request.addTo(new EncodedStringValue(to));
        request.setDate(System.currentTimeMillis() / 1000L);
        PduBody body = new PduBody();
        if (!text.trim().isEmpty())
            body.addPart(part("text/plain", "text.txt", text.getBytes(StandardCharsets.UTF_8)));
        if (picture != null)
            body.addPart(
                    part(mime, "image" + ("image/png".equals(mime) ? ".png" : ".jpg"), picture));
        if (body.getPartsNum() == 0)
            throw new IllegalArgumentException("Enter a message or attach an image.");
        request.setBody(body);
        byte[] bytes = new PduComposer(c, request).make();
        int max =
                manager.getCarrierConfigValues()
                        .getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 300 * 1024);
        if (bytes == null || bytes.length > max)
            throw new IllegalArgumentException("Message exceeds the carrier’s MMS size limit.");
        String id = UUID.randomUUID().toString(), token = UUID.randomUUID().toString();
        String address = String.join(", ", recipients);
        JSONObject data =
                MessageStore.payload(
                                address,
                                text,
                                TextPolicy.displayFolder("SHARED", address, rules),
                                true,
                                sub)
                        .put("mms", true);
        MessageStore db = MessageStore.get(c);
        PduFiles.save(c, id, bytes);
        db.add(id, System.currentTimeMillis(), data, "Awaiting carrier result", 1);
        File file = PduFiles.stage(c, token, "send");
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            manager.sendMultimediaMessage(
                    c, PduFiles.uri(c, token, "send"), null, null, callback(c, id, token, "send"));
        } catch (Exception e) {
            file.delete();
            db.state(id, "Dispatch failed or unconfirmed");
            throw e;
        }
    }

    private static PduPart part(String mime, String name, byte[] data) {
        PduPart p = new PduPart();
        p.setContentType(mime.getBytes(StandardCharsets.US_ASCII));
        p.setContentLocation(name.getBytes(StandardCharsets.US_ASCII));
        p.setContentId(name.getBytes(StandardCharsets.US_ASCII));
        p.setName(name.getBytes(StandardCharsets.US_ASCII));
        if ("text/plain".equals(mime)) p.setCharset(106);
        p.setData(data);
        return p;
    }
}
