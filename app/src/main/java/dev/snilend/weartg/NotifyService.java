package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.*;
import java.util.function.Consumer;
import org.json.*;

/**
 * Looks for new incoming messages every few minutes and notifies about them without their text.
 * Nothing stays running between checks: there is no ongoing notification and no chat monitoring.
 */
public final class NotifyService extends JobService {
  static final String CHANNEL = "messages",
      REPLY = "dev.snilend.weartg.REPLY",
      READ = "dev.snilend.weartg.READ";
  private static final int JOB = 5001;
  private static final long INTERVAL = 5 * 60_000L;
  private static final int CHATS = 40;

  private final Handler ui = new Handler(Looper.getMainLooper());
  private boolean stopped;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("notify", MODE_PRIVATE);
  }

  static boolean enabled(Context c) {
    return prefs(c).getBoolean("on", false);
  }

  static void set(Context c, boolean on) {
    // Only what arrives from now on is announced, not the unread backlog.
    prefs(c).edit().clear().putBoolean("on", on).putLong("since", System.currentTimeMillis() / 1000).apply();
    sync(c);
  }

  static void sync(Context c) {
    JobScheduler jobs = c.getSystemService(JobScheduler.class);
    if (!enabled(c)) jobs.cancel(JOB);
    else if (jobs.getPendingJob(JOB) == null) schedule(c);
  }

  private static void schedule(Context c) {
    c.getSystemService(JobScheduler.class)
        .schedule(
            new JobInfo.Builder(JOB, new ComponentName(c, NotifyService.class))
                .setPersisted(true)
                .setMinimumLatency(INTERVAL)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build());
  }

  @Override
  public boolean onStartJob(JobParameters params) {
    stopped = false;
    whenReady(
        this,
        45_000,
        td -> {
          if (td == null || stopped) done(params);
          else check(this, td, () -> done(params));
        });
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters params) {
    stopped = true;
    ui.removeCallbacksAndMessages(null);
    return true;
  }

  private void done(JobParameters params) {
    if (stopped) return;
    stopped = true;
    jobFinished(params, false);
    if (enabled(this)) schedule(this);
  }

  /**
   * Hands over TDLib once it is signed in and has caught up with the server, unlocking it first in a
   * freshly started process; null when that does not happen in time.
   */
  static void whenReady(Context context, long timeout, Consumer<Telegram> result) {
    Context app = context.getApplicationContext();
    Telegram td;
    try {
      td = Telegram.instance();
    } catch (LinkageError e) {
      result.accept(null);
      return;
    }
    Handler main = new Handler(Looper.getMainLooper());
    long deadline = SystemClock.elapsedRealtime() + timeout;
    new Runnable() {
      @Override
      public void run() {
        String auth = td.auth == null ? "" : type(td.auth);
        if (auth.equals("authorizationStateReady") && td.connected) {
          result.accept(td);
          return;
        }
        if (auth.equals("authorizationStateWaitTdlibParameters")) {
          try {
            JSONObject c = new Vault(app).read();
            if (c != null) td.initialize(app, c);
          } catch (Exception locked) {
            result.accept(null);
            return;
          }
        }
        boolean signedOut =
            auth.startsWith("authorizationStateWait")
                && !auth.equals("authorizationStateWaitTdlibParameters");
        if (signedOut || SystemClock.elapsedRealtime() > deadline) result.accept(null);
        else main.postDelayed(this, 500);
      }
    }.run();
  }

  /** One pass over the most recent chats. */
  static void check(Context context, Telegram td, Runnable done) {
    // Loads nothing new once the list is complete; the error it returns then is expected.
    td.send(
        obj("loadChats", "chat_list", obj("chatListMain"), "limit", CHATS),
        loaded ->
            td.send(
                obj("getChats", "chat_list", obj("chatListMain"), "limit", CHATS),
                chats -> {
                  JSONArray ids = chats.optJSONArray("chat_ids");
                  if (ids == null || ids.length() == 0) {
                    done.run();
                    return;
                  }
                  int[] left = {ids.length()};
                  Runnable one =
                      () -> {
                        if (--left[0] == 0) done.run();
                      };
                  for (int i = 0; i < ids.length(); i++)
                    td.send(
                        obj("getChat", "chat_id", ids.optLong(i)),
                        chat -> look(context, td, chat, one));
                }));
  }

  private static void look(Context context, Telegram td, JSONObject chat, Runnable done) {
    if (!type(chat).equals("chat")) {
      done.run();
      return;
    }
    long id = chat.optLong("id");
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (chat.optInt("unread_count") == 0) {
      nm.cancel(Long.hashCode(id)); // read elsewhere
      done.run();
      return;
    }
    JSONObject settings = child(chat, "notification_settings");
    if (!settings.optBoolean("use_default_mute_for", true)) {
      if (settings.optInt("mute_for") == 0) announce(context, chat);
      done.run();
      return;
    }
    td.send(
        obj("getScopeNotificationSettings", "scope", obj(scope(chat))),
        defaults -> {
          if (!type(defaults).equals("error") && defaults.optInt("mute_for") == 0)
            announce(context, chat);
          done.run();
        });
  }

  static String scope(JSONObject chat) {
    JSONObject kind = child(chat, "type");
    if (type(kind).matches("chatType(Private|Secret)")) return "notificationSettingsScopePrivateChats";
    return kind.optBoolean("is_channel")
        ? "notificationSettingsScopeChannelChats"
        : "notificationSettingsScopeGroupChats";
  }

  /** Whether the chat's last message is one the user has not been told about yet. */
  static boolean fresh(JSONObject chat, long since, long announced) {
    JSONObject last = child(chat, "last_message");
    return chat.optInt("unread_count") > 0
        && !last.optBoolean("is_outgoing")
        && last.optLong("date") >= since
        && last.optLong("id") > announced;
  }

  /** The notification's only text: how many messages, never what they say. */
  static String hidden(int unread) {
    return unread > 1 ? "New messages: " + unread : "New message";
  }

  private static void announce(Context context, JSONObject chat) {
    long id = chat.optLong("id");
    SharedPreferences p = prefs(context);
    if (!fresh(chat, p.getLong("since", 0), p.getLong("chat" + id, 0))) return;
    long message = child(chat, "last_message").optLong("id");
    p.edit().putLong("chat" + id, message).apply();
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (Updates.visible || !nm.areNotificationsEnabled()) return;
    nm.createNotificationChannel(
        new NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH));
    int key = Long.hashCode(id);
    Notification.Action answer =
        new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(context, R.drawable.write),
                "Reply",
                PendingIntent.getBroadcast(
                    context,
                    key,
                    action(context, REPLY, id, message),
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .addRemoteInput(new RemoteInput.Builder("reply").setLabel("Reply").build())
            .build();
    Notification.Action read =
        new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(context, R.drawable.saved),
                "Mark as read",
                PendingIntent.getBroadcast(
                    context,
                    key,
                    action(context, READ, id, message),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .build();
    nm.notify(
        key,
        new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.watch)
            .setContentTitle(chat.optString("title", "Telegram"))
            .setContentText(hidden(chat.optInt("unread_count")))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .addAction(answer)
            .addAction(read)
            .build());
  }

  private static Intent action(Context c, String name, long chat, long message) {
    return new Intent(c, NotifyReceiver.class)
        .setAction(name)
        .putExtra("chat", chat)
        .putExtra("message", message);
  }
}
