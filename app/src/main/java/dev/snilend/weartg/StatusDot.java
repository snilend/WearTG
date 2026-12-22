package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A green dot set into the corner of the avatar while the other side is online. */
final class StatusDot extends View {
  private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float unit;
  private boolean online;

  StatusDot(Context c) {
    super(c);
    unit = Ui.unit(c);
  }

  void show(boolean next) {
    online = next;
    setContentDescription(next ? "online" : "");
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    if (!online) return;
    float x = getWidth() / 2f + 7 * unit, y = getHeight() / 2f + 7 * unit;
    // A gap in the band's colour cuts the dot out of the picture, so the two never blend.
    fill.setColor(0xff26262c);
    canvas.drawCircle(x, y, 5.4f * unit, fill);
    fill.setColor(0xff35d07f);
    canvas.drawCircle(x, y, 3.6f * unit, fill);
  }
}
