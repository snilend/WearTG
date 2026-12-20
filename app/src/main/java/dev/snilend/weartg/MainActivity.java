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

public final class MainActivity extends Activity {
  static final int SKY = 0xff87d8ff,
      INK = 0xff102f45,
      PANEL = 0xff1a2028,
      MUTED = 0xffabbdcb,
      MINT = 0xff9aefcc,
      RED = 0xffff9d9d;
  private ScrollView scroll;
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
        if (foreground && refresh != null) refresh.run();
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
        td.listener = events;
        if (td.auth != null) authorize();
      } catch (LinkageError e) {
        note("TDLib unavailable for this watch.");
      }
    } else if (refresh != null) refresh.run();
  }

  @Override
  protected void onPause() {
    foreground = false;
    Updates.visible = false;
    if (recorder.recording()) {
      recorder.discard();
      latest();
    }
    stopAudio();
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    if (td != null && td.listener == events) td.listener = null;
    ui.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (back != null) back.run();
    else finish();
  }

  @Override
  public boolean onGenericMotionEvent(MotionEvent event) {
    if (event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        && event.getAction() == MotionEvent.ACTION_SCROLL) {
      scroll.scrollBy(
          0,
          Math.round(
              -event.getAxisValue(MotionEvent.AXIS_SCROLL)
                  * ViewConfiguration.get(this).getScaledVerticalScrollFactor()));
      return true;
    }
    return super.onGenericMotionEvent(event);
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private void screen(String heading, Runnable parent) {
    page++;
    recorder.discard();
    stopAudio();
    back = parent;
    refresh = null;
    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setGravity(Gravity.CENTER_HORIZONTAL);
    int inset = getResources().getConfiguration().isScreenRound() ? 16 : 8;
    list.setPadding(dp(inset), dp(inset + 5), dp(inset), dp(36));
    scroll.addView(list);
    setContentView(scroll);
    TextView header = label(heading, 17, SKY);
    header.setTypeface(Typeface.DEFAULT_BOLD);
    header.setMaxLines(2);
    header.setEllipsize(TextUtils.TruncateAt.END);
    if (parent != null) {
      header.setContentDescription(heading + ". Back");
      header.setOnClickListener(v -> parent.run());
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
    button("Cancel", cancel);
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
        "update(NewMessage|MessageSendSucceeded|MessageSendFailed|DeleteMessages|MessageContent|ChatLastMessage|ChatReadInbox|ChatTitle)")) {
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
    note("Unofficial Telegram client");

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
    if (chat != 0) td.send(obj("closeChat", "chat_id", chat), r -> {});
    chat = 0;
    Runnable parent =
        forward != null ? this::returnToSource : archive || !query.isEmpty() ? this::home : null;
    screen(
        forward != null ? "Forward to" : archive ? "Archive" : query.isEmpty() ? "WearTG" : query,
        parent);
    Runnable reload = () -> chats(query, archive, limit, forward);
    if (query.isEmpty()) {
      LinearLayout bar = toolbar();
      icon(
          bar,
          R.drawable.search,
          "Search chats",
          () -> form("Search", "Name", "", 1, "Search", s -> chats(s, false, 30, forward), reload));
      if (forward == null && !archive) {
        icon(bar, R.drawable.saved, "Saved Messages", this::saved);
        icon(bar, R.drawable.menu, "Menu", this::menu);
      }
    }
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
            TextView row = button("…", () -> {});
            row.setMaxLines(3);
            row.setEllipsize(TextUtils.TruncateAt.END);
            call(
                obj("getChat", "chat_id", id),
                c -> {
                  String name = c.optString("title");
                  int unread = c.optInt("unread_count");
                  String preview = describe(child(c, "last_message"));
                  row.setText(
                      name
                          + (unread > 0 ? "  • " + unread : "")
                          + (preview.isEmpty() ? "" : "\n" + preview));
                  if (unread > 0) row.setTextColor(MINT);
                  row.setOnClickListener(
                      v -> {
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

  private LinearLayout toolbar() {
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER);
    add(toolbar);
    return toolbar;
  }

  private void icon(LinearLayout bar, int drawable, String label, Runnable click) {
    ImageButton icon = new ImageButton(this);
    icon.setContentDescription(label);
    icon.setImageResource(drawable);
    icon.setScaleType(ImageView.ScaleType.CENTER);
    icon.setPadding(0, 0, 0, 0);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(bar.getChildCount() == 0 ? INK : PANEL);
    bg.setShape(GradientDrawable.OVAL);
    icon.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x447adaff), bg, null));
    icon.setOnClickListener(v -> click.run());
    icon.setFilterTouchesWhenObscured(true);
    int gap = dp(2);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
    lp.setMargins(gap, 0, gap, gap);
    bar.addView(icon, lp);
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
    screen("WearTG", this::home);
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
                          menu();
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
    open(source, title);
  }

  private void open(long id, String name) {
    chat = id;
    title = name;
    td.send(obj("openChat", "chat_id", chat), r -> {});
    latest();
  }

  private void latest() {
    history(0, "");
  }

  private void history(long before, String query) {
    boolean live = before == 0 && query.isEmpty();
    screen(title, live ? this::home : this::latest);
    if (live) {
      LinearLayout bar = toolbar();
      icon(bar, R.drawable.write, "Write message", () -> compose(0, null, ""));
      icon(bar, R.drawable.sticker, "Stickers", () -> stickers(0));
      icon(bar, R.drawable.more, "More chat actions", this::options);
    } else button("Latest", this::latest);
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
          if (messages == null || messages.length() == 0) status.setText("No messages");
          else status.setVisibility(View.GONE);
          long oldest = 0;
          for (int i = 0; messages != null && i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null || m.optLong("id") == before) continue;
            oldest = m.optLong("id");
            messageRow(m);
          }
          long cursor = oldest;
          if (cursor != 0 && query.isEmpty()) button("Older messages", () -> history(cursor, ""));
          button("Refresh", () -> history(before, query));
        });
    if (live)
      refresh =
          () -> {
            if (scroll.getScrollY() == 0) latest();
            else {
              status.setVisibility(View.VISIBLE);
              status.setText("Updates • Tap to refresh");
              status.setOnClickListener(v -> latest());
            }
          };
  }

  private void messageRow(JSONObject m) {
    boolean out = m.optBoolean("is_outgoing");
    long timestamp = m.optLong("date") * 1000;
    Date date = new Date(timestamp);
    String time =
        (android.text.format.DateUtils.isToday(timestamp)
                ? ""
                : android.text.format.DateFormat.format("MMM d", date) + " • ")
            + android.text.format.DateFormat.getTimeFormat(this).format(date);
    String state = type(child(m, "sending_state"));
    String suffix = state.endsWith("Failed") ? " • failed" : state.isEmpty() ? "" : " • sending";
    TextView meta = note((out ? "You • " : "") + time + suffix);
    meta.setMaxLines(2);
    meta.setEllipsize(TextUtils.TruncateAt.END);
    JSONObject sender = child(m, "sender_id");
    if (!out && sender.has("user_id"))
      call(
          obj("getUser", "user_id", sender.optLong("user_id")),
          u -> meta.setText(u.optString("first_name") + " • " + time));
    TextView bubble =
        tile(describe(m), out ? MINT : Color.WHITE, out ? 0xff11382f : PANEL, () -> actions(m));
    StringBuilder counts = new StringBuilder();
    reactions(m)
        .forEach(
            (emoji, r) ->
                counts.append(emoji).append(" ").append(r.optInt("total_count")).append("   "));
    if (counts.length() > 0) note(counts.toString().trim());
    bubble.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    bubble.setMaxLines(7);
    bubble.setEllipsize(TextUtils.TruncateAt.END);
    JSONObject content = child(m, "content");
    if (type(content).equals("messageSticker"))
      stickerImage(child(content, "sticker"), () -> actions(m));
  }

  private void options() {
    screen(title, this::latest);
    button(
        "Search messages",
        () -> form("Search", "Words", "", 1, "Find", q -> history(0, q), this::options));
    button("Voice note", this::voice);
    button(
        "Pinned message", () -> call(obj("getChatPinnedMessage", "chat_id", chat), this::actions));
    button(
        "Quick replies",
        () -> {
          screen("Quick replies", this::options);
          for (String s : new String[] {"On my way", "Yes", "Thanks!", "Can I call later?", "👍"})
            button(s, () -> compose(0, null, s));
        });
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
    if (type(content).equals("messageVoiceNote")
        && !content.optBoolean("is_secret")
        && !m.has("self_destruct_type"))
      button(
          "Play voice note",
          () -> download(child(child(content, "voice_note"), "voice"), this::play));
    if (type(content).equals("messagePhoto")
        && !content.optBoolean("is_secret")
        && !m.has("self_destruct_type")) {
      JSONArray sizes = child(content, "photo").optJSONArray("sizes");
      if (sizes != null && sizes.length() > 0)
        button(
            content.optBoolean("has_spoiler") ? "Reveal photo" : "View photo",
            () -> {
              screen("Photo", () -> actions(m));
              JSONObject chosen = sizes.optJSONObject(0);
              for (int i = 1; i < sizes.length(); i++) {
                JSONObject size = sizes.optJSONObject(i);
                if (size.optInt("width") <= 800 && size.optInt("width") > chosen.optInt("width"))
                  chosen = size;
              }
              image(child(chosen, "photo"), 140, () -> actions(m));
            });
    }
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
            button("Cancel", () -> stickers(reply));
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
    download(
        file,
        path -> {
          BitmapFactory.Options opts = new BitmapFactory.Options();
          opts.inJustDecodeBounds = true;
          BitmapFactory.decodeFile(path, opts);
          while (Math.max(opts.outWidth, opts.outHeight) / Math.max(1, opts.inSampleSize)
              > dp(size) * 2) opts.inSampleSize = Math.max(2, opts.inSampleSize * 2);
          opts.inJustDecodeBounds = false;
          Bitmap bmp = BitmapFactory.decodeFile(path, opts);
          if (bmp == null) view.setVisibility(View.GONE);
          else view.setImageBitmap(bmp);
        });
  }

  private void download(JSONObject file, Consumer<String> done) {
    if (Math.max(file.optLong("size"), file.optLong("expected_size")) > 12_000_000) {
      toast("File too large for watch");
      return;
    }
    call(
        obj("downloadFile", "file_id", file.optInt("id"), "priority", 8, "synchronous", true),
        r -> {
          JSONObject local = child(r, "local");
          if (local.optBoolean("is_downloading_completed")) done.accept(local.optString("path"));
        });
  }

  private void stopAudio() {
    if (player != null) {
      player.release();
      player = null;
    }
  }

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
          button("Discard", this::latest);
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
    screen(title, this::latest);
    back =
        () -> {
          file.delete();
          latest();
        };
    note("Voice note • " + duration + " s");
    button("Play", () -> play(file.getAbsolutePath()));
    primary(
        "Send",
        () -> {
          stopAudio();
          back = this::latest;
          send(0, Requests.voice(file.getAbsolutePath(), duration));
        });
    button(
        "Discard",
        () -> {
          file.delete();
          latest();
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
