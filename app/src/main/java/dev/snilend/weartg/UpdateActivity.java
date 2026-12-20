package dev.snilend.weartg;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.Date;

public final class UpdateActivity extends WatchActivity
    implements SharedPreferences.OnSharedPreferenceChangeListener {
  private SharedPreferences p;
  private LinearLayout list;
  private WatchScroll scroll;
  private boolean settings, busy;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
    p = Updates.prefs(this);
    scroll = new WatchScroll(this);
    list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setGravity(Gravity.CENTER_HORIZONTAL);
    list.setPadding(dp(14), dp(40), dp(14), dp(44));
    scroll.addView(list);
    FrameLayout root = new FrameLayout(this);
    root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    root.addView(
        new ArcClock(this),
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    setContentView(root);
  }

  @Override
  public void onResume() {
    super.onResume();
    Updates.visible = true;
    p.registerOnSharedPreferenceChangeListener(this);
    show();
  }

  @Override
  public void onPause() {
    p.unregisterOnSharedPreferenceChangeListener(this);
    Updates.visible = false;
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    if (settings) page(false);
    else finish();
  }

  @Override
  public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
    if (!isDestroyed() && !settings) show();
  }

  @Override
  public boolean dispatchGenericMotionEvent(MotionEvent e) {
    if (e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        && e.getAction() == MotionEvent.ACTION_SCROLL) {
      scroll.rotary(-e.getAxisValue(MotionEvent.AXIS_SCROLL));
      return true;
    }
    return super.dispatchGenericMotionEvent(e);
  }

  private int dp(int n) {
    return Ui.px(this, n);
  }

  private TextView row(String text, int color, Runnable click) {
    if (click != null)
      return Tiles.tile(this, list, text, color, color == MainActivity.SKY ? MainActivity.INK : Tiles.PANEL, click);
    TextView t = Tiles.label(this, list, text, 13, color);
    t.setPadding(dp(10), dp(6), dp(10), dp(6));
    return t;
  }

  private void page(boolean value) {
    settings = value;
    show();
    scroll.scrollTo(0, 0);
  }

  private void run(int mode) {
    if (busy) return;
    busy = true;
    show();
    Context app = getApplicationContext();
    Updates.worker.execute(
        () -> {
          Updates.run(app, mode);
          runOnUiThread(
              () -> {
                busy = false;
                if (!isDestroyed()) show();
              });
        });
  }

  private void toggle(String key, String label, boolean def) {
    Tiles.toggle(
        this,
        list,
        label,
        p.getBoolean(key, def),
        on -> {
          p.edit().putBoolean(key, on).apply();
          if (key.equals("beta")) {
            Updates.abandon(this);
            Updates.clear(this);
            Updates.status(this, "Channel changed. Check for updates.");
          }
          Updates.schedule(this, true);
        });
  }

  private void cycle(String key, String label, int[] options, int def, String unit) {
    int value = p.getInt(key, def);
    Tiles.valueTile(
        this,
        list,
        label,
        value + unit,
        () -> {
          for (int i = 0; i < options.length; i++)
            if (value == options[i]) {
              p.edit().putInt(key, options[(i + 1) % options.length]).apply();
              break;
            }
          Updates.schedule(this, true);
          show();
        });
  }

  private void permission() {
    try {
      startActivity(
          new Intent(
              Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
              Uri.parse("package:" + getPackageName())));
    } catch (RuntimeException e) {
      Toast.makeText(this, "Run the one-time setup script on your computer", Toast.LENGTH_LONG)
          .show();
    }
  }

  private void show() {
    list.removeAllViews();
    TextView head =
        Tiles.label(
            this,
            list,
            settings ? "Update settings" : "WearTG " + Updates.installed(this).versionName,
            18,
            MainActivity.SKY);
    head.setTypeface(Typeface.DEFAULT_BOLD);
    if (settings) {
      toggle("auto", "Auto checks", true);
      cycle("hours", "Check every", new int[] {6, 12, 24, 48}, 12, " h");
      toggle("download", "Auto download", true);
      toggle("install", "Auto install", true);
      toggle("wifi", "Wi-Fi only", true);
      toggle("charging", "Install on charger only", true);
      cycle("battery", "Minimum battery", new int[] {20, 30, 40, 50, 60, 80}, 30, "%");
      toggle("beta", "Include beta", false);
      row(
          "Checks contact GitHub. Auto installs run while WearTG is closed. Manual installs can run"
              + " off charger. Signature checks are always on.",
          MainActivity.MUTED,
          null);
      return;
    }
    row(p.getString("status", "No checks yet"), MainActivity.MINT, null);
    boolean allowed = getPackageManager().canRequestPackageInstalls();
    boolean pending =
        p.contains("session")
            && !p.getBoolean("confirm", false)
            && System.currentTimeMillis() - p.getLong("started", 0) < 600000;
    if (!busy && !pending) {
      if (p.contains("code")) {
        String version = "Version " + p.getString("version", "");
        if (Updates.file(this).exists()) {
          if (allowed) row("Install " + version, MainActivity.SKY, () -> run(Updates.INSTALL));
        } else row("Download " + version, MainActivity.SKY, () -> run(Updates.DOWNLOAD));
      }
      if (!allowed) row("Allow installs", MainActivity.SKY, this::permission);
      row("Check now", Color.WHITE, () -> run(Updates.CHECK));
      Tiles.valueTile(
          this,
          list,
          "Settings",
          (p.getBoolean("beta", false) ? "Stable + beta" : "Stable")
              + " • "
              + (p.getBoolean("auto", true) ? "every " + p.getInt("hours", 12) + " h" : "manual"),
          () -> page(true));
    }
    if (!allowed)
      row(
          "If your watch has no install permission screen, use the one-time ADB setup.",
          MainActivity.MUTED,
          null);
    if (Build.VERSION.SDK_INT >= 33
        && !getSystemService(NotificationManager.class).areNotificationsEnabled())
      row(
          "Enable alerts",
          Color.WHITE,
          () -> requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 8));
    if (p.contains("checked"))
      row(
          "Last check "
              + java.text.DateFormat.getDateTimeInstance(3, 3)
                  .format(new Date(p.getLong("checked", 0))),
          MainActivity.MUTED,
          null);
    String notes = p.getString("notes", "");
    if (!notes.isEmpty()) {
      TextView n = Tiles.valueTile(this, list, "Release notes", notes, null);
      n.setMinHeight(0);
    }
  }
}
