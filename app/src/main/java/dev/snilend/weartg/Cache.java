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
import java.util.*;
import java.util.function.Consumer;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** Keeps downloaded and temporary files within their limits. */
final class Cache {
  final MainActivity a;

  Cache(MainActivity activity) {
    a = activity;
  }

  static final long CACHE_LIMIT = 20L << 20;
  boolean tidyPending;
  final Runnable tidy = this::tidyStorage;

  /** Trims soon after something was downloaded, once the file has been used. */
  void tidyLater() {
    if (tidyPending) return;
    tidyPending = true;
    a.ui.postDelayed(tidy, 40_000);
  }

  /** Downloaded and temporary files together stay under the limit; the oldest go first. */
  void tidyStorage() {
    tidyPending = false;
    a.ui.removeCallbacks(tidy);
    if (a.td == null) return;
    // And again while the app stays open.
    a.ui.postDelayed(tidy, 3_600_000L);
    expire(a.getCacheDir(), System.currentTimeMillis() - MAX_AGE);
    long own = size(a.getCacheDir());
    optimize(Math.max(0, CACHE_LIMIT - own), (int) (MAX_AGE / 1000), 30, r -> {});
  }

  /** Asks TDLib to delete downloaded files of every kind beyond these limits. */
  void optimize(long most, int age, int immune, Consumer<JSONObject> done) {
    JSONArray types = new JSONArray();
    for (String kind :
        new String[] {
          "Animation", "Audio", "Document", "Photo", "PhotoStory", "ProfilePhoto", "Sticker",
          "Thumbnail", "Video", "VideoNote", "VideoStory", "VoiceNote", "Wallpaper",
          "NotificationSound", "LivePhotoVideo", "SecretThumbnail", "Secret", "Unknown"
        }) types.put(obj("fileType" + kind));
    a.td.send(
        obj(
            "optimizeStorage",
            "size",
            most,
            "ttl",
            age,
            "count",
            100000,
            "immunity_delay",
            immune,
            "file_types",
            types),
        done);
  }

  void cacheScreen() {
    a.screen("Cache", a.account::menu);
    TextView sizes = a.note("…");
    a.td.send(
        obj("getStorageStatisticsFast"),
        r -> {
          if (a.isDestroyed() || type(r).equals("error")) return;
          sizes.setText(
              "Files "
                  + megabytes(r.optLong("files_size") + size(a.getCacheDir()))
                  + "\nChat database "
                  + megabytes(r.optLong("database_size")));
        });
    a.iconTile(
        R.drawable.trash,
        0xffe5484d,
        "Clear now",
        Color.WHITE,
        PANEL,
        () -> {
          // An attachment picked moments ago may still be uploading: leave those.
          expire(a.getCacheDir(), Long.MAX_VALUE);
          optimize(0, 0, 0, r -> {
            a.toast(type(r).equals("error") ? "Couldn’t clear" : "Cache cleared");
            if (!a.isDestroyed()) a.onBackPressed();
          });
        });
  }

  static String megabytes(long bytes) {
    return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
  }

  static final long UPLOAD_GRACE = 30 * 60_000L;
  static final long MAX_AGE = 12 * 3_600_000L;

  void expire(java.io.File file, long before) {
    if (file.isFile()) {
      boolean uploading =
          "attach".equals(file.getParentFile().getName())
              && System.currentTimeMillis() - file.lastModified() < UPLOAD_GRACE;
      if (file.lastModified() < before && !uploading && !file.equals(a.voice.reviewDraft))
        file.delete();
      return;
    }
    java.io.File[] inside = file.listFiles();
    if (inside != null) for (java.io.File f : inside) expire(f, before);
  }

  static long size(java.io.File file) {
    if (file.isFile()) return file.length();
    java.io.File[] inside = file.listFiles();
    long total = 0;
    if (inside != null) for (java.io.File f : inside) total += size(f);
    return total;
  }
}
