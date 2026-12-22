package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** The chat profile and the pages reached from it. */
final class Profile {
  final MainActivity a;

  Profile(MainActivity activity) {
    a = activity;
  }

  /** Pinned messages drawn like the conversation; tapping one jumps to it in the history. */
  void pinned() {
    a.screen("Pinned", this::options);
    TextView status = a.note("Loading…");
    a.call(
        obj(
            "searchChatMessages",
            "chat_id",
            a.chat,
            "query",
            "",
            "from_message_id",
            0,
            "offset",
            0,
            "limit",
            20,
            "filter",
            obj("searchMessagesFilterPinned")),
        r -> {
          JSONArray found = r.optJSONArray("messages");
          if (found == null || found.length() == 0) {
            status.setText("No pinned messages");
            return;
          }
          status.setVisibility(View.GONE);
          for (int i = 0; i < found.length(); i++) {
            JSONObject m = found.optJSONObject(i);
            if (m == null) continue;
            View row = a.conversation.messageRow(m);
            row.setOnClickListener(v -> a.history(m.optLong("id"), ""));
            a.add(row);
          }
        });
  }

  void quickReplies() {
    a.screen("Quick replies", this::options);
    for (String s : new String[] {"On my way", "Yes", "Thanks!", "Can I call later?", "👍"})
      a.button(
          s,
          () ->
              a.send(
                  0,
                  obj(
                      "inputMessageText",
                      "text",
                      obj("formattedText", "text", s, "entities", new JSONArray()))));
  }

  static String presence(JSONObject user, ChatUI ui) {
    JSONObject st = child(user, "status");
    switch (type(st)) {
      case "userStatusOnline":
        return "online";
      case "userStatusOffline":
        return "last seen " + ui.time(st.optLong("was_online"));
      case "userStatusRecently":
        return "last seen recently";
      case "userStatusLastWeek":
        return "last seen within a week";
      case "userStatusLastMonth":
        return "last seen within a month";
      default:
        return "";
    }
  }

