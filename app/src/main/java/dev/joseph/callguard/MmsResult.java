package dev.joseph.callguard;

import android.app.Activity;
import android.content.*;

import java.io.File;
import java.util.List;

public final class MmsResult extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i.getData() == null) return;
        List<String> path = i.getData().getPathSegments();
        if (path.size() != 2) return;
        String id = path.get(0), op = i.getData().getAuthority();
        File f = PduFiles.stage(c, path.get(1), op);
        boolean success = getResultCode() == Activity.RESULT_OK;
        PendingResult pending = goAsync();
        new Thread(
                        () -> {
                            synchronized (MmsInbox.class) {
                                try {
                                    MessageStore db = MessageStore.get(c);
                                    if ("send".equals(op)) {
                                        db.state(
                                                id,
                                                success
                                                        ? "Sent to carrier"
                                                        : "Carrier send failed");
                                        return;
                                    }
                                    if (!db.ownsDownload(id, path.get(1))) return;
                                    if (!success) {
                                        db.state(
                                                id,
                                                "Download failed. Retry before carrier expiry.");
                                        return;
                                    }
                                    MmsInbox.finishReceive(c, db.one(id), PduFiles.staged(f));
                                } catch (Exception e) {
                                    MessageStore.get(c).state(id, "MMS processing failed");
                                } finally {
                                    try {
                                        if ("receive".equals(op))
                                            MessageStore.get(c).endDownload(id, path.get(1));
                                    } finally {
                                        f.delete();
                                        pending.finish();
                                    }
                                }
                            }
                        },
                        "mms-result")
                .start();
    }
}
