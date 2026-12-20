package dev.snilend.weartg;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** A normal ScrollView with circular-screen presentation and accumulated crown scrolling. */
public final class WatchScroll extends ScrollView {
  private final Paint indicator = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF arc = new RectF();
  private final float density;
  private final float rotaryFactor;
  private Boolean roundOverride;
  private boolean gentle;
  private boolean animating;
  private float targetY;
  private long previousFrame;
  private long indicatorUntil;
  private final Runnable fadeIndicator = this::invalidate;

  public WatchScroll(Context c) {
    super(c);
    density = getResources().getDisplayMetrics().density;
    rotaryFactor = ViewConfiguration.get(c).getScaledVerticalScrollFactor();
    setVerticalScrollBarEnabled(false);
    setHorizontalScrollBarEnabled(false);
    indicator.setStyle(Paint.Style.STROKE);
    indicator.setStrokeWidth(2 * density);
    indicator.setStrokeCap(Paint.Cap.ROUND);
  }

  /** Override the hardware shape for previews; rectangular mode restores child properties. */
  public void setRound(boolean round) {
    roundOverride = round;
    transformChildren();
    invalidate();
  }

  /** Conversations keep text readable: only a light curve and a late fade at the bezel. */
  public void setGentle(boolean gentle) {
    this.gentle = gentle;
  }

  private boolean isRound() {
    return roundOverride != null
        ? roundOverride
        : getResources().getConfiguration().isScreenRound();
  }

  /** Positive logical encoder steps move down. Pass the negative AXIS_SCROLL value here. */
  public void rotary(float steps) {
    if (!Float.isFinite(steps) || steps == 0) return;
    if (!animating) {
      // Stop any touch fling before taking ownership of the scroll position.
      super.fling(0);
      targetY = getScrollY();
      previousFrame = SystemClock.uptimeMillis();
    }
    targetY = Math.max(0, Math.min(scrollRange(), targetY + steps * rotaryFactor));
    showIndicator();
    if (!animating) {
      animating = true;
      postOnAnimation(rotaryFrame);
    }
  }

  private final Runnable rotaryFrame =
      new Runnable() {
        @Override
        public void run() {
          if (!animating) return;
          long now = SystemClock.uptimeMillis();
          float elapsed = Math.max(1, Math.min(64, now - previousFrame));
          previousFrame = now;
          targetY = Math.max(0, Math.min(scrollRange(), targetY));
          float remaining = targetY - getScrollY();
          if (Math.abs(remaining) <= 1) {
            scrollTo(0, Math.round(targetY));
            animating = false;
            return;
          }
          float fraction = 1 - (float) Math.exp(-elapsed / 65f);
          int delta = Math.round(remaining * fraction);
          if (delta == 0) delta = remaining > 0 ? 1 : -1;
          scrollTo(0, getScrollY() + delta);
          postOnAnimation(this);
        }
      };

  void shiftForHistory(int pixels) {
    if (animating) targetY += pixels;
    else super.fling(0);
    scrollBy(0, pixels);
  }

