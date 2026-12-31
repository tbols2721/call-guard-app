package dev.joseph.callguard;

import android.content.*;
import android.provider.Telephony;

import java.util.concurrent.*;

public class IncomingMessage extends BroadcastReceiver {
    private static final Executor WORK = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent i) {
        if (!SmsTransport.isDefault(context)) return;
        String action = i.getAction();
        if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(action)
                && !Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(action)) return;
        PendingResult result = goAsync();
        WORK.execute(
                () -> {
                    try {
                        if (Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(action))
                            SmsTransport.receive(context, i);
                        else MmsInbox.receive(context, i);
                        result.setResultCode(android.app.Activity.RESULT_OK);
                    } catch (Exception ex) {
                        result.setResultCode(Telephony.Sms.Intents.RESULT_SMS_GENERIC_ERROR);
                        MessageAlerts.generic(
                                context, "Message storage needs attention. Open Call Guard.");
                    } finally {
                        result.finish();
                    }
                });
    }
}
