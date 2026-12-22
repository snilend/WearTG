package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A plain turning arc. The system indicator spends part of its cycle almost invisible. */
final class Spinner extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float unit;

  Spinner(Context c) {
    super(c);
    unit = Ui.unit(c);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeWidth(4 * unit);
    paint.setColor(MainActivity.SKY);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float inset = 3 * unit, turn = (android.os.SystemClock.uptimeMillis() % 900) * .4f;
    canvas.drawArc(inset, inset, getWidth() - inset, getHeight() - inset, turn, 270, false, paint);
    postInvalidateOnAnimation();
  }
}
