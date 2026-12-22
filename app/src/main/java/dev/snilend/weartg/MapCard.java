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

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
    java.util.Random r = new java.util.Random(seed);
    canvas.drawColor(0xff1f2429);
    canvas.save();
    // The whole plan is turned a little, so it does not read as graph paper.
    canvas.rotate(-25 + r.nextInt(50), cx, cy);
    float reach = (float) Math.hypot(w, h) / 2 + 8 * unit;
    float block = 30 * unit;
    paint.setStyle(Paint.Style.FILL);
    for (float x = cx - reach - r.nextFloat() * block; x < cx + reach; x += block)
      for (float y = cy - reach - r.nextFloat() * block; y < cy + reach; y += block) {
        int kind = r.nextInt(10);
        paint.setColor(kind == 0 ? 0xff24402f : 0xff2a3138); // a park, else a built block
        canvas.drawRoundRect(
            x + 3 * unit, y + 3 * unit, x + block - 3 * unit, y + block - 3 * unit,
            4 * unit, 4 * unit, paint);
      }
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    // A river on one side, then a main road crossing near the spot, casing first.
    float side = r.nextBoolean() ? 1 : -1;
    path.reset();
    path.moveTo(cx - reach, cy + side * h * .34f);
    path.cubicTo(
        cx - reach / 3, cy + side * h * .12f, cx + reach / 3, cy + side * h * .62f,
        cx + reach, cy + side * h * .36f);
    paint.setColor(0xff1b4466);
    paint.setStrokeWidth(13 * unit);
    canvas.drawPath(path, paint);
    path.reset();
    path.moveTo(cx - reach, cy - side * h * .1f);
    path.quadTo(cx, cy + side * h * .08f, cx + reach, cy - side * h * .2f);
    for (int pass = 0; pass < 2; pass++) {
      paint.setColor(pass == 0 ? 0xff14181b : 0xff9c8552);
      paint.setStrokeWidth((pass == 0 ? 10 : 6) * unit);
      canvas.drawPath(path, paint);
    }
    paint.setColor(0xff5c6670);
    paint.setStrokeWidth(4 * unit);
    float across = cx + (r.nextFloat() - .5f) * w * .3f;
    canvas.drawLine(across, cy - reach, across + 8 * unit, cy + reach, paint);
    canvas.restore();
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0x333ea6ff);
    canvas.drawCircle(cx, cy, 20 * unit, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(unit);
    paint.setColor(0xaa3ea6ff);
    canvas.drawCircle(cx, cy, 20 * unit, paint);
    pin(canvas, cx, cy);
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
