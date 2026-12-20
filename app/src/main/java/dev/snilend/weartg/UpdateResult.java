package dev.snilend.weartg;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInstaller;

public final class UpdateResult extends BroadcastReceiver {
  @Override
  public void onReceive(Context c, Intent intent) {
    if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
      Updates.clear(c);
      Updates.schedule(c, true);
      Updates.status(c, "Update installed");
      return;
    }
    if (!Updates.RESULT.equals(intent.getAction())) return;
    int session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
    if (session < 0 || session != Updates.prefs(c).getInt("session", -1)) return;
    int result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
    if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
      Updates.prefs(c).edit().putBoolean("confirm", true).apply();
      Updates.status(c, "Watch approval needed. Tap Install to continue.");
      if (confirm != null) {
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Updates.manualActive && Updates.visible) {
          try {
            c.startActivity(confirm);
            return;
          } catch (RuntimeException ignored) {
          }
        }
        Updates.notifyUser(c, "Tap to approve the WearTG update", confirm);
      }
      return;
    }
    Updates.prefs(c).edit().remove("session").remove("confirm").apply();
    if (result == PackageInstaller.STATUS_SUCCESS) {
      Updates.clear(c);
      Updates.status(c, "Update installed");
    } else {
      Updates.prefs(c).edit().putBoolean("paused", true).apply();
      Updates.status(
          c,
          result == PackageInstaller.STATUS_FAILURE_ABORTED
              ? "Install cancelled. Tap Install to retry."
              : "Watch blocked the install. Check permission and retry.");
    }
  }
}
