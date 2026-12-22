package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.PointF;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

public final class MainActivity extends WatchActivity {
  static final int SKY = 0xff50b6ff,
      INK = 0xff0a3f6b,
      PANEL = 0xff202024,
      MUTED = 0xffabbdcb,
      MINT = 0xff9aefcc,
      RED = 0xffff9d9d;
  private WatchScroll scroll;
  private LinearLayout list;
  private Telegram td;
  private final Consumer<JSONObject> events = this::update;
  private Vault vault;
  private Runnable back, refresh;
  private int page;
  private long chat;
  private String title;
  private long selfId;
  private boolean premium;
  private static final int DOUBLE_TAP = 280;
  private Runnable pendingTap;
  private long pendingTapId;
  private boolean ready, foreground;
  private MediaPlayer player;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Runnable changed =
      () -> {
        if (foreground && this.overlay == null && refresh != null) refresh.run();
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
    vault = new Vault(this);
    Updates.schedule(this, false);
    screen("WearTG", null);
  }

  /** Official-like proportions: render the whole UI (text and modules) slightly smaller. */
  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    Updates.visible = true;
    KeyguardManager km = getSystemService(KeyguardManager.class);
    if (!km.isDeviceSecure() || km.isDeviceLocked()) {
      if (td != null) {
        td.listener = null;
        if (images != null) images.clear();
        td = null;
      }
      screen("Watch lock", null);
      note("Set a PIN or pattern in watch settings and unlock your watch to use WearTG.");
      button(
          "Settings", () -> startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)));
      return;
    }
    if (td == null) {
      java.io.File[] stale =
          getCacheDir().listFiles((dir, n) -> n.startsWith("voice-") && n.endsWith(".ogg"));
      if (stale != null)
        for (java.io.File f : stale)
          if (f.lastModified() < System.currentTimeMillis() - 86400000L) f.delete();
      try {
        td = Telegram.instance();
        images = new WatchImages(td);
        design = new ChatUI(this, images);
        design.selfId = selfId;
        td.listener = events;
        if (td.auth != null) authorize();
      } catch (LinkageError e) {
        note("TDLib unavailable for this watch.");
      }
    }
  }

  @Override
  protected void onPause() {
    foreground = false;
    Updates.visible = false;
    if (overlay instanceof WatchPlayer) ((WatchPlayer) overlay).pausePlayback();
    if (recorder.recording()) {
      recorder.discard();
      onBackPressed();
    }
    stopAudio();
    super.onPause();
  }

  @Override
  protected void onStop() {
    if (ready) tidyStorage();
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    closeViewer();
    if (images != null) images.clear();
    historyStack.clear();
    if (td != null && td.listener == events) td.listener = null;
    ui.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  private WatchImages images;
  private ChatUI design;
  private View overlay;
  private boolean liveThread, replacePage;
  private int nextPage;
  private final Deque<Previous> historyStack = new ArrayDeque<>();

  private final class Previous {
    final WatchScroll container = scroll;
    final LinearLayout content = list;
    final int token = page;
    final Runnable fallback = back, update = refresh;
    final long id = chat;
    final String name = title;
    final boolean thread = liveThread;
    final int y = scroll.getScrollY();

    void restore() {
      scroll = container;
      list = content;
      page = token;
      back = fallback;
      refresh = update;
      if (chat != id && td != null) {
        if (chat != 0) td.send(obj("closeChat", "chat_id", chat), r -> {});
        if (id != 0) td.send(obj("openChat", "chat_id", id), r -> {});
      }
      chat = id;
      title = name;
      liveThread = thread;
      list.setVisibility(View.VISIBLE);
      setContentView(contentOf(scroll));
      scroll.scrollTo(0, y);
      scroll.post(() -> container.scrollTo(0, y));
      transition(scroll, -1);
      if (thread) flushPending();
    }
  }

  private void transition(View v, int direction) {
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
    v.animate().cancel();
    v.setTranslationX(dp(17) * direction);
    v.setAlpha(.62f);
    v.animate()
        .alpha(1)
        .translationX(0)
        .setDuration(185)
        .setInterpolator(new android.view.animation.DecelerateInterpolator())
        .start();
  }

  @Override
  boolean edgeOnly() {
    return overlay != null;
  }

  private void closeViewer() {
    View old = overlay;
    overlay = null;
    if (old != null) scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    if (old instanceof WatchPlayer) ((WatchPlayer) old).dispose();
    if (old instanceof WatchPhoto) ((WatchPhoto) old).dispose();
    if (old != null && old.getParent() instanceof ViewGroup)
      ((ViewGroup) old.getParent()).removeView(old);
  }

  private void showPhotoFile(JSONObject file) {
    closeViewer();
    stopAudio();
    overlay = new WatchPhoto(this, td, file, this::closeViewer);
    overlay.setClickable(true);
    scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    addContentView(overlay, new ViewGroup.LayoutParams(-1, -1));
    transition(overlay, 1);
  }

  private void showMedia(MediaItem item) {
    closeViewer();
    stopAudio();
    overlay =
        item.kind == MediaItem.Kind.PHOTO
            ? new WatchPhoto(this, td, item.file, this::closeViewer)
            : new WatchPlayer(
                this,
                td,
                item.file,
                item.label,
                item.kind == MediaItem.Kind.AUDIO,
                this::closeViewer);
    overlay.setClickable(true);
    scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    addContentView(overlay, new ViewGroup.LayoutParams(-1, -1));
    transition(overlay, 1);
  }

  @Override
  public void onBackPressed() {
    if (popup != null) {
      dismissPopup();
      return;
    }
    if (overlay != null) {
      closeViewer();
      return;
    }
    if (recorder.recording()) recorder.discard();
    stopAudio();
    if (reviewDraft != null) {
      reviewDraft.delete();
      reviewDraft = null;
    }
    if (!historyStack.isEmpty()) {
      historyStack.pop().restore();
      return;
    }
    if (back != null) back.run();
    else finish();
  }

  @Override
  public boolean dispatchGenericMotionEvent(MotionEvent event) {
    if (event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        && event.getAction() == MotionEvent.ACTION_SCROLL) {
      float steps = -event.getAxisValue(MotionEvent.AXIS_SCROLL);
      if (overlay instanceof WatchPlayer) ((WatchPlayer) overlay).rotary(steps);
      else if (overlay instanceof WatchPhoto) ((WatchPhoto) overlay).rotary(steps);
      else scroll.rotary(steps);
      return true;
    }
    return super.dispatchGenericMotionEvent(event);
  }

  private int dp(int v) {
    return Ui.px(this, v);
  }

  private void screen(String heading, Runnable parent) {
    dismissPopup();
    closeViewer();
    if (parent == null) historyStack.clear();
    else if (!replacePage && scroll != null) {
      historyStack.push(new Previous());
      if (historyStack.size() > 18) historyStack.removeLast();
    }
    boolean animate = !replacePage;
    replacePage = false;
    liveThread = false;
    page = ++nextPage;
    recorder.discard();
    stopAudio();
    back = parent;
    refresh = null;
    scroll = new WatchScroll(this);
    list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setGravity(Gravity.CENTER_HORIZONTAL);
    // Wear OS list guidance: 5.2% side margins on every list.
    int inset = Math.round(getResources().getDisplayMetrics().widthPixels * .052f / Ui.unit(this));
    list.setPadding(dp(inset), dp(inset + 6), dp(inset), dp(40));
    scroll.addView(list);
    boolean banded = heading != null && parent != null && design != null;
    setContentView(scroll);
    if (animate && parent != null) transition(scroll, 1);
    if (heading == null) return;
    if (banded) {
      list.setPadding(dp(inset), dp(46), dp(inset), dp(40));
      setContentView(band(heading, backMark(), 0, null, null, true, true));
    } else {
      TextView header = label(heading, 18, SKY);
      header.setTypeface(Typeface.DEFAULT_BOLD);
      header.setMaxLines(2);
      header.setEllipsize(TextUtils.TruncateAt.END);
      if (parent != null) header.setOnClickListener(v -> onBackPressed());
    }
  }

  /** Curved title band over a page: round mark at the left end, title bent along the band, optional round action at the right. */
  private FrameLayout band(String label, View mark, int action, String actionName, Runnable run, boolean avatar, boolean plain) {
    android.view.ViewGroup holder = (android.view.ViewGroup) scroll.getParent();
    FrameLayout root;
    if (holder instanceof FrameLayout && "wt-root".equals(holder.getTag())) root = (FrameLayout) holder;
    else {
      root = new FrameLayout(this);
      if (holder != null) holder.removeView(scroll);
      root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
      root.setTag("wt-root");
      setContentView(root);
    }
    root.addView(shade(true), new FrameLayout.LayoutParams(-1, dp(64), Gravity.TOP));
    ArcPanel title = new ArcPanel(this, true, label, avatar);
    if (plain) title.bare();
    root.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
    if (mark != null) {
      PointF at = ArcPanel.at(this, true, title.avatarDegrees());
      int side = plain ? 32 : 24;
      FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(side), dp(side), Gravity.TOP | Gravity.START);
      lp.leftMargin = Math.round(at.x - dp(side) / 2f);
      lp.topMargin = Math.round(at.y - dp(side) / 2f);
      if (plain) mark.setRotation(title.avatarDegrees());
      root.addView(mark, lp);
    }
    if (action != 0) {
      PointF at = ArcPanel.at(this, true, 48);
      ImageButton b = design.icon(action, actionName, 28, 0xff3a3a40, run);
      ringed(b);
      FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.START);
      lp.leftMargin = Math.round(at.x - dp(14));
      lp.topMargin = Math.round(at.y - dp(14));
      root.addView(b, lp);
    }
    return root;
  }

  private ImageButton backMark() {
    ImageButton b = design.icon(R.drawable.back, "Back", 24, 0, this::onBackPressed);
    b.setBackground(null);
    b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
    b.setPadding(dp(5), dp(5), dp(5), dp(5));
    return b;
  }

  /** Floats a view over the top of the current scrolling page, keeping the page restorable. */
  private void pin(View overlayView, int topDp) {
    android.view.ViewGroup holder = (android.view.ViewGroup) scroll.getParent();
    FrameLayout root = new FrameLayout(this);
    holder.removeView(scroll);
    root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    FrameLayout.LayoutParams lp =
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    lp.topMargin = dp(topDp);
    root.addView(overlayView, lp);
    root.setTag("wt-root");
    setContentView(root);
  }

  /** Chat-list chrome: menu, curved clock band and search all on one orbit inside the bezel. */
  private void homeChrome(Runnable search, View strip) {
    android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
    float radius = Math.min(dm.widthPixels, dm.heightPixels) * .5f;
    float unit = Ui.unit(this);
    float size = dp(30), orbit = ArcClock.orbit(radius, unit);
    // The clock band spans about +-21 degrees; the buttons sit just beyond it on the same orbit.
    float angle = (float) Math.toRadians(33);
    int offset = Math.round(radius - orbit * (float) Math.sin(angle) - size * .5f);
    int down = Math.round(radius - orbit * (float) Math.cos(angle) - size * .5f);
    android.view.ViewGroup holder = (android.view.ViewGroup) scroll.getParent();
    FrameLayout root = new FrameLayout(this);
    holder.removeView(scroll);
    root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    View fade = new View(this);
    fade.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x99000000, 0x4d000000, 0x00000000}));
    root.addView(fade, new FrameLayout.LayoutParams(-1, dp(76), Gravity.TOP));
    root.addView(new ArcClock(this), new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    ImageButton menuButton = design.icon(R.drawable.more, "Menu", 30, 0xff3a3a40, this::menu);
    ringed(menuButton);
    FrameLayout.LayoutParams left = new FrameLayout.LayoutParams(Math.round(size), Math.round(size), Gravity.TOP | Gravity.START);
    left.leftMargin = offset;
    left.topMargin = down;
    root.addView(menuButton, left);
    ImageButton searchButton = design.icon(R.drawable.search, "Search chats", 30, 0xff3a3a40, search);
    ringed(searchButton);
    FrameLayout.LayoutParams right = new FrameLayout.LayoutParams(Math.round(size), Math.round(size), Gravity.TOP | Gravity.END);
    right.rightMargin = offset;
    right.topMargin = down;
    root.addView(searchButton, right);
    root.setTag("wt-root");
    setContentView(root);
  }

  /** Soft fade at the top or bottom of the chat; messages slide underneath the bars. */
  private View shade(boolean top) {
    View v = new View(this);
    v.setBackground(
        new GradientDrawable(
            top ? GradientDrawable.Orientation.TOP_BOTTOM : GradientDrawable.Orientation.BOTTOM_TOP,
            new int[] {0xcc000000, 0x00000000}));
    return v;
  }

  /** A bezel button that stays visible over list rows: lighter fill and a black ring. */
  private void ringed(ImageButton b) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(0xff3a3a40);
    g.setStroke(dp(2), 0xff000000);
    b.setBackground(g);
    b.setPadding(dp(6), dp(6), dp(6), dp(6));
  }

  /** Clock cap hugging the top edge of the screen, with the time bent along the bezel. */
  private void clockPill() {
    ArcClock clock = new ArcClock(this);
    pin(clock, 0);
  }

  private android.app.Dialog popup;
  private WatchScroll mainScroll;
  private LinearLayout mainList;
  private Runnable mainBack, mainRefresh;

  /** Context menus open over the page as a rounded sheet instead of replacing the screen. */
  private void popupStart() {
    dismissPopup();
    mainScroll = scroll;
    mainList = list;
    mainBack = back;
    mainRefresh = refresh;
    scroll = new WatchScroll(this);
    scroll.setFlat(true);
    Tiles.compact = true;
    list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setGravity(Gravity.CENTER);
    list.setMinimumHeight(getResources().getDisplayMetrics().heightPixels);
    list.setPadding(dp(30), dp(26), dp(30), dp(26));
    scroll.addView(list);
    FrameLayout card = new FrameLayout(this);
    card.setBackground(design.shape(0xf20c0c0e, 46));
    card.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
    android.view.Window w = d.getWindow();
    d.setContentView(card, new ViewGroup.LayoutParams(-1, -1));
    w.setLayout(-1, -1);
    d.setOnDismissListener(this::leavePopup);
    popup = d;
    d.show();
  }

  /** Puts the page behind the popup back in charge. Idempotent: Dialog dismissal is posted. */
  private void leavePopup(android.content.DialogInterface x) {
    if (popup != x) return;
    popup = null;
    Tiles.compact = false;
    scroll = mainScroll;
    list = mainList;
    back = mainBack;
    refresh = mainRefresh;
  }

  private void dismissPopup() {
    android.app.Dialog d = popup;
    if (d == null) return;
    leavePopup(d);
    d.dismiss();
  }

  private static View contentOf(View scroll) {
    Object parent = scroll.getParent();
    return parent instanceof View && "wt-root".equals(((View) parent).getTag())
        ? (View) parent
        : scroll;
  }

  private void add(View v) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    list.addView(v, lp);
  }

  private TextView label(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    Ui.size(t, size);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER);
    t.setPadding(dp(6), dp(5), dp(6), dp(5));
    add(t);
    return t;
  }

  private TextView note(String s) {
    return label(s, 13, MUTED);
  }

  private TextView tile(String s, int color, int bg, Runnable action) {
    return Tiles.tile(this, list, s, color, bg, action);
  }

  private TextView toggle(String s, boolean on, Consumer<Boolean> change) {
    return Tiles.toggle(this, list, s, on, change);
  }

  private TextView button(String s, Runnable action) {
    return tile(s, Color.WHITE, PANEL, action);
  }

  /** A menu row with a round coloured icon badge, like the settings rows. */
  private TextView iconTile(int icon, int color, String s, int ink, int bg, Runnable action) {
    TextView t = tile(s, ink, bg, action);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setCompoundDrawablePadding(dp(10));
    t.setCompoundDrawables(Tiles.badge(this, icon, color), null, null, null);
    return t;
  }

  private void primary(String s, Runnable action) {
    tile(s, SKY, INK, action);
  }

  private void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }

  private void confirm(String question, String yes, Runnable action, Runnable cancel) {
    screen("Confirm", cancel);
    note(question);
    button("Cancel", this::onBackPressed);
    tile(yes, RED, 0xff402028, action);
  }


  /** Rounded text field shared by every input screen. */
  private EditText inputField(String hint, CharSequence value, int kind, boolean sending) {
    EditText field = new EditText(this);
    field.setHint(hint);
    field.setTextColor(Color.WHITE);
    field.setHintTextColor(MUTED);
    Ui.size(field, 16);
    field.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    // Enter submits: a multi-line input type would make Enter insert a newline instead.
    field.setInputType(kind & ~InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    field.setHorizontallyScrolling(false);
    field.setMaxLines(4);
    field.setSaveEnabled(false);
    field.setMinHeight(dp(52));
    field.setPadding(dp(18), dp(10), dp(18), dp(10));
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(0xff2a2a2e);
    shape.setCornerRadius(dp(26));
    field.setBackground(shape);
    field.setFilterTouchesWhenObscured(true);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setImeOptions(
        (sending ? EditorInfo.IME_ACTION_SEND : EditorInfo.IME_ACTION_DONE)
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    field.setText(value);
    field.setSelection(value.length());
    return field;
  }

  private ImageButton round(int icon, String description, int background, Runnable action) {
    ImageButton b = design.icon(icon, description, 46, background, action);
    b.setPadding(dp(12), dp(12), dp(12), dp(12));
    return b;
  }

  private TextView submitOnEnter(EditText field, Runnable go) {
    field.setOnEditorActionListener(
        (v, action, event) -> {
          boolean enter =
              event != null
                  && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                  && event.getAction() == KeyEvent.ACTION_DOWN
                  && !event.isShiftPressed();
          boolean imeAction =
              action == EditorInfo.IME_ACTION_SEND
                  || action == EditorInfo.IME_ACTION_DONE
                  || action == EditorInfo.IME_ACTION_GO;
          if (!imeAction && !enter) return false;
          go.run();
          return true;
        });
    return null;
  }

  /** One field with the magnifier built in; Enter or the icon runs the search. */
  private void searchForm(Consumer<String> done, Runnable cancel) {
    searchForm("Search chats", done, cancel);
  }

  private void searchForm(String hint, Consumer<String> done, Runnable cancel) {
    screen("Search", cancel);
    EditText field = inputField(hint, "", 1, false);
    list.setPadding(dp(14), dp(66), dp(14), dp(40));
    Runnable go =
        () -> {
          String input = field.getText().toString();
          if (input.trim().isEmpty()) {
            toast("Enter a value");
            return;
          }
          getSystemService(InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(), 0);
          done.accept(input);
        };
    field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    add(field);
    ImageButton lens = design.icon(R.drawable.search, "Search", 40, 0xff189af7, go);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(0xff189af7);
    lens.setBackground(g);
    lens.setPadding(dp(8), dp(8), dp(8), dp(8));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
    lp.gravity = Gravity.CENTER_HORIZONTAL;
    lp.topMargin = dp(6);
    list.addView(lens, lp);
    submitOnEnter(field, go);
  }

  private void form(
      String heading,
      String hint,
      String value,
      int kind,
      String submit,
      Consumer<String> done,
      Runnable cancel) {
    screen(heading, cancel);
    EditText field = inputField(hint, value, kind, submit.equals("Send") || submit.equals("Save"));
    add(field);
    Runnable go =
        () -> {
          String input = field.getText().toString();
          if (input.trim().isEmpty()) {
            toast("Enter a value");
            return;
          }
          getSystemService(InputMethodManager.class)
              .hideSoftInputFromWindow(field.getWindowToken(), 0);
          done.accept(input);
        };
    submitOnEnter(field, go); // Enter on the soft or a hardware keyboard acts as the button
    primary(submit, go);
  }

  private void call(JSONObject q, Consumer<JSONObject> ok) {
    int token = page;
    td.send(
        q,
        r -> {
          if (isDestroyed() || isFinishing() || token != page) return;
          if (type(r).equals("error")) {
            String message = r.optString("message");
            if (message.contains("API_ID_INVALID")) {
              screen("Invalid API ID", null);
              note("Verify your app credentials.");
              button("Start over", this::reset);
            } else
              toast(
                  r.optInt("code") == 408
                      ? "Timed out. Check before retrying."
                      : message.matches("[A-Z_0-9]{2,45}")
                          ? message.replace('_', ' ')
                          : "Telegram error " + r.optInt("code"));
          } else ok.accept(r);
        });
  }

  private void update(JSONObject event) {
    if (isDestroyed() || isFinishing()) return;
    String kind = type(event);
    if (kind.equals("updateAuthorizationState")) {
      authorize();
      return;
    }
    if (!ready) return;
    if (kind.equals("updateFile")) {
      if (child(child(event, "file"), "local").optBoolean("is_downloading_completed")) tidyLater();
      return;
    }
    if (kind.equals("updateUserStatus")) {
      if (statusDot != null && peer != 0 && event.optLong("user_id") == peer) presence(child(event, "status"));
      return;
    }
    if (kind.equals("updateChatAction")) {
      if (headerBand != null && event.optLong("chat_id") == chat) typing(event);
      return;
    }
    if (kind.equals("updateChatFolders")) {
      refreshFolderBar();
      return;
    }
    if (kind.equals("updateMessageSendSucceeded")) {
      JSONObject body = child(child(event, "message"), "content");
      if (type(body).equals("messageVoiceNote")) {
        String path = child(child(child(body, "voice_note"), "voice"), "local").optString("path");
        java.io.File file = new java.io.File(path);
        if (getCacheDir().equals(file.getParentFile()) && file.getName().startsWith("voice-"))
          file.delete();
      }
    }
    if (kind.equals("updateMessageSendSucceeded")) {
      JSONObject body = child(child(event, "message"), "content");
      String sentType = type(body);
      String sentKey = sentType.equals("messageDocument") ? "document" : sentType.equals("messageVideo") ? "video" : sentType.equals("messageAudio") ? "audio" : "";
      if (!sentKey.isEmpty()) {
        java.io.File sent =
            new java.io.File(child(child(child(body, sentKey), sentKey), "local").optString("path"));
        java.io.File parent = sent.getParentFile();
        if (parent != null && parent.equals(new java.io.File(getCacheDir(), "attach"))) sent.delete();
      }
    }
    if (kind.equals("updateMessageSendFailed")) toast("Message failed to send");
    if (kind.equals("updateChatReadOutbox")) {
      if (event.optLong("chat_id") == chat) readUpTo(event.optLong("last_read_outbox_message_id"));
      return;
    }
    // A transcription arrives as a content change of one message.
    if (kind.equals("updateMessageContent") && event.optLong("chat_id") == chat
        && rows.containsKey(event.optLong("message_id"))) {
      refreshRow(chat, event.optLong("message_id"), null);
      return;
    }
    if (kind.equals("updateMessageInteractionInfo")) {
      if (event.optLong("chat_id") == chat && rows.containsKey(event.optLong("message_id")))
        refreshRow(chat, event.optLong("message_id"), null);
      return;
    }
    if (chat != 0 && applyInPlace(kind, event)) return;
    // An open conversation is updated in place; rebuilding it on read/last-message updates made the
    // whole screen flash right after opening a chat (which itself triggers those updates).
    if (chat != 0 && liveThread && kind.matches("update(ChatLastMessage|ChatReadInbox)")) return;
    if (kind.matches(
        "update(NewMessage|MessageSendSucceeded|MessageSendFailed|DeleteMessages|MessageContent|ChatLastMessage|ChatReadInbox|ChatTitle|ChatPhoto)")) {
      long id = event.optLong("chat_id", child(event, "message").optLong("chat_id"));
      if ((chat == 0 || chat == id) && refresh != null) {
        ui.removeCallbacks(changed);
        ui.postDelayed(changed, 450);
      }
    }
  }


  /**
   * Applies message updates to the open conversation without rebuilding it. Rebuilding every row
   * on each send or incoming message is what made a small watch stutter.
   */
  private boolean applyInPlace(String kind, JSONObject event) {
    if (composerView == null || !(composerView.getParent() instanceof ViewGroup)) return false;
    switch (kind) {
      case "updateNewMessage":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != chat) return false;
          if (rows.containsKey(m.optLong("id"))) return true;
          if (liveThread) {
            appendRow(m);
            if (!m.optBoolean("is_outgoing")) markSeen(chat, new JSONArray().put(m.optLong("id")));
          } else pendingRows.add(m);
          return true;
        }
      case "updateMessageSendSucceeded":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != chat) return false;
          swapRow(event.optLong("old_message_id"), m);
          return true;
        }
      case "updateMessageSendFailed":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != chat) return false;
          swapRow(m.optLong("id"), m);
          return true;
        }
      default:
        return false;
    }
  }

  /** Tells Telegram these incoming messages were seen on the watch so they stop counting as unread. */
  private void markSeen(long target, JSONArray ids) {
    if (ids == null || ids.length() == 0) return;
    td.send(
        obj(
            "viewMessages",
            "chat_id",
            target,
            "message_ids",
            ids,
            "source",
            obj("messageSourceChatHistory"),
            "force_read",
            true),
        r -> {});
  }

  private void appendRow(JSONObject m) {
    ViewGroup host = (ViewGroup) composerView.getParent();
    boolean stick = atBottom() || m.optBoolean("is_outgoing");
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    host.addView(messageRow(m), host.indexOfChild(composerView), lp);
    if (stick) scroll.post(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight()));
  }

  private void swapRow(long oldId, JSONObject m) {
    View old = rows.remove(oldId);
    if (old == null || !(old.getParent() instanceof ViewGroup)) return;
    ViewGroup host = (ViewGroup) old.getParent();
    int at = host.indexOfChild(old);
    host.removeViewAt(at);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    host.addView(messageRow(m), at, lp);
  }

  private void flushPending() {
    if (composerView == null || pendingRows.isEmpty()) return;
    List<JSONObject> queued = new ArrayList<>(pendingRows);
    pendingRows.clear();
    for (JSONObject m : queued) if (!rows.containsKey(m.optLong("id"))) appendRow(m);
    scroll.post(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight()));
  }

  /** True when the open conversation is somewhere below the current page (menus, stickers). */
  private boolean threadAnywhere() {
    for (Previous p : historyStack) if (p.thread && p.id == chat) return true;
    return false;
  }

  private boolean threadBelow() {
    return !historyStack.isEmpty()
        && historyStack.peek().thread
        && historyStack.peek().id == chat;
  }

  private void reset() {
    confirm(
        "Erase all WearTG data on this watch? Revoke any active session in Telegram Devices.",
        "Erase local data",
        () -> getSystemService(ActivityManager.class).clearApplicationUserData(),
        this::finish);
  }

  private void setup() {
    screen("WearTG", null);
    note("Telegram for your wrist");

    primary(
        "Set up",
        () ->
            form(
                "API ID",
                "Digits",
                "",
                2,
                "Next",
                s -> {
                  try {
                    int id = Integer.parseInt(s.trim());
                    if (id <= 0) throw new NumberFormatException();
                    form(
                        "API hash",
                        "32 hex digits",
                        "",
                        129,
                        "Connect",
                        hash -> {
                          if (!hash.trim().matches("[a-fA-F0-9]{32}")) {
                            toast("Check API hash");
                            return;
                          }
                          try {
                            parameters(vault.save(id, hash.trim()));
                          } catch (Exception e) {
                            toast("Secure storage unavailable");
                          }
                        },
                        this::setup);
                  } catch (NumberFormatException e) {
                    toast("Check API ID");
                  }
                },
                this::setup));
    button("Updates", this::updates);
    note("Use the API ID and hash from my.telegram.org. Enter them only on your watch.");
  }

  private void parameters(JSONObject c) {
    screen("Connecting…", null);
    td.initialize(this, c);
    button("Retry", this::authorize);
    button("Reset", this::reset);
    button("Updates", this::updates);
  }

  private void authorize() {
    if (ready && images != null) images.clear();
    ready = false;
    switch (type(td.auth)) {
      case "authorizationStateWaitTdlibParameters":
        try {
          JSONObject c = vault.read();
          if (c == null) setup();
          else parameters(c);
        } catch (Exception e) {
          screen("Locked", null);
          note("Unable to unlock secure storage.");
          button("Retry", this::authorize);
          button("Reset", this::reset);
          button("Updates", this::updates);
        }
        break;
      case "authorizationStateWaitPhoneNumber":
        screen("Sign in", null);
        primary(
            "Scan QR code",
            () ->
                call(
                    obj("requestQrCodeAuthentication", "other_user_ids", new JSONArray()),
                    r -> {}));
        button(
            "Phone number",
            () ->
                form(
                    "Phone",
                    "+ country code",
                    "",
                    3,
                    "Continue",
                    s ->
                        call(
                            obj("setAuthenticationPhoneNumber", "phone_number", s.trim()), r -> {}),
                    this::authorize));
        button("Reset", this::reset);
        button("Updates", this::updates);
        break;
      case "authorizationStateWaitOtherDeviceConfirmation":
        screen("Link device", null);
        try {
          int n = dp(112);
          var matrix =
              new QRCodeWriter().encode(td.auth.optString("link"), BarcodeFormat.QR_CODE, n, n);
          Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
          for (int x = 0; x < n; x++)
            for (int y = 0; y < n; y++)
              bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
          ImageView qr = new ImageView(this);
          qr.setImageBitmap(bmp);
          qr.setContentDescription("Telegram login QR code");
          list.addView(qr, n, n);
          note("Telegram → Settings → Devices → Link Desktop Device");
        } catch (Exception e) {
          note("QR code unavailable");
        }
        button("Cancel", () -> call(obj("logOut"), r -> {}));
        break;
      case "authorizationStateWaitCode":
        form(
            "Login code",
            "Telegram code",
            "",
            18,
            "Verify",
            s -> call(obj("checkAuthenticationCode", "code", s.trim()), r -> {}),
            null);
        button("Resend", () -> call(obj("resendAuthenticationCode"), r -> toast("Requested")));
        break;
      case "authorizationStateWaitPassword":
        form(
            "Two-step login",
            "Password",
            "",
            129,
            "Unlock",
            s -> call(obj("checkAuthenticationPassword", "password", s), r -> {}),
            null);
        break;
      case "authorizationStateWaitEmailAddress":
        form(
            "Login email",
            "Email",
            "",
            33,
            "Continue",
            s -> call(obj("setAuthenticationEmailAddress", "email_address", s.trim()), r -> {}),
            null);
        break;
      case "authorizationStateWaitEmailCode":
        form(
            "Email code",
            "Code",
            "",
            18,
            "Verify",
            s ->
                call(
                    obj(
                        "checkAuthenticationEmailCode",
                        "code",
                        obj("emailAddressAuthenticationCode", "code", s.trim())),
                    r -> {}),
            null);
        break;
      case "authorizationStateReady":
        ready = true;
        td.send(obj("getMe"), me -> {
          selfId = me.optLong("id");
          premium = me.optBoolean("is_premium");
          if (design != null) design.selfId = selfId;
        });
        tidyStorage();
        home();
        return;
      case "authorizationStateClosed":
        chat = 0;
        source = 0;
        title = null;
        screen("Signed out", null);
        button(
            "Sign in again",
            () -> {
              screen("Connecting…", null);
              td.restartAfterLogout();
            });
        button("Erase local data", this::reset);
        return;
      case "authorizationStateLoggingOut":
      case "authorizationStateClosing":
        screen("Signing out…", null);
        return;
      default:
        screen("Sign-in help", null);
        note("Complete account setup in Telegram on your phone first.");
    }
    if (type(td.auth)
        .matches(
            "authorizationStateWait(Code|Password|EmailAddress|EmailCode|Registration|PremiumPurchase)"))
      button("Cancel login", () -> call(obj("logOut"), r -> {}));
  }

  private int folderId;
  private final Map<Long, JSONObject> users = new HashMap<>();
  /** Rows of the live conversation by message id, for in-place updates without a rebuild. */
  private final Map<Long, View> rows = new HashMap<>();
  private final Map<Long, JSONObject> rowMessages = new HashMap<>();
  private final Map<Long, TextView> clocks = new HashMap<>();
  private long readUpTo;
  private final List<JSONObject> pendingRows = new ArrayList<>();
  private LinearLayout composerView;
  private long replyId;
  private String replyPreview = "";

  private void home() {
    chats("", false, 30, null);
  }

  private void chats(String query, boolean archive, int limit, Consumer<Long> forward) {
    Runnable parent =
        forward != null ? this::returnToSource : archive || !query.isEmpty() ? this::home : null;
    screen(null, parent);
    if (chat != 0) td.send(obj("closeChat", "chat_id", chat), r -> {});
    chat = 0;
    Runnable reload =
        () -> {
          replacePage = true;
          chats(query, archive, limit, forward);
        };
    list.setPadding(dp(9), dp(24), dp(9), dp(30));
    Runnable search =
        () -> searchForm(s -> chats(s, false, 30, forward), reload);
    String heading =
        forward != null ? "Forward" : archive ? "Archive" : query.isEmpty() ? "Chats" : query;
    if (parent == null) {
      list.setPadding(dp(4), dp(60), dp(4), dp(24));
      if (design != null) {
        homeChrome(search, null);
        // The folders are the first item of the list, right above the first chat.
        folderReload = reload;
        View strip = folderStrip(reload);
        folderBar = strip;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(32));
        sp.leftMargin = sp.rightMargin = dp(14);
        sp.bottomMargin = dp(6);
        list.addView(strip, sp);
      }
    } else {
      list.setPadding(dp(9), dp(46), dp(9), dp(30));
      if (design != null)
        setContentView(band(heading, backMark(), 0, null, null, true, true));

    }
    TextView status = note("Loading…");
    JSONObject request =
        query.isEmpty()
            ? obj(
                "getChats",
                "chat_list",
                archive || (folderId == -1 && forward == null)
                    ? obj("chatListArchive")
                    : folderId != 0 && forward == null
                        ? obj("chatListFolder", "chat_folder_id", folderId)
                        : obj("chatListMain"),
                "limit",
                limit)
            : obj("searchChats", "query", query, "limit", limit);
    Map<Long, LinearLayout> shown = new HashMap<>();
    ChatUI style = design;
    // Creates or updates the row for one chat; unchanged rows are left alone so nothing flickers.
    java.util.function.BiConsumer<Long, Integer> place =
        (id, index) -> {
          LinearLayout row = shown.get(id);
          int want = list.indexOfChild(status) + 1 + index;
          if (row == null) {
            row = design.line(false);
            row.setMinimumHeight(dp(53));
            row.setBackground(design.shape(ChatUI.DARK, 26));
            shown.put(id, row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(4);
            list.addView(row, Math.min(want, list.getChildCount()), lp);
          } else if (list.indexOfChild(row) != want && want < list.getChildCount()) {
            list.removeView(row);
            list.addView(row, want, (LinearLayout.LayoutParams) row.getLayoutParams());
          }
          LinearLayout target = row;
          td.send(
              obj("getChat", "chat_id", id),
              c -> {
                if (isDestroyed() || !ready || design != style) return;
                if (type(c).equals("error")) {
                  target.setVisibility(View.GONE);
                  return;
                }
                String draft = draftText(c);
                String preview =
                    draft.isEmpty() ? describe(child(c, "last_message")) : "Draft: " + draft;
                String signature =
                    c.optString("title")
                        + "|" + preview + "|" + child(c, "last_message").optLong("date")
                        + "|" + c.optInt("unread_count")
                        + "|" + c.optBoolean("is_marked_as_unread")
                        + "|" + pinnedIn(c, listOf(archive, forward));
                if (signature.equals(target.getTag())) return;
                target.setTag(signature);
                String name = c.optString("title");
                style.bindChat(
                    target,
                    c,
                    preview,
                    () -> {
                      if (forward == null) open(id, name);
                      else
                        confirm(
                            "Forward to " + name + "?",
                            "Forward",
                            () -> forward.accept(id),
                            reload);
                    });
                if (forward == null)
                  target.setOnLongClickListener(
                      v -> {
                        chatMenu(c, listOf(archive, null), reload);
                        return true;
                      });
              });
        };
    call(
        request,
        r -> {
          JSONArray ids = r.optJSONArray("chat_ids");
          if (ids == null || ids.length() == 0) status.setText("No chats found");
          else status.setVisibility(View.GONE);
          for (int i = 0; ids != null && i < ids.length(); i++) place.accept(ids.optLong(i), i);
          if (ids != null && ids.length() >= limit)
            button("Show more", () -> chats(query, archive, limit + 30, forward));
          button("Refresh", reload);
        });
    refresh =
        () -> {
          if (scroll.getScrollY() != 0) return;
          td.send(
              request,
              r -> {
                if (isDestroyed() || !ready || design != style || r.optJSONArray("chat_ids") == null) return;
                JSONArray ids = r.optJSONArray("chat_ids");
                Set<Long> keep = new HashSet<>();
                for (int i = 0; i < ids.length(); i++) {
                  keep.add(ids.optLong(i));
                  place.accept(ids.optLong(i), i);
                }
                for (Iterator<Map.Entry<Long, LinearLayout>> it = shown.entrySet().iterator(); it.hasNext(); ) {
                  Map.Entry<Long, LinearLayout> e = it.next();
                  if (!keep.contains(e.getKey())) {
                    list.removeView(e.getValue());
                    it.remove();
                  }
                }
              });
        };
  }

  private JSONObject listOf(boolean archive, Consumer<Long> forward) {
    return archive || (folderId == -1 && forward == null)
        ? obj("chatListArchive")
        : folderId != 0 && forward == null
            ? obj("chatListFolder", "chat_folder_id", folderId)
            : obj("chatListMain");
  }

  private static boolean pinnedIn(JSONObject chat, JSONObject list) {
    JSONArray positions = chat.optJSONArray("positions");
    for (int i = 0; positions != null && i < positions.length(); i++) {
      JSONObject p = positions.optJSONObject(i);
      JSONObject at = child(p, "list");
      if (type(at).equals(type(list))
          && at.optInt("chat_folder_id") == list.optInt("chat_folder_id"))
        return p.optBoolean("is_pinned");
    }
    return false;
  }

  /** Long press on a chat: pin, mute, read. */
  private void chatMenu(JSONObject info, JSONObject where, Runnable reload) {
    long id = info.optLong("id");
    popupStart();
    android.app.Dialog mine = popup;
    note(info.optString("title"));
    Consumer<JSONObject> then =
        r -> {
          if (isDestroyed()) return;
          if (type(r).equals("error")) toast(sendError(r));
          else ui.postDelayed(reload, 200);
        };
    boolean pinned = pinnedIn(info, where);
    iconTile(
        R.drawable.pin,
        0xff9b6cf0,
        pinned ? "Unpin" : "Pin",
        Color.WHITE,
        PANEL,
        () -> {
          dismissPopup();
          td.send(obj("toggleChatIsPinned", "chat_list", where, "chat_id", id, "is_pinned", !pinned), then);
        });
    boolean unread = info.optInt("unread_count") > 0 || info.optBoolean("is_marked_as_unread");
    iconTile(
        R.drawable.check,
        0xff34c38f,
        unread ? "Mark read" : "Mark unread",
        Color.WHITE,
        PANEL,
        () -> {
          dismissPopup();
          if (!unread) {
            td.send(obj("toggleChatIsMarkedAsUnread", "chat_id", id, "is_marked_as_unread", true), then);
            return;
          }
          if (info.optBoolean("is_marked_as_unread"))
            td.send(obj("toggleChatIsMarkedAsUnread", "chat_id", id, "is_marked_as_unread", false), then);
          long last = child(info, "last_message").optLong("id");
          if (last != 0)
            td.send(
                obj("viewMessages", "chat_id", id, "message_ids", new JSONArray().put(last),
                    "source", obj("messageSourceChatList"), "force_read", true),
                then);
        });
    JSONObject settings = child(info, "notification_settings");
    Consumer<Boolean> mute =
        muted -> {
          if (popup != mine) return;
          iconTile(
              R.drawable.bell,
              0xfff0932b,
              muted ? "Unmute" : "Mute",
              Color.WHITE,
              PANEL,
              () -> {
                dismissPopup();
                try {
                  JSONObject next = new JSONObject(settings.toString());
                  next.put("use_default_mute_for", false).put("mute_for", muted ? 0 : 366 * 86400);
                  td.send(obj("setChatNotificationSettings", "chat_id", id, "notification_settings", next), then);
                } catch (JSONException impossible) {
                  toast("Unable to change mute");
                }
              });
        };
    if (!settings.optBoolean("use_default_mute_for")) mute.accept(settings.optInt("mute_for") > 0);
    else {
      JSONObject kind = child(info, "type");
      String scope =
          type(kind).matches("chatType(Private|Secret)")
              ? "notificationSettingsScopePrivateChats"
              : kind.optBoolean("is_channel")
                  ? "notificationSettingsScopeChannelChats"
                  : "notificationSettingsScopeGroupChats";
      td.send(
          obj("getScopeNotificationSettings", "scope", obj(scope)),
          r -> mute.accept(r.optInt("mute_for") > 0));
    }
  }

  /** Folder tabs above the chat list: "All chats" plus the user's Telegram folders. */
  private View folderBar;
  private Runnable folderReload;

  /** Folders arrive from Telegram after the list is first shown: rebuild the selector in place. */
  private void refreshFolderBar() {
    View old = folderBar;
    if (old == null || folderReload == null || !(old.getParent() instanceof LinearLayout)) return;
    LinearLayout host = (LinearLayout) old.getParent();
    int at = host.indexOfChild(old);
    ViewGroup.LayoutParams lp = old.getLayoutParams();
    host.removeViewAt(at);
    folderBar = folderStrip(folderReload);
    host.addView(folderBar, at, lp);
  }

  private View folderStrip(Runnable reload) {
    // One folder at a time in the centre with arrows either side; a swipe near the middle of
    // the screen does the same. Order: Archive, All, then the user's folders.
    List<Integer> ids = new ArrayList<>();
    List<String> names = new ArrayList<>();
    ids.add(-1);
    names.add("Archive");
    ids.add(0);
    names.add("All");
    for (int i = 0; i < td.folders.length(); i++) {
      JSONObject f = td.folders.optJSONObject(i);
      if (f == null) continue;
      String name = child(child(f, "name"), "text").optString("text");
      if (name.isEmpty()) name = f.optString("title", "Folder");
      ids.add(f.optInt("id"));
      names.add(name);
    }
    int at = ids.indexOf(folderId);
    if (at < 0) {
      folderId = 0;
      at = 1;
    }
    final int current = at;
    Consumer<Integer> go =
        step -> {
          int to = current + step;
          if (to < 0 || to >= ids.size()) return;
          folderId = ids.get(to);
          reload.run();
        };
    LinearLayout bar = design.line(false);
    bar.setGravity(Gravity.CENTER);
    // Three folders are always shown; the window slides only at the ends of the list.
    int first = Math.max(0, Math.min(current - 1, ids.size() - 3));
    for (int index = first; index < Math.min(ids.size(), first + 3); index++) {
      int slot = index - current;
      boolean selected = slot == 0;
      boolean gold = ids.get(index) == -1;
      TextView chip = new TextView(this);
      chip.setText(names.get(index));
      Ui.size(chip, selected ? 14 : 11);
      chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      chip.setSingleLine(true);
      chip.setEllipsize(TextUtils.TruncateAt.END);
      chip.setGravity(Gravity.CENTER);
      chip.setPadding(dp(6), 0, dp(6), 0);
      chip.setTextColor(
          selected ? (gold ? 0xff241a00 : Color.WHITE) : gold ? 0xffffc857 : 0xffb5b5bd);
      GradientDrawable pill = new GradientDrawable();
      pill.setColor(
          selected ? (gold ? 0xffffc857 : 0xff189af7) : gold ? 0xff3a2f12 : 0xff2c2c31);
      pill.setCornerRadius(dp(16));
      chip.setBackground(pill);
      if (!selected) {
        int step = slot;
        chip.setOnClickListener(v -> go.accept(step));
      }
      LinearLayout.LayoutParams lp =
          new LinearLayout.LayoutParams(0, dp(selected ? 30 : 26), selected ? 1.5f : 1f);
      lp.leftMargin = lp.rightMargin = dp(2);
      bar.addView(chip, lp);
    }
    return bar;
  }

  private void contacts() {
    screen("Contacts", this::home);
    TextView status = note("Loading…");
    call(
        obj("getContacts"),
        r -> {
          JSONArray ids = r.optJSONArray("user_ids");
          if (ids == null || ids.length() == 0) {
            status.setText("No contacts yet");
            return;
          }
          status.setVisibility(View.GONE);
          for (int i = 0; i < ids.length() && i < 200; i++) {
            long uid = ids.optLong(i);
            TextView row = button("…", () -> {});
            td.send(
                obj("getUser", "user_id", uid),
                u -> {
                  if (isDestroyed() || !ready) return;
                  String name = (u.optString("first_name") + " " + u.optString("last_name")).trim();
                  if (name.isEmpty()) name = "Unknown";
                  String shown = name;
                  row.setText(shown);
                  row.setOnClickListener(
                      v ->
                          call(
                              obj("createPrivateChat", "user_id", uid, "force", false),
                              c -> open(c.optLong("id"), shown)));
                });
          }
        });
  }

  private void saved() {
    call(
        obj("getMe"),
        me ->
            call(
                obj("createPrivateChat", "user_id", me.optLong("id")),
                c -> open(c.optLong("id"), "Saved Messages")));
  }

  private Map<String, JSONObject> reactions(JSONObject m) {
    Map<String, JSONObject> items = new LinkedHashMap<>();
    JSONArray reactions =
        child(child(m, "interaction_info"), "reactions").optJSONArray("reactions");
    for (int i = 0; reactions != null && i < reactions.length(); i++) {
      JSONObject item = reactions.optJSONObject(i);
      String emoji = reactionKey(child(item, "type"));
      if (!emoji.isEmpty()) items.put(emoji, item);
    }
    return items;
  }

  private static final String CUSTOM = "custom:";

  /** A standard reaction is its emoji; a custom one is its id behind a prefix. */
  private static String reactionKey(JSONObject type) {
    if (type(type).equals("reactionTypeCustomEmoji")) return CUSTOM + type.optString("custom_emoji_id");
    return type.optString("emoji");
  }

  private static JSONObject reactionType(String key) {
    return key.startsWith(CUSTOM)
        ? obj("reactionTypeCustomEmoji", "custom_emoji_id", key.substring(CUSTOM.length()))
        : obj("reactionTypeEmoji", "emoji", key);
  }

  private final Map<String, JSONObject> customStickers = new HashMap<>();

  /** Shows the still picture of a custom emoji once Telegram has described it. */
  private void customEmoji(ImageView into, String key, int size) {
    Consumer<JSONObject> show =
        sticker -> {
          JSONObject file =
              type(child(sticker, "format")).equals("stickerFormatWebp")
                  ? sticker.optJSONObject("sticker")
                  : child(sticker, "thumbnail").optJSONObject("file");
          if (images != null && MediaItem.valid(file)) images.load(into, file, size);
        };
    JSONObject known = customStickers.get(key);
    if (known != null) {
      show.accept(known);
      return;
    }
    td.send(
        obj("getCustomEmojiStickers", "custom_emoji_ids", new JSONArray().put(key.substring(CUSTOM.length()))),
        r -> {
          JSONArray found = r.optJSONArray("stickers");
          JSONObject sticker = found == null ? null : found.optJSONObject(0);
          if (isDestroyed() || sticker == null) return;
          customStickers.put(key, sticker);
          show.accept(sticker);
        });
  }

  /** A round button carrying one reaction, standard or custom. */
  private View reactionChip(String key, int size) {
    FrameLayout chip = new FrameLayout(this);
    if (key.startsWith(CUSTOM)) {
      ImageView image = new ImageView(this);
      chip.addView(image, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
      customEmoji(image, key, dp(28));
    } else {
      TextView face = new TextView(this);
      face.setText(key);
      Ui.size(face, size);
      face.setGravity(Gravity.CENTER);
      chip.addView(face, -1, -1);
    }
    return chip;
  }

  /** Tap: the quick reaction first, then the other reactions this message accepts. */
  private void react(JSONObject m) {
    popupStart();
    android.app.Dialog mine = popup;
    call(
        obj(
            "getMessageAvailableReactions",
            "chat_id",
            chat,
            "message_id",
            m.optLong("id"),
            "row_size",
            8),
        available -> {
          if (popup == mine) reactionGrid(m, available);
        });
  }

  private void reactionGrid(JSONObject m, JSONObject available) {
    Map<String, JSONObject> mineNow = reactions(m);
    List<String> offered = new ArrayList<>();
    for (String group : new String[] {"top_reactions", "recent_reactions", "popular_reactions"}) {
      JSONArray items = available.optJSONArray(group);
      for (int i = 0; items != null && i < items.length(); i++) {
        JSONObject item = items.optJSONObject(i);
        String emoji = reactionKey(child(item, "type"));
        if (!emoji.isEmpty()
            && (premium || !item.optBoolean("needs_premium"))
            && !offered.contains(emoji)) offered.add(emoji);
      }
    }
    if (type(available).equals("error")) Collections.addAll(offered, COMMON_REACTIONS);
    for (String emoji : mineNow.keySet()) if (!offered.contains(emoji)) offered.add(emoji);
    if (offered.isEmpty()) {
      note("Reactions are off here");
      return;
    }
    Map<String, View> chips = new LinkedHashMap<>();
    LinearLayout row = null;
    for (int n = 0; n < offered.size() && n < 24; n++) {
      if (n % 3 == 0) {
        row = design.line(false);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = dp(6);
        list.addView(row, rp);
      }
      String emoji = offered.get(n);
      View chip = reactionChip(emoji, 24);
      JSONObject known = mineNow.get(emoji);
      outline(chip, emoji, known != null && known.optBoolean("is_chosen"));
      chips.put(emoji, chip);
      long id = m.optLong("id");
      chip.setOnClickListener(
          v -> {
            boolean add = !chip.isSelected();
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            // Premium accounts may leave several, so their sheet stays open to pick more.
            if (premium) outline(chip, emoji, add);
            else dismissPopup();
            setReaction(
                id,
                emoji,
                add,
                updated -> {
                  Map<String, JSONObject> now = reactions(updated);
                  chips.forEach(
                      (e, c) ->
                          outline(c, e, now.containsKey(e) && now.get(e).optBoolean("is_chosen")));
                });
          });
      LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(46), dp(46));
      cp.leftMargin = cp.rightMargin = dp(3);
      row.addView(chip, cp);
    }
  }

  private static final String[] COMMON_REACTIONS = {
    "👍", "❤", "🔥", "😁", "👏", "😢", "🎉", "🤔", "👎", "🥰", "😱", "🤯", "🙏", "👌", "🤣", "💯",
    "🤝", "😍"
  };

  /** A reaction the account has left is ringed. */
  private void outline(View chip, String emoji, boolean chosen) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(chosen ? 0xff123a5e : 0xff2c2c31);
    if (chosen) g.setStroke(dp(2), 0xff87d8ff);
    chip.setBackground(g);
    chip.setSelected(chosen);
    chip.setContentDescription((chosen ? "Remove " : "") + emoji);
  }

  /** Adds or removes a reaction and repaints that one message, leaving the scroll where it is. */
  private void setReaction(long message, String emoji, boolean add, Consumer<JSONObject> then) {
    long target = chat;
    JSONObject request =
        obj(
            add ? "addMessageReaction" : "removeMessageReaction",
            "chat_id",
            target,
            "message_id",
            message,
            "reaction_type",
            reactionType(emoji));
    if (add)
      try {
        request.put("update_recent_reactions", true);
      } catch (JSONException impossible) {
      }
    td.send(
        request,
        r -> {
          if (isDestroyed()) return;
          if (type(r).equals("error")) toast("Reaction not available here");
          refreshRow(target, message, then);
        });
  }

  private void refreshRow(long target, long message, Consumer<JSONObject> then) {
    td.send(
        obj("getMessage", "chat_id", target, "message_id", message),
        m -> {
          if (isDestroyed() || !ready || chat != target || !type(m).equals("message")) return;
          swapRow(message, m);
          if (then != null) then.accept(m);
        });
  }

  /** The reaction a double tap leaves: chosen in Settings, else the account's own. */
  private String quickReaction() {
    String picked = getSharedPreferences("ui", MODE_PRIVATE).getString("quick", "");
    if (!picked.isEmpty()) return picked;
    String account = td.defaultReaction == null ? "" : td.defaultReaction.optString("emoji");
    return account.isEmpty() ? "👍" : account;
  }

  private void quickReactionSetting() {
    screen("Double tap", this::menu);
    String current = getSharedPreferences("ui", MODE_PRIVATE).getString("quick", "");
    note("Quick reaction: " + quickReaction());
    LinearLayout row = null;
    for (int n = 0; n < COMMON_REACTIONS.length; n++) {
      if (n % 3 == 0) {
        row = design.line(false);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = dp(6);
        list.addView(row, rp);
      }
      String emoji = COMMON_REACTIONS[n];
      View chip = reactionChip(emoji, 24);
      outline(chip, emoji, emoji.equals(current));
      chip.setOnClickListener(
          v -> {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putString("quick", emoji).apply();
            onBackPressed();
          });
      LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(46), dp(46));
      cp.leftMargin = cp.rightMargin = dp(3);
      row.addView(chip, cp);
    }
  }

  /** One tap does {@code single}; a second tap right after leaves the quick reaction instead. */
  private void tap(View view, JSONObject m, Runnable single) {
    long id = m.optLong("id");
    if (pendingTap != null) {
      ui.removeCallbacks(pendingTap);
      pendingTap = null;
      if (pendingTapId == id) {
        String emoji = quickReaction();
        JSONObject mine = reactions(rowMessages.getOrDefault(id, m)).get(emoji);
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        setReaction(id, emoji, mine == null || !mine.optBoolean("is_chosen"), null);
        return;
      }
    }
    int token = page;
    pendingTapId = id;
    pendingTap =
        () -> {
          pendingTap = null;
          if (token == page && !isDestroyed()) single.run();
        };
    ui.postDelayed(pendingTap, DOUBLE_TAP);
  }

  /** One line: reactions on the left, the time on the right. */
  private LinearLayout beside(View pills, TextView clock, boolean spread) {
    LinearLayout line = design.line(false);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.addView(pills, new LinearLayout.LayoutParams(-2, -2));
    if (spread) line.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
    clock.setPadding(dp(4), clock.getPaddingTop(), clock.getPaddingRight(), clock.getPaddingBottom());
    line.addView(clock, new LinearLayout.LayoutParams(-2, -2));
    return line;
  }

  /** One check: delivered to Telegram. Two: the other side has read it. */
  private void tick(long message, TextView clock, String time) {
    clock.setTag(time);
    clock.setText(time + (message <= readUpTo ? " ✓✓" : " ✓"));
  }

  private void readUpTo(long message) {
    readUpTo = Math.max(readUpTo, message);
    clocks.forEach((id, clock) -> tick(id, clock, (String) clock.getTag()));
  }

  /** The reactions on the time line; the account's own are filled. Tap one to toggle it. */
  private View reactionPills(JSONObject m, boolean out, int most) {
    Map<String, JSONObject> items = reactions(m);
    if (items.isEmpty()) return null;
    // The account's own come first, so they are never the ones folded into "+N".
    List<Map.Entry<String, JSONObject>> ordered = new ArrayList<>(items.entrySet());
    ordered.sort(
        (x, y) ->
            Boolean.compare(
                y.getValue().optBoolean("is_chosen"), x.getValue().optBoolean("is_chosen")));
    LinearLayout row = design.line(false);
    for (int n = 0; n < ordered.size() && n < most; n++) {
      String emoji = ordered.get(n).getKey();
      boolean chosen = ordered.get(n).getValue().optBoolean("is_chosen");
      int count = ordered.get(n).getValue().optInt("total_count");
      boolean custom = emoji.startsWith(CUSTOM);
      LinearLayout pill = design.line(false);
      pill.setGravity(Gravity.CENTER_VERTICAL);
      pill.setPadding(dp(3), 0, dp(3), 0);
      int ink = chosen && out ? 0xff0a5a99 : Color.WHITE;
      if (custom) {
        ImageView image = new ImageView(this);
        pill.addView(image, dp(12), dp(12));
        customEmoji(image, emoji, dp(12));
      }
      String label = (custom ? "" : emoji) + (count > 1 ? count : "");
      if (!label.isEmpty()) pill.addView(design.text(label, 9, ink, chosen), -2, -2);
      GradientDrawable shape = new GradientDrawable();
      shape.setCornerRadius(dp(8));
      shape.setColor(chosen ? (out ? 0xffffffff : 0xff189af7) : 0x2affffff);
      pill.setBackground(shape);
      pill.setContentDescription((custom ? "custom reaction" : emoji) + (chosen ? ", yours" : ""));
      pill.setOnClickListener(
          v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            setReaction(m.optLong("id"), emoji, !chosen, null);
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.rightMargin = dp(2);
      row.addView(pill, lp);
    }
    if (ordered.size() > most)
      row.addView(design.text("+" + (ordered.size() - most), 9, Color.WHITE, false), -2, -2);
    return row;
  }

  private static final long CACHE_LIMIT = 20L << 20;
  private boolean tidyPending;
  private final Runnable tidy = this::tidyStorage;

  /** Trims soon after something was downloaded, once the file has been used. */
  private void tidyLater() {
    if (tidyPending) return;
    tidyPending = true;
    ui.postDelayed(tidy, 40_000);
  }

  /** Downloaded and temporary files together stay under the limit; the oldest go first. */
  private void tidyStorage() {
    tidyPending = false;
    ui.removeCallbacks(tidy);
    if (td == null) return;
    // And again while the app stays open.
    ui.postDelayed(tidy, 3_600_000L);
    expire(getCacheDir(), System.currentTimeMillis() - MAX_AGE);
    long own = size(getCacheDir());
    optimize(Math.max(0, CACHE_LIMIT - own), (int) (MAX_AGE / 1000), 30, r -> {});
  }

  /** Asks TDLib to delete downloaded files of every kind beyond these limits. */
  private void optimize(long most, int age, int immune, Consumer<JSONObject> done) {
    JSONArray types = new JSONArray();
    for (String kind :
        new String[] {
          "Animation", "Audio", "Document", "Photo", "PhotoStory", "ProfilePhoto", "Sticker",
          "Thumbnail", "Video", "VideoNote", "VideoStory", "VoiceNote", "Wallpaper",
          "NotificationSound", "LivePhotoVideo", "SecretThumbnail", "Secret", "Unknown"
        }) types.put(obj("fileType" + kind));
    td.send(
        obj(
            "optimizeStorage",
            "size",
            most,
            "ttl",
            age,
            "count",
            100000,
            "immunity_delay",
            immune,
            "file_types",
            types),
        done);
  }

  private void cacheScreen() {
    screen("Cache", this::menu);
    TextView sizes = note("…");
    td.send(
        obj("getStorageStatisticsFast"),
        r -> {
          if (isDestroyed() || type(r).equals("error")) return;
          sizes.setText(
              "Files "
                  + megabytes(r.optLong("files_size") + size(getCacheDir()))
                  + "\nChat database "
                  + megabytes(r.optLong("database_size")));
        });
    iconTile(
        R.drawable.trash,
        0xffe5484d,
        "Clear now",
        Color.WHITE,
        PANEL,
        () -> {
          expire(getCacheDir(), Long.MAX_VALUE);
          optimize(0, 0, 0, r -> {
            toast(type(r).equals("error") ? "Couldn’t clear" : "Cache cleared");
            if (!isDestroyed()) onBackPressed();
          });
        });
  }

  private static String megabytes(long bytes) {
    return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
  }

  private static final long MAX_AGE = 12 * 3_600_000L;

  private void expire(java.io.File file, long before) {
    if (file.isFile()) {
      if (file.lastModified() < before && !file.equals(reviewDraft)) file.delete();
      return;
    }
    java.io.File[] inside = file.listFiles();
    if (inside != null) for (java.io.File f : inside) expire(f, before);
  }

  private static long size(java.io.File file) {
    if (file.isFile()) return file.length();
    java.io.File[] inside = file.listFiles();
    long total = 0;
    if (inside != null) for (java.io.File f : inside) total += size(f);
    return total;
  }


  private void updates() {
    startActivity(new Intent(this, UpdateActivity.class));
  }

  /** A settings row: round coloured badge, title and an optional grey caption. */
  private TextView menuRow(int icon, int color, String title, String caption, Runnable action) {
    TextView t = Tiles.tile(this, list, title, 0xffffffff, 0xff202024, action);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setCompoundDrawablePadding(dp(10));
    t.setCompoundDrawables(Tiles.badge(this, icon, color), null, null, null);
    return t;
  }

  private void gap(int dp) {
    View v = new View(this);
    list.addView(v, new LinearLayout.LayoutParams(-1, dp(dp)));
  }

  private void menu() {
    screen(null, this::home);
    list.setPadding(dp(14), dp(30), dp(14), dp(40));
    TextView menuTitle = label("Settings", 18, SKY);
    menuTitle.setTypeface(Typeface.DEFAULT_BOLD);
    menuRow(R.drawable.saved, 0xff2b95e9, "Saved Messages", null, this::saved);
    menuRow(
        R.drawable.emoji,
        0xff9b6cf0,
        "Double tap",
        null,
        this::quickReactionSetting);
    menuRow(R.drawable.trash, 0xffe5484d, "Clear cache", null, this::cacheScreen);
    menuRow(
        R.drawable.refresh,
        0xff34c38f,
        "Updates",
        null,
        this::updates);
    menuRow(
        R.drawable.logout,
        0xffe5484d,
        "Sign out",
        null,
        () ->
            confirm(
                "End this Telegram session?",
                "Sign out",
                () -> call(obj("logOut"), r -> {}),
                this::menu));
    note("Unofficial Telegram client");
  }

  private String describe(JSONObject message) {
    JSONObject c = child(message, "content");
    switch (type(c)) {
      case "":
        return "";
      case "messageText":
        return child(c, "text").optString("text");
      case "messageSticker":
        return child(c, "sticker").optString("emoji") + " Sticker";
      case "messageAnimatedEmoji":
        return c.optString("emoji");
      case "messageVoiceNote":
        return "Voice message";
      case "messageVideoNote":
        return "Video message";
      case "messageAnimation":
        return "GIF";
      case "messageLocation":
        return "📍 Location";
      case "messageVenue":
        return "📍 " + child(c, "venue").optString("title");
      case "messageDocument":
        return child(c, "document").optString("file_name");
      case "messagePoll":
        return "📊 Poll";
      default:
        String caption = child(c, "caption").optString("text");
        return type(c).replaceFirst("^message", "").replaceAll("([a-z])([A-Z])", "$1 $2")
            + (caption.isEmpty() ? "" : "\n" + caption);
    }
  }

  private long source;

  private void returnToSource() {
    latest();
  }

  private void open(long id, String name) {
    screen(null, this::home);
    chat = id;
    title = id == selfId && selfId != 0 ? "Saved Messages" : name;
    replyId = 0;
    td.send(obj("openChat", "chat_id", chat), r -> {});
    openedNow = true;
    renderHistory(0, "");
  }

  private void latest() {
    if (!liveThread) {
      while (!historyStack.isEmpty()) {
        Previous prev = historyStack.pop();
        if (prev.thread) {
          prev.restore();
          break;
        }
      }
    }
    if (chat == 0) {
      home();
      return;
    }
    replacePage = true;
    history(0, "");
  }

  private void history(long before, String query) {
    screen(null, this::latest);
    renderHistory(before, query);
  }

  /** Set while opening the page around one message, so it is included and scrolled to. */
  private long focusMessage;

  private void jumpTo(long id) {
    View row = rows.get(id);
    if (row != null && row.getParent() == list) {
      reveal(row, true);
      return;
    }
    focusMessage = id;
    history(id, "");
  }

  private void reveal(View row, boolean smooth) {
    Rect at = new Rect(0, 0, row.getWidth(), row.getHeight());
    ((ViewGroup) scroll.getChildAt(0)).offsetDescendantRectToMyCoords(row, at);
    int y = Math.max(0, at.centerY() - scroll.getHeight() / 2);
    if (smooth) scroll.smoothScrollTo(0, y);
    else scroll.scrollTo(0, y);
    row.setBackground(design.shape(0x552b95e9, 16));
    ui.postDelayed(() -> row.setBackground(null), 1400);
  }

  /** In a chat with a person the header has room for the first name only. */
  private String shortName() {
    if (chat <= 0 || chat == selfId) return title;
    String first = title.trim().split("\\s+")[0];
    return first.codePoints().anyMatch(Character::isLetterOrDigit) ? first : title;
  }

  private static final int UNREAD_MOST = 60;
  private boolean openedNow;
  private long unreadAfter;
  private View unreadRow;

  /** Loads back to the last message already read, so the chat can open on the first new one. */
  private void collect(JSONArray all, long from, int token, Consumer<JSONObject> done) {
    td.send(
        obj("getChatHistory", "chat_id", chat, "from_message_id", from, "offset", 0, "limit", 30, "only_local", false),
        r -> {
          if (token != page || isDestroyed()) return;
          JSONArray got = r.optJSONArray("messages");
          long oldest = from;
          for (int i = 0; got != null && i < got.length(); i++) {
            JSONObject m = got.optJSONObject(i);
            if (m == null || m.optLong("id") == from) continue;
            all.put(m);
            oldest = m.optLong("id");
          }
          if (oldest == from || oldest <= unreadAfter || all.length() >= UNREAD_MOST)
            done.accept(obj("messages", "messages", all));
          else collect(all, oldest, token, done);
        });
  }

  private View newLine() {
    LinearLayout line = design.line(false);
    line.setGravity(Gravity.CENTER);
    for (int side = 0; side < 2; side++) {
      View rule = new View(this);
      rule.setBackgroundColor(0x6643b1ff);
      line.addView(rule, new LinearLayout.LayoutParams(dp(36), Math.max(1, dp(1))));
      if (side == 0) {
        TextView word = design.text("New", 10, ChatUI.ACCENT, true);
        word.setPadding(dp(8), dp(2), dp(8), dp(2));
        line.addView(word, -2, -2);
      }
    }
    return line;
  }

  private boolean searching;
  private StatusDot statusDot;
  private ArcPanel headerBand;
  private long peer;
  private final Runnable typingOver = () -> headerBand.typing(false);

  private void jumpFromSearch(long id) {
    focusMessage = id;
    history(id, "");
  }

  private void searchChat() {
    searchForm("Search messages", q -> history(0, q), this::latest);
  }

  /** In a private chat the avatar shows whether the other side is online. */
  private void watchPeer(JSONObject info, long target) {
    ui.removeCallbacks(typingOver);
    JSONObject kind = child(info, "type");
    if (!type(kind).matches("chatType(Private|Secret)") || target == selfId) return;
    long uid = kind.optLong("user_id");
    td.send(
        obj("getUser", "user_id", uid),
        u -> {
          if (isDestroyed() || chat != target || type(u).equals("error")) return;
          if (type(child(u, "type")).equals("userTypeBot")) return;
          peer = uid;
          presence(child(u, "status"));
        });
  }

  private void presence(JSONObject status) {
    statusDot.show(type(status).equals("userStatusOnline"));
  }

  private void typing(JSONObject event) {
    if (child(event, "sender_id").optLong("user_id") == selfId) return;
    ui.removeCallbacks(typingOver);
    if (type(child(event, "action")).equals("chatActionCancel")) typingOver.run();
    else {
      headerBand.typing(true);
      ui.postDelayed(typingOver, 6000);
    }
  }

  private boolean atBottom() {
    return list.getHeight() - scroll.getHeight() - scroll.getScrollY() < dp(24);
  }

  /** Hides the message field and its buttons where this account may not post (most channels). */
  private void checkWriteRights(JSONObject info, long target, ChatUI style, List<View> parts) {
    JSONObject kind = child(info, "type");
    boolean base = child(info, "permissions").optBoolean("can_send_basic_messages", true);
    Consumer<Boolean> apply =
        allowed -> {
          if (allowed || isDestroyed() || !ready || style != design || chat != target) return;
          for (View v : parts) v.setVisibility(View.GONE);
          if (composerView != null) composerView.setMinimumHeight(dp(8));
        };
    String t = type(kind);
    if (t.equals("chatTypeSupergroup")) {
      td.send(
          obj("getSupergroup", "supergroup_id", kind.optLong("supergroup_id")),
          g -> apply.accept(type(g).equals("error") || canPost(child(g, "status"), g.optBoolean("is_channel"), base)));
    } else if (t.equals("chatTypeBasicGroup")) {
      td.send(
          obj("getBasicGroup", "basic_group_id", kind.optLong("basic_group_id")),
          g -> apply.accept(type(g).equals("error") || canPost(child(g, "status"), false, base)));
    } else apply.accept(base);
  }

  private static boolean canPost(JSONObject status, boolean channel, boolean groupDefault) {
    switch (type(status)) {
      case "chatMemberStatusCreator":
        return status.optBoolean("is_member", true);
      case "chatMemberStatusAdministrator":
        return !channel || child(status, "rights").optBoolean("can_post_messages");
      case "chatMemberStatusRestricted":
        return !channel && child(status, "permissions").optBoolean("can_send_basic_messages");
      case "chatMemberStatusMember":
        return !channel && groupDefault;
      default: // left, banned or unknown
        return false;
    }
  }

  private void renderHistory(long before, String query) {
    boolean live = before == 0 && query.isEmpty();
    liveThread = live;
    List<View> writeParts = new ArrayList<>();
    searching = !query.isEmpty();
    String shortName = shortName();
    ArcPanel header = ArcPanel.chat(this, shortName);
    headerBand = header;
    header.click(this::options);
    header.setContentDescription("Chat profile");
    FrameLayout head = new FrameLayout(this);
    head.setPadding(dp(4), dp(4), dp(4), dp(4));
    head.addView(design.avatar(title, chat, null, 22), dp(22), dp(22));
    list.setPadding(dp(8), dp(44), dp(8), 0);
    scroll.setGentle(true);
    scroll.setCurve(.5f, .4f);
    android.view.ViewGroup holder = (android.view.ViewGroup) scroll.getParent();
    FrameLayout root = new FrameLayout(this);
    holder.removeView(scroll);
    root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    root.addView(shade(true), new FrameLayout.LayoutParams(-1, dp(64), Gravity.TOP));
    if (live) root.addView(shade(false), new FrameLayout.LayoutParams(-1, dp(70), Gravity.BOTTOM));
    root.addView(header, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
    // Avatar and search sit inside the two ends of the band; their touch area is a little larger.
    PointF face = ArcPanel.at(this, true, header.avatarDegrees()),
        lens = ArcPanel.at(this, true, -header.avatarDegrees());
    FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.START);
    hp.leftMargin = Math.round(face.x - dp(15));
    hp.topMargin = Math.round(face.y - dp(15));
    head.setOnClickListener(v -> options());
    root.addView(head, hp);
    statusDot = new StatusDot(this);
    FrameLayout.LayoutParams dot = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
    dot.leftMargin = Math.round(face.x - dp(11));
    dot.topMargin = Math.round(face.y - dp(11));
    root.addView(statusDot, dot);
    peer = 0;
    // Just the glass on the band itself: no disc of its own.
    ImageButton find = design.icon(R.drawable.search, "Search in chat", 30, 0x00000000, this::searchChat);
    find.setBackground(null);
    find.setColorFilter(0xffc9c9d1);
    find.setPadding(dp(7), dp(7), dp(7), dp(7));
    FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.START);
    fp.leftMargin = Math.round(lens.x - dp(15));
    fp.topMargin = Math.round(lens.y - dp(15));
    root.addView(find, fp);
    if (live) {
      ArcPanel field = new ArcPanel(this, false, replyId == 0 ? "Message" : "Reply…");
      field.click(() -> compose(replyId, null, ""));
      messageBand = field;
      messageChat = chat;
      root.addView(field, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
      writeParts.add(field);
      float edgeAngle = ArcPanel.BOTTOM_HALF + 20;
      PointF plusAt = ArcPanel.at(this, false, -edgeAngle), micAt = ArcPanel.at(this, false, edgeAngle);
      ImageButton plus = design.icon(R.drawable.plus, "Attachments and stickers", 28, 0xff2c2c31, this::attachments);
      ringed(plus);
      ImageButton mic = design.icon(R.drawable.mic, "Voice note", 28, 0xff0088ec, () -> voice(replyId));
      ringed(mic);
      GradientDrawable blue = new GradientDrawable();
      blue.setShape(GradientDrawable.OVAL);
      blue.setColor(0xff0088ec);
      blue.setStroke(dp(2), 0xff000000);
      mic.setBackground(blue);
      for (Object[] spec : new Object[][] {{plus, plusAt}, {mic, micAt}}) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.START);
        PointF at = (PointF) spec[1];
        lp.leftMargin = Math.round(at.x - dp(14));
        lp.topMargin = Math.round(at.y - dp(14));
        root.addView((View) spec[0], lp);
        writeParts.add((View) spec[0]);
      }
      if (replyId != 0) {
        LinearLayout card = design.replyCard(replyPreview, () -> {
          replyId = 0;
          latest();
        });
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(130), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        // Above the side buttons, so the card never covers them.
        cp.bottomMargin = dp(66);
        root.addView(card, cp);
        writeParts.add(card);
      }
    }
    root.setTag("wt-root");
    setContentView(root);
    long target = chat;
    ChatUI style = design;
    String name = title;
    td.send(
        obj("getChat", "chat_id", target),
        info -> {
          if (isDestroyed() || !ready || style != design) return;
          head.removeAllViews();
          head.addView(style.avatar(name, target, info.optJSONObject("photo"), 22), dp(22), dp(22));
          watchPeer(info, target);
          checkWriteRights(info, target, style, writeParts);
          if (live && chat == target && replyId == 0 && !draftText(info).isEmpty())
            for (View part : writeParts)
              if (part instanceof ArcPanel) ((ArcPanel) part).setText(draftText(info));
          if (chat == target) readUpTo(info.optLong("last_read_outbox_message_id"));
        });
    long focus = focusMessage;
    focusMessage = 0;
    TextView status = note("Loading…");
    pendingRows.clear();
    rows.clear();
    rowMessages.clear();
    clocks.clear();
    readUpTo = 0;
    unreadRow = null;
    composerView = null;
    boolean[] network = {!live};
    Runnable[] fetch = new Runnable[1];
    Consumer<JSONObject> handler =
        result -> {
          JSONArray messages = result.optJSONArray("messages");
          int count = messages == null ? 0 : messages.length();
          if (live && !network[0] && count < 6) {
            network[0] = true; // little cached: ask the server, otherwise show instantly
            fetch[0].run();
            return;
          }
          if (count == 0) status.setText("No messages");
          else status.setVisibility(View.GONE);
          JSONArray unseen = new JSONArray();
          for (int i = count - 1; i >= 0; i--) {
            JSONObject m = messages.optJSONObject(i);
            if (m != null && unreadAfter != 0 && unreadRow == null && !m.optBoolean("is_outgoing")
                && m.optLong("id") > unreadAfter) add(unreadRow = newLine());
            if (m != null && (focus != 0 || m.optLong("id") != before)) add(messageRow(m));
            if (live && m != null && !m.optBoolean("is_outgoing") && unseen.length() < 50)
              unseen.put(m.optLong("id"));
          }
          if (live) markSeen(chat, unseen);
          if (live) {
            LinearLayout composer = design.line(false);
            composer.setMinimumHeight(dp(replyId == 0 ? 58 : 124));
            composer.setTag("keep");
            add(composer);
            composerView = composer;
          } else button("Latest", this::latest);
          WatchScroll current = scroll;
          current
              .getViewTreeObserver()
              .addOnPreDrawListener(
                  new ViewTreeObserver.OnPreDrawListener() {
                    public boolean onPreDraw() {
                      current.getViewTreeObserver().removeOnPreDrawListener(this);
                      View target = focus == 0 ? null : rows.get(focus);
                      View marker = unreadRow;
                      if (marker != null && current == scroll) {
                        // The first new message sits just under the header.
                        Rect at = new Rect(0, 0, marker.getWidth(), marker.getHeight());
                        ((ViewGroup) current.getChildAt(0)).offsetDescendantRectToMyCoords(marker, at);
                        current.scrollTo(0, Math.max(0, at.top - dp(52)));
                      } else if (target != null && current == scroll) reveal(target, false);
                      else current.scrollTo(0, current.getChildAt(0).getHeight());
                      if (live && count > 0 && current == scroll) {
                        HistoryLoader loader =
                            new HistoryLoader(
                                header,
                                list.indexOfChild(status) + 1,
                                messages.optJSONObject(count - 1).optLong("id"));
                        current.setOnScrollChangeListener(
                            (v, x, y, oldX, oldY) -> {
                              if (y < oldY && y < dp(70)) loader.load();
                            });
                        if (current.getScrollY() < dp(70)) current.post(loader::load);
                      }
                      return true;
                    }
                  });
        };
    fetch[0] =
        () ->
            call(
                obj(
                    query.isEmpty() ? "getChatHistory" : "searchChatMessages",
                    "chat_id",
                    chat,
                    "query",
                    query,
                    "from_message_id",
                    before,
                    "limit",
                    query.isEmpty() ? 12 : 30,
                    "offset",
                    focus == 0 ? 0 : -6,
                    "only_local",
                    !network[0]),
                handler);
    boolean first = openedNow;
    openedNow = false;
    unreadAfter = 0;
    int token = page;
    if (live && first)
      td.send(
          obj("getChat", "chat_id", target),
          info -> {
            if (token != page || isDestroyed()) return;
            if (info.optInt("unread_count") > 0) {
              unreadAfter = info.optLong("last_read_inbox_message_id");
              network[0] = true;
              collect(new JSONArray(), 0, token, handler);
            } else fetch[0].run();
          });
    else fetch[0].run();
    if (live)
      refresh =
          () -> {
            if (atBottom() && overlay == null) latest();
          };
  }

  // Prepend history in place. The header doubles as the progress indicator so the
  // conversation never has to compete with a navigation row.
  private final class HistoryLoader {
    final WatchScroll owner = scroll;
    final ArcPanel heading;
    final String name = shortName();
    final int firstRow;
    long cursor;
    boolean loading;

    HistoryLoader(ArcPanel heading, int firstRow, long cursor) {
      this.firstRow = firstRow;
      this.heading = heading;
      this.cursor = cursor;
    }

    void load() {
      if (loading || cursor == 0 || scroll != owner || isDestroyed() || !ready) return;
      loading = true;
      heading.click(MainActivity.this::options);
      heading.setText("…");
      td.send(
          obj(
              "getChatHistory",
              "chat_id",
              chat,
              "from_message_id",
              cursor,
              "offset",
              0,
              "limit",
              15,
              "only_local",
              false),
          result -> {
            heading.setText(name);
            loading = false;
            if (scroll != owner || isDestroyed() || !ready) return;
            if (type(result).equals("error")) {
              heading.setText("Retry");
              heading.click(this::load);
              return;
            }
            JSONArray rows = result.optJSONArray("messages");
            View anchor = list.getChildAt(firstRow);
            int top = anchor.getTop();
            long last = cursor;
            for (int i = 0; rows != null && i < rows.length(); i++) {
              JSONObject row = rows.optJSONObject(i);
              if (row == null || row.optLong("id") == 0 || row.optLong("id") == last) continue;
              last = row.optLong("id");
              LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
              lp.bottomMargin = dp(4);
              list.addView(messageRow(row), firstRow, lp);
            }
            if (last == cursor) {
              cursor = 0;
              owner.setOnScrollChangeListener(null);
              return;
            }
            cursor = last;
            loading = true;
            owner
                .getViewTreeObserver()
                .addOnPreDrawListener(
                    new ViewTreeObserver.OnPreDrawListener() {
                      public boolean onPreDraw() {
                        owner.getViewTreeObserver().removeOnPreDrawListener(this);
                        owner.shiftForHistory(anchor.getTop() - top);
                        loading = false;
                        if (owner.getScrollY() < dp(70)) owner.post(HistoryLoader.this::load);
                        return true;
                      }
                    });
          });
    }
  }


  private static JSONObject locationOf(JSONObject content) {
    switch (type(content)) {
      case "messageLocation":
        return child(content, "location");
      case "messageVenue":
        return child(child(content, "venue"), "location");
      default:
        return null;
    }
  }

  /** A neutral grey tile with a pin, used instead of a map picture. */
  private void placeholder(ImageView view, android.graphics.drawable.Drawable background) {
    view.setBackground(background);
    view.setClipToOutline(true);
    view.setImageResource(R.drawable.place);
    view.setColorFilter(0xff8a8a93);
    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    view.setPadding(dp(24), dp(14), dp(24), dp(14));
  }

  private void locationScreen(JSONObject m) {
    JSONObject content = child(m, "content");
    JSONObject where = locationOf(content);
    screen("Location", this::latest);
    if (where == null) return;
    ImageView map = new ImageView(this);
    placeholder(map, design.shape(0xff2a2a2e, 13));
    map.setContentDescription("Location");
    list.addView(map, new LinearLayout.LayoutParams(-1, dp(96)));
    if (type(content).equals("messageVenue")) {
      JSONObject venue = child(content, "venue");
      label(venue.optString("title"), 16, Color.WHITE);
      if (!venue.optString("address").isEmpty()) note(venue.optString("address"));
    }
    note(String.format(Locale.ROOT, "%.5f, %.5f", where.optDouble("latitude"), where.optDouble("longitude")));
    button("Message actions", () -> actions(m));
  }

  private static final long MAX_FILE = 20L << 20;

  /** Wear OS has no system document picker (only stubs that show an error): use the built-in browser. */
  private void pickFile() {
    fileBrowser();
  }

  private static final int MEDIA_PERMISSION = 41;

  private boolean mediaAllowed() {
    if (android.os.Build.VERSION.SDK_INT < 33) return true;
    for (String p :
        new String[] {
          android.Manifest.permission.READ_MEDIA_IMAGES,
          android.Manifest.permission.READ_MEDIA_VIDEO,
          android.Manifest.permission.READ_MEDIA_AUDIO
        })
      if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
    return true;
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == MEDIA_PERMISSION) fileBrowser();
    // Only redraw once granted, so a refusal does not ask again by itself.
    if (request == LOCATION_PERMISSION && locationAllowed()) {
      replacePage = true;
      shareLocation();
    }
  }

  /** Built-in browser: photos, videos and audio from the watch, plus the app's own "send" folder. */
  private void fileBrowser() {
    screen("File", this::attachments);
    if (!mediaAllowed()) {
      note("Allow access to media on the watch to attach files from it.");
      primary(
          "Allow",
          () ->
              requestPermissions(
                  new String[] {
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_AUDIO
                  },
                  MEDIA_PERMISSION));
      return;
    }
    iconTile(R.drawable.file, 0xff2b95e9, "Photos", Color.WHITE, PANEL, () -> mediaList("Photos", android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
    iconTile(R.drawable.play_media, 0xfff0932b, "Videos", Color.WHITE, PANEL, () -> mediaList("Videos", android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI));
    iconTile(R.drawable.mic, 0xff9b6cf0, "Audio", Color.WHITE, PANEL, () -> mediaList("Audio", android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI));
    iconTile(R.drawable.saved, 0xff34c38f, "Send folder", Color.WHITE, PANEL, this::sendFolder);
  }

  private static String sizeText(long bytes) {
    return bytes >= 1 << 20
        ? String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        : Math.max(1, bytes / 1024) + " KB";
  }

  private void mediaList(String heading, android.net.Uri collection) {
    String kind = heading.equals("Photos") ? "photo" : heading.equals("Videos") ? "video" : "audio";
    screen(heading, this::fileBrowser);
    TextView status = note("Loading…");
    new Thread(
            () -> {
              java.util.List<Object[]> found = new ArrayList<>();
              try (android.database.Cursor c =
                  getContentResolver()
                      .query(
                          collection,
                          new String[] {
                            android.provider.MediaStore.MediaColumns._ID,
                            android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                            android.provider.MediaStore.MediaColumns.SIZE
                          },
                          null,
                          null,
                          android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && found.size() < 40)
                  found.add(
                      new Object[] {
                        android.content.ContentUris.withAppendedId(collection, c.getLong(0)),
                        c.getString(1),
                        c.getLong(2)
                      });
              } catch (RuntimeException ignored) {
              }
              ui.post(
                  () -> {
                    if (isDestroyed()) return;
                    if (found.isEmpty()) {
                      status.setText("Nothing here yet");
                      return;
                    }
                    status.setVisibility(View.GONE);
                    java.util.List<ImageView> faces = new ArrayList<>();
                    for (Object[] f : found) {
                      LinearLayout row = design.line(false);
                      row.setGravity(Gravity.CENTER_VERTICAL);
                      row.setPadding(dp(8), dp(6), dp(14), dp(6));
                      GradientDrawable card = new GradientDrawable();
                      card.setColor(PANEL);
                      card.setCornerRadius(dp(26));
                      row.setBackground(card);
                      ImageView face = new ImageView(this);
                      face.setScaleType(ImageView.ScaleType.CENTER_CROP);
                      GradientDrawable box = new GradientDrawable();
                      box.setColor(0xff2f2f34);
                      box.setCornerRadius(dp(18));
                      face.setBackground(box);
                      face.setClipToOutline(true);
                      face.setImageResource(heading.equals("Audio") ? R.drawable.mic : R.drawable.file);
                      face.setColorFilter(0xff8a8a93);
                      face.setPadding(dp(11), dp(11), dp(11), dp(11));
                      row.addView(face, dp(44), dp(44));
                      faces.add(face);
                      TextView label = new TextView(this);
                      label.setText(f[1] + "\n" + sizeText((Long) f[2]));
                      Ui.size(label, 12);
                      label.setTextColor(Color.WHITE);
                      label.setMaxLines(3);
                      label.setEllipsize(TextUtils.TruncateAt.END);
                      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                      lp.leftMargin = dp(10);
                      row.addView(label, lp);
                      android.net.Uri uri = (android.net.Uri) f[0];
                      row.setOnClickListener(v -> sendUri(uri, kind));
                      LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                      rp.bottomMargin = dp(4);
                      list.addView(row, rp);
                    }
                    // Previews are decoded one by one in the background and dropped in as they arrive.
                    new Thread(
                            () -> {
                              int size = dp(44);
                              for (int i = 0; i < found.size() && !isDestroyed(); i++) {
                                try {
                                  android.graphics.Bitmap bmp =
                                      getContentResolver()
                                          .loadThumbnail((android.net.Uri) found.get(i)[0], new android.util.Size(size * 2, size * 2), null);
                                  ImageView target = faces.get(i);
                                  ui.post(
                                      () -> {
                                        target.setPadding(0, 0, 0, 0);
                                        target.clearColorFilter();
                                        target.setImageBitmap(bmp);
                                      });
                                } catch (java.io.IOException | RuntimeException ignored) {
                                }
                              }
                            })
                        .start();
                  });
            })
        .start();
  }

  private void sendFolder() {
    screen("Send folder", this::fileBrowser);
    java.io.File dir = getExternalFilesDir("send");
    java.io.File[] files = dir == null ? null : dir.listFiles();
    if (files == null || files.length == 0) {
      note("Put files into Android/data/dev.snilend.weartg/files/send on the watch (for example with adb push), then open this list again.");
      return;
    }
    for (java.io.File f : files)
      if (f.isFile())
        Tiles.valueTile(this, list, f.getName(), sizeText(f.length()), () -> sendUri(android.net.Uri.fromFile(f), "document"));
  }

  /** Copies the chosen file to the app cache and sends it as a document to the open chat. */
  private void sendUri(android.net.Uri uri, String kind) {
    long target = chat, reply = replyId;
    toast("Preparing file…");
    new Thread(
            () -> {
              String name = uri.getLastPathSegment() == null ? "file" : uri.getLastPathSegment();
              long size = -1;
              try (android.database.Cursor c =
                  getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                  int n = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                  int s = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                  if (n >= 0 && c.getString(n) != null) name = c.getString(n);
                  if (s >= 0 && !c.isNull(s)) size = c.getLong(s);
                }
              } catch (RuntimeException ignored) {
              }
              int dot = name.lastIndexOf('.');
              String ext =
                  dot > 0 && name.length() - dot <= 6
                      ? name.substring(dot).replaceAll("[^A-Za-z0-9.]", "")
                      : "";
              name = "attach-" + System.currentTimeMillis() + ext;
              if (size > MAX_FILE) {
                ui.post(() -> toast("File is too large for the watch (20 MB max)"));
                return;
              }
              java.io.File dir = new java.io.File(getCacheDir(), "attach");
              java.io.File[] old = dir.listFiles();
              if (old != null) for (java.io.File f : old) f.delete();
              dir.mkdirs();
              java.io.File out = new java.io.File(dir, name);
              try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                  java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                if (in == null) throw new java.io.IOException("no stream");
                byte[] buffer = new byte[16384];
                long total = 0;
                for (int n; (n = in.read(buffer)) > 0; ) {
                  total += n;
                  if (total > MAX_FILE) throw new java.io.IOException("too large");
                  os.write(buffer, 0, n);
                }
              } catch (java.io.IOException | RuntimeException e) {
                out.delete();
                ui.post(() -> toast("Couldn't read that file"));
                return;
              }
              ui.post(
                  () -> {
                    if (isDestroyed() || chat != target) return;
                    JSONObject typed = Requests.media(kind, out.getAbsolutePath());
                    send(reply, typed);
                    if (!kind.equals("document"))
                      fallback = Requests.send(chat, reply, Requests.document(out.getAbsolutePath()));
                  });
            })
        .start();
  }

  private void attachments() {
    screen("Message", this::latest);
    iconTile(R.drawable.sticker, 0xfff0932b, "Stickers", Color.WHITE, PANEL, () -> stickers(replyId));
    iconTile(R.drawable.file, 0xff2b95e9, "File", Color.WHITE, PANEL, this::pickFile);
    iconTile(R.drawable.place, 0xff34c38f, "Location", Color.WHITE, PANEL, this::shareLocation);
  }

  private static final int LOCATION_PERMISSION = 13;
  private android.os.CancellationSignal locating;

  private boolean locationAllowed() {
    return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
        == android.content.pm.PackageManager.PERMISSION_GRANTED;
  }

  /** Finds the watch's position and shows it; nothing is sent until Send is tapped. */
  private void shareLocation() {
    screen("Location", this::attachments);
    if (!locationAllowed()) {
      note("Allow precise location to share where you are.");
      primary(
          "Allow",
          () ->
              requestPermissions(
                  new String[] {
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION
                  },
                  LOCATION_PERMISSION));
      return;
    }
    TextView status = note("Finding your position…");
    android.location.LocationManager places = getSystemService(android.location.LocationManager.class);
    List<String> providers = new ArrayList<>();
    for (String each : new String[] {"fused", "gps", "network"})
      if (places.getAllProviders().contains(each) && places.isProviderEnabled(each)) providers.add(each);
    if (providers.isEmpty()) {
      status.setText("Location is off. Turn it on in the watch settings.");
      return;
    }
    if (locating != null) locating.cancel();
    android.os.CancellationSignal signal = new android.os.CancellationSignal();
    locating = signal;
    int token = page;
    long reply = replyId;
    ui.postDelayed(
        () -> {
          if (locating != signal) return;
          signal.cancel();
          locating = null;
          if (token != page) return;
          status.setText("No position yet. Try again near a window or outdoors.");
          button("Try again", this::shareLocation);
        },
        30_000);
    // Ask every source at once: whichever answers first wins. A single one can stay silent.
    Consumer<android.location.Location> answered =
        found -> {
          if (locating != signal || found == null) return;
          locating = null;
          signal.cancel();
          if (token != page || isDestroyed()) return;
          status.setText(
              String.format(
                  Locale.ROOT,
                  "%.5f, %.5f\n± %d m",
                  found.getLatitude(),
                  found.getLongitude(),
                  Math.round(found.getAccuracy())));
          iconTile(
              R.drawable.send,
              0xff189af7,
              "Send",
              SKY,
              INK,
              () ->
                  send(
                      reply,
                      Requests.location(
                          found.getLatitude(), found.getLongitude(), found.getAccuracy())));
        };
    try {
      for (String provider : providers)
        places.getCurrentLocation(provider, signal, getMainExecutor(), answered::accept);
    } catch (SecurityException refused) {
      status.setText("Location permission was refused.");
    }
  }

  /** Pinned messages drawn like the conversation; tapping one jumps to it in the history. */
  private void pinned() {
    screen("Pinned", this::options);
    TextView status = note("Loading…");
    call(
        obj(
            "searchChatMessages",
            "chat_id",
            chat,
            "query",
            "",
            "from_message_id",
            0,
            "offset",
            0,
            "limit",
            20,
            "filter",
            obj("searchMessagesFilterPinned")),
        r -> {
          JSONArray found = r.optJSONArray("messages");
          if (found == null || found.length() == 0) {
            status.setText("No pinned messages");
            return;
          }
          status.setVisibility(View.GONE);
          for (int i = 0; i < found.length(); i++) {
            JSONObject m = found.optJSONObject(i);
            if (m == null) continue;
            View row = messageRow(m);
            row.setOnClickListener(v -> history(m.optLong("id"), ""));
            add(row);
          }
        });
  }

  private void quickReplies() {
    screen("Quick replies", this::options);
    for (String s : new String[] {"On my way", "Yes", "Thanks!", "Can I call later?", "👍"})
      button(
          s,
          () ->
              send(
                  0,
                  obj(
                      "inputMessageText",
                      "text",
                      obj("formattedText", "text", s, "entities", new JSONArray()))));
  }

  private View messageRow(JSONObject m) {
    boolean out = m.optBoolean("is_outgoing");
    JSONObject content = child(m, "content"), sender = child(m, "sender_id");
    MediaItem media = MediaItem.from(m);
    String state = type(child(m, "sending_state"));
    String time =
        design.time(m.optLong("date"))
            + (state.endsWith("Failed") || state.isEmpty() ? "" : " · sending");
    LinearLayout wrap = design.line(false);
    wrap.setGravity((out ? Gravity.END : Gravity.START) | Gravity.BOTTOM);
    boolean bare = type(content).equals("messageSticker");
    LinearLayout bubble = design.bubble(out);
    if (bare) {
      bubble.setBackground(null);
      bubble.setPadding(0, 0, 0, 0);
    } else if (media != null && media.kind == MediaItem.Kind.ROUND) {
      design.roundBubble(bubble, out);
    } else if (media != null && media.kind != MediaItem.Kind.AUDIO) {
      design.mediaBubble(bubble, out);
    }
    if (!out && chat > 0) {
      // Private chat: the interlocutor is the title, no avatar or name inside the bubbles.
    } else if (!out && sender.has("user_id")) {
      long uid = sender.optLong("user_id");
      ChatUI style = design;
      FrameLayout face = new FrameLayout(this);
      wrap.addView(face, dp(20), dp(20));
      WatchScroll.companion(wrap, face);
      design.gap(wrap, 4);
      TextView author = design.text("…", 11, ChatUI.ACCENT, true);
      if (!bare && media == null) bubble.addView(author, -1, -2);
      Consumer<JSONObject> show =
          u -> {
            if (isDestroyed() || design != style || !ready) return;
            String s = u.optString("first_name");
            if (s.isEmpty()) s = u.optString("last_name", "Telegram");
            author.setText(s);
            face.addView(
                style.avatar(s, uid, u.optJSONObject("profile_photo"), 20), dp(20), dp(20));
          };
      JSONObject known = users.get(uid);
      if (known != null) show.accept(known);
      else
        td.send(
            obj("getUser", "user_id", uid),
            u -> {
              if (!type(u).equals("error")) users.put(uid, u);
              show.accept(u);
            });
    } else if (!out && !bare) {
      TextView channel = design.text(title, 10, ChatUI.ACCENT, true);
      // Keeps the name off both the bubble edge and the media below it.
      if (media != null) channel.setPadding(dp(7), dp(3), dp(7), dp(4));
      else channel.setPadding(0, 0, 0, dp(1));
      channel.setSingleLine(true);
      channel.setEllipsize(TextUtils.TruncateAt.END);
      bubble.addView(channel, -1, -2);
    }
    JSONObject replyTo = child(m, "reply_to");
    if (type(replyTo).equals("messageReplyToMessage") && !bare) {
      String said = describe(replyTo);
      TextView quote = design.text("↩ " + (said.isEmpty() ? "Reply" : said), 10, 0xffa9c9ea, false);
      if (said.isEmpty() && replyTo.optLong("message_id") != 0) {
        // TDLib often omits the replied message's content: fetch it to show the real quote.
        long quoteChat = replyTo.optLong("chat_id", chat);
        td.send(
            obj("getMessage", "chat_id", quoteChat == 0 ? m.optLong("chat_id") : quoteChat, "message_id", replyTo.optLong("message_id")),
            original -> {
              if (isDestroyed() || type(original).equals("error")) return;
              String text = describe(original);
              if (!text.isEmpty()) quote.setText("↩ " + text);
            });
      }
      quote.setSingleLine(true);
      quote.setEllipsize(TextUtils.TruncateAt.END);
      GradientDrawable bar = new GradientDrawable();
      bar.setColor(out ? 0x33ffffff : 0x22ffffff);
      bar.setCornerRadius(dp(6));
      quote.setBackground(bar);
      quote.setPadding(dp(6), dp(2), dp(6), dp(2));
      LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(-1, -2);
      qp.bottomMargin = dp(3);
      if (media != null) {
        qp.leftMargin = dp(3);
        qp.rightMargin = dp(3);
        qp.topMargin = dp(1);
      }
      bubble.addView(quote, qp);
      long original = replyTo.optLong("message_id");
      long originalChat = replyTo.optLong("chat_id");
      if (original != 0 && (originalChat == 0 || originalChat == m.optLong("chat_id"))) {
        quote.setContentDescription("Go to the replied message");
        quote.setOnClickListener(v -> jumpTo(original));
        quote.setOnLongClickListener(v -> bubble.performLongClick());
      }
    }
    String body = media == null ? describe(m) : child(content, "caption").optString("text");
    int mediaAt = -1;
    if (media != null) {
      boolean note = type(content).equals("messageVoiceNote") && !media.spoiler;
      design.preview(
          bubble,
          media,
          out,
          () -> tap(bubble, m, note ? () -> playInline(bubble, m.optLong("id"), media.file) : () -> showMedia(media)));
      if (media.kind != MediaItem.Kind.AUDIO) mediaAt = bubble.getChildCount() - 1;
    }
    String heard = transcript(content);
    if (!heard.isEmpty()) {
      TextView words = design.text(heard, 11, 0xffe8e8ee, false);
      words.setSingleLine(false);
      words.setMaxWidth(dp(150));
      words.setPadding(dp(4), dp(2), dp(4), dp(2));
      bubble.addView(words, -2, -2);
    }
    boolean sticker = type(content).equals("messageSticker");
    if (sticker) {
      JSONObject s = child(content, "sticker");
      JSONObject f =
          type(child(s, "format")).equals("stickerFormatWebp")
              ? s.optJSONObject("sticker")
              : child(s, "thumbnail").optJSONObject("file");
      if (MediaItem.valid(f)) {
        ImageView art = new ImageView(this);
        bubble.addView(art, dp(76), dp(76));
        mediaAt = bubble.getChildCount() - 1;
        images.load(art, f, dp(76));
        body = "";
      }
    }
    JSONObject where = locationOf(content);
    if (where != null) {
      ImageView map = new ImageView(this);
      placeholder(map, design.mediaMask(0xff2a2a2e, out));
      map.setContentDescription("Location");
      bubble.addView(map, dp(out ? 168 : 160), dp(88));
      mediaAt = bubble.getChildCount() - 1;
      map.setOnClickListener(v -> locationScreen(m));
      map.setOnLongClickListener(v -> bubble.performLongClick());
      body = type(content).equals("messageVenue") ? child(content, "venue").optString("title") : "";
    }
    boolean inline = false;
    LinearLayout inlineRow = null;
    if (!body.isEmpty()) {
      TextView text = design.text(body, 12, Color.WHITE, false);
      text.setSingleLine(false);
      text.setMaxLines(12);
      text.setMaxWidth(dp(out ? 170 : 158));
      text.setMinWidth(dp(24));
      text.setPadding(media == null ? 0 : dp(7), media == null ? dp(2) : dp(6), media == null ? 0 : dp(7), dp(2));
      inline = media == null && reactions(m).isEmpty() && body.length() <= 15 && body.indexOf('\n') < 0;
      if (inline) {
        inlineRow = design.line(false);
        inlineRow.setGravity(Gravity.BOTTOM);
        inlineRow.addView(text, -2, -2);
        bubble.addView(inlineRow, -2, -2);
      } else bubble.addView(text, -2, -2);
    }
    View pills =
        reactionPills(
            m, out, media == null || media.kind == MediaItem.Kind.AUDIO ? 3 : media.kind == MediaItem.Kind.ROUND ? 1 : 2);
    TextView clock = design.text(time, 9, out ? 0xffd5ecff : ChatUI.GRAY, false);
    if (state.endsWith("Failed")) {
      // Hold the message to send it again.
      android.text.SpannableString mark = new android.text.SpannableString(time + "  ❗");
      mark.setSpan(
          new android.text.style.ForegroundColorSpan(RED),
          time.length(),
          mark.length(),
          android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      clock.setText(mark);
      clock.setContentDescription(time + ", not sent");
    }
    if (out && state.isEmpty()) {
      clocks.put(m.optLong("id"), clock);
      tick(m.optLong("id"), clock, time);
    }
    clock.setGravity(Gravity.END);
    if (mediaAt >= 0 && body.isEmpty()) {
      // On media the time is a small translucent chip on the picture itself.
      View target = bubble.getChildAt(mediaAt);
      ViewGroup.LayoutParams tp = target.getLayoutParams();
      bubble.removeViewAt(mediaAt);
      FrameLayout holder = new FrameLayout(this);
      holder.addView(target, new FrameLayout.LayoutParams(-1, -1));
      clock.setTextColor(Color.WHITE);
      clock.setPadding(dp(6), dp(2), dp(6), dp(2));
      clock.setBackground(design.shape(0x99000000, 10));
      FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
      cp.rightMargin = dp(6);
      cp.bottomMargin = dp(6);
      holder.addView(pills == null ? clock : beside(pills, clock, false), cp);
      bubble.addView(holder, mediaAt, tp);
    } else if (inline) {
      clock.setPadding(dp(10), 0, 0, dp(3));
      inlineRow.addView(clock, -2, -2);
    } else {
      if (media != null) clock.setPadding(dp(7), 0, dp(7), dp(2));
      if (pills == null) bubble.addView(clock, -1, -2);
      else {
        LinearLayout line = beside(pills, clock, true);
        if (media != null) line.setPadding(dp(5), 0, 0, dp(2));
        bubble.addView(line, -1, -2);
      }
    }
    rowMessages.put(m.optLong("id"), m);
    // A search result opens in its place in the conversation.
    Runnable open = searching ? () -> jumpFromSearch(m.optLong("id")) : () -> react(m);
    bubble.setOnClickListener(v -> tap(v, m, open));
    // The space beside a bubble belongs to the message too: media fills its whole bubble.
    wrap.setOnClickListener(v -> tap(v, m, open));
    wrap.setOnLongClickListener(
        v -> {
          actions(m);
          return true;
        });
    bubble.setOnLongClickListener(
        v -> {
          actions(m);
          return true;
        });
    int width =
        media != null && media.kind == MediaItem.Kind.ROUND
            ? dp(98)
            : media != null && media.kind != MediaItem.Kind.AUDIO
                ? dp(out ? 164 : 156)
                : ViewGroup.LayoutParams.WRAP_CONTENT;
    wrap.addView(bubble, new LinearLayout.LayoutParams(width, -2));
    WatchScroll.module(wrap, bubble);
    rows.put(m.optLong("id"), wrap);
    return wrap;
  }

  private static String presence(JSONObject user, ChatUI ui) {
    JSONObject st = child(user, "status");
    switch (type(st)) {
      case "userStatusOnline":
        return "online";
      case "userStatusOffline":
        return "last seen " + ui.time(st.optLong("was_online"));
      case "userStatusRecently":
        return "last seen recently";
      case "userStatusLastWeek":
        return "last seen within a week";
      case "userStatusLastMonth":
        return "last seen within a month";
      default:
        return "";
    }
  }

  private View actionCell(int icon, String caption, int background, Runnable run) {
    LinearLayout cell = design.line(true);
    cell.setGravity(Gravity.CENTER_HORIZONTAL);
    cell.addView(round(icon, caption, background, run), dp(36), dp(36));
    TextView t = design.text(caption, 9, MUTED, false);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, dp(3), 0, 0);
    cell.addView(t, -1, -2);
    cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    return cell;
  }

  /** Profile: avatar, name and status, then round action buttons (not a list of text rows). */
  private void options() {
    screen(null, this::latest);
    list.setPadding(dp(12), dp(30), dp(12), dp(34));
    FrameLayout face = new FrameLayout(this);
    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(dp(58), dp(58));
    fl.gravity = Gravity.CENTER_HORIZONTAL;
    fl.bottomMargin = dp(0);
    list.addView(face, fl);
    face.addView(design.avatar(title, chat, null, 58), dp(58), dp(58));
    TextView name = label(title, 18, Color.WHITE);
    name.setTypeface(Typeface.DEFAULT);
    name.setMaxLines(2);
    TextView sub = note("");
    sub.setVisibility(View.GONE);
    name.setPadding(0, 0, 0, 0);
    sub.setPadding(0, 0, 0, dp(0));
    Ui.size(sub, 12);
    View details = new View(this);
    ChatUI style = design;
    call(
        obj("getChat", "chat_id", chat),
        c -> {
          if (design != style) return;
          face.removeAllViews();
          face.addView(style.avatar(title, chat, c.optJSONObject("photo"), 58), dp(58), dp(58));
          JSONObject big = child(child(c, "photo"), "big");
          if (MediaItem.valid(big)) face.setOnClickListener(v -> showPhotoFile(big));
          JSONObject kind = child(c, "type");
          boolean direct = type(kind).matches("chatType(Private|Secret)");
          boolean group = type(kind).matches("chatType(BasicGroup|Supergroup)");
          if (direct) {
            long uid = kind.optLong("user_id");
            td.send(
                obj("getUser", "user_id", uid),
                u -> {
                  if (design != style || type(u).equals("error")) return;
                  String who = presence(u, style);
                  if (u.optBoolean("is_bot")) who = "bot";
                  if (!who.isEmpty()) {
                    sub.setText(who);
                    sub.setVisibility(View.VISIBLE);
                  }
                  JSONArray names = child(u, "usernames").optJSONArray("active_usernames");
                  if (names != null && names.length() > 0) info(details, "username", "@" + names.optString(0));
                  if (!u.optString("phone_number").isEmpty())
                    info(details, "mobile", "+" + u.optString("phone_number"));
                });
            td.send(
                obj("getUserFullInfo", "user_id", uid),
                f -> {
                  String bio = child(child(f, "bio"), "text").optString("text");
                  if (design == style && !bio.isEmpty()) info(details, "bio", bio);
                });
          } else {
            sub.setText(kind.optBoolean("is_channel") ? "Channel" : group ? "Group" : "Chat");
            sub.setVisibility(View.VISIBLE);
          }
          JSONObject settings = child(c, "notification_settings");
          boolean muted = settings.optInt("mute_for") > 0;
          JSONObject where = null;
          boolean pinned = false;
          JSONArray positions = c.optJSONArray("positions");
          for (int i = 0; positions != null && i < positions.length(); i++) {
            JSONObject pos = positions.optJSONObject(i);
            if (!type(child(pos, "list")).matches("chatList(Main|Archive)")) continue;
            where = child(pos, "list");
            pinned = pos.optBoolean("is_pinned");
            break;
          }
          JSONObject list0 = where;
          boolean pin0 = pinned;
          LinearLayout row1 = design.line(false);
          row1.setPadding(dp(18), dp(8), dp(18), dp(4));
          boolean[] isMuted = {muted};
          View muteCell = actionCell(R.drawable.bell, "Mute", 0xff202023, () -> {});
          ImageButton muteButton = (ImageButton) ((LinearLayout) muteCell).getChildAt(0);
          Runnable paint =
              () -> {
                muteButton.setBackground(design.shape(isMuted[0] ? 0xffffffff : 0xff202023, 46));
                muteButton.setColorFilter(isMuted[0] ? 0xff1a1a1d : 0xffffffff);
                ((TextView) ((LinearLayout) muteCell).getChildAt(1)).setText(isMuted[0] ? "Muted" : "Mute");
              };
          paint.run();
          if (settings.optBoolean("use_default_mute_for") && !muted) {
            // Follows the account default for this kind of chat, which may already be muted.
            String scope =
                type(kind).equals("chatTypePrivate") || type(kind).equals("chatTypeSecret")
                    ? "notificationSettingsScopePrivateChats"
                    : kind.optBoolean("is_channel")
                        ? "notificationSettingsScopeChannelChats"
                        : "notificationSettingsScopeGroupChats";
            td.send(
                obj("getScopeNotificationSettings", "scope", obj(scope)),
                s -> {
                  if (isDestroyed() || design != style || s.optInt("mute_for") <= 0) return;
                  isMuted[0] = true;
                  paint.run();
                });
          }
          muteButton.setOnClickListener(
              v -> {
                muteChoice(settings, isMuted[0]);
                isMuted[0] = !isMuted[0];
                paint.run();
              });
          row1.addView(muteCell);
          row1.addView(actionCell(R.drawable.pin, "Pinned", 0xff202023, this::pinned));
          String verb = group ? "Leave" : "Delete";
          row1.addView(
              actionCell(
                  R.drawable.trash,
                  verb,
                  0xff4a2430,
                  () ->
                      confirm(
                          (group ? "Leave " : "Delete chat with ") + title + "?",
                          verb + " chat",
                          () ->
                              call(
                                  group
                                      ? obj("leaveChat", "chat_id", chat)
                                      : obj(
                                          "deleteChatHistory",
                                          "chat_id",
                                          chat,
                                          "remove_from_chat_list",
                                          true,
                                          "revoke",
                                          false),
                                  r -> {
                                    chat = 0;
                                    home();
                                  }),
                          this::options)));
          add(row1);
          add(details);
        });
  }

  private TextView section(String name) {
    TextView t = new TextView(this);
    t.setText(name);
    Ui.size(t, 14);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setTextColor(0xffd6d6da);
    t.setGravity(Gravity.CENTER);
    t.setPadding(0, dp(14), 0, dp(6));
    return t;
  }

  /** One rounded row of its own, so round screens can curve it near the bezel. */
  private TextView chip(String text, int color, Runnable action) {
    TextView t = new TextView(this);
    t.setText(text);
    Ui.size(t, 14);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setMinHeight(dp(44));
    t.setPadding(dp(16), 0, dp(16), 0);
    t.setBackground(design.shape(color == Color.WHITE ? 0xff1c1c1f : 0xff2b1c20, 24));
    t.setOnClickListener(v -> action.run());
    add(t);
    return t;
  }

  /** Label/value rows form one connected card: big outer corners, small inner ones. */
  private void info(View anchor, String label, String value) {
    int at = list.indexOfChild(anchor);
    if (at < 0) return;
    if (anchor.getTag() == null) {
      anchor.setTag(new ArrayList<View>());
      list.addView(section("Info"), at++, new LinearLayout.LayoutParams(-1, -2));
    }
    @SuppressWarnings("unchecked")
    List<View> group = (List<View>) anchor.getTag();
    LinearLayout row = design.line(true);
    row.setPadding(dp(16), dp(9), dp(16), dp(10));
    row.setGravity(Gravity.CENTER_HORIZONTAL);
    TextView l = new TextView(this);
    l.setGravity(Gravity.CENTER);
    l.setText(label.toUpperCase(Locale.ROOT));
    Ui.size(l, 10);
    l.setLetterSpacing(.08f);
    l.setTextColor(0xff7fb8ea);
    TextView v = new TextView(this);
    v.setText(value);
    v.setGravity(Gravity.CENTER);
    v.setPadding(0, dp(2), 0, 0);
    Ui.size(v, 15);
    v.setTextColor(Color.WHITE);
    row.addView(l);
    row.addView(v);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(5);
    list.addView(row, at, lp);
    group.add(row);
    for (int i = 0; i < group.size(); i++) {
      float big = dp(22);
      float top = big, bottom = big;
      GradientDrawable g = new GradientDrawable();
      g.setColor(0xff1d1d21);
      g.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
      group.get(i).setBackground(g);
    }
  }

  private void markRead(JSONObject c) {
    long last = child(c, "last_message").optLong("id");
    if (last == 0) {
      latest();
      return;
    }
    call(
        obj(
            "viewMessages",
            "chat_id",
            chat,
            "message_ids",
            new JSONArray().put(last),
            "source",
            obj("messageSourceChatHistory"),
            "force_read",
            true),
        r -> latest());
  }

  private void muteChoice(JSONObject settings, boolean muted) {
    try {
      settings.put("use_default_mute_for", false).put("mute_for", muted ? 0 : 366 * 86400);
      settings.remove("@extra");
      call(
          obj("setChatNotificationSettings", "chat_id", chat, "notification_settings", settings),
          r -> {});
    } catch (JSONException ignored) {
      toast("Unable to change mute");
    }
  }

  private void compose(long reply, JSONObject edit, CharSequence draft) {
    screen(null, this::latest);
    list.setPadding(dp(14), dp(30), dp(14), dp(34));
    EditText field =
        inputField(
            "Message",
            draft,
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            true);
    field.setMinHeight(dp(128));
    field.setMaxLines(8);
    field.setGravity(Gravity.TOP | Gravity.START);
    field.setPadding(dp(20), dp(16), dp(20), dp(16));
    ((GradientDrawable) field.getBackground()).setCornerRadius(dp(30));
    add(field);
    boolean[] sent = {false};
    if (edit == null) keepDraft(field, sent);
    Runnable go =
        () -> {
          String s = field.getText().toString();
          if (s.trim().isEmpty()) {
            toast("Type a message");
            return;
          }
          getSystemService(InputMethodManager.class)
              .hideSoftInputFromWindow(field.getWindowToken(), 0);
          JSONObject text =
              obj(
                  "inputMessageText",
                  "text",
                  obj("formattedText", "text", s, "entities", entitiesOf(field.getText())));
          sent[0] = true;
          if (edit == null) saveDraft(chat, "");
          if (edit != null)
            submit(
                obj(
                    "editMessageText",
                    "chat_id",
                    chat,
                    "message_id",
                    edit.optLong("id"),
                    "input_message_content",
                    text));
          else send(reply, text);
        };
    submitOnEnter(field, go);
    list.setPadding(dp(14), dp(50), dp(14), dp(74));
    FrameLayout root = band(title, chatFace(), 0, null, null, true, false);
    float edge = ArcPanel.BOTTOM_HALF + 20;
    if (edit == null) {
      orbitButton(root, R.drawable.emoji, "Emoji", 0xff2c2c31, -edge, 28, () -> emojis(reply, edit, new android.text.SpannableStringBuilder(field.getText())));
      orbitButton(root, R.drawable.mic, "Voice note", 0xff2c2c31, edge, 28, () -> voice(reply));
    }
    orbitButton(
        root, edit != null ? R.drawable.check : R.drawable.send, edit != null ? "Save" : "Send", 0xff189af7, 0, 34, go);
  }

  /** The content field holding a voice or video message, empty for anything else. */
  private static String speechKey(JSONObject content) {
    String kind = type(content);
    return kind.equals("messageVoiceNote")
        ? "voice_note"
        : kind.equals("messageVideoNote") ? "video_note" : "";
  }

  private static String transcript(JSONObject content) {
    String key = speechKey(content);
    if (key.isEmpty()) return "";
    JSONObject result = child(child(content, key), "speech_recognition_result");
    switch (type(result)) {
      case "speechRecognitionResultText":
        return result.optString("text").isEmpty() ? "No speech heard" : result.optString("text");
      case "speechRecognitionResultPending":
        return result.optString("partial_text") + "…";
      case "speechRecognitionResultError":
        return "Couldn’t transcribe";
      default:
        return "";
    }
  }

  private ArcPanel messageBand;
  private long messageChat;

  private static String draftText(JSONObject chat) {
    return child(child(child(chat, "draft_message"), "content"), "text").optString("text");
  }

  private void saveDraft(long target, String text) {
    JSONObject draft =
        text.trim().isEmpty()
            ? null
            : obj(
                "draftMessage",
                "date",
                System.currentTimeMillis() / 1000,
                "content",
                obj("draftMessageContentText", "text", obj("formattedText", "text", text)));
    td.send(obj("setChatDraftMessage", "chat_id", target, "draft_message", draft), r -> {});
    // The conversation underneath is restored as it was, so relabel its field here.
    if (messageBand != null && messageChat == target && replyId == 0)
      messageBand.setText(draft == null ? "Message" : text);
  }

  /** The unsent text is the chat's cloud draft: restored here, saved when the field goes away. */
  private void keepDraft(EditText field, boolean[] sent) {
    long target = chat;
    if (field.length() == 0)
      td.send(
          obj("getChat", "chat_id", target),
          info -> {
            String text = draftText(info);
            if (field.length() == 0 && !text.isEmpty()) {
              field.setText(text);
              field.setSelection(field.length());
            }
          });
    field.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          @Override
          public void onViewAttachedToWindow(View v) {}

          @Override
          public void onViewDetachedFromWindow(View v) {
            if (!sent[0] && ready) saveDraft(target, field.getText().toString());
          }
        });
  }

  private static final String[] EMOJI = {
    "😀","😁","😂","🤣","😊","😍","😘","😎","🤔","😐","😴","😢",
    "😭","😡","🥳","🤯","😱","🙄","😉","🙃","🤗","😇","🥰","😋",
    "👍","👎","👏","🙏","💪","👌","✌","🤝","👋","🤞","🫡","🙌",
    "❤","💔","🔥","⭐","✨","🎉","💯","✅","❌","⚡","☀","🌙",
    "🍕","🍔","☕","🍺","🎂","🎁","🚗","✈","🏠","📱","💻","🎵"
  };

  /** Marks a character in the message field as a Telegram custom (Premium) emoji. */
  private static final class CustomEmoji {
    final String id;

    CustomEmoji(String id) {
      this.id = id;
    }
  }

  private static JSONArray entitiesOf(CharSequence text) {
    JSONArray entities = new JSONArray();
    if (!(text instanceof android.text.Spanned)) return entities;
    android.text.Spanned spanned = (android.text.Spanned) text;
    for (CustomEmoji e : spanned.getSpans(0, spanned.length(), CustomEmoji.class)) {
      int from = spanned.getSpanStart(e), to = spanned.getSpanEnd(e);
      if (to <= from) continue;
      entities.put(
          obj(
              "textEntity",
              "offset",
              from,
              "length",
              to - from,
              "type",
              obj("textEntityTypeCustomEmoji", "custom_emoji_id", e.id)));
    }
    return entities;
  }

  private static CharSequence withEmoji(CharSequence draft, String fallback, String customId) {
    android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder(draft);
    int from = out.length();
    out.append(fallback);
    if (customId != null)
      out.setSpan(new CustomEmoji(customId), from, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return out;
  }

  /**
   * Emoji for the message field: the standard set, then the account's custom emoji packs. Custom
   * emoji travel as entities and need Telegram Premium to send.
   */
  private void emojis(long reply, JSONObject edit, CharSequence draft) {
    screen("Emoji", () -> compose(reply, edit, draft));
    list.setPadding(dp(10), dp(46), dp(10), dp(40));
    LinearLayout selector = design.line(false);
    selector.setGravity(Gravity.CENTER);
    ImageButton prev = design.icon(R.drawable.back, "Previous set", 30, 0xff2c2c31, null);
    ringed(prev);
    ImageButton next = design.icon(R.drawable.back, "Next set", 30, 0xff2c2c31, null);
    ringed(next);
    next.setRotation(180);
    TextView current = new TextView(this);
    Ui.size(current, 13);
    current.setTextColor(Color.WHITE);
    current.setSingleLine(true);
    current.setEllipsize(TextUtils.TruncateAt.END);
    current.setGravity(Gravity.CENTER);
    GradientDrawable pill = new GradientDrawable();
    pill.setColor(0xff189af7);
    pill.setCornerRadius(dp(18));
    current.setBackground(pill);
    selector.addView(prev, dp(30), dp(30));
    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(34), 1);
    cl.setMargins(dp(5), 0, dp(5), 0);
    selector.addView(current, cl);
    selector.addView(next, dp(30), dp(30));
    add(selector);
    int gridStart = list.getChildCount();
    int[] state = {0, 0}; // selected set, load generation
    List<String> names = new ArrayList<>();
    List<String> setIds = new ArrayList<>();
    names.add("Emoji");
    setIds.add("");
    Runnable[] show = new Runnable[1];
    show[0] =
        () -> {
          int mine = ++state[1];
          current.setText(names.get(state[0]));
          list.removeViews(gridStart, list.getChildCount() - gridStart);
          if (state[0] == 0) {
            for (int i = 0; i < EMOJI.length; i += 4) {
              LinearLayout row = design.line(false);
              row.setGravity(Gravity.CENTER);
              for (int k = i; k < Math.min(EMOJI.length, i + 4); k++) {
                String e = EMOJI[k];
                TextView cell = new TextView(this);
                cell.setText(e);
                Ui.size(cell, 26);
                cell.setGravity(Gravity.CENTER);
                cell.setContentDescription(e);
                cell.setOnClickListener(v -> compose(reply, edit, withEmoji(draft, e, null)));
                row.addView(cell, new LinearLayout.LayoutParams(dp(48), dp(46)));
              }
              add(row);
            }
            return;
          }
          TextView status = note("Loading…");
          call(
              obj("getStickerSet", "set_id", setIds.get(state[0])),
              r -> {
                if (mine != state[1]) return;
                JSONArray items = r.optJSONArray("stickers");
                status.setVisibility(View.GONE);
                if (items == null || items.length() == 0) {
                  note("This pack is empty");
                  return;
                }
                note("Custom emoji need Telegram Premium to send");
                int cell = dp(48);
                LinearLayout row = null;
                for (int i = 0; i < items.length() && i < 120; i++) {
                  if (i % 4 == 0) {
                    row = design.line(false);
                    row.setGravity(Gravity.CENTER);
                    add(row);
                  }
                  JSONObject s = items.optJSONObject(i);
                  String id = child(s, "full_type").optString("custom_emoji_id");
                  if (id.isEmpty()) id = s.optString("custom_emoji_id");
                  if (id.isEmpty() || id.equals("0")) continue;
                  String fallback = s.optString("emoji", "🙂");
                  String useId = id;
                  FrameLayout holder = new FrameLayout(this);
                  holder.setContentDescription(fallback + " custom emoji");
                  holder.setOnClickListener(v -> compose(reply, edit, withEmoji(draft, fallback, useId)));
                  JSONObject file = child(child(s, "thumbnail"), "file");
                  if (type(child(s, "format")).equals("stickerFormatWebp")) file = child(s, "sticker");
                  if (file.has("id")) {
                    ImageView art = new ImageView(this);
                    art.setPadding(dp(4), dp(4), dp(4), dp(4));
                    art.setClickable(false);
                    holder.addView(art, new FrameLayout.LayoutParams(cell, cell));
                    images.load(art, file, cell);
                  } else {
                    TextView t = new TextView(this);
                    t.setText(fallback);
                    Ui.size(t, 26);
                    t.setGravity(Gravity.CENTER);
                    holder.addView(t, new FrameLayout.LayoutParams(cell, cell));
                  }
                  row.addView(holder, new LinearLayout.LayoutParams(cell, cell));
                }
              });
        };
    prev.setOnClickListener(
        v -> {
          state[0] = (state[0] + names.size() - 1) % names.size();
          show[0].run();
        });
    next.setOnClickListener(
        v -> {
          state[0] = (state[0] + 1) % names.size();
          show[0].run();
        });
    show[0].run();
    call(
        obj("getInstalledStickerSets", "sticker_type", obj("stickerTypeCustomEmoji")),
        r -> {
          JSONArray packs = r.optJSONArray("sets");
          for (int i = 0; packs != null && i < packs.length(); i++) {
            JSONObject pack = packs.optJSONObject(i);
            names.add(pack.optString("title"));
            setIds.add(pack.optString("id"));
          }
        });
  }

  /** A round button sitting on the bottom band's orbit, so the circle follows the bezel. */
  private void orbitButton(FrameLayout root, int icon, String name, int color, float degrees, int size, Runnable run) {
    ImageButton b = design.icon(icon, name, size, color, run);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(color);
    g.setStroke(dp(2), 0xff000000);
    b.setBackground(g);
    b.setPadding(dp(size / 4), dp(size / 4), dp(size / 4), dp(size / 4));
    PointF at = ArcPanel.at(this, false, degrees);
    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(size), dp(size), Gravity.TOP | Gravity.START);
    lp.leftMargin = Math.round(at.x - dp(size) / 2f);
    lp.topMargin = Math.round(at.y - dp(size) / 2f);
    root.addView(b, lp);
  }

  /** The open chat's avatar, filled in with its photo once known. */
  private FrameLayout chatFace() {
    FrameLayout face = new FrameLayout(this);
    face.addView(design.avatar(title, chat, null, 24), dp(24), dp(24));
    long target = chat;
    ChatUI style = design;
    String name = title;
    td.send(
        obj("getChat", "chat_id", target),
        info -> {
          if (isDestroyed() || !ready || style != design) return;
          face.removeAllViews();
          face.addView(style.avatar(name, target, info.optJSONObject("photo"), 24), dp(24), dp(24));
        });
    return face;
  }

  private boolean hadReply;

  private void send(long reply, JSONObject content) {
    hadReply = replyId != 0 || reply != 0;
    replyId = 0;
    getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    submit(Requests.send(chat, reply, content), true);
  }

  private void submit(JSONObject request) {
    submit(request, false);
  }

  /** Telegram's own reason when it is a short code (PREMIUM_ACCOUNT_REQUIRED…), else the number. */
  private static String sendError(JSONObject r) {
    String why = r.optString("message");
    if (why.matches("[A-Z_0-9]{2,45}"))
      return "Not sent: " + why.replace('_', ' ').toLowerCase(Locale.ROOT);
    String text = why.length() > 70 ? why.substring(0, 70) : why;
    return text.isEmpty()
        ? "Check chat before retrying • " + r.optInt("code")
        : text + " • " + r.optInt("code");
  }

  /** Typed media that the server rejects is retried once as a plain document. */
  private JSONObject fallback;

  private void failed(JSONObject r) {
    JSONObject retry = fallback;
    fallback = null;
    if (retry != null) {
      td.send(
          retry,
          again -> {
            if (!isDestroyed() && type(again).equals("error")) toast(sendError(again));
          });
      return;
    }
    toast(sendError(r));
  }

  private void submit(JSONObject request, boolean sending) {
    dismissPopup();
    if (sending && threadAnywhere() && !hadReply) {
      // Back to the conversation at once and send in the background: the new message is
      // appended in place, with no "Working…" screen and no rebuild flash.
      Previous prev;
      do prev = historyStack.pop();
      while (!(prev.thread && prev.id == chat));
      prev.restore();
      scroll.post(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight()));
      td.send(
          request,
          r -> {
            if (!isDestroyed() && type(r).equals("error")) failed(r);
          });
      return;
    }
    View current = list;
    current.setVisibility(View.GONE);
    TextView working = new TextView(this);
    working.setText("Working…");
    working.setTextColor(SKY);
    working.setGravity(Gravity.CENTER);
    setContentView(working);
    int token = page;
    td.send(
        request,
        r -> {
          if (token != page || isDestroyed()) return;
          setContentView(contentOf(scroll));
          current.setVisibility(View.VISIBLE);
          if (type(r).equals("error")) failed(r);
          else if (sending && threadBelow() && !hadReply) historyStack.pop().restore();
          else latest();
        });
  }

  private void actions(JSONObject m) {
    long id = m.optLong("id");
    JSONObject content = child(m, "content");
    popupStart();
    android.app.Dialog mine = popup;
    TextView quote = note(describe(m));
    quote.setMaxLines(2);
    quote.setEllipsize(TextUtils.TruncateAt.END);
    if (type(content).equals("messagePoll")) note("Open this poll on your phone");
    MediaItem media = MediaItem.from(m);
    if (media != null)
      iconTile(R.drawable.play_media, 0xff2b95e9, (media.spoiler ? "Reveal " : "Open ") + media.label, SKY, INK, () -> showMedia(media));
    String spoken = speechKey(content);
    if (!spoken.isEmpty() && child(child(content, spoken), "speech_recognition_result").length() == 0)
      iconTile(
          R.drawable.write,
          0xff9b6cf0,
          "To text",
          Color.WHITE,
          PANEL,
          () -> {
            dismissPopup();
            long target = chat;
            td.send(
                obj("recognizeSpeech", "chat_id", target, "message_id", id),
                r -> {
                  if (isDestroyed()) return;
                  if (type(r).equals("error")) toast(sendError(r));
                  else refreshRow(target, id, null);
                });
          });
    if (type(child(m, "sending_state")).endsWith("Failed"))
      iconTile(
          R.drawable.refresh,
          0xff34c38f,
          "Retry",
          SKY,
          INK,
          () ->
              submit(
                  obj("resendMessages", "chat_id", chat, "message_ids", new JSONArray().put(id))));
    call(
        obj("getMessageProperties", "chat_id", chat, "message_id", id),
        p -> {
          if (popup != mine) return;
          if (p.optBoolean("can_be_replied"))
            iconTile(
                R.drawable.reply, 0xff2b95e9, "Reply", Color.WHITE, PANEL,
                () -> {
                  replyId = id;
                  replyPreview = describe(m);
                  latest();
                });
          if (p.optBoolean("can_be_edited") && type(content).equals("messageText"))
            iconTile(R.drawable.write, 0xfff0932b, "Edit", Color.WHITE, PANEL, () -> compose(0, m, describe(m)));
          if (p.optBoolean("can_be_forwarded"))
            iconTile(
                R.drawable.forward, 0xff34c38f, "Forward", Color.WHITE, PANEL,
                () -> {
                  source = chat;
                  chats(
                      "",
                      false,
                      30,
                      to ->
                          call(
                              obj(
                                  "forwardMessages",
                                  "chat_id",
                                  to,
                                  "from_chat_id",
                                  source,
                                  "message_ids",
                                  new JSONArray().put(id)),
                              r -> {
                                toast("Forward requested");
                                returnToSource();
                              }));
                });
          if (p.optBoolean("can_be_pinned")) {
            boolean pinned = m.optBoolean("is_pinned");
            String action = pinned ? "Unpin message" : "Pin message";
            iconTile(
                R.drawable.pin, 0xff9b6cf0, action, Color.WHITE, PANEL,
                () ->
                    confirm(
                        action + " in " + title + "?",
                        action,
                        () ->
                            submit(
                                obj(
                                    pinned ? "unpinChatMessage" : "pinChatMessage",
                                    "chat_id",
                                    chat,
                                    "message_id",
                                    id,
                                    "disable_notification",
                                    true)),
                        () -> actions(m)));
          }
          if (Requests.canDelete(p, true)) deleteChoice(id, true);
          else if (Requests.canDelete(p, false)) deleteChoice(id, false);
        });
  }

  private void deleteChoice(long id, boolean all) {
    String label = "Delete";
    iconTile(
        R.drawable.trash,
        0xffe5484d,
        label,
        RED,
        0xff361e27,
        () ->
            confirm(
                label + " in " + title + "? This cannot be undone.",
                label,
                () -> submit(Requests.delete(chat, id, all)),
                this::latest));
  }

  private static final int STICKER_COLUMNS = 3, STICKER_PAGE = 18;

  /** Sticker picker: a tab strip (recent, favorites, packs) above a tap-to-send grid. */
  private void stickers(long reply) {
    screen("Stickers", this::latest);
    list.setPadding(dp(14), dp(46), dp(14), dp(40));
    // Pack selector like the folder selector: previous / current / next in one rounded row.
    LinearLayout selector = design.line(false);
    selector.setGravity(Gravity.CENTER);
    ImageButton prev = design.icon(R.drawable.back, "Previous pack", 30, 0xff2c2c31, null);
    ringed(prev);
    ImageButton next = design.icon(R.drawable.back, "Next pack", 30, 0xff2c2c31, null);
    ringed(next);
    next.setRotation(180);
    TextView current = new TextView(this);
    Ui.size(current, 13);
    current.setTextColor(Color.WHITE);
    current.setSingleLine(true);
    current.setEllipsize(TextUtils.TruncateAt.END);
    current.setGravity(Gravity.CENTER);
    GradientDrawable pill = new GradientDrawable();
    pill.setColor(0xff189af7);
    pill.setCornerRadius(dp(18));
    current.setBackground(pill);
    selector.addView(prev, dp(30), dp(30));
    selector.addView(current, new LinearLayout.LayoutParams(0, dp(34), 1));
    selector.addView(next, dp(30), dp(30));
    ((LinearLayout.LayoutParams) current.getLayoutParams()).setMargins(dp(5), 0, dp(5), 0);
    add(selector);
    LinearLayout grid = list; // rows are separate modules so each scales on its own
    int gridStart = list.getChildCount();
    int[] generation = {0, 0};
    List<String> names = new ArrayList<>();
    List<JSONObject> requests = new ArrayList<>();
    Runnable[] show = new Runnable[1];
    show[0] =
        () -> {
          if (names.isEmpty()) return;
          int mine = ++generation[0];
          current.setText(names.get(generation[1]));
          list.removeViews(gridStart, list.getChildCount() - gridStart);
          TextView status = new TextView(this);
          status.setText("Loading…");
          status.setTextColor(MUTED);
          status.setGravity(Gravity.CENTER);
          status.setPadding(0, dp(16), 0, dp(16));
          grid.addView(status);
          call(
              requests.get(generation[1]),
              r -> {
                if (mine != generation[0]) return;
                JSONArray found = r.optJSONArray("stickers");
                list.removeViews(gridStart, list.getChildCount() - gridStart);
                if (found == null || found.length() == 0) {
                  status.setText("No stickers here yet");
                  grid.addView(status);
                  return;
                }
                stickerGrid(reply, grid, found, 0);
              });
        };
    prev.setOnClickListener(
        v -> {
          if (names.isEmpty()) return;
          generation[1] = (generation[1] + names.size() - 1) % names.size();
          show[0].run();
        });
    next.setOnClickListener(
        v -> {
          if (names.isEmpty()) return;
          generation[1] = (generation[1] + 1) % names.size();
          show[0].run();
        });
    names.add("Recent");
    requests.add(obj("getRecentStickers", "is_attached", false));
    names.add("Favorites");
    requests.add(obj("getFavoriteStickers"));
    show[0].run();
    call(
        obj("getInstalledStickerSets", "sticker_type", obj("stickerTypeRegular")),
        r -> {
          JSONArray packs = r.optJSONArray("sets");
          for (int i = 0; packs != null && i < packs.length(); i++) {
            JSONObject pack = packs.optJSONObject(i);
            names.add(pack.optString("title"));
            requests.add(obj("getStickerSet", "set_id", pack.optString("id")));
          }
        });
  }

  private void stickerGrid(long reply, LinearLayout grid, JSONArray stickers, int start) {
    int end = Math.min(start + STICKER_PAGE, stickers.length());
    int cell =
        (getResources().getDisplayMetrics().widthPixels
                - dp(getResources().getConfiguration().isScreenRound() ? 26 : 16))
            / STICKER_COLUMNS;
    LinearLayout row = null;
    for (int i = start; i < end; i++) {
      if ((i - start) % STICKER_COLUMNS == 0) {
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        grid.addView(row);
      }
      JSONObject s = stickers.optJSONObject(i);
      FrameLayout holder = new FrameLayout(this);
      holder.setContentDescription(s.optString("emoji") + " sticker");
      holder.setFilterTouchesWhenObscured(true);
      holder.setOnClickListener(v -> send(reply, Requests.sticker(s)));
      row.addView(holder, new LinearLayout.LayoutParams(cell, cell));
      JSONObject file = child(child(s, "thumbnail"), "file");
      if (type(child(s, "format")).equals("stickerFormatWebp")) file = child(s, "sticker");
      if (file.has("id")) {
        ImageView view = new ImageView(this);
        view.setPadding(dp(3), dp(3), dp(3), dp(3));
        view.setClickable(false);
        holder.addView(view, new FrameLayout.LayoutParams(cell, cell));
        images.load(view, file, cell);
      } else {
        TextView emoji = new TextView(this);
        emoji.setText(s.optString("emoji"));
        Ui.size(emoji, 28);
        emoji.setGravity(Gravity.CENTER);
        holder.addView(emoji, new FrameLayout.LayoutParams(cell, cell));
      }
    }
    if (end < stickers.length()) {
      TextView more = button("More stickers", () -> {});
      list.removeView(more); // button() already attached it to the page; it belongs in the grid
      grid.addView(more, new LinearLayout.LayoutParams(-1, -2));
      more.setOnClickListener(
          v -> {
            grid.removeView(more);
            stickerGrid(reply, grid, stickers, end);
          });
    }
  }

  private void image(JSONObject file, int size, Runnable choose) {
    ImageView view = new ImageView(this);
    view.setContentDescription("Preview");
    view.setOnClickListener(v -> choose.run());
    list.addView(view, dp(size), dp(size));
    images.load(view, file, dp(size));
  }

  private Runnable audioStopped;
  private long playing;
  private WatchImages.Download fetching;

  /** A voice message plays where it is; a second tap stops it. */
  private void playInline(ViewGroup bubble, long message, JSONObject file) {
    boolean again = playing == message;
    stopAudio();
    ImageView button = bubble.findViewWithTag("voice-play");
    View wave = bubble.findViewWithTag("voice-wave");
    if (again || button == null || file == null) return;
    playing = message;
    button.setImageResource(R.drawable.stop);
    Runnable progress =
        new Runnable() {
          @Override
          public void run() {
            if (playing != message) return;
            try {
              if (player != null && player.isPlaying() && player.getDuration() > 0)
                design.progress(wave, player.getCurrentPosition() / (float) player.getDuration());
            } catch (IllegalStateException notReady) {
            }
            ui.postDelayed(this, 100);
          }
        };
    audioStopped =
        () -> {
          playing = 0;
          ui.removeCallbacks(progress);
          button.setImageResource(R.drawable.play_media);
          design.progress(wave, -1);
        };
    fetching =
        new WatchImages.Download(
            td,
            file,
            32,
            60000,
            path -> {
              fetching = null;
              if (playing != message) return;
              if (path == null) {
                stopAudio();
                toast("Couldn’t load the voice message");
                return;
              }
              Runnable ours = audioStopped;
              audioStopped = null; // play() stops whatever was on before
              play(path);
              audioStopped = ours;
              if (player == null) stopAudio();
              else {
                progress.run();
                td.send(obj("openMessageContent", "chat_id", chat, "message_id", message), r -> {});
              }
            });
    fetching.start(true);
  }

  private void listening(TextView tile, boolean playing) {
    tile.setText(playing ? "Stop" : "Play");
    tile.setCompoundDrawables(
        Tiles.badge(this, playing ? R.drawable.stop : R.drawable.play_media, 0xff2b95e9),
        null,
        null,
        null);
  }

  private void stopAudio() {
    if (fetching != null) {
      fetching.stop();
      fetching = null;
    }
    if (player != null) {
      player.release();
      player = null;
    }
    Runnable then = audioStopped;
    audioStopped = null;
    if (then != null) then.run();
  }

  private java.io.File reviewDraft;
  private final VoiceRecorder recorder = new VoiceRecorder();

  private void voice(long reply) {
    screen(reply != 0 ? "Voice reply" : "Voice note", this::latest);
    note("Up to 60 seconds. Review before sending.");
    iconTile(
        R.drawable.mic,
        0xffe5484d,
        "Record",
        SKY,
        INK,
        () -> {
          if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
              != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 10);
            return;
          }
          screen("Recording", this::latest);
          TextView time = label("0 s", 20, RED);
          try {
            recorder.start(getCacheDir());
            getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.CONFIRM);
          } catch (Exception e) {
            recorder.discard();
            toast("Microphone unavailable");
            latest();
            return;
          }
          int token = page;
          ui.post(
              new Runnable() {
                public void run() {
                  if (token != page || !recorder.recording()) return;
                  time.setText(recorder.elapsed() + " s");
                  if (recorder.elapsed() >= 60) reviewVoice(reply);
                  else ui.postDelayed(this, 250);
                }
              });
          iconTile(R.drawable.stop, 0xffe5484d, "Stop", SKY, INK, () -> reviewVoice(reply));
          iconTile(R.drawable.trash, 0xff6b6b73, "Discard", Color.WHITE, PANEL, this::onBackPressed);
        });
  }

  private void reviewVoice(long reply) {
    int duration;
    try {
      duration = recorder.stop();
    } catch (RuntimeException e) {
      toast("Recording too short");
      latest();
      return;
    }
    java.io.File file = recorder.draft();
    recorder.handedOff();
    replacePage = true;
    screen(title, this::latest);
    reviewDraft = file;
    note("Voice note • " + duration + " s");
    TextView[] listen = new TextView[1];
    listen[0] =
        iconTile(
            R.drawable.play_media,
            0xff2b95e9,
            "Play",
            Color.WHITE,
            PANEL,
            () -> {
              if (player != null) {
                stopAudio();
                return;
              }
              play(file.getAbsolutePath());
              if (player == null) return;
              listening(listen[0], true);
              audioStopped = () -> listening(listen[0], false);
            });
    iconTile(
        R.drawable.send,
        0xff189af7,
        "Send",
        SKY,
        INK,
        () -> {
          stopAudio();
          reviewDraft = null;
          send(reply, Requests.voice(file.getAbsolutePath(), duration));
        });
    iconTile(R.drawable.trash, 0xff6b6b73, "Discard", Color.WHITE, PANEL, this::onBackPressed);
  }

  private void play(String path) {
    if (!foreground) return;
    stopAudio();
    try {
      player = new MediaPlayer();
      player.setDataSource(path);
      player.setOnPreparedListener(MediaPlayer::start);
      player.setOnCompletionListener(p -> stopAudio());
      player.setOnErrorListener(
          (p, a, b) -> {
            stopAudio();
            toast("Playback failed");
            return true;
          });
      player.prepareAsync();
    } catch (Exception e) {
      stopAudio();
      toast("Cannot play voice note");
    }
  }
}
