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

public final class UpdateActivity extends Activity
    implements SharedPreferences.OnSharedPreferenceChangeListener {
  private SharedPreferences p;
  private LinearLayout list;
  private ScrollView scroll;
  private boolean settings, busy;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
    p = Updates.prefs(this);
    scroll = new ScrollView(this);
    list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setGravity(Gravity.CENTER_HORIZONTAL);
    list.setPadding(dp(18), dp(23), dp(18), dp(38));
    scroll.addView(list);
    setContentView(scroll);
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
  public boolean onGenericMotionEvent(MotionEvent e) {
    if (e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        && e.getAction() == MotionEvent.ACTION_SCROLL) {
      scroll.scrollBy(
          0,
          Math.round(
              -e.getAxisValue(MotionEvent.AXIS_SCROLL)
                  * ViewConfiguration.get(this).getScaledVerticalScrollFactor()));
      return true;
    }
    return super.onGenericMotionEvent(e);
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private void row(String text, int color, Runnable click) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setGravity(Gravity.CENTER);
    t.setTextColor(color);
    t.setTextSize(click == null ? 13 : 15);
    t.setPadding(dp(8), dp(7), dp(8), dp(7));
    if (click != null) {
      t.setMinHeight(dp(48));
      t.setFilterTouchesWhenObscured(true);
      GradientDrawable shape = new GradientDrawable();
      shape.setColor(color == MainActivity.SKY ? MainActivity.INK : MainActivity.PANEL);
      shape.setCornerRadius(dp(22));
      t.setBackground(
          new RippleDrawable(android.content.res.ColorStateList.valueOf(0x447adaff), shape, null));
      t.setOnClickListener(v -> click.run());
    }
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(4);
    list.addView(t, lp);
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
    boolean value = p.getBoolean(key, def);
    row(
        label + " · " + (value ? "On" : "Off"),
        value ? MainActivity.MINT : Color.WHITE,
        () -> {
          p.edit().putBoolean(key, !value).apply();
          if (key.equals("beta")) {
            Updates.abandon(this);
            Updates.clear(this);
            Updates.status(this, "Channel changed. Check for updates.");
          }
          Updates.schedule(this, true);
          show();
        });
  }

  private void cycle(String key, String label, int[] options, int def, String unit) {
    int value = p.getInt(key, def);
    row(
        label + " " + value + unit,
        Color.WHITE,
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
    row(
        settings ? "Update settings" : "WearTG " + Updates.installed(this).versionName,
        MainActivity.SKY,
        this::onBackPressed);
    if (settings) {
      toggle("auto", "Auto checks", true);
      cycle("hours", "Every", new int[] {6, 12, 24, 48}, 12, " h");
      toggle("download", "Auto download", true);
      toggle("install", "Auto install", true);
      toggle("wifi", "Wi-Fi only", true);
      toggle("charging", "Install on charger only", true);
      cycle("battery", "Min battery", new int[] {20, 30, 40, 50, 60, 80}, 30, "%");
      toggle("beta", "Include beta", false);
      row(
          "Checks contact GitHub. Auto installs run while WearTG is closed. Manual installs can run"
              + " off charger. Signature checks are always on.",
          MainActivity.MUTED,
          null);
      row("Done", MainActivity.SKY, () -> page(false));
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
        row("Version " + p.getString("version", ""), Color.WHITE, null);
        if (Updates.file(this).exists()) {
          if (allowed) row("Install update", MainActivity.SKY, () -> run(Updates.INSTALL));
        } else row("Download", MainActivity.SKY, () -> run(Updates.DOWNLOAD));
      }
      if (!allowed) row("Allow installs", MainActivity.SKY, this::permission);
      row("Check now", MainActivity.SKY, () -> run(Updates.CHECK));
      row("Settings", Color.WHITE, () -> page(true));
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
    row(
        (p.getBoolean("beta", false) ? "Stable + beta" : "Stable")
            + " • "
            + (p.getBoolean("auto", true) ? "Every " + p.getInt("hours", 12) + " h" : "Manual"),
        MainActivity.MUTED,
        null);
    if (p.contains("checked"))
      row(
          "Last check\n"
              + java.text.DateFormat.getDateTimeInstance(3, 3)
                  .format(new Date(p.getLong("checked", 0))),
          MainActivity.MUTED,
          null);
    String notes = p.getString("notes", "");
    if (!notes.isEmpty()) row("Release notes\n" + notes, Color.WHITE, null);
    row("Back", Color.WHITE, this::finish);
  }
}
