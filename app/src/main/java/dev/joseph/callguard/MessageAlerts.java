package dev.joseph.callguard;

import android.app.*;
import android.content.*;

final class MessageAlerts {
    static void ordinary(Context c) {
        generic(c, "Open Call Guard to read your messages.");
    }

    static void generic(Context c, String detail) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        String channel = "callguard_mail";
        manager.createNotificationChannel(
                new NotificationChannel(
                        channel, "Ordinary messages", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent inbox =
                PendingIntent.getActivity(
                        c,
                        0,
                        new Intent(c, MessagesActivity.class),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n =
                new Notification.Builder(c, channel)
                        .setSmallIcon(R.drawable.ic_launcher)
                        .setContentTitle("Call Guard")
                        .setContentText(detail)
                        .setAutoCancel(true)
                        .setVisibility(Notification.VISIBILITY_SECRET)
                        .setContentIntent(inbox);
        manager.notify(101, n.build());
    }
}
