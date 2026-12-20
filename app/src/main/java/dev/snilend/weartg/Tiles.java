package dev.snilend.weartg;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** Samsung-style settings rows shared by every screen: connected rounded tiles and switches. */
final class Tiles {
  static final int SKY = 0xff50b6ff, INK = 0xff0a3f6b, PANEL = 0xff202023, MUTED = 0xffabbdcb;

  private static final class Look {
    final int bg;
    boolean topBig = true;
    Look(int bg) {
      this.bg = bg;
    }
  }

  private Tiles() {}

  static TextView label(Context c, LinearLayout list, String value, int size, int color) {
    TextView t = new TextView(c);
    t.setText(value);
    Ui.size(t, size);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER);
    t.setPadding(Ui.px(c, 6), Ui.px(c, 5), Ui.px(c, 6), Ui.px(c, 5));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = Ui.px(c, 4);
    list.addView(t, lp);
    return t;
  }

  private static void shape(Context c, TextView t, boolean topBig, boolean bottomBig) {
    float big = Ui.px(c, 26), small = Ui.px(c, 12);
    float top = topBig ? big : small, bottom = bottomBig ? big : small;
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(((Look) t.getTag()).bg);
    shape.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
    t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x447adaff), shape, null));
  }

  /** One row; rows added one after another join into a single block with small inner corners. */
  static TextView tile(
      Context c, LinearLayout list, String s, int color, int bg, Runnable action) {
    TextView t = label(c, list, s, 15, color);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setMinHeight(Ui.px(c, 48));
    t.setPadding(Ui.px(c, 16), Ui.px(c, 9), Ui.px(c, 16), Ui.px(c, 9));
    t.setTag(new Look(bg == 0xff202024 ? PANEL : bg));
    int at = list.indexOfChild(t);
    View before = at > 0 ? list.getChildAt(at - 1) : null;
    boolean joined = before != null && before.getTag() instanceof Look;
    if (joined) {
      shape(c, (TextView) before, ((Look) before.getTag()).topBig, false);
      ((LinearLayout.LayoutParams) before.getLayoutParams()).bottomMargin = Ui.px(c, 2);
    }
    ((Look) t.getTag()).topBig = !joined;
    shape(c, t, !joined, true);
    if (action != null) t.setOnClickListener(v -> action.run());
    t.setFilterTouchesWhenObscured(true);
    return t;
  }

  /** A tile with a small grey caption under its title, e.g. a setting and its current value. */
  static TextView valueTile(
      Context c, LinearLayout list, String title, String value, Runnable action) {
    SpannableStringBuilder text = new SpannableStringBuilder(title);
    if (value != null && !value.isEmpty()) {
      int from = text.length() + 1;
      text.append('\n').append(value);
      text.setSpan(new RelativeSizeSpan(.8f), from, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      text.setSpan(
          new ForegroundColorSpan(MUTED), from, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    TextView t = tile(c, list, "", Color.WHITE, PANEL, action);
    t.setText(text);
    return t;
  }

  static Drawable switchLook(Context c, boolean on) {
    int w = Ui.px(c, 44), h = Ui.px(c, 26);
    GradientDrawable track = new GradientDrawable();
    track.setColor(on ? 0xff189af7 : 0xff48484e);
    track.setCornerRadius(Ui.px(c, 13));
    track.setSize(w, h);
    GradientDrawable thumb = new GradientDrawable();
    thumb.setShape(GradientDrawable.OVAL);
    thumb.setColor(Color.WHITE);
    thumb.setSize(Ui.px(c, 20), Ui.px(c, 20));
    LayerDrawable look = new LayerDrawable(new Drawable[] {track, thumb});
    look.setLayerGravity(1, (on ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
    look.setLayerInset(1, Ui.px(c, 3), 0, Ui.px(c, 3), 0);
    look.setBounds(0, 0, w, h);
    return look;
  }

  /** A row with an on/off switch; flips instantly and reports the new state. */
  static TextView toggle(
      Context c, LinearLayout list, String s, boolean on, Consumer<Boolean> change) {
    boolean[] state = {on};
    TextView t = tile(c, list, s, Color.WHITE, PANEL, null);
    t.setCompoundDrawablePadding(Ui.px(c, 8));
    t.setCompoundDrawables(null, null, switchLook(c, on), null);
    t.setOnClickListener(
        v -> {
          state[0] = !state[0];
          t.setCompoundDrawables(null, null, switchLook(c, state[0]), null);
          change.accept(state[0]);
        });
    return t;
  }
}
