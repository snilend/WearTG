package dev.snilend.weartg;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.security.cert.CertificateFactory;
import java.util.concurrent.*;
import org.json.*;

final class Updates {
  static final int AUTO = 0, CHECK = 1, DOWNLOAD = 2, INSTALL = 3;
  static final String RESULT = "dev.snilend.weartg.INSTALL_RESULT";
  static final ExecutorService worker = Executors.newSingleThreadExecutor();
  static volatile boolean visible, manualActive;
  private static final int PERIODIC = 743, WAIT = 744, NOTICE = 745;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("updates", 0);
  }

  static File file(Context c) {
    return new File(c.getNoBackupFilesDir(), "update.apk");
  }

  static void status(Context c, String text) {
    prefs(c).edit().putString("status", text).apply();
  }

  static PackageInfo installed(Context c) {
    try {
      return c.getPackageManager()
          .getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    } catch (PackageManager.NameNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  static void schedule(Context c, boolean reset) {
    JobScheduler jobs = c.getSystemService(JobScheduler.class);
    SharedPreferences p = prefs(c);
    if (reset || !p.getBoolean("auto", true)) {
      jobs.cancel(PERIODIC);
      jobs.cancel(WAIT);
    }
    if (!p.getBoolean("auto", true) || jobs.getPendingJob(PERIODIC) != null) return;
    long interval = TimeUnit.HOURS.toMillis(p.getInt("hours", 12));
    int result =
        jobs.schedule(
            new JobInfo.Builder(PERIODIC, new ComponentName(c, UpdateJob.class))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(interval)
                .build());
    if (result != JobScheduler.RESULT_SUCCESS) status(c, "Scheduling blocked by watch");
  }

  private static void later(Context c, boolean charge) {
    SharedPreferences p = prefs(c);
    if (!p.getBoolean("auto", true)) return;
    JobScheduler jobs = c.getSystemService(JobScheduler.class);
    jobs.schedule(
        new JobInfo.Builder(WAIT, new ComponentName(c, UpdateJob.class))
            .setPersisted(true)
            .setMinimumLatency(TimeUnit.MINUTES.toMillis(15))
            .setRequiresCharging(charge)
            .setRequiredNetworkType(
                p.getBoolean("wifi", true)
                    ? JobInfo.NETWORK_TYPE_UNMETERED
                    : JobInfo.NETWORK_TYPE_ANY)
            .build());
  }

  static void notifyUser(Context c, String text, Intent action) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel(
            "updates", "WearTG updates", NotificationManager.IMPORTANCE_DEFAULT));
    if (!nm.areNotificationsEnabled()) return;
    if (action == null) action = new Intent(c, UpdateActivity.class);
    PendingIntent open =
        PendingIntent.getActivity(
            c, NOTICE, action, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    nm.notify(
        NOTICE,
        new Notification.Builder(c, "updates")
            .setSmallIcon(R.drawable.watch)
            .setContentTitle("WearTG update")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build());
  }

  static void clear(Context c) {
    file(c).delete();
    prefs(c)
        .edit()
        .remove("code")
        .remove("version")
        .remove("notes")
        .remove("proof")
        .remove("size")
        .remove("session")
        .remove("confirm")
        .remove("paused")
        .apply();
    c.getSystemService(NotificationManager.class).cancel(NOTICE);
    c.getSystemService(JobScheduler.class).cancel(WAIT);
  }

  private static boolean wifi(Context c) {
    ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
    NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
    return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
  }

  private static void validate(Context c, Release release, File apk, String proof)
      throws Exception {
    PackageInfo self = installed(c);
    android.content.pm.Signature[] signers = self.signingInfo.getApkContentsSigners();
    if (signers.length != 1 || release.code <= self.getLongVersionCode())
      throw new SecurityException();
    release.verify(
        apk,
        CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(signers[0].toByteArray()))
            .getPublicKey(),
        proof);
    PackageInfo next =
        c.getPackageManager()
            .getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
    if (next == null
        || !self.packageName.equals(next.packageName)
        || next.getLongVersionCode() != release.code
        || !release.version.equals(next.versionName)
        || next.signingInfo == null
        || !java.util.Arrays.equals(signers, next.signingInfo.getApkContentsSigners()))
      throw new SecurityException();
  }

  static void abandon(Context c) {
    SharedPreferences p = prefs(c);
    int id = p.getInt("session", -1);
    p.edit().remove("session").remove("confirm").apply();
    if (id >= 0)
      try {
        c.getPackageManager().getPackageInstaller().abandonSession(id);
      } catch (RuntimeException ignored) {
      }
    c.getSystemService(NotificationManager.class).cancel(NOTICE);
  }

  private static void install(Context c, boolean manual) throws Exception {
    PackageInstaller installer = c.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionParams params =
        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
    params.setAppPackageName(c.getPackageName());
    params.setSize(file(c).length());
    if (Build.VERSION.SDK_INT >= 31)
      params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
    int id = installer.createSession(params);
    boolean committed = false;
    try (PackageInstaller.Session session = installer.openSession(id)) {
      try (InputStream in = new FileInputStream(file(c));
          OutputStream out = session.openWrite("base.apk", 0, file(c).length())) {
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
        session.fsync(out);
      }
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      Intent result = new Intent(c, UpdateResult.class).setAction(RESULT);
      int flags =
          PendingIntent.FLAG_UPDATE_CURRENT
              | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
      PendingIntent callback = PendingIntent.getBroadcast(c, id, result, flags);
      manualActive = manual;
      prefs(c)
          .edit()
          .putInt("session", id)
          .putLong("started", System.currentTimeMillis())
          .remove("paused")
          .remove("confirm")
          .putString("status", "Installing…")
          .commit();
      session.commit(callback.getIntentSender());
      committed = true;
    } finally {
      if (!committed) {
        installer.abandonSession(id);
        prefs(c).edit().remove("session").apply();
      }
    }
  }

  // Serialized across interactive requests and persistent JobScheduler work.
  static boolean run(Context c, int mode) {
    SharedPreferences p = prefs(c);
    File tmp = new File(c.getNoBackupFilesDir(), "download.apk");
    try {
      if (mode == AUTO && !p.getBoolean("auto", true)) return false;
      if (p.contains("session")) {
        if (p.getBoolean("confirm", false) && mode != INSTALL) return false;
        if (!p.getBoolean("confirm", false)
            && System.currentTimeMillis() - p.getLong("started", 0) < 600000) return false;
        abandon(c);
      }
      long current = installed(c).getLongVersionCode();
      Release r;
      if (mode == INSTALL
          || mode == DOWNLOAD
          || (mode == AUTO
              && p.getInt("code", 0) > current
              && System.currentTimeMillis() - p.getLong("checked", 0)
                  < TimeUnit.HOURS.toMillis(p.getInt("hours", 12)))) {
        r =
            new Release(
                p.getInt("code", 0),
                p.getString("version", ""),
                p.getString("notes", ""),
                p.getLong("size", 0));
        if (r.code <= current) return false;
      } else {
        status(c, "Checking GitHub…");
        boolean beta = p.getBoolean("beta", false);
        JSONArray feed = new JSONArray(Release.text(Release.API, 2097152));
        if (beta != p.getBoolean("beta", false)) return false;
        r = Release.newest(feed, current, beta);
        p.edit().putLong("checked", System.currentTimeMillis()).apply();
        if (r == null) {
          clear(c);
          status(c, "No newer release");
          return false;
        }
        boolean fresh =
            p.getInt("code", 0) != r.code || !p.getString("version", "").equals(r.version);
        if (fresh) clear(c);
        p.edit()
            .putInt("code", r.code)
            .putString("version", r.version)
            .putLong("size", r.size)
            .putString("notes", r.notes)
            .apply();
        if (fresh && mode == AUTO && !p.getBoolean("download", true))
          notifyUser(c, "Version " + r.version + " is available", null);
      }
      if (mode == AUTO && !p.getBoolean("auto", true)) return false;
      if (mode == AUTO && Thread.currentThread().isInterrupted()) return true;
      if (!file(c).exists()) {
        if (mode < DOWNLOAD && !p.getBoolean("download", true)) {
          status(c, "Update available");
          return false;
        }
        if (p.getBoolean("wifi", true) && !wifi(c)) {
          status(c, "Waiting for Wi-Fi");
          later(c, false);
          return false;
        }
        status(c, "Downloading " + r.version + "…");
        String proof = Release.text(r.asset("WearTG.sig"), 4096).trim();
        try (FileOutputStream out = new FileOutputStream(tmp)) {
          Release.fetch(r.asset(r.apk()), out, r.size);
        }
        validate(c, r, tmp, proof);
        if (p.getInt("code", 0) != r.code) return false;
        if (!tmp.renameTo(file(c))) throw new IOException();
        p.edit().putString("proof", proof).apply();
        if (mode == AUTO && !p.getBoolean("install", true))
          notifyUser(c, "Verified update ready to install", null);
      } else validate(c, r, file(c), p.getString("proof", ""));
      boolean manual = mode == INSTALL;
      if (Thread.currentThread().isInterrupted()) return true;
      if (!manual
          && (mode != AUTO
              || !p.getBoolean("install", true)
              || !p.getBoolean("auto", true)
              || p.getBoolean("paused", false))) {
        status(c, "Verified • Ready to install");
        return false;
      }
      if (!c.getPackageManager().canRequestPackageInstalls()) {
        status(c, "Allow WearTG to install updates");
        if (mode == AUTO) notifyUser(c, "Allow updates in WearTG settings", null);
        return false;
      }
      BatteryManager battery = c.getSystemService(BatteryManager.class);
      if (battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
          < p.getInt("battery", 30)) {
        status(c, "Waiting for battery threshold");
        later(c, true);
        return false;
      }
      if (!manual && ((p.getBoolean("charging", true) && !battery.isCharging()) || visible)) {
        status(c, visible ? "Ready when WearTG is closed" : "Waiting for charger");
        later(c, p.getBoolean("charging", true));
        return false;
      }
      if (p.getInt("code", 0) == r.code) install(c, manual);
    } catch (SecurityException
        | java.security.GeneralSecurityException
        | IllegalArgumentException ex) {
      file(c).delete();
      status(c, "Update rejected. Check signature or permissions.");
    } catch (Exception ex) {
      status(c, "Update failed. Check network and storage, then retry.");
      return mode == AUTO;
    } finally {
      tmp.delete();
    }
    return false;
  }
}
