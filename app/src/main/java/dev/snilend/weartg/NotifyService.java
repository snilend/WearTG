package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.function.Consumer;
import org.json.*;

/**
 * Looks for new incoming messages every 30 seconds, and as soon as TDLib reports one, then notifies
 * about them without their text. A check that often needs a foreground service: Android defers
 * scheduled jobs for minutes.
 */
public final class NotifyService extends Service {
  static final String CHANNEL = "messages",
      QUIET = "listening",
      REPLY = "dev.snilend.weartg.REPLY",
      READ = "dev.snilend.weartg.READ";
  private static final int ONGOING = 4001;
  private static final long INTERVAL = 30_000L;
  private static final int CHATS = 40;

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Consumer<JSONObject> observer = this::event;
  private final Runnable tick = this::tick;
  private Telegram td;
  private boolean checking, destroyed;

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
    Intent i = new Intent(c, NotifyService.class);
    try {
      if (enabled(c)) c.startForegroundService(i);
      else c.stopService(i);
    } catch (RuntimeException ignored) {
      /* Background start can be refused; the next app launch retries. */
    }
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    NotificationManager nm = getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel(QUIET, "Background check", NotificationManager.IMPORTANCE_MIN));
    Notification ongoing =
        new Notification.Builder(this, QUIET)
            .setSmallIcon(R.drawable.watch)
            .setContentTitle("WearTG")
            .setContentText("Checking for messages")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .build();
    if (Build.VERSION.SDK_INT >= 34)
      startForeground(
          ONGOING, ongoing, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
    else startForeground(ONGOING, ongoing);
    try {
      td = Telegram.instance();
      td.observer = observer;
    } catch (LinkageError e) {
      stopSelf();
    }
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    ui.removeCallbacks(tick);
    if (td != null) tick();
    return START_STICKY;
  }

  @Override
  public void onDestroy() {
    destroyed = true;
    if (td != null && td.observer == observer) td.observer = null;
    ui.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  /** A sleeping watch pauses the timer, but data from the server still wakes it up. */
  private void event(JSONObject e) {
    if (type(e).equals("updateNewMessage") && !child(e, "message").optBoolean("is_outgoing")) {
      ui.removeCallbacks(tick);
      ui.postDelayed(tick, 1000);
    }
  }

  private void tick() {
    ui.removeCallbacks(tick);
    ui.postDelayed(tick, INTERVAL);
    if (checking) return;
    checking = true;
    whenReady(
        this,
        20_000,
        ready -> {
          if (ready == null || destroyed) checking = false;
          else check(this, ready, () -> checking = false);
        });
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
      if (prefs(context).contains("chat" + id)) nm.cancel(Long.hashCode(id)); // read elsewhere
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
