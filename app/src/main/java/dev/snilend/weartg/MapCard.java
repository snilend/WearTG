package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.content.Context;
import android.graphics.*;
import android.widget.FrameLayout;
import android.widget.ImageView;
import org.json.JSONObject;

/**
 * A location preview: Telegram's map picture with a pin on the spot. Until the picture arrives, or
 * if it never does, a drawn street plan stands in for it.
 */
final class MapCard extends FrameLayout {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final ImageView map;
  private final long seed;
  private final float unit;

  MapCard(Context c, Telegram td, WatchImages images, long chat, JSONObject where, int width, int height) {
    super(c);
    unit = Ui.unit(c);
    setWillNotDraw(false);
    double latitude = where.optDouble("latitude"), longitude = where.optDouble("longitude");
    // The same place always gets the same stand-in plan.
    seed = Math.round(latitude * 1000) * 31 + Math.round(longitude * 1000);
    setContentDescription("Location");
    map = new ImageView(c);
    map.setScaleType(ImageView.ScaleType.CENTER_CROP);
    addView(map, -1, -1);
    Pin pin = new Pin(c);
    addView(pin, new LayoutParams(Math.round(26 * unit), Math.round(32 * unit), android.view.Gravity.CENTER));
    pin.setTranslationY(-13 * unit); // the tip, not the middle, marks the spot
    td.send(
        obj(
            "getMapThumbnailFile",
            "location",
            obj("location", "latitude", latitude, "longitude", longitude, "horizontal_accuracy", 0),
            "zoom",
            15,
            "width",
            Math.min(1024, width),
            "height",
            Math.min(1024, height),
            "scale",
            2,
            "chat_id",
            chat),
        file -> {
          if (MediaItem.valid(file)) images.load(map, file, Math.round(Math.max(width, height) * unit));
        });
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight();
    canvas.drawColor(0xff24282c);
    java.util.Random r = new java.util.Random(seed);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0xff22362b); // a park
    canvas.drawRoundRect(w * .08f, h * .12f, w * .36f, h * .5f, 8 * unit, 8 * unit, paint);
    paint.setColor(0xff1d3348); // water
    Path shore = new Path();
    shore.moveTo(w * .68f, h);
    shore.quadTo(w * .72f, h * .62f, w, h * .55f);
    shore.lineTo(w, h);
    canvas.drawPath(shore, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    for (int i = 0; i < 7; i++) {
      boolean main = i < 2;
      paint.setColor(main ? 0xff565d64 : 0xff383e44);
      paint.setStrokeWidth((main ? 5 : 2.5f) * unit);
      float at = .12f + .76f * r.nextFloat(), lean = (r.nextFloat() - .5f) * .3f;
      if (i % 2 == 0) canvas.drawLine(0, h * at, w, h * (at + lean), paint);
      else canvas.drawLine(w * at, 0, w * (at + lean), h, paint);
    }
  }

  private final class Pin extends android.view.View {
    Pin(Context c) {
      super(c);
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float w = getWidth(), x = w / 2, radius = w * .4f, y = radius + unit;
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(0x55000000);
      canvas.drawOval(x - radius * .6f, getHeight() - 4 * unit, x + radius * .6f, getHeight(), paint);
      paint.setColor(0xffff5a52);
      Path drop = new Path();
      drop.moveTo(x, getHeight() - 2 * unit);
      drop.cubicTo(x - radius * .2f, y + radius * 1.5f, x - radius, y + radius * .8f, x - radius, y);
      drop.arcTo(x - radius, y - radius, x + radius, y + radius, 180, 180, false);
      drop.cubicTo(x + radius, y + radius * .8f, x + radius * .2f, y + radius * 1.5f, x, getHeight() - 2 * unit);
      canvas.drawPath(drop, paint);
      paint.setColor(Color.WHITE);
      canvas.drawCircle(x, y, radius * .38f, paint);
    }
  }
}
