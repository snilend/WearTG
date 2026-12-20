package dev.snilend.weartg;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import org.json.JSONObject;

final class WatchPhoto extends FrameLayout {
  private static final int SKY = 0xff87d8ff;
  private static final int MAX_ZOOM = 5;
  private final Telegram td;
  private final JSONObject file;
  private final PhotoCanvas photo;
  private final LinearLayout status;
  private final ProgressBar spinner;
  private final TextView message;
  private final TextView retry;
  private final int decodeSize;
  private WatchImages.Download download;
  private boolean disposed;

  WatchPhoto(Activity activity, Telegram td, JSONObject file, Runnable close) {
    super(activity);
    this.td = td;
    this.file = file == null ? new JSONObject() : file;
    int displaySize =
        Math.max(
            getResources().getDisplayMetrics().widthPixels,
            getResources().getDisplayMetrics().heightPixels);
    decodeSize = Math.max(512, Math.min(1536, displaySize * 3));
    setBackgroundColor(Color.BLACK);

    photo = new PhotoCanvas(activity);
    photo.setContentDescription("Photo");
    addView(photo, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

    status = new LinearLayout(activity);
    status.setOrientation(LinearLayout.VERTICAL);
    status.setGravity(Gravity.CENTER);
    addView(
        status,
        new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

    spinner = new ProgressBar(activity);
    spinner.setIndeterminateTintList(ColorStateList.valueOf(SKY));
    spinner.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    status.addView(spinner, dp(24), dp(24));

    message = new TextView(activity);
    message.setTextColor(Color.WHITE);
    message.setTextSize(13);
    message.setGravity(Gravity.CENTER);
    message.setPadding(dp(8), dp(8), dp(8), dp(8));
    message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    status.addView(message);

    retry = new TextView(activity);
    retry.setText("Retry");
    retry.setTextColor(SKY);
    retry.setTextSize(14);
    retry.setGravity(Gravity.CENTER);
    retry.setPadding(dp(16), 0, dp(16), 0);
    retry.setBackground(surface(0xff102f45));
    retry.setOnClickListener(v -> load(false));
    retry.setFilterTouchesWhenObscured(true);
    status.addView(retry, dp(80), dp(48));

    View dismiss =
        new View(activity) {
          private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
          private final Paint backplate = new Paint(Paint.ANTI_ALIAS_FLAG);

          @Override
          protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            float arm = dp(5);
            backplate.setColor(0xe020242a);
            canvas.drawCircle(x, y, dp(15), backplate);
            stroke.setColor(Color.WHITE);
            stroke.setStrokeWidth(dp(2));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(x - arm, y - arm, x + arm, y + arm, stroke);
            canvas.drawLine(x + arm, y - arm, x - arm, y + arm, stroke);
          }

          @Override
          public CharSequence getAccessibilityClassName() {
            return android.widget.Button.class.getName();
          }
        };
    dismiss.setContentDescription("Close photo");
    dismiss.setOnClickListener(v -> close.run());
    dismiss.setFocusable(true);
    dismiss.setFilterTouchesWhenObscured(true);
    LayoutParams closeParams =
        new LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    closeParams.topMargin = dp(3);
    addView(dismiss, closeParams);

    load(true);
  }

  void rotary(float steps) {
    if (photo.bitmap == null || !Float.isFinite(steps)) return;
    float exponent = Math.max(-12f, Math.min(12f, steps));
    photo.zoomAt((float) Math.pow(1.25, exponent), photo.getWidth() / 2f, photo.getHeight() / 2f);
  }

  void dispose() {
    disposed = true;
    if (download != null) download.stop();
    download = null;
    photo.setBitmap(null);
  }

  private void load(boolean useLocal) {
    if (disposed || download != null) return;
    status.setVisibility(VISIBLE);
    spinner.setVisibility(VISIBLE);
    message.setText("Loading photo…");
    retry.setVisibility(GONE);
    download =
        new WatchImages.Download(
            td,
            file,
            20,
            120000,
            path -> {
              if (path == null) {
                showResult(null);
              } else {
                WatchImages.decode(path, decodeSize, this::showResult);
              }
            });
    download.start(useLocal);
  }

  private void showResult(Bitmap bitmap) {
    if (disposed) return;
    download = null;
    if (bitmap == null) {
      spinner.setVisibility(GONE);
      message.setText("Couldn’t load photo");
      retry.setVisibility(VISIBLE);
    } else {
      photo.setBitmap(bitmap);
      status.setVisibility(GONE);
    }
  }

  private RippleDrawable surface(int color) {
    GradientDrawable background = new GradientDrawable();
    background.setColor(color);
    background.setCornerRadius(dp(24));
    return new RippleDrawable(ColorStateList.valueOf(0x447adaff), background, null);
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private final class PhotoCanvas extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final boolean round;
    private final GestureDetector taps;
    private final ScaleGestureDetector pinch;
    private Bitmap bitmap;
    private float baseScale = 1f, zoom = 1f, panX, panY, focusX, focusY;
    private boolean pinched;

    PhotoCanvas(Activity activity) {
      super(activity);
      round = getResources().getConfiguration().isScreenRound();
      taps =
          new GestureDetector(
              activity,
              new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(MotionEvent event) {
                  return true;
                }

                @Override
                public boolean onDoubleTap(MotionEvent event) {
                  if (bitmap == null) return false;
                  zoomAt(zoom > 1.01f ? 1f / zoom : 2.5f, event.getX(), event.getY());
                  return true;
                }

                @Override
                public boolean onScroll(MotionEvent down, MotionEvent move, float dx, float dy) {
                  if (pinched || zoom <= 1f) return false;
                  pan(-dx, -dy);
                  return true;
                }
              });
      pinch =
          new ScaleGestureDetector(
              activity,
              new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScaleBegin(ScaleGestureDetector detector) {
                  pinched = bitmap != null;
                  focusX = detector.getFocusX();
                  focusY = detector.getFocusY();
                  return pinched;
                }

                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                  float nextX = detector.getFocusX();
                  float nextY = detector.getFocusY();
                  zoomAt(detector.getScaleFactor(), focusX, focusY);
                  if (zoom > 1f) pan(nextX - focusX, nextY - focusY);
                  focusX = nextX;
                  focusY = nextY;
                  return true;
                }
              });
      pinch.setQuickScaleEnabled(false);
    }

    void setBitmap(Bitmap value) {
      bitmap = value;
      zoom = 1f;
      panX = 0f;
      panY = 0f;
      fit();
      invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
      fit();
    }

    private void fit() {
      if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
      baseScale =
          round
              ? (float)
                  (Math.min(getWidth(), getHeight())
                      / Math.hypot(bitmap.getWidth(), bitmap.getHeight()))
              : Math.min(
                  (float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
      clampPan();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      if (bitmap == null) return;
      float halfWidth = bitmap.getWidth() * baseScale * zoom / 2f;
      float halfHeight = bitmap.getHeight() * baseScale * zoom / 2f;
      float x = getWidth() / 2f + panX;
      float y = getHeight() / 2f + panY;
      bounds.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight);
      canvas.drawBitmap(bitmap, null, bounds, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      if (bitmap == null) return super.onTouchEvent(event);
      if (event.getActionMasked() == MotionEvent.ACTION_DOWN) pinched = false;
      pinch.onTouchEvent(event);
      taps.onTouchEvent(event);
      return true;
    }

    void zoomAt(float factor, float x, float y) {
      if (!Float.isFinite(factor) || factor <= 0f) return;
      float next = Math.max(1f, Math.min(MAX_ZOOM, zoom * factor));
      float ratio = next / zoom;
      float offsetX = x - getWidth() / 2f;
      float offsetY = y - getHeight() / 2f;
      panX = offsetX + (panX - offsetX) * ratio;
      panY = offsetY + (panY - offsetY) * ratio;
      zoom = next;
      clampPan();
      invalidate();
    }

    private void pan(float dx, float dy) {
      panX += dx;
      panY += dy;
      clampPan();
      invalidate();
    }

    private void clampPan() {
      if (zoom <= 1f) {
        panX = 0f;
        panY = 0f;
        return;
      }
      float roundViewport = Math.min(getWidth(), getHeight()) * 0.707107f;
      float viewportWidth = round ? roundViewport : getWidth();
      float viewportHeight = round ? roundViewport : getHeight();
      float maxX = Math.max(0f, (bitmap.getWidth() * baseScale * zoom - viewportWidth) / 2f);
      float maxY = Math.max(0f, (bitmap.getHeight() * baseScale * zoom - viewportHeight) / 2f);
      panX = Math.max(-maxX, Math.min(maxX, panX));
      panY = Math.max(-maxY, Math.min(maxY, panY));
    }
  }
}
