package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.child;
import static dev.snilend.weartg.Telegram.obj;
import static dev.snilend.weartg.Telegram.type;

import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONObject;

final class WatchImages {
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final ExecutorService DECODER =
      Executors.newFixedThreadPool(2, task -> new Thread(task, "Watch image decoder"));

  private static final class Preview {
    final JSONObject file;
    final int size;
    final String key;

    Preview(JSONObject file, int size) {
      this.file = file;
      this.size = size;
      int id = file.optInt("id");
      key = size + ":" + (id == 0 ? completedPath(file) : id);
    }
  }

  private final Telegram td;
  private final Map<ImageView, Preview> previews = new WeakHashMap<>();
  private final Map<String, Download> active = new HashMap<>();
  private final Set<ViewTreeObserver> observers = new HashSet<>();
  private final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>(2 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
          return bitmap.getAllocationByteCount();
        }
      };
  private final Rect visible = new Rect();
  private final Runnable scan = this::loadVisible;
  private boolean scanScheduled;
  private int generation;

  private final ViewTreeObserver.OnPreDrawListener preDraw =
      () -> {
        if (!previews.isEmpty()) scheduleScan();
        return true;
      };
  private final View.OnAttachStateChangeListener attachListener =
      new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View view) {
          observe(view);
          scheduleScan();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {}
      };

  WatchImages(Telegram td) {
    this.td = td;
  }

  void load(ImageView target, JSONObject file, int pixelSize) {
    if (file == null || (file.optInt("id") == 0 && completedPath(file).isEmpty())) return;
    if (!previews.containsKey(target)) target.addOnAttachStateChangeListener(attachListener);
    previews.put(target, new Preview(file, Math.max(1, Math.min(256, pixelSize))));
    if (target.isAttachedToWindow()) observe(target);
    scheduleScan();
  }

  void clear() {
    generation++;
    MAIN.removeCallbacks(scan);
    scanScheduled = false;
    for (ImageView view : previews.keySet()) view.removeOnAttachStateChangeListener(attachListener);
    previews.clear();
    for (ViewTreeObserver observer : observers) {
      if (observer.isAlive()) observer.removeOnPreDrawListener(preDraw);
    }
    observers.clear();
    for (Download download : active.values()) download.stop();
    active.clear();
    cache.evictAll();
  }

  private void observe(View view) {
    observers.removeIf(observer -> !observer.isAlive());
    ViewTreeObserver observer = view.getViewTreeObserver();
    if (observers.add(observer)) observer.addOnPreDrawListener(preDraw);
  }

  private void scheduleScan() {
    if (scanScheduled) return;
    scanScheduled = true;
    MAIN.post(scan);
  }

  private void loadVisible() {
    scanScheduled = false;
    for (ImageView view : new ArrayList<>(previews.keySet())) {
      if (view == null
          || !view.isAttachedToWindow()
          || !view.isShown()
          || view.getWindowVisibility() != View.VISIBLE
          || !view.getLocalVisibleRect(visible)) continue;
      Preview preview = previews.get(view);
      if (preview == null) continue;
      Bitmap bitmap = cache.get(preview.key);
      if (bitmap != null) {
        show(view, bitmap);
      } else if (active.size() < 3 && !active.containsKey(preview.key)) {
        start(preview);
      }
    }
  }

  private void show(ImageView view, Bitmap bitmap) {
    previews.remove(view);
    view.removeOnAttachStateChangeListener(attachListener);
    if (bitmap != null) view.setImageBitmap(bitmap);
  }

  private void start(Preview preview) {
    int ticket = generation;
    Download download =
        new Download(
            td,
            preview.file,
            4,
            25000,
            path -> {
              if (path == null) {
                finish(preview.key, ticket, null);
                return;
              }
              decode(path, preview.size, bitmap -> finish(preview.key, ticket, bitmap));
            });
    active.put(preview.key, download);
    download.start(true);
  }

  private void finish(String key, int ticket, Bitmap bitmap) {
    if (ticket != generation) return;
    active.remove(key);
    if (bitmap != null) cache.put(key, bitmap);
    for (ImageView view : new ArrayList<>(previews.keySet())) {
      Preview preview = previews.get(view);
      if (preview != null && preview.key.equals(key)) show(view, bitmap);
    }
    scheduleScan();
  }

  static void decode(String path, int maxEdge, Consumer<Bitmap> result) {
    DECODER.execute(
        () -> {
          Bitmap bitmap;
          try {
            bitmap =
                ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(new File(path)),
                    (decoder, info, source) -> {
                      int width = info.getSize().getWidth();
                      int height = info.getSize().getHeight();
                      int edge = Math.max(width, height);
                      if (edge > maxEdge) {
                        float scale = (float) maxEdge / edge;
                        decoder.setTargetSize(
                            Math.max(1, Math.round(width * scale)),
                            Math.max(1, Math.round(height * scale)));
                      }
                      decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
          } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
            bitmap = null;
          }
          Bitmap decoded = bitmap;
          MAIN.post(() -> result.accept(decoded));
        });
  }

  private static String completedPath(JSONObject file) {
    JSONObject local = child(file, "local");
    return local.optBoolean("is_downloading_completed") ? local.optString("path") : "";
  }

  static final class Download {
    private final Telegram td;
    private final JSONObject file;
    private final int id;
    private final int priority;
    private final long idleTimeout;
    private final Runnable poll = this::fetch;
    private Consumer<String> result;
    private long progressTime, downloaded, inactiveSince;

    Download(
        Telegram td, JSONObject file, int priority, long idleTimeout, Consumer<String> result) {
      this.td = td;
      this.file = file;
      this.id = file.optInt("id");
      this.priority = priority;
      this.idleTimeout = idleTimeout;
      this.result = result;
    }

    void start(boolean useLocal) {
      String path = completedPath(file);
      if (!path.isEmpty() && (useLocal || id == 0)) {
        finish(path);
      } else if (td == null || id == 0) {
        finish(null);
      } else {
        progressTime = SystemClock.elapsedRealtime();
        td.send(
            obj(
                "downloadFile",
                "file_id",
                id,
                "priority",
                priority,
                "offset",
                0,
                "limit",
                0,
                "synchronous",
                false),
            this::update);
      }
    }

    void stop() {
      result = null;
      MAIN.removeCallbacks(poll);
    }

    private void finish(String path) {
      Consumer<String> callback = result;
      stop();
      if (callback != null) callback.accept(path);
    }

    private void fetch() {
      if (result != null) td.send(obj("getFile", "file_id", id), this::update);
    }

    private void update(JSONObject state) {
      if (result == null) return;
      long now = SystemClock.elapsedRealtime();
      if ("file".equals(type(state))) {
        String path = completedPath(state);
        if (!path.isEmpty()) {
          finish(path);
          return;
        }
        JSONObject local = child(state, "local");
        boolean downloading = local.optBoolean("is_downloading_active");
        if (downloading) inactiveSince = 0;
        else if (inactiveSince == 0) inactiveSince = now;
        if (!downloading
            && (!local.optBoolean("can_be_downloaded") || now - inactiveSince > 3000)) {
          finish(null);
          return;
        }
        long bytes = local.optLong("downloaded_size");
        if (bytes > downloaded) {
          downloaded = bytes;
          progressTime = now;
        }
      } else if (!"error".equals(type(state)) || state.optInt("code") != 408) {
        finish(null);
        return;
      }
      if (now - progressTime >= idleTimeout) finish(null);
      else MAIN.postDelayed(poll, 1200);
    }
  }
}
