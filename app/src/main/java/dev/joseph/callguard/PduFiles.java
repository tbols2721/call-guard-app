package dev.joseph.callguard;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.AtomicFile;

import java.io.*;
import java.util.UUID;

/** Android's MMS service receives a temporary grant for one opaque transport file. */
public final class PduFiles extends ContentProvider {
    private static final int MAX = 16 * 1024 * 1024;

    static File stage(Context c, String key, String mode) {
        UUID.fromString(key);
        if (!mode.equals("receive") && !mode.equals("send")) throw new IllegalArgumentException();
        return new File(c.getCacheDir(), "mms-" + mode + "-" + key);
    }

    static Uri uri(Context c, String key, String mode) {
        return new Uri.Builder()
                .scheme("content")
                .authority(c.getPackageName() + ".transport")
                .appendPath(mode)
                .appendPath(key)
                .build();
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int read;
        while ((read = input.read(buf)) != -1) {
            if ((long) out.size() + read > limit)
                throw new IOException("Message exceeds the size limit.");
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    static byte[] staged(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return read(in, MAX);
        }
    }

    private static AtomicFile archive(Context c, String id) {
        if (!id.matches("[A-Za-z0-9_-]{1,90}")) throw new IllegalArgumentException();
        return new AtomicFile(new File(c.getFilesDir(), "pdu-" + id));
    }

    static void save(Context c, String id, byte[] clear) throws IOException {
        AtomicFile file = archive(c, id);
        byte[] encrypted = MessageStore.seal("pdu:" + id, clear);
        FileOutputStream out = file.startWrite();
        try {
            out.write(encrypted);
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
    }

    static byte[] open(Context c, String id) throws IOException {
        return MessageStore.unseal("pdu:" + id, archive(c, id).readFully());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        java.util.List<String> p = uri.getPathSegments();
        if (p.size() != 2) throw new FileNotFoundException();
        File file = stage(getContext(), p.get(1), p.get(0));
        if (!file.isFile()) throw new FileNotFoundException();
        if ("send".equals(p.get(0)) && "r".equals(mode))
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        if ("receive".equals(p.get(0))
                && ("w".equals(mode)
                        || "wt".equals(mode)
                        || "rw".equals(mode)
                        || "rwt".equals(mode)))
            return ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE);
        throw new FileNotFoundException();
    }

    @Override
    public String getType(Uri u) {
        return "application/vnd.wap.mms-message";
    }

    @Override
    public Cursor query(Uri u, String[] a, String b, String[] d, String e) {
        return null;
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
