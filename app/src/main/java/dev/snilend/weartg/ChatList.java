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
import java.util.function.Consumer;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** The list of chats and its folders. */
final class ChatList {
  final MainActivity a;

  ChatList(MainActivity activity) {
    a = activity;
  }

  int folderId;

  void home() {
    chats("", false, 30, null);
  }

  void chats(String query, boolean archive, int limit, Consumer<Long> forward) {
    Runnable parent =
        forward != null ? a::returnToSource : archive || !query.isEmpty() ? this::home : null;
    a.screen(null, parent);
    // The chat list keeps its own deep curve.
    a.scroll.setFloor(0);
    a.scroll.setPadding(0, 0, 0, 0);
    if (a.chat != 0) a.td.send(obj("closeChat", "chat_id", a.chat), r -> {});
    a.chat = 0;
    Runnable reload =
        () -> {
          a.replacePage = true;
          chats(query, archive, limit, forward);
        };
    a.list.setPadding(a.dp(9), a.dp(24), a.dp(9), a.dp(30));
    Runnable search =
        () -> a.searchForm(s -> chats(s, false, 30, forward), reload);
    String heading =
        forward != null ? "Forward" : archive ? "Archive" : query.isEmpty() ? "Chats" : query;
    if (parent == null) {
      a.list.setPadding(a.dp(4), a.dp(52), a.dp(4), a.dp(24));
      if (a.design != null) {
        a.homeChrome(search, null);
        // The folders are the first item of the list, right above the first chat.
        folderReload = reload;
        View strip = folderStrip(reload);
        folderBar = strip;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, a.dp(32));
        sp.leftMargin = sp.rightMargin = a.dp(14);
        sp.bottomMargin = a.dp(6);
        a.list.addView(strip, sp);
      }
    } else {
      a.list.setPadding(a.dp(9), a.dp(46), a.dp(9), a.dp(30));
      if (a.design != null)
        a.setContentView(a.band(heading, a.backMark(), 0, null, null, true, true));

    }
    TextView status = a.note("Loading…");
    JSONObject request =
        query.isEmpty()
            ? obj(
                "getChats",
                "chat_list",
                archive || (folderId == -1 && forward == null)
                    ? obj("chatListArchive")
                    : folderId != 0 && forward == null
                        ? obj("chatListFolder", "chat_folder_id", folderId)
                        : obj("chatListMain"),
                "limit",
                limit)
            : obj("searchChats", "query", query, "limit", limit);
    Map<Long, LinearLayout> shown = new HashMap<>();
    ChatUI style = a.design;
    // Creates or updates the row for one chat; unchanged rows are left alone so nothing flickers.
    java.util.function.BiConsumer<Long, Integer> place =
        (id, index) -> {
          LinearLayout row = shown.get(id);
          int want = a.list.indexOfChild(status) + 1 + index;
          if (row == null) {
            row = a.design.line(false);
            row.setMinimumHeight(a.dp(53));
            row.setBackground(a.design.shape(ChatUI.DARK, 26));
            shown.put(id, row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = a.dp(4);
            a.list.addView(row, Math.min(want, a.list.getChildCount()), lp);
          } else if (a.list.indexOfChild(row) != want && want < a.list.getChildCount()) {
            a.list.removeView(row);
            a.list.addView(row, want, (LinearLayout.LayoutParams) row.getLayoutParams());
          }
          LinearLayout target = row;
          a.td.send(
              obj("getChat", "chat_id", id),
              c -> {
                if (a.isDestroyed() || !a.ready || a.design != style) return;
                if (type(c).equals("error")) {
                  target.setVisibility(View.GONE);
                  return;
                }
                String draft = Composer.draftText(c);
                String preview =
                    draft.isEmpty() ? a.describe(child(c, "last_message")) : "Draft: " + draft;
                String signature =
                    c.optString("title")
                        + "|" + preview + "|" + child(c, "last_message").optLong("date")
                        + "|" + c.optInt("unread_count")
                        + "|" + c.optBoolean("is_marked_as_unread")
                        + "|" + child(c, "notification_settings").optInt("mute_for")
                        + "|" + pinnedIn(c, listOf(archive, forward));
                if (signature.equals(target.getTag())) return;
                target.setTag(signature);
                String name = c.optString("title");
                style.bindChat(
                    target,
                    c,
                    preview,
                    () -> {
                      if (forward == null) a.open(id, name);
                      else
                        a.confirm(
                            "Forward to " + name + "?",
                            "Forward",
                            () -> forward.accept(id),
                            reload);
                    });
                if (forward == null)
                  target.setOnLongClickListener(
                      v -> {
                        chatMenu(c, listOf(archive, null), reload);
                        return true;
                      });
              });
        };
    a.call(
        request,
        r -> {
          JSONArray ids = r.optJSONArray("chat_ids");
          if (ids == null || ids.length() == 0) status.setText("No chats found");
          else status.setVisibility(View.GONE);
          for (int i = 0; ids != null && i < ids.length(); i++) place.accept(ids.optLong(i), i);
          if (ids != null && ids.length() >= limit)
            a.button("Show more", () -> chats(query, archive, limit + 30, forward));
          a.button("Refresh", reload);
        });
    a.refresh =
        () -> {
          // Rows change in place, so this is safe however far the list is scrolled.
          a.td.send(
              request,
              r -> {
                if (a.isDestroyed() || !a.ready || a.design != style || r.optJSONArray("chat_ids") == null) return;
                JSONArray ids = r.optJSONArray("chat_ids");
                Set<Long> keep = new HashSet<>();
                for (int i = 0; i < ids.length(); i++) {
                  keep.add(ids.optLong(i));
                  place.accept(ids.optLong(i), i);
                }
                for (Iterator<Map.Entry<Long, LinearLayout>> it = shown.entrySet().iterator(); it.hasNext(); ) {
                  Map.Entry<Long, LinearLayout> e = it.next();
                  if (!keep.contains(e.getKey())) {
                    a.list.removeView(e.getValue());
                    it.remove();
                  }
                }
              });
        };
  }

