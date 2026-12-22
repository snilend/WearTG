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
    return Ui.px(c, n);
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
    Ui.size(t, sp);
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

  /** The user's own account id: that chat is shown as "Saved Messages" with a bookmark avatar. */
  long selfId;

  String chatName(long id, String name) {
    return selfId != 0 && id == selfId ? "Saved Messages" : name;
  }

  FrameLayout avatar(String name, long id, JSONObject photo, int size) {
    FrameLayout a = new FrameLayout(c);
    if (selfId != 0 && id == selfId) {
      GradientDrawable blue =
          new GradientDrawable(
              GradientDrawable.Orientation.TL_BR, new int[] {0xff4cc6ff, 0xff1862d6});
      blue.setShape(GradientDrawable.OVAL);
      a.setBackground(blue);
      a.setClipToOutline(true);
      ImageView mark = new ImageView(c);
      mark.setImageResource(R.drawable.saved);
      mark.setColorFilter(Color.WHITE);
      mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
      int pad = d(Math.max(1, size * 3 / 14));
      mark.setPadding(pad, pad, pad, pad);
      a.addView(mark, -1, -1);
      a.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      return a;
    }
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
    long id = chat.optLong("id");
    String name = chatName(id, chat.optString("title"));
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
    if (last.optBoolean("is_outgoing") && !summary.startsWith("Draft: ")) summary = "You: " + summary;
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

  /** Small card quoting the message being replied to, with a cancel button. */
  LinearLayout replyCard(String quote, Runnable cancel) {
    LinearLayout card = line(false);
    card.setGravity(Gravity.CENTER_VERTICAL);
    card.setBackground(shape(0xf01f2a36, 16));
    card.setPadding(d(12), d(4), d(4), d(4));
    LinearLayout copy = line(true);
    copy.addView(text("Reply", 10, ACCENT, true));
    TextView line = text(quote, 11, 0xffd0d0d6, false);
    line.setMaxLines(1);
    line.setEllipsize(android.text.TextUtils.TruncateAt.END);
    copy.addView(line);
    card.addView(copy, stretch());
    ImageButton close = icon(R.drawable.close, "Cancel reply", 26, 0xff34404d, cancel);
    card.addView(close, d(26), d(26));
    return card;
  }

  LinearLayout bubble(boolean out) {
    LinearLayout b = line(true);
    b.setGravity(Gravity.START);
    b.setPadding(d(9), d(5), d(9), d(4));
    GradientDrawable bg = shape(out ? 0xff086aca : 0xff222226, 16);
    float r = d(15), s = d(5);
    bg.setCornerRadii(new float[] {r, r, r, r, out ? s : r, out ? s : r, out ? r : s, out ? r : s});
    b.setBackground(bg);
    return b;
  }

  /** Bubble that hugs its media: radius = media radius + padding, so the corners are concentric. */
  void mediaBubble(LinearLayout b, boolean out) {
    int pad = 3;
    b.setPadding(d(pad), d(pad), d(pad), d(pad));
    float r = d(12), s = d(4);
    GradientDrawable bg = shape(out ? 0xff086aca : 0xff222226, 12);
    bg.setCornerRadii(new float[] {r, r, r, r, out ? s : r, out ? s : r, out ? r : s, out ? r : s});
    b.setBackground(bg);
  }

  /** Bubble around a round video: a circle concentric with the video, same colour as other bubbles. */
  void roundBubble(LinearLayout b, boolean out) {
    int pad = 3;
    b.setPadding(d(pad), d(pad), d(pad), d(pad));
    b.setGravity(Gravity.CENTER);
    GradientDrawable bg = shape(out ? 0xff086aca : 0xff222226, 80);
    bg.setShape(GradientDrawable.OVAL);
    b.setBackground(bg);
  }

  /** Rounded mask for media inside a media bubble: each corner is the bubble's minus the padding. */
  GradientDrawable mediaMask(int color, boolean out) {
    float r = d(9), s = d(1);
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadii(new float[] {r, r, r, r, out ? s : r, out ? s : r, out ? r : s, out ? r : s});
    return g;
  }

  /** Bars of a voice note: a stable pseudo-waveform seeded by the file. */
  private final class Wave extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] bars = new float[26];
    float played = -1;

    Wave(int seed) {
      super(c);
      java.util.Random r = new java.util.Random(seed);
      for (int i = 0; i < bars.length; i++) bars[i] = .25f + .75f * r.nextFloat();
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setColor(0xb3ffffff);
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float step = getWidth() / (float) bars.length;
      paint.setStrokeWidth(step * .5f);
      for (int i = 0; i < bars.length; i++) {
        float h = Math.max(step * .6f, bars[i] * getHeight());
        float x = step * (i + .5f);
        // While it plays, the part still to come is dimmed.
        paint.setColor(played < 0 || i < played * bars.length ? 0xe6ffffff : 0x4dffffff);
        canvas.drawLine(x, (getHeight() - h) / 2, x, (getHeight() + h) / 2, paint);
      }
    }
  }

  /**
   * Picture size inside its bubble, in design units: the picture's own proportions, held within
   * what a round screen can show. Very tall or wide pictures are cropped at the limit.
   */
  static int[] mediaSize(MediaItem media, boolean out) {
    int widest = out ? 158 : 150, tallest = 150, narrowest = 100;
    float ratio = media.width > 0 && media.height > 0 ? media.width / (float) media.height : 1.6f;
    int w = widest, h = Math.round(w / ratio);
    if (h > tallest) {
      h = tallest;
      w = Math.max(narrowest, Math.round(h * ratio));
    }
    return new int[] {w, Math.max(64, h)};
  }

  /** Music: a cover with the title and artist, so it cannot be mistaken for a voice message. */
  private void music(LinearLayout b, MediaItem media, Runnable open) {
    LinearLayout row = line(false);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(d(2), d(2), d(6), d(2));
    FrameLayout cover = new FrameLayout(c);
    cover.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {0xffffa24b, 0xffd8436f}) {
          {
            setCornerRadius(d(10));
          }
        });
    cover.setClipToOutline(true);
    TextView note = text("♫", 20, Color.WHITE, true);
    note.setGravity(Gravity.CENTER);
    cover.addView(note, -1, -1);
    if (MediaItem.valid(media.thumbnail)) {
      ImageView art = new ImageView(c);
      art.setScaleType(ImageView.ScaleType.CENTER_CROP);
      cover.addView(art, -1, -1);
      images.load(art, media.thumbnail, d(40));
    }
    row.addView(cover, d(40), d(40));
    LinearLayout column = line(true);
    column.setPadding(d(8), 0, 0, 0);
    TextView title = text(media.label, 12, Color.WHITE, true);
    title.setMaxWidth(d(100));
    column.addView(title, -2, -2);
    String time =
        media.duration > 0
            ? String.format(Locale.ROOT, "%d:%02d", media.duration / 60, media.duration % 60)
            : "";
    String under = media.subtitle + (media.subtitle.isEmpty() || time.isEmpty() ? "" : " · ") + time;
    if (!under.isEmpty()) {
      TextView detail = text(under, 10, 0xb3ffffff, false);
      detail.setMaxWidth(d(100));
      column.addView(detail, -2, -2);
    }
    row.addView(column, -2, -2);
    row.setContentDescription("Play " + media.label);
    row.setOnClickListener(v -> open.run());
    row.setOnLongClickListener(v -> b.performLongClick());
    b.addView(row, -2, -2);
  }

  /** Marks how much of a voice bubble's waveform has been heard; negative when not playing. */
  void progress(View wave, float fraction) {
    if (!(wave instanceof Wave)) return;
    ((Wave) wave).played = fraction;
    wave.invalidate();
  }

  private void voice(LinearLayout b, MediaItem media, Runnable open) {
    LinearLayout row = line(false);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(d(2), d(2), d(8), d(2));
    ImageView play = new ImageView(c);
    play.setTag("voice-play");
    play.setImageResource(R.drawable.play_media);
    play.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    play.setPadding(d(4), d(4), d(3), d(4));
    play.setBackground(shape(0xff2b95e9, 30));
    row.addView(play, d(34), d(34));
    LinearLayout column = line(true);
    column.setPadding(d(8), 0, 0, 0);
    Wave wave = new Wave(media.file == null ? 7 : media.file.optInt("id"));
    wave.setTag("voice-wave");
    column.addView(wave, d(88), d(20));
    String time =
        media.duration > 0
            ? String.format(Locale.ROOT, "%d:%02d", media.duration / 60, media.duration % 60)
            : "";
    boolean note = media.voice;
    column.addView(text(note ? time : media.label + (time.isEmpty() ? "" : " · " + time), 10, 0xd9ffffff, false), -2, -2);
    row.addView(column, -2, -2);
    row.setContentDescription("Play " + media.label);
    row.setOnClickListener(v -> open.run());
    row.setOnLongClickListener(v -> b.performLongClick());
    b.addView(row, -2, -2);
  }

  void preview(LinearLayout b, MediaItem media, boolean out, Runnable open) {
    if (media.kind == MediaItem.Kind.AUDIO && !media.spoiler) {
      if (media.voice) voice(b, media, open);
      else music(b, media, open);
      return;
    }
    boolean audio = media.kind == MediaItem.Kind.AUDIO, photo = media.kind == MediaItem.Kind.PHOTO;
    boolean round = media.kind == MediaItem.Kind.ROUND;
    FrameLayout frame = new FrameLayout(c);
    frame.setBackground(round ? shape(0xff121b26, 80) : mediaMask(0xff121b26, out));
    frame.setClipToOutline(true);
    b.addView(
        frame,
        new LinearLayout.LayoutParams(
            round ? d(92) : -1, d(audio ? 45 : round ? 92 : mediaSize(media, out)[1])));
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
    if (!audio && !media.spoiler && !round && !(photo && media.duration == 0)) {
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
