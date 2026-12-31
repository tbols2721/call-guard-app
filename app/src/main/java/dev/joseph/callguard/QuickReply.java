package dev.joseph.callguard;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** The phone's decline-with-text action has no owner authentication. Send nothing. */
public final class QuickReply extends Service {
    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        MessageAlerts.generic(
                this, "Quick reply requires your app PIN. Open Call Guard to compose.");
        stopSelf(id);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