  JSONObject listOf(boolean archive, Consumer<Long> forward) {
    return archive || (folderId == -1 && forward == null)
        ? obj("chatListArchive")
        : folderId != 0 && forward == null
            ? obj("chatListFolder", "chat_folder_id", folderId)
            : obj("chatListMain");
  }

  static boolean pinnedIn(JSONObject chat, JSONObject list) {
    JSONArray positions = chat.optJSONArray("positions");
    for (int i = 0; positions != null && i < positions.length(); i++) {
      JSONObject p = positions.optJSONObject(i);
      JSONObject at = child(p, "list");
      if (type(at).equals(type(list))
          && at.optInt("chat_folder_id") == list.optInt("chat_folder_id"))
        return p.optBoolean("is_pinned");
    }
    return false;
  }

  /** Long press on a chat: pin, mute, read. */
  void chatMenu(JSONObject info, JSONObject where, Runnable reload) {
    long id = info.optLong("id");
    a.popupStart();
    android.app.Dialog mine = a.popup;
    a.note(info.optString("title"));
    Consumer<JSONObject> then =
        r -> {
          if (a.isDestroyed()) return;
          if (type(r).equals("error")) a.toast(sendError(r));
          else a.ui.postDelayed(reload, 200);
        };
    boolean pinned = pinnedIn(info, where);
    a.iconTile(
        R.drawable.pin,
        0xff9b6cf0,
        pinned ? "Unpin" : "Pin",
        Color.WHITE,
        PANEL,
        () -> {
          a.dismissPopup();
          a.td.send(obj("toggleChatIsPinned", "chat_list", where, "chat_id", id, "is_pinned", !pinned), then);
        });
    boolean unread = info.optInt("unread_count") > 0 || info.optBoolean("is_marked_as_unread");
    a.iconTile(
        R.drawable.check,
        0xff34c38f,
        unread ? "Mark read" : "Mark unread",
        Color.WHITE,
        PANEL,
        () -> {
          a.dismissPopup();
          if (!unread) {
            a.td.send(obj("toggleChatIsMarkedAsUnread", "chat_id", id, "is_marked_as_unread", true), then);
            return;
          }
          if (info.optBoolean("is_marked_as_unread"))
            a.td.send(obj("toggleChatIsMarkedAsUnread", "chat_id", id, "is_marked_as_unread", false), then);
          long last = child(info, "last_message").optLong("id");
          if (last != 0)
            a.td.send(
                obj("viewMessages", "chat_id", id, "message_ids", new JSONArray().put(last),
                    "source", obj("messageSourceChatList"), "force_read", true),
                then);
        });
    JSONObject settings = child(info, "notification_settings");
    Consumer<Boolean> mute =
        muted -> {
          if (a.popup != mine) return;
          a.iconTile(
              R.drawable.bell,
              0xfff0932b,
              muted ? "Unmute" : "Mute",
              Color.WHITE,
              PANEL,
              () -> {
                a.dismissPopup();
                try {
                  JSONObject next = new JSONObject(settings.toString());
                  next.put("use_default_mute_for", false).put("mute_for", muted ? 0 : 366 * 86400);
                  a.td.send(obj("setChatNotificationSettings", "chat_id", id, "notification_settings", next), then);
                } catch (JSONException impossible) {
                  a.toast("Unable to change mute");
                }
              });
        };
    if (!settings.optBoolean("use_default_mute_for")) mute.accept(settings.optInt("mute_for") > 0);
    else {
      JSONObject kind = child(info, "type");
      String scope =
          type(kind).matches("chatType(Private|Secret)")
              ? "notificationSettingsScopePrivateChats"
              : kind.optBoolean("is_channel")
                  ? "notificationSettingsScopeChannelChats"
                  : "notificationSettingsScopeGroupChats";
      a.td.send(
          obj("getScopeNotificationSettings", "scope", obj(scope)),
          r -> mute.accept(r.optInt("mute_for") > 0));
    }
  }

