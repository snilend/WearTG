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
  private final Glass glass;
  private final Path band = new Path(), outline = new Path();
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
    density = Ui.unit(c);
    glass = new Glass(this, density);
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
    glass.attach();
    tick.run();
  }

  @Override
  protected void onDetachedFromWindow() {
    glass.detach();
    handler.removeCallbacks(tick);
    super.onDetachedFromWindow();
  }

  /** Band geometry in design units, shared with the buttons that sit on the same orbit. */
  static final float GAP = 5, THICKNESS = 27;

  /** Radius of the band's centre line for a screen of the given pixel radius. */
  static float orbit(float screenRadius, float unit) {
    return screenRadius - (GAP + THICKNESS * .5f) * unit;
  }

  @Override
  protected void onMeasure(int w, int h) {
    int side = Math.round(Math.min(
        getResources().getDisplayMetrics().widthPixels,
        getResources().getDisplayMetrics().heightPixels));
    setMeasuredDimension(side, side);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    // A curved band concentric with the bezel, ends rounded, floating a little inside the rim:
    // a thick round-capped arc stroke, with the time bent along its centre line.
    float cx = getWidth() * .5f, cy = getHeight() * .5f;
    float r = orbit(Math.min(cx, cy), density);
    float width = text.measureText(time);
    float pad = 22 * density;
    float sweep = (float) Math.toDegrees((width + 2 * pad) / r);
    cap.setStyle(Paint.Style.STROKE);
    cap.setStrokeCap(Paint.Cap.ROUND);
    cap.setStrokeWidth(THICKNESS * density - 0);
    box.set(cx - r, cy - r, cx + r, cy + r);
    // round caps add half the thickness at each end; remove it from the arc itself
    float capDeg = (float) Math.toDegrees(THICKNESS * density * .5f / r);
    float inner = Math.max(1, sweep - 2 * capDeg);
    band.reset();
    band.addArc(box, 270 - inner * .5f, inner);
    outline.reset();
    cap.getFillPath(band, outline);
    glass.draw(canvas, outline);
    float baseline = r - text.getTextSize() * .36f;
    float ts = (float) Math.toDegrees(width / baseline);
    arc.reset();
    arc.addArc(cx - baseline, cy - baseline, cx + baseline, cy + baseline, 270 - ts * .5f, ts);
    canvas.drawTextOnPath(time, arc, 0, 0, text);
  }
}
