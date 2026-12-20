package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Background for a top-centred bar: a curved band concentric with the round bezel, rounded ends. */
final class ArcBack extends Drawable {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF box = new RectF();
  private final float unit, radius, top;

  /** @param top distance in pixels from the screen's top edge to the top of the view */
  ArcBack(Context c, int color, float top) {
    unit = Ui.unit(c);
    radius = Math.min(c.getResources().getDisplayMetrics().widthPixels, c.getResources().getDisplayMetrics().heightPixels) * .5f;
    this.top = top;
    paint.setColor(color);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
  }

  @Override
  public void draw(Canvas canvas) {
    float w = getBounds().width(), h = getBounds().height();
    float cx = getBounds().left + w * .5f, cy = getBounds().top + radius - top;
    float orbit = radius - top - h * .5f;
    paint.setStrokeWidth(h);
    float half = (float) Math.asin(Math.min(1, Math.max(0, (w * .5f - h * .5f) / orbit)));
    float deg = (float) Math.toDegrees(half);
    box.set(cx - orbit, cy - orbit, cx + orbit, cy + orbit);
    canvas.drawArc(box, 270 - deg, 2 * deg, false, paint);
  }

  @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
  @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
  @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
