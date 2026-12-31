package dev.joseph.callguard;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Private rows contain authenticated ciphertext. Bind each ciphertext to its unique message ID. */
final class MessageStore extends SQLiteOpenHelper {
    private static MessageStore instance;

    static synchronized MessageStore get(Context c) {
        if (instance == null) instance = new MessageStore(c.getApplicationContext());
        return instance;
    }

    private MessageStore(Context c) {
        super(c, "message_history_v1.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE messages (id TEXT PRIMARY KEY, stamp INTEGER NOT NULL, payload BLOB"
                    + " NOT NULL, state TEXT NOT NULL, public_uri TEXT, download_token TEXT,"
                    + " download_started INTEGER, parts INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX messages_time ON messages(stamp)");
        db.execSQL(
                "CREATE TABLE results (id TEXT NOT NULL, part INTEGER NOT NULL, success INTEGER NOT"
                    + " NULL, PRIMARY KEY(id,part))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int old, int next) {
        throw new IllegalStateException("Unsupported database version.");
    }

    private static synchronized SecretKey key() throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        String alias = "callguard.messages.aes.1";
        if (keys.containsAlias(alias)) return (SecretKey) keys.getKey(alias, null);
        KeyGenerator generator =
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(
                new KeyGenParameterSpec.Builder(
                                alias,
                                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build());
        return generator.generateKey();
    }

    static byte[] seal(String id, byte[] clear) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = cipher.doFinal(clear);
            byte[] iv = cipher.getIV();
            if (iv.length != 12) throw new IllegalStateException("Unexpected nonce size.");
            byte[] out = Arrays.copyOf(iv, 12 + ciphertext.length);
            System.arraycopy(ciphertext, 0, out, 12, ciphertext.length);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Secure storage is unavailable.", e);
        }
    }

    static byte[] unseal(String id, byte[] bytes) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, bytes, 0, 12));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(bytes, 12, bytes.length - 12);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot open secure storage.", e);
        }
    }

    static JSONObject payload(
            String address, String body, String section, boolean outgoing, int sub) {
        try {
            return new JSONObject()
                    .put("address", address)
                    .put("body", body)
                    .put("section", section)
                    .put("outgoing", outgoing)
                    .put("sub", sub);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    boolean add(String id, long stamp, JSONObject message, String state, int parts) {
        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("stamp", stamp);
        row.put("payload", seal(id, message.toString().getBytes(StandardCharsets.UTF_8)));
        row.put("state", state);
        row.put("parts", parts);
        SQLiteDatabase db = getWritableDatabase();
        try {
            db.insertOrThrow("messages", null, row);
            return true;
        } catch (android.database.sqlite.SQLiteConstraintException ex) {
            if (one(id) != null) return false;
            throw ex;
        }
    }

    static final class Item {
        final String id, state, publicUri;
        final JSONObject data;
        final long time;

        Item(Cursor c) {
            id = c.getString(0);
            time = c.getLong(1);
            state = c.getString(3);
            publicUri = c.getString(4);
            try {
                data = new JSONObject(new String(unseal(id, c.getBlob(2)), StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Could not open a stored message.", e);
            }
        }
    }

    private static final String[] COLUMNS = {"id", "stamp", "payload", "state", "public_uri"};

    List<Item> page(int offset) {
        ArrayList<Item> result = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .query(
                                "messages",
                                COLUMNS,
                                null,
                                null,
                                null,
                                null,
                                "stamp DESC, id DESC",
                                offset + ",30")) {
            while (c.moveToNext()) result.add(new Item(c));
        }
        return result;
    }

    Item one(String id) {
        try (Cursor c =
                getReadableDatabase()
                        .query("messages", COLUMNS, "id=?", new String[] {id}, null, null, null)) {
            return c.moveToFirst() ? new Item(c) : null;
        }
    }

    // Only already-retained inbound SMS can be moved out of Filtered. This does not
    // alter rules, send anything, download MMS, or write Android's shared SMS provider.
    static boolean canKeepFilteredSms(String state, String publicUri, JSONObject data) {
        return "Received".equals(state)
                && publicUri == null
                && data != null
                && "BLOCKED".equals(data.opt("section"))
                && Boolean.FALSE.equals(data.opt("outgoing"))
                && (!data.has("mms") || Boolean.FALSE.equals(data.opt("mms")))
                && data.opt("address") instanceof String
                && data.opt("body") instanceof String;
    }

    boolean keepFilteredSmsPrivately(String id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Item item;
            try (Cursor c =
                    db.query("messages", COLUMNS, "id=?", new String[] {id}, null, null, null)) {
                item = c.moveToFirst() ? new Item(c) : null;
            }
            if (item == null || !canKeepFilteredSms(item.state, item.publicUri, item.data)) {
                db.setTransactionSuccessful();
                return false;
            }
            item.data.put("section", "PRIVATE");
            ContentValues value = new ContentValues();
            value.put("payload", seal(id, item.data.toString().getBytes(StandardCharsets.UTF_8)));
            // Keep the original id, timestamp, received state, and all other data.
            // Duplicate SMS delivery continues to see a non-SHARED row.
            if (db.update("messages", value, "id=? AND public_uri IS NULL AND state=?",
                            new String[] {id, "Received"}) != 1)
                throw new IllegalStateException("Message changed. Reopen the folder.");
            db.setTransactionSuccessful();
            return true;
        } catch (org.json.JSONException ex) {
            throw new IllegalStateException("Message history could not be updated.", ex);
        } finally {
            db.endTransaction();
        }
    }

    boolean beginDownload(String id, String token) {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("download_token", token);
        v.put("download_started", now);
        v.put("state", "Download requested");
        return getWritableDatabase()
                        .update(
                                "messages",
                                v,
                                "id=? AND (download_token IS NULL OR download_started<?) AND state"
                                    + " NOT IN (?,?)",
                                new String[] {
                                    id,
                                    Long.toString(now - 600000),
                                    "MMS received",
                                    "Carrier data saved; unable to display"
                                })
                == 1;
    }

    boolean ownsDownload(String id, String token) {
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT 1 FROM messages WHERE id=? AND download_token=?",
                                new String[] {id, token})) {
            return c.moveToFirst();
        }
    }

    void endDownload(String id, String token) {
        ContentValues v = new ContentValues();
        v.putNull("download_token");
        v.putNull("download_started");
        getWritableDatabase()
                .update("messages", v, "id=? AND download_token=?", new String[] {id, token});
    }

    void replaceData(String id, JSONObject data, String status) {
        ContentValues v = new ContentValues();
        v.put("payload", seal(id, data.toString().getBytes(StandardCharsets.UTF_8)));
        v.put("state", status);
        getWritableDatabase().update("messages", v, "id=?", new String[] {id});
    }

    void state(String id, String status) {
        ContentValues v = new ContentValues();
        v.put("state", status);
        getWritableDatabase().update("messages", v, "id=?", new String[] {id});
    }

    void publicUri(String id, String uri) {
        ContentValues v = new ContentValues();
        v.put("public_uri", uri);
        getWritableDatabase().update("messages", v, "id=?", new String[] {id});
    }

    String partResult(String id, int part, boolean success) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("id", id);
            v.put("part", part);
            v.put("success", success);
            db.insertWithOnConflict("results", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            String result = null;
            try (Cursor c =
                    db.rawQuery(
                            "SELECT m.parts, COUNT(r.part), MIN(r.success) FROM messages m JOIN"
                                + " results r ON m.id=r.id WHERE m.id=? GROUP BY m.id",
                            new String[] {id})) {
                if (c.moveToFirst()) {
                    if (c.getInt(2) == 0) result = "Send failed or partial";
                    else if (c.getInt(0) == c.getInt(1)) result = "Sent to carrier";
                }
            }
            if (result != null) state(id, result);
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }
}
