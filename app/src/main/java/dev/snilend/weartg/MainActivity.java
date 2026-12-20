package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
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
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
    vault = new Vault(this);
    Updates.schedule(this, false);
    screen("WearTG", null);
  }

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
      setContentView(scroll);
      scroll.scrollTo(0, y);
      scroll.post(() -> container.scrollTo(0, y));
      transition(scroll, -1);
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
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private void screen(String heading, Runnable parent) {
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
    int inset = getResources().getConfiguration().isScreenRound() ? 13 : 8;
    list.setPadding(dp(inset), dp(inset + 6), dp(inset), dp(40));
    scroll.addView(list);
    setContentView(scroll);
    if (animate && parent != null) transition(scroll, 1);
    if (heading == null) return;
    if (parent != null && design != null) {
      LinearLayout bar = design.line(false);
      bar.setPadding(dp(9), 0, dp(9), 0);
      bar.addView(
          design.icon(R.drawable.back, "Back", 32, ChatUI.DARK, this::onBackPressed),
          dp(32),
          dp(32));
      design.gap(bar, 6);
      TextView header = design.text(heading, 16, Color.WHITE, true);
      header.setOnClickListener(v -> onBackPressed());
      bar.addView(header, design.stretch());
      add(bar);
    } else {
      TextView header = label(heading, 18, SKY);
      header.setTypeface(Typeface.DEFAULT_BOLD);
      header.setMaxLines(2);
      header.setEllipsize(TextUtils.TruncateAt.END);
      if (parent != null) header.setOnClickListener(v -> onBackPressed());
    }
  }

  private void add(View v) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    list.addView(v, lp);
  }

  private TextView label(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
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
    TextView t = label(s, 15, color);
    t.setMinHeight(dp(48));
    t.setPadding(dp(12), dp(9), dp(12), dp(9));
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(bg);
    shape.setCornerRadius(dp(21));
    t.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447adaff), shape, null));
    t.setOnClickListener(v -> action.run());
    t.setFilterTouchesWhenObscured(true);
    return t;
  }

  private TextView button(String s, Runnable action) {
    return tile(s, Color.WHITE, PANEL, action);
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

  private void form(
      String heading,
      String hint,
      String value,
      int kind,
      String submit,
      Consumer<String> done,
      Runnable cancel) {
    screen(heading, cancel);
    EditText field = new EditText(this);
    field.setHint(hint);
    field.setTextColor(Color.WHITE);
    field.setHintTextColor(MUTED);
    field.setTextSize(15);
    field.setGravity(Gravity.CENTER);
    field.setInputType(kind);
    field.setSaveEnabled(false);
    field.setMinHeight(dp(48));
    field.setFilterTouchesWhenObscured(true);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    field.setText(value);
    field.setSelection(value.length());
    add(field);
    primary(
        submit,
        () -> {
          String input = field.getText().toString();
          if (input.trim().isEmpty()) {
            toast("Enter a value");
            return;
          }
          getSystemService(InputMethodManager.class)
              .hideSoftInputFromWindow(field.getWindowToken(), 0);
          done.accept(input);
        });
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
    if (kind.equals("updateMessageSendSucceeded")) {
      JSONObject body = child(child(event, "message"), "content");
      if (type(body).equals("messageVoiceNote")) {
        String path = child(child(child(body, "voice_note"), "voice"), "local").optString("path");
        java.io.File file = new java.io.File(path);
        if (getCacheDir().equals(file.getParentFile()) && file.getName().startsWith("voice-"))
          file.delete();
      }
    }
    if (kind.equals("updateMessageSendFailed")) toast("Message failed to send");
    if (kind.matches(
        "update(NewMessage|MessageSendSucceeded|MessageSendFailed|DeleteMessages|MessageContent|ChatLastMessage|ChatReadInbox|ChatTitle|ChatPhoto)")) {
      long id = event.optLong("chat_id", child(event, "message").optLong("chat_id"));
      if ((chat == 0 || chat == id) && refresh != null) {
        ui.removeCallbacks(changed);
        ui.postDelayed(changed, 450);
      }
    }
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
    String root = getNoBackupFilesDir().getAbsolutePath();
    call(
        obj(
            "setTdlibParameters",
            "api_id",
            c.optInt("api_id"),
            "api_hash",
            c.optString("api_hash"),
            "database_encryption_key",
            c.optString("database_encryption_key"),
            "database_directory",
            root + "/td",
            "files_directory",
            root + "/media",
            "use_file_database",
            true,
            "use_chat_info_database",
            true,
            "use_message_database",
            true,
            "system_language_code",
            Locale.getDefault().getLanguage(),
            "device_model",
            "WearTG • " + Build.MODEL,
            "system_version",
            Build.VERSION.RELEASE,
            "application_version",
            Updates.installed(this).versionName),
        r -> {});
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
    list.setPadding(dp(9), dp(18), dp(9), dp(38));
    Runnable search =
        () -> form("Search", "Name", "", 1, "Search", s -> chats(s, false, 30, forward), reload);
    String heading =
        forward != null ? "Forward" : archive ? "Archive" : query.isEmpty() ? "Chats" : query;
    add(
        design.top(
            heading, parent == null, parent == null ? this::menu : this::onBackPressed, search));
    TextView status = note("Loading…");
    JSONObject request =
        query.isEmpty()
            ? obj(
                "getChats",
                "chat_list",
                obj(archive ? "chatListArchive" : "chatListMain"),
                "limit",
                limit)
            : obj("searchChats", "query", query, "limit", limit);
    call(
        request,
        r -> {
          JSONArray ids = r.optJSONArray("chat_ids");
          if (ids == null || ids.length() == 0) status.setText("No chats found");
          else status.setVisibility(View.GONE);
          for (int i = 0; ids != null && i < ids.length(); i++) {
            long id = ids.optLong(i);
            LinearLayout row = design.line(false);
            row.setMinimumHeight(dp(53));
            row.setBackground(design.shape(ChatUI.DARK, 26));
            add(row);
            ChatUI style = design;
            td.send(
                obj("getChat", "chat_id", id),
                c -> {
                  if (isDestroyed() || !ready || design != style) return;
                  if (type(c).equals("error")) {
                    row.setVisibility(View.GONE);
                    return;
                  }
                  String name = c.optString("title");
                  style.bindChat(
                      row,
                      c,
                      describe(child(c, "last_message")),
                      () -> {
                        if (forward == null) open(id, name);
                        else
                          confirm(
                              "Forward to " + name + "?",
                              "Forward",
                              () -> forward.accept(id),
                              reload);
                      });
                });
          }
          if (ids != null && ids.length() >= limit)
            button("Show more", () -> chats(query, archive, limit + 30, forward));
          button("Refresh", reload);
        });
    refresh =
        () -> {
          if (scroll.getScrollY() == 0) reload.run();
        };
  }

  private void saved() {
    call(
        obj("getMe"),
        me ->
            call(
                obj("createPrivateChat", "user_id", me.optLong("id")),
                c -> open(c.optLong("id"), "Saved Messages")));
  }

  private void poll(JSONObject message) {
    JSONObject poll = child(child(message, "content"), "poll");
    JSONArray answers = poll.optJSONArray("options");
    screen("Poll", () -> actions(message));
    note(child(poll, "question").optString("text"));
    note(
        (poll.optBoolean("is_anonymous") ? "Anonymous" : "Public vote")
            + " • "
            + poll.optInt("total_voter_count")
            + " votes");
    if (answers == null) return;
    Set<Integer> selected = new TreeSet<>();
    boolean multiple = poll.optBoolean("allows_multiple_answers");
    boolean closed = poll.optBoolean("is_closed");
    List<TextView> rows = new ArrayList<>();
    for (int i = 0; i < answers.length(); i++) {
      int index = i;
      JSONObject option = answers.optJSONObject(i);
      if (option.optBoolean("is_chosen")) selected.add(i);
      String text = child(option, "text").optString("text");
      if (poll.optBoolean("can_see_results"))
        text += " • " + option.optInt("vote_percentage") + "%";
      TextView row =
          button(
              text,
              () -> {
                if (closed) return;
                if (!multiple) selected.clear();
                if (!selected.add(index)) selected.remove(index);
                for (int j = 0; j < rows.size(); j++)
                  rows.get(j).setTextColor(selected.contains(j) ? MINT : Color.WHITE);
              });
      rows.add(row);
      if (selected.contains(i)) row.setTextColor(MINT);
    }
    if (closed) note("Voting closed");
    else
      primary(
          "Submit vote",
          () -> {
            if (selected.isEmpty()) {
              toast("Select an option");
              return;
            }
            submit(
                obj(
                    "setPollAnswer",
                    "chat_id",
                    chat,
                    "message_id",
                    message.optLong("id"),
                    "option_ids",
                    new JSONArray(selected)));
          });
  }

  private Map<String, JSONObject> reactions(JSONObject m) {
    Map<String, JSONObject> items = new LinkedHashMap<>();
    JSONArray reactions =
        child(child(m, "interaction_info"), "reactions").optJSONArray("reactions");
    for (int i = 0; reactions != null && i < reactions.length(); i++) {
      JSONObject item = reactions.optJSONObject(i);
      String emoji = child(item, "type").optString("emoji");
      if (!emoji.isEmpty()) items.put(emoji, item);
    }
    return items;
  }

  private void react(JSONObject m) {
    screen("Reactions", () -> actions(m));
    Map<String, JSONObject> items = reactions(m);
    for (String emoji : new String[] {"👍", "❤", "🔥", "😁", "👏", "😢"})
      items.putIfAbsent(emoji, new JSONObject());
    for (Map.Entry<String, JSONObject> entry : items.entrySet()) {
      String emoji = entry.getKey();
      boolean chosen = entry.getValue().optBoolean("is_chosen");
      button(
          (chosen ? "Remove " : "") + emoji,
          () ->
              call(
                  obj(
                      chosen ? "removeMessageReaction" : "addMessageReaction",
                      "chat_id",
                      chat,
                      "message_id",
                      m.optLong("id"),
                      "reaction_type",
                      obj("reactionTypeEmoji", "emoji", emoji),
                      "update_recent_reactions",
                      true),
                  r -> latest()));
    }
  }

  private void updates() {
    startActivity(new Intent(this, UpdateActivity.class));
  }

  private void menu() {
    screen("Menu", this::home);
    button("Saved Messages", this::saved);
    button("Archive", () -> chats("", true, 30, null));
    button("Updates", this::updates);
    button(
        "Clear media",
        () ->
            confirm(
                "Remove cached media from this watch?",
                "Clear cache",
                () ->
                    call(
                        obj(
                            "optimizeStorage",
                            "size",
                            0,
                            "ttl",
                            0,
                            "count",
                            0,
                            "immunity_delay",
                            0),
                        r -> {
                          toast("Cache cleared");
                          onBackPressed();
                        }),
                this::menu));
    button(
        "Sign out",
        () ->
            confirm(
                "End this Telegram session?",
                "Sign out",
                () -> call(obj("logOut"), r -> {}),
                this::menu));
    note("WearTG " + Updates.installed(this).versionName + " • Unofficial client");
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
      case "messageDocument":
        return child(c, "document").optString("file_name");
      case "messagePoll":
        return child(child(c, "poll"), "question").optString("text");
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
    title = name;
    td.send(obj("openChat", "chat_id", chat), r -> {});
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

  private boolean atBottom() {
    return list.getHeight() - scroll.getHeight() - scroll.getScrollY() < dp(24);
  }

  private void renderHistory(long before, String query) {
    boolean live = before == 0 && query.isEmpty();
    liveThread = live;
    list.setPadding(dp(12), dp(20), dp(12), dp(22));
    LinearLayout header = design.line(false);
    header.setPadding(dp(12), 0, dp(12), 0);
    header.addView(
        design.icon(R.drawable.back, "Back", 32, PANEL, this::onBackPressed), dp(32), dp(32));
    TextView h = design.text(title, 14, Color.WHITE, true);
    h.setGravity(Gravity.CENTER);
    h.setOnClickListener(v -> options());
    header.addView(h, design.stretch());
    FrameLayout head = new FrameLayout(this);
    head.addView(design.avatar(title, chat, null, 32), dp(32), dp(32));
    head.setOnClickListener(v -> options());
    head.setContentDescription("Chat options");
    header.addView(head, dp(32), dp(32));
    add(header);
    long target = chat;
    ChatUI style = design;
    String name = title;
    td.send(
        obj("getChat", "chat_id", target),
        info -> {
          if (isDestroyed() || !ready || style != design) return;
          head.removeAllViews();
          head.addView(style.avatar(name, target, info.optJSONObject("photo"), 32), dp(32), dp(32));
        });
    TextView status = note("Loading…");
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
            25,
            "offset",
            0,
            "only_local",
            false),
        result -> {
          JSONArray messages = result.optJSONArray("messages");
          int count = messages == null ? 0 : messages.length();
          if (count == 0) status.setText("No messages");
          else status.setVisibility(View.GONE);
          for (int i = count - 1; i >= 0; i--) {
            JSONObject m = messages.optJSONObject(i);
            if (m != null && m.optLong("id") != before) add(messageRow(m));
          }
          if (live) {
            LinearLayout composer =
                design.composer(this::attachments, () -> compose(0, null, ""), this::voice);
            composer.setPadding(dp(9), dp(3), dp(9), 0);
            add(composer);
          } else button("Latest", this::latest);
          WatchScroll current = scroll;
          current
              .getViewTreeObserver()
              .addOnPreDrawListener(
                  new ViewTreeObserver.OnPreDrawListener() {
                    public boolean onPreDraw() {
                      current.getViewTreeObserver().removeOnPreDrawListener(this);
                      current.scrollTo(0, current.getChildAt(0).getHeight());
                      if (live && count > 0 && current == scroll) {
                        HistoryLoader loader =
                            new HistoryLoader(
                                h,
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
        });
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
    final TextView heading;
    final String name = title;
    final int firstRow;
    long cursor;
    boolean loading;

    HistoryLoader(TextView heading, int firstRow, long cursor) {
      this.firstRow = firstRow;
      this.heading = heading;
      this.cursor = cursor;
    }

    void load() {
      if (loading || cursor == 0 || scroll != owner || isDestroyed() || !ready) return;
      loading = true;
      heading.setOnClickListener(v -> options());
      heading.setText("Loading…");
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
              25,
              "only_local",
              false),
          result -> {
            heading.setText(name);
            loading = false;
            if (scroll != owner || isDestroyed() || !ready) return;
            if (type(result).equals("error")) {
              heading.setText("Retry");
              heading.setOnClickListener(v -> load());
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

  private void attachments() {
    screen("Message", this::latest);
    primary("Stickers", () -> stickers(0));
    button("Voice note", this::voice);
    button("Quick replies", this::quickReplies);
    button("Chat options", this::options);
  }

  private void quickReplies() {
    screen("Quick replies", this::options);
    for (String s : new String[] {"On my way", "Yes", "Thanks!", "Can I call later?", "👍"})
      button(s, () -> compose(0, null, s));
  }

  private View messageRow(JSONObject m) {
    boolean out = m.optBoolean("is_outgoing");
    JSONObject content = child(m, "content"), sender = child(m, "sender_id");
    MediaItem media = MediaItem.from(m);
    String state = type(child(m, "sending_state"));
    String time =
        design.time(m.optLong("date"))
            + (state.endsWith("Failed") ? " · failed" : state.isEmpty() ? "" : " · sending");
    LinearLayout wrap = design.line(false);
    wrap.setGravity((out ? Gravity.END : Gravity.START) | Gravity.BOTTOM);
    LinearLayout bubble = design.bubble(out);
    if (!out && sender.has("user_id")) {
      long uid = sender.optLong("user_id");
      ChatUI style = design;
      FrameLayout face = new FrameLayout(this);
      wrap.addView(face, dp(23), dp(23));
      design.gap(wrap, 4);
      TextView author = design.text("…", 11, ChatUI.ACCENT, true);
      bubble.addView(author, -1, -2);
      td.send(
          obj("getUser", "user_id", uid),
          u -> {
            if (isDestroyed() || design != style || !ready) return;
            String s = u.optString("first_name");
            if (s.isEmpty()) s = u.optString("last_name", "Telegram");
            author.setText(s);
            face.addView(
                style.avatar(s, uid, u.optJSONObject("profile_photo"), 23), dp(23), dp(23));
          });
    } else if (!out) {
      TextView channel = design.text(title, 11, ChatUI.ACCENT, true);
      bubble.addView(channel, -1, -2);
    }
    String body = media == null ? describe(m) : child(content, "caption").optString("text");
    if (media != null) design.preview(bubble, media, () -> showMedia(media));
    boolean sticker = type(content).equals("messageSticker");
    if (sticker) {
      JSONObject s = child(content, "sticker");
      JSONObject f =
          type(child(s, "format")).equals("stickerFormatWebp")
              ? s.optJSONObject("sticker")
              : child(s, "thumbnail").optJSONObject("file");
      if (MediaItem.valid(f)) {
        ImageView art = new ImageView(this);
        bubble.addView(art, dp(80), dp(80));
        images.load(art, f, dp(80));
        body = "";
      }
    }
    if (!body.isEmpty()) {
      TextView text = design.text(body, 15, Color.WHITE, false);
      text.setSingleLine(false);
      text.setMaxLines(12);
      text.setMaxWidth(dp(out ? 132 : 115));
      text.setPadding(0, dp(2), 0, dp(2));
      bubble.addView(text, -2, -2);
    }
    StringBuilder counts = new StringBuilder();
    reactions(m)
        .forEach((emoji, r) -> counts.append(emoji).append(r.optInt("total_count")).append(" "));
    TextView clock = design.text(counts + time, 10, out ? 0xffd5ecff : ChatUI.GRAY, false);
    clock.setGravity(Gravity.END);
    bubble.addView(clock, -1, -2);
    bubble.setOnClickListener(
        v -> {
          if (media != null) showMedia(media);
          else actions(m);
        });
    bubble.setOnLongClickListener(
        v -> {
          actions(m);
          return true;
        });
    int width = media != null ? dp(out ? 146 : 138) : ViewGroup.LayoutParams.WRAP_CONTENT;
    wrap.addView(bubble, new LinearLayout.LayoutParams(width, -2));
    return wrap;
  }

  private void options() {
    screen(title, this::latest);
    button(
        "Search messages",
        () -> form("Search", "Words", "", 1, "Find", q -> history(0, q), this::options));
    button("Voice note", this::voice);
    button(
        "Pinned message", () -> call(obj("getChatPinnedMessage", "chat_id", chat), this::actions));
    button("Quick replies", this::quickReplies);
    button(
        "Mark as read",
        () ->
            call(
                obj("getChat", "chat_id", chat),
                c -> {
                  long last = child(c, "last_message").optLong("id");
                  if (last != 0)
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
                }));
    call(
        obj("getChat", "chat_id", chat),
        c -> {
          JSONObject settings = child(c, "notification_settings");
          boolean muted = settings.optInt("mute_for") > 0;
          button(
              muted ? "Unmute" : "Mute for 1 hour",
              () -> {
                try {
                  settings.put("use_default_mute_for", false).put("mute_for", muted ? 0 : 3600);
                  settings.remove("@extra");
                  call(
                      obj(
                          "setChatNotificationSettings",
                          "chat_id",
                          chat,
                          "notification_settings",
                          settings),
                      r -> latest());
                } catch (JSONException ignored) {
                  toast("Unable to change mute");
                }
              });
          JSONArray positions = c.optJSONArray("positions");
          for (int i = 0; positions != null && i < positions.length(); i++) {
            JSONObject pos = positions.optJSONObject(i);
            JSONObject where = child(pos, "list");
            if (!type(where).matches("chatList(Main|Archive)")) continue;
            boolean pinned = pos.optBoolean("is_pinned");
            button(
                pinned ? "Unpin chat" : "Pin chat",
                () ->
                    call(
                        obj(
                            "toggleChatIsPinned",
                            "chat_id",
                            chat,
                            "chat_list",
                            where,
                            "is_pinned",
                            !pinned),
                        r -> latest()));
            break;
          }
        });
  }

  private void compose(long reply, JSONObject edit, String draft) {
    form(
        edit != null ? "Edit" : reply != 0 ? "Reply" : title,
        "Message",
        draft,
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        edit != null ? "Save" : "Send",
        s -> {
          JSONObject text =
              obj(
                  "inputMessageText",
                  "text",
                  obj("formattedText", "text", s, "entities", new JSONArray()));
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
        },
        this::latest);
    if (edit == null) button("Stickers", () -> stickers(reply));
  }

  private void send(long reply, JSONObject content) {
    submit(Requests.send(chat, reply, content));
  }

  private void submit(JSONObject request) {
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
          setContentView(scroll);
          current.setVisibility(View.VISIBLE);
          if (type(r).equals("error")) toast("Check chat before retrying • " + r.optInt("code"));
          else latest();
        });
  }

  private void actions(JSONObject m) {
    long id = m.optLong("id");
    JSONObject content = child(m, "content");
    screen(title, this::latest);
    note(describe(m));
    if (type(content).equals("messagePoll")) button("View poll", () -> poll(m));
    MediaItem media = MediaItem.from(m);
    if (media != null)
      primary((media.spoiler ? "Reveal " : "Open ") + media.label, () -> showMedia(media));
    call(
        obj("getMessageProperties", "chat_id", chat, "message_id", id),
        p -> {
          if (p.optBoolean("can_be_replied")) button("Reply", () -> compose(id, null, ""));
          if (p.optBoolean("can_be_edited") && type(content).equals("messageText"))
            button("Edit", () -> compose(0, m, describe(m)));
          if (p.optBoolean("can_be_forwarded"))
            button(
                "Forward",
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
          button("React", () -> react(m));
          if (p.optBoolean("can_be_pinned")) {
            boolean pinned = m.optBoolean("is_pinned");
            String action = pinned ? "Unpin message" : "Pin message";
            button(
                action,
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
          if (Requests.canDelete(p, false)) deleteChoice(id, false);
          if (Requests.canDelete(p, true)) deleteChoice(id, true);
        });
  }

  private void deleteChoice(long id, boolean all) {
    String label = all ? "Delete for everyone" : "Delete for me";
    tile(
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

  private void stickers(long reply) {
    screen("Stickers", this::latest);
    button("Recent", () -> pack(reply, "Recent", obj("getRecentStickers", "is_attached", false)));
    button("Favorites", () -> pack(reply, "Favorites", obj("getFavoriteStickers")));
    note("Installed packs");
    call(
        obj("getInstalledStickerSets", "sticker_type", obj("stickerTypeRegular")),
        r -> {
          JSONArray packs = r.optJSONArray("sets");
          for (int i = 0; packs != null && i < packs.length(); i++) {
            JSONObject pack = packs.optJSONObject(i);
            String name = pack.optString("title");
            button(
                name,
                () -> pack(reply, name, obj("getStickerSet", "set_id", pack.optString("id"))));
          }
        });
  }

  private void pack(long reply, String name, JSONObject request) {
    screen(name, () -> stickers(reply));
    TextView status = note("Loading…");
    call(
        request,
        r -> {
          JSONArray stickers = r.optJSONArray("stickers");
          if (stickers == null || stickers.length() == 0) {
            status.setText("No stickers here yet");
            return;
          }
          status.setVisibility(View.GONE);
          stickerPage(reply, stickers, 0);
        });
  }

  private void stickerPage(long reply, JSONArray stickers, int start) {
    int end = Math.min(start + 10, stickers.length());
    for (int i = start; i < end; i++) {
      JSONObject s = stickers.optJSONObject(i);
      Runnable choose =
          () -> {
            screen("Send to " + title, () -> stickers(reply));
            stickerImage(s, () -> {});
            primary("Send " + s.optString("emoji"), () -> send(reply, Requests.sticker(s)));
            button("Cancel", this::onBackPressed);
          };
      stickerImage(s, choose);
      button(s.optString("emoji") + "  Select", choose);
    }
    if (end < stickers.length())
      button(
          "Next stickers",
          () -> {
            screen("Stickers", () -> stickers(reply));
            stickerPage(reply, stickers, end);
          });
  }

  private void stickerImage(JSONObject sticker, Runnable choose) {
    JSONObject file = child(child(sticker, "thumbnail"), "file");
    if (type(child(sticker, "format")).equals("stickerFormatWebp"))
      file = child(sticker, "sticker");
    if (file.has("id")) image(file, 78, choose);
  }

  private void image(JSONObject file, int size, Runnable choose) {
    ImageView view = new ImageView(this);
    view.setContentDescription("Preview");
    view.setOnClickListener(v -> choose.run());
    list.addView(view, dp(size), dp(size));
    images.load(view, file, dp(size));
  }

  private void stopAudio() {
    if (player != null) {
      player.release();
      player = null;
    }
  }

  private java.io.File reviewDraft;
  private final VoiceRecorder recorder = new VoiceRecorder();

  private void voice() {
    screen("Voice note", this::latest);
    note("Up to 60 seconds. Review before sending.");
    primary(
        "Record",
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
                  if (recorder.elapsed() >= 60) reviewVoice();
                  else ui.postDelayed(this, 250);
                }
              });
          primary("Stop", this::reviewVoice);
          button("Discard", this::onBackPressed);
        });
  }

  private void reviewVoice() {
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
    button("Play", () -> play(file.getAbsolutePath()));
    primary(
        "Send",
        () -> {
          stopAudio();
          reviewDraft = null;
          send(0, Requests.voice(file.getAbsolutePath(), duration));
        });
    button(
        "Discard",
        () -> {
          onBackPressed();
        });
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
