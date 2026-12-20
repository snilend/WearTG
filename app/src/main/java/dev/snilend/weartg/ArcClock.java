package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.View;
import java.util.Calendar;

/** Clock that hugs the top edge of a round screen: a dark cap with the time bent along the bezel. */
final class ArcClock extends View {
  private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path arc = new Path();
  private final RectF box = new RectF();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final float density;
  private String time = "";
  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          update();
          long now = System.currentTimeMillis();
          handler.postDelayed(this, 60_000 - now % 60_000 + 50);
        }
      };

  ArcClock(Context c) {
    super(c);
    density = c.getResources().getDisplayMetrics().density;
    cap.setColor(0xe6141416);
    text.setColor(0xffffffff);
    text.setTextSize(13 * density);
    text.setTypeface(Typeface.DEFAULT_BOLD);
    text.setTextAlign(Paint.Align.LEFT);
    update();
  }

  private void update() {
    String pattern = DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm";
    time = DateFormat.format(pattern, Calendar.getInstance()).toString();
    invalidate();
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    tick.run();
  }

  @Override
  protected void onDetachedFromWindow() {
    handler.removeCallbacks(tick);
    super.onDetachedFromWindow();
  }

  @Override
  protected void onMeasure(int w, int h) {
    setMeasuredDimension(Math.round(96 * density), Math.round(34 * density));
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight();
    // The cap starts above the view, so the physical circle trims it into an edge-hugging shape.
    box.set(0, -h, w, h);
    canvas.drawRoundRect(box, 18 * density, 18 * density, cap);
    float screenRadius =
        Math.min(
                getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels)
            * .5f;
    float r = screenRadius - 15 * density; // text baseline radius around the screen centre
    float cy = screenRadius - getTop(); // centre of the screen in view coordinates
    float width = text.measureText(time);
    float sweep = (float) Math.toDegrees(width / r);
    arc.reset();
    arc.addArc(w * .5f - r, cy - r, w * .5f + r, cy + r, 270 - sweep * .5f, sweep);
    canvas.drawTextOnPath(time, arc, 0, 0, text);
  }
}
