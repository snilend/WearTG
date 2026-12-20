package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

final class ChatUI {
  final Context c;
  final WatchImages images;
  static final int BLUE = 0xff189af7, ACCENT = 0xff43b1ff, GRAY = 0xffa6a6af, DARK = 0xff202024;

  ChatUI(Context context, WatchImages images) {
    this.c = context;
    this.images = images;
  }

  int d(int n) {
    return Math.round(c.getResources().getDisplayMetrics().density * n);
  }

  GradientDrawable shape(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(d(radius));
    return g;
  }

  void press(View v, Drawable bg, Runnable action) {
    v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), bg, null));
    v.setFilterTouchesWhenObscured(true);
    v.setOnClickListener(t -> action.run());
  }

  TextView text(String value, int sp, int color, boolean bold) {
    TextView t = new TextView(c);
    t.setText(value);
    t.setTextSize(sp);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    t.setIncludeFontPadding(false);
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    return t;
  }

  LinearLayout line(boolean vertical) {
    LinearLayout l = new LinearLayout(c);
    l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  LinearLayout.LayoutParams stretch() {
    return new LinearLayout.LayoutParams(0, -2, 1);
  }

  void gap(LinearLayout l, int n) {
    l.addView(new Space(c), d(n), 1);
  }

  FrameLayout avatar(String name, long id, JSONObject photo, int size) {
    FrameLayout a = new FrameLayout(c);
    int[] hues = {201, 337, 161, 256, 26, 188, 225, 282};
    int h = hues[Math.floorMod(Long.hashCode(id), hues.length)];
    GradientDrawable circle =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
              Color.HSVToColor(new float[] {h, .54f, 1f}),
              Color.HSVToColor(new float[] {(h + 15) % 360, .91f, .76f})
            });
    circle.setShape(GradientDrawable.OVAL);
    a.setBackground(circle);
    a.setClipToOutline(true);
    String[] words = name.trim().split("\\s+");
    String letters = initial(words[0]) + (words.length > 1 ? initial(words[words.length - 1]) : "");
    TextView initials =
        text(letters.toUpperCase(Locale.ROOT), Math.max(9, size * 2 / 5), Color.WHITE, true);
    initials.setGravity(Gravity.CENTER);
    a.addView(initials, -1, -1);
    JSONObject small = photo == null ? null : photo.optJSONObject("small");
    if (MediaItem.valid(small)) {
      ImageView image = new ImageView(c);
      image.setScaleType(ImageView.ScaleType.CENTER_CROP);
      a.addView(image, -1, -1);
      images.load(image, small, d(size));
    }
    a.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    return a;
  }

  static String initial(String s) {
    return s.isEmpty() ? "" : s.substring(0, s.offsetByCodePoints(0, 1));
  }

  String time(long seconds) {
    if (seconds <= 0) return "";
    long ms = seconds * 1000;
    return android.text.format.DateUtils.isToday(ms)
        ? android.text.format.DateFormat.getTimeFormat(c).format(new Date(ms))
        : android.text.format.DateFormat.format("MMM d", ms).toString();
  }

  void bindChat(LinearLayout row, JSONObject chat, String preview, Runnable action) {
    row.removeAllViews();
    String name = chat.optString("title");
    long id = chat.optLong("id");
    int unread = chat.optInt("unread_count");
    JSONObject last = child(chat, "last_message");
    String date = time(last.optLong("date"));
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(d(7), d(6), d(10), d(6));
    row.setMinimumHeight(d(53));
    press(row, shape(DARK, 26), action);
    row.addView(avatar(name, id, chat.optJSONObject("photo"), 35), d(35), d(35));
    gap(row, 7);
    LinearLayout copy = line(true);
    row.addView(copy, stretch());
    LinearLayout top = line(false);
    top.addView(text(name, 14, Color.WHITE, true), stretch());
    gap(top, 3);
    top.addView(text(date, 10, unread > 0 ? ACCENT : GRAY, false));
    copy.addView(top, -1, -2);
    LinearLayout bottom = line(false);
    bottom.setPadding(0, d(2), 0, 0);
    String summary = preview.replace('\n', ' ').trim();
    if (last.optBoolean("is_outgoing")) summary = "You: " + summary;
    bottom.addView(text(summary, 12, GRAY, false), stretch());
    if (unread > 0 || chat.optBoolean("is_marked_as_unread")) {
      gap(bottom, 3);
      TextView badge =
          text(
              unread == 0 ? "" : unread > 99 ? "99+" : String.valueOf(unread),
              10,
              Color.WHITE,
              true);
      badge.setGravity(Gravity.CENTER);
      badge.setBackground(shape(0xff087fe5, 10));
      badge.setPadding(d(4), 0, d(4), 0);
      badge.setMinWidth(d(16));
      bottom.addView(badge, -2, d(16));
    }
    copy.addView(bottom, -1, -2);
  }

  ImageButton icon(int drawable, String description, int size, int background, Runnable action) {
    ImageButton icon = new ImageButton(c);
    icon.setImageResource(drawable);
    icon.setContentDescription(description);
    icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    icon.setPadding(d(6), d(6), d(6), d(6));
    press(icon, shape(background, size), action);
    return icon;
  }

  LinearLayout top(String heading, boolean home, Runnable left, Runnable right) {
    LinearLayout l = line(false);
    l.setPadding(d(30), 0, d(30), 0);
    l.addView(
        icon(home ? R.drawable.more : R.drawable.back, home ? "Menu" : "Back", 34, DARK, left),
        d(34),
        d(34));
    TextView h = text(heading, home ? 19 : 16, ACCENT, true);
    h.setGravity(Gravity.CENTER);
    l.addView(h, stretch());
    l.addView(icon(R.drawable.search, "Search chats", 34, DARK, right), d(34), d(34));
    return l;
  }

  LinearLayout composer(Runnable plus, Runnable write, Runnable voice) {
    LinearLayout bar = line(false);
    bar.setGravity(Gravity.CENTER);
    bar.addView(icon(R.drawable.plus, "Attachments and stickers", 35, DARK, plus), d(35), d(35));
    gap(bar, 4);
    TextView field = text("Message", 13, 0xffd0d0d6, false);
    field.setGravity(Gravity.CENTER);
    press(field, shape(0xff2a2a2e, 22), write);
    bar.addView(field, new LinearLayout.LayoutParams(0, d(35), 1));
    gap(bar, 4);
    bar.addView(icon(R.drawable.mic, "Voice note", 35, 0xff0088ec, voice), d(35), d(35));
    return bar;
  }

  LinearLayout bubble(boolean out) {
    LinearLayout b = line(true);
    b.setGravity(Gravity.START);
    b.setPadding(d(11), d(7), d(11), d(6));
    GradientDrawable bg = shape(out ? 0xff086aca : 0xff222226, 20);
    float r = d(20), s = d(6);
    bg.setCornerRadii(new float[] {r, r, r, r, out ? s : r, out ? s : r, out ? r : s, out ? r : s});
    b.setBackground(bg);
    return b;
  }

  void preview(LinearLayout b, MediaItem media, Runnable open) {
    boolean audio = media.kind == MediaItem.Kind.AUDIO, photo = media.kind == MediaItem.Kind.PHOTO;
    boolean round = media.kind == MediaItem.Kind.ROUND;
    FrameLayout frame = new FrameLayout(c);
    frame.setBackground(shape(0xff121b26, round ? 80 : 16));
    frame.setClipToOutline(true);
    b.addView(
        frame,
        new LinearLayout.LayoutParams(round ? d(102) : -1, d(audio ? 45 : round ? 102 : 88)));
    ImageView im = new ImageView(c);
    im.setScaleType(ImageView.ScaleType.CENTER_CROP);
    frame.addView(im, -1, -1);
    if (!media.spoiler && MediaItem.valid(media.thumbnail))
      images.load(im, media.thumbnail, d(150));
    if (audio || media.spoiler) {
      TextView info = text(media.spoiler ? "Tap to reveal" : media.label, 12, Color.WHITE, true);
      info.setGravity(Gravity.CENTER_VERTICAL);
      info.setPadding(d(media.spoiler ? 9 : 46), 0, d(6), 0);
      frame.addView(info, -1, -1);
    }
    if (!media.spoiler && !photo) {
      ImageView play = new ImageView(c);
      play.setImageResource(R.drawable.play_media);
      play.setBackground(shape(0x99000000, 30));
      play.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      FrameLayout.LayoutParams lp =
          new FrameLayout.LayoutParams(
              d(36), d(36), audio ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
      if (audio) lp.leftMargin = d(4);
      frame.addView(play, lp);
    }
    if (!audio && !media.spoiler && !round) {
      String tag =
          media.duration > 0
              ? String.format(Locale.ROOT, "%d:%02d", media.duration / 60, media.duration % 60)
              : media.label;
      TextView duration = text(tag, 10, Color.WHITE, true);
      duration.setPadding(d(5), d(2), d(5), d(2));
      duration.setBackground(shape(0x99000000, 9));
      FrameLayout.LayoutParams lp =
          new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
      lp.leftMargin = d(5);
      lp.bottomMargin = d(5);
      frame.addView(duration, lp);
    }
    frame.setContentDescription((media.spoiler ? "Reveal " : "Open ") + media.label);
    frame.setOnClickListener(v -> open.run());
    frame.setOnLongClickListener(v -> b.performLongClick());
  }
}
