package dev.snilend.weartg;

import android.view.MotionEvent;

/**
 * Two-finger zoom and pan. ScaleGestureDetector ignores fingers closer than the system's minimum
 * span (about 27 mm), which is nearly the whole width of a watch, so pinching never started.
 */
final class Pinch {
  interface Target {
    void zoom(float factor, float x, float y);

    void pan(float dx, float dy);
  }

  private final Target target;
  private float span, x, y;
  /** True from the second finger going down until the next gesture starts. */
  boolean active;

  Pinch(Target target) {
    this.target = target;
  }

  void onTouch(MotionEvent e) {
    int action = e.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) active = false;
    if (action != MotionEvent.ACTION_MOVE) {
      span = 0; // fingers changed: measure afresh on the next move
      return;
    }
    if (e.getPointerCount() < 2) return;
    active = true;
    float nextSpan = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    float nextX = (e.getX(0) + e.getX(1)) / 2, nextY = (e.getY(0) + e.getY(1)) / 2;
    if (span > 0 && nextSpan > 0) {
      target.zoom(nextSpan / span, nextX, nextY);
      target.pan(nextX - x, nextY - y);
    }
    span = nextSpan;
    x = nextX;
    y = nextY;
  }
}