  /** Folder tabs above the chat list: "All chats" plus the user's Telegram folders. */
  View folderBar;
  Runnable folderReload;

  /** Folders arrive from Telegram after the list is first shown: rebuild the selector in place. */
  void refreshFolderBar() {
    View old = folderBar;
    if (old == null || folderReload == null || !(old.getParent() instanceof LinearLayout)) return;
    LinearLayout host = (LinearLayout) old.getParent();
    int at = host.indexOfChild(old);
    ViewGroup.LayoutParams lp = old.getLayoutParams();
    host.removeViewAt(at);
    folderBar = folderStrip(folderReload);
    host.addView(folderBar, at, lp);
  }

  View folderStrip(Runnable reload) {
    // One folder at a time in the centre with arrows either side; a swipe near the middle of
    // the screen does the same. Order: Archive, All, then the user's folders.
    List<Integer> ids = new ArrayList<>();
    List<String> names = new ArrayList<>();
    ids.add(-1);
    names.add("Archive");
    ids.add(0);
    names.add("All");
    for (int i = 0; i < a.td.folders.length(); i++) {
      JSONObject f = a.td.folders.optJSONObject(i);
      if (f == null) continue;
      String name = child(child(f, "name"), "text").optString("text");
      if (name.isEmpty()) name = f.optString("title", "Folder");
      ids.add(f.optInt("id"));
      names.add(name);
    }
    int at = ids.indexOf(folderId);
    if (at < 0) {
      folderId = 0;
      at = 1;
    }
    final int current = at;
    Consumer<Integer> go =
        step -> {
          int to = current + step;
          if (to < 0 || to >= ids.size()) return;
          folderId = ids.get(to);
          reload.run();
        };
    LinearLayout bar = a.design.line(false);
    bar.setGravity(Gravity.CENTER);
    // Three folders are always shown; the window slides only at the ends of the list.
    int first = Math.max(0, Math.min(current - 1, ids.size() - 3));
    for (int index = first; index < Math.min(ids.size(), first + 3); index++) {
      int slot = index - current;
      boolean selected = slot == 0;
      boolean gold = ids.get(index) == -1;
      TextView chip = new TextView(a);
      chip.setText(names.get(index));
      Ui.size(chip, selected ? 14 : 11);
      chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      chip.setSingleLine(true);
      chip.setEllipsize(TextUtils.TruncateAt.END);
      chip.setGravity(Gravity.CENTER);
      chip.setPadding(a.dp(6), 0, a.dp(6), 0);
      chip.setTextColor(
          selected ? (gold ? 0xff241a00 : Color.WHITE) : gold ? 0xffffc857 : 0xffb5b5bd);
      GradientDrawable pill = new GradientDrawable();
      pill.setColor(
          selected ? (gold ? 0xffffc857 : 0xff189af7) : gold ? 0xff3a2f12 : 0xff2c2c31);
      pill.setCornerRadius(a.dp(16));
      chip.setBackground(pill);
      if (!selected) {
        int step = slot;
        chip.setOnClickListener(v -> go.accept(step));
      }
      LinearLayout.LayoutParams lp =
          new LinearLayout.LayoutParams(0, a.dp(selected ? 30 : 26), selected ? 1.5f : 1f);
      lp.leftMargin = lp.rightMargin = a.dp(2);
      bar.addView(chip, lp);
    }
    return bar;
  }

  void contacts() {
    a.screen("Contacts", this::home);
    TextView status = a.note("Loading…");
    a.call(
        obj("getContacts"),
        r -> {
          JSONArray ids = r.optJSONArray("user_ids");
          if (ids == null || ids.length() == 0) {
            status.setText("No contacts yet");
            return;
          }
          status.setVisibility(View.GONE);
          for (int i = 0; i < ids.length() && i < 200; i++) {
            long uid = ids.optLong(i);
            TextView row = a.button("…", () -> {});
            a.td.send(
                obj("getUser", "user_id", uid),
                u -> {
                  if (a.isDestroyed() || !a.ready) return;
                  String name = (u.optString("first_name") + " " + u.optString("last_name")).trim();
                  if (name.isEmpty()) name = "Unknown";
                  String shown = name;
                  row.setText(shown);
                  row.setOnClickListener(
                      v ->
                          a.call(
                              obj("createPrivateChat", "user_id", uid, "force", false),
                              c -> a.open(c.optLong("id"), shown)));
                });
          }
        });
  }

  void saved() {
    a.call(
        obj("getMe"),
        me ->
            a.call(
                obj("createPrivateChat", "user_id", me.optLong("id")),
                c -> a.open(c.optLong("id"), "Saved Messages")));
  }
}
