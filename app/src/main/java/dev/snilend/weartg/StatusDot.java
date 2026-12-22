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

  /** Everything stays inside the avatar, so nothing sticks out of the header band. */
  @Override
  protected void onDraw(Canvas canvas) {
    if (state == NONE) return;
    float x = getWidth() / 2f, y = getHeight() / 2f, face = getWidth() / 2f;
    if (state == TYPING) {
      fill.setColor(0xb30a3f6b);
      canvas.drawCircle(x, y, face, fill);
      int step = (int) (System.currentTimeMillis() / 250 % 3);
      for (int i = 0; i < 3; i++) {
        fill.setColor(i == step ? 0xffffffff : 0x80ffffff);
        canvas.drawCircle(x + (i - 1) * 5.5f * unit, y, (i == step ? 2.3f : 1.8f) * unit, fill);
      }
      postInvalidateDelayed(250);
      return;
    }
    float corner = face * .66f, r = 3.2f * unit;
    fill.setColor(0xff26262c);
    canvas.drawCircle(x + corner * .72f, y + corner * .72f, r + 1.3f * unit, fill);
    fill.setColor(state == ONLINE ? 0xff35d07f : 0xff8a8a93);
    canvas.drawCircle(x + corner * .72f, y + corner * .72f, r, fill);
  }
}
