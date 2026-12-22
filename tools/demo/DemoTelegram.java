package dev.snilend.weartg;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/**
 * Stand-in for Telegram.java used only by tools/demo: answers TDLib requests with made-up chats so
 * every screen can be exercised and screenshotted on an emulator without an account.
 */
final class Telegram {
  static JSONObject obj(String type, Object... fields) {
    try {
      JSONObject result = new JSONObject().put("@type", type);
      for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
      return result;
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  static JSONObject child(JSONObject o, String key) {
    JSONObject value = o.optJSONObject(key);
    return value == null ? new JSONObject() : value;
  }

  static String type(JSONObject o) {
    return o.optString("@type");
  }

  private static Telegram shared;

  static Telegram instance() {
    if (shared == null) shared = new Telegram();
    return shared;
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  JSONObject auth = obj("authorizationStateReady");
  JSONArray folders =
      new JSONArray()
          .put(obj("chatFolderInfo", "id", 5, "name", obj("chatFolderName", "text", obj("formattedText", "text", "Work"))))
          .put(obj("chatFolderInfo", "id", 6, "name", obj("chatFolderName", "text", obj("formattedText", "text", "Family"))));
  Consumer<JSONObject> listener;
  /** The account's quick reaction, as last reported by the server. */
  JSONObject defaultReaction;
  private Context ctx;
  private int sequence = 100;
  private final List<JSONObject> outgoing = new ArrayList<>();
  private boolean heardVoice;
  private final Map<Long, JSONObject> drafts = new HashMap<>();
  /** Reactions the demo account has left, by message. */
  private final Map<Long, Set<String>> mine = new HashMap<>();

  private JSONObject react(JSONObject m) {
    Set<String> set = mine.get(m.optLong("id"));
    boolean others = m.optLong("id") == 59;
    if (m.optLong("id") == 61)
      try {
        m.put("interaction_info", obj("messageInteractionInfo", "reactions", obj("messageReactions", "reactions", new JSONArray().put(obj("messageReaction", "type", obj("reactionTypeCustomEmoji", "custom_emoji_id", "1"), "total_count", 2)))));
        return m;
      } catch (Exception e) {
      }
    JSONArray list = new JSONArray();
    if (others) {
      boolean own = set != null && set.contains("👍");
      list.put(obj("messageReaction", "type", obj("reactionTypeEmoji", "emoji", "👍"), "total_count", own ? 4 : 3, "is_chosen", own));
    }
    if (set != null)
      for (String e : set)
        if (!others || !e.equals("👍"))
          list.put(obj("messageReaction", "type", obj("reactionTypeEmoji", "emoji", e), "total_count", 1, "is_chosen", true));
    try {
      m.put("interaction_info", obj("messageInteractionInfo", "reactions", obj("messageReactions", "reactions", list)));
    } catch (Exception e) {
    }
    return m;
  }

  /** Counts of requests, so a demo run can show how chatty a screen is. */
  final Map<String, Integer> calls = new TreeMap<>();

  void restartAfterLogout() {}

  void initialize(Context c, JSONObject creds) {}

  void init(Context c) {
    if (ctx != null) return;
    ctx = c;
    try {
      for (String n : c.getAssets().list("demo"))
        try (var in = c.getAssets().open("demo/" + n);
            var out = new java.io.FileOutputStream(new File(c.getFilesDir(), n))) {
          in.transferTo(out);
        }
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private JSONObject local(String name) {
    File f = new File(ctx.getFilesDir(), name);
    return obj("file", "id", Math.abs(name.hashCode()), "size", f.length(), "local",
        obj("localFile", "is_downloading_completed", true, "path", f.getPath(), "can_be_downloaded", true));
  }

  private static final String[] NAMES = {"Maya Lee", "Jake Miller", "Weekend crew", "Isabel", "Photo club", "Sam", "Noah", "Aisha", "Ski trip", "Eli King"};
  private static final String[] LINES = {"Made it to the lake!", "See you tomorrow", "Hiking on Saturday?", "What a view!", "Photo", "I'll call later", "Who's coming?", "On my way", "Sounds good", "Thanks!"};

  private JSONObject text(String s) {
    return obj("messageText", "text", obj("formattedText", "text", s));
  }

  private JSONObject msg(long chat, long id, boolean own, long user, JSONObject body) {
    return obj("message", "chat_id", chat, "sender_id", obj("messageSenderUser", "user_id", user), "id", id,
        "date", System.currentTimeMillis() / 1000 - 90 * (60 - id), "is_outgoing", own, "content", body);
  }

  private boolean group(long chat) {
    return chat == 3 || chat == 5 || chat == 9;
  }

  private JSONArray history(long chat) {
    JSONObject photo = obj("messagePhoto", "photo", obj("photo", "sizes", new JSONArray().put(obj("photoSize", "width", 1024, "height", 683, "photo", local("hill.jpg")))));
    JSONObject venue = obj("messageVenue", "venue", obj("venue", "title", "Lake café", "address", "1 Shore Rd", "location", obj("location", "latitude", 46.5, "longitude", 7.9)));
    JSONObject voice = obj("messageVoiceNote", "voice_note", obj("voiceNote", "duration", 20, "voice", local("tone.wav")));
    JSONObject note = obj("messageVideoNote", "video_note", obj("videoNote", "duration", 5, "video", local("tone.wav"), "thumbnail", obj("thumbnail", "file", local("hill.jpg"))));
    JSONObject place = obj("messageLocation", "location", obj("location", "latitude", 46.52, "longitude", 7.95));
    String[] words = {"Made it to the lake!", "So peaceful, you have to see this", "How was the hike? We were thinking of going on Saturday if the weather holds", "Almost there!", "ok", "Sounds good", "Bring the red jacket"};
    JSONObject square = obj("messagePhoto", "photo", obj("photo", "sizes", new JSONArray().put(obj("photoSize", "width", 800, "height", 800, "photo", local("a1.jpg")))));
    JSONObject tune = obj("messageAudio", "audio", obj("audio", "duration", 214, "title", "Midnight City", "performer", "M83", "audio", local("tone.wav")));
    List<JSONObject> asc = new ArrayList<>();
    long id = 40;
    for (int i = 0; i < 22; i++, id++) {
      JSONObject body = i == 19 ? photo : i == 18 ? square : i == 16 ? tune : i == 9 ? venue : i == 20 ? voice : i == 17 ? note : i == 15 ? place : text(words[i % words.length]);
      JSONObject one = msg(chat, id, i % 3 == 1, 1 + i % 4, body);
      if (chat == 99) try {
        if (i % 4 == 0) one.put("forward_info", obj("messageForwardInfo", "origin", obj("messageOriginUser", "sender_user_id", 2)));
        if (i % 4 == 2) one.put("forward_info", obj("messageForwardInfo", "origin", obj("messageOriginChannel", "chat_id", 3)));
        if (i % 4 == 3) one.put("forward_info", obj("messageForwardInfo", "origin", obj("messageOriginHiddenUser", "sender_name", "Old Friend")));
      } catch (Exception e) { }
      if (i == 21) try { one.put("reply_to", obj("messageReplyToMessage", "message_id", 41, "content", text("Made it to the lake!"))); } catch (Exception e) { }
      asc.add(one);
    }
    asc.addAll(outgoing);
    JSONArray newestFirst = new JSONArray();
    if (heardVoice)
      for (JSONObject m : asc)
        if (type(child(m, "content")).equals("messageVoiceNote"))
          try {
            child(child(m, "content"), "voice_note").put("speech_recognition_result", obj("speechRecognitionResultText", "text", "Буду минут через десять, не уходите"));
          } catch (Exception e) {
          }
    for (int i = asc.size() - 1; i >= 0; i--) newestFirst.put(react(asc.get(i)));
    return newestFirst;
  }

  private JSONObject stickerSet(int count, int offset) {
    String[] emoji = {"😀", "😂", "😍", "👍", "🔥", "😢", "🎉", "🤔"};
    JSONArray all = new JSONArray();
    for (int i = 0; i < count; i++)
      all.put(obj("sticker", "id", 900 + offset + i, "emoji", emoji[i % emoji.length], "width", 512, "height", 512,
          "format", obj("stickerFormatTgs"), "thumbnail", obj("thumbnail", "file", local("a" + (i % 4 + 1) + ".jpg")),
          "sticker", obj("file", "id", 5000 + offset + i), "full_type", obj("stickerFullTypeCustomEmoji", "custom_emoji_id", String.valueOf(7700000000000L + offset + i))));
    return obj("stickers", "stickers", all);
  }

  void send(JSONObject q, Consumer<JSONObject> cb) {
    defaultReaction = obj("reactionTypeEmoji", "emoji", "🔥");
    String kind = type(q);
    calls.merge(kind, 1, Integer::sum);
    JSONObject r = obj("ok");
    long chat = q.optLong("chat_id");
    switch (kind) {
      case "getChats":
      case "searchChats":
        JSONArray ids = new JSONArray();
        for (int i = 1; i <= Math.min(10, q.optInt("limit", 10)); i++) ids.put(i);
        r = obj("chats", "chat_ids", ids);
        break;
      case "getChat":
        if (chat == 99) {
          r = obj("chat", "id", 99, "title", "Demo", "type", obj("chatTypePrivate", "user_id", 99));
          break;
        }
        int i = (int) chat - 1;
        if (i < 0 || i >= NAMES.length) {
          r = obj("error", "code", 404, "message", "Chat not found");
          break;
        }
        r = obj("chat", "id", chat, "title", NAMES[i], "unread_count", i == 0 ? 3 : i == 2 ? 7 : 0,
            "type", group(chat) ? obj("chatTypeSupergroup", "supergroup_id", chat) : obj("chatTypePrivate", "user_id", chat),
            "last_read_outbox_message_id", 55, "last_read_inbox_message_id", 52, "draft_message", drafts.get(chat),
            "notification_settings", obj("chatNotificationSettings", "mute_for", 0, "use_default_mute_for", true),
            "positions", new JSONArray().put(obj("chatPosition", "list", obj("chatListMain"), "is_pinned", false)),
            "last_message", msg(chat, 61, false, chat, text(LINES[i])),
            "photo", i < 4 ? obj("chatPhotoInfo", "small", local("a" + (i + 1) + ".jpg")) : null);
        break;
      case "getUser":
        int u = (int) q.optLong("user_id");
        String n = NAMES[Math.floorMod(u - 1, NAMES.length)];
        r = obj("user", "id", u, "first_name", n.split(" ")[0], "last_name", n.contains(" ") ? n.split(" ")[1] : "",
            "profile_photo", u <= 4 ? obj("profilePhoto", "small", local("a" + u + ".jpg")) : null,
            "status", obj("userStatusOnline"), "phone_number", "79990001122",
            "usernames", obj("usernames", "active_usernames", new JSONArray().put("maya_lee")));
        break;
      case "getUserFullInfo":
        r = obj("userFullInfo", "bio", obj("formattedText", "text", "Hiking, photos, coffee"));
        break;
      case "getMe":
        r = obj("user", "id", 99, "first_name", "Demo", "is_premium", true);
        break;
      case "createPrivateChat":
        r = obj("chat", "id", q.optLong("user_id"));
        break;
      case "getContacts":
        r = obj("users", "user_ids", new JSONArray().put(1).put(2).put(4).put(6).put(7).put(8), "total_count", 6);
        break;
      case "getMessageAvailableReactions":
        JSONArray top = new JSONArray();
        for (String e : new String[] {"👍", "❤", "🔥", "🎉", "🤔", "😁", "😢"})
          top.put(obj("availableReaction", "type", obj("reactionTypeEmoji", "emoji", e), "needs_premium", false));
        r = obj("availableReactions", "top_reactions", top);
        break;
      case "openChat":
        long typed = chat;
        main.postDelayed(() -> { if (listener != null) listener.accept(obj("updateChatAction", "chat_id", typed, "sender_id", obj("messageSenderUser", "user_id", typed), "action", obj("chatActionTyping"))); }, 8000);
        break;
      case "getStorageStatisticsFast":
        r = obj("storageStatisticsFast", "files_size", 3400000, "database_size", 5100000);
        break;
      case "getCustomEmojiStickers":
        r = obj("stickers", "stickers", new JSONArray().put(obj("sticker", "format", obj("stickerFormatTgs"), "thumbnail", obj("thumbnail", "file", local("a2.jpg")))));
        break;
      case "recognizeSpeech":
        heardVoice = true;
        break;
      case "setChatDraftMessage":
        drafts.put(chat, q.optJSONObject("draft_message"));
        break;
      case "getMessage":
        JSONArray every = history(chat);
        for (int k = 0; k < every.length(); k++)
          if (every.optJSONObject(k).optLong("id") == q.optLong("message_id")) r = every.optJSONObject(k);
        break;
      case "addMessageReaction":
        mine.computeIfAbsent(q.optLong("message_id"), x -> new LinkedHashSet<>()).add(child(q, "reaction_type").optString("emoji"));
        break;
      case "removeMessageReaction":
        mine.computeIfAbsent(q.optLong("message_id"), x -> new LinkedHashSet<>()).remove(child(q, "reaction_type").optString("emoji"));
        break;
      case "getMessageProperties":
        r = obj("messageProperties", "can_be_replied", true, "can_be_deleted_only_for_self", true, "can_be_forwarded", true, "can_be_edited", false);
        break;
      case "searchChatMessages":
      case "getChatHistory":
        long from = q.optLong("from_message_id");
        JSONArray all = history(chat);
        JSONArray page = new JSONArray();
        int limit = q.optInt("limit", 25);
        boolean started = from == 0;
        if (q.optInt("offset") < 0)
          for (int k = 0; k < all.length(); k++)
            if (all.optJSONObject(k).optLong("id") == from) {
              from = all.optJSONObject(Math.max(0, k + q.optInt("offset") - 1)).optLong("id");
              break;
            }
        for (int k = 0; k < all.length() && page.length() < limit; k++) {
          JSONObject m = all.optJSONObject(k);
          if (started) page.put(m);
          else if (m.optLong("id") == from) started = true;
        }
        r = obj("messages", "messages", page, "total_count", all.length());
        break;
      case "getRecentStickers":
        r = stickerSet(20, 0);
        break;
      case "getFavoriteStickers":
        r = stickerSet(5, 100);
        break;
      case "getInstalledStickerSets":
        r = obj("stickerSets", "sets", new JSONArray().put(obj("stickerSetInfo", "id", "1", "title", "Cute animals")).put(obj("stickerSetInfo", "id", "2", "title", "Memes")));
        break;
      case "getStickerSet":
        r = stickerSet(42, 200);
        break;
      case "getMapThumbnailFile":
        r = local("lake.jpg");
        break;
      case "getChatPinnedMessage":
        r = obj("error", "code", 404, "message", "Message not found");
        break;
      case "sendMessage":
        JSONObject sent = msg(chat, ++sequence, true, 99, q.optJSONObject("input_message_content") == null ? text("sent")
            : text(child(child(q, "input_message_content"), "text").optString("text")));
        outgoing.add(sent);
        r = sent;
        main.postDelayed(() -> { if (listener != null) listener.accept(obj("updateNewMessage", "message", sent)); }, 150);
        break;
      default:
        break;
    }
    JSONObject reply = r;
    main.postDelayed(() -> cb.accept(reply), 25);
  }
}
