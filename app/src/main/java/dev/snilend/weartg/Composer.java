package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.PointF;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** Writing a message: the field, drafts, emoji and stickers. */
final class Composer {
  final MainActivity a;

  Composer(MainActivity activity) {
    a = activity;
  }

  void compose(long reply, JSONObject edit, CharSequence draft) {
    a.screen(null, a::latest);
    a.list.setPadding(a.dp(14), a.dp(30), a.dp(14), a.dp(34));
    EditText field =
        a.inputField(
            "Message",
            draft,
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            true);
    field.setMinHeight(a.dp(116));
    field.setMaxLines(8);
    field.setGravity(Gravity.TOP | Gravity.START);
    field.setPadding(a.dp(20), a.dp(16), a.dp(20), a.dp(16));
    ((GradientDrawable) field.getBackground()).setCornerRadius(a.dp(30));
    a.add(field);
    boolean[] sent = {false};
    if (edit == null) keepDraft(field, reply, sent);
    Runnable go =
        () -> {
          String s = field.getText().toString();
          if (s.trim().isEmpty()) {
            a.toast("Type a message");
            return;
          }
          a.getSystemService(InputMethodManager.class)
              .hideSoftInputFromWindow(field.getWindowToken(), 0);
          JSONObject text =
              obj(
                  "inputMessageText",
                  "text",
                  obj(
                      "formattedText",
                      "text",
                      s,
                      "entities",
                      edit == null
                          ? entitiesOf(field.getText())
                          : keptEntities(child(child(edit, "content"), "text"), s)));
          sent[0] = true;
          if (edit == null) saveDraft(a.chat, 0, "");
          if (edit != null)
            a.submit(
                obj(
                    "editMessageText",
                    "chat_id",
                    a.chat,
                    "message_id",
                    edit.optLong("id"),
                    "input_message_content",
                    text));
          else a.send(reply, text);
        };
    a.submitOnEnter(field, go);
    a.list.setPadding(a.dp(14), a.dp(48), a.dp(14), a.dp(84));
    FrameLayout root = a.band(a.conversation.shortName(), chatFace(), 0, null, null, true, false);
    float edge = 40;
    if (edit == null) {
      orbitButton(root, R.drawable.emoji, "Emoji", 0xff2c2c31, -edge, 40, () -> emojis(reply, edit, new android.text.SpannableStringBuilder(field.getText())));
      orbitButton(root, R.drawable.mic, "Voice note", 0xff2c2c31, edge, 40, () -> a.voice.voice(reply));
    }
    orbitButton(
        root, edit != null ? R.drawable.check : R.drawable.send, edit != null ? "Save" : "Send", 0xff189af7, 0, 48, go);
  }

  ArcPanel messageBand;
  long messageChat;

  static String draftText(JSONObject chat) {
    return child(child(child(chat, "draft_message"), "content"), "text").optString("text");
  }

  /** Stores the draft, keeping the reply it was attached to; blank text clears it. */
  void saveDraft(long target, long reply, String text) {
    // The conversation underneath is restored as it was, so relabel its field here.
    if (messageBand != null && messageChat == target && a.replyId == 0)
      messageBand.setText(text.trim().isEmpty() ? "Message" : text);
    Telegram td = a.td;
    td.send(
        obj("getChat", "chat_id", target),
        info -> {
          JSONObject draft = null;
          if (!text.trim().isEmpty()) {
            draft =
                obj(
                    "draftMessage",
                    "date",
                    System.currentTimeMillis() / 1000,
                    "content",
                    obj("draftMessageContentText", "text", obj("formattedText", "text", text)));
            Object replyTo =
                reply != 0
                    ? obj("inputMessageReplyToMessage", "message_id", reply)
                    : child(info, "draft_message").opt("reply_to");
            if (replyTo != null)
              try {
                draft.put("reply_to", replyTo);
              } catch (JSONException impossible) {
              }
          }
          td.send(obj("setChatDraftMessage", "chat_id", target, "draft_message", draft), r -> {});
        });
  }

