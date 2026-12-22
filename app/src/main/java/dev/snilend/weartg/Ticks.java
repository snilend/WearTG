package dev.snilend.weartg;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

/** Sent and read marks as thin strokes the height of the digits: one tick, or two overlapping. */
final class Ticks extends ReplacementSpan {
  private final boolean read;

  private Ticks(boolean read) {
    this.read = read;
  }

  static CharSequence after(String time, boolean read) {
    SpannableString text = new SpannableString(time + "  ");
    text.setSpan(new Ticks(read), time.length() + 1, time.length() + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return text;
  }

  @Override
  public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
    return (int) Math.ceil(paint.getTextSize() * (read ? 1.15f : .85f));
  }

  @Override
  public void draw(
      Canvas canvas, CharSequence text, int start, int end,
      float x, int top, int baseline, int bottom, Paint paint) {
    float size = paint.getTextSize();
    Paint pen = new Paint(paint);
    pen.setStyle(Paint.Style.STROKE);
    pen.setStrokeWidth(Math.max(1f, size * .09f));
    pen.setStrokeCap(Paint.Cap.ROUND);
    pen.setStrokeJoin(Paint.Join.ROUND);
    float high = baseline - size * .62f, middle = baseline - size * .3f, low = baseline - size * .06f;
    Path path = new Path();
    path.moveTo(x + size * .04f, middle);
    path.lineTo(x + size * .28f, low);
    path.lineTo(x + size * .76f, high);
    if (read) {
      // The second tick shows only the part the first one does not cover.
      path.moveTo(x + size * .5f, low - size * .04f);
      path.lineTo(x + size * .54f, low);
      path.lineTo(x + size * 1.04f, high);
    }
    canvas.drawPath(path, pen);
  }
}
