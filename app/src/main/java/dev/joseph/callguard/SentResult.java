package dev.joseph.callguard;

import android.app.Activity;
import android.content.*;
import android.provider.Telephony;

import java.util.List;

public final class SentResult extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i.getData() == null) return;
        List<String> path = i.getData().getPathSegments();
        if (path.size() != 2) return;
        String status =
                MessageStore.get(c)
                        .partResult(
                                path.get(0),
                                Integer.parseInt(path.get(1)),
                                getResultCode() == Activity.RESULT_OK);
        if (status != null)
            SmsTransport.updateShared(
                    c,
                    path.get(0),
                    "Sent to carrier".equals(status)
                            ? Telephony.Sms.MESSAGE_TYPE_SENT
                            : Telephony.Sms.MESSAGE_TYPE_FAILED);
    }
}
