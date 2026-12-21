package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** The other side's state, drawn on the corner of the avatar: online, offline or typing. */
final class StatusDot extends View {
  static final int NONE = 0, ONLINE = 1, OFFLINE = 2, TYPING = 3;
  private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float unit;
  private int state = NONE;

  StatusDot(Context c) {
    super(c);
    unit = Ui.unit(c);
  }

  void show(int next) {
    if (state == next) return;
    state = next;
    setContentDescription(
        state == ONLINE ? "online" : state == OFFLINE ? "offline" : state == TYPING ? "typing" : "");
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    if (state == NONE) return;
    float x = getWidth() / 2f, y = getHeight() / 2f, r = 4.5f * unit, rim = 1.5f * unit;
    if (state != TYPING) {
      fill.setColor(0xff000000);
      canvas.drawCircle(x, y, r + rim, fill);
      fill.setColor(state == ONLINE ? 0xff35d07f : 0xff6b6b75);
      canvas.drawCircle(x, y, r, fill);
      if (state == OFFLINE) {
        fill.setColor(0xff000000);
        canvas.drawCircle(x, y, r * .42f, fill);
      }
      return;
    }
    float half = 9 * unit;
    fill.setColor(0xff000000);
    canvas.drawRoundRect(x - half - rim, y - r - rim, x + half + rim, y + r + rim, r + rim, r + rim, fill);
    fill.setColor(0xff189af7);
    canvas.drawRoundRect(x - half, y - r, x + half, y + r, r, r, fill);
    int step = (int) (System.currentTimeMillis() / 250 % 3);
    for (int i = 0; i < 3; i++) {
      fill.setColor(i == step ? 0xffffffff : 0x88ffffff);
      canvas.drawCircle(x + (i - 1) * 5 * unit, y, 1.6f * unit, fill);
    }
    postInvalidateDelayed(250);
  }
}
