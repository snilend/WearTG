package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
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

/** Everything the plus button sends: files, media and location. */
final class Attachments {
  final MainActivity a;

  Attachments(MainActivity activity) {
    a = activity;
  }

  static JSONObject locationOf(JSONObject content) {
    switch (type(content)) {
      case "messageLocation":
        return child(content, "location");
      case "messageVenue":
        return child(child(content, "venue"), "location");
      default:
        return null;
    }
  }

  /** A location fills the round screen; its details and one action float along the bottom. */
  private MapCard mapPage(Runnable back, JSONObject where) {
    a.screen("Location", back);
    MapCard map = new MapCard(a, where);
    ((android.widget.FrameLayout) MainActivity.contentOf(a.scroll))
        .addView(map, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
    return map;
  }

  private TextView mapNote(String text) {
    TextView note = a.design.text(text, 12, Color.WHITE, false);
    note.setSingleLine(false);
    note.setMaxLines(2);
    note.setGravity(android.view.Gravity.CENTER);
    note.setMaxWidth(a.dp(150));
    note.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4));
    note.setBackground(a.design.shape(0xe6000000, 14));
    android.widget.FrameLayout.LayoutParams lp =
        new android.widget.FrameLayout.LayoutParams(
            -2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
    lp.bottomMargin = a.dp(62);
    ((android.widget.FrameLayout) MainActivity.contentOf(a.scroll)).addView(note, lp);
    return note;
  }

