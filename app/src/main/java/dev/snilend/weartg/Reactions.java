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

/** Reactions on messages: the pills, the picker and the quick reaction. */
final class Reactions {
  final MainActivity a;

  Reactions(MainActivity activity) {
    a = activity;
  }

  Map<String, JSONObject> reactions(JSONObject m) {
    Map<String, JSONObject> items = new LinkedHashMap<>();
    JSONArray reactions =
        child(child(m, "interaction_info"), "reactions").optJSONArray("reactions");
    for (int i = 0; reactions != null && i < reactions.length(); i++) {
      JSONObject item = reactions.optJSONObject(i);
      String emoji = reactionKey(child(item, "type"));
      if (!emoji.isEmpty()) items.put(emoji, item);
    }
    return items;
  }

  static final String CUSTOM = "custom:";

  /** A standard reaction is its emoji; a custom one is its id behind a prefix. */
  static String reactionKey(JSONObject type) {
    if (type(type).equals("reactionTypeCustomEmoji")) return CUSTOM + type.optString("custom_emoji_id");
    return type.optString("emoji");
  }

  static JSONObject reactionType(String key) {
    return key.startsWith(CUSTOM)
        ? obj("reactionTypeCustomEmoji", "custom_emoji_id", key.substring(CUSTOM.length()))
        : obj("reactionTypeEmoji", "emoji", key);
  }

  final Map<String, JSONObject> customStickers = new HashMap<>();

  /** Shows the still picture of a custom emoji once Telegram has described it. */
  void customEmoji(ImageView into, String key, int size) {
    Consumer<JSONObject> show =
        sticker -> {
          JSONObject file =
              type(child(sticker, "format")).equals("stickerFormatWebp")
                  ? sticker.optJSONObject("sticker")
                  : child(sticker, "thumbnail").optJSONObject("file");
          if (a.images != null && MediaItem.valid(file)) a.images.load(into, file, size);
        };
    JSONObject known = customStickers.get(key);
    if (known != null) {
      show.accept(known);
      return;
    }
    a.td.send(
        obj("getCustomEmojiStickers", "custom_emoji_ids", new JSONArray().put(key.substring(CUSTOM.length()))),
        r -> {
          JSONArray found = r.optJSONArray("stickers");
          JSONObject sticker = found == null ? null : found.optJSONObject(0);
          if (a.isDestroyed() || sticker == null) return;
          customStickers.put(key, sticker);
          show.accept(sticker);
        });
  }

  /** A round button carrying one reaction, standard or custom. */
  View reactionChip(String key, int size) {
    FrameLayout chip = new FrameLayout(a);
    if (key.startsWith(CUSTOM)) {
      ImageView image = new ImageView(a);
      chip.addView(image, new FrameLayout.LayoutParams(a.dp(28), a.dp(28), Gravity.CENTER));
      customEmoji(image, key, a.dp(28));
    } else {
      TextView face = new TextView(a);
      face.setText(key);
      Ui.size(face, size);
      face.setGravity(Gravity.CENTER);
      chip.addView(face, -1, -1);
    }
    return chip;
  }

  /** Tap: the quick reaction first, then the other reactions this message accepts. */
  void react(JSONObject m) {
    a.popupStart();
    android.app.Dialog mine = a.popup;
    a.call(
        obj(
            "getMessageAvailableReactions",
            "chat_id",
            a.chat,
            "message_id",
            m.optLong("id"),
            "row_size",
            8),
        available -> {
          if (a.popup == mine) reactionGrid(m, available);
        });
  }

  void reactionGrid(JSONObject m, JSONObject available) {
    Map<String, JSONObject> mineNow = reactions(m);
    List<String> offered = new ArrayList<>();
    for (String group : new String[] {"top_reactions", "recent_reactions", "popular_reactions"}) {
      JSONArray items = available.optJSONArray(group);
      for (int i = 0; items != null && i < items.length(); i++) {
        JSONObject item = items.optJSONObject(i);
        String emoji = reactionKey(child(item, "type"));
        if (!emoji.isEmpty()
            && (a.premium || !item.optBoolean("needs_premium"))
            && !offered.contains(emoji)) offered.add(emoji);
      }
    }
    if (type(available).equals("error")) Collections.addAll(offered, COMMON_REACTIONS);
    for (String emoji : mineNow.keySet()) if (!offered.contains(emoji)) offered.add(emoji);
    if (offered.isEmpty()) {
      a.note("Reactions are off here");
      return;
    }
    Map<String, View> chips = new LinkedHashMap<>();
    LinearLayout row = null;
    for (int n = 0; n < offered.size() && n < 24; n++) {
      if (n % 3 == 0) {
        row = a.design.line(false);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = a.dp(6);
        a.list.addView(row, rp);
      }
      String emoji = offered.get(n);
      View chip = reactionChip(emoji, 24);
      JSONObject known = mineNow.get(emoji);
      outline(chip, emoji, known != null && known.optBoolean("is_chosen"));
      chips.put(emoji, chip);
      long id = m.optLong("id");
      chip.setOnClickListener(
          v -> {
            boolean add = !chip.isSelected();
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            // Premium accounts may leave several, so their sheet stays open to pick more.
            if (a.premium) outline(chip, emoji, add);
            else a.dismissPopup();
            setReaction(
                id,
                emoji,
                add,
                updated -> {
                  Map<String, JSONObject> now = reactions(updated);
                  chips.forEach(
                      (e, c) ->
                          outline(c, e, now.containsKey(e) && now.get(e).optBoolean("is_chosen")));
                });
          });
      LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(a.dp(46), a.dp(46));
      cp.leftMargin = cp.rightMargin = a.dp(3);
      row.addView(chip, cp);
    }
  }

