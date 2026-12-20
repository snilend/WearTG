package dev.snilend.weartg;

import android.content.Context;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.TextView;

/** One scale for everything: the layout is drawn for a 240-unit wide screen and stretched to the real one. */
final class Ui {
  private static final float DESIGN_WIDTH = 240f;

  private Ui() {}

  static float unit(Context c) {
    DisplayMetrics m = c.getResources().getDisplayMetrics();
    return Math.min(m.widthPixels, m.heightPixels) / DESIGN_WIDTH;
  }

  static int px(Context c, float v) {
    return Math.round(v * unit(c));
  }

  /** Text size in design units: independent of the system font size and density. */
  static void size(TextView t, float v) {
    t.setTextSize(TypedValue.COMPLEX_UNIT_PX, v * unit(t.getContext()));
  }
}
