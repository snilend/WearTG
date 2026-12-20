package dev.snilend.weartg;

import android.media.MediaDataSource;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.io.RandomAccessFile;
import org.json.JSONObject;

/** An Android media extractor source backed by TDLib's verified on-disk file ranges. */
final class TelegramSource extends MediaDataSource {
  private static final long RANGE_BYTES = 4L * 1024 * 1024;
  private static final long RANGE_ALIGN = 64L * 1024;
  private static final long READ_TIMEOUT = 15_000;
  private static final long REQUEST_TIMEOUT = 4_000;
  private static final long POLL_INTERVAL = 180;

  private final Telegram telegram;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Object signal = new Object();
  private final int fileId;
  private final long size;
  private volatile boolean closed;

  // Android may call readAt from a binder thread. Only readAt changes these fields.
  private JSONObject file;
  private long verifiedStart;
  private long verifiedEnd;
  private long requestStart = -1;
  private long requestEnd = -1;
  private long requestTime;

  TelegramSource(Telegram telegram, JSONObject file) {
    this.telegram = telegram;
    fileId = file.optInt("id");
    size = file.optLong("size");
    update(file);
  }

  @Override
  public long getSize() {
    return size;
  }

  @Override
  public synchronized int readAt(long position, byte[] buffer, int offset, int count)
      throws IOException {
    if (count == 0) return 0;
    if (position < 0) throw new IOException("Invalid media offset");
    if (closed || position >= size) return -1;
    if (Looper.myLooper() == main.getLooper()) throw new IOException("Media read on UI thread");

    int wanted = (int) Math.min(count, size - position);
    long deadline = SystemClock.elapsedRealtime() + READ_TIMEOUT;
    while (!closed && SystemClock.elapsedRealtime() < deadline) {
      int available = available(position, wanted);
      if (available < wanted) {
        JSONObject prefix = query("getFileDownloadedPrefixSize", deadline, "offset", position);
        if (!"fileDownloadedPrefixSize".equals(Telegram.type(prefix))) {
          throw new IOException("Media range unavailable");
        }
        long length = Math.min(size - position, Math.max(0, prefix.optLong("size")));
        verifiedStart = position;
        verifiedEnd = position + length;
        available = available(position, wanted);
      }
      if (available == wanted) {
        String path = Telegram.child(file, "local").optString("path");
        if (!path.isEmpty()) {
          try (RandomAccessFile local = new RandomAccessFile(path, "r")) {
            local.seek(position);
            local.readFully(buffer, offset, wanted);
            return wanted;
          } catch (IOException ignored) {
            // TDLib may have moved the temporary file to its completed path.
            verifiedStart = 0;
            verifiedEnd = 0;
          }
        }
        update(query("getFile", deadline));
      } else {
        requestRange(position + available, position + wanted, deadline);
      }
      waitForProgress(deadline);
    }
    if (closed) return -1;
    throw new IOException("Timed out waiting for a media range");
  }

  private int available(long position, int wanted) {
    if (position < verifiedStart || position >= verifiedEnd) return 0;
    return (int) Math.min(wanted, verifiedEnd - position);
  }

  private void requestRange(long missing, long end, long deadline) throws IOException {
    long now = SystemClock.elapsedRealtime();
    if (missing >= requestStart && end <= requestEnd && now - requestTime < 4_000) return;

    requestStart = missing - missing % RANGE_ALIGN;
    requestEnd = Math.min(size, Math.max(end, requestStart + RANGE_BYTES));
    requestTime = now;
    JSONObject response =
        query(
            "downloadFile",
            deadline,
            "priority",
            32,
            "offset",
            requestStart,
            "limit",
            requestEnd - requestStart,
            "synchronous",
            false);
    if (!"file".equals(Telegram.type(response))) throw new IOException("Media download failed");
    update(response);
  }

  private void update(JSONObject latest) {
    if (latest.optInt("id") != fileId) return;
    file = latest;
    JSONObject local = Telegram.child(latest, "local");
    if (local.optBoolean("is_downloading_completed")) {
      verifiedStart = 0;
      verifiedEnd = size;
    } else {
      long start = Math.max(0, local.optLong("download_offset"));
      long prefix = Math.max(0, local.optLong("downloaded_prefix_size"));
      if (prefix > 0 && start < size && (verifiedEnd <= start || start + prefix >= verifiedEnd)) {
        verifiedStart = start;
        verifiedEnd = start + Math.min(size - start, prefix);
      }
    }
  }

  private JSONObject query(String type, long readDeadline, Object... fields) throws IOException {
    long deadline = Math.min(readDeadline, SystemClock.elapsedRealtime() + REQUEST_TIMEOUT);
    Object[] args = new Object[fields.length + 2];
    args[0] = "file_id";
    args[1] = fileId;
    System.arraycopy(fields, 0, args, 2, fields.length);
    Reply reply = new Reply();
    main.post(
        () -> {
          if (closed || SystemClock.elapsedRealtime() >= deadline) return;
          telegram.send(
              Telegram.obj(type, args),
              result -> {
                synchronized (signal) {
                  reply.result = result;
                  signal.notifyAll();
                }
              });
        });
    synchronized (signal) {
      while (!closed && reply.result == null && SystemClock.elapsedRealtime() < deadline) {
        waitOnSignal(deadline - SystemClock.elapsedRealtime());
      }
      return reply.result == null ? new JSONObject() : reply.result;
    }
  }

  private void waitForProgress(long deadline) throws IOException {
    synchronized (signal) {
      if (!closed) waitOnSignal(Math.min(POLL_INTERVAL, deadline - SystemClock.elapsedRealtime()));
    }
  }

  private void waitOnSignal(long millis) throws IOException {
    if (millis <= 0) return;
    try {
      signal.wait(millis);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while opening media", interrupted);
    }
  }

  @Override
  public void close() {
    synchronized (signal) {
      closed = true;
      signal.notifyAll();
    }
  }

  private static final class Reply {
    JSONObject result;
  }
}