  /**
   * The unsent text is the chat's cloud draft. It is saved only when changed here, so just looking
   * at a draft written on the phone never rewrites it.
   */
  void keepDraft(EditText field, long reply, boolean[] sent) {
    long target = a.chat;
    String[] saved = {field.getText().toString()};
    if (!saved[0].isEmpty()) saveDraft(target, reply, saved[0]); // back from the emoji picker
    else
      a.td.send(
          obj("getChat", "chat_id", target),
          info -> {
            String text = draftText(info);
            if (field.length() != 0 || text.isEmpty()) return;
            saved[0] = text;
            field.setText(text);
            field.setSelection(field.length());
          });
    field.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          @Override
          public void onViewAttachedToWindow(View v) {}

          @Override
          public void onViewDetachedFromWindow(View v) {
            String text = field.getText().toString();
            if (sent[0] || !a.ready || text.equals(saved[0])) return;
            saved[0] = text;
            saveDraft(target, reply, text);
          }
        });
  }

  /**
   * The original formatting of an edited message, moved to fit the new text: entities outside the
   * changed part keep their place, ones around it grow or shrink, ones it replaced are dropped.
   */
  static JSONArray keptEntities(JSONObject original, String next) {
    String old = original.optString("text");
    int head = 0, most = Math.min(old.length(), next.length());
    while (head < most && old.charAt(head) == next.charAt(head)) head++;
    int tail = 0;
    while (tail < most - head
        && old.charAt(old.length() - 1 - tail) == next.charAt(next.length() - 1 - tail)) tail++;
    int oldEnd = old.length() - tail, shift = next.length() - old.length();
    JSONArray kept = new JSONArray(), entities = original.optJSONArray("entities");
    for (int i = 0; entities != null && i < entities.length(); i++) {
      JSONObject e = entities.optJSONObject(i);
      int from = e.optInt("offset"), length = e.optInt("length"), to = from + length;
      boolean custom = type(child(e, "type")).equals("textEntityTypeCustomEmoji");
      if (to <= head) {
        // before the change
      } else if (from >= oldEnd) from += shift;
      else if (!custom && from <= head && to >= oldEnd) length += shift;
      else continue;
      if (length <= 0) continue;
      kept.put(obj("textEntity", "offset", from, "length", length, "type", e.opt("type")));
    }
    return kept;
  }

  static final String[] EMOJI = {
    "😀","😁","😂","🤣","😊","😍","😘","😎","🤔","😐","😴","😢",
    "😭","😡","🥳","🤯","😱","🙄","😉","🙃","🤗","😇","🥰","😋",
    "👍","👎","👏","🙏","💪","👌","✌","🤝","👋","🤞","🫡","🙌",
    "❤","💔","🔥","⭐","✨","🎉","💯","✅","❌","⚡","☀","🌙",
    "🍕","🍔","☕","🍺","🎂","🎁","🚗","✈","🏠","📱","💻","🎵"
  };

  /** Marks a character in the message field as a Telegram custom (Premium) emoji. */
  static final class CustomEmoji {
    final String id;

    CustomEmoji(String id) {
      this.id = id;
    }
  }

  static JSONArray entitiesOf(CharSequence text) {
    JSONArray entities = new JSONArray();
    if (!(text instanceof android.text.Spanned)) return entities;
    android.text.Spanned spanned = (android.text.Spanned) text;
    for (CustomEmoji e : spanned.getSpans(0, spanned.length(), CustomEmoji.class)) {
      int from = spanned.getSpanStart(e), to = spanned.getSpanEnd(e);
      if (to <= from) continue;
      entities.put(
          obj(
              "textEntity",
              "offset",
              from,
              "length",
              to - from,
              "type",
              obj("textEntityTypeCustomEmoji", "custom_emoji_id", e.id)));
    }
    return entities;
  }

  static CharSequence withEmoji(CharSequence draft, String fallback, String customId) {
    android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder(draft);
    int from = out.length();
    out.append(fallback);
    if (customId != null)
      out.setSpan(new CustomEmoji(customId), from, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return out;
  }

  /**
   * Emoji for the message field: the standard set, then the account's custom emoji packs. Custom
   * emoji travel as entities and need Telegram Premium to send.
   */
  void emojis(long reply, JSONObject edit, CharSequence draft) {
    a.screen("Emoji", () -> compose(reply, edit, draft));
    a.list.setPadding(a.dp(10), a.dp(46), a.dp(10), a.dp(40));
    LinearLayout selector = a.design.line(false);
    selector.setGravity(Gravity.CENTER);
    ImageButton prev = a.design.icon(R.drawable.back, "Previous set", 30, 0xff2c2c31, null);
    a.ringed(prev);
    ImageButton next = a.design.icon(R.drawable.back, "Next set", 30, 0xff2c2c31, null);
    a.ringed(next);
    next.setRotation(180);
    TextView current = new TextView(a);
    Ui.size(current, 13);
    current.setTextColor(Color.WHITE);
    current.setSingleLine(true);
    current.setEllipsize(TextUtils.TruncateAt.END);
    current.setGravity(Gravity.CENTER);
    GradientDrawable pill = new GradientDrawable();
    pill.setColor(0xff189af7);
    pill.setCornerRadius(a.dp(18));
    current.setBackground(pill);
    selector.addView(prev, a.dp(30), a.dp(30));
    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, a.dp(34), 1);
    cl.setMargins(a.dp(5), 0, a.dp(5), 0);
    selector.addView(current, cl);
    selector.addView(next, a.dp(30), a.dp(30));
    a.add(selector);
    int gridStart = a.list.getChildCount();
    int[] state = {0, 0}; // selected set, load generation
    List<String> names = new ArrayList<>();
    List<String> setIds = new ArrayList<>();
    names.add("Emoji");
    setIds.add("");
    Runnable[] show = new Runnable[1];
    show[0] =
        () -> {
          int mine = ++state[1];
          current.setText(names.get(state[0]));
          a.list.removeViews(gridStart, a.list.getChildCount() - gridStart);
          if (state[0] == 0) {
            for (int i = 0; i < EMOJI.length; i += 4) {
              LinearLayout row = a.design.line(false);
              row.setGravity(Gravity.CENTER);
              for (int k = i; k < Math.min(EMOJI.length, i + 4); k++) {
                String e = EMOJI[k];
                TextView cell = new TextView(a);
                cell.setText(e);
                Ui.size(cell, 26);
                cell.setGravity(Gravity.CENTER);
                cell.setContentDescription(e);
                cell.setOnClickListener(v -> compose(reply, edit, withEmoji(draft, e, null)));
                row.addView(cell, new LinearLayout.LayoutParams(a.dp(48), a.dp(46)));
              }
              a.add(row);
            }
            return;
          }
          TextView status = a.note("Loading…");
          a.call(
              obj("getStickerSet", "set_id", setIds.get(state[0])),
              r -> {
                if (mine != state[1]) return;
                JSONArray items = r.optJSONArray("stickers");
                status.setVisibility(View.GONE);
                if (items == null || items.length() == 0) {
                  a.note("This pack is empty");
                  return;
                }
                a.note("Custom emoji need Telegram Premium to send");
                int cell = a.dp(48);
                LinearLayout row = null;
                for (int i = 0; i < items.length() && i < 120; i++) {
                  if (i % 4 == 0) {
                    row = a.design.line(false);
                    row.setGravity(Gravity.CENTER);
                    a.add(row);
                  }
                  JSONObject s = items.optJSONObject(i);
                  String id = child(s, "full_type").optString("custom_emoji_id");
                  if (id.isEmpty()) id = s.optString("custom_emoji_id");
                  if (id.isEmpty() || id.equals("0")) continue;
                  String fallback = s.optString("emoji", "🙂");
                  String useId = id;
                  FrameLayout holder = new FrameLayout(a);
                  holder.setContentDescription(fallback + " custom emoji");
                  holder.setOnClickListener(v -> compose(reply, edit, withEmoji(draft, fallback, useId)));
                  JSONObject file = child(child(s, "thumbnail"), "file");
                  if (type(child(s, "format")).equals("stickerFormatWebp")) file = child(s, "sticker");
                  if (file.has("id")) {
                    ImageView art = new ImageView(a);
                    art.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
                    art.setClickable(false);
                    holder.addView(art, new FrameLayout.LayoutParams(cell, cell));
                    a.images.load(art, file, cell);
                  } else {
                    TextView t = new TextView(a);
                    t.setText(fallback);
                    Ui.size(t, 26);
                    t.setGravity(Gravity.CENTER);
                    holder.addView(t, new FrameLayout.LayoutParams(cell, cell));
                  }
                  row.addView(holder, new LinearLayout.LayoutParams(cell, cell));
                }
              });
        };
    prev.setOnClickListener(
        v -> {
          state[0] = (state[0] + names.size() - 1) % names.size();
          show[0].run();
        });
    next.setOnClickListener(
        v -> {
          state[0] = (state[0] + 1) % names.size();
          show[0].run();
        });
    show[0].run();
    a.call(
        obj("getInstalledStickerSets", "sticker_type", obj("stickerTypeCustomEmoji")),
        r -> {
          JSONArray packs = r.optJSONArray("sets");
          for (int i = 0; packs != null && i < packs.length(); i++) {
            JSONObject pack = packs.optJSONObject(i);
            names.add(pack.optString("title"));
            setIds.add(pack.optString("id"));
          }
        });
  }

  /** A round button sitting on the bottom band's orbit, so the circle follows the bezel. */
  void orbitButton(FrameLayout root, int icon, String name, int color, float degrees, int size, Runnable run) {
    ImageButton b = a.design.icon(icon, name, size, color, run);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(color);
    g.setStroke(a.dp(2), 0xff000000);
    b.setBackground(g);
    b.setPadding(a.dp(size / 4), a.dp(size / 4), a.dp(size / 4), a.dp(size / 4));
    // Each disc keeps the same small gap from the bezel, whatever its size.
    float screen =
        Math.min(
                a.getResources().getDisplayMetrics().widthPixels,
                a.getResources().getDisplayMetrics().heightPixels)
            * .5f;
    float orbit = screen - a.dp(size) / 2f - a.dp(7);
    PointF at =
        new PointF(
            screen + orbit * (float) Math.sin(Math.toRadians(degrees)),
            screen + orbit * (float) Math.cos(Math.toRadians(degrees)));
    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(a.dp(size), a.dp(size), Gravity.TOP | Gravity.START);
    lp.leftMargin = Math.round(at.x - a.dp(size) / 2f);
    lp.topMargin = Math.round(at.y - a.dp(size) / 2f);
    root.addView(b, lp);
  }

  /** The open chat's avatar, filled in with its photo once known. */
  FrameLayout chatFace() {
    FrameLayout face = new FrameLayout(a);
    face.addView(a.design.avatar(a.title, a.chat, null, 24), a.dp(24), a.dp(24));
    long target = a.chat;
    ChatUI style = a.design;
    String name = a.title;
    a.td.send(
        obj("getChat", "chat_id", target),
        info -> {
          if (a.isDestroyed() || !a.ready || style != a.design) return;
          face.removeAllViews();
          face.addView(style.avatar(name, target, info.optJSONObject("photo"), 24), a.dp(24), a.dp(24));
        });
    return face;
  }

  static final int STICKER_COLUMNS = 3, STICKER_PAGE = 18;

  /** Sticker picker: a tab strip (recent, favorites, packs) above a tap-to-send grid. */
  void stickers(long reply) {
    a.screen("Stickers", a::latest);
    a.list.setPadding(a.dp(14), a.dp(46), a.dp(14), a.dp(40));
    // Pack selector like the folder selector: previous / current / next in one rounded row.
    LinearLayout selector = a.design.line(false);
    selector.setGravity(Gravity.CENTER);
    ImageButton prev = a.design.icon(R.drawable.back, "Previous pack", 30, 0xff2c2c31, null);
    a.ringed(prev);
    ImageButton next = a.design.icon(R.drawable.back, "Next pack", 30, 0xff2c2c31, null);
    a.ringed(next);
    next.setRotation(180);
    TextView current = new TextView(a);
    Ui.size(current, 13);
    current.setTextColor(Color.WHITE);
    current.setSingleLine(true);
    current.setEllipsize(TextUtils.TruncateAt.END);
    current.setGravity(Gravity.CENTER);
    GradientDrawable pill = new GradientDrawable();
    pill.setColor(0xff189af7);
    pill.setCornerRadius(a.dp(18));
    current.setBackground(pill);
    selector.addView(prev, a.dp(30), a.dp(30));
    selector.addView(current, new LinearLayout.LayoutParams(0, a.dp(34), 1));
    selector.addView(next, a.dp(30), a.dp(30));
    ((LinearLayout.LayoutParams) current.getLayoutParams()).setMargins(a.dp(5), 0, a.dp(5), 0);
    a.add(selector);
    LinearLayout grid = a.list; // rows are separate modules so each scales on its own
    int gridStart = a.list.getChildCount();
    int[] generation = {0, 0};
    List<String> names = new ArrayList<>();
    List<JSONObject> requests = new ArrayList<>();
    Runnable[] show = new Runnable[1];
    show[0] =
        () -> {
          if (names.isEmpty()) return;
          int mine = ++generation[0];
          current.setText(names.get(generation[1]));
          a.list.removeViews(gridStart, a.list.getChildCount() - gridStart);
          TextView status = new TextView(a);
          status.setText("Loading…");
          status.setTextColor(MUTED);
          status.setGravity(Gravity.CENTER);
          status.setPadding(0, a.dp(16), 0, a.dp(16));
          grid.addView(status);
          a.call(
              requests.get(generation[1]),
              r -> {
                if (mine != generation[0]) return;
                JSONArray found = r.optJSONArray("stickers");
                a.list.removeViews(gridStart, a.list.getChildCount() - gridStart);
                if (found == null || found.length() == 0) {
                  status.setText("No stickers here yet");
                  grid.addView(status);
                  return;
                }
                stickerGrid(reply, grid, found, 0);
              });
        };
    prev.setOnClickListener(
        v -> {
          if (names.isEmpty()) return;
          generation[1] = (generation[1] + names.size() - 1) % names.size();
          show[0].run();
        });
    next.setOnClickListener(
        v -> {
          if (names.isEmpty()) return;
          generation[1] = (generation[1] + 1) % names.size();
          show[0].run();
        });
    names.add("Recent");
    requests.add(obj("getRecentStickers", "is_attached", false));
    names.add("Favorites");
    requests.add(obj("getFavoriteStickers"));
    show[0].run();
    a.call(
        obj("getInstalledStickerSets", "sticker_type", obj("stickerTypeRegular")),
        r -> {
          JSONArray packs = r.optJSONArray("sets");
          for (int i = 0; packs != null && i < packs.length(); i++) {
            JSONObject pack = packs.optJSONObject(i);
            names.add(pack.optString("title"));
            requests.add(obj("getStickerSet", "set_id", pack.optString("id")));
          }
        });
  }

  void stickerGrid(long reply, LinearLayout grid, JSONArray stickers, int start) {
    int end = Math.min(start + STICKER_PAGE, stickers.length());
    int cell =
        (a.getResources().getDisplayMetrics().widthPixels
                - a.dp(a.getResources().getConfiguration().isScreenRound() ? 26 : 16))
            / STICKER_COLUMNS;
    LinearLayout row = null;
    for (int i = start; i < end; i++) {
      if ((i - start) % STICKER_COLUMNS == 0) {
        row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        grid.addView(row);
      }
      JSONObject s = stickers.optJSONObject(i);
      FrameLayout holder = new FrameLayout(a);
      holder.setContentDescription(s.optString("emoji") + " sticker");
      holder.setFilterTouchesWhenObscured(true);
      holder.setOnClickListener(v -> a.send(reply, Requests.sticker(s)));
      row.addView(holder, new LinearLayout.LayoutParams(cell, cell));
      JSONObject file = child(child(s, "thumbnail"), "file");
      if (type(child(s, "format")).equals("stickerFormatWebp")) file = child(s, "sticker");
      if (file.has("id")) {
        ImageView view = new ImageView(a);
        view.setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        view.setClickable(false);
        holder.addView(view, new FrameLayout.LayoutParams(cell, cell));
        a.images.load(view, file, cell);
      } else {
        TextView emoji = new TextView(a);
        emoji.setText(s.optString("emoji"));
        Ui.size(emoji, 28);
        emoji.setGravity(Gravity.CENTER);
        holder.addView(emoji, new FrameLayout.LayoutParams(cell, cell));
      }
    }
    if (end < stickers.length()) {
      TextView more = a.button("More stickers", () -> {});
      a.list.removeView(more); // button() already attached it to the page; it belongs in the grid
      grid.addView(more, new LinearLayout.LayoutParams(-1, -2));
      more.setOnClickListener(
          v -> {
            grid.removeView(more);
            stickerGrid(reply, grid, stickers, end);
          });
    }
  }
}
