package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import org.json.JSONObject;

/**
 * A location preview drawn entirely as vectors: a street plan that is always the same for the same
 * place, with the accuracy circle and a pin on the spot. No map picture is downloaded.
 */
final class MapCard extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path = new Path();
  private final long seed;
  private final float unit;

  MapCard(Context c, JSONObject where) {
    super(c);
    unit = Ui.unit(c);
    seed =
        Math.round(where.optDouble("latitude") * 1000) * 31
            + Math.round(where.optDouble("longitude") * 1000);
    setContentDescription("Location");
  }

  private boolean pinned = true;

  /** Without the pin while the position is still unknown. */
  void pinned(boolean value) {
    pinned = value;
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
    java.util.Random r = new java.util.Random(seed);
    canvas.drawColor(0xff1c1d21);
    canvas.save();
    canvas.rotate(-20 + r.nextInt(40), cx, cy);
    float reach = (float) Math.hypot(w, h) / 2;
    paint.setStyle(Paint.Style.STROKE);
    paint.setColor(0xff2c2e34);
    paint.setStrokeWidth(7 * unit);
    canvas.drawLine(cx - reach, cy + 14 * unit, cx + reach, cy + 14 * unit, paint);
    float across = cx + (r.nextBoolean() ? 1 : -1) * 26 * unit;
    canvas.drawLine(across, cy - reach, across, cy + reach, paint);
    canvas.restore();
    if (pinned) pin(canvas, cx, cy);
  }

  /** A drop whose tip marks the spot. */
  private void pin(Canvas canvas, float x, float tip) {
    float radius = 9 * unit, y = tip - 20 * unit;
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0x66000000);
    canvas.drawOval(x - 6 * unit, tip - 2 * unit, x + 6 * unit, tip + 2 * unit, paint);
    paint.setColor(0xffff5a52);
    path.reset();
    path.moveTo(x, tip);
    path.cubicTo(x - radius * .2f, y + radius * 1.5f, x - radius, y + radius * .9f, x - radius, y);
    path.arcTo(x - radius, y - radius, x + radius, y + radius, 180, 180, false);
    path.cubicTo(x + radius, y + radius * .9f, x + radius * .2f, y + radius * 1.5f, x, tip);
    canvas.drawPath(path, paint);
    paint.setColor(0xffffffff);
    canvas.drawCircle(x, y, radius * .4f, paint);
  }
}
