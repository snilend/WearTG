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
import static dev.snilend.weartg.MainActivity.*;

/** The open chat: its header, message rows and history. */
final class Conversation {
  final MainActivity a;

  Conversation(MainActivity activity) {
    a = activity;
  }

  static final int DOUBLE_TAP = 280;
  Runnable pendingTap;
  long pendingTapId;

  /**
   * Applies message updates to the open conversation without rebuilding it. Rebuilding every row
   * on each send or incoming message is what made a small watch stutter.
   */
  boolean applyInPlace(String kind, JSONObject event) {
    if (composerView == null || !(composerView.getParent() instanceof ViewGroup)) return false;
    switch (kind) {
      case "updateNewMessage":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != a.chat) return false;
          if (rows.containsKey(m.optLong("id"))) return true;
          if (a.liveThread) {
            appendRow(m);
            if (!m.optBoolean("is_outgoing")) {
              // Only what is on screen counts as read.
              if (composerView.isShown()) markSeen(a.chat, new JSONArray().put(m.optLong("id")));
              else unseenWhileAway.put(m.optLong("id"));
            }
          } else pendingRows.add(m);
          return true;
        }
      case "updateMessageSendSucceeded":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != a.chat) return false;
          swapRow(event.optLong("old_message_id"), m);
          return true;
        }
      case "updateMessageSendFailed":
        {
          JSONObject m = child(event, "message");
          if (m.optLong("chat_id") != a.chat) return false;
          swapRow(m.optLong("id"), m);
          return true;
        }
      default:
        return false;
    }
  }

  /** Tells Telegram these incoming messages were seen on the watch so they stop counting as unread. */
  void markSeen(long target, JSONArray ids) {
    if (ids == null || ids.length() == 0) return;
    a.td.send(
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

  void appendRow(JSONObject m) {
    ViewGroup host = (ViewGroup) composerView.getParent();
    boolean stick = atBottom() || m.optBoolean("is_outgoing");
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = a.dp(4);
    host.addView(messageRow(m), host.indexOfChild(composerView), lp);
    if (stick) a.scroll.post(() -> a.scroll.scrollTo(0, a.scroll.getChildAt(0).getHeight()));
  }

  void swapRow(long oldId, JSONObject m) {
    View old = rows.remove(oldId);
    if (old == null || !(old.getParent() instanceof ViewGroup)) return;
    ViewGroup host = (ViewGroup) old.getParent();
    int at = host.indexOfChild(old);
    host.removeViewAt(at);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = a.dp(4);
    View row = messageRow(m);
    host.addView(row, at, lp);
    a.voice.rebind(oldId, row);
  }

  void flushPending() {
    if (unseenWhileAway.length() > 0) {
      markSeen(a.chat, unseenWhileAway);
      unseenWhileAway = new JSONArray();
    }
    if (composerView == null || pendingRows.isEmpty()) return;
    List<JSONObject> queued = new ArrayList<>(pendingRows);
    pendingRows.clear();
    for (JSONObject m : queued) if (!rows.containsKey(m.optLong("id"))) appendRow(m);
    a.scroll.post(() -> a.scroll.scrollTo(0, a.scroll.getChildAt(0).getHeight()));
  }
  final Map<Long, JSONObject> users = new HashMap<>();
  /** Rows of the live conversation by message id, for in-place updates without a rebuild. */
  Map<Long, View> rows = new HashMap<>();
  Map<Long, JSONObject> rowMessages = new HashMap<>();
  Map<Long, TextView> clocks = new HashMap<>();
  private JSONArray unseenWhileAway = new JSONArray();

  /** A new page of messages keeps its own rows, so the page it covers can be brought back. */
  void newRows() {
    rows = new HashMap<>();
    rowMessages = new HashMap<>();
    clocks = new HashMap<>();
  }

  /** What a covered page needs to keep updating in place once it is shown again. */
  Runnable capture() {
    Map<Long, View> views = rows;
    Map<Long, JSONObject> messages = rowMessages;
    Map<Long, TextView> times = clocks;
    LinearLayout composer = composerView;
    StatusDot dot = statusDot;
    ArcPanel band = headerBand, field = a.composer.messageBand;
    long other = peer, read = readUpTo, fieldChat = a.composer.messageChat;
    boolean found = searching;
    View line = unreadRow;
    return () -> {
      rows = views;
      rowMessages = messages;
      clocks = times;
      composerView = composer;
      statusDot = dot;
      headerBand = band;
      peer = other;
      readUpTo(read);
      searching = found;
      unreadRow = line;
      a.composer.messageBand = field;
      a.composer.messageChat = fieldChat;
    };
  }
  long readUpTo;
  final List<JSONObject> pendingRows = new ArrayList<>();
  LinearLayout composerView;

  /** One tap does {@code single}; a second tap right after leaves the quick reaction instead. */
  void tap(View view, JSONObject m, Runnable single) {
    long id = m.optLong("id");
    if (pendingTap != null) {
      a.ui.removeCallbacks(pendingTap);
      pendingTap = null;
      if (pendingTapId == id) {
        String emoji = a.reactions.quickReaction();
        JSONObject mine = a.reactions.reactions(rowMessages.getOrDefault(id, m)).get(emoji);
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        a.reactions.setReaction(id, emoji, mine == null || !mine.optBoolean("is_chosen"), null);
        return;
      }
    }
    int token = a.page;
    pendingTapId = id;
    pendingTap =
        () -> {
          pendingTap = null;
          if (token == a.page && !a.isDestroyed()) single.run();
        };
    a.ui.postDelayed(pendingTap, DOUBLE_TAP);
  }

  /** The author of a message forwarded from a channel, a group or a hidden account. */
  private void originAuthor(
      LinearLayout wrap, LinearLayout bubble, JSONObject origin, boolean noName, boolean picture) {
    ChatUI style = a.design;
    FrameLayout face = new FrameLayout(a);
    wrap.addView(face, a.dp(20), a.dp(20));
    WatchScroll.companion(wrap, face);
    a.design.gap(wrap, 4);
    TextView author = a.design.text("…", 11, ChatUI.ACCENT, true);
    if (!noName) bubble.addView(author, -1, -2);
    if (picture) author.setPadding(a.dp(7), a.dp(3), a.dp(7), a.dp(3));
    String hidden = origin.optString("sender_name");
    if (!hidden.isEmpty()) {
      author.setText(hidden);
      face.addView(style.avatar(hidden, hidden.hashCode(), null, 20), a.dp(20), a.dp(20));
      return;
    }
    long source = origin.has("chat_id") ? origin.optLong("chat_id") : origin.optLong("sender_chat_id");
    a.td.send(
        obj("getChat", "chat_id", source),
        info -> {
          if (a.isDestroyed() || a.design != style || !a.ready) return;
          String name = info.optString("title", "Telegram");
          author.setText(name);
          face.addView(
              style.avatar(name, source, info.optJSONObject("photo"), 20), a.dp(20), a.dp(20));
        });
  }

  /** One line: reactions on the left, the time on the right. */
  LinearLayout beside(View pills, TextView clock, boolean spread) {
    LinearLayout line = a.design.line(false);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.addView(pills, new LinearLayout.LayoutParams(-2, -2));
    if (spread) line.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 1));
    clock.setPadding(a.dp(4), clock.getPaddingTop(), clock.getPaddingRight(), clock.getPaddingBottom());
    line.addView(clock, new LinearLayout.LayoutParams(-2, -2));
    return line;
  }

  /** One check: delivered to Telegram. Two: the other side has read it. */
  void tick(long message, TextView clock, String time) {
    clock.setTag(time);
    clock.setText(Ticks.after(time, message <= readUpTo));
    clock.setContentDescription(time + (message <= readUpTo ? ", read" : ", sent"));
  }

  void readUpTo(long message) {
    readUpTo = Math.max(readUpTo, message);
    clocks.forEach((id, clock) -> tick(id, clock, (String) clock.getTag()));
  }

  /** Set while opening the page around one message, so it is included and scrolled to. */
  long focusMessage;

  void jumpTo(long id) {
    View row = rows.get(id);
    if (row != null && row.getParent() == a.list) {
      reveal(row, true);
      return;
    }
    focusMessage = id;
    a.history(id, "");
  }

  void reveal(View row, boolean smooth) {
    Rect at = new Rect(0, 0, row.getWidth(), row.getHeight());
    ((ViewGroup) a.scroll.getChildAt(0)).offsetDescendantRectToMyCoords(row, at);
    int y = Math.max(0, at.centerY() - a.scroll.getHeight() / 2);
    if (smooth) a.scroll.smoothScrollTo(0, y);
    else a.scroll.scrollTo(0, y);
    row.setBackground(a.design.shape(0x552b95e9, 16));
    a.ui.postDelayed(() -> row.setBackground(null), 1400);
  }

  /** In a chat with a person the header has room for the first name only. */
  String shortName() {
    if (a.chat != 0 && a.chat == a.selfId) return "Saved";
    if (a.chat <= 0) return a.title;
    String first = a.title.trim().split("\\s+")[0];
    return first.codePoints().anyMatch(Character::isLetterOrDigit) ? first : a.title;
  }

  static final int UNREAD_MOST = 60;
  boolean openedNow;
  long unreadAfter;
  View unreadRow;

  /** Loads back to the last message already read, so the chat can open on the first new one. */
  void collect(JSONArray all, long from, int token, Consumer<JSONObject> done, Runnable failed) {
    a.td.send(
        obj("getChatHistory", "chat_id", a.chat, "from_message_id", from, "offset", 0, "limit", 30, "only_local", false),
        r -> {
          if (token != a.page || a.isDestroyed()) return;
          if (type(r).equals("error") && all.length() == 0) {
            failed.run();
            return;
          }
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
          else collect(all, oldest, token, done, failed);
        });
  }

  View newLine() {
    LinearLayout line = a.design.line(false);
    line.setGravity(Gravity.CENTER);
    for (int side = 0; side < 2; side++) {
      View rule = new View(a);
      rule.setBackgroundColor(0x6643b1ff);
      line.addView(rule, new LinearLayout.LayoutParams(a.dp(36), Math.max(1, a.dp(1))));
      if (side == 0) {
        TextView word = a.design.text("New", 10, ChatUI.ACCENT, true);
        word.setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2));
        line.addView(word, -2, -2);
      }
    }
    return line;
  }

  boolean searching;
  StatusDot statusDot;
  ArcPanel headerBand;
  long peer;
  final Runnable typingOver = () -> headerBand.typing(false);

  void jumpFromSearch(long id) {
    focusMessage = id;
    a.history(id, "");
  }

  void searchChat() {
    a.searchForm("Search messages", q -> a.history(0, q), a::latest);
  }

  /** In a private chat the avatar shows whether the other side is online. */
  void watchPeer(JSONObject info, long target) {
    a.ui.removeCallbacks(typingOver);
    JSONObject kind = child(info, "type");
    if (!type(kind).matches("chatType(Private|Secret)") || target == a.selfId) return;
    long uid = kind.optLong("user_id");
    a.td.send(
        obj("getUser", "user_id", uid),
        u -> {
          if (a.isDestroyed() || a.chat != target || type(u).equals("error")) return;
          if (type(child(u, "type")).equals("userTypeBot")) return;
          peer = uid;
          presence(child(u, "status"));
        });
  }

  void presence(JSONObject status) {
    statusDot.show(type(status).equals("userStatusOnline"));
  }

  void typing(JSONObject event) {
    if (child(event, "sender_id").optLong("user_id") == a.selfId) return;
    a.ui.removeCallbacks(typingOver);
    if (type(child(event, "action")).equals("chatActionCancel")) typingOver.run();
    else {
      headerBand.typing(true);
      a.ui.postDelayed(typingOver, 6000);
    }
  }

  boolean atBottom() {
    return a.list.getHeight() - a.scroll.getHeight() - a.scroll.getScrollY() < a.dp(24);
  }

  /** Hides the message field and its buttons where this account may not post (most channels). */
  void checkWriteRights(JSONObject info, long target, ChatUI style, List<View> parts) {
    JSONObject kind = child(info, "type");
    boolean base = child(info, "permissions").optBoolean("can_send_basic_messages", true);
    Consumer<Boolean> apply =
        allowed -> {
          if (allowed || a.isDestroyed() || !a.ready || style != a.design || a.chat != target) return;
          for (View v : parts) v.setVisibility(View.GONE);
          if (composerView != null) composerView.setMinimumHeight(a.dp(8));
        };
    String t = type(kind);
    if (t.equals("chatTypeSupergroup")) {
      a.td.send(
          obj("getSupergroup", "supergroup_id", kind.optLong("supergroup_id")),
          g -> apply.accept(type(g).equals("error") || canPost(child(g, "status"), g.optBoolean("is_channel"), base)));
    } else if (t.equals("chatTypeBasicGroup")) {
      a.td.send(
          obj("getBasicGroup", "basic_group_id", kind.optLong("basic_group_id")),
          g -> apply.accept(type(g).equals("error") || canPost(child(g, "status"), false, base)));
    } else apply.accept(base);
  }

  static boolean canPost(JSONObject status, boolean channel, boolean groupDefault) {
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

  void renderHistory(long before, String query) {
    boolean live = before == 0 && query.isEmpty();
    a.liveThread = live;
    List<View> writeParts = new ArrayList<>();
    searching = !query.isEmpty();
    String shortName = shortName();
    ArcPanel header = ArcPanel.chat(a, shortName);
    headerBand = header;
    header.click(a.profile::options);
    header.setContentDescription("Chat profile");
    FrameLayout head = new FrameLayout(a);
    head.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
    head.addView(a.design.avatar(a.title, a.chat, null, 22), a.dp(22), a.dp(22));
    a.list.setPadding(a.dp(8), a.dp(44), a.dp(8), 0);
    a.scroll.setGentle(true);
    a.scroll.setFloor(0);
    a.scroll.setPadding(0, 0, 0, 0);
    a.scroll.setCurve(.5f, .4f);
    android.view.ViewGroup holder = (android.view.ViewGroup) a.scroll.getParent();
    FrameLayout root = new FrameLayout(a);
    holder.removeView(a.scroll);
    root.addView(a.scroll, new FrameLayout.LayoutParams(-1, -1));
    root.addView(a.shade(true), new FrameLayout.LayoutParams(-1, a.dp(64), Gravity.TOP));
    if (live) root.addView(a.shade(false), new FrameLayout.LayoutParams(-1, a.dp(70), Gravity.BOTTOM));
    root.addView(header, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
    // Avatar and search sit inside the two ends of the band; their touch area is a little larger.
    PointF face = ArcPanel.at(a, true, header.avatarDegrees()),
        lens = ArcPanel.at(a, true, -header.avatarDegrees());
    FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(a.dp(30), a.dp(30), Gravity.TOP | Gravity.START);
    hp.leftMargin = Math.round(face.x - a.dp(15));
    hp.topMargin = Math.round(face.y - a.dp(15));
    head.setOnClickListener(v -> a.profile.options());
    root.addView(head, hp);
    statusDot = new StatusDot(a);
    FrameLayout.LayoutParams dot = new FrameLayout.LayoutParams(a.dp(22), a.dp(22), Gravity.TOP | Gravity.START);
    dot.leftMargin = Math.round(face.x - a.dp(11));
    dot.topMargin = Math.round(face.y - a.dp(11));
    root.addView(statusDot, dot);
    peer = 0;
    // Just the glass on the band itself: no disc of its own.
    ImageButton find = a.design.icon(R.drawable.search, "Search in chat", 30, 0x00000000, this::searchChat);
    find.setBackground(null);
    find.setColorFilter(0xffc9c9d1);
    find.setPadding(a.dp(7), a.dp(7), a.dp(7), a.dp(7));
    FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(a.dp(30), a.dp(30), Gravity.TOP | Gravity.START);
    fp.leftMargin = Math.round(lens.x - a.dp(15));
    fp.topMargin = Math.round(lens.y - a.dp(15));
    root.addView(find, fp);
    if (live) {
      ArcPanel field = new ArcPanel(a, false, a.replyId == 0 ? "Message" : "Reply…");
      field.click(() -> a.composer.compose(a.replyId, null, ""));
      a.composer.messageBand = field;
      a.composer.messageChat = a.chat;
      root.addView(field, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
      writeParts.add(field);
      float edgeAngle = ArcPanel.BOTTOM_HALF + 20;
      PointF plusAt = ArcPanel.at(a, false, -edgeAngle), micAt = ArcPanel.at(a, false, edgeAngle);
      ImageButton plus = a.design.icon(R.drawable.plus, "Attachments and stickers", 28, 0xff2c2c31, a.attachments::attachments);
      a.ringed(plus);
      ImageButton mic = a.design.icon(R.drawable.mic, "Voice note", 28, 0xff0088ec, () -> a.voice.voice(a.replyId));
      a.ringed(mic);
      GradientDrawable blue = new GradientDrawable();
      blue.setShape(GradientDrawable.OVAL);
      blue.setColor(0xff0088ec);
      blue.setStroke(a.dp(2), 0xff000000);
      mic.setBackground(blue);
      for (Object[] spec : new Object[][] {{plus, plusAt}, {mic, micAt}}) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(a.dp(28), a.dp(28), Gravity.TOP | Gravity.START);
        PointF at = (PointF) spec[1];
        lp.leftMargin = Math.round(at.x - a.dp(14));
        lp.topMargin = Math.round(at.y - a.dp(14));
        root.addView((View) spec[0], lp);
        writeParts.add((View) spec[0]);
      }
      if (a.replyId != 0) {
        LinearLayout card = a.design.replyCard(a.replyPreview, () -> {
          a.replyId = 0;
          a.latest();
        });
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(a.dp(130), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        // Above the side buttons, so the card never covers them.
        cp.bottomMargin = a.dp(66);
        root.addView(card, cp);
        writeParts.add(card);
      }
    }
    root.setTag("wt-root");
    a.setContentView(root);
    long target = a.chat;
    ChatUI style = a.design;
    String name = a.title;
    a.td.send(
        obj("getChat", "chat_id", target),
        info -> {
          if (a.isDestroyed() || !a.ready || style != a.design) return;
          head.removeAllViews();
          head.addView(style.avatar(name, target, info.optJSONObject("photo"), 22), a.dp(22), a.dp(22));
          watchPeer(info, target);
          checkWriteRights(info, target, style, writeParts);
          if (live && a.chat == target && a.replyId == 0 && !Composer.draftText(info).isEmpty())
            for (View part : writeParts)
              if (part instanceof ArcPanel) ((ArcPanel) part).setText(Composer.draftText(info));
          if (a.chat == target) readUpTo(info.optLong("last_read_outbox_message_id"));
        });
    long focus = focusMessage;
    focusMessage = 0;
    TextView status = a.note("Loading…");
    pendingRows.clear();
    unseenWhileAway = new JSONArray();
    newRows();
    readUpTo = 0;
    unreadRow = null;
    composerView = null;
    boolean[] network = {!live}, offline = {false};
    JSONObject[] cached = new JSONObject[1];
    Runnable[] fetch = new Runnable[1];
    Consumer<JSONObject> handler =
        result -> {
          JSONArray messages = result.optJSONArray("messages");
          int count = messages == null ? 0 : messages.length();
          if (live && !network[0] && !offline[0] && count < 6) {
            network[0] = true; // little cached: ask the server, otherwise show instantly
            cached[0] = result;
            fetch[0].run();
            return;
          }
          if (count == 0) status.setText(offline[0] ? "Couldn’t load messages" : "No messages");
          else status.setVisibility(View.GONE);
          JSONArray unseen = new JSONArray();
          for (int i = count - 1; i >= 0; i--) {
            JSONObject m = messages.optJSONObject(i);
            if (m != null && unreadAfter != 0 && unreadRow == null && !m.optBoolean("is_outgoing")
                && m.optLong("id") > unreadAfter) a.add(unreadRow = newLine());
            if (m != null && (focus != 0 || m.optLong("id") != before)) a.add(messageRow(m));
            if (live && m != null && !m.optBoolean("is_outgoing") && unseen.length() < 50)
              unseen.put(m.optLong("id"));
          }
          if (live) markSeen(a.chat, unseen);
          if (live) {
            LinearLayout composer = a.design.line(false);
            composer.setMinimumHeight(a.dp(a.replyId == 0 ? 58 : 124));
            composer.setTag("keep");
            a.add(composer);
            composerView = composer;
          } else a.button("Latest", a::latest);
          WatchScroll current = a.scroll;
          current
              .getViewTreeObserver()
              .addOnPreDrawListener(
                  new ViewTreeObserver.OnPreDrawListener() {
                    public boolean onPreDraw() {
                      current.getViewTreeObserver().removeOnPreDrawListener(this);
                      View target = focus == 0 ? null : rows.get(focus);
                      View marker = unreadRow;
                      if (marker != null && current == a.scroll) {
                        // The first new message sits just under the header.
                        Rect at = new Rect(0, 0, marker.getWidth(), marker.getHeight());
                        ((ViewGroup) current.getChildAt(0)).offsetDescendantRectToMyCoords(marker, at);
                        current.scrollTo(0, Math.max(0, at.top - a.dp(52)));
                      } else if (target != null && current == a.scroll) reveal(target, false);
                      else current.scrollTo(0, current.getChildAt(0).getHeight());
                      if (live && count > 0 && current == a.scroll) {
                        HistoryLoader loader =
                            new HistoryLoader(
                                header,
                                a.list.indexOfChild(status) + 1,
                                messages.optJSONObject(count - 1).optLong("id"));
                        current.setOnScrollChangeListener(
                            (v, x, y, oldX, oldY) -> {
                              if (y < oldY && y < a.dp(70)) loader.load();
                            });
                        if (current.getScrollY() < a.dp(70)) current.post(loader::load);
                      }
                      return true;
                    }
                  });
        };
    // Without a connection the messages kept on the watch are still worth showing.
    Runnable useStored =
        () -> {
          offline[0] = true;
          network[0] = false;
          if (cached[0] != null) handler.accept(cached[0]);
          else fetch[0].run();
        };
    int token = a.page;
    fetch[0] =
        () ->
            a.td.send(
                obj(
                    query.isEmpty() ? "getChatHistory" : "searchChatMessages",
                    "chat_id",
                    a.chat,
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
                result -> {
                  if (token != a.page || a.isDestroyed()) return;
                  if (!type(result).equals("error")) handler.accept(result);
                  else if (live && network[0]) useStored.run();
                  else status.setText("Couldn’t load messages");
                });
    boolean first = openedNow;
    openedNow = false;
    unreadAfter = 0;
    if (live && first)
      a.td.send(
          obj("getChat", "chat_id", target),
          info -> {
            if (token != a.page || a.isDestroyed()) return;
            if (info.optInt("unread_count") > 0) {
              unreadAfter = info.optLong("last_read_inbox_message_id");
              network[0] = true;
              collect(new JSONArray(), 0, token, handler, useStored);
            } else fetch[0].run();
          });
    else fetch[0].run();
    if (live)
      a.refresh =
          () -> {
            if (atBottom() && a.overlay == null) a.latest();
          };
  }

  // Prepend history in place. The header doubles as the progress indicator so the
  // conversation never has to compete with a navigation row.
  final class HistoryLoader {
    final WatchScroll owner = a.scroll;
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
      if (loading || cursor == 0 || a.scroll != owner || a.isDestroyed() || !a.ready) return;
      loading = true;
      heading.click(a.profile::options);
      heading.setText("…");
      a.td.send(
          obj(
              "getChatHistory",
              "chat_id",
              a.chat,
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
            if (a.scroll != owner || a.isDestroyed() || !a.ready) return;
            if (type(result).equals("error")) {
              heading.setText("Retry");
              heading.click(this::load);
              return;
            }
            JSONArray rows = result.optJSONArray("messages");
            View anchor = a.list.getChildAt(firstRow);
            int top = anchor.getTop();
            long last = cursor;
            for (int i = 0; rows != null && i < rows.length(); i++) {
              JSONObject row = rows.optJSONObject(i);
              if (row == null || row.optLong("id") == 0 || row.optLong("id") == last) continue;
              last = row.optLong("id");
              LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
              lp.bottomMargin = a.dp(4);
              a.list.addView(messageRow(row), firstRow, lp);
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
                        if (owner.getScrollY() < a.dp(70)) owner.post(HistoryLoader.this::load);
                        return true;
                      }
                    });
          });
    }
  }

  View messageRow(JSONObject m) {
    // Saved Messages reads like a group: what was forwarded there sits on the left under its author.
    boolean saved = a.chat != 0 && a.chat == a.selfId;
    JSONObject origin = saved ? child(child(m, "forward_info"), "origin") : new JSONObject();
    boolean fromOther =
        origin.length() > 0 && origin.optLong("sender_user_id") != a.selfId;
    boolean out = saved ? !fromOther : m.optBoolean("is_outgoing");
    JSONObject content = child(m, "content"), sender = child(m, "sender_id");
    if (fromOther && origin.has("sender_user_id"))
      sender = obj("messageSenderUser", "user_id", origin.optLong("sender_user_id"));
    MediaItem media = MediaItem.from(m);
    String state = type(child(m, "sending_state"));
    String time =
        a.design.time(m.optLong("date"))
            + (state.endsWith("Failed") || state.isEmpty() ? "" : " · sending");
    LinearLayout wrap = a.design.line(false);
    wrap.setGravity((out ? Gravity.END : Gravity.START) | Gravity.BOTTOM);
    boolean bare = type(content).equals("messageSticker");
    LinearLayout bubble = a.design.bubble(out);
    if (bare) {
      bubble.setBackground(null);
      bubble.setPadding(0, 0, 0, 0);
    } else if (media != null && media.kind == MediaItem.Kind.ROUND) {
      a.design.roundBubble(bubble, out);
    } else if (media != null && media.kind != MediaItem.Kind.AUDIO) {
      a.design.mediaBubble(bubble, out);
    }
    if (fromOther && !origin.has("sender_user_id")) {
      originAuthor(wrap, bubble, origin, bare, media != null);
    } else if (!out && !saved && a.chat > 0) {
      // Private chat: the interlocutor is the title, no avatar or name inside the bubbles.
    } else if (!out && sender.has("user_id")) {
      long uid = sender.optLong("user_id");
      ChatUI style = a.design;
      FrameLayout face = new FrameLayout(a);
      wrap.addView(face, a.dp(20), a.dp(20));
      WatchScroll.companion(wrap, face);
      a.design.gap(wrap, 4);
      TextView author = a.design.text("…", 11, ChatUI.ACCENT, true);
      if (!bare && (media == null || saved)) bubble.addView(author, -1, -2);
      if (saved && media != null) author.setPadding(a.dp(7), a.dp(3), a.dp(7), a.dp(3));
      Consumer<JSONObject> show =
          u -> {
            if (a.isDestroyed() || a.design != style || !a.ready) return;
            String s = u.optString("first_name");
            if (s.isEmpty()) s = u.optString("last_name", "Telegram");
            author.setText(s);
            face.addView(
                style.avatar(s, uid, u.optJSONObject("profile_photo"), 20), a.dp(20), a.dp(20));
          };
      JSONObject known = users.get(uid);
      if (known != null) show.accept(known);
      else
        a.td.send(
            obj("getUser", "user_id", uid),
            u -> {
              if (!type(u).equals("error")) users.put(uid, u);
              show.accept(u);
            });
    } else if (!out && !bare) {
      TextView channel = a.design.text(a.title, 10, ChatUI.ACCENT, true);
      // Keeps the name off both the bubble edge and the media below it.
      if (media != null) channel.setPadding(a.dp(7), a.dp(3), a.dp(7), a.dp(4));
      else channel.setPadding(0, 0, 0, a.dp(1));
      channel.setSingleLine(true);
      channel.setEllipsize(TextUtils.TruncateAt.END);
      bubble.addView(channel, -1, -2);
    }
    JSONObject replyTo = child(m, "reply_to");
    if (type(replyTo).equals("messageReplyToMessage") && !bare) {
      String said = a.describe(replyTo);
      TextView quote = a.design.text("↩ " + (said.isEmpty() ? "Reply" : said), 10, 0xffa9c9ea, false);
      if (said.isEmpty() && replyTo.optLong("message_id") != 0) {
        // TDLib often omits the replied message's content: fetch it to show the real quote.
        long quoteChat = replyTo.optLong("chat_id", a.chat);
        a.td.send(
            obj("getMessage", "chat_id", quoteChat == 0 ? m.optLong("chat_id") : quoteChat, "message_id", replyTo.optLong("message_id")),
            original -> {
              if (a.isDestroyed() || type(original).equals("error")) return;
              String text = a.describe(original);
              if (!text.isEmpty()) quote.setText("↩ " + text);
            });
      }
      quote.setSingleLine(true);
      quote.setEllipsize(TextUtils.TruncateAt.END);
      GradientDrawable bar = new GradientDrawable();
      bar.setColor(out ? 0x33ffffff : 0x22ffffff);
      bar.setCornerRadius(a.dp(6));
      quote.setBackground(bar);
      quote.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
      LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(-1, -2);
      qp.bottomMargin = a.dp(3);
      if (media != null) {
        qp.leftMargin = a.dp(3);
        qp.rightMargin = a.dp(3);
        qp.topMargin = a.dp(1);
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
    String body = media == null ? a.describe(m) : child(content, "caption").optString("text");
    int mediaAt = -1;
    if (media != null) {
      boolean note = type(content).equals("messageVoiceNote") && !media.spoiler;
      a.design.preview(
          bubble,
          media,
          out,
          () -> tap(bubble, m, note ? () -> a.voice.playInline(bubble, m.optLong("id"), media.file) : () -> a.showMedia(media)));
      if (media.kind != MediaItem.Kind.AUDIO) mediaAt = bubble.getChildCount() - 1;
    }
    String heard = Voice.transcript(content);
    if (!heard.isEmpty()) {
      TextView words = a.design.text(heard, 11, 0xffe8e8ee, false);
      words.setSingleLine(false);
      words.setMaxWidth(a.dp(150));
      words.setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2));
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
        ImageView art = new ImageView(a);
        bubble.addView(art, a.dp(76), a.dp(76));
        mediaAt = bubble.getChildCount() - 1;
        a.images.load(art, f, a.dp(76));
        body = "";
      }
    }
    JSONObject where = Attachments.locationOf(content);
    if (where != null) {
      int wide = out ? 164 : 156;
      MapCard map = new MapCard(a, where);
      map.setBackground(a.design.mediaMask(0xff1f2429, out));
      map.setClipToOutline(true);
      bubble.addView(map, a.dp(wide), a.dp(100));
      mediaAt = bubble.getChildCount() - 1;
      map.setOnClickListener(v -> a.attachments.locationScreen(m));
      map.setOnLongClickListener(v -> bubble.performLongClick());
      body = type(content).equals("messageVenue") ? child(content, "venue").optString("title") : "";
    }
    boolean inline = false;
    LinearLayout inlineRow = null;
    if (!body.isEmpty()) {
      TextView text = a.design.text(body, 12, Color.WHITE, false);
      text.setSingleLine(false);
      text.setMaxLines(12);
      text.setMaxWidth(a.dp(out ? 170 : 158));
      text.setMinWidth(a.dp(24));
      text.setPadding(media == null ? 0 : a.dp(7), media == null ? a.dp(2) : a.dp(6), media == null ? 0 : a.dp(7), a.dp(2));
      inline = media == null && a.reactions.reactions(m).isEmpty() && body.length() <= 15 && body.indexOf('\n') < 0;
      if (inline) {
        inlineRow = a.design.line(false);
        inlineRow.setGravity(Gravity.BOTTOM);
        inlineRow.addView(text, -2, -2);
        bubble.addView(inlineRow, -2, -2);
      } else bubble.addView(text, -2, -2);
    }
    View pills =
        a.reactions.reactionPills(
            m, out, media == null || media.kind == MediaItem.Kind.AUDIO ? 3 : media.kind == MediaItem.Kind.ROUND ? 1 : 2);
    TextView clock = a.design.text(time, 9, out ? 0xffd5ecff : ChatUI.GRAY, false);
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
    if (out && !saved && state.isEmpty()) {
      clocks.put(m.optLong("id"), clock);
      tick(m.optLong("id"), clock, time);
    }
    clock.setGravity(Gravity.END);
    if (mediaAt >= 0 && body.isEmpty()) {
      // On media the time is a small translucent chip on the picture itself.
      View target = bubble.getChildAt(mediaAt);
      ViewGroup.LayoutParams tp = target.getLayoutParams();
      bubble.removeViewAt(mediaAt);
      FrameLayout holder = new FrameLayout(a);
      holder.addView(target, new FrameLayout.LayoutParams(-1, -1));
      clock.setTextColor(Color.WHITE);
      clock.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
      clock.setBackground(a.design.shape(0x99000000, 10));
      FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
      cp.rightMargin = a.dp(6);
      cp.bottomMargin = a.dp(6);
      holder.addView(pills == null ? clock : beside(pills, clock, false), cp);
      bubble.addView(holder, mediaAt, tp);
    } else if (inline) {
      clock.setPadding(a.dp(10), 0, 0, a.dp(3));
      inlineRow.addView(clock, -2, -2);
    } else {
      if (media != null) clock.setPadding(a.dp(7), 0, a.dp(7), a.dp(2));
      if (pills == null) bubble.addView(clock, -1, -2);
      else {
        LinearLayout line = beside(pills, clock, true);
        if (media != null) line.setPadding(a.dp(5), 0, 0, a.dp(2));
        bubble.addView(line, -1, -2);
      }
    }
    rowMessages.put(m.optLong("id"), m);
    // A search result opens in its place in the conversation.
    Runnable open = searching ? () -> jumpFromSearch(m.optLong("id")) : () -> a.reactions.react(m);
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
            ? a.dp(98)
            : media != null && media.kind != MediaItem.Kind.AUDIO
                ? a.dp(ChatUI.mediaSize(media, out)[0] + 6)
                : ViewGroup.LayoutParams.WRAP_CONTENT;
    wrap.addView(bubble, new LinearLayout.LayoutParams(width, -2));
    WatchScroll.module(wrap, bubble);
    rows.put(m.optLong("id"), wrap);
    return wrap;
  }

  void actions(JSONObject m) {
    long id = m.optLong("id");
    JSONObject content = child(m, "content");
    a.popupStart();
    android.app.Dialog mine = a.popup;
    TextView quote = a.note(a.describe(m));
    quote.setMaxLines(2);
    quote.setEllipsize(TextUtils.TruncateAt.END);
    if (type(content).equals("messagePoll")) a.note("Open this poll on your phone");
    MediaItem media = MediaItem.from(m);
    if (media != null)
      a.iconTile(R.drawable.play_media, 0xff2b95e9, (media.spoiler ? "Reveal " : "Open ") + media.label, SKY, INK, () -> a.showMedia(media));
    String spoken = Voice.speechKey(content);
    if (!spoken.isEmpty() && child(child(content, spoken), "speech_recognition_result").length() == 0)
      a.iconTile(
          R.drawable.write,
          0xff9b6cf0,
          "To text",
          Color.WHITE,
          PANEL,
          () -> {
            a.dismissPopup();
            long target = a.chat;
            a.td.send(
                obj("recognizeSpeech", "chat_id", target, "message_id", id),
                r -> {
                  if (a.isDestroyed()) return;
                  if (type(r).equals("error")) a.toast(sendError(r));
                  else a.reactions.refreshRow(target, id, null);
                });
          });
    if (type(child(m, "sending_state")).endsWith("Failed"))
      a.iconTile(
          R.drawable.refresh,
          0xff34c38f,
          "Retry",
          SKY,
          INK,
          () ->
              a.submit(
                  obj("resendMessages", "chat_id", a.chat, "message_ids", new JSONArray().put(id))));
    a.call(
        obj("getMessageProperties", "chat_id", a.chat, "message_id", id),
        p -> {
          if (a.popup != mine) return;
          if (p.optBoolean("can_be_replied"))
            a.iconTile(
                R.drawable.reply, 0xff2b95e9, "Reply", Color.WHITE, PANEL,
                () -> {
                  a.replyId = id;
                  a.replyPreview = a.describe(m);
                  a.latest();
                });
          if (p.optBoolean("can_be_edited") && type(content).equals("messageText"))
            a.iconTile(R.drawable.write, 0xfff0932b, "Edit", Color.WHITE, PANEL, () -> a.composer.compose(0, m, a.describe(m)));
          if (p.optBoolean("can_be_forwarded"))
            a.iconTile(
                R.drawable.forward, 0xff34c38f, "Forward", Color.WHITE, PANEL,
                () -> {
                  a.source = a.chat;
                  a.chatList.chats(
                      "",
                      false,
                      30,
                      to ->
                          a.call(
                              obj(
                                  "forwardMessages",
                                  "chat_id",
                                  to,
                                  "from_chat_id",
                                  a.source,
                                  "message_ids",
                                  new JSONArray().put(id)),
                              r -> {
                                a.toast("Forward requested");
                                a.returnToSource();
                              }));
                });
          if (p.optBoolean("can_be_pinned")) {
            boolean pinned = m.optBoolean("is_pinned");
            String action = pinned ? "Unpin message" : "Pin message";
            a.iconTile(
                R.drawable.pin, 0xff9b6cf0, action, Color.WHITE, PANEL,
                () ->
                    a.confirm(
                        action + " in " + a.title + "?",
                        action,
                        () ->
                            a.submit(
                                obj(
                                    pinned ? "unpinChatMessage" : "pinChatMessage",
                                    "chat_id",
                                    a.chat,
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

  void deleteChoice(long id, boolean all) {
    String label = "Delete";
    a.iconTile(
        R.drawable.trash,
        0xffe5484d,
        label,
        RED,
        0xff361e27,
        () ->
            a.confirm(
                label + " in " + a.title + "? This cannot be undone.",
                label,
                () -> a.submit(Requests.delete(a.chat, id, all)),
                a::latest));
  }
}