  View actionCell(int icon, String caption, int background, Runnable run) {
    LinearLayout cell = a.design.line(true);
    cell.setGravity(Gravity.CENTER_HORIZONTAL);
    cell.addView(a.round(icon, caption, background, run), a.dp(36), a.dp(36));
    TextView t = a.design.text(caption, 9, MUTED, false);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, a.dp(3), 0, 0);
    cell.addView(t, -1, -2);
    cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    return cell;
  }

  /** Profile: avatar, name and status, then round action buttons (not a list of text rows). */
  void options() {
    a.screen(null, a::latest);
    a.list.setPadding(a.dp(12), a.dp(30), a.dp(12), a.dp(34));
    FrameLayout face = new FrameLayout(a);
    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(a.dp(58), a.dp(58));
    fl.gravity = Gravity.CENTER_HORIZONTAL;
    fl.bottomMargin = a.dp(0);
    a.list.addView(face, fl);
    face.addView(a.design.avatar(a.title, a.chat, null, 58), a.dp(58), a.dp(58));
    TextView name = a.label(a.title, 18, Color.WHITE);
    name.setTypeface(Typeface.DEFAULT);
    name.setMaxLines(2);
    TextView sub = a.note("");
    sub.setVisibility(View.GONE);
    name.setPadding(0, 0, 0, 0);
    sub.setPadding(0, 0, 0, a.dp(0));
    Ui.size(sub, 12);
    View details = new View(a);
    ChatUI style = a.design;
    a.call(
        obj("getChat", "chat_id", a.chat),
        c -> {
          if (a.design != style) return;
          face.removeAllViews();
          face.addView(style.avatar(a.title, a.chat, c.optJSONObject("photo"), 58), a.dp(58), a.dp(58));
          JSONObject big = child(child(c, "photo"), "big");
          if (MediaItem.valid(big)) face.setOnClickListener(v -> a.showPhotoFile(big));
          JSONObject kind = child(c, "type");
          boolean direct = type(kind).matches("chatType(Private|Secret)");
          boolean group = type(kind).matches("chatType(BasicGroup|Supergroup)");
          if (direct) {
            long uid = kind.optLong("user_id");
            a.td.send(
                obj("getUser", "user_id", uid),
                u -> {
                  if (a.design != style || type(u).equals("error")) return;
                  String who = presence(u, style);
                  if (u.optBoolean("is_bot")) who = "bot";
                  if (!who.isEmpty()) {
                    sub.setText(who);
                    sub.setVisibility(View.VISIBLE);
                  }
                  JSONArray names = child(u, "usernames").optJSONArray("active_usernames");
                  if (names != null && names.length() > 0) info(details, "username", "@" + names.optString(0));
                  if (!u.optString("phone_number").isEmpty())
                    info(details, "mobile", "+" + u.optString("phone_number"));
                });
            a.td.send(
                obj("getUserFullInfo", "user_id", uid),
                f -> {
                  String bio = child(child(f, "bio"), "text").optString("text");
                  if (a.design == style && !bio.isEmpty()) info(details, "bio", bio);
                });
          } else {
            sub.setText(kind.optBoolean("is_channel") ? "Channel" : group ? "Group" : "Chat");
            sub.setVisibility(View.VISIBLE);
          }
          JSONObject settings = child(c, "notification_settings");
          boolean muted = settings.optInt("mute_for") > 0;
          JSONObject where = null;
          boolean pinned = false;
          JSONArray positions = c.optJSONArray("positions");
          for (int i = 0; positions != null && i < positions.length(); i++) {
            JSONObject pos = positions.optJSONObject(i);
            if (!type(child(pos, "list")).matches("chatList(Main|Archive)")) continue;
            where = child(pos, "list");
            pinned = pos.optBoolean("is_pinned");
            break;
          }
          JSONObject list0 = where;
          boolean pin0 = pinned;
          LinearLayout row1 = a.design.line(false);
          row1.setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(4));
          boolean[] isMuted = {muted};
          View muteCell = actionCell(R.drawable.bell, "Mute", 0xff202023, () -> {});
          ImageButton muteButton = (ImageButton) ((LinearLayout) muteCell).getChildAt(0);
          Runnable paint =
              () -> {
                muteButton.setBackground(a.design.shape(isMuted[0] ? 0xffffffff : 0xff202023, 46));
                muteButton.setColorFilter(isMuted[0] ? 0xff1a1a1d : 0xffffffff);
                ((TextView) ((LinearLayout) muteCell).getChildAt(1)).setText(isMuted[0] ? "Muted" : "Mute");
              };
          paint.run();
          if (settings.optBoolean("use_default_mute_for") && !muted) {
            // Follows the account default for this kind of chat, which may already be muted.
            String scope =
                type(kind).equals("chatTypePrivate") || type(kind).equals("chatTypeSecret")
                    ? "notificationSettingsScopePrivateChats"
                    : kind.optBoolean("is_channel")
                        ? "notificationSettingsScopeChannelChats"
                        : "notificationSettingsScopeGroupChats";
            a.td.send(
                obj("getScopeNotificationSettings", "scope", obj(scope)),
                s -> {
                  if (a.isDestroyed() || a.design != style || s.optInt("mute_for") <= 0) return;
                  isMuted[0] = true;
                  paint.run();
                });
          }
          muteButton.setOnClickListener(
              v -> {
                muteChoice(settings, isMuted[0]);
                isMuted[0] = !isMuted[0];
                paint.run();
              });
          row1.addView(muteCell);
          row1.addView(actionCell(R.drawable.pin, "Pinned", 0xff202023, this::pinned));
          String verb = group ? "Leave" : "Delete";
          row1.addView(
              actionCell(
                  R.drawable.trash,
                  verb,
                  0xff4a2430,
                  () ->
                      a.confirm(
                          (group ? "Leave " : "Delete chat with ") + a.title + "?",
                          verb + " chat",
                          () ->
                              a.call(
                                  group
                                      ? obj("leaveChat", "chat_id", a.chat)
                                      : obj(
                                          "deleteChatHistory",
                                          "chat_id",
                                          a.chat,
                                          "remove_from_chat_list",
                                          true,
                                          "revoke",
                                          false),
                                  r -> {
                                    a.chat = 0;
                                    a.chatList.home();
                                  }),
                          this::options)));
          a.add(row1);
          a.add(details);
        });
  }

  TextView section(String name) {
    TextView t = new TextView(a);
    t.setText(name);
    Ui.size(t, 14);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setTextColor(0xffd6d6da);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, a.dp(14), 0, a.dp(6));
    return t;
  }

  /** One rounded row of its own, so round screens can curve it near the bezel. */
  TextView chip(String text, int color, Runnable action) {
    TextView t = new TextView(a);
    t.setText(text);
    Ui.size(t, 14);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setMinHeight(a.dp(44));
    t.setPadding(a.dp(16), 0, a.dp(16), 0);
    t.setBackground(a.design.shape(color == Color.WHITE ? 0xff1c1c1f : 0xff2b1c20, 24));
    t.setOnClickListener(v -> action.run());
    a.add(t);
    return t;
  }

  /** Label/value rows form one connected card: big outer corners, small inner ones. */
  void info(View anchor, String label, String value) {
    int at = a.list.indexOfChild(anchor);
    if (at < 0) return;
    if (anchor.getTag() == null) {
      anchor.setTag(new ArrayList<View>());
      a.list.addView(section("Info"), at++, new LinearLayout.LayoutParams(-1, -2));
    }
    @SuppressWarnings("unchecked")
    List<View> group = (List<View>) anchor.getTag();
    LinearLayout row = a.design.line(true);
    row.setPadding(a.dp(16), a.dp(9), a.dp(16), a.dp(10));
    row.setGravity(Gravity.CENTER_HORIZONTAL);
    TextView l = new TextView(a);
    l.setGravity(Gravity.CENTER);
    l.setText(label.toUpperCase(Locale.ROOT));
    Ui.size(l, 10);
    l.setLetterSpacing(.08f);
    l.setTextColor(0xff7fb8ea);
    TextView v = new TextView(a);
    v.setText(value);
    v.setGravity(Gravity.CENTER);
    v.setPadding(0, a.dp(2), 0, 0);
    Ui.size(v, 15);
    v.setTextColor(Color.WHITE);
    row.addView(l);
    row.addView(v);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = a.dp(5);
    a.list.addView(row, at, lp);
    group.add(row);
    for (int i = 0; i < group.size(); i++) {
      float big = a.dp(22);
      float top = big, bottom = big;
      GradientDrawable g = new GradientDrawable();
      g.setColor(0xff1d1d21);
      g.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
      group.get(i).setBackground(g);
    }
  }

  void markRead(JSONObject c) {
    long last = child(c, "last_message").optLong("id");
    if (last == 0) {
      a.latest();
      return;
    }
    a.call(
        obj(
            "viewMessages",
            "chat_id",
            a.chat,
            "message_ids",
            new JSONArray().put(last),
            "source",
            obj("messageSourceChatHistory"),
            "force_read",
            true),
        r -> a.latest());
  }

  void muteChoice(JSONObject settings, boolean muted) {
    try {
      settings.put("use_default_mute_for", false).put("mute_for", muted ? 0 : 366 * 86400);
      settings.remove("@extra");
      a.call(
          obj("setChatNotificationSettings", "chat_id", a.chat, "notification_settings", settings),
          r -> {});
    } catch (JSONException ignored) {
      a.toast("Unable to change mute");
    }
  }
}
