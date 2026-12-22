package dev.snilend.weartg;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.GestureDetector;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Surface;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONObject;

final class WatchPlayer extends FrameLayout {
  private static final int ACCENT = 0xff8ad9ff;
  private static final int MUTED = 0xffa4afbd;
  private static final int PROGRESS_STEPS = 1_000;
  private static final int SKIP_MS = 10_000;
  private static final AudioAttributes MEDIA_AUDIO =
      new AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
          .build();

  private final Telegram telegram;
  private final JSONObject file;
  private final boolean audioOnly;
  private final boolean videoNote;
  private final boolean round;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final HandlerThread playbackThread = new HandlerThread("Watch playback");
  private final Handler playback;
  private final AudioManager audioManager;
  private final AudioFocusRequest focusRequest;
  private final AccessibilityManager accessibility;
  private final TextureView video;
  private final FrameLayout controls;
  private final LinearLayout header;
  private final LinearLayout transport;
  private final FrameLayout timeline;
  private final LinearLayout notice;
  private final TextView status;
  private final TextView elapsed;
  private final TextView total;
  private final TextView hint;
  private final TextView retry;
  private final ProgressBar busy;
  private final SeekBar scrubber;
  private final Glyph play;
  private final Glyph backward;
  private final Glyph forward;
  private final Runnable tick = this::updatePosition;
  private final Runnable hide = () -> showControls(false);
  private final Runnable seek = this::commitSeek;
  private final Runnable pollDownload = this::pollFullDownload;
  private final Runnable clearHint = () -> hintText("");

  private volatile Surface surface;
  private volatile String lastError = "";
  private Attempt attempt;
  private int generation;
  private int videoWidth;
  private int videoHeight;
  private boolean prepared;
  private boolean playing;
  private boolean wanted;
  private boolean focused;
  private boolean focusRegistered;
  private boolean resumeOnFocus;
  private boolean scrubbing;
  private boolean seeking;
  private boolean buffering;
  private boolean disposed;
  private long duration;
  private long position;
  private long pendingSeek = -1;
  private long resumePosition;
  private boolean downloading;
  private boolean ownsFullDownload;
  private long downloadBytes;
  private long downloadProgressAt;

  WatchPlayer(
      Activity activity,
      Telegram telegram,
      JSONObject file,
      String label,
      boolean audioOnly,
      Runnable close) {
    super(activity);
    this.telegram = telegram;
    this.file = file;
    this.audioOnly = audioOnly;
    videoNote = !audioOnly && "Video note".equalsIgnoreCase(label);
    round = getResources().getConfiguration().isScreenRound();
    audioManager = activity.getSystemService(AudioManager.class);
    accessibility = activity.getSystemService(AccessibilityManager.class);
    focusRequest =
        new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(MEDIA_AUDIO)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(this::focusChanged, main)
            .build();
    playbackThread.start();
    playback = new Handler(playbackThread.getLooper());

    setBackgroundColor(Color.BLACK);
    setClickable(true);
    setFilterTouchesWhenObscured(true);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    if (audioOnly) {
      video = null;
    } else {
      setContentDescription("Show playback controls");
      video = new TextureView(activity);
      video.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      addView(video, new LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));
      if (videoNote) {
        video.setOutlineProvider(
            new ViewOutlineProvider() {
              @Override
              public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
              }
            });
        video.setClipToOutline(true);
      }
      video.setSurfaceTextureListener(
          new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
              if (disposed) return;
              surface = new Surface(texture);
              attachSurface();
            }

