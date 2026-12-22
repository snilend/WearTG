package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.PointF;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

public final class MainActivity extends WatchActivity {
  // The screens and features, each in its own file.
  final Reactions reactions = new Reactions(this);
  final Cache cache = new Cache(this);
  final Attachments attachments = new Attachments(this);
  final Composer composer = new Composer(this);
  final Voice voice = new Voice(this);
  final Profile profile = new Profile(this);
  final ChatList chatList = new ChatList(this);
  final Conversation conversation = new Conversation(this);
  final Account account = new Account(this);

  static final int SKY = 0xff50b6ff,
      INK = 0xff0a3f6b,
      PANEL = 0xff202024,
      MUTED = 0xffabbdcb,
      MINT = 0xff9aefcc,
      RED = 0xffff9d9d;
  WatchScroll scroll;
  LinearLayout list;
  Telegram td;
  final Consumer<JSONObject> events = this::update;
  Vault vault;
  Runnable back, refresh;
  int page;
  long chat;
  String title;
  long selfId;
  boolean premium;
  boolean ready, foreground;
  final Handler ui = new Handler(Looper.getMainLooper());
  final Runnable changed =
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
    if (ready) {
      online(true);
      if (chat == 0) ui.post(changed); // the list may have missed updates while away
    }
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
        if (td.auth != null) account.authorize();
      } catch (LinkageError e) {
        note("TDLib unavailable for this watch.");
      }
    }
  }

  @Override
  protected void onPause() {
    foreground = false;
    if (ready) online(false);
    Updates.visible = false;
    if (overlay instanceof WatchPlayer) ((WatchPlayer) overlay).pausePlayback();
    if (voice.recorder.recording()) {
      voice.recorder.discard();
      onBackPressed();
    }
    voice.stopAudio();
    super.onPause();
  }

  /** Tells Telegram the app is in use, so it keeps every chat up to date without delay. */
  void online(boolean value) {
    if (td != null)
      td.send(
          obj("setOption", "name", "online", "value", obj("optionValueBoolean", "value", value)),
          r -> {});
  }

  @Override
  protected void onStop() {
    if (ready) cache.tidyStorage();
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

  WatchImages images;
  ChatUI design;
  View overlay;
  boolean liveThread, replacePage;
  int nextPage;
  final Deque<Previous> historyStack = new ArrayDeque<>();

  final class Previous {
    final WatchScroll container = scroll;
    final LinearLayout content = list;
    final int token = page;
    final Runnable fallback = back, update = refresh;
    final Runnable chatState = conversation.capture();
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
      chatState.run();
      list.setVisibility(View.VISIBLE);
      setContentView(contentOf(scroll));
      scroll.scrollTo(0, y);
      scroll.post(() -> container.scrollTo(0, y));
      transition(scroll, -1);
      if (thread) conversation.flushPending();
      // The list underneath is as it was left: read and reply state has moved on since.
      if (id == 0) ui.post(changed);
    }
  }

  void transition(View v, int direction) {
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

  void closeViewer() {
    View old = overlay;
    overlay = null;
    if (old != null) scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    if (old instanceof WatchPlayer) ((WatchPlayer) old).dispose();
    if (old instanceof WatchPhoto) ((WatchPhoto) old).dispose();
    if (old != null && old.getParent() instanceof ViewGroup)
      ((ViewGroup) old.getParent()).removeView(old);
  }

  void showPhotoFile(JSONObject file) {
    closeViewer();
    voice.stopAudio();
    overlay = new WatchPhoto(this, td, file, this::closeViewer);
    overlay.setClickable(true);
    scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    addContentView(overlay, new ViewGroup.LayoutParams(-1, -1));
    transition(overlay, 1);
  }

  void showMedia(MediaItem item) {
    closeViewer();
    voice.stopAudio();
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
    if (voice.recorder.recording()) voice.recorder.discard();
    voice.stopAudio();
    if (voice.reviewDraft != null) {
      voice.reviewDraft.delete();
      voice.reviewDraft = null;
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

  int dp(int v) {
    return Ui.px(this, v);
  }

  void screen(String heading, Runnable parent) {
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
    voice.recorder.discard();
    voice.stopAudio();
    attachments.stopLocating();
    back = parent;
    refresh = null;
    scroll = new WatchScroll(this);
    // Menus and grids never shrink rows into unreadable dots: a row appears once it fits at a
    // readable size, and there is room to scroll the last ones up to where they do.
    scroll.setFloor(.62f);
    scroll.setPadding(0, 0, 0, dp(48));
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
  FrameLayout band(String label, View mark, int action, String actionName, Runnable run, boolean avatar, boolean plain) {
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

  ImageButton backMark() {
    ImageButton b = design.icon(R.drawable.back_mark, "Back", 24, 0, this::onBackPressed);
    b.setBackground(null);
    b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
    b.setPadding(dp(5), dp(5), dp(5), dp(5));
    return b;
  }

  /** Chat-list chrome: menu, curved clock band and search all on one orbit inside the bezel. */
  void homeChrome(Runnable search, View strip) {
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
    ImageButton menuButton = design.icon(R.drawable.more, "Menu", 30, 0xff3a3a40, account::menu);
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
  View shade(boolean top) {
    View v = new View(this);
    v.setBackground(
        new GradientDrawable(
            top ? GradientDrawable.Orientation.TOP_BOTTOM : GradientDrawable.Orientation.BOTTOM_TOP,
            new int[] {0xcc000000, 0x00000000}));
    return v;
  }

  /** A bezel button that stays visible over list rows: lighter fill and a black ring. */
  void ringed(ImageButton b) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(0xff3a3a40);
    g.setStroke(dp(2), 0xff000000);
    b.setBackground(g);
    b.setPadding(dp(6), dp(6), dp(6), dp(6));
  }

  android.app.Dialog popup;
  WatchScroll mainScroll;
  LinearLayout mainList;
  Runnable mainBack, mainRefresh;

  /** Context menus open over the page as a rounded sheet instead of replacing the screen. */
  void popupStart() {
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
  void leavePopup(android.content.DialogInterface x) {
    if (popup != x) return;
    popup = null;
    Tiles.compact = false;
    scroll = mainScroll;
    list = mainList;
    back = mainBack;
    refresh = mainRefresh;
  }

  void dismissPopup() {
    android.app.Dialog d = popup;
    if (d == null) return;
    leavePopup(d);
    d.dismiss();
  }

  static View contentOf(View scroll) {
    Object parent = scroll.getParent();
    return parent instanceof View && "wt-root".equals(((View) parent).getTag())
        ? (View) parent
        : scroll;
  }

  void add(View v) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    list.addView(v, lp);
  }

  TextView label(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    Ui.size(t, size);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER);
    t.setPadding(dp(6), dp(5), dp(6), dp(5));
    add(t);
    return t;
  }

  TextView note(String s) {
    return label(s, 13, MUTED);
  }

  TextView tile(String s, int color, int bg, Runnable action) {
    return Tiles.tile(this, list, s, color, bg, action);
  }

  TextView toggle(String s, boolean on, Consumer<Boolean> change) {
    return Tiles.toggle(this, list, s, on, change);
  }

  TextView button(String s, Runnable action) {
    return tile(s, Color.WHITE, PANEL, action);
  }

  /** A menu row with a round coloured icon badge, like the settings rows. */
  TextView iconTile(int icon, int color, String s, int ink, int bg, Runnable action) {
    TextView t = tile(s, ink, bg, action);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setCompoundDrawablePadding(dp(10));
    t.setCompoundDrawables(Tiles.badge(this, icon, color), null, null, null);
    return t;
  }

  void primary(String s, Runnable action) {
    tile(s, SKY, INK, action);
  }

  void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }

  void confirm(String question, String yes, Runnable action, Runnable cancel) {
    screen("Confirm", cancel);
    note(question);
    button("Cancel", this::onBackPressed);
    tile(yes, RED, 0xff402028, action);
  }

  /** Rounded text field shared by every input screen. */
  EditText inputField(String hint, CharSequence value, int kind, boolean sending) {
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

  ImageButton round(int icon, String description, int background, Runnable action) {
    ImageButton b = design.icon(icon, description, 46, background, action);
    b.setPadding(dp(12), dp(12), dp(12), dp(12));
    return b;
  }

  TextView submitOnEnter(EditText field, Runnable go) {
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
  void searchForm(Consumer<String> done, Runnable cancel) {
    searchForm("Search chats", done, cancel);
  }

  void searchForm(String hint, Consumer<String> done, Runnable cancel) {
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
    ImageButton lens = design.icon(R.drawable.search, "Search", 56, 0xff189af7, go);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(0xff189af7);
    lens.setBackground(g);
    lens.setPadding(dp(14), dp(14), dp(14), dp(14));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
    lp.gravity = Gravity.CENTER_HORIZONTAL;
    lp.topMargin = dp(6);
    list.addView(lens, lp);
    submitOnEnter(field, go);
  }

  void form(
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

  void call(JSONObject q, Consumer<JSONObject> ok) {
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
              button("Start over", account::reset);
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

  void update(JSONObject event) {
    if (isDestroyed() || isFinishing()) return;
    String kind = type(event);
    if (kind.equals("updateAuthorizationState")) {
      account.authorize();
      return;
    }
    if (!ready) return;
    if (kind.equals("updateFile")) {
      if (child(child(event, "file"), "local").optBoolean("is_downloading_completed")) cache.tidyLater();
      return;
    }
    if (kind.equals("updateUserStatus")) {
      if (conversation.statusDot != null && conversation.peer != 0 && event.optLong("user_id") == conversation.peer) conversation.presence(child(event, "status"));
      return;
    }
    if (kind.equals("updateChatAction")) {
      if (conversation.headerBand != null && event.optLong("chat_id") == chat) conversation.typing(event);
      return;
    }
    if (kind.equals("updateChatFolders")) {
      chatList.refreshFolderBar();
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
      if (event.optLong("chat_id") == chat) conversation.readUpTo(event.optLong("last_read_outbox_message_id"));
      return;
    }
    // A transcription arrives as a content change of one message.
    if (kind.equals("updateMessageContent") && event.optLong("chat_id") == chat
        && conversation.rows.containsKey(event.optLong("message_id"))) {
      reactions.refreshRow(chat, event.optLong("message_id"), null);
      return;
    }
    if (kind.equals("updateMessageInteractionInfo")) {
      if (event.optLong("chat_id") == chat && conversation.rows.containsKey(event.optLong("message_id")))
        reactions.refreshRow(chat, event.optLong("message_id"), null);
      return;
    }
    if (chat != 0 && conversation.applyInPlace(kind, event)) return;
    // An open conversation is updated in place; rebuilding it on read/last-message updates made the
    // whole screen flash right after opening a chat (which itself triggers those updates).
    if (chat != 0 && liveThread
        && kind.matches(
            "update(ChatLastMessage|ChatReadInbox|ChatPosition|ChatDraftMessage|ChatUnreadMentionCount"
                + "|ChatIsMarkedAsUnread|ChatNotificationSettings)")) return;
    if (kind.matches(
        "update(NewMessage|MessageSendSucceeded|MessageSendFailed|DeleteMessages|MessageContent|ChatLastMessage|ChatReadInbox|ChatTitle|ChatPhoto"
            + "|ChatPosition|ChatDraftMessage|ChatUnreadMentionCount|ChatIsMarkedAsUnread|ChatNotificationSettings)")) {
      long id = event.optLong("chat_id", child(event, "message").optLong("chat_id"));
      if ((chat == 0 || chat == id) && refresh != null) {
        ui.removeCallbacks(changed);
        ui.postDelayed(changed, 450);
      }
    }
  }

  /** True when the open conversation is somewhere below the current page (menus, stickers). */
  boolean threadAnywhere() {
    for (Previous p : historyStack) if (p.thread && p.id == chat) return true;
    return false;
  }

  boolean threadBelow() {
    return !historyStack.isEmpty()
        && historyStack.peek().thread
        && historyStack.peek().id == chat;
  }
  long replyId;
  String replyPreview = "";

  String describe(JSONObject message) {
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

  long source;

  void returnToSource() {
    latest();
  }

  void open(long id, String name) {
    screen(null, chatList::home);
    chat = id;
    title = id == selfId && selfId != 0 ? "Saved Messages" : name;
    replyId = 0;
    td.send(obj("openChat", "chat_id", chat), r -> {});
    conversation.openedNow = true;
    conversation.renderHistory(0, "");
  }

  void latest() {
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
      chatList.home();
      return;
    }
    replacePage = true;
    history(0, "");
  }

  void history(long before, String query) {
    screen(null, this::latest);
    conversation.renderHistory(before, query);
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (request == Attachments.MEDIA_PERMISSION) attachments.fileBrowser();
    // Only redraw once granted, so a refusal does not ask again by itself.
    if (request == Attachments.LOCATION_PERMISSION && attachments.locationAllowed()) {
      replacePage = true;
      attachments.shareLocation();
    }
  }

  boolean hadReply;

  void send(long reply, JSONObject content) {
    send(reply, content, null);
  }

  /** {@code instead}, when given, is sent once if the server rejects {@code content}. */
  void send(long reply, JSONObject content, JSONObject instead) {
    hadReply = replyId != 0 || reply != 0;
    replyId = 0;
    getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    submit(
        Requests.send(chat, reply, content),
        true,
        instead == null ? null : Requests.send(chat, reply, instead));
  }

  void submit(JSONObject request) {
    submit(request, false);
  }

  /** Telegram's own reason when it is a short code (PREMIUM_ACCOUNT_REQUIRED…), else the number. */
  static String sendError(JSONObject r) {
    String why = r.optString("message");
    if (why.matches("[A-Z_0-9]{2,45}"))
      return "Not sent: " + why.replace('_', ' ').toLowerCase(Locale.ROOT);
    String text = why.length() > 70 ? why.substring(0, 70) : why;
    return text.isEmpty()
        ? "Check chat before retrying • " + r.optInt("code")
        : text + " • " + r.optInt("code");
  }

  /** Typed media that the server rejects is retried once as a plain document. */
  void failed(JSONObject r, JSONObject retry) {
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

  void submit(JSONObject request, boolean sending) {
    submit(request, sending, null);
  }

  void submit(JSONObject request, boolean sending, JSONObject retry) {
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
            if (!isDestroyed() && type(r).equals("error")) failed(r, retry);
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
          if (isDestroyed()) return;
          if (token != page) {
            // Left the page meanwhile: a failure must still be heard about.
            if (type(r).equals("error")) failed(r, retry);
            return;
          }
          setContentView(contentOf(scroll));
          current.setVisibility(View.VISIBLE);
          if (type(r).equals("error")) failed(r, retry);
          else if (sending && threadBelow() && !hadReply) historyStack.pop().restore();
          else latest();
        });
  }
}
