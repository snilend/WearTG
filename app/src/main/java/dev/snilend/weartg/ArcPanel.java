package dev.snilend.weartg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Region;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

/**
 * A curved band concentric with the round bezel with its label bent along it: the chat title at
 * the top, the message field at the bottom. It covers the screen but only the band takes touches.
 */
final class ArcPanel extends View {
  static final float THICK = 26, GAP = 5;
  static final float BOTTOM_HALF = 20; // centre-line half sweep, degrees

  private final boolean top;
  private final boolean avatar;
  private float topHalf = 20, topRight = 20, avatarAt, textFrom, groupEnd;
  private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
  private final Path arc = new Path(), centre = new Path(), outline = new Path();
  private final RectF box = new RectF();
  private final Region hit = new Region(), clip = new Region();
  private final float unit;
  private String label = "";
  private Runnable click;
  private boolean down;
  private boolean bare;
  private boolean typing;
  private final Paint dots = new Paint(Paint.ANTI_ALIAS_FLAG);

  /** While someone is typing the name moves up and three dots run beneath it. */
  void typing(boolean on) {
    typing = on;
    invalidate();
  }
  private final Glass glass;

  /** Text bent along the bezel with no grey band behind it (plain sub-menu titles). */
  void bare() {
    bare = true;
    // The title is centred on its own; the back button sits just left of the text.
    float room = 110 * unit;
    CharSequence fit = TextUtils.ellipsize(label, text, room, TextUtils.TruncateAt.END);
    float base = orbit(getContext()) - text.getTextSize() * .36f;
    float textDeg = (float) Math.toDegrees(text.measureText(fit, 0, fit.length()) / base);
    textFrom = -textDeg / 2;
    groupEnd = textDeg / 2 + deg(2);
    // Close to the first letter, so the mark leans as the text beside it does.
    avatarAt = -(textDeg / 2 + deg(12));
  }

  ArcPanel(Context c, boolean top, String label) {
    this(c, top, label, true);
  }

  ArcPanel(Context c, boolean top, String label, boolean avatar) {
    this(c, top, label, avatar, false);
  }

  /**
   * The chat header: the name in the middle of a band just long enough to hold a round item inside
   * each end. {@link #avatarDegrees} is where the left one sits; the right one mirrors it.
   */
  static ArcPanel chat(Context c, String name) {
    return new ArcPanel(c, true, name, false, true);
  }

  private final boolean ends;

