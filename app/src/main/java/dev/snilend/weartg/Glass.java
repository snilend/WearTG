package dev.snilend.weartg;

import android.graphics.*;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

/**
 * Frosted glass for the curved bands: the list behind them, blurred, under a translucent tint and
 * a thin light rim.
 */
final class Glass {
  private static final int STEP = 8; // the backdrop is sampled at 1/8 size, which is half the blur
  private final View host;
  private final Paint frost = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Matrix scale = new Matrix();
  private Bitmap sample;
  private int[] pixels, work;
  private long seen;
  private final ViewTreeObserver.OnScrollChangedListener scrolled;
  private final ViewTreeObserver.OnPreDrawListener changed;

  Glass(View host, float unit) {
    this.host = host;
    tint.setColor(0xf0242428);
    // Behind the glass colour is deepened, dimmed for the text and lifted off pure black, so the
    // band keeps its grey over an empty background and lights up over pictures and bubbles.
    ColorMatrix look = new ColorMatrix();
    look.setSaturation(1.7f);
    look.postConcat(
        new ColorMatrix(
            new float[] {
              .55f, 0, 0, 0, 32, 0, .55f, 0, 0, 32, 0, 0, .55f, 0, 38, 0, 0, 0, 1, 0
            }));
    frost.setColorFilter(new ColorMatrixColorFilter(look));
    rim.setStyle(Paint.Style.STROKE);
    rim.setStrokeWidth(Math.max(1f, .8f * unit));
    scrolled = host::invalidate;
    // Rows also change without scrolling (loading, new messages).
    changed =
        () -> {
          WatchScroll list = behind();
          if (list != null && list.getChildCount() > 0) {
            View content = list.getChildAt(0);
            long now = content.getHeight() * 1000L + ((ViewGroup) content).getChildCount();
            if (now != seen) {
              seen = now;
              host.invalidate();
            }
          }
          return true;
        };
  }

  void attach() {
    host.getViewTreeObserver().addOnScrollChangedListener(scrolled);
    host.getViewTreeObserver().addOnPreDrawListener(changed);
  }

  void detach() {
    host.getViewTreeObserver().removeOnScrollChangedListener(scrolled);
    host.getViewTreeObserver().removeOnPreDrawListener(changed);
  }

  private WatchScroll behind() {
    if (!(host.getParent() instanceof ViewGroup)) return null;
    ViewGroup parent = (ViewGroup) host.getParent();
    for (int i = 0; i < parent.getChildCount(); i++)
      if (parent.getChildAt(i) instanceof WatchScroll) return (WatchScroll) parent.getChildAt(i);
    return null;
  }

  void draw(Canvas canvas, Path shape) {
    RectF bounds = new RectF();
    shape.computeBounds(bounds, true);
    canvas.drawPath(shape, blur(bounds) ? frost : tint);
    rim.setShader(
        new LinearGradient(
            0, bounds.top, 0, bounds.bottom, 0x55ffffff, 0x0fffffff, Shader.TileMode.CLAMP));
    canvas.drawPath(shape, rim);
  }

  /** Only the strip behind the band is drawn and blurred: this runs on every scrolled frame. */
  private boolean blur(RectF area) {
    WatchScroll list = behind();
    int left = Math.max(0, (int) area.left / STEP - 2), top = Math.max(0, (int) area.top / STEP - 2);
    int right = Math.min(host.getWidth() / STEP, (int) area.right / STEP + 3);
    int bottom = Math.min(host.getHeight() / STEP, (int) area.bottom / STEP + 3);
    int w = right - left, h = bottom - top;
    if (list == null || w < 4 || h < 4) return false;
    if (sample == null || sample.getWidth() != w || sample.getHeight() != h) {
      sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      pixels = new int[w * h];
      work = new int[w * h];
      frost.setShader(new BitmapShader(sample, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
    }
    scale.setScale(STEP, STEP);
    scale.postTranslate(left * STEP, top * STEP);
    frost.getShader().setLocalMatrix(scale);
    Canvas small = new Canvas(sample);
    small.drawColor(Color.BLACK);
    small.scale(1f / STEP, 1f / STEP);
    small.translate(
        list.getLeft() - host.getLeft() - list.getScrollX() - left * STEP,
        list.getTop() - host.getTop() - list.getScrollY() - top * STEP);
    try {
      list.draw(small);
    } catch (RuntimeException unsupported) {
      return false; // a hardware bitmap cannot be drawn here: plain tint instead
    }
    sample.getPixels(pixels, 0, w, 0, 0, w, h);
    for (int pass = 0; pass < 2; pass++) {
      average(pixels, work, w, h, 1, w);
      average(work, pixels, h, w, w, 1);
    }
    sample.setPixels(pixels, 0, w, 0, 0, w, h);
    return true;
  }

  /** One direction of a box blur: {@code lines} runs of {@code length} pixels. */
  private static void average(int[] from, int[] to, int length, int lines, int step, int stride) {
    for (int line = 0; line < lines; line++)
      for (int i = 0; i < length; i++) {
        int r = 0, g = 0, b = 0, n = 0;
        for (int k = Math.max(0, i - 2); k <= Math.min(length - 1, i + 2); k++, n++) {
          int c = from[line * stride + k * step];
          r += (c >> 16) & 255;
          g += (c >> 8) & 255;
          b += c & 255;
        }
        to[line * stride + i * step] = 0xff000000 | (r / n) << 16 | (g / n) << 8 | (b / n);
      }
  }
}
