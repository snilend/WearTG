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
    setClipToPadding(false);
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
    scrollBy(0, pixels);
    // Re-seat the scroller after moving, otherwise a running fling snaps back to old coordinates.
    if (!animating) super.fling(0);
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

  /** Per-module arch: the module's area intersected with the screen circle, corners re-rounded. */
  private static final class Arch {
    final android.graphics.Path path = new android.graphics.Path();
    boolean cut;
  }

  private static final java.util.WeakHashMap<View, Arch> ARCHES = new java.util.WeakHashMap<>();
  private static final java.util.WeakHashMap<View, View> MODULES = new java.util.WeakHashMap<>();
  private final android.graphics.Path shrunk = new android.graphics.Path();
  private final android.graphics.Path disc = new android.graphics.Path();
  private final android.graphics.Path band = new android.graphics.Path();
  private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);

  private static final android.view.ViewOutlineProvider ARCH =
      new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View v, android.graphics.Outline outline) {
          Arch a = ARCHES.get(v);
          if (a == null || !a.cut) {
            outline.setRect(0, 0, v.getWidth(), v.getHeight());
            return;
          }
          if (a.path.isEmpty()) {
            outline.setRect(0, 0, 0, 0);
            return;
          }
          if (android.os.Build.VERSION.SDK_INT >= 30) outline.setPath(a.path);
          else outline.setConvexPath(a.path);
        }
      };

  /** Declare which child of a row is the visible module (for example a bubble inside a row). */
  static void module(View row, View module) {
    MODULES.put(row, module);
  }

  /**
   * Official-style edges: a module that would cross the bezel becomes an arch, its outer side
   * concentric with the screen and its corners rounded. Modules fully inside are untouched.
   */
  private void transformChildren() {
    if (getChildCount() == 0 || !(getChildAt(0) instanceof LinearLayout)) return;
    LinearLayout list = (LinearLayout) getChildAt(0);
    boolean round = isRound();
    float radius = Math.min(getWidth(), getHeight()) * .5f;
    float cx = getWidth() * .5f, cy = getHeight() * .5f;
    float edge = radius - 3 * density;
    int scroll = getScrollY();
    for (int i = 0, n = list.getChildCount(); i < n; i++) {
      View row = list.getChildAt(i);
      if (row.getVisibility() == GONE || "keep".equals(row.getTag())) continue;
      View v = MODULES.containsKey(row) ? MODULES.get(row) : row;
      if (v == null) v = row;
      float ox = list.getLeft() + row.getLeft() + (v == row ? 0 : v.getLeft());
      float oy = list.getTop() + row.getTop() - scroll + (v == row ? 0 : v.getTop());
      float w = v.getWidth(), h = v.getHeight();
      if (oy + h < -radius * .1f || oy > getHeight() + radius * .1f || w <= 0 || h <= 0) continue;
      Arch arch = ARCHES.get(v);
      if (!round) {
        if (arch != null && arch.cut) {
          arch.cut = false;
          v.setClipToOutline(false);
          v.invalidateOutline();
        }
        continue;
      }
      float r = Math.min(h * .5f, 24 * density);
      float allow = edge - r * .3f;
      boolean inside = true;
      for (int k = 0; k < 4 && inside; k++) {
        float px = ox + ((k & 1) == 0 ? 0 : w) - cx, py = oy + ((k & 2) == 0 ? 0 : h) - cy;
        inside = px * px + py * py <= allow * allow;
      }
      if (inside) {
        if (arch != null && arch.cut) {
          arch.cut = false;
          v.setClipToOutline(false);
          v.invalidateOutline();
        }
        continue;
      }
      if (arch == null) {
        arch = new Arch();
        ARCHES.put(v, arch);
        v.setOutlineProvider(ARCH);
      }
      // (rect shrunk by r) ∩ (disc shrunk by r), then grown by r again: rounded arch corners.
      shrunk.reset();
      shrunk.addRect(r, r, w - r, h - r, android.graphics.Path.Direction.CW);
      disc.reset();
      disc.addCircle(cx - ox, cy - oy, Math.max(1, edge - r), android.graphics.Path.Direction.CW);
      arch.path.reset();
      if (shrunk.op(disc, android.graphics.Path.Op.INTERSECT) && !shrunk.isEmpty()) {
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(2 * r);
        outline.setStrokeJoin(Paint.Join.ROUND);
        band.reset();
        outline.getFillPath(shrunk, band);
        arch.path.set(shrunk);
        arch.path.op(band, android.graphics.Path.Op.UNION);
      }
      arch.cut = !arch.path.isEmpty();
      v.setClipToOutline(arch.cut);
      v.invalidateOutline();
    }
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