  private ArcPanel(Context c, boolean top, String label, boolean avatar, boolean ends) {
    super(c);
    this.ends = ends;
    this.avatar = avatar;
    this.top = top;
    this.label = label;
    unit = Ui.unit(c);
    band.setStyle(Paint.Style.STROKE);
    band.setStrokeCap(Paint.Cap.ROUND);
    band.setStrokeWidth(THICK * unit);
    glass = new Glass(this, unit);
    text.setSubpixelText(true);
    text.setLinearText(true);
    text.setColor(top ? 0xffffffff : 0xffd0d0d6);
    text.setTextSize((top ? 11.5f : 12) * unit);
    text.setTypeface(top ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    if (top) fitToTitle();
  }

  private float deg(float units) {
    return (float) Math.toDegrees(units * unit / orbit(getContext()));
  }

  /** Size the band to its content: avatar and name centred together as one group. */
  private void fitToTitle() {
    float room = (ends ? 62 : 96) * unit;
    CharSequence fit = TextUtils.ellipsize(label, text, room, TextUtils.TruncateAt.END);
    float width = text.measureText(fit, 0, fit.length()) / unit;
    float base = orbit(getContext()) - text.getTextSize() * .36f;
    float textDeg = (float) Math.toDegrees(width * unit / base);
    if (ends) {
      // 11 units of item radius and 6 of air between it and the name.
      topHalf = textDeg / 2 + deg(17);
      topRight = topHalf;
      textFrom = -textDeg / 2;
      avatarAt = -topHalf;
      groupEnd = textDeg / 2 + deg(2);
    } else if (avatar) {
      // Symmetric band; the avatar sits at its left end and the name is centred in the free
      // space between the avatar's right edge and the band's right edge.
      float cap = deg(13);
      float visual = (textDeg + deg(41)) / 2; // half-width including the round caps
      topHalf = Math.max(10, visual - cap);
      topRight = topHalf;
      avatarAt = -visual + deg(15);
      float freeFrom = avatarAt + deg(12), freeTo = visual;
      textFrom = (freeFrom + freeTo) / 2 - textDeg / 2;
      groupEnd = textFrom + textDeg + deg(4);
    } else {
      topHalf = Math.max(8, textDeg / 2 + deg(8));
      topRight = topHalf;
      textFrom = -textDeg / 2;
      avatarAt = textFrom - deg(14);
      groupEnd = textDeg / 2 + deg(4);
    }
  }

  /** Where the avatar's centre sits on the band, degrees from the top. */
  float avatarDegrees() {
    return avatarAt;
  }

  void setText(String value) {
    label = value;
    invalidate();
  }

  void click(Runnable action) {
    click = action;
  }

  private float screen() {
    android.util.DisplayMetrics m = getResources().getDisplayMetrics();
    return Math.min(m.widthPixels, m.heightPixels) * .5f;
  }

  static float orbit(Context c) {
    android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
    return Math.min(m.widthPixels, m.heightPixels) * .5f - (GAP + THICK * .5f) * Ui.unit(c);
  }

  /** Centre of a point on the band's orbit; degrees run from the middle of the band, right is positive. */
  static PointF at(Context c, boolean top, float degrees) {
    android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
    float r = Math.min(m.widthPixels, m.heightPixels) * .5f, o = orbit(c);
    double a = Math.toRadians(degrees);
    return new PointF(r + o * (float) Math.sin(a), r + (top ? -1 : 1) * o * (float) Math.cos(a));
  }

  @Override
  protected void onMeasure(int w, int h) {
    int side = Math.round(screen() * 2);
    setMeasuredDimension(side, side);
  }

  private float half() {
    return top ? topHalf : BOTTOM_HALF;
  }

  @Override
  protected void onSizeChanged(int w, int h, int ow, int oh) {
    float c = w * .5f, r = orbit(getContext());
    box.set(c - r, c - r, c + r, c + r);
    centre.reset();
    if (top) centre.addArc(box, 270 - topHalf, topHalf + topRight);
    else centre.addArc(box, 90 - half(), 2 * half());
    outline.reset();
    band.getFillPath(centre, outline);
    clip.set(0, 0, w, h);
    hit.setPath(outline, clip);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    if (!bare) glass.draw(canvas, outline);
    float c = getWidth() * .5f, r = orbit(getContext());
    float size = text.getTextSize();
    if (top) {
      // Left end is taken by the avatar; the name runs along the rest of the band.
      float from = textFrom, to = groupEnd;
      float base = r - size * .36f + (typing ? 3 * unit : 0);
      float room = (float) Math.toRadians(to - from) * base;
      CharSequence fit = TextUtils.ellipsize(label, text, room, TextUtils.TruncateAt.END);
      float sweep = (float) Math.toDegrees(text.measureText(fit, 0, fit.length()) / base);
      arc.reset();
      arc.addArc(c - base, c - base, c + base, c + base, 270 + from, sweep + 4);
      canvas.drawTextOnPath(fit.toString(), arc, 0, 0, text);
      if (typing) {
        float under = r - 7 * unit;
        int step = (int) (System.currentTimeMillis() / 250 % 3);
        for (int i = 0; i < 3; i++) {
          double a = (i - 1) * 6 * unit / under;
          dots.setColor(i == step ? 0xff3ea6ff : 0x663ea6ff);
          canvas.drawCircle(
              c + under * (float) Math.sin(a), c - under * (float) Math.cos(a), 1.9f * unit, dots);
        }
        postInvalidateDelayed(250);
      }
    } else {
      float base = r + size * .36f;
      float room = (float) Math.toRadians(2 * (half() - 4)) * base;
      CharSequence fit = TextUtils.ellipsize(label, text, room, TextUtils.TruncateAt.END);
      float sweep = (float) Math.toDegrees(text.measureText(fit, 0, fit.length()) / base);
      arc.reset();
      // Bottom text reads left to right, so the path runs counter-clockwise.
      arc.addArc(c - base, c - base, c + base, c + base, 90 + sweep * .5f + 2, -sweep - 4);
      canvas.drawTextOnPath(fit.toString(), arc, 0, 0, text);
    }
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    if (!bare) glass.attach();
  }

  @Override
  protected void onDetachedFromWindow() {
    glass.detach();
    super.onDetachedFromWindow();
  }

  @Override
  public boolean onTouchEvent(MotionEvent e) {
    if (click == null) return false;
    boolean inside = hit.contains(Math.round(e.getX()), Math.round(e.getY()));
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        down = inside;
        return inside;
      case MotionEvent.ACTION_UP:
        if (down && inside) click.run();
        down = false;
        return true;
      case MotionEvent.ACTION_CANCEL:
        down = false;
        return true;
      default:
        return down;
    }
  }
}
