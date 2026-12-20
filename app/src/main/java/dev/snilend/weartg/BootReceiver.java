package dev.snilend.weartg;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the optional message listener after boot or an app update. */
public final class BootReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (NotifyService.enabled(context)) NotifyService.sync(context);
  }
}
