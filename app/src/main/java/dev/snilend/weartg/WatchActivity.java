package dev.snilend.weartg;

import android.app.Activity;
import android.os.*;
import android.view.*;
import android.view.animation.DecelerateInterpolator;

/** Deliver hardware Back and edge swipes to the current page before dismissing the activity. */
abstract class WatchActivity extends Activity {
  private float startX, startY;
  private boolean tracking, drag;
  private View dragged;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (Build.VERSION.SDK_INT >= 33)
      getOnBackInvokedDispatcher()
          .registerOnBackInvokedCallback(
              android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
  }

  boolean edgeOnly() {
    return false;
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    int a = event.getActionMasked();
    float dx = event.getX() - startX, dy = event.getY() - startY;
    int width = getWindow().getDecorView().getWidth();
    if (a == MotionEvent.ACTION_DOWN) {
      startX = event.getX();
      startY = event.getY();
      tracking = startX < width * (edgeOnly() ? .17f : .42f);
      drag = false;
    } else if (a == MotionEvent.ACTION_POINTER_DOWN && !drag) tracking = false;
    if (tracking && a == MotionEvent.ACTION_MOVE && !drag) {
      int slop = ViewConfiguration.get(this).getScaledTouchSlop();
      if (Math.abs(dy) > slop || dx < -slop) tracking = false;
      else if (dx > slop && dx > Math.abs(dy) * 1.6f) {
        ViewGroup host = findViewById(android.R.id.content);
        if (host.getChildCount() == 0) return super.dispatchTouchEvent(event);
        dragged = host.getChildAt(host.getChildCount() - 1);
        drag = true;
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
      }
    }
    if (!drag) return super.dispatchTouchEvent(event);
    if (a == MotionEvent.ACTION_MOVE) dragged.setTranslationX(Math.max(0, dx) * .82f);
    if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
      drag = false;
      tracking = false;
      boolean pop = a == MotionEvent.ACTION_UP && dx > width * .23f;
      if (pop) {
        dragged.setTranslationX(0);
        onBackPressed();
      } else
        dragged
            .animate()
            .translationX(0)
            .setDuration(150)
            .setInterpolator(new DecelerateInterpolator())
            .start();
      dragged = null;
    }
    return true;
  }
}
