package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.NotificationManager;
import android.app.RemoteInput;
import android.content.*;
import org.json.JSONArray;

/** Handles inline reply, mark-as-read and dismissal from message notifications. */
public final class NotifyReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (action == null) return;
    long chat = intent.getLongExtra("chat", 0), message = intent.getLongExtra("message", 0);
    int group = intent.getIntExtra("group", 0);
    long notification = intent.getLongExtra("notification", 0);
    if (chat == 0) return;
    Telegram td;
    try {
      td = Telegram.instance();
    } catch (LinkageError e) {
      return;
    }
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (action.equals(NotifyService.REPLY)) {
      android.os.Bundle input = RemoteInput.getResultsFromIntent(intent);
      CharSequence text = input == null ? null : input.getCharSequence("reply");
      if (text == null || text.toString().trim().isEmpty()) return;
      td.send(
          Requests.send(
              chat,
              0,
              obj(
                  "inputMessageText",
                  "text",
                  obj("formattedText", "text", text.toString(), "entities", new JSONArray()))),
          r -> {
            if (type(r).equals("error")) return;
            view(td, chat, message);
            td.send(obj("removeNotificationGroup", "notification_group_id", group, "max_notification_id", notification), x -> {});
            nm.cancel(group);
          });
    } else if (action.equals(NotifyService.READ)) {
      view(td, chat, message);
      td.send(obj("removeNotificationGroup", "notification_group_id", group, "max_notification_id", notification), x -> {});
      nm.cancel(group);
    } else if (action.equals(NotifyService.DISMISS)) {
      td.send(obj("removeNotificationGroup", "notification_group_id", group, "max_notification_id", notification), x -> {});
    }
  }

  private static void view(Telegram td, long chat, long message) {
    if (message == 0) return;
    td.send(
        obj(
            "viewMessages",
            "chat_id",
            chat,
            "message_ids",
            new JSONArray().put(message),
            "source",
            obj("messageSourceNotification"),
            "force_read",
            true),
        r -> {});
  }
}