  private void mapAction(int icon, String name, int color, Runnable run) {
    ImageButton button = a.design.icon(icon, name, 48, color, run);
    GradientDrawable disc = new GradientDrawable();
    disc.setShape(GradientDrawable.OVAL);
    disc.setColor(color);
    button.setBackground(disc);
    button.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12));
    android.widget.FrameLayout.LayoutParams lp =
        new android.widget.FrameLayout.LayoutParams(
            a.dp(48), a.dp(48), android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
    lp.bottomMargin = a.dp(8);
    ((android.widget.FrameLayout) MainActivity.contentOf(a.scroll)).addView(button, lp);
  }

  void locationScreen(JSONObject m) {
    JSONObject content = child(m, "content");
    JSONObject where = locationOf(content);
    if (where == null) return;
    mapPage(a::latest, where);
    String venue = child(content, "venue").optString("title");
    mapNote(
        venue.isEmpty()
            ? String.format(Locale.ROOT, "%.5f, %.5f", where.optDouble("latitude"), where.optDouble("longitude"))
            : venue);
    mapAction(R.drawable.more, "Message actions", 0xff3a3a40, () -> a.conversation.actions(m));
  }

  static final long MAX_FILE = 20L << 20;

  /** Wear OS has no system document picker (only stubs that show an error): use the built-in browser. */
  void pickFile() {
    fileBrowser();
  }

  static final int MEDIA_PERMISSION = 41;

  boolean mediaAllowed() {
    if (android.os.Build.VERSION.SDK_INT < 33) return true;
    for (String p :
        new String[] {
          android.Manifest.permission.READ_MEDIA_IMAGES,
          android.Manifest.permission.READ_MEDIA_VIDEO,
          android.Manifest.permission.READ_MEDIA_AUDIO
        })
      if (a.checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
    return true;
  }

  /** Built-in browser: photos, videos and audio from the watch, plus the app's own "send" folder. */
  void fileBrowser() {
    a.screen("File", this::attachments);
    if (!mediaAllowed()) {
      a.note("Allow access to media on the watch to attach files from it.");
      a.primary(
          "Allow",
          () ->
              a.requestPermissions(
                  new String[] {
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_AUDIO
                  },
                  MEDIA_PERMISSION));
      return;
    }
    a.iconTile(R.drawable.image, 0xff2b95e9, "Photos", Color.WHITE, PANEL, () -> mediaList("Photos", android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
    a.iconTile(R.drawable.play_media, 0xfff0932b, "Videos", Color.WHITE, PANEL, () -> mediaList("Videos", android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI));
    a.iconTile(R.drawable.note, 0xff9b6cf0, "Audio", Color.WHITE, PANEL, () -> mediaList("Audio", android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI));
    a.iconTile(R.drawable.saved, 0xff34c38f, "Send folder", Color.WHITE, PANEL, this::sendFolder);
  }

  static String sizeText(long bytes) {
    return bytes >= 1 << 20
        ? String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        : Math.max(1, bytes / 1024) + " KB";
  }

  void mediaList(String heading, android.net.Uri collection) {
    String kind = heading.equals("Photos") ? "photo" : heading.equals("Videos") ? "video" : "audio";
    a.screen(heading, this::fileBrowser);
    TextView status = a.note("Loading…");
    new Thread(
            () -> {
              java.util.List<Object[]> found = new ArrayList<>();
              try (android.database.Cursor c =
                  a.getContentResolver()
                      .query(
                          collection,
                          new String[] {
                            android.provider.MediaStore.MediaColumns._ID,
                            android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                            android.provider.MediaStore.MediaColumns.SIZE
                          },
                          null,
                          null,
                          android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && found.size() < 40)
                  found.add(
                      new Object[] {
                        android.content.ContentUris.withAppendedId(collection, c.getLong(0)),
                        c.getString(1),
                        c.getLong(2)
                      });
              } catch (RuntimeException ignored) {
              }
              a.ui.post(
                  () -> {
                    if (a.isDestroyed()) return;
                    if (found.isEmpty()) {
                      status.setText("Nothing here yet");
                      return;
                    }
                    status.setVisibility(View.GONE);
                    java.util.List<ImageView> faces = new ArrayList<>();
                    for (Object[] f : found) {
                      LinearLayout row = a.design.line(false);
                      row.setGravity(Gravity.CENTER_VERTICAL);
                      row.setPadding(a.dp(8), a.dp(6), a.dp(14), a.dp(6));
                      GradientDrawable card = new GradientDrawable();
                      card.setColor(PANEL);
                      card.setCornerRadius(a.dp(26));
                      row.setBackground(card);
                      ImageView face = new ImageView(a);
                      face.setScaleType(ImageView.ScaleType.CENTER_CROP);
                      GradientDrawable box = new GradientDrawable();
                      box.setColor(0xff2f2f34);
                      box.setCornerRadius(a.dp(18));
                      face.setBackground(box);
                      face.setClipToOutline(true);
                      face.setImageResource(heading.equals("Audio") ? R.drawable.note : R.drawable.image);
                      face.setColorFilter(0xff8a8a93);
                      face.setPadding(a.dp(11), a.dp(11), a.dp(11), a.dp(11));
                      row.addView(face, a.dp(44), a.dp(44));
                      faces.add(face);
                      TextView label = new TextView(a);
                      label.setText(f[1] + "\n" + sizeText((Long) f[2]));
                      Ui.size(label, 12);
                      label.setTextColor(Color.WHITE);
                      label.setMaxLines(3);
                      label.setEllipsize(TextUtils.TruncateAt.END);
                      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                      lp.leftMargin = a.dp(10);
                      row.addView(label, lp);
                      android.net.Uri uri = (android.net.Uri) f[0];
                      row.setOnClickListener(v -> sendUri(uri, kind));
                      LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                      rp.bottomMargin = a.dp(4);
                      a.list.addView(row, rp);
                    }
                    // Previews are decoded one by one in the background and dropped in as they arrive.
                    new Thread(
                            () -> {
                              int size = a.dp(44);
                              for (int i = 0; i < found.size() && !a.isDestroyed(); i++) {
                                try {
                                  android.graphics.Bitmap bmp =
                                      a.getContentResolver()
                                          .loadThumbnail((android.net.Uri) found.get(i)[0], new android.util.Size(size * 2, size * 2), null);
                                  ImageView target = faces.get(i);
                                  a.ui.post(
                                      () -> {
                                        target.setPadding(0, 0, 0, 0);
                                        target.clearColorFilter();
                                        target.setImageBitmap(bmp);
                                      });
                                } catch (java.io.IOException | RuntimeException ignored) {
                                }
                              }
                            })
                        .start();
                  });
            })
        .start();
  }

  void sendFolder() {
    a.screen("Send folder", this::fileBrowser);
    java.io.File dir = a.getExternalFilesDir("send");
    java.io.File[] files = dir == null ? null : dir.listFiles();
    if (files == null || files.length == 0) {
      a.note("Put files into Android/data/dev.snilend.weartg/files/send on the watch (for example with adb push), then open this list again.");
      return;
    }
    for (java.io.File f : files)
      if (f.isFile())
        Tiles.valueTile(a, a.list, f.getName(), sizeText(f.length()), () -> sendUri(android.net.Uri.fromFile(f), "document"));
  }

  /** Copies the chosen file to the app cache and sends it as a document to the open chat. */
  void sendUri(android.net.Uri uri, String kind) {
    long target = a.chat, reply = a.replyId;
    a.toast("Preparing file…");
    new Thread(
            () -> {
              String name = uri.getLastPathSegment() == null ? "file" : uri.getLastPathSegment();
              long size = -1;
              try (android.database.Cursor c =
                  a.getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                  int n = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                  int s = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                  if (n >= 0 && c.getString(n) != null) name = c.getString(n);
                  if (s >= 0 && !c.isNull(s)) size = c.getLong(s);
                }
              } catch (RuntimeException ignored) {
              }
              int dot = name.lastIndexOf('.');
              String ext =
                  dot > 0 && name.length() - dot <= 6
                      ? name.substring(dot).replaceAll("[^A-Za-z0-9.]", "")
                      : "";
              name = "attach-" + System.currentTimeMillis() + ext;
              if (size > MAX_FILE) {
                a.ui.post(() -> a.toast("File is too large for the watch (20 MB max)"));
                return;
              }
              java.io.File dir = new java.io.File(a.getCacheDir(), "attach");
              dir.mkdirs();
              java.io.File out = new java.io.File(dir, name);
              try (java.io.InputStream in = a.getContentResolver().openInputStream(uri);
                  java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                if (in == null) throw new java.io.IOException("no stream");
                byte[] buffer = new byte[16384];
                long total = 0;
                for (int n; (n = in.read(buffer)) > 0; ) {
                  total += n;
                  if (total > MAX_FILE) throw new java.io.IOException("too large");
                  os.write(buffer, 0, n);
                }
              } catch (java.io.IOException | RuntimeException e) {
                out.delete();
                a.ui.post(() -> a.toast("Couldn't read that file"));
                return;
              }
              a.ui.post(
                  () -> {
                    if (a.isDestroyed() || a.chat != target) return;
                    JSONObject typed = Requests.media(kind, out.getAbsolutePath());
                    a.send(
                        reply,
                        typed,
                        kind.equals("document") ? null : Requests.document(out.getAbsolutePath()));
                  });
            })
        .start();
  }

  void attachments() {
    a.screen("Message", a::latest);
    a.iconTile(R.drawable.sticker, 0xfff0932b, "Stickers", Color.WHITE, PANEL, () -> a.composer.stickers(a.replyId));
    a.iconTile(R.drawable.file, 0xff2b95e9, "File", Color.WHITE, PANEL, this::pickFile);
    a.iconTile(R.drawable.place, 0xff34c38f, "Location", Color.WHITE, PANEL, this::shareLocation);
  }

  static final int LOCATION_PERMISSION = 13;
  android.os.CancellationSignal locating;

  /** Leaving the location screen stops the search for a position. */
  void stopLocating() {
    if (locating == null) return;
    locating.cancel();
    locating = null;
  }

  boolean locationAllowed() {
    return a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
        == android.content.pm.PackageManager.PERMISSION_GRANTED;
  }

  /** Finds the watch's position and shows it; nothing is sent until Send is tapped. */
  void shareLocation() {
    a.screen("Location", this::attachments);
    if (!locationAllowed()) {
      a.note("Allow precise location to share where you are.");
      a.primary(
          "Allow",
          () ->
              a.requestPermissions(
                  new String[] {
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION
                  },
                  LOCATION_PERMISSION));
      return;
    }
    MapCard map = mapPage(this::attachments, new JSONObject());
    map.pinned(false);
    TextView status = mapNote("Finding your position…");
    android.widget.FrameLayout root = (android.widget.FrameLayout) MainActivity.contentOf(a.scroll);
    // A spinner over the map takes every touch until there is something to act on.
    android.widget.FrameLayout cover = new android.widget.FrameLayout(a);
    cover.setClickable(true);
    cover.setLongClickable(true);
    Spinner busy = new Spinner(a);
    cover.addView(busy, new android.widget.FrameLayout.LayoutParams(a.dp(40), a.dp(40), android.view.Gravity.CENTER));
    root.addView(cover, -1, -1);
    Runnable settled = () -> root.removeView(cover);
    android.location.LocationManager places = a.getSystemService(android.location.LocationManager.class);
    List<String> providers = new ArrayList<>();
    for (String each : new String[] {"fused", "gps", "network"})
      if (places.getAllProviders().contains(each) && places.isProviderEnabled(each)) providers.add(each);
    if (providers.isEmpty()) {
      status.setText("Location is off. Turn it on in the watch settings.");
      return;
    }
    stopLocating();
    android.os.CancellationSignal signal = new android.os.CancellationSignal();
    locating = signal;
    int token = a.page;
    long reply = a.replyId;
    a.ui.postDelayed(
        () -> {
          if (locating != signal) return;
          signal.cancel();
          locating = null;
          if (token != a.page) return;
          settled.run();
          status.setText("No position yet. Try near a window.");
          mapAction(R.drawable.refresh, "Try again", 0xff3a3a40, () -> {
            a.replacePage = true;
            shareLocation();
          });
        },
        30_000);
    // Ask every source at once: whichever answers first wins. A single one can stay silent.
    Consumer<android.location.Location> answered =
        found -> {
          if (locating != signal || found == null) return;
          locating = null;
          signal.cancel();
          if (token != a.page || a.isDestroyed()) return;
          settled.run();
          map.pinned(true);
          status.setText("Accurate to " + Math.round(found.getAccuracy()) + " m");
          mapAction(
              R.drawable.send,
              "Send",
              0xff189af7,
              () ->
                  a.send(
                      reply,
                      Requests.location(
                          found.getLatitude(), found.getLongitude(), found.getAccuracy())));
        };
    try {
      for (String provider : providers)
        places.getCurrentLocation(provider, signal, a.getMainExecutor(), answered::accept);
    } catch (SecurityException refused) {
      settled.run();
      status.setText("Location permission was refused.");
    }
  }
}
