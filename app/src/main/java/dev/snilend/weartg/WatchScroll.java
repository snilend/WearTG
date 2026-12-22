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
  private float floor;

  /** Rows that would have to shrink below this scale are not drawn yet; 0 shrinks without limit. */
  void setFloor(float scale) {
    floor = scale;
    requestLayout();
  }
  private boolean animating;
  private float targetY;
  private long previousFrame;
  private long indicatorUntil;
  private final Runnable fadeIndicator = this::invalidate;

  public WatchScroll(Context c) {
    super(c);
    density = Ui.unit(getContext());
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
    trackSwipe(event);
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

  private boolean flat;
  private java.util.function.IntConsumer swipe;

  /** Context menus: no edge scaling, every row stays full size. */
  void setFlat(boolean value) {
    flat = value;
  }

  private float downX, downY;

  /** Horizontal swipes that start near the centre (not at the edge) report -1 / +1. */
  void onSwipe(java.util.function.IntConsumer handler) {
    swipe = handler;
  }

  private void trackSwipe(MotionEvent e) {
    if (swipe != null) {
      if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
        downX = e.getX();
        downY = e.getY();
      } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
        float dx = e.getX() - downX, dy = e.getY() - downY;
        float mid = Math.abs(downX - getWidth() * .5f);
        if (mid < getWidth() * .3f
            && Math.abs(dx) > 40 * density
            && Math.abs(dx) > 2 * Math.abs(dy)) swipe.accept(dx < 0 ? 1 : -1);
      }
    }
  }

  private static final java.util.WeakHashMap<View, View> COMPANIONS = new java.util.WeakHashMap<>();

  /** A view of the row that rides along with its module (a bubble's avatar), scaled the same way. */
  static void companion(View row, View mate) {
    COMPANIONS.put(row, mate);
  }

  /** Declare which child of a row is the visible module (for example a bubble inside a row). */
  static void module(View row, View module) {
    MODULES.put(row, module);
  }

  /**
   * Official-style edges: a module that would cross the bezel becomes an arch, its outer side
   * concentric with the screen and its corners rounded. Modules fully inside are untouched.
   */
  private static final class Entry {
    View v, row;
    float ox, oy, w, h, s = 1, shift;
  }

  private void transformChildren() {
    if (flat || getChildCount() == 0 || !(getChildAt(0) instanceof LinearLayout)) return;
    LinearLayout list = (LinearLayout) getChildAt(0);
    list.setClipChildren(false);
    boolean round = isRound();
    float radius = Math.min(getWidth(), getHeight()) * .5f;
    float cx = getWidth() * .5f, cy = getHeight() * .5f;
    float edge = radius - 3 * density;
    int scroll = getScrollY();
    java.util.ArrayList<Entry> items = new java.util.ArrayList<>();
    for (int i = 0, n = list.getChildCount(); i < n; i++) {
      View row = list.getChildAt(i);
      if (row.getVisibility() == GONE || "keep".equals(row.getTag())) continue;
      View v = MODULES.containsKey(row) ? MODULES.get(row) : row;
      if (v == null) v = row;
      if (row instanceof ViewGroup) ((ViewGroup) row).setClipChildren(false);
      Entry e = new Entry();
      e.v = v;
      e.row = row;
      e.ox = list.getLeft() + row.getLeft() + (v == row ? 0 : v.getLeft());
      e.oy = list.getTop() + row.getTop() - scroll + (v == row ? 0 : v.getTop());
      e.w = v.getWidth();
      e.h = v.getHeight();
      if (e.oy + e.h < -radius * .1f || e.oy > getHeight() + radius * .1f || e.w <= 0 || e.h <= 0) {
        // Out of the window: drop any earlier shift, otherwise a fast scroll leaves this module
        // translated back onto the screen as a phantom at the edge.
        v.setScaleX(1);
        v.setScaleY(1);
        v.setTranslationY(0);
        v.setAlpha(1);
        hidden.remove(v);
        View gone = COMPANIONS.get(row);
        if (gone != null) {
          gone.setScaleX(1);
          gone.setScaleY(1);
          gone.setTranslationY(0);
          gone.setAlpha(1);
        }
        continue;
      }
      items.add(e);
    }
    if (!round) {
      for (Entry e : items) {
        e.v.setScaleX(1);
        e.v.setScaleY(1);
        e.v.setTranslationY(0);
        View mate0 = COMPANIONS.get(e.row);
        if (mate0 != null) {
          mate0.setScaleX(1);
          mate0.setScaleY(1);
          mate0.setTranslationY(0);
        }
        Arch arch = ARCHES.get(e.v);
        if (arch != null && arch.cut) {
          arch.cut = false;
          e.v.setClipToOutline(false);
          e.v.invalidateOutline();
        }
      }
      return;
    }
    // Pass 1: the scale of every module.
    for (Entry e : items) {
      float mx = e.ox + e.w * .5f, my = e.oy + e.h * .5f;
      float towards = my < cy ? 1 : -1;
      float sc = 1;
      if (!fitsContent(mx, my, e.w, e.h, 1, towards, cx, cy, edge, density)) {
        float lo = MIN_SCALE, hi = 1;
        for (int step = 0; step < 9; step++) {
          float mid = (lo + hi) * .5f;
          if (fitsContent(mx, my, e.w, e.h, mid, towards, cx, cy, edge, density)) lo = mid;
          else hi = mid;
        }
        sc = lo;
      }
      // Eased, full-strength shrink toward the top and bottom edges.
      float zone = getHeight() * zoneFrac;
      float away = Math.min(my, getHeight() - my);
      if (away < zone) {
        float t = Math.max(0, away / zone);
        float eased = t * t * (3 - 2 * t);
        sc = Math.min(sc, curveMin + (1 - curveMin) * eased);
      }
      e.s = sc;
    }
    // Pass 2: stack the scaled modules outward from the middle so every gap keeps its original
    // size. Each module is placed one original gap beyond its inner neighbour.
    float previousEdge = Float.NaN, previousOriginal = 0;
    for (int i = 0; i < items.size(); i++) {
      Entry e = items.get(i);
      if (e.oy + e.h * .5f < cy) continue;
      float top = Float.isNaN(previousEdge) ? e.oy : previousEdge + (e.oy - previousOriginal);
      e.shift = top + e.s * e.h * .5f - (e.oy + e.h * .5f);
      previousEdge = top + e.s * e.h;
      previousOriginal = e.oy + e.h;
    }
    previousEdge = Float.NaN;
    previousOriginal = 0;
    for (int i = items.size() - 1; i >= 0; i--) {
      Entry e = items.get(i);
      if (e.oy + e.h * .5f >= cy) continue;
      float bottom = Float.isNaN(previousEdge) ? e.oy + e.h : previousEdge - (previousOriginal - (e.oy + e.h));
      e.shift = bottom - e.s * e.h * .5f - (e.oy + e.h * .5f);
      previousEdge = bottom - e.s * e.h;
      previousOriginal = e.oy;
    }
    // Pass 3: apply.
    for (Entry e : items) {
      View v = e.v;
      float w = e.w, h = e.h, sc = e.s, shift = e.shift;
      float mx = e.ox + w * .5f, my = e.oy + h * .5f;
      View mate = COMPANIONS.get(e.row);
      if (mate != null) {
        mate.setPivotX(mate.getWidth() * .5f);
        mate.setPivotY(mate.getHeight() * .5f);
        mate.setScaleX(sc);
        mate.setScaleY(sc);
        mate.setTranslationY(shift);
      }
      // A module that cannot fit the screen even at its smallest scale has left the visible area:
      // hide it instead of drawing a phantom stacked beside the last visible module.
      boolean gone = sc < floor || !fits(mx, my + shift, w * sc, h * sc, cx, cy, edge + 6 * density);
      if (gone) {
        v.setAlpha(0);
        if (mate != null) mate.setAlpha(0);
        hidden.add(v);
      } else if (hidden.remove(v)) {
        v.setAlpha(1);
        if (mate != null) mate.setAlpha(1);
      }
      v.setPivotX(w * .5f);
      v.setPivotY(h * .5f);
      if (v.getScaleX() != sc) {
        v.setScaleX(sc);
        v.setScaleY(sc);
      }
      if (v.getTranslationY() != shift) v.setTranslationY(shift);
      // Pure scaling: modules never change shape or get cropped by a mask.
      Arch arch = ARCHES.get(v);
      if (arch != null && arch.cut) {
        arch.cut = false;
        v.setClipToOutline(false);
        v.invalidateOutline();
      }
    }
  }

  private final java.util.Set<View> hidden = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
  private static final float MIN_SCALE = .22f;
  private static final float CURVE_MIN = .55f;
  private float curveMin = CURVE_MIN, zoneFrac = .34f;

  /** Chats shrink their messages harder toward the top and bottom edges. */
  void setCurve(float min, float zone) {
    curveMin = min;
    zoneFrac = zone;
    requestLayout();
  }

  private static boolean fitsContent(
      float mx, float my, float w, float h, float s, float towards,
      float cx, float cy, float edge, float density) {
    float pad = 0; // the whole module, not just its content, must sit inside the bezel
    float centre = my + (1 - s) * h * .5f * towards;
    return fits(mx, centre, w * s - 2 * pad, h * s - 2 * pad, cx, cy, edge);
  }

  private static boolean fits(
      float mx, float my, float w, float h, float cx, float cy, float allow) {
    for (int k = 0; k < 4; k++) {
      float px = mx + ((k & 1) == 0 ? -w : w) * .5f - cx;
      float py = my + ((k & 2) == 0 ? -h : h) * .5f - cy;
      if (px * px + py * py > allow * allow) return false;
    }
    return true;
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
