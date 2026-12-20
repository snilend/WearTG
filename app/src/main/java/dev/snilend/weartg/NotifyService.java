package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/**
 * Keeps TDLib connected so incoming messages can be shown as notifications with an inline reply.
 * There is no push service on a standalone watch, so this is opt-in and shown as an ongoing
 * notification.
 */
public final class NotifyService extends Service {
  static final String CHANNEL = "messages", QUIET = "listening", REPLY = "dev.snilend.weartg.REPLY",
      READ = "dev.snilend.weartg.READ", DISMISS = "dev.snilend.weartg.DISMISS";
  private static final int ONGOING = 4001;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("notify", MODE_PRIVATE);
  }

  static boolean enabled(Context c) {
    return prefs(c).getBoolean("on", false);
  }

  static void set(Context c, boolean on) {
    prefs(c).edit().putBoolean("on", on).apply();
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

  private static final class Item {
    long id, message, sender;
    long date;
    String text;
  }

  private static final class Group {
    final long chat;
    final List<Item> items = new ArrayList<>();
    String title;
    boolean direct = true;

    Group(long chat) {
      this.chat = chat;
    }
  }

  private final Map<Integer, Group> groups = new HashMap<>();
  private final Map<Long, String> names = new HashMap<>();
  private final Handler ui = new Handler(Looper.getMainLooper());
  private Telegram td;
  private final Consumer<JSONObject> observer = this::event;

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    NotificationManager nm = getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH));
    nm.createNotificationChannel(
        new NotificationChannel(QUIET, "Background connection", NotificationManager.IMPORTANCE_MIN));
    Notification ongoing =
        new Notification.Builder(this, QUIET)
            .setSmallIcon(R.drawable.watch)
            .setContentTitle("WearTG")
            .setContentText("Listening for messages")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE))
            .build();
    if (Build.VERSION.SDK_INT >= 34)
      startForeground(ONGOING, ongoing, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
    else startForeground(ONGOING, ongoing);
    try {
      td = Telegram.instance();
      td.observer = observer;
      if (td.auth != null) initialize();
    } catch (LinkageError e) {
      stopSelf();
    }
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    return START_STICKY;
  }

  @Override
  public void onDestroy() {
    if (td != null && td.observer == observer) td.observer = null;
    ui.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  /** After a process restart nobody else has unlocked TDLib yet. */
  private void initialize() {
    if (td == null || td.auth == null) return;
    if (!type(td.auth).equals("authorizationStateWaitTdlibParameters")) return;
    try {
      JSONObject c = new Vault(this).read();
      if (c != null) td.initialize(this, c);
    } catch (Exception e) {
      ui.postDelayed(this::initialize, 5 * 60_000L);
    }
  }

  private void event(JSONObject e) {
    String kind = type(e);
    if (kind.equals("updateAuthorizationState")) {
      initialize();
      return;
    }
    if (!kind.equals("updateNotificationGroup")) return;
    String groupType = type(child(e, "type"));
    if (!groupType.matches("notificationGroupType(Messages|Mentions|SecretChat)")) return;
    int gid = e.optInt("notification_group_id");
    NotificationManager nm = getSystemService(NotificationManager.class);
    Group g = groups.get(gid);
    if (g == null) groups.put(gid, g = new Group(e.optLong("chat_id")));
    JSONArray gone = e.optJSONArray("removed_notification_ids");
    for (int i = 0; gone != null && i < gone.length(); i++) {
      long id = gone.optLong(i);
      g.items.removeIf(n -> n.id == id);
    }
    JSONArray added = e.optJSONArray("added_notifications");
    for (int i = 0; added != null && i < added.length(); i++) {
      JSONObject n = added.optJSONObject(i);
      JSONObject body = child(child(n, "type"), "message");
      if (n == null || body.length() == 0 || body.optBoolean("is_outgoing")) continue;
      Item item = new Item();
      item.id = n.optLong("id");
      item.date = body.optLong("date");
      item.message = body.optLong("id");
      item.sender = child(body, "sender_id").optLong("user_id");
      item.text = summary(child(body, "content"));
      g.items.add(item);
    }
    if (e.optInt("total_count") == 0 || g.items.isEmpty()) {
      nm.cancel(gid);
      groups.remove(gid);
      return;
    }
    if (Updates.visible || added == null || added.length() == 0) return;
    Group group = g;
    resolve(
        group,
        () -> {
          if (groups.get(gid) == group) post(gid, group);
        });
  }

  static String summary(JSONObject c) {
    switch (type(c)) {
      case "messageText":
        return child(c, "text").optString("text");
      case "messagePhoto":
        return "📷 Photo";
      case "messageVideo":
        return "🎬 Video";
      case "messageVideoNote":
        return "⭕ Video message";
      case "messageVoiceNote":
        return "🎤 Voice message";
      case "messageAudio":
        return "🎵 Audio";
      case "messageAnimation":
        return "GIF";
      case "messageSticker":
        return child(c, "sticker").optString("emoji") + " Sticker";
      case "messageLocation":
        return "📍 Location";
      case "messageVenue":
        return "📍 " + child(c, "venue").optString("title");
      case "messageDocument":
        return "📎 " + child(c, "document").optString("file_name");
      case "messagePoll":
        return "📊 " + child(child(c, "poll"), "question").optString("text");
      default:
        return "New message";
    }
  }

  /** Fetches the chat title and any unknown sender names before posting. */
  private void resolve(Group g, Runnable done) {
    td.send(
        obj("getChat", "chat_id", g.chat),
        chat -> {
          g.title = chat.optString("title", "Telegram");
          String kind = type(child(chat, "type"));
          g.direct = kind.equals("chatTypePrivate") || kind.equals("chatTypeSecret");
          Set<Long> missing = new HashSet<>();
          if (!g.direct) for (Item i : g.items) if (i.sender != 0 && !names.containsKey(i.sender)) missing.add(i.sender);
          if (missing.isEmpty()) {
            done.run();
            return;
          }
          int[] left = {missing.size()};
          for (long uid : missing)
            td.send(
                obj("getUser", "user_id", uid),
                u -> {
                  String n = u.optString("first_name");
                  names.put(uid, n.isEmpty() ? "Someone" : n);
                  if (--left[0] == 0) done.run();
                });
        });
  }

  private void post(int gid, Group g) {
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (!nm.areNotificationsEnabled()) return;
    Notification.MessagingStyle style =
        new Notification.MessagingStyle(new Person.Builder().setName("You").build());
    if (!g.direct) style.setConversationTitle(g.title).setGroupConversation(true);
    Item last = g.items.get(g.items.size() - 1);
    int from = Math.max(0, g.items.size() - 6);
    for (Item i : g.items.subList(from, g.items.size())) {
      String who = g.direct ? g.title : names.getOrDefault(i.sender, g.title);
      style.addMessage(i.text, i.date * 1000, new Person.Builder().setName(who).build());
    }
    Intent reply = action(REPLY, g, gid, last);
    Notification.Action answer =
        new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.write),
                "Reply",
                PendingIntent.getBroadcast(
                    this, gid, reply, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .addRemoteInput(new RemoteInput.Builder("reply").setLabel("Reply").build())
            .setAllowGeneratedReplies(true)
            .build();
    Notification.Action read =
        new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.saved),
                "Mark as read",
                PendingIntent.getBroadcast(
                    this,
                    gid + 100000,
                    action(READ, g, gid, last),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .build();
    nm.notify(
        gid,
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.watch)
            .setContentTitle(g.title)
            .setContentText(last.text)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, gid, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(
                PendingIntent.getBroadcast(
                    this,
                    gid + 200000,
                    action(DISMISS, g, gid, last),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(answer)
            .addAction(read)
            .build());
  }

  private Intent action(String name, Group g, int gid, Item last) {
    return new Intent(this, NotifyReceiver.class)
        .setAction(name)
        .putExtra("chat", g.chat)
        .putExtra("group", gid)
        .putExtra("message", last.message)
        .putExtra("notification", last.id);
  }
}
