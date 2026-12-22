package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.*;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** Signing in and the settings menu. */
final class Account {
  final MainActivity a;

  Account(MainActivity activity) {
    a = activity;
  }

  void reset() {
    a.confirm(
        "Erase all WearTG data on this watch? Revoke any active session in Telegram Devices.",
        "Erase local data",
        () -> a.getSystemService(ActivityManager.class).clearApplicationUserData(),
        a::finish);
  }

  void setup() {
    a.screen("WearTG", null);
    a.note("Telegram for your wrist");

    a.primary(
        "Set up",
        () ->
            a.form(
                "API ID",
                "Digits",
                "",
                2,
                "Next",
                s -> {
                  try {
                    int id = Integer.parseInt(s.trim());
                    if (id <= 0) throw new NumberFormatException();
                    a.form(
                        "API hash",
                        "32 hex digits",
                        "",
                        129,
                        "Connect",
                        hash -> {
                          if (!hash.trim().matches("[a-fA-F0-9]{32}")) {
                            a.toast("Check API hash");
                            return;
                          }
                          try {
                            parameters(a.vault.save(id, hash.trim()));
                          } catch (Exception e) {
                            a.toast("Secure storage unavailable");
                          }
                        },
                        this::setup);
                  } catch (NumberFormatException e) {
                    a.toast("Check API ID");
                  }
                },
                this::setup));
    a.button("Updates", this::updates);
    a.note("Use the API ID and hash from my.telegram.org. Enter them only on your watch.");
  }

  void parameters(JSONObject c) {
    a.screen("Connecting…", null);
    a.td.initialize(a, c);
    a.button("Retry", this::authorize);
    a.button("Reset", this::reset);
    a.button("Updates", this::updates);
  }

  void authorize() {
    if (a.ready && a.images != null) a.images.clear();
    a.ready = false;
    switch (type(a.td.auth)) {
      case "authorizationStateWaitTdlibParameters":
        try {
          JSONObject c = a.vault.read();
          if (c == null) setup();
          else parameters(c);
        } catch (Exception e) {
          a.screen("Locked", null);
          a.note("Unable to unlock secure storage.");
          a.button("Retry", this::authorize);
          a.button("Reset", this::reset);
          a.button("Updates", this::updates);
        }
        break;
      case "authorizationStateWaitPhoneNumber":
        a.screen("Sign in", null);
        a.primary(
            "Scan QR code",
            () ->
                a.call(
                    obj("requestQrCodeAuthentication", "other_user_ids", new JSONArray()),
                    r -> {}));
        a.button(
            "Phone number",
            () ->
                a.form(
                    "Phone",
                    "+ country code",
                    "",
                    3,
                    "Continue",
                    s ->
                        a.call(
                            obj("setAuthenticationPhoneNumber", "phone_number", s.trim()), r -> {}),
                    this::authorize));
        a.button("Reset", this::reset);
        a.button("Updates", this::updates);
        break;
      case "authorizationStateWaitOtherDeviceConfirmation":
        a.screen("Link device", null);
        try {
          int n = a.dp(112);
          var matrix =
              new QRCodeWriter().encode(a.td.auth.optString("link"), BarcodeFormat.QR_CODE, n, n);
          Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
          for (int x = 0; x < n; x++)
            for (int y = 0; y < n; y++)
              bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
          ImageView qr = new ImageView(a);
          qr.setImageBitmap(bmp);
          qr.setContentDescription("Telegram login QR code");
          a.list.addView(qr, n, n);
          a.note("Telegram → Settings → Devices → Link Desktop Device");
        } catch (Exception e) {
          a.note("QR code unavailable");
        }
        a.button("Cancel", () -> a.call(obj("logOut"), r -> {}));
        break;
      case "authorizationStateWaitCode":
        a.form(
            "Login code",
            "Telegram code",
            "",
            18,
            "Verify",
            s -> a.call(obj("checkAuthenticationCode", "code", s.trim()), r -> {}),
            null);
        a.button("Resend", () -> a.call(obj("resendAuthenticationCode"), r -> a.toast("Requested")));
        break;
      case "authorizationStateWaitPassword":
        a.form(
            "Two-step login",
            "Password",
            "",
            129,
            "Unlock",
            s -> a.call(obj("checkAuthenticationPassword", "password", s), r -> {}),
            null);
        break;
      case "authorizationStateWaitEmailAddress":
        a.form(
            "Login email",
            "Email",
            "",
            33,
            "Continue",
            s -> a.call(obj("setAuthenticationEmailAddress", "email_address", s.trim()), r -> {}),
            null);
        break;
      case "authorizationStateWaitEmailCode":
        a.form(
            "Email code",
            "Code",
            "",
            18,
            "Verify",
            s ->
                a.call(
                    obj(
                        "checkAuthenticationEmailCode",
                        "code",
                        obj("emailAddressAuthenticationCode", "code", s.trim())),
                    r -> {}),
            null);
        break;
      case "authorizationStateReady":
        a.ready = true;
        a.td.send(obj("getMe"), me -> {
          a.selfId = me.optLong("id");
          a.premium = me.optBoolean("is_premium");
          if (a.design != null) a.design.selfId = a.selfId;
        });
        a.cache.tidyStorage();
        a.chatList.home();
        return;
      case "authorizationStateClosed":
        a.chat = 0;
        a.source = 0;
        a.title = null;
        a.screen("Signed out", null);
        a.button(
            "Sign in again",
            () -> {
              a.screen("Connecting…", null);
              a.td.restartAfterLogout();
            });
        a.button("Erase local data", this::reset);
        return;
      case "authorizationStateLoggingOut":
      case "authorizationStateClosing":
        a.screen("Signing out…", null);
        return;
      default:
        a.screen("Sign-in help", null);
        a.note("Complete account setup in Telegram on your phone first.");
    }
    if (type(a.td.auth)
        .matches(
            "authorizationStateWait(Code|Password|EmailAddress|EmailCode|Registration|PremiumPurchase)"))
      a.button("Cancel login", () -> a.call(obj("logOut"), r -> {}));
  }

  void updates() {
    a.startActivity(new Intent(a, UpdateActivity.class));
  }

  /** A settings row: round coloured badge, title and an optional grey caption. */
  TextView menuRow(int icon, int color, String title, String caption, Runnable action) {
    TextView t = Tiles.tile(a, a.list, title, 0xffffffff, 0xff202024, action);
    t.setGravity(Gravity.CENTER_VERTICAL);
    t.setCompoundDrawablePadding(a.dp(10));
    t.setCompoundDrawables(Tiles.badge(a, icon, color), null, null, null);
    return t;
  }

  void gap(int dp) {
    View v = new View(a);
    a.list.addView(v, new LinearLayout.LayoutParams(-1, a.dp(dp)));
  }

  void menu() {
    a.screen(null, a.chatList::home);
    a.list.setPadding(a.dp(14), a.dp(30), a.dp(14), a.dp(40));
    TextView menuTitle = a.label("Settings", 18, SKY);
    menuTitle.setTypeface(Typeface.DEFAULT_BOLD);
    menuRow(R.drawable.saved, 0xff2b95e9, "Saved Messages", null, a.chatList::saved);
    menuRow(
        R.drawable.emoji,
        0xff9b6cf0,
        "Double tap",
        null,
        a.reactions::quickReactionSetting);
    menuRow(R.drawable.trash, 0xffe5484d, "Clear cache", null, a.cache::cacheScreen);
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
            a.confirm(
                "End this Telegram session?",
                "Sign out",
                () -> a.call(obj("logOut"), r -> {}),
                this::menu));
    a.note("Unofficial Telegram client");
  }
}