  static final String[] COMMON_REACTIONS = {
    "👍", "❤", "🔥", "😁", "👏", "😢", "🎉", "🤔", "👎", "🥰", "😱", "🤯", "🙏", "👌", "🤣", "💯",
    "🤝", "😍"
  };

  /** A reaction the account has left is ringed. */
  void outline(View chip, String emoji, boolean chosen) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(chosen ? 0xff123a5e : 0xff2c2c31);
    if (chosen) g.setStroke(a.dp(2), 0xff87d8ff);
    chip.setBackground(g);
    chip.setSelected(chosen);
    chip.setContentDescription((chosen ? "Remove " : "") + emoji);
  }

  /** Adds or removes a reaction and repaints that one message, leaving the scroll where it is. */
  void setReaction(long message, String emoji, boolean add, Consumer<JSONObject> then) {
    long target = a.chat;
    JSONObject request =
        obj(
            add ? "addMessageReaction" : "removeMessageReaction",
            "chat_id",
            target,
            "message_id",
            message,
            "reaction_type",
            reactionType(emoji));
    if (add)
      try {
        request.put("update_recent_reactions", true);
      } catch (JSONException impossible) {
      }
    a.td.send(
        request,
        r -> {
          if (a.isDestroyed()) return;
          if (type(r).equals("error")) a.toast("Reaction not available here");
          refreshRow(target, message, then);
        });
  }

  void refreshRow(long target, long message, Consumer<JSONObject> then) {
    a.td.send(
        obj("getMessage", "chat_id", target, "message_id", message),
        m -> {
          if (a.isDestroyed() || !a.ready || a.chat != target || !type(m).equals("message")) return;
          a.conversation.swapRow(message, m);
          if (then != null) then.accept(m);
        });
  }

  /** The reaction a double tap leaves: chosen in Settings, else the account's own. */
  String quickReaction() {
    String picked = a.getSharedPreferences("ui", MainActivity.MODE_PRIVATE).getString("quick", "");
    if (!picked.isEmpty()) return picked;
    String account = a.td.defaultReaction == null ? "" : a.td.defaultReaction.optString("emoji");
    return account.isEmpty() ? "👍" : account;
  }

  void quickReactionSetting() {
    a.screen("Double tap", a.account::menu);
    String current = a.getSharedPreferences("ui", MainActivity.MODE_PRIVATE).getString("quick", "");
    a.note("Quick reaction: " + quickReaction());
    LinearLayout row = null;
    for (int n = 0; n < COMMON_REACTIONS.length; n++) {
      if (n % 3 == 0) {
        row = a.design.line(false);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = a.dp(6);
        a.list.addView(row, rp);
      }
      String emoji = COMMON_REACTIONS[n];
      View chip = reactionChip(emoji, 24);
      outline(chip, emoji, emoji.equals(current));
      chip.setOnClickListener(
          v -> {
            a.getSharedPreferences("ui", MainActivity.MODE_PRIVATE).edit().putString("quick", emoji).apply();
            a.onBackPressed();
          });
      LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(a.dp(46), a.dp(46));
      cp.leftMargin = cp.rightMargin = a.dp(3);
      row.addView(chip, cp);
    }
  }

  /** The reactions on the time line; the account's own are filled. Tap one to toggle it. */
  View reactionPills(JSONObject m, boolean out, int most) {
    Map<String, JSONObject> items = reactions(m);
    if (items.isEmpty()) return null;
    // The account's own come first, so they are never the ones folded into "+N".
    List<Map.Entry<String, JSONObject>> ordered = new ArrayList<>(items.entrySet());
    ordered.sort(
        (x, y) ->
            Boolean.compare(
                y.getValue().optBoolean("is_chosen"), x.getValue().optBoolean("is_chosen")));
    LinearLayout row = a.design.line(false);
    for (int n = 0; n < ordered.size() && n < most; n++) {
      String emoji = ordered.get(n).getKey();
      boolean chosen = ordered.get(n).getValue().optBoolean("is_chosen");
      int count = ordered.get(n).getValue().optInt("total_count");
      boolean custom = emoji.startsWith(CUSTOM);
      LinearLayout pill = a.design.line(false);
      pill.setGravity(Gravity.CENTER_VERTICAL);
      pill.setPadding(a.dp(3), 0, a.dp(3), 0);
      int ink = chosen && out ? 0xff0a5a99 : Color.WHITE;
      if (custom) {
        ImageView image = new ImageView(a);
        pill.addView(image, a.dp(12), a.dp(12));
        customEmoji(image, emoji, a.dp(12));
      }
      String label = (custom ? "" : emoji) + (count > 1 ? count : "");
      if (!label.isEmpty()) pill.addView(a.design.text(label, 9, ink, chosen), -2, -2);
      GradientDrawable shape = new GradientDrawable();
      shape.setCornerRadius(a.dp(8));
      shape.setColor(chosen ? (out ? 0xffffffff : 0xff189af7) : 0x2affffff);
      pill.setBackground(shape);
      pill.setContentDescription((custom ? "custom reaction" : emoji) + (chosen ? ", yours" : ""));
      pill.setOnClickListener(
          v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            setReaction(m.optLong("id"), emoji, !chosen, null);
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.rightMargin = a.dp(2);
      row.addView(pill, lp);
    }
    if (ordered.size() > most)
      row.addView(a.design.text("+" + (ordered.size() - most), 9, Color.WHITE, false), -2, -2);
    return row;
  }
}