            @Override
            public void onSurfaceTextureSizeChanged(
                SurfaceTexture texture, int width, int height) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
              Surface detached = surface;
              surface = null;
              if (disposed || detached == null) return true;
              attachSurface();
              playback.post(
                  () -> {
                    detached.release();
                    texture.release();
                  });
              return false;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
          });
    }

    controls = new FrameLayout(activity);
    if (!audioOnly) {
      controls.setBackground(
          new GradientDrawable(
              GradientDrawable.Orientation.TOP_BOTTOM,
              new int[] {0xd9000000, 0x66000000, 0x44000000, 0xe6000000}));
    }
    if (!audioOnly) zoomGestures(activity);
    addView(controls, new LayoutParams(MATCH_PARENT, MATCH_PARENT));

    header = new LinearLayout(activity);
    Glyph back = new Glyph(Icon.BACK, 0, ACCENT);
    back.setContentDescription("Close player");
    back.setOnClickListener(v -> close.run());
    ArcPanel band = new ArcPanel(activity, true, label);
    band.bare();
    controls.addView(band, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP | Gravity.START));
    back.setRotation(band.avatarDegrees());
    PointF backAt = ArcPanel.at(activity, true, band.avatarDegrees());
    LayoutParams backSize = new LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.START);
    backSize.leftMargin = Math.round(backAt.x - dp(17));
    backSize.topMargin = Math.round(backAt.y - dp(17));
    controls.addView(back, backSize);

    transport = new LinearLayout(activity);
    transport.setGravity(Gravity.CENTER);
    backward = new Glyph(Icon.REWIND, 0xaf242c35, Color.WHITE);
    backward.setContentDescription("Back 10 seconds");
    backward.setOnClickListener(v -> seekBy(-SKIP_MS, false));
    transport.addView(backward, new LinearLayout.LayoutParams(dp(44), dp(44)));
    play = new Glyph(Icon.PLAY, ACCENT, 0xff071822);
    play.setOnClickListener(v -> togglePlayback());
    LinearLayout.LayoutParams playSize = new LinearLayout.LayoutParams(dp(56), dp(56));
    playSize.setMargins(dp(8), 0, dp(8), 0);
    transport.addView(play, playSize);
    forward = new Glyph(Icon.FORWARD, 0xaf242c35, Color.WHITE);
    forward.setContentDescription("Forward 10 seconds");
    forward.setOnClickListener(v -> seekBy(SKIP_MS, false));
    transport.addView(forward, new LinearLayout.LayoutParams(dp(44), dp(44)));
    controls.addView(transport, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER));

    timeline = new FrameLayout(activity);
    scrubber = new ArcSeek(activity);
    scrubber.setContentDescription("Playback position");
    scrubber.setMax(PROGRESS_STEPS);
    scrubber.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          @Override
          public void onStartTrackingTouch(SeekBar bar) {
            scrubbing = true;
            main.removeCallbacks(hide);
          }

          @Override
          public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
            if (!fromUser || !prepared || duration <= 0) return;
            long target = value * duration / PROGRESS_STEPS;
            if (scrubbing) elapsed.setText(formatTime(target));
            else seekTo(target, false);
          }

          @Override
          public void onStopTrackingTouch(SeekBar bar) {
            scrubbing = false;
            seekTo(bar.getProgress() * duration / PROGRESS_STEPS, false);
          }
        });
    timeline.addView(scrubber, new LayoutParams(MATCH_PARENT, MATCH_PARENT));
    elapsed = text("0:00", 11, Color.WHITE);
    total = text("0:00", 11, MUTED);
    elapsed.setFontFeatureSettings("tnum");
    total.setFontFeatureSettings("tnum");
    float orbitPx = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) * .5f;
    float track = orbitPx - dp(12);
    double edge = Math.toRadians(ArcSeek.HALF + 2);
    for (int end = 0; end < 2; end++) {
      TextView t = end == 0 ? elapsed : total;
      float x = orbitPx + (end == 0 ? -1 : 1) * track * (float) Math.sin(edge);
      float y = orbitPx + track * (float) Math.cos(edge) - dp(20);
      LayoutParams lp = new LayoutParams(dp(40), WRAP_CONTENT, Gravity.TOP | Gravity.START);
      lp.leftMargin = Math.round(x - dp(20));
      lp.topMargin = Math.round(y);
      t.setGravity(Gravity.CENTER);
      timeline.addView(t, lp);
    }
    controls.addView(timeline, new LayoutParams(MATCH_PARENT, MATCH_PARENT));

    hint = text("", 11, ACCENT);
    controls.addView(
        hint, new LayoutParams(dp(150), WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

    notice = new LinearLayout(activity);
    notice.setOrientation(LinearLayout.VERTICAL);
    notice.setGravity(Gravity.CENTER);
    busy = new ProgressBar(activity);
    busy.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
    notice.addView(busy, new LinearLayout.LayoutParams(dp(23), dp(23)));
    status = text("", 13, Color.WHITE);
    LinearLayout.LayoutParams statusSize =
        new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
    statusSize.topMargin = dp(8);
    notice.addView(status, statusSize);
    retry = text("Retry", 14, ACCENT);
    retry.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    retry.setBackground(pill(0xff202d37));
    retry.setFilterTouchesWhenObscured(true);
    retry.setOnClickListener(v -> begin());
    LinearLayout.LayoutParams retrySize = new LinearLayout.LayoutParams(dp(86), dp(42));
    retrySize.topMargin = dp(9);
    notice.addView(retry, retrySize);
    controls.addView(notice, new LayoutParams(dp(145), WRAP_CONTENT, Gravity.CENTER));
    begin();
  }

  @Override
  protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    super.onSizeChanged(width, height, oldWidth, oldHeight);
    int diameter = Math.min(width, height);
    LayoutParams row = (LayoutParams) transport.getLayoutParams();
    row.topMargin = round ? -dp(6) : 0;
    transport.setLayoutParams(row);
    int lift = dp(60);
    LayoutParams feedback = (LayoutParams) hint.getLayoutParams();
    feedback.bottomMargin = lift;
    hint.setLayoutParams(feedback);
    fitVideo();
  }

  void rotary(float steps) {
    if (Float.isFinite(steps) && steps != 0) seekBy(Math.round(steps * 5_000), true);
  }

  void pausePlayback() {
    if (disposed) return;
    wanted = false;
    resumeOnFocus = false;
    stopPlaying();
    abandonFocus();
  }

  void dispose() {
    if (disposed) return;
    pausePlayback();
    cancelFullDownload();
    disposed = true;
    generation++;
    main.removeCallbacksAndMessages(null);
    releaseAttempt();
    Surface oldSurface = surface;
    surface = null;
    if (oldSurface != null) playback.post(oldSurface::release);
    playbackThread.quitSafely();
  }

  private void begin() {
    if (disposed) return;
    releaseAttempt();
    generation++;
    downloading = false;
    main.removeCallbacks(pollDownload);
    main.removeCallbacks(seek);
    main.removeCallbacks(tick);
    wanted = true;
    prepared = false;
    playing = false;
    scrubbing = false;
    seeking = false;
    buffering = false;
    pendingSeek = -1;
    position = 0;
    duration = 0;
    resumePosition = 0;
    loading(audioOnly ? "Opening audio…" : "Opening video…");
    String path = localPath(file);
    if (!path.isEmpty()) open(path, false);
    else if (file.optInt("id") > 0 && file.optLong("size") > 0) open("", true);
    else startFullDownload();
  }

  private void open(String path, boolean progressive) {
    Attempt active = new Attempt(path, progressive);
    attempt = active;
    playback.post(active::open);
  }

  private void attachSurface() {
    if (attempt != null) attempt.use(player -> player.setSurface(surface));
  }

  private void fitVideo() {
    if (video == null || videoWidth <= 0 || videoHeight <= 0 || getWidth() <= 0 || getHeight() <= 0)
      return;
    double fit = Math.min((double) getWidth() / videoWidth, (double) getHeight() / videoHeight);
    if (round && !videoNote) {
      fit = (Math.min(getWidth(), getHeight()) - dp(4)) / Math.hypot(videoWidth, videoHeight);
    }
    if (videoNote) {
      int diameter = Math.min(getWidth(), getHeight()) - dp(8);
      fit = Math.min((double) diameter / videoWidth, (double) diameter / videoHeight);
    }
    int width = Math.max(1, (int) Math.round(videoWidth * fit));
    int height = Math.max(1, (int) Math.round(videoHeight * fit));
    LayoutParams layout = (LayoutParams) video.getLayoutParams();
    if (layout.width != width || layout.height != height) {
      layout.width = width;
      layout.height = height;
      video.setLayoutParams(layout);
      video.invalidateOutline();
    }
  }

  private void ready(Attempt active, long length) {
    if (!current(active)) return;
    prepared = true;
    duration = Math.max(0, length);
    notice.setVisibility(GONE);
    transport.setVisibility(VISIBLE);
    timeline.setVisibility(duration > 0 ? VISIBLE : INVISIBLE);
    updateButtons();
    if (resumePosition > 0) seekTo(resumePosition, false);
    resumePosition = 0;
    updateClock();
    if (wanted) startPlaying();
  }

  private void togglePlayback() {
    if (wanted && playing) {
      pausePlayback();
    } else {
      if (position >= duration && duration > 0) seekTo(0, false);
      wanted = true;
      startPlaying();
    }
  }

  private void startPlaying() {
    if (!prepared || attempt == null || disposed) return;
    if (!focused && audioManager != null) {
      focused =
          audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
      if (!focused) {
        wanted = false;
        resumeOnFocus = false;
        hintText("Audio unavailable");
        main.removeCallbacks(clearHint);
        main.postDelayed(clearHint, 3_000);
        return;
      }
      focusRegistered = true;
    }
    playing = true;
    attempt.use(MediaPlayer::start);
    setKeepScreenOn(!audioOnly);
    updateButtons();
    main.removeCallbacks(tick);
    main.post(tick);
    scheduleHide();
  }

  private void stopPlaying() {
    if (playing && attempt != null) attempt.use(MediaPlayer::pause);
    playing = false;
    main.removeCallbacks(tick);
    setKeepScreenOn(false);
    updateButtons();
    showControls(true);
  }

  private void focusChanged(int change) {
    if (disposed || !focusRegistered) return;
    if (change == AudioManager.AUDIOFOCUS_GAIN) {
      focused = true;
      if (resumeOnFocus && wanted) startPlaying();
      resumeOnFocus = false;
    } else {
      focused = false;
      resumeOnFocus =
          change != AudioManager.AUDIOFOCUS_LOSS && (playing || resumeOnFocus) && wanted;
      if (change == AudioManager.AUDIOFOCUS_LOSS) {
        wanted = false;
        abandonFocus();
      }
      stopPlaying();
    }
  }

  private void abandonFocus() {
    if (focusRegistered && audioManager != null)
      audioManager.abandonAudioFocusRequest(focusRequest);
    focusRegistered = false;
    focused = false;
  }

  private void complete(Attempt active) {
    if (!current(active)) return;
    wanted = false;
    playing = false;
    seeking = false;
    pendingSeek = -1;
    main.removeCallbacks(seek);
    position = duration;
    pausePlayback();
    updateClock();
  }

  private void seekBy(long offset, boolean rapid) {
    seekTo(position + offset, rapid);
  }

  private void seekTo(long target, boolean rapid) {
    if (!prepared || duration <= 0) return;
    position = Math.max(0, Math.min(target, duration));
    pendingSeek = position;
    updateClock();
    showControls(true);
    main.removeCallbacks(seek);
    if (rapid) main.postDelayed(seek, 120);
    else commitSeek();
  }

  private void commitSeek() {
    if (!prepared || attempt == null || pendingSeek < 0) return;
    long target = pendingSeek;
    pendingSeek = -1;
    seeking = true;
    attempt.use(player -> player.seekTo(target, MediaPlayer.SEEK_CLOSEST));
  }

  private void updatePosition() {
    Attempt active = attempt;
    if (!prepared || !playing || active == null) return;
    active.use(
        player -> {
          int measured = player.getCurrentPosition();
          main.post(
              () -> {
                if (!current(active) || !playing) return;
                if (!scrubbing && !seeking && pendingSeek < 0) {
                  position = measured;
                  updateClock();
                }
                main.removeCallbacks(tick);
                main.postDelayed(tick, 300);
              });
        });
  }

  private void updateClock() {
    if (scrubbing) return;
    scrubber.setProgress(duration == 0 ? 0 : (int) (position * PROGRESS_STEPS / duration));
    elapsed.setText(formatTime(position));
    total.setText(formatTime(duration));
  }

  private void updateButtons() {
    play.setIcon(playing ? Icon.PAUSE : Icon.PLAY);
    play.setContentDescription(playing ? "Pause" : "Play");
    backward.setEnabled(prepared && duration > 0);
    forward.setEnabled(prepared && duration > 0);
    scrubber.setEnabled(prepared && duration > 0);
  }

  private static final float MAX_ZOOM = 5;
  private float zoom = 1f, panX, panY;

  /** Tap shows the controls, double tap or pinch zooms the picture, a drag moves it. */
  private void zoomGestures(Activity activity) {
    Pinch pinch =
        new Pinch(
            new Pinch.Target() {
              @Override
              public void zoom(float factor, float x, float y) {
                zoomAt(factor, x, y);
              }

              @Override
              public void pan(float dx, float dy) {
                panBy(dx, dy);
              }
            });
    GestureDetector taps =
        new GestureDetector(
            activity,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent e) {
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleControls();
                return true;
              }

              @Override
              public boolean onDoubleTap(MotionEvent e) {
                zoomAt(zoom > 1.01f ? 1f / zoom : 2.5f, e.getX(), e.getY());
                return true;
              }

              @Override
              public boolean onScroll(MotionEvent down, MotionEvent move, float dx, float dy) {
                if (!pinch.active) panBy(-dx, -dy);
                return true;
              }
            });
    OnTouchListener touch =
        (view, event) -> {
          pinch.onTouch(event);
          taps.onTouchEvent(event);
          return true;
        };
    setOnTouchListener(touch);
    controls.setOnTouchListener(touch);
  }

  private void zoomAt(float factor, float x, float y) {
    if (!Float.isFinite(factor) || factor <= 0f) return;
    float next = Math.max(1f, Math.min(MAX_ZOOM, zoom * factor));
    float ratio = next / zoom;
    float offsetX = x - getWidth() / 2f, offsetY = y - getHeight() / 2f;
    panX = offsetX + (panX - offsetX) * ratio;
    panY = offsetY + (panY - offsetY) * ratio;
    zoom = next;
    panBy(0, 0);
  }

  private void panBy(float dx, float dy) {
    if (video == null) return;
    float view = Math.min(getWidth(), getHeight()) * (round ? 0.707107f : 1f);
    float maxX = Math.max(0f, (video.getWidth() * zoom - view) / 2f);
    float maxY = Math.max(0f, (video.getHeight() * zoom - view) / 2f);
    panX = zoom <= 1f ? 0 : Math.max(-maxX, Math.min(maxX, panX + dx));
    panY = zoom <= 1f ? 0 : Math.max(-maxY, Math.min(maxY, panY + dy));
    video.setScaleX(zoom);
    video.setScaleY(zoom);
    video.setTranslationX(panX);
    video.setTranslationY(panY);
  }

  private void toggleControls() {
    if (!audioOnly && prepared) showControls(controls.getVisibility() != VISIBLE);
  }

  private void showControls(boolean visible) {
    if (disposed) return;
    if (visible || (prepared && !audioOnly)) {
      controls.setVisibility(visible ? VISIBLE : INVISIBLE);
      setImportantForAccessibility(
          visible ? IMPORTANT_FOR_ACCESSIBILITY_NO : IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    scheduleHide();
  }

  private void scheduleHide() {
    main.removeCallbacks(hide);
    if (playing
        && !audioOnly
        && !scrubbing
        && !buffering
        && controls.getVisibility() == VISIBLE
        && (accessibility == null || !accessibility.isTouchExplorationEnabled())) {
      main.postDelayed(hide, 3_500);
    }
  }

  private void loading(String message) {
    transport.setVisibility(INVISIBLE);
    timeline.setVisibility(INVISIBLE);
    showControls(true);
    notice.setVisibility(VISIBLE);
    status.setText(message);
    retry.setVisibility(GONE);
    busy.setVisibility(VISIBLE);
    hintText("");
  }

  private void failed(Attempt active) {
    if (!current(active)) return;
    resumePosition = position;
    releaseAttempt();
    setKeepScreenOn(false);
    prepared = false;
    playing = false;
    scrubbing = false;
    seeking = false;
    buffering = false;
    pendingSeek = -1;
    main.removeCallbacks(tick);
    main.removeCallbacks(seek);
    main.removeCallbacks(hide);
    abandonFocus();
    if (active.source != null) startFullDownload();
    else if (!active.downloaded && file.optInt("id") > 0) startFullDownload();
    else showError("Unable to play this file" + lastError);
  }

  private void startFullDownload() {
    int id = file.optInt("id");
    if (id <= 0) {
      showError("Media is unavailable");
      return;
    }
    int token = generation;
    downloading = true;
    ownsFullDownload = !Telegram.child(file, "local").optBoolean("is_downloading_active");
    downloadBytes = -1;
    downloadProgressAt = SystemClock.elapsedRealtime();
    loading("Downloading media…");
    telegram.send(
        Telegram.obj(
            "downloadFile",
            "file_id",
            id,
            "priority",
            24,
            "offset",
            0,
            "limit",
            0,
            "synchronous",
            false),
        response -> {
          if (disposed || generation != token || !downloading) return;
          if (!"file".equals(Telegram.type(response))) showError("Media download failed");
          else downloadProgress(response);
        });
  }

  private void pollFullDownload() {
    if (!downloading || disposed) return;
    int token = generation;
    telegram.send(
        Telegram.obj("getFile", "file_id", file.optInt("id")),
        response -> {
          if (!disposed && generation == token && downloading) downloadProgress(response);
        });
  }

  private void downloadProgress(JSONObject response) {
    if (!"file".equals(Telegram.type(response)) && response.optInt("code") != 408) {
      showError("Media download failed");
      return;
    }
    String path = localPath(response);
    if (!path.isEmpty()) {
      downloading = false;
      ownsFullDownload = false;
      loading(audioOnly ? "Opening audio…" : "Opening video…");
      Attempt active = new Attempt(path, false);
      active.downloaded = true;
      attempt = active;
      playback.post(active::open);
      return;
    }
    JSONObject local = Telegram.child(response, "local");
    long bytes = local.optLong("downloaded_size", -1);
    long size = response.optLong("size");
    if (size <= 0) size = response.optLong("expected_size");
    if (bytes > downloadBytes) {
      downloadBytes = bytes;
      downloadProgressAt = SystemClock.elapsedRealtime();
    }
    if (size > 0 && bytes > 0) {
      status.setText(
          String.format(
              Locale.getDefault(), "Downloading… %d%%", Math.min(99, bytes * 100 / size)));
    }
    if (SystemClock.elapsedRealtime() - downloadProgressAt >= 35_000)
      showError("Media download stalled");
    else main.postDelayed(pollDownload, 700);
  }

  private void showError(String message) {
    cancelFullDownload();
    wanted = false;
    main.removeCallbacks(pollDownload);
    loading(message);
    busy.setVisibility(GONE);
    retry.setVisibility(VISIBLE);
  }

  private void cancelFullDownload() {
    if (downloading && ownsFullDownload) {
      telegram.send(
          Telegram.obj(
              "cancelDownloadFile", "file_id", file.optInt("id"), "only_if_pending", false),
          response -> {});
    }
    downloading = false;
    ownsFullDownload = false;
  }

  private boolean current(Attempt active) {
    return !disposed && active == attempt;
  }

  private void releaseAttempt() {
    Attempt previous = attempt;
    attempt = null;
    if (previous != null) previous.close();
  }

  private void hintText(String message) {
    hint.setText(message);
    hint.setVisibility(message.isEmpty() ? GONE : VISIBLE);
  }

  private static String localPath(JSONObject file) {
    JSONObject local = Telegram.child(file, "local");
    String path = local.optString("path");
    return local.optBoolean("is_downloading_completed")
            && !path.isEmpty()
            && new File(path).isFile()
        ? path
        : "";
  }

  private static String formatTime(long millis) {
    long seconds = Math.max(0, millis / 1000);
    long minutes = seconds / 60;
    if (minutes >= 60) {
      return String.format(
          Locale.getDefault(), "%d:%02d:%02d", minutes / 60, minutes % 60, seconds % 60);
    }
    return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds % 60);
  }

  private TextView text(String value, int size, int color) {
    TextView view = new TextView(getContext());
    view.setText(value);
    Ui.size(view, size);
    view.setTextColor(color);
    view.setGravity(Gravity.CENTER);
    view.setIncludeFontPadding(false);
    return view;
  }

  private RippleDrawable pill(int color) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadius(dp(32));
    return new RippleDrawable(ColorStateList.valueOf(0x55ffffff), shape, null);
  }

  private int dp(int value) {
    return Ui.px(getContext(), value);
  }

  private final class Attempt {
    final String path;
    final TelegramSource source;
    boolean downloaded;
    volatile boolean stopped;
    MediaPlayer player;

    Attempt(String path, boolean progressive) {
      this.path = path;
      source = progressive ? new TelegramSource(telegram, file) : null;
    }

    void open() {
      if (stopped) return;
      try {
        player = new MediaPlayer();
        player.setAudioAttributes(MEDIA_AUDIO);
        if (video != null) player.setSurface(surface);
        player.setOnPreparedListener(
            media -> {
              if (stopped) return;
              try {
                long length = media.getDuration();
                main.post(() -> ready(this, length));
              } catch (IllegalStateException unavailable) {
                main.post(() -> failed(this));
              }
            });
        player.setOnVideoSizeChangedListener(
            (media, width, height) ->
                main.post(
                    () -> {
                      if (!current(this)) return;
                      videoWidth = width;
                      videoHeight = height;
                      fitVideo();
                    }));
        player.setOnCompletionListener(media -> main.post(() -> complete(this)));
        player.setOnSeekCompleteListener(
            media ->
                main.post(
                    () -> {
                      if (current(this)) seeking = false;
                    }));
        player.setOnInfoListener(
            (media, event, extra) -> {
              if (event == MediaPlayer.MEDIA_INFO_BUFFERING_START
                  || event == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                main.post(
                    () -> {
                      if (!current(this) || !prepared) return;
                      buffering = event == MediaPlayer.MEDIA_INFO_BUFFERING_START;
                      hintText(buffering ? "Buffering…" : "");
                      if (buffering) showControls(true);
                      else scheduleHide();
                    });
              }
              return false;
            });
        player.setOnErrorListener(
            (media, error, extra) -> {
              android.util.Log.w("WatchPlayer", "MediaPlayer error " + error + "/" + extra);
              lastError = " (" + error + "/" + extra + ")";
              main.post(() -> failed(this));
              return true;
            });
        if (source == null) player.setDataSource(path);
        else player.setDataSource(source);
        if (!stopped) player.prepareAsync();
      } catch (Exception unavailable) {
        lastError = " (" + unavailable.getClass().getSimpleName() + ")";
        main.post(() -> failed(this));
      }
    }

    void use(Consumer<MediaPlayer> action) {
      playback.post(
          () -> {
            if (stopped || player == null) return;
            try {
              action.accept(player);
            } catch (RuntimeException unavailable) {
              main.post(() -> failed(this));
            }
          });
    }

    void close() {
      stopped = true;
      if (source != null) source.close();
      playback.post(
          () -> {
            if (player != null) {
              player.release();
              player = null;
            }
          });
    }
  }

  private enum Icon {
    BACK,
    PLAY,
    PAUSE,
    REWIND,
    FORWARD
  }

  /** Seek bar bent along the bottom of the round bezel. */
  private final class ArcSeek extends SeekBar {
    static final float HALF = 38;
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private OnSeekBarChangeListener watcher;
    private boolean drag;

    ArcSeek(Context c) {
      super(c);
      arc.setStyle(Paint.Style.STROKE);
      arc.setStrokeCap(Paint.Cap.ROUND);
      arc.setStrokeWidth(dp(5));
    }

    @Override
    public void setOnSeekBarChangeListener(OnSeekBarChangeListener l) {
      watcher = l;
    }

    @Override
    protected void onMeasure(int w, int h) {
      int side = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
      setMeasuredDimension(side, side);
    }

    private float radius() {
      return getWidth() * .5f - dp(12);
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float c = getWidth() * .5f, r = radius();
      box.set(c - r, c - r, c + r, c + r);
      float start = 90 + HALF;
      arc.setColor(0xff48515b);
      canvas.drawArc(box, start - 2 * HALF, 2 * HALF, false, arc);
      float fraction = getMax() == 0 ? 0 : getProgress() / (float) getMax();
      if (fraction > 0) {
        arc.setColor(isEnabled() ? ACCENT : 0xff48515b);
        canvas.drawArc(box, start, -2 * HALF * fraction, false, arc);
      }
      double a = Math.toRadians(start - 2 * HALF * fraction);
      arc.setStyle(Paint.Style.FILL);
      arc.setColor(isEnabled() ? ACCENT : 0xff48515b);
      canvas.drawCircle(c + r * (float) Math.cos(a), c + r * (float) Math.sin(a), dp(7), arc);
      arc.setStyle(Paint.Style.STROKE);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      if (!isEnabled()) return false;
      float c = getWidth() * .5f;
      float dx = e.getX() - c, dy = e.getY() - c;
      double dist = Math.hypot(dx, dy);
      double deg = Math.toDegrees(Math.atan2(dy, dx));
      if (deg < 0) deg += 360;
      boolean near = Math.abs(dist - radius()) < dp(26) && Math.abs(deg - 90) < HALF + 10;
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          if (!near) return false;
          drag = true;
          getParent().requestDisallowInterceptTouchEvent(true);
          if (watcher != null) watcher.onStartTrackingTouch(this);
          break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          if (!drag) return false;
          drag = false;
          if (watcher != null) watcher.onStopTrackingTouch(this);
          return true;
        default:
          if (!drag) return false;
      }
      float fraction = (float) Math.max(0, Math.min(1, (90 + HALF - deg) / (2 * HALF)));
      int value = Math.round(fraction * getMax());
      setProgress(value);
      if (watcher != null) watcher.onProgressChanged(this, value, true);
      return true;
    }
  }

  private final class Glyph extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int ink;
    private Icon icon;

    Glyph(Icon icon, int shell, int ink) {
      super(WatchPlayer.this.getContext());
      this.icon = icon;
      this.ink = ink;
      setBackground(pill(shell));
      setFilterTouchesWhenObscured(true);
      setFocusable(true);
    }

    void setIcon(Icon updated) {
      if (updated != icon) {
        icon = updated;
        invalidate();
      }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
      return android.widget.Button.class.getName();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      float scale = Ui.unit(getContext());
      canvas.save();
      canvas.translate(getWidth() / 2f, getHeight() / 2f);
      canvas.scale(scale, scale);
      paint.setColor(ink);
      paint.setStrokeWidth(1.7f);
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStrokeJoin(Paint.Join.ROUND);
      paint.setStyle(Paint.Style.FILL);
      path.reset();
      switch (icon) {
        case BACK:
          paint.setStyle(Paint.Style.STROKE);
          paint.setStrokeWidth(3f);
          path.moveTo(9, 0);
          path.lineTo(-8, 0);
          path.moveTo(-1, -7);
          path.lineTo(-8, 0);
          path.lineTo(-1, 7);
          canvas.drawPath(path, paint);
          break;
        case PLAY:
          path.moveTo(-6, -10);
          path.lineTo(11, 0);
          path.lineTo(-6, 10);
          path.close();
          canvas.drawPath(path, paint);
          break;
        case PAUSE:
          canvas.drawRoundRect(-8, -9, -2, 9, 1.5f, 1.5f, paint);
          canvas.drawRoundRect(2, -9, 8, 9, 1.5f, 1.5f, paint);
          break;
        case REWIND:
        case FORWARD:
          drawSkip(canvas, icon == Icon.FORWARD);
          break;
      }
      canvas.restore();
    }

    private void drawSkip(Canvas canvas, boolean right) {
      canvas.save();
      if (right) canvas.scale(-1, 1);
      paint.setStyle(Paint.Style.STROKE);
      canvas.drawArc(-10, -8, 10, 12, 226, 309, false, paint);
      path.moveTo(0, -11);
      path.lineTo(-4, -7);
      path.lineTo(0, -4);
      canvas.drawPath(path, paint);
      canvas.restore();
      paint.setStyle(Paint.Style.FILL);
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      paint.setTextSize(8.5f);
      paint.setTextAlign(Paint.Align.CENTER);
      canvas.drawText("10", 0, 5, paint);
    }
  }
}
