package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import static dev.snilend.weartg.MainActivity.*;

/** Recording, reviewing and playing voice messages. */
final class Voice {
  final MainActivity a;

  Voice(MainActivity activity) {
    a = activity;
  }

  MediaPlayer player;

  /** The content field holding a voice or video message, empty for anything else. */
  static String speechKey(JSONObject content) {
    String kind = type(content);
    return kind.equals("messageVoiceNote")
        ? "voice_note"
        : kind.equals("messageVideoNote") ? "video_note" : "";
  }

  static String transcript(JSONObject content) {
    String key = speechKey(content);
    if (key.isEmpty()) return "";
    JSONObject result = child(child(content, key), "speech_recognition_result");
    switch (type(result)) {
      case "speechRecognitionResultText":
        return result.optString("text").isEmpty() ? "No speech heard" : result.optString("text");
      case "speechRecognitionResultPending":
        return result.optString("partial_text") + "…";
      case "speechRecognitionResultError":
        return "Couldn’t transcribe";
      default:
        return "";
    }
  }

  Runnable audioStopped;
  long playing;
  WatchImages.Download fetching;

  private ImageView playingButton;
  private View playingWave;

  private void show(ImageView button, View wave) {
    playingButton = button;
    playingWave = wave;
    button.setImageResource(R.drawable.stop);
  }

  /** The message's row was rebuilt: move the playing state onto the new views. */
  void rebind(long message, View row) {
    ImageView button = row.findViewWithTag("voice-play");
    if (playing == message && button != null) show(button, row.findViewWithTag("voice-wave"));
  }

  /** A voice message plays where it is; a second tap stops it. */
  void playInline(ViewGroup bubble, long message, JSONObject file) {
    boolean again = playing == message;
    stopAudio();
    ImageView button = bubble.findViewWithTag("voice-play");
    View wave = bubble.findViewWithTag("voice-wave");
    if (again || button == null || file == null) return;
    playing = message;
    show(button, wave);
    Runnable progress =
        new Runnable() {
          @Override
          public void run() {
            if (playing != message) return;
            try {
              if (player != null && player.isPlaying() && player.getDuration() > 0)
                a.design.progress(playingWave, player.getCurrentPosition() / (float) player.getDuration());
            } catch (IllegalStateException notReady) {
            }
            a.ui.postDelayed(this, 100);
          }
        };
    audioStopped =
        () -> {
          playing = 0;
          a.ui.removeCallbacks(progress);
          playingButton.setImageResource(R.drawable.play_media);
          a.design.progress(playingWave, -1);
          playingButton = null;
          playingWave = null;
        };
    fetching =
        new WatchImages.Download(
            a.td,
            file,
            32,
            60000,
            path -> {
              fetching = null;
              if (playing != message) return;
              if (path == null) {
                stopAudio();
                a.toast("Couldn’t load the voice message");
                return;
              }
              Runnable ours = audioStopped;
              audioStopped = null; // play() stops whatever was on before
              play(path);
              audioStopped = ours;
              if (player == null) stopAudio();
              else {
                progress.run();
                a.td.send(obj("openMessageContent", "chat_id", a.chat, "message_id", message), r -> {});
              }
            });
    fetching.start(true);
  }

  void listening(TextView tile, boolean playing) {
    tile.setText(playing ? "Stop" : "Play");
    tile.setCompoundDrawables(
        Tiles.badge(a, playing ? R.drawable.stop : R.drawable.play_media, 0xff2b95e9),
        null,
        null,
        null);
  }

  void stopAudio() {
    if (fetching != null) {
      fetching.stop();
      fetching = null;
    }
    if (player != null) {
      player.release();
      player = null;
    }
    Runnable then = audioStopped;
    audioStopped = null;
    if (then != null) then.run();
  }

  java.io.File reviewDraft;
  final VoiceRecorder recorder = new VoiceRecorder();

  void voice(long reply) {
    a.screen(reply != 0 ? "Voice reply" : "Voice note", a::latest);
    a.note("Up to 60 seconds. Review before sending.");
    a.iconTile(
        R.drawable.mic,
        0xffe5484d,
        "Record",
        SKY,
        INK,
        () -> {
          if (a.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
              != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 10);
            return;
          }
          a.screen("Recording", a::latest);
          TextView time = a.label("0 s", 20, RED);
          try {
            recorder.start(a.getCacheDir());
            a.getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.CONFIRM);
          } catch (Exception e) {
            recorder.discard();
            a.toast("Microphone unavailable");
            a.latest();
            return;
          }
          int token = a.page;
          a.ui.post(
              new Runnable() {
                public void run() {
                  if (token != a.page || !recorder.recording()) return;
                  time.setText(recorder.elapsed() + " s");
                  if (recorder.elapsed() >= 60) reviewVoice(reply);
                  else a.ui.postDelayed(this, 250);
                }
              });
          a.iconTile(R.drawable.stop, 0xffe5484d, "Stop", SKY, INK, () -> reviewVoice(reply));
          a.iconTile(R.drawable.trash, 0xff6b6b73, "Discard", Color.WHITE, PANEL, a::onBackPressed);
        });
  }

  void reviewVoice(long reply) {
    int duration;
    try {
      duration = recorder.stop();
    } catch (RuntimeException e) {
      a.toast("Recording too short");
      a.latest();
      return;
    }
    java.io.File file = recorder.draft();
    recorder.handedOff();
    a.replacePage = true;
    a.screen(a.title, a::latest);
    reviewDraft = file;
    a.note("Voice note • " + duration + " s");
    TextView[] listen = new TextView[1];
    listen[0] =
        a.iconTile(
            R.drawable.play_media,
            0xff2b95e9,
            "Play",
            Color.WHITE,
            PANEL,
            () -> {
              if (player != null) {
                stopAudio();
                return;
              }
              play(file.getAbsolutePath());
              if (player == null) return;
              listening(listen[0], true);
              audioStopped = () -> listening(listen[0], false);
            });
    a.iconTile(
        R.drawable.send,
        0xff189af7,
        "Send",
        SKY,
        INK,
        () -> {
          stopAudio();
          reviewDraft = null;
          a.send(reply, Requests.voice(file.getAbsolutePath(), duration));
        });
    a.iconTile(R.drawable.trash, 0xff6b6b73, "Discard", Color.WHITE, PANEL, a::onBackPressed);
  }

  void play(String path) {
    if (!a.foreground) return;
    stopAudio();
    try {
      player = new MediaPlayer();
      player.setDataSource(path);
      player.setOnPreparedListener(MediaPlayer::start);
      player.setOnCompletionListener(p -> stopAudio());
      player.setOnErrorListener(
          (p, what, extra) -> {
            stopAudio();
            a.toast("Playback failed");
            return true;
          });
      player.prepareAsync();
    } catch (Exception e) {
      stopAudio();
      a.toast("Cannot play voice note");
    }
  }
}
