package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import org.json.*;

/** Maps a message to the best file for display and a separate, inexpensive timeline preview. */
final class MediaItem {
  enum Kind {
    PHOTO,
    VIDEO,
    ROUND,
    AUDIO
  }

  final Kind kind;
  final JSONObject file, thumbnail;
  final String label;
  final int duration;
  final boolean spoiler;

  /** Pixel size of the picture, zero when unknown; artist or file name for music. */
  int width, height;
  String subtitle = "";
  boolean voice;

  private MediaItem shaped(JSONObject dimensions) {
    width = dimensions.optInt("width");
    height = dimensions.optInt("height");
    return this;
  }

  private MediaItem(
      Kind kind, JSONObject file, JSONObject thumb, String label, int seconds, boolean spoiler) {
    this.kind = kind;
    this.file = file;
    thumbnail = thumb;
    this.label = label;
    duration = seconds;
    this.spoiler = spoiler;
  }

  static boolean valid(JSONObject f) {
    return f != null && f.optInt("id") != 0;
  }

  static JSONObject photo(JSONObject photo, int target) {
    JSONArray sizes = photo.optJSONArray("sizes");
    JSONObject best = null;
    int bestLength = 0;
    for (int i = 0; sizes != null && i < sizes.length(); i++) {
      JSONObject size = sizes.optJSONObject(i);
      if (size == null) continue;
      JSONObject file = size.optJSONObject("photo");
      if (!valid(file)) continue;
      int edge = Math.max(size.optInt("width"), size.optInt("height"));
      if (best == null
          || (bestLength < target && edge > bestLength)
          || (edge >= target && edge < bestLength)) {
        best = file;
        bestLength = edge;
      }
    }
    return best;
  }

  static MediaItem from(JSONObject message) {
    JSONObject body = child(message, "content");
    if (body.optBoolean("is_secret")
        || !message.isNull("self_destruct_type")
        || message.optDouble("self_destruct_in", 0) > 0) return null;
    boolean spoiler = body.optBoolean("has_spoiler");
    JSONObject data;
    String key, label;
    Kind kind;
    switch (type(body)) {
      case "messagePhoto":
        JSONObject photo = child(body, "photo");
        JSONObject full = photo(photo, 1600);
        if (full == null) return null;
        MediaItem picture = new MediaItem(Kind.PHOTO, full, photo(photo, 240), "Photo", 0, spoiler);
        JSONArray sizes = photo.optJSONArray("sizes");
        JSONObject largest = sizes == null ? null : sizes.optJSONObject(sizes.length() - 1);
        return largest == null ? picture : picture.shaped(largest);
      case "messageVideo":
        data = child(body, "video");
        key = "video";
        label = "Video";
        kind = Kind.VIDEO;
        break;
      case "messageVideoNote":
        data = child(body, "video_note");
        key = "video";
        label = "Video note";
        kind = Kind.ROUND;
        break;
      case "messageAnimation":
        data = child(body, "animation");
        key = "animation";
        label = "Animation";
        kind = "image/gif".equals(data.optString("mime_type")) ? Kind.PHOTO : Kind.VIDEO;
        break;
      case "messageAudio":
        data = child(body, "audio");
        key = "audio";
        label = data.optString("title");
        if (label.isEmpty()) label = "Audio";
        kind = Kind.AUDIO;
        break;
      case "messageVoiceNote":
        data = child(body, "voice_note");
        key = "voice";
        label = "Voice message";
        kind = Kind.AUDIO;
        break;
      case "messageDocument":
        data = child(body, "document");
        key = "document";
        String mime = data.optString("mime_type");
        if (mime.startsWith("video/")) {
          kind = Kind.VIDEO;
          label = "Video";
        } else if (mime.startsWith("image/")) {
          kind = Kind.PHOTO;
          label = "Photo";
        } else if (mime.startsWith("audio/")) {
          kind = Kind.AUDIO;
          label = "Audio";
        } else return null;
        break;
      default:
        return null;
    }
    JSONObject file = data.optJSONObject(key);
    if (!valid(file)) return null;
    JSONObject thumb =
        child(data, key.equals("audio") ? "album_cover_thumbnail" : "thumbnail")
            .optJSONObject("file");
    if (!valid(thumb)) thumb = photo(child(body, "cover"), 240);
    MediaItem item = new MediaItem(kind, file, thumb, label, data.optInt("duration"), spoiler);
    item.voice = type(body).equals("messageVoiceNote");
    item.subtitle = data.optString(data.optString("performer").isEmpty() ? "file_name" : "performer");
    return item.shaped(data.optInt("width") > 0 ? data : child(data, "thumbnail"));
  }
}