  private int scrollRange() {
    if (getChildCount() == 0) return 0;
    View child = getChildAt(0);
    int margins = 0;
    if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
      ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
      margins = p.topMargin + p.bottomMargin;
    }
    return Math.max(
        0, child.getHeight() + margins - getHeight() + getPaddingTop() + getPaddingBottom());
  }

  private void stopRotary() {
    animating = false;
    removeCallbacks(rotaryFrame);
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) stopRotary();
    return super.dispatchTouchEvent(event);
  }

  @Override
  public void fling(int velocityY) {
    stopRotary();
    super.fling(velocityY);
  }

  @Override
  protected void onScrollChanged(int x, int y, int oldX, int oldY) {
    super.onScrollChanged(x, y, oldX, oldY);
    transformChildren();
    if (y != oldY) showIndicator();
  }

  @Override
  protected void onLayout(boolean changed, int l, int t, int r, int b) {
    super.onLayout(changed, l, t, r, b);
    transformChildren();
  }

  @Override
  protected void onConfigurationChanged(Configuration configuration) {
    super.onConfigurationChanged(configuration);
    requestLayout();
    invalidate();
  }

  private void transformChildren() {
    if (getChildCount() == 0 || !(getChildAt(0) instanceof LinearLayout)) return;
    LinearLayout list = (LinearLayout) getChildAt(0);
    int count = list.getChildCount();
    if (count == 0) return;
    boolean round = isRound();
    float middle = getHeight() * .5f;
    float radius = Math.max(1, Math.min(getWidth(), getHeight()) * .5f);
    float contentMiddle = getScrollY() + middle - list.getTop();
    int anchor = -1;
    float nearest = Float.MAX_VALUE;
    for (int i = 0; i < count; i++) {
      View v = list.getChildAt(i);
      if (v.getVisibility() == GONE) continue;
      float center = (v.getTop() + v.getBottom()) * .5f;
      float distance = Math.abs(center - contentMiddle);
      float gapToCenter = Math.max(0, distance - v.getHeight() * .5f);
      if (gapToCenter < nearest) {
        nearest = gapToCenter;
        anchor = i;
      }
      float scale = 1;
      float alpha = 1;
      if (round && v.getHeight() < getHeight() * .65f) {
        // Keep the central reading area untouched, including the center of tall messages.
        float edge = Math.max(0, distance - v.getHeight() * .2f);
        float progress = clamp((edge / radius - .30f) / .58f);
        float eased = progress * progress * (3 - 2 * progress);
        float normalized = Math.min(.98f, edge / radius);
        float chord = 2 * radius * (float) Math.sqrt(1 - normalized * normalized);
        float available = chord / Math.max(1, v.getWidth());
        float edgeScale = Math.max(.81f, Math.min(.86f, available));
        scale = 1 - eased * (1 - edgeScale);
        // Follow the bezel gently, then fade the last sliver so nothing pokes past the circle.
        float outer = Math.min(.99f, (distance + v.getHeight() * .5f) / radius);
        float fit = (2 * radius * (float) Math.sqrt(1 - outer * outer) - 6 * density)
            / Math.max(1, v.getWidth());
        float soft = 1 - (gentle ? .4f : .55f) * (1 - Math.max(gentle ? .92f : .8f, Math.min(1, fit)));
        scale = Math.min(scale, soft);
        float fade = clamp((outer - (gentle ? .96f : .92f)) / (gentle ? .04f : .07f));
        alpha = 1 - fade * fade * (3 - 2 * fade);
      }
      v.setAlpha(alpha);
      v.setPivotX(v.getWidth() * .5f);
      v.setPivotY(v.getHeight() * .5f);
      v.setScaleX(scale);
      v.setScaleY(scale);
      if (!round) v.setTranslationY(0);
    }
    if (!round || anchor < 0) return;
    // Pack scaled rows against their neighbors, retaining only the actual layout margins.
    // Real View properties keep Android's hit testing and accessibility bounds in sync.
    View previous = list.getChildAt(anchor);
    previous.setTranslationY(0);
    for (int i = anchor + 1; i < count; i++) {
      View v = list.getChildAt(i);
      if (v.getVisibility() == GONE) continue;
      float gap = v.getTop() - previous.getBottom();
      float top = visualBottom(previous) + gap;
      v.setTranslationY(top - v.getTop() - lostHalf(v));
      previous = v;
    }
    previous = list.getChildAt(anchor);
    for (int i = anchor - 1; i >= 0; i--) {
      View v = list.getChildAt(i);
      if (v.getVisibility() == GONE) continue;
      float gap = previous.getTop() - v.getBottom();
      float bottom = visualTop(previous) - gap;
      v.setTranslationY(bottom - v.getBottom() + lostHalf(v));
      previous = v;
    }
  }

  private static float lostHalf(View v) {
    return v.getHeight() * (1 - v.getScaleY()) * .5f;
  }

  private static float visualTop(View v) {
    return v.getTop() + v.getTranslationY() + lostHalf(v);
  }

  private static float visualBottom(View v) {
    return v.getBottom() + v.getTranslationY() - lostHalf(v);
  }

  private static float clamp(float value) {
    return Math.max(0, Math.min(1, value));
  }

  private void showIndicator() {
    indicatorUntil = SystemClock.uptimeMillis() + 700;
    removeCallbacks(fadeIndicator);
    postDelayed(fadeIndicator, 700);
    invalidate();
  }

  @Override
  protected void dispatchDraw(Canvas canvas) {
    super.dispatchDraw(canvas);
    int range = scrollRange();
    if (range == 0) return;
    long now = SystemClock.uptimeMillis();
    float opacity = clamp((indicatorUntil + 350 - now) / 350f);
    if (opacity <= 0) return;
    int save = canvas.save();
    canvas.translate(getScrollX(), getScrollY());
    float inset = 4 * density;
    float radius = Math.max(0, Math.min(getWidth(), getHeight()) * .5f - inset);
    float cx = getWidth() * .5f, cy = getHeight() * .5f;
    arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
    float extent = Math.max(9, Math.min(30, 60f * getHeight() / (getHeight() + range)));
    float position = clamp(getScrollY() / (float) range);
    indicator.setColor(0xffc7d7e3);
    indicator.setAlpha(Math.round(42 * opacity));
    if (isRound()) canvas.drawArc(arc, -30, 60, false, indicator);
    else
      canvas.drawLine(
          getWidth() - inset,
          getHeight() * .25f,
          getWidth() - inset,
          getHeight() * .75f,
          indicator);
    indicator.setAlpha(Math.round(215 * opacity));
    if (isRound()) canvas.drawArc(arc, -30 + position * (60 - extent), extent, false, indicator);
    else {
      float length = getHeight() * .5f * extent / 60;
      float top = getHeight() * .25f + position * (getHeight() * .5f - length);
      canvas.drawLine(getWidth() - inset, top, getWidth() - inset, top + length, indicator);
    }
    canvas.restoreToCount(save);
    if (now >= indicatorUntil) postInvalidateOnAnimation();
  }

  @Override
  protected void onDetachedFromWindow() {
    stopRotary();
    removeCallbacks(fadeIndicator);
    indicatorUntil = 0;
    super.onDetachedFromWindow();
  }
}
