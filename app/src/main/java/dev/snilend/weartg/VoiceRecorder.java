package dev.snilend.weartg;

import android.media.MediaRecorder;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;

/** One foreground recording. A draft belongs to this object until explicitly sent. */
final class VoiceRecorder {
  private MediaRecorder recorder;
  private File draft;
  private long started;

  void start(File cache) throws IOException {
    discard();
    draft = File.createTempFile("voice-", ".ogg", cache);
    recorder = new MediaRecorder();
    recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
    recorder.setOutputFormat(MediaRecorder.OutputFormat.OGG);
    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS);
    recorder.setAudioChannels(1);
    recorder.setAudioSamplingRate(48000);
    recorder.setAudioEncodingBitRate(32000);
    recorder.setOutputFile(draft.getAbsolutePath());
    recorder.prepare();
    recorder.start();
    started = SystemClock.elapsedRealtime();
  }

  boolean recording() {
    return recorder != null;
  }

  int elapsed() {
    return (int) ((SystemClock.elapsedRealtime() - started) / 1000);
  }

  int stop() {
    int seconds = Math.max(1, elapsed());
    try {
      recorder.stop();
    } finally {
      recorder.release();
      recorder = null;
    }
    return seconds;
  }

  File draft() {
    return draft;
  }

  void handedOff() {
    draft = null;
  }

  void discard() {
    if (recorder != null) {
      recorder.release();
      recorder = null;
    }
    if (draft != null) {
      draft.delete();
      draft = null;
    }
  }
}
