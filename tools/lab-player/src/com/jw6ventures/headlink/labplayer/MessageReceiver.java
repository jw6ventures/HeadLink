package com.jw6ventures.headlink.labplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Alerting notifications for the emulator lab's flex tile (P7.8): POST with extras
 * "tag", "title" and "text" posts one on a default-importance channel, the lowest that
 * alerts; CANCEL with "tag" takes it away again, which is how the lab removes one "on the
 * phone". With the boolean "silent" an update alerts nobody (setOnlyAlertOnce), and with
 * "reply" the notification carries a messenger's inline reply action, whose use is logged by
 * length alone. With "group" it is a conversation of that group whose alert is left to the
 * group's summary, as Telegram posts one, and with "summary" too it is that summary. `cmd notification post` would do the first, but on this image its notifications
 * never reached the shade.
 */
public final class MessageReceiver extends BroadcastReceiver {
    static final String POST = "com.jw6ventures.headlink.labplayer.POST";
    static final String CANCEL = "com.jw6ventures.headlink.labplayer.CANCEL";
    /** This notification's own reply action, as the dashboard fires it. */
    private static final String REPLY = "com.jw6ventures.headlink.labplayer.REPLY";
    private static final String REPLY_TEXT = "text";
    private static final String CHANNEL = "lab-messages";

    @Override
    public void onReceive(Context context, Intent intent) {
        String tag = intent.getStringExtra("tag");
        if (tag == null) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Lab messages", NotificationManager.IMPORTANCE_DEFAULT));
        if (POST.equals(intent.getAction())) {
            Notification.Builder message = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle(intent.getStringExtra("title"))
                    .setContentText(intent.getStringExtra("text"))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setOnlyAlertOnce(intent.getBooleanExtra("silent", false));
            String group = intent.getStringExtra("group");
            if (group != null) {
                message.setGroup(group)
                        .setGroupSummary(intent.getBooleanExtra("summary", false))
                        .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
            }
            if (intent.getBooleanExtra("reply", false)) message.addAction(replyAction(context, tag));
            manager.notify(tag, 1, message.build());
            Log.i(PlayerService.TAG, "message posted");
        } else if (CANCEL.equals(intent.getAction())) {
            manager.cancel(tag, 1);
            Log.i(PlayerService.TAG, "message cancelled");
        } else if (REPLY.equals(intent.getAction())) {
            Bundle results = RemoteInput.getResultsFromIntent(intent);
            CharSequence text = results == null ? null : results.getCharSequence(REPLY_TEXT);
            Log.i(PlayerService.TAG, "reply to " + tag + " of " + (text == null ? 0 : text.length()) + " characters");
        }
    }

    private static Notification.Action replyAction(Context context, String tag) {
        Intent reply = new Intent(context, MessageReceiver.class).setAction(REPLY).putExtra("tag", tag);
        // Mutable, as a direct reply needs: the text is filled in when it is sent.
        PendingIntent sent = PendingIntent.getBroadcast(context, tag.hashCode(), reply,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        return new Notification.Action.Builder(null, "Reply", sent)
                .addRemoteInput(new RemoteInput.Builder(REPLY_TEXT).setLabel("Reply").build())
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                .build();
    }
}
