package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.NotificationManager;
import android.app.RemoteInput;
import android.content.*;
import org.json.JSONArray;

/** Handles inline reply and mark-as-read from message notifications. */
public final class NotifyReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (action == null) return;
    long chat = intent.getLongExtra("chat", 0), message = intent.getLongExtra("message", 0);
    if (chat == 0) return;
    android.os.Bundle input = RemoteInput.getResultsFromIntent(intent);
    CharSequence typed = input == null ? null : input.getCharSequence("reply");
    boolean reply = action.equals(NotifyService.REPLY);
    if (reply && (typed == null || typed.toString().trim().isEmpty())) return;
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    // TDLib is not kept running between checks, so it may have to be started first.
    PendingResult pending = goAsync();
    NotifyService.whenReady(
        context,
        8_000,
        td -> {
          if (td == null) {
            pending.finish(); // the notification stays, so nothing looks sent
            return;
          }
          if (!reply) {
            view(td, chat, message);
            nm.cancel(Long.hashCode(chat));
            pending.finish();
            return;
          }
          td.send(
              Requests.send(
                  chat,
                  0,
                  obj(
                      "inputMessageText",
                      "text",
                      obj("formattedText", "text", typed.toString(), "entities", new JSONArray()))),
              r -> {
                if (!type(r).equals("error")) {
                  view(td, chat, message);
                  nm.cancel(Long.hashCode(chat));
                }
                pending.finish();
              });
        });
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
