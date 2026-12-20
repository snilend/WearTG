package dev.snilend.weartg;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
  private final LinearLayout timeline;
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
      setOnClickListener(v -> toggleControls());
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
    if (!audioOnly) controls.setOnClickListener(v -> toggleControls());
    addView(controls, new LayoutParams(MATCH_PARENT, MATCH_PARENT));

    header = new LinearLayout(activity);
    header.setGravity(Gravity.CENTER_VERTICAL);
    Glyph back = new Glyph(Icon.BACK, 0x362b353f, ACCENT);
    back.setContentDescription("Close player");
    back.setOnClickListener(v -> close.run());
    header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
    TextView title = text(label, 15, Color.WHITE);
    title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    title.setSingleLine(true);
    title.setEllipsize(TextUtils.TruncateAt.END);
    LinearLayout.LayoutParams name = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
    name.leftMargin = dp(8);
    header.addView(title, name);
    controls.addView(
        header, new LayoutParams(dp(140), dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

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

    timeline = new LinearLayout(activity);
    timeline.setOrientation(LinearLayout.VERTICAL);
    scrubber = new SeekBar(activity);
    scrubber.setContentDescription("Playback position");
    scrubber.setMax(PROGRESS_STEPS);
    scrubber.setPadding(dp(6), 0, dp(6), 0);
    scrubber.setSplitTrack(false);
    scrubber.setProgressTintList(ColorStateList.valueOf(ACCENT));
    scrubber.setProgressBackgroundTintList(ColorStateList.valueOf(0xff48515b));
    GradientDrawable thumb = new GradientDrawable();
    thumb.setShape(GradientDrawable.OVAL);
    thumb.setSize(dp(11), dp(11));
    thumb.setColor(ACCENT);
    scrubber.setThumb(thumb);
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
    timeline.addView(scrubber, new LinearLayout.LayoutParams(MATCH_PARENT, dp(26)));
    LinearLayout times = new LinearLayout(activity);
    times.setPadding(dp(6), 0, dp(6), 0);
    elapsed = text("0:00", 11, Color.WHITE);
    total = text("0:00", 11, MUTED);
    elapsed.setGravity(Gravity.START);
    total.setGravity(Gravity.END);
    elapsed.setFontFeatureSettings("tnum");
    total.setFontFeatureSettings("tnum");
    times.addView(elapsed, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    times.addView(total, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    timeline.addView(times, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    controls.addView(
        timeline,
        new LayoutParams(dp(120), WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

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
    LayoutParams head = (LayoutParams) header.getLayoutParams();
    head.topMargin = round ? Math.max(dp(14), Math.round(height * 0.095f)) : dp(8);
    head.width = Math.min(dp(166), round ? Math.round(diameter * 0.77f) : width - dp(20));
    header.setLayoutParams(head);
    LayoutParams row = (LayoutParams) transport.getLayoutParams();
    row.topMargin = round ? -dp(6) : 0;
    transport.setLayoutParams(row);
    LayoutParams line = (LayoutParams) timeline.getLayoutParams();
    line.bottomMargin = round ? Math.max(dp(20), Math.round(height * 0.123f)) : dp(12);
    line.width = Math.min(dp(155), round ? Math.round(diameter * 0.63f) : width - dp(32));
    timeline.setLayoutParams(line);
    LayoutParams feedback = (LayoutParams) hint.getLayoutParams();
    feedback.bottomMargin = line.bottomMargin + dp(44);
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
    view.setTextSize(size);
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
    return Math.round(value * getResources().getDisplayMetrics().density);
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
      float scale = getResources().getDisplayMetrics().density;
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
          path.moveTo(2, -6);
          path.lineTo(-4, 0);
          path.lineTo(2, 6);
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
